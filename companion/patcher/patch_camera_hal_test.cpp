// ホストではこのファイルだけを C++20 でコンパイルする。
#ifndef PATCHER_TEST
#define PATCHER_TEST
#endif
#include "patch_camera_hal.cpp"
#include <cassert>
#include <filesystem>
#include <map>

namespace {
constexpr size_t hook = 0x1500, cave = 0x1f40, entry = 0x1f20;
constexpr size_t names = 0x200, relocations = 0x500, sectionTable = 0x2400;
constexpr size_t execHeader = sizeof(Header) + sizeof(Segment);

template<class T> void put(Bytes &data, size_t offset, const T &value) {
  assert(offset + sizeof(T) <= data.size());
  std::memcpy(data.data() + offset, &value, sizeof(T));
}
Word word(const Bytes &data, size_t offset) {
  Word w;
  std::memcpy(&w, data.data() + offset, 4);
  return w;
}
void words(Bytes &data, size_t offset, std::initializer_list<Word> list) {
  for (const auto op : list) {
    put(data, offset, op);
    offset += 4;
  }
}

void stockCode(Bytes &data, bool sat, size_t at) {
  if (sat) {
    words(data, at - 0x80, {0x94000000u + Word((entry - (at - 0x80)) / 4), 0xb940d000});
    // m3q の 50MP 分岐では x27 を使い、合流点では全経路で [sp, #0xb0] から x24 に this を復元する。
    words(data, at - 28, {0x52800036, 0xb900a376, 0xb903f7f6, 0xb90407f6, 0xb90417f6,
                           0x5280002c, 0xb9041fec, 0xf9405bf8});
    return;
  }
  words(data, at - 16, {0xf9004a6a, 0x72a807e9, 0xbd009e64, 0xb9009a69,
                         0x2949ba6d, 0x2a0e01af, 0x3400008f});
  words(data, at + 72, {0xb9402669, 0x3942826a, 0x3942866b, 0x39428a6c, 0x39428e6d});
  words(data, at + 0x228, {0x9106066c, 0x52802064, 0x79000184, 0x9107466d, 0x790001a4,
                            0x52800025, 0xb9003265, 0x39028a7f, 0x529f3346, 0x72a88f26,
                            0xb9009a66, 0x12b7d207, 0xb9007e67, 0x52a80008, 0xb9008a68,
                            0x52a82409, 0xb901da69});
}

Bytes emptyElf() {
  Bytes data(0x2800);
  // ファイル位置と仮想アドレスが異なる 3 個の PT_LOAD を配置する。
  const Header header{{0x7f, 'E', 'L', 'F', 2, 1, 1}, 3, 183, 1, 0, 64, sectionTable,
                      0, 64, 56, 3, 64, 8, 1};
  put(data, 0, header);
  put(data, 64, Segment{1, 4, 0, 0, 0, 0x600, 0x600, 4096});
  put(data, execHeader, Segment{1, 5, 0x1000, 0x5000, 0x5000, 0xf40, 0xf40, 4096});
  put(data, execHeader + 56, Segment{1, 6, 0x2000, 0x9000, 0x9000, 0x100, 0x100, 4096});
  Word next = 1;
  auto section = [&](size_t index, const char *label, Section s) {
    s.name = next;
    std::strcpy(reinterpret_cast<char *>(data.data() + names + next), label);
    next += std::strlen(label) + 1;
    put(data, sectionTable + 64 * index, s);
  };
  section(1, ".shstrtab", {0, 3, 0, 0, names, 128, 0, 0, 1, 0});
  section(2, ".dynstr", {0, 3, 2, 0x300, 0x300, 128, 0, 0, 1, 0});
  section(3, ".dynsym", {0, 11, 2, 0x400, 0x400, 48, 2, 1, 8, 24});
  section(4, ".rela.plt", {0, 4, 2, relocations, relocations, 24, 3, 7, 8, 24});
  section(5, ".text", {0, 1, 6, 0x5000, 0x1000, 0xf00, 0, 0, 4, 0});
  section(6, ".plt", {0, 1, 6, 0x5f00, 0x1f00, 64, 0, 0, 16, 0});
  section(7, ".got.plt", {0, 1, 3, 0x9000, 0x2000, 0x100, 0, 0, 8, 8});
  put(data, 0x301, "_ZN4CamX18SecSettingsManager11GetInstanceEv");
  put(data, 0x418, Symbol{1, 0x12, 0, 0, 0, 0});
  put(data, relocations, Rela{0x9048, (1ull << 32) | 1026, 0});
  words(data, entry, {0x90000030, 0xf9402611, 0x91012210, 0xd61f0220});
  return data;
}

// 別途アセンブルした参照命令に全ビットを照合し、分岐・即値・実効アドレスも独立に解釈する。
const Code satReference{
    0xf9405bf8, 0xa9bf7be9, 0x97fffff6, 0xf9406800, 0xa8c17be9, 0x36c000c0,
    0x52800021, 0xb900a301, 0xb903f7e1, 0xb90407e1, 0xb90417e1, 0xd65f03c0};
const Code mcxReference{
    0xf81f0ffe, 0x97fffff7, 0xf9406800, 0xf84107fe, 0x36c00340, 0xb9402661,
    0x7100103f, 0x540002eb, 0x39428a61, 0x340002a1, 0x39428e61, 0x34000261,
    0x52802061, 0x91060662, 0x79000041, 0x91074662, 0x79000041, 0x52800021,
    0xb9003261, 0x39028a7f, 0x529f3341, 0x72a88f21, 0xb9009a61, 0x529fffe1,
    0x72a82de1, 0xb9007e61, 0x52a80001, 0xb9008a61, 0x52a82401, 0xb901da61,
    0x2949ba6d, 0xd65f03c0};

using Stores = std::map<unsigned, Word>;
Stores decode(const Bytes &data, bool sat, Address policy, int cameras, bool tele1, bool tele2) {
  const auto &ref = sat ? satReference : mcxReference;
  const auto jump = word(data, hook);
  assert(jump >> 26 == 37 && hook + (jump & 0x3ffffff) * 4 == cave);
  assert(!std::memcmp(data.data() + cave, ref.data(), ref.size() * 4));
  Stores writes;
  Word w1 = 0, address = 0;
  int stack = 0;
  bool restored = false, less = false;
  for (size_t i = 0; i < ref.size(); ++i) {
    Word op = word(data, cave + i * 4);
    const auto base = (op >> 5) & 31, offset = (op >> 10) & 4095;
    if (op == 0xf9405bf8 || op == 0x2949ba6d) {
      assert(stack == 0);
      restored = true;
    } else if (op == 0xa9bf7be9 || op == 0xf81f0ffe) {
      stack -= 16;
    } else if (op == 0xa8c17be9 || op == 0xf84107fe) {
      stack += 16;
    } else if (op >> 26 == 37) {
      assert(stack == -16 && int(cave + i * 4) + (int32_t(op << 6) >> 4) == int(entry));
    } else if (op == 0xf9406800) {
      assert(base == 0 && offset * 8 == 0xd0);
    } else if (op >> 24 == 0x36) {
      assert(stack == 0 && ((op >> 19) & 31) == 24 && !(op & 31));
      if (!(policy & (1ull << 24))) i += ((op >> 5) & 0x3fff) - 1;
    } else if (op == 0xb9402661) {
      w1 = cameras;
    } else if (op == 0x7100103f) {
      less = int32_t(w1) < int(offset);
    } else if (op >> 24 == 0x54 || op >> 24 == 0x34) {
      if ((op >> 24 == 0x54) ? less : !w1) i += ((op >> 5) & 0x7ffff) - 1;
    } else if (op >> 22 == 0xe5) {
      w1 = offset == 0xa2 ? tele1 : tele2;
    } else if (op >> 24 == 0x52 || op >> 24 == 0x72) {
      const auto value = ((op >> 5) & 65535) << ((op >> 21 & 1) * 16);
      w1 = op >> 24 == 0x52 ? value : (w1 & 0xffff) | value;
    } else if (op >> 24 == 0x91) {
      address = offset;
    } else if (op == 0x79000041) {
      writes[address] = w1 & 65535;
    } else if (op >> 24 == 0xb9) {
      assert(stack == 0);
      writes[offset * 4] = w1;
    } else if (op == 0x39028a7f) {
      writes[offset] = 0;
    } else {
      assert(op == 0xd65f03c0 && restored && !stack && i + 1 == ref.size());
      return writes;
    }
  }
  throw std::runtime_error("復帰命令に到達しません");
}

void rejects(Bytes data, bool verifyOnly = false) {
  try {
    process(data, verifyOnly);
  } catch (const std::runtime_error &) {
    return;
  }
  throw std::runtime_error("不正な入力を受理しました");
}

void testM3qMcx() {
  auto stock = emptyElf();
  // 0x63a30 を基準に、0x636b0 からの 50MP 分岐と閾値設定の位置を再現する。
  constexpr size_t block = hook - 0x380;
  words(stock, block, {0x9106066f, 0x5280206d, 0x91074670, 0x5280002e, 0x12b7d208,
                       0x52a8000a, 0x790001ed, 0x529f334f, 0x72a88f2f, 0x7900020d,
                       0x52a82410, 0x52800051, 0x5280fa01, 0xb900326e, 0xb9009a6f,
                       0xb9007e68, 0xb9008a6a, 0xb901da70, 0x39028a7f, 0x39016271,
                       0x7901e261, 0x14000009});
  words(stock, hook - 0x100, {0x72a807eb, 0xf9004a65, 0xb9009a6b, 0x1e3c0fbe, 0xbd009e7e});
  words(stock, hook, {0x2949ba6d, 0x2a0e01af, 0x340000ef});
  put(stock, hook + 0x48, 0x39428270u);
  put(stock, hook + 0x5c, 0x39428671u);
  put(stock, hook + 0x6c, 0x39428a61u);
  put(stock, hook + 0x7c, 0x39428e76u);

  auto verify = [](Bytes data) {
    process(data, false);
    process(data, true);
    assert(!std::memcmp(data.data() + cave, mcxReference.data(), mcxReference.size() * 4));
  };
  // カメラ数の参照は前方の LDR、後方の LDP のどれか一つだけでも認識する。
  rejects(stock);
  const std::array<std::pair<size_t, Word>, 4> counts{{
      {hook - 0xb0, 0xb9402667}, {hook - 0x44, 0xb9402667},
      {hook + 0xe4, 0x2944a667}, {hook + 0x180, 0x2944a267}}};
  for (auto [at, op] : counts) {
    auto single = stock;
    put(single, at, op);
    verify(single);
  }
  // WZR、別のベース、別の変位、探索範囲外の参照は使わない。
  for (Word op : {0xb940267fu, 0x2944a67fu, 0x2944a687u, 0x29452667u}) {
    auto bad = stock;
    put(bad, hook + 0xe4, op);
    rejects(bad);
  }
  auto limit = stock;
  put(limit, hook - 97 * 4, 0xb9402667u);
  put(limit, hook + 97 * 4, 0x2944a667u);
  rejects(limit);
  put(limit, hook - 96 * 4, 0xb9002667u);
  verify(limit);
  for (auto [at, op] : counts) put(stock, at, op);
  verify(stock);

  // 有効フラグの読み込みは合流前にあっても採用しない。
  auto early = stock;
  put(early, hook - 4, word(stock, hook + 0x48));
  put(early, hook + 0x48, 0xd503201fu);
  rejects(early);

  // x15 と x16 が定数で上書きされる前に、それぞれの STRH が必要になる。
  for (size_t at : {block + 0x18, block + 0x24}) {
    auto bad = stock;
    words(bad, at, {word(stock, at + 4), word(stock, at)});
    rejects(bad);
  }
  auto split = stock;
  put(split, hook - 0x200, 0xd65f03c0u);
  rejects(split);

  // 両側にあっても候補は一つ。上流が部分一致なら下流を独立に照合する。
  constexpr size_t later = hook + 0x228;
  std::copy_n(stock.begin() + block, 22 * 4, stock.begin() + later);
  verify(stock);
  put(stock, block + 0x48, 0xd503201fu);
  verify(stock);
  put(stock, later + 0x34, 0xd503201fu);
  rejects(stock);
}

void test(bool sat, const std::string &dir) {
  auto stock = emptyElf();
  stockCode(stock, sat, hook);
  const auto path = dir + (sat ? "/satwrapper.so" : "/mcx_mfl.so");
  const auto out = path + ".out";
  auto save = [&](const Bytes &data) {
    std::ofstream file(path, std::ios::binary);
    file.write(reinterpret_cast<const char *>(data.data()), data.size());
    assert(file);
  };
  auto cli = [](const std::string &a, const std::string &b) {
    const char *args[] = {"patch_camera_hal", a.c_str(), b.c_str()};
    return run(3, args);
  };
  save(stock);
  assert(cli("--is-patched", path) != 0 && cli("--verify-only", path) != 0);
  assert(cli(path, out) == 0 && readFile(path.c_str()) == stock);
  auto result = readFile(out.c_str());
  assert(result.size() == stock.size());
  assert(cli("--is-patched", out) == 0 && cli("--verify-only", out) == 0);
  assert(cli(out, out) == 0 && readFile(out.c_str()) == result);
  const size_t length = (sat ? 52 : 132);
  const auto segment = Elf(result).segments[1];
  assert(segment.filesz == 0xf40 + length && segment.memsz == segment.filesz);
  auto reverted = result;
  for (auto [start, count] : std::array<std::pair<size_t, size_t>, 3>{
           {{hook, 4}, {cave, length}, {execHeader + 32, 16}}})
    std::copy_n(stock.begin() + start, count, reverted.begin() + start);
  assert(reverted == stock);
  assert(decode(result, sat, ~Address{0x1000000}, 4, true, true).empty());
  const Stores expected = sat ? Stores{{0xa0, 1}, {0x3f4, 1}, {0x404, 1}, {0x414, 1}}
                              : Stores{{0x181, 0x103}, {0x1d1, 0x103}, {0x30, 1}, {0xa2, 0},
                                       {0x98, 0x4479f99a}, {0x7c, 0x416fffff},
                                       {0x88, 0x40000000}, {0x1d8, 0x41200000}};
  assert(decode(result, sat, 0x1000000, 4, true, true) == expected);
  if (sat) {
    const auto restored = rt(word(stock, hook));
    const auto branchBase = rn(word(stock, hook - 24));
    const auto storeBase = rn(word(result, cave + 7 * 4));
    assert(restored == 24 && storeBase == restored);
    assert(branchBase == 27 && storeBase != branchBase);
    auto wrongBase = result;
    put(wrongBase, cave + 7 * 4, 0xb900a361u);
    rejects(wrongBase, true);
    rejects(wrongBase);
  } else {
    assert(decode(result, false, 0x1000000, 3, true, true).empty());
    assert(decode(result, false, 0x1000000, 4, false, true).empty());
    assert(decode(result, false, 0x1000000, 4, true, false).empty());
  }

  // 出力済みの全命令・退避値とフック点の各ビットを個別に破壊する。
  for (size_t i = 0; i < length + 4; ++i) {
    for (int bit = 0; bit < 8; ++bit) {
      auto broken = result;
      broken[i < length ? cave + i : hook + i - length] ^= 1 << bit;
      rejects(broken, true);
      rejects(broken);
    }
  }
  auto bad = result;
  bad[cave + 8] ^= 1;
  save(bad);
  assert(cli("--verify-only", path) != 0 && cli("--is-patched", path) != 0);
  assert(cli(path, out) != 0 && readFile(out.c_str()) == result);
  bad = result;
  put(bad, hook, word(stock, hook));
  rejects(bad);
  bad = stock;
  stockCode(bad, sat, hook + 0x700);
  rejects(bad);
  bad = stock;
  bad[cave] = 1;
  rejects(bad);
  bad = stock;
  put(bad, execHeader + 32, Address{0xff0});
  put(bad, execHeader + 40, Address{0xff0});
  rejects(bad);
  bad = stock;
  put(bad, execHeader + 40, Address{0xf48});
  rejects(bad);
  bad = stock;
  put(bad, sectionTable + 32, Address{16});
  put(bad, sectionTable + 24, Address{cave + 4});
  rejects(bad);
  bad = result;
  put(bad, execHeader + 32, segment.filesz + 4);
  put(bad, execHeader + 40, segment.memsz + 4);
  rejects(bad, true);
  bad = result;
  put(bad, 40, UINT64_MAX);
  rejects(bad, true);
  bad = stock;
  bad.resize(sectionTable + 63);
  rejects(bad);
  bad = stock;
  words(bad, entry + 16, {0x90000030, 0xf9402611, 0x91012210, 0xd61f0220});
  rejects(bad);
  for (auto at : {size_t(4), size_t(18), size_t(0x301), relocations,
                  relocations + 8, entry, entry + 4, entry + 8, entry + 12, execHeader + 4}) {
    bad = result;
    bad[at] ^= 1;
    rejects(bad, true);
  }
  bad = stock;
  put(bad, hook, sat ? 0xf9405be8u : 0x2949b90du);
  rejects(bad);
  // BTI とポインタ認証付きの PLT に変わっても、呼び出しはエントリ先頭を指す。
  bad = stock;
  words(bad, entry - 4, {0xd503245f, 0x90000030, 0xf9402611, 0x91012210, 0xd503219f, 0xd61f0220});
  if (sat) put(bad, hook - 0x80, word(bad, hook - 0x80) - 1);
  process(bad, false);
  process(bad, true);
  assert(word(bad, cave + (sat ? 8 : 4)) == (sat ? 0x97fffff5u : 0x97fffff6u));
  if (sat) {
    bad = stock;
    put(bad, hook - 0x7c, 0xb940d400u);
    rejects(bad);
    bad = stock;
    put(bad, hook - 0x40, 0xd65f03c0u);
    rejects(bad);
    bad = stock;
    put(bad, hook + 4, 0xf9405bf9u);
    rejects(bad);
    // 50MP 分岐のベースが x16 なら既知の命令パターンに一致しない。
    bad = stock;
    put(bad, hook - 24, 0xb900a216u);
    rejects(bad);
    bad = stock;
    put(bad, hook - 0x7c, 0xf9406803u);
    put(bad, hook - 24, 0xb900a336u);
    put(bad, hook, 0xf94063f5u);
    process(bad, false);
    process(bad, true);
    // 50MP 分岐が x25、合流点が x21 の場合も、書き込み先は復元した x21。
    assert(word(bad, cave) == 0xf94063f5 && word(bad, cave + 28) == 0xb900a2a1);
  } else {
    // ベースを x19 から x23 に移した構成でも、元の LDP と全アクセス先を更新する。
    bad = stock;
    for (size_t pos = hook - 16; pos < hook + 0x280; pos += 4) {
      const auto insn = word(bad, pos);
      if (((insn >> 5) & 31) == 19) put(bad, pos, insn + (4u << 5));
    }
    process(bad, false);
    process(bad, true);
    auto adjusted = mcxReference;
    for (int i : {5, 8, 10, 13, 15, 18, 19, 22, 25, 27, 29, 30})
      adjusted[i] += 4u << 5;
    assert(!std::memcmp(bad.data() + cave, adjusted.data(), adjusted.size() * 4));
    for (size_t i = 0; i < 17; ++i) {
      bad = stock;
      put(bad, hook + 0x228 + i * 4, 0xd503201fu);
      rejects(bad);
    }
    for (int offset : {-16, -12, -8, -4, 4, 8, 72, 76, 80, 84, 88}) {
      bad = stock;
      put(bad, hook + offset, 0xd503201fu);
      rejects(bad);
    }
  }
  std::filesystem::remove(path);
  std::filesystem::remove(out);
}
}

int main() {
  auto path = (std::filesystem::temp_directory_path() / "camera-hal.XXXXXX").string();
  assert(mkdtemp(path.data()));
  test(true, path);
  test(false, path);
  testM3qMcx();
  assert(std::filesystem::is_empty(path));
  std::filesystem::remove(path);
  std::puts("SAT・MCX の CLI、命令、分岐、冪等性、異常系の全検証に成功しました");
}
