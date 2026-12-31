#!/system/bin/sh
# 導入時と起動時で対象、更新判定、検証条件を共有する。
sat=/vendor/lib64/camera/components/libcamxoemsatwrapper.so
mcx=/vendor/lib64/com.qualcomm.mcx.policy.mfl.so
patcher="$MODDIR/bin/patch_camera_hal"
stage="$MODDIR/.tele3x"
log=/data/adb/galaxy_camera_tools_tele3x.log
prop=debug.galaxycameratools.tele3x_hal

supported_device() {
    # 純正・適用済みのどちらでも、両方の役割と初期化方式が一致することを確認する。
    [ -f "$sat" ] && [ -f "$mcx" ] && [ -x "$patcher" ] &&
        "$patcher" --check-pair "$sat" "$mcx"
}

vendor_build_id() {
    local fingerprint
    fingerprint=$(getprop ro.vendor.build.fingerprint | tr -d '\r\n')
    if [ -n "$fingerprint" ]; then
        printf '%s\n' "$fingerprint"
    else
        getprop ro.build.fingerprint | tr -d '\r\n'
    fi
}

has_metamodule() {
    local file
    [ -d /data/adb/metamodule ] && [ ! -e /data/adb/metamodule/disable ] &&
        [ ! -e /data/adb/metamodule/remove ] && return 0
    for file in /data/adb/modules/*/module.prop /data/adb/modules_update/*/module.prop; do
        [ -f "$file" ] || continue
        case "$file" in /data/adb/modules_update/*) [ "$1" = install ] || continue ;; esac
        [ ! -e "${file%/*}/disable" ] && [ ! -e "${file%/*}/remove" ] || continue
        grep -Eq '^metamodule=(1|true)[[:space:]]*$' "$file" && return 0
    done
    return 1
}

start_log() {
    if [ -f "$log" ] && [ "$(wc -c < "$log" | tr -d '[:space:]')" -ge 65536 ]; then
        mv -f "$log" "$log.prev"
    fi
    exec >> "$log" 2>&1
    local version
    version=$(sed -n 's/^versionCode=//p' "$MODDIR/module.prop" | tr -dc '0-9')
    [ -z "$version" ] || resetprop -n "${prop}_ver" "$version" || true
}

saved_hash() {
    [ -f "$1" ] || return 0
    awk -v path="$2" '$2 == path && length($1) == 64 && $1 ~ /^[0-9a-f]+$/ {v=$1; n++}
                      END {if (n == 1) print v}' "$1"
}

# 片方が先にマウント済みでも、ファイルごとに純正ハッシュを区別して引き継ぐ。
prepare_pair() {
    local previous mode build old_build stock target hash old_hash output sat_output mcx_output
    previous=$1
    mode=$2
    build=$(vendor_build_id)
    [ -n "$build" ] || return 1
    old_build=
    if [ -f "$previous/stock.build" ]; then
        old_build=$(cat "$previous/stock.build") || return 1
    fi
    rm -rf "$stage" || return 1
    mkdir -p "$stage" || return 1
    : > "$stage/stock.sha256" || return 1
    printf '%s\n' "$build" > "$stage/stock.build" || return 1
    for stock in "$sat" "$mcx"; do
        target="$MODDIR/system$stock"
        output="$stage/${stock##*/}"
        [ -f "$stock" ] && mkdir -p "${target%/*}" || return 1
        hash=$(sha256sum "$stock") || return 1
        hash=${hash%%[[:space:]]*}
        old_hash=$(saved_hash "$previous/stock.sha256" "$stock") || return 1
        if "$patcher" --is-patched "$stock" >/dev/null 2>&1; then
            # 更新後に純正ファイルが隠れている場合は旧版を新ビルドへ持ち越さない。
            if [ -n "$old_build" ] && [ "$build" != "$old_build" ]; then
                echo "Vendor build changed while mounted: $stock"
                return 1
            fi
            if [ -n "$old_hash" ] && [ "$old_hash" != "$hash" ]; then
                printf '%s  %s\n' "$old_hash" "$stock" >> "$stage/stock.sha256" || return 1
            fi
            if [ "$mode" = boot ] && cmp -s "$stock" "$target" &&
               "$patcher" --verify-only "$target" >/dev/null 2>&1; then
                continue
            fi
        else
            printf '%s  %s\n' "$hash" "$stock" >> "$stage/stock.sha256" || return 1
            if [ "$mode" = boot ] && [ "$build" = "$old_build" ] && [ "$hash" = "$old_hash" ] &&
               "$patcher" --verify-only "$target" >/dev/null 2>&1; then
                continue
            fi
        fi
        "$patcher" "$stock" "$output" || return 1
    done
    # 再利用したファイルも含め、置換前に現行版の組を検証する。
    sat_output="$stage/${sat##*/}"
    mcx_output="$stage/${mcx##*/}"
    [ -f "$sat_output" ] || sat_output="$MODDIR/system$sat"
    [ -f "$mcx_output" ] || mcx_output="$MODDIR/system$mcx"
    "$patcher" --verify-pair "$sat_output" "$mcx_output" || return 1
    # 両方の準備が終わるまでマウント対象を置換しない。
    for stock in "$sat" "$mcx"; do
        output="$stage/${stock##*/}"
        if [ -f "$output" ]; then
            mv -f "$output" "$MODDIR/system$stock" || return 1
        fi
    done
    mv -f "$stage/stock.sha256" "$MODDIR/stock.sha256" &&
        mv -f "$stage/stock.build" "$MODDIR/stock.build" && rmdir "$stage"
}

clear_pair() {
    rm -f "$MODDIR/system$sat" "$MODDIR/system$mcx"
    rm -rf "$stage"
}
