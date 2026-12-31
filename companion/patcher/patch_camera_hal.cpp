#include <algorithm>
#include <array>
#include <bit>
#include <cerrno>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <initializer_list>
#include <optional>
#include <stdexcept>
#include <string>
#include <string_view>
#include <unistd.h>
#include <utility>
#include <vector>

namespace {
using Address = uint64_t;
using Word = uint32_t;
using Bytes = std::vector<uint8_t>;
using Code = std::vector<Word>;
static_assert(std::endian::native == std::endian::little);

// macOS にも同じ検査を適用するため、ELF64 のファイル上の配置を明示する。
struct Header {
  uint8_t ident[16];
  uint16_t type, machine;
  Word version;
  Address entry, phoff, shoff;
  Word flags;
  uint16_t size, phsize, phnum, shsize, shnum, shstr;
};
struct Segment {
  Word type, flags;
  Address offset, va, physical, filesz, memsz, align;
};
struct Section {
  Word name, type;
  Address flags, va, offset, size;
  Word link, info;
  Address alignment, entsize;
};
struct Symbol {
  Word name;
  uint8_t info, other;
  uint16_t section;
  Address value, size;
};
struct Rela {
  Address offset, info;
  int64_t addend;
};
static_assert(sizeof(Header) == 64 && sizeof(Segment) == 56 && sizeof(Section) == 64 &&
              sizeof(Symbol) == 24 && sizeof(Rela) == 24);

void require(bool valid, const char *message = "ELF の構造または範囲が不正です") {
  if (!valid) throw std::runtime_error(message);
}

constexpr unsigned rt(Word w) { return w & 31; }
constexpr unsigned rn(Word w) { return (w >> 5) & 31; }
constexpr unsigned rm(Word w) { return (w >> 16) & 31; }
constexpr unsigned imm12(Word w) { return (w >> 10) & 4095; }
constexpr bool saved(unsigned r) { return r >= 19 && r <= 28; }
constexpr bool call(Word w) { return (w >> 26) == 0x25; }

int64_t extend(Word value, unsigned bits) {
  const Word sign = 1u << (bits - 1);
  return int64_t((value & (2 * sign - 1)) ^ sign) - sign;
}
Address relative(Address pc, int64_t delta) {
  require(delta < 0 ? pc >= Address(-delta) : pc <= UINT64_MAX - Address(delta));
  return pc + delta;
}
Address called(Address pc, Word w) { return relative(pc, extend(w, 26) * 4); }
Word bl(Address pc, Address target) {
  require(!((pc | target) & 3) &&
          (target > pc ? target - pc < 0x8000000 : pc - target <= 0x8000000),
          "BL の到達範囲外です");
  return 0x94000000u | (((target - pc) >> 2) & 0x03ffffff);
}

struct Elf {
  Bytes &bytes;
  Header header;
  std::vector<Segment> segments;
  std::vector<Section> sections;
  Section text{}, plt{};
  size_t executable{};
  Address getInstance{};
  std::vector<std::pair<Address, Address>> functions;

  void check(Address offset, Address size) const {
    require(offset <= bytes.size() && size <= bytes.size() - offset);
  }
  template<class T> T read(Address offset) const {
    check(offset, sizeof(T));
    T value;
    std::memcpy(&value, bytes.data() + offset, sizeof(T));
    return value;
  }
  template<class T> void write(Address offset, T value) {
    check(offset, sizeof(T));
    std::memcpy(bytes.data() + offset, &value, sizeof(T));
  }
  std::string_view name(const Section &strings, Word start) const {
    require(start < strings.size);
    const auto *begin = reinterpret_cast<const char *>(bytes.data() + strings.offset + start);
    const auto *end = static_cast<const char *>(std::memchr(begin, 0, strings.size - start));
    require(end != nullptr);
    return {begin, size_t(end - begin)};
  }
  size_t find(std::string_view wanted, Word type) const {
    size_t index = 0;
    for (size_t i = 1; i < sections.size(); ++i) {
      const auto &s = sections[i];
      if (name(sections[header.shstr], s.name) != wanted) continue;
      require(!index && s.type == type && s.size && (s.flags & 2), "セクションが重複または不正です");
      index = i;
    }
    require(index, "必要なセクションがありません");
    return index;
  }
  size_t load(Address va, Address length, Word flags) const {
    for (size_t i = 0; i < segments.size(); ++i) {
      const auto &p = segments[i];
      if (p.type == 1 && (p.flags & flags) == flags && va >= p.va &&
          va - p.va < p.filesz && length <= p.filesz - (va - p.va)) return i;
    }
    throw std::runtime_error("PT_LOAD の範囲が一致しません");
  }
  Word code(Address pc) const {
    require(pc >= text.va && pc - text.va < text.size && !(pc & 3));
    return read<Word>(text.offset + (pc - text.va));
  }
  explicit Elf(Bytes &data) : bytes(data), header(read<Header>(0)) {
    const auto &h = header;
    require(!std::memcmp(h.ident, "\177ELF\002\001\001", 7) && h.type == 3 && h.machine == 183 &&
            h.version == 1 && h.size == sizeof(Header) && h.phsize == sizeof(Segment) &&
            h.shsize == sizeof(Section) && h.phnum && h.shstr && h.shstr < h.shnum,
            "対象の AArch64 ELF64 共有ライブラリではありません");
    check(h.phoff, h.phnum * sizeof(Segment));
    check(h.shoff, h.shnum * sizeof(Section));
    require(h.phoff >= sizeof(Header) && h.shoff >= h.phoff + h.phnum * sizeof(Segment));
    Address lastEnd = 0;
    for (unsigned i = 0; i < h.phnum; ++i) {
      auto p = read<Segment>(h.phoff + i * sizeof(Segment));
      check(p.offset, p.filesz);
      require(p.va <= UINT64_MAX - p.memsz);
      if (p.type == 1) {
        // 仮想アドレスの加算と命令走査がアドレス空間の先頭へ折り返さないようにする。
        require(p.filesz <= p.memsz && p.va >= lastEnd && p.va + p.memsz <= (Address{1} << 56) &&
                (p.offset & 4095) == (p.va & 4095) &&
                (p.align <= 1 || (std::has_single_bit(p.align) && (p.offset % p.align == p.va % p.align))));
        lastEnd = p.va + p.memsz;
      }
      segments.push_back(p);
    }
    for (unsigned i = 0; i < h.shnum; ++i) {
      auto s = read<Section>(h.shoff + i * sizeof(Section));
      require(s.va <= UINT64_MAX - s.size);
      if (s.type != 8) {
        check(s.offset, s.size);
        if ((s.flags & 2) && s.size) {
          const auto &p = segments[load(s.va, s.size, (s.flags & 4) ? 1 : 0)];
          require(s.offset == p.offset + (s.va - p.va));
        }
      }
      sections.push_back(s);
    }
    require(sections[h.shstr].type == 3);
    const auto textIndex = find(".text", 1);
    text = sections[textIndex];
    plt = sections[find(".plt", 1)];
    for (const auto &s : {text, plt}) {
      require((s.flags & 4) && !((s.va | s.offset | s.size) & 3) &&
              s.offset >= h.phoff + h.phnum * sizeof(Segment) && s.offset + s.size <= h.shoff);
    }
    // フック点が別セクションのデータを兼ねる ELF は扱わない。
    for (size_t i = 0; i < sections.size(); ++i) {
      const auto &s = sections[i];
      if (i == textIndex || !s.size || s.type == 8) continue;
      require(s.offset + s.size <= text.offset || s.offset >= text.offset + text.size);
    }
    executable = load(text.va, text.size, 1);
    getInstance = resolvePlt();
  }

  Address resolvePlt() {
    const auto symbols = find(".dynsym", 11);
    const auto strings = find(".dynstr", 3);
    const auto &sym = sections[symbols], &str = sections[strings];
    const auto &rela = sections[find(".rela.plt", 4)];
    require(sym.link == strings && rela.link == symbols && sym.entsize == sizeof(Symbol) &&
            !(sym.size % sizeof(Symbol)) && rela.entsize == sizeof(Rela) && !(rela.size % sizeof(Rela)));
    Address index = 0;
    for (Address i = 1; i < sym.size / sizeof(Symbol); ++i) {
      auto s = read<Symbol>(sym.offset + i * sizeof(Symbol));
      if ((s.info & 15) == 2 && s.section && s.size && s.value >= text.va &&
          s.value < text.va + text.size) {
        require(s.size <= text.va + text.size - s.value);
        functions.emplace_back(s.value, s.value + s.size);
      }
      if (name(str, s.name) != "_ZN4CamX18SecSettingsManager11GetInstanceEv") continue;
      require(!index && !s.section, "GetInstance の外部参照が一意ではありません");
      index = i;
    }
    require(index, "GetInstance がありません");
    Address slot = 0;
    for (Address i = 0; i < rela.size; i += sizeof(Rela)) {
      const auto r = read<Rela>(rela.offset + i);
      require((r.info >> 32) < sym.size / sizeof(Symbol));
      if ((r.info >> 32) != index) continue;
      require(!slot && Word(r.info) == 1026 && !r.addend && !(r.offset & 7),
              "R_AARCH64_JUMP_SLOT が不正です");
      slot = r.offset;
    }
    require(slot, "GetInstance の再配置がありません");
    load(slot, 8, 2);

    // 配置順に頼らず、ADRP・LDR・ADD が同じ再配置先を指すことを確かめる。
    Address found = 0;
    for (Address i = 0; i + 16 <= plt.size; i += 4) {
      const auto at = plt.offset + i;
      const auto page = read<Word>(at);
      if ((page & 0x9f00001f) != 0x90000010) continue;
      const auto ldr = read<Word>(at + 4), add = read<Word>(at + 8);
      if ((ldr & 0xffc003ff) != 0xf9400211 || (add & 0xffc003ff) != 0x91000210 ||
          imm12(ldr) * 8 != imm12(add)) continue;
      auto branch = read<Word>(at + 12);
      if (branch == 0xd503219f && i + 20 <= plt.size) branch = read<Word>(at + 16);
      if (branch != 0xd61f0220) continue;
      const Word imm = (((page >> 5) & 0x7ffff) << 2) | ((page >> 29) & 3);
      const Address pc = plt.va + i;
      if (relative(pc & ~Address{4095}, extend(imm, 21) * 4096) + imm12(add) != slot) continue;
      require(!found, "GetInstance の PLT が複数あります");
      found = pc - (i && read<Word>(at - 4) == 0xd503245f ? 4 : 0);
    }
    require(found, "GetInstance の PLT を解決できません");
    return found;
  }

  // 公開関数の範囲を優先し、非公開関数はアンワインド表の先頭アドレスで区切る。
  std::pair<Address, Address> bounds(Address pc) const {
    Address begin = text.va, end = text.va + text.size;
    for (auto [first, last] : functions) {
      if (first <= pc && pc < last) return {first, last};
      if (last <= pc) begin = std::max(begin, last);
      if (first > pc) end = std::min(end, first);
    }
    for (const auto &s : sections) {
      if (name(sections[header.shstr], s.name) != ".eh_frame_hdr" || s.size < 12 ||
          read<Word>(s.offset) != 0x3b031b01) continue;
      const auto count = read<Word>(s.offset + 8);
      require(count <= (s.size - 12) / 8);
      for (Address i = 0; i < count; ++i) {
        const auto entry = relative(s.va, read<int32_t>(s.offset + 12 + i * 8));
        if (entry <= pc) begin = std::max(entry, begin);
        else { end = std::min(entry, end); break; }
      }
      return {begin, end};
    }
    // 関数表のない場合も、直近の復帰命令を越えて別関数の特徴を採用しない。
    const auto returns = [](Word w) {
      return (w & 0xfffffc1f) == 0xd65f0000 || w == 0xd65f0bff || w == 0xd65f0fff;
    };
    Address left = pc, right = pc + 4;
    while (left >= begin + 4 && pc - left < 16384 && !returns(code(left - 4))) left -= 4;
    while (right + 4 <= end && right - pc < 16384 && !returns(code(right))) right += 4;
    return {left, right};
  }

  Address cave(Address length, bool patched) const {
    const auto &p = segments[executable];
    require(p.filesz == p.memsz && p.filesz > (patched ? length : 0) && !(p.flags & 2));
    const auto originalSize = p.filesz - (patched ? length : 0);
    const Address start = p.offset + originalSize, va = p.va + originalSize;
    check(start, length);
    require(!((start | va) & 3) && va <= UINT64_MAX - length &&
            (va - 1) / 4096 == (va + length - 1) / 4096,
            "実行ページ末尾の余白が不足しています");
    auto separate = [&](Address offset, Address size) {
      require(!size || start + length <= offset || offset + size <= start, "余白が使用されています");
    };
    separate(0, header.phoff + header.phnum * sizeof(Segment));
    separate(header.shoff, header.shnum * sizeof(Section));
    for (const auto &other : segments) {
      if (&other == &p) continue;
      separate(other.offset, other.filesz);
      if (other.type == 1) {
        require(other.va + other.memsz <= va || other.va >= va + length);
        if (other.va > p.va) require(other.offset >= start + length, "次の PT_LOAD と重なります");
      }
    }
    Address last = p.offset;
    for (const auto &s : sections) {
      if (s.type != 8) separate(s.offset, s.size);
      if (!(s.flags & 2) || !s.size) continue;
      require(s.va + s.size <= va || s.va >= va + length);
      if (s.va >= p.va && s.va < va) last = std::max(last, s.offset + s.size);
    }
    // フックだけ元に戻された場合も、セクション外の古いコードを残して再拡張しない。
    require(last <= start && std::all_of(bytes.begin() + last, bytes.begin() + start,
                                         [](uint8_t b) { return !b; }), "実行領域の末尾が不正です");
    if (!patched) {
      require(std::all_of(bytes.begin() + start, bytes.begin() + start + length,
                          [](uint8_t b) { return !b; }), "未使用の余白がありません");
    }
    return va;
  }
};

constexpr Word strW = 0xb9000000, ldrW = 0xb9400000, ldrX = 0xf9400000;
constexpr Word ldpW = 0x29400000;
constexpr Word strB = 0x39000000, ldrB = 0x39400000, strH = 0x79000000;
constexpr Word strX = 0xf9000000, strS = 0xbd000000, addX = 0x91000000;
constexpr Word opcode(Word w) { return w & 0xffc00000; }
constexpr unsigned scale(Word op) { return 1u << (op >> 30); }
constexpr unsigned displacement(Word w) { return imm12(w) * scale(w); }
Word memory(Word op, unsigned reg, unsigned base, unsigned offset) {
  require(!(offset % scale(op)) && offset / scale(op) < 4096 && base < 32 && reg < 32);
  return op | ((offset / scale(op)) << 10) | (base << 5) | reg;
}
Word move(unsigned value, unsigned shift = 0, bool keep = false) {
  require(value <= 65535 && (shift == 0 || shift == 16));
  return (keep ? 0x72800001 : 0x52800001) | (value << 5) | (shift << 17);
}

struct Sat {
  unsigned object, first, second, third, fallback2Uw;
};
struct Mcx {
  unsigned config, count, tele2;
  unsigned first, second, skip, tele1, threshold, upper, wide, zoom;
  unsigned uw, wideEnable, wideThreshold, tele2Threshold, uwUpper, tele1Upper;
};
// 同じ初期化方式の SAT と MCX だけを組にする。
enum class Layout { ReloadObject, DirectObject, StackFlags };
struct Site {
  Address pc;
  Word original;
  std::optional<Sat> sat;
  Mcx mcx{};
  Layout layout = Layout::ReloadObject;
};

constexpr size_t satWords = 15, mcxWords = 44;
constexpr size_t v3SatWords = 12, v3McxWords = 32, v4McxWords = 46, v5McxWords = 47;
constexpr size_t stackSatWords = 14, stackMcxWords = 49;
// 従来の実行ページ末尾は退避値を含めて 192 バイトまで。
static_assert((mcxWords + 1) * sizeof(Word) <= 192);
constexpr unsigned policyOffset = 0xd0;
constexpr Word skipBit = 24, macroBit = 25;
constexpr Word ret = 0xd65f03c0;
Word testPolicy(Word bit, unsigned distance) {
  return 0x36000000 | (bit << 19) | (distance << 5);
}

// 合流後に x2 でポインタを照合する配置と、w8 で撮影モードを比較する配置。
// 生きているレジスタを退避し、元のロードまたは比較を復帰の直前に実行する。
Code inlineSat(const Site &site, Address va, Address plt) {
  const auto &s = *site.sat;
  const bool direct = site.layout == Layout::DirectObject;
  const unsigned keep = direct ? 2 : 8;
  const unsigned done = (direct ? satWords : stackSatWords) - 2;
  Code code{0xa9bf7be0 | keep, bl(va + 4, plt), memory(ldrX, 0, 0, policyOffset), 0xa8c17be0 | keep,
            testPolicy(macroBit, 3), memory(strW, 31, 31, s.fallback2Uw),
            0x14000000 | (done - 6), testPolicy(skipBit, done - 7), move(1)};
  if (direct) code.push_back(memory(strW, 1, rn(site.original), s.object));
  code.insert(code.end(), {memory(strW, 1, 31, s.first), memory(strW, 1, 31, s.second),
                           memory(strW, 1, 31, s.third), site.original, ret});
  return code;
}

// 広角の有効フラグを読む直前の合流点。超広角の集計済み件数とログ用引数を保護する。
// この配置は独立したスキップフラグがなく、純正の望遠無効時の上限は 10 倍未満。
Code stackMcx(const Site &site, Address va, Address plt) {
  constexpr unsigned done = stackMcxWords - 4, skip = 26;
  const auto &m = site.mcx;
  const auto cfg = m.config;
  return {0xa9bf23e4, 0xa9bf7be9, bl(va + 8, plt), memory(ldrX, 0, 0, policyOffset),
          0xf268041f, 0x54000000 | ((done - 5) << 5),
          memory(ldrW, 1, cfg, m.count), 0x7100103f, 0x54000001 | ((done - 8) << 5),
          testPolicy(macroBit, skip - 9),
          memory(ldrB, 1, cfg, m.uw), 0x34000001 | ((done - 11) << 5),
          memory(strB, 31, cfg, m.wideEnable), memory(strH, 31, cfg, m.tele1),
          move(0x447a, 16), memory(strW, 1, cfg, m.wideThreshold),
          memory(strW, 1, cfg, m.threshold), memory(strW, 1, cfg, m.tele2Threshold),
          move(0x42c8, 16), memory(strW, 1, cfg, m.uwUpper),
          // 合流前に通過した純正のフォールバック無効化を再現する。
          memory(strW, 31, cfg, 0x14c), memory(strW, 31, cfg, 0x19c), memory(strW, 31, cfg, 0x1ec),
          0x12800c41, memory(strW, 1, cfg, 0xe4), 0x14000000 | (done - 25),
          memory(ldrB, 1, cfg, m.wideEnable), 0x34000001 | ((done - (skip + 1)) << 5),
          memory(ldrB, 1, cfg, m.tele1), 0x34000001 | ((done - (skip + 3)) << 5),
          memory(ldrB, 1, cfg, m.tele2), 0x34000001 | ((done - (skip + 5)) << 5),
          move(0x103), addX | (m.first << 10) | (cfg << 5) | 2, memory(strH, 1, 2, 0),
          addX | (m.second << 10) | (cfg << 5) | 2, memory(strH, 1, 2, 0),
          memory(strB, 31, cfg, m.tele1), move(0xf99a), move(0x4479, 16, true),
          memory(strW, 1, cfg, m.threshold), 0x12b7dc01, memory(strW, 1, cfg, m.upper),
          move(0x4120, 16), memory(strW, 1, cfg, m.zoom),
          0xa8c17be9, 0xa8c123e4, site.original, ret};
}

Code trampoline(const Site &site, Address va, Address plt) {
  if (site.sat && site.layout != Layout::ReloadObject) return inlineSat(site, va, plt);
  if (site.layout == Layout::StackFlags) return stackMcx(site, va, plt);
  const auto policy = memory(ldrX, 0, 0, policyOffset);
  if (site.sat) {
    const auto &s = *site.sat;
    // 合流点のロード先 rt(site.original) は全経路共通の ArcsoftSATWrapper*。
    // findSat が saved(rt(site.original)) を確認するため、GetInstance@plt の呼び出し後も保持される。
    // 50MP 分岐の局所レジスタ rn(obj) は通常経路では this が未設定なので、書き込み先に使わない。
    // 合流点のロードを先に実行し、CFI が参照する x9 と戻り先を保護する。
    // スタック上の初期化引数は必ず SP の復元後に書き換える。
    return {site.original, 0xa9bf7be9, bl(va + 8, plt), policy, 0xa8c17be9,
            testPolicy(macroBit, 8 - 5), memory(strW, 31, 31, s.fallback2Uw), ret,
            testPolicy(skipBit, satWords - 1 - 8), move(1),
            memory(strW, 1, rt(site.original), s.object), memory(strW, 1, 31, s.first),
            memory(strW, 1, 31, s.second), memory(strW, 1, 31, s.third), ret};
  }
  const auto &m = site.mcx;
  const auto cfg = m.config;
  constexpr unsigned done = mcxWords - 2;
  constexpr unsigned skip = 22;
  // 奇数かつ 255 を超える変位は STURH に入らないので、x2 に実効アドレスを作る。
  auto address = [cfg](unsigned offset) {
    require(offset < 4096);
    return addX | (offset << 10) | (cfg << 5) | 2;
  };
  // どちらのビットもない場合と 4 眼未満の場合は元の LDP に戻る。
  return {0xf81f0ffe, bl(va + 4, plt), policy, 0xf84107fe,
          0xf268041f, 0x54000000 | ((done - 5) << 5),
          memory(ldrW, 1, cfg, m.count), 0x7100103f, 0x5400000b | ((done - 8) << 5),
          // 50MP では 3 倍が無効でもマクロを優先し、超広角が無効な 200MP では純正に戻す。
          testPolicy(macroBit, skip - 9),
          memory(ldrB, 1, cfg, m.uw), 0x34000001 | ((done - 11) << 5),
          // 広角と両望遠を無効にし、推奨カメラの再選択でも超広角を維持する。
          memory(strB, 31, cfg, m.wideEnable), memory(strH, 31, cfg, m.tele1),
          move(0x447a, 16), memory(strW, 1, cfg, m.wideThreshold),
          memory(strW, 1, cfg, m.threshold), memory(strW, 1, cfg, m.tele2Threshold),
          move(0x42c8, 16), memory(strW, 1, cfg, m.uwUpper),
          // 復帰直後の ORR を非ゼロにし、純正の全フォールバック無効化処理を通す。
          0x52800020u | rt(site.original), ret,
          // 3 倍スキップには両方の望遠レンズが必要。
          memory(ldrB, 1, cfg, m.tele1), 0x34000001 | ((done - (skip + 1)) << 5),
          memory(ldrB, 1, cfg, m.tele2), 0x34000001 | ((done - (skip + 3)) << 5),
          move(0x103), address(m.first), memory(strH, 1, 2, 0),
          address(m.second), memory(strH, 1, 2, 0),
          move(1), memory(strW, 1, cfg, m.skip), memory(strB, 31, cfg, m.tele1),
          move(0x447a, 16), memory(strW, 1, cfg, m.threshold),
          // フォールバックの終了境界を超える 15 倍を 1 命令で設定する。
          move(0x4170, 16), memory(strW, 1, cfg, m.upper),
          move(0x4000, 16), memory(strW, 1, cfg, m.wide),
          move(0x4120, 16), memory(strW, 1, cfg, m.zoom), site.original, ret};
}

// 旧版の照合専用。SAT は v3 のみ、MCX は v3 から v5 までを扱う。
Code previousTrampoline(const Site &site, Address va, Address plt, size_t words) {
  const auto policy = memory(ldrX, 0, 0, policyOffset);
  if (site.sat) {
    const auto &s = *site.sat;
    return {site.original, 0xa9bf7be9, bl(va + 8, plt), policy, 0xa8c17be9,
            testPolicy(skipBit, v3SatWords - 1 - 5), move(1),
            memory(strW, 1, rt(site.original), s.object), memory(strW, 1, 31, s.first),
            memory(strW, 1, 31, s.second), memory(strW, 1, 31, s.third), ret};
  }
  const auto &m = site.mcx;
  const auto cfg = m.config;
  const unsigned done = words - 2;
  auto address = [cfg](unsigned offset) {
    require(offset < 4096);
    return addX | (offset << 10) | (cfg << 5) | 2;
  };
  if (words == v5McxWords) {
    // v5 は 10 倍で超広角から 3 倍望遠へ切り替える。
    constexpr unsigned skip = 27;
    return {0xf81f0ffe, bl(va + 4, plt), policy, 0xf84107fe,
            0xf268041f, 0x54000000 | ((done - 5) << 5),
            memory(ldrW, 1, cfg, m.count), 0x7100103f, 0x5400000b | ((done - 8) << 5),
            memory(ldrB, 1, cfg, m.tele1), 0x34000001 | ((done - 10) << 5),
            testPolicy(macroBit, skip - 11),
            memory(ldrB, 1, cfg, m.uw), 0x34000001 | ((done - 13) << 5),
            memory(strB, 31, cfg, m.wideEnable), memory(strB, 31, cfg, m.tele2),
            move(0x447a, 16), memory(strW, 1, cfg, m.wideThreshold), memory(strW, 1, cfg, m.tele2Threshold),
            move(0x411f, 16), memory(strW, 1, cfg, m.threshold),
            move(0x4140, 16), memory(strW, 1, cfg, m.uwUpper),
            move(0x42c8, 16), memory(strW, 1, cfg, m.tele1Upper),
            0x52800020u | rt(site.original), ret,
            memory(ldrB, 1, cfg, m.tele2), 0x34000001 | ((done - (skip + 1)) << 5),
            move(0x103), address(m.first), memory(strH, 1, 2, 0),
            address(m.second), memory(strH, 1, 2, 0),
            move(1), memory(strW, 1, cfg, m.skip), memory(strB, 31, cfg, m.tele1),
            move(0x447a, 16), memory(strW, 1, cfg, m.threshold),
            move(0x4170, 16), memory(strW, 1, cfg, m.upper),
            move(0x4000, 16), memory(strW, 1, cfg, m.wide),
            move(0x4120, 16), memory(strW, 1, cfg, m.zoom), site.original, ret};
  }
  if (words == v4McxWords) {
    // v4 のマクロは純正の 3 倍切替閾値を維持し、超広角の上限を 4 倍にする。
    constexpr unsigned skip = 25;
    return {0xf81f0ffe, bl(va + 4, plt), policy, 0xf84107fe,
            0xf268041f, 0x54000000 | ((done - 5) << 5),
            memory(ldrW, 1, cfg, m.count), 0x7100103f, 0x5400000b | ((done - 8) << 5),
            memory(ldrB, 1, cfg, m.tele1), 0x34000001 | ((done - 10) << 5),
            testPolicy(macroBit, skip - 11),
            memory(ldrB, 1, cfg, m.uw), 0x34000001 | ((done - 13) << 5),
            memory(strB, 31, cfg, m.wideEnable), memory(strB, 31, cfg, m.tele2),
            move(0x447a, 16), memory(strW, 1, cfg, m.wideThreshold), memory(strW, 1, cfg, m.tele2Threshold),
            move(0x4080, 16), memory(strW, 1, cfg, m.uwUpper),
            move(0x42c8, 16), memory(strW, 1, cfg, m.tele1Upper),
            0x52800020u | rt(site.original), ret,
            memory(ldrB, 1, cfg, m.tele2), 0x34000001 | ((done - (skip + 1)) << 5),
            move(0x103), address(m.first), memory(strH, 1, 2, 0),
            address(m.second), memory(strH, 1, 2, 0),
            move(1), memory(strW, 1, cfg, m.skip), memory(strB, 31, cfg, m.tele1),
            move(0x447a, 16), memory(strW, 1, cfg, m.threshold),
            move(0xffff), move(0x416f, 16, true), memory(strW, 1, cfg, m.upper),
            move(0x4000, 16), memory(strW, 1, cfg, m.wide),
            move(0x4120, 16), memory(strW, 1, cfg, m.zoom), site.original, ret};
  }
  require(words == v3McxWords);
  return {0xf81f0ffe, bl(va + 4, plt), policy, 0xf84107fe, testPolicy(skipBit, done - 4),
          memory(ldrW, 1, cfg, m.count), 0x7100103f, 0x5400000b | ((done - 7) << 5),
          memory(ldrB, 1, cfg, m.tele1), 0x34000001 | ((done - 9) << 5),
          memory(ldrB, 1, cfg, m.tele2), 0x34000001 | ((done - 11) << 5),
          move(0x103), address(m.first), memory(strH, 1, 2, 0),
          address(m.second), memory(strH, 1, 2, 0),
          move(1), memory(strW, 1, cfg, m.skip), memory(strB, 31, cfg, m.tele1),
          move(0xf99a), move(0x4479, 16, true), memory(strW, 1, cfg, m.threshold),
          move(0xffff), move(0x416f, 16, true), memory(strW, 1, cfg, m.upper),
          move(0x4000, 16), memory(strW, 1, cfg, m.wide),
          move(0x4120, 16), memory(strW, 1, cfg, m.zoom), site.original, ret};
}

// BL の飛び先から実行セグメント末尾までが既知の命令列と退避値の長さに一致するか調べる。
size_t patchedWords(const Segment &p, Address target, bool sat) {
  if (target < p.va || target >= p.va + p.filesz) return 0;
  const Address length = p.va + p.filesz - target;
  if (length % sizeof(Word)) return 0;
  const auto words = length / sizeof(Word) - 1;
  const bool known = sat ? words == satWords || words == stackSatWords || words == v3SatWords
                         : words == mcxWords || words == stackMcxWords || words == v5McxWords ||
                           words == v4McxWords || words == v3McxWords;
  return known ? words : 0;
}

// フック点の BL を辿り、上書きされた元命令を取り出す。通常の関数呼び出しは除外する。
Word originalAt(const Elf &elf, Address pc, bool sat, bool trailing = false) {
  const auto w = elf.code(pc);
  if (!call(w)) return w;
  const auto &p = elf.segments[elf.executable];
  const Address target = called(pc, w);
  const auto words = patchedWords(p, target, sat);
  if (!words) return w;
  return elf.read<Word>(p.offset + (target - p.va) + (sat && !trailing ? 0 : (words - 2) * sizeof(Word)));
}

bool policyLoad(const Elf &elf, Address begin, Address end, bool requireLong = false) {
  for (Address pc = begin; pc + 8 <= end; pc += 4) {
    const auto w = elf.code(pc);
    if (!call(w) || called(pc, w) != elf.getInstance) continue;
    const auto load = elf.code(pc + 4);
    if (rn(load) == 0 && displacement(load) == policyOffset &&
        ((!requireLong && opcode(load) == ldrW && rt(load) == 0) || (opcode(load) == ldrX && rt(load) != 31)))
      return true;
  }
  return false;
}

// 定数やレジスタの並びは関数内の命令で照合し、ファイル内の絶対位置には依存しない。
bool matches(const Elf &elf, Address at, std::initializer_list<Word> pattern) {
  for (auto w : pattern) {
    if (elf.code(at) != w) return false;
    at += 4;
  }
  return true;
}

void findDirectSat(const Elf &elf, Address pc, std::vector<Site> &sites) {
  // x28 が全経路で本体を保持し、50MP 分岐だけが 3 個のスタック引数を同時に立てる。
  const auto hook = pc + 28;
  if (pc < elf.text.va + 16 || hook + 40 > elf.text.va + elf.text.size ||
      !matches(elf, pc, {0x52800036, memory(strW, 22, 28, 0xa0), memory(strW, 22, 31, 0x3e4),
                         memory(strW, 22, 31, 0x3f4), memory(strW, 22, 31, 0x404),
                         0x5280002c, memory(strW, 12, 31, 0x40c)})) return;
  const auto [begin, end] = elf.bounds(pc);
  if (pc < begin + 16 || hook + 40 > end || !policyLoad(elf, begin, pc) ||
      !matches(elf, pc - 16, {0x34000136, 0xf9400281, 0xeb02003f}) ||
      (elf.code(pc - 4) & 0xff00001f) != 0x54000001 ||
      !matches(elf, hook + 4, {0x340000aa, 0x52800024, 0xb9009b9f, 0xb90497e4, 0xb900d7e4,
                               0x34000055, 0xb9009b9f, 0xf9400281, 0xeb02003f})) return;
  const auto original = originalAt(elf, hook, true, true);
  if (original != memory(ldrW, 10, 28, 0xb0)) return;
  sites.push_back({hook, original, Sat{0xa0, 0x3e4, 0x3f4, 0x404, 0x40c}, {}, Layout::DirectObject});
}

void findStackSat(const Elf &elf, Address pc, std::vector<Site> &sites) {
  // ピンチ・ボタン・フォールバックの各フラグがスタックにだけ存在する配置。
  if (pc < elf.text.va + 4 || pc + 40 > elf.text.va + elf.text.size ||
      !matches(elf, pc - 4, {0x340000b8, 0x52800020, memory(strW, 0, 31, 0x40c),
                             memory(strW, 0, 31, 0x41c), memory(strW, 0, 31, 0x42c),
                             0x52800023, memory(strW, 3, 31, 0x434), 0xf94037f6, 0xb94182c7})) return;
  const auto [begin, end] = elf.bounds(pc);
  const auto conditional = elf.code(pc + 32), branch = elf.code(pc + 36);
  if (pc < begin + 4 || pc + 40 > end || (conditional & 0xff00001f) != 0x35000007 ||
      (branch >> 26) != 5) return;
  // 2 本の分岐の片方だけを変更すると一部の撮影モードが漏れるため、合流後の比較を選ぶ。
  const auto join = called(pc + 36, branch);
  if (join < begin + 28 || join + 20 > pc || relative(pc + 32, extend(conditional >> 5, 19) * 4) != join - 16 ||
      !matches(elf, join - 28, {0xf94037f6, 0xb94182c7, 0x340000a7, 0x5280002f, 0xb900aadf,
                                0xb904bfef, 0xb900ffef, 0x34000055, 0xb900aadf}) ||
      (elf.code(join + 12) & 0xff00001f) != 0x54000001 || !call(elf.code(join + 16)) ||
      !policyLoad(elf, begin, join)) return;
  const auto original = originalAt(elf, join + 8, true, true);
  if (original != 0x71000d1f) return;
  sites.push_back({join + 8, original, Sat{0, 0x40c, 0x41c, 0x42c, 0x434}, {}, Layout::StackFlags});
}

// ADRP と LDR Q が参照する読み取り専用の定数を ELF 内で解決する。
bool vectorConstant(const Elf &elf, Address pagePc, Address loadPc, unsigned base, unsigned dest,
                    std::array<Word, 4> expected) {
  const auto page = elf.code(pagePc), load = elf.code(loadPc);
  if ((page & 0x9f00001f) != (0x90000000 | base) ||
      (load & 0xffc003ff) != (0x3dc00000 | (base << 5) | dest)) return false;
  const Word imm = (((page >> 5) & 0x7ffff) << 2) | ((page >> 29) & 3);
  const auto va = relative(pagePc & ~Address{4095}, extend(imm, 21) * 4096) + imm12(load) * 16;
  const auto &p = elf.segments[elf.load(va, sizeof(expected), 4)];
  return p.flags == 4 && elf.read<decltype(expected)>(p.offset + (va - p.va)) == expected;
}

constexpr std::array<Word, 4> nearRanges{0x3f19999a, 0x3ffffff8, 0x3f19999a, 0x40666662};
constexpr std::array<Word, 4> farRanges{0x40000000, 0x416fffff, 0x40666666, 0x42c83333};

// 初期化と開閉範囲の設定が別ブロックの配置。従来の連続書き込みの条件は緩めない。
bool splitSkipBlock(const Elf &elf, Address begin, Address hook, Mcx &m) {
  if (m.config != 19 || hook < begin + 0x138 ||
      !policyLoad(elf, elf.text.va, elf.text.va + elf.text.size, true)) return false;
  // 3 倍・5 倍の切替閾値を組み立てる経路から、同じ合流点に入ることを確認する。
  const auto setup = hook - 0x138;
  if (setup < begin || !matches(elf, setup, {
          0x529fffc4, 0x52866665, 0x72a813e4, 0x72a85905, 0xb9402a7b, 0x529fff86,
          0x3940c347, 0x72a807e6, 0x1e27009c, 0x1e2700bd, 0xd2933345, 0x7100277f,
          0xf2a7e325, 0xf2dffde5, 0xb9009a66, 0xf2e7efe5, 0x1e3c0fbe, 0xf9004a65,
          0xbd009e7e, 0x36180767})) return false;
  // T1 を無効にし、フォールバックの 2 組を T2 と広角に振り替える分岐を探す。
  Address ranges = 0;
  for (auto at = begin + 20; at + 72 <= setup; at += 4) {
    if (!matches(elf, at, {0x9106066f, 0x5280206b, 0x529f334d, 0x91074670, 0x5280002c,
                           0x72a88f2d, 0x790001eb, 0x52a8240e, 0x5280004f, 0x5280fa08,
                           0x7900020b, 0xb900326c, 0xb9009a6d, 0xb901da6e, 0x39028a7f,
                           0x3901626f, 0x7901e268})) continue;
    const auto branch = elf.code(at + 68);
    const auto zero = elf.code(at - 16);
    if (ranges || (branch >> 26) != 5 || (zero & 0xff00001f) != 0x34000000 ||
        elf.code(at - 20) != memory(ldrW, 0, 19, 0x40) ||
        !matches(elf, at - 12, {0xf9400261, 0xeb18003f})) return false;
    const auto join = called(at + 68, branch);
    if (join <= at + 68 || join != relative(at - 16, extend(zero >> 5, 19) * 4)) return false;
    ranges = join + 12;
  }
  if (!ranges || ranges + 0x80 > setup || !matches(elf, ranges - 12, {0xf9400261, 0xeb18003f}) ||
      !vectorConstant(elf, ranges, ranges + 12, 13, 0, nearRanges) ||
      !vectorConstant(elf, ranges + 4, ranges + 16, 14, 1, farRanges) ||
      elf.code(ranges + 24) != 0xad038660 ||
      !matches(elf, ranges + 0x68, {0x39428a61, 0x350000a1, 0x12b7d216, 0x52a80002,
                                    0xb9007e76, 0xb9008a62})) return false;
  m.first = 0x181;
  m.second = 0x1d1;
  m.skip = 0x30;
  m.tele1 = 0xa2;
  m.threshold = 0x98;
  m.upper = 0x7c;
  m.wide = 0x88;
  m.zoom = 0x1d8;
  return true;
}

void findStackMcx(const Elf &elf, Address pc, std::vector<Site> &sites) {
  // 別々の経路で超広角を数えた後、広角・T1・T2 の集計がここに合流する。
  if (pc < elf.text.va + 0x170 || pc + 0xc4 > elf.text.va + elf.text.size ||
      elf.code(pc + 4) != 0x34000078 || originalAt(elf, pc, false) != 0x39424678) return;
  const auto [begin, end] = elf.bounds(pc);
  if (pc < begin + 0x170 || pc + 0xc4 > end ||
      !matches(elf, pc - 20, {0x39424266, 0x39414669, 0x34000066, 0x11000529, 0x39014669}) ||
      !matches(elf, pc + 4, {0x34000078, 0x11000529, 0x39014669, 0x39424a6b,
                             0x3400006b, 0x11000529, 0x39014669, 0x39424e6a,
                             0x3400006a, 0x11000529, 0x39014669, 0xb9402663}) ||
      !matches(elf, pc + 0x90, {0x12800c45, 0xb9014e7f, 0xb9019e7f, 0xb901ee7f, 0xb900e665,
                                0xb9404267, 0x35fffa27, 0xb9019e7f, 0xb901ee7f, 0x39424266,
                                0x39414669, 0x35fff9e6, 0x17ffffd0})) return;
  // 3 倍・5 倍の切替閾値、T1 無効時の広角上限と 2 個の STURH の実効位置を確認する。
  const auto ranges = pc - 0x170, thresholds = pc - 0x118;
  if (!vectorConstant(elf, ranges, ranges + 12, 14, 0, nearRanges) ||
      !vectorConstant(elf, ranges + 4, ranges + 16, 15, 1, farRanges) ||
      !matches(elf, ranges + 24, {0xad030660, 0x54000100, 0x71009c9f, 0x54000141,
                                  0x39424a70, 0x35000110, 0x12b7dc11, 0xb9006e71}) ||
      !vectorConstant(elf, thresholds, thresholds + 8, 16, 0,
                      {0x3f19999a, 0x3f7fffef, 0x403ffffc, 0x409ffffe}) ||
      !matches(elf, thresholds + 12, {0x3d802260, 0x54000640, 0x71009c9f, 0x540000c1,
                                      0x39424a61, 0x35000081, 0x529f3342, 0x72a88f22, 0xb9008a62}) ||
      !matches(elf, pc - 0xc8, {0x529f334c, 0x91048268, 0x5280206b, 0x52a8240a, 0x72a88f2c,
                                0x39024a7f, 0x7805110b, 0x780a110b, 0xb901ca6a, 0xb9008a6c, 0x17ffffc9}) ||
      !policyLoad(elf, elf.text.va, elf.text.va + elf.text.size, true)) return;
  const Mcx m{19, 0x24, 0x93, 0x171, 0x1c1, 0, 0x92, 0x88, 0x6c, 0, 0x1c8,
              0x90, 0x91, 0x84, 0x8c, 0x64, 0x74};
  sites.push_back({pc, 0x39424678, std::nullopt, m, Layout::StackFlags});
}

void findSat(const Elf &elf, Address pc, std::vector<Site> &sites) {
  const auto reg = rt(elf.code(pc));
  if (reg == 31 || pc + 24 > elf.text.va + elf.text.size) return;
  const auto obj = elf.code(pc + 4), a = elf.code(pc + 8), b = elf.code(pc + 12), c = elf.code(pc + 16);
  // rn(obj) は 50MP 分岐の命令パターンの照合にだけ使う。
  if (!saved(rn(obj)) || rn(obj) == reg || rn(a) != 31 || rn(b) != 31 || rn(c) != 31) return;
  for (auto w : {obj, a, b, c}) if (opcode(w) != strW || rt(w) != reg) return;
  Sat sat{displacement(obj), displacement(a), displacement(b), displacement(c), 0};
  if (sat.object != 0xa0 || sat.first != 0x3f4 || sat.second != 0x404 || sat.third != 0x414) return;
  const auto [begin, end] = elf.bounds(pc);
  if (!policyLoad(elf, begin, end)) return;
  for (Address hook = pc + 20; hook <= pc + 20 + 8 * 4 && hook + 4 <= end; hook += 4) {
    const auto fallback = elf.code(hook - 4);
    if (opcode(fallback) != strW || rn(fallback) != 31 || displacement(fallback) != 0x41c) continue;
    sat.fallback2Uw = displacement(fallback);
    const auto w = originalAt(elf, hook, true);
    if (opcode(w) == ldrX && rn(w) == 31 && saved(rt(w)) && displacement(w) + 8 <= sat.first)
      sites.push_back({hook, w, sat});
  }
}

// 50MP 分岐で構成される整数値と、構造体から計算したアドレスを区別して追跡する。
struct Registers {
  using Value = std::optional<Word>;
  std::array<Value, 32> values{}, addresses{}, floats{};

  void update(Word w, unsigned cfg) {
    const unsigned dest = rt(w);
    if (call(w) || (w & 0xfc000000) == 0x14000000) {
      *this = {};
      return;
    }
    if (opcode(w) == strW || opcode(w) == strB || opcode(w) == strH ||
        opcode(w) == strX || opcode(w) == strS || dest == 31) return;
    if ((w & 0xffe01fe0) == 0x1e201000) {
      // FMOV の 8 ビット即値を単精度のビット列へ展開する。
      const Word imm = (w >> 13) & 255;
      floats[dest] = ((imm & 128) << 24) | ((imm & 64) ? 0x3e000000 : 0x40000000) |
                     ((imm & 63) << 19);
      return;
    }
    if ((w & 0xfffffc00) == 0x1e270000) {
      floats[dest] = values[rn(w)];
      return;
    }
    if (opcode(w) == 0xbd400000) {
      floats[dest].reset();
      return;
    }
    Value value, address;
    const Word shift = ((w >> 21) & 1) * 16;
    const Word part = ((w >> 5) & 0xffff) << shift;
    switch (w & 0xffc00000) {
      case 0x52800000: value = part; break;
      case 0x12800000: value = ~part; break;
      case 0x72800000:
        if (values[dest]) value = (*values[dest] & ~(0xffffu << shift)) | part;
        break;
      case addX:
        if (rn(w) == cfg) address = imm12(w);
        break;
      case 0x32000000: {
        // WZR に対する ORR 即値も MOV の別表記として扱う。
        const auto ones = (w >> 10) & 63;
        if (rn(w) == 31 && ones < 31)
          value = std::rotr((Word{2} << ones) - 1, int(rm(w)));
        break;
      }
      default:
        if ((w & 0xffe0ffe0) == 0x2a0003e0) value = values[rm(w)];
        break;
    }
    values[dest] = value;
    addresses[dest] = address;
  }
};

bool skipBlock(const Elf &elf, Address begin, Address end, Mcx &result) {
  // 部分一致したフィールドを別の探索範囲に持ち越さない。
  Mcx m = result;
  Registers regs;
  unsigned matches = 0;
  Address first = 0;
  for (Address pc = begin; pc + 4 <= end; pc += 4) {
    const Word w = elf.code(pc);
    const auto op = opcode(w), r = rt(w), base = rn(w);
    const auto value = op == strS ? regs.floats[r] : regs.values[r];
    unsigned offset = displacement(w);
    unsigned *field = nullptr;
    if (op == strH && value == 0x103 && regs.addresses[base]) {
      offset += *regs.addresses[base];
      if (offset == 0x181) field = &m.first;
      if (offset == 0x1d1) field = &m.second;
    }
    if (base == m.config) {
      if (op == strB && r == 31 && offset == 0xa2) field = &m.tele1;
      if (op == strW && offset == 0x30 && value == 1) field = &m.skip;
      if (op == strW || op == strS) {
        if (offset == 0x98 && value == 0x4479f99a) field = &m.threshold;
        if (offset == 0x7c && value == 0x416fffff) field = &m.upper;
        if (offset == 0x88 && value == 0x40000000) field = &m.wide;
        if (offset == 0x1d8 && value == 0x41200000) field = &m.zoom;
      }
    }
    if (field) {
      if (*field) return false;
      *field = offset;
      if (matches == 0) first = pc;
      ++matches;
      if (pc - first > 40 * 4) return false;
    }
    regs.update(w, m.config);
  }
  if (matches != 8) return false;
  result = m;
  return true;
}

bool thresholds(const Elf &elf, Address begin, Address hook, Mcx &m) {
  bool boundary = false;
  std::array<bool, 32> high{};
  for (auto pc = std::max(begin, hook - std::min<Address>(hook, 128 * 4)); pc < hook; pc += 4) {
    const auto w = elf.code(pc);
    if (rn(w) == m.config) {
      // 64 ビットの一括書き込みの上位側が広角の閾値。
      if (opcode(w) == strX && displacement(w) == 0x90) m.wideThreshold = displacement(w) + 4;
      if (opcode(w) == strW && displacement(w) == 0x98 && high[rt(w)]) boundary = true;
      if (opcode(w) == strS && displacement(w) == 0x9c) m.tele2Threshold = displacement(w);
    }
    if (call(w)) high.fill(false);
    if (opcode(w) != strW && opcode(w) != strX && opcode(w) != strS)
      high[rt(w)] = (w & ~31u) == (0x72a00000u | (0x403f << 5)) && rt(w) != 31;
  }
  return m.wideThreshold == 0x94 && boundary && m.tele2Threshold == 0x9c;
}

void findMcx(const Elf &elf, Address pc, std::vector<Site> &sites) {
  const auto combine = elf.code(pc + 4), zero = elf.code(pc + 8);
  if ((combine & 0xffe0fc00) != 0x2a000000 || rt(combine) == 31 ||
      (zero & 0xff000000) != 0x34000000 || rt(zero) != rt(combine)) return;
  const auto ldp = originalAt(elf, pc, false);
  if ((ldp & 0xffff8000) != (ldpW | (0x4c / 4 << 15)) || !saved(rn(ldp))) return;
  const auto cfg = rn(ldp), a = rt(ldp), b = (ldp >> 10) & 31;
  // 復帰時のロードやマクロ用の MOV で戻り先の x30 を壊さない。
  if (a == b || a >= 30 || b >= 30 || a == cfg || b == cfg) return;
  if (rn(combine) != a || rm(combine) != b || rt(combine) == cfg) return;
  const auto [begin, end] = elf.bounds(pc);
  Mcx m{};
  m.config = cfg;
  if (pc + 32 > end || !thresholds(elf, begin, pc, m)) return;
  const auto target = relative(pc + 8, extend(zero >> 5, 19) * 4);
  // マクロが利用する純正の無効化経路と、そこを飛び越す分岐を照合する。
  const auto lux = elf.code(pc + 12);
  if (target < pc + 32 || target >= end || (lux & ~31u) != 0x12800c40u ||
      rt(lux) == 31 || rt(lux) == cfg ||
      elf.code(pc + 16) != memory(strW, 31, cfg, 0x15c) ||
      elf.code(pc + 20) != memory(strW, 31, cfg, 0x1ac) ||
      elf.code(pc + 24) != memory(strW, 31, cfg, 0x1fc) ||
      elf.code(pc + 28) != memory(strW, rt(lux), cfg, 0xf4)) return;

  std::array<unsigned, 4> flags{};
  unsigned enabled = 0;
  // カメラ数は合流点の前後、各カメラの有効フラグは合流後だけで確認する。
  const auto first = std::max(begin, pc - std::min<Address>(pc, 96 * 4));
  const auto last = std::min(end - 4, pc + 96 * 4);
  for (auto at = first; at <= last; at += 4) {
    const auto w = elf.code(at);
    if (rn(w) != cfg || rt(w) == 31) continue;
    const auto op = opcode(w);
    if (((op == ldrW || op == strW) && displacement(w) == 0x24) ||
        (op == ldpW && ((w >> 15) & 0x7f) * 4 == 0x24))
      m.count = 0x24;
    if (at >= pc + 32 && op == ldrB && enabled < flags.size() && displacement(w) == 0xa0 + enabled)
      flags[enabled++] = displacement(w);
  }
  if (enabled != flags.size() || !m.count) return;
  m.uw = flags[0];
  m.wideEnable = flags[1];
  m.tele2 = flags[3];
  // 50MP 分岐が合流点の前後どちらにある配置も扱う。
  auto layout = Layout::ReloadObject;
  if (!skipBlock(elf, std::max(begin, pc - std::min<Address>(pc, 400 * 4)), pc, m) &&
      !skipBlock(elf, pc + 32, std::min(end, pc + 320 * 4), m)) {
    if (!splitSkipBlock(elf, begin, pc, m)) return;
    layout = Layout::DirectObject;
  }
  // STRH で両望遠だけを同時に無効化できるように、読み出し位置と整列・隣接を確認する。
  if (m.tele1 != flags[2] || m.tele2 != flags[3] || m.tele1 % 2 != 0 || m.tele2 != m.tele1 + 1) return;
  // 各レンズの開閉範囲は下限・上限の 8 バイト組、切替閾値は 4 バイト刻み。
  if (m.threshold != m.wideThreshold + 4 ||
      m.tele2Threshold != m.threshold + 4 || m.wide != m.upper + 12) return;
  m.uwUpper = m.upper - 8;
  m.tele1Upper = m.wide - 4;
  if (m.uwUpper != 0x74 || m.tele1Upper != 0x84) return;
  sites.push_back({pc, ldp, std::nullopt, m, layout});
}

Site locate(const Elf &elf) {
  std::vector<Site> sites;
  const auto end = elf.text.va + elf.text.size;
  for (auto pc = elf.text.va; pc + 12 <= end; pc += 4) {
    const auto w = elf.code(pc);
    if ((w & ~31u) == 0x52800020) findSat(elf, pc, sites);
    if (w == 0x52800036) findDirectSat(elf, pc, sites);
    if (w == 0x52800020) findStackSat(elf, pc, sites);
    if (w == 0x39424678 || call(w)) findStackMcx(elf, pc, sites);
    if ((w & 0xffff8000) == 0x29498000 || call(w)) findMcx(elf, pc, sites);
    require(sites.size() <= 1, "フック候補が複数あります");
  }
  require(!sites.empty(), "対応する HAL の命令列を特定できません");
  return sites.front();
}

Site process(Bytes &data, bool verifyOnly, bool identify = false) {
  Elf elf(data);
  const auto site = locate(elf);
  const auto instruction = elf.code(site.pc);
  const bool patched = call(instruction);
  require(patched || !verifyOnly, "パッチ未適用です");
  auto p = elf.segments[elf.executable];
  const auto currentWords = site.layout == Layout::StackFlags
                                ? (site.sat ? stackSatWords : stackMcxWords)
                                : (site.sat ? satWords : mcxWords);
  const auto words = patched ? patchedWords(p, called(site.pc, instruction), site.sat.has_value())
                             : currentWords;
  require(words != 0);
  const bool previous = words != currentWords;
  require(!previous || (site.layout == Layout::ReloadObject &&
          (site.sat ? words == v3SatWords : words == v3McxWords || words == v4McxWords || words == v5McxWords)),
          "初期化方式とパッチの版が一致しません");
  // RET 直後の 1 ワードに元命令の反転値を保存し、別の有効なロードへの改変も検出する。
  const auto length = (words + 1) * 4;
  const auto va = elf.cave(length, patched);
  const auto branch = bl(site.pc, va);
  auto expected = previous ? previousTrampoline(site, va, elf.getInstance, words)
                           : trampoline(site, va, elf.getInstance);
  require(expected.size() == words);
  expected.push_back(~site.original);
  const auto offset = p.offset + (va - p.va);
  if (patched) {
    require(called(site.pc, instruction) == va && instruction == branch &&
            !std::memcmp(data.data() + offset, expected.data(), length),
            "フックまたはトランポリンが一致しません");
    require(!previous || !verifyOnly || identify, "旧版のパッチです");
    if (previous && !verifyOnly) {
      // 入力ファイルには触れず、メモリ上で純正の配置に戻して新版の余白も検査する。
      elf.write(elf.text.offset + (site.pc - elf.text.va), site.original);
      std::memset(data.data() + offset, 0, length);
      p.filesz -= length;
      p.memsz -= length;
      elf.write(elf.header.phoff + elf.executable * sizeof(Segment), p);
      return process(data, false);
    }
    return site;
  }
  elf.write(elf.text.offset + (site.pc - elf.text.va), branch);
  std::memcpy(data.data() + offset, expected.data(), length);
  p.filesz += length;
  p.memsz += length;
  elf.write(elf.header.phoff + elf.executable * sizeof(Segment), p);
  return site;
}

Bytes readFile(const char *path) {
  std::ifstream file(path, std::ios::binary | std::ios::ate);
  auto length = file.tellg();
  require(length > 0 && length <= 256 * 1024 * 1024, "ファイルを読み込めません");
  Bytes data(static_cast<size_t>(length));
  require(bool(file.seekg(0).read(reinterpret_cast<char *>(data.data()), length)));
  return data;
}

bool writeAll(int fd, const Bytes &data) {
  size_t offset = 0;
  while (offset < data.size()) {
    const auto written = ::write(fd, data.data() + offset, data.size() - offset);
    if (written < 0 && errno == EINTR) continue;
    if (written <= 0) return false;
    offset += static_cast<size_t>(written);
  }
  while (::fsync(fd) != 0) {
    if (errno != EINTR) return false;
  }
  return true;
}

void patchFile(const char *input, const char *output, bool identify = false) {
  auto data = readFile(input);
  process(data, !output, identify);
  if (!output) return;
  std::string temp = std::string(output) + ".XXXXXX";
  const int fd = mkstemp(temp.data());
  require(fd >= 0, "一時ファイルを作成できません");
  const bool written = writeAll(fd, data);
  const auto closed = close(fd);
  try {
    require(written && !closed, "ファイルを書き込めません");
    auto check = readFile(temp.c_str());
    require(check == data);
    process(check, true);
    require(!std::rename(temp.c_str(), output), "ファイルを置換できません");
  } catch (...) {
    std::remove(temp.c_str());
    throw;
  }
}

int run(int argc, const char *const *argv) {
  if (argc != 3 && argc != 4) return 2;
  try {
    const std::string_view option(argv[1]);
    if (argc == 4) {
      if (option != "--check-pair" && option != "--verify-pair") return 2;
      // 導入前はメモリ上だけで適用・再検証し、適用後は現行版の一致を要求する。
      auto check = [&](const char *path, bool sat) {
        auto data = readFile(path);
        if (option == "--check-pair") process(data, false);
        const auto site = process(data, true);
        require(site.sat.has_value() == sat, "SAT と MCX の役割が一致しません");
        return site.layout;
      };
      const auto sat = check(argv[2], true);
      require(check(argv[3], false) == sat, "SAT と MCX の初期化方式が一致しません");
      return 0;
    }
    if (option == "--is-patched") patchFile(argv[2], nullptr, true);
    else if (option == "--verify-only") patchFile(argv[2], nullptr);
    else if (option.starts_with("--")) return 2;
    else patchFile(argv[1], argv[2]);
    return 0;
  } catch (const std::exception &error) {
    std::fprintf(stderr, "%s\n", error.what());
    return 1;
  }
}
}

#ifndef PATCHER_TEST
int main(int argc, char **argv) {
  const int status = run(argc, argv);
  if (status == 2)
    std::fprintf(stderr, "使い方：patch_camera_hal <入力.so> <出力.so>\n"
                         "        patch_camera_hal (--is-patched | --verify-only) <入力.so>\n"
                         "        patch_camera_hal (--check-pair | --verify-pair) <SAT.so> <MCX.so>\n");
  return status;
}
#endif
