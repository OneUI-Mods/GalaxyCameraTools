#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
# Gradle と同じ NDK を優先し、明示指定があればそちらを使う。
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
ndk="${ANDROID_NDK_HOME:-$sdk/ndk/29.0.13113456}"
for tools in "$ndk"/toolchains/llvm/prebuilt/*/bin; do
    compiler="$tools/aarch64-linux-android35-clang++"
    if [[ -x "$compiler" && -x "$tools/llvm-strip" ]]; then break; fi
done
if [[ ! -x "$compiler" || ! -x "$tools/llvm-strip" ]]; then
    echo "Android NDK 29 が見つかりません。ANDROID_NDK_HOME または ANDROID_HOME を指定してください。" >&2
    exit 1
fi
stage=$(mktemp -d)
trap 'rm -rf "$stage"' EXIT
mkdir -p "$stage/module/bin" ../dist
scripts=(common.sh customize.sh post-fs-data.sh service.sh uninstall.sh)
cp module/module.prop "$stage/module/"
for file in "${scripts[@]}"; do cp "module/$file" "$stage/module/"; done
binary="$stage/module/bin/patch_camera_hal"
"$compiler" -std=c++20 -O2 -Wall -Wextra -Werror -static-libstdc++ -Wl,-z,max-page-size=16384 \
    patcher/patch_camera_hal.cpp -o "$binary"
"$tools/llvm-strip" "$binary"
chmod 0755 "$binary" "$stage"/module/*.sh
chmod 0644 "$stage/module/module.prop"
version=$(sed -n 's/^version=//p' module/module.prop)
(cd "$stage/module" && zip -Xq "$stage/companion.zip" module.prop "${scripts[@]}" bin/patch_camera_hal)
output="../dist/GalaxyCameraTools-Skip-Tele-3x-Companion-$version.zip"
mv "$stage/companion.zip" "$output"
printf '%s\n' "$output"
