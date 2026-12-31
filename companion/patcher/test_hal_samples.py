"""手元の純正 HAL だけを読み、上書きせずにホスト版の適用・拒否を検証する。"""

import argparse
from hashlib import sha256
from pathlib import Path
import subprocess
import tempfile

SAT = "libcamxoemsatwrapper.so"
MCX = "com.qualcomm.mcx.policy.mfl.so"
BASELINE = {
    SAT: "1a98907e56fe3b8c8794cb4d10adecb4b31fde4f591c9e678f333c717dee3f76",
    MCX: "29495d394148144b05404266770dc99e6fc1ce892705a1a227a2560b617f53dd",
}
# 純正の合流点、スキップ処理、定数表を一つずつ壊したコピーも検査する。
MUTATIONS = {
    "s26-a16": {SAT: (0xB97C, 0xB994, 0xB9B8), MCX: (0x62FD8, 0x630A4, 0x63218, 0x63334, 0xAED8)},
    "s25": {SAT: (0xBF64, 0xBF84, 0xB94C), MCX: (0x65388, 0x65438, 0x654C8, 0xD118)},
}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("patcher", type=Path)
    parser.add_argument("samples", type=Path)
    args = parser.parse_args()

    def run(*arguments, expected=0):
        result = subprocess.run([args.patcher.resolve(), *arguments], capture_output=True, text=True)
        if result.returncode != expected:
            raise AssertionError((arguments, result.returncode, result.stderr))

    with tempfile.TemporaryDirectory() as temp:
        work = Path(temp)
        for name in ("s26-ultra-bzk6", "s26u-koo-bzl5", *MUTATIONS):
            source = args.samples / name
            output = work / name
            output.mkdir()
            original = {lib: (source / lib).read_bytes() for lib in (SAT, MCX)}
            run("--check-pair", source / SAT, source / MCX)
            run("--verify-pair", source / SAT, source / MCX, expected=1)
            for lib, data in original.items():
                target = output / lib
                run(source / lib, target)
                run("--verify-only", target)
                run("--is-patched", target)
                patched = target.read_bytes()
                assert data == (source / lib).read_bytes() and data != patched
                run(target, target)
                assert patched == target.read_bytes()
                if name not in MUTATIONS:
                    assert sha256(patched).hexdigest() == BASELINE[lib]
                for offset in MUTATIONS.get(name, {}).get(lib, ()):
                    broken = bytearray(data)
                    broken[offset] ^= 1
                    (work / "broken").write_bytes(broken)
                    run(work / "broken", work / "unexpected", expected=1)
                    assert not (work / "unexpected").exists()
            run("--verify-pair", output / SAT, output / MCX)
            run("--check-pair", output / SAT, source / MCX)
            run("--check-pair", output / MCX, output / SAT, expected=1)
            print(name, "PASS")

        for a, b in (("s26-a16", "s25"), ("s25", "s26-ultra-bzk6"), ("s26-ultra-bzk6", "s26-a16")):
            run("--check-pair", args.samples / a / SAT, args.samples / b / MCX, expected=1)
            run("--verify-pair", work / a / SAT, work / b / MCX, expected=1)
        source = args.samples / "fold8u"
        run("--check-pair", source / SAT, source / MCX, expected=1)
        for lib in (SAT, MCX):
            run(source / lib, work / "unexpected", expected=1)
            assert not (work / "unexpected").exists()
        print("fold8u・異なる初期化方式の組を拒否 PASS")


if __name__ == "__main__":
    main()
