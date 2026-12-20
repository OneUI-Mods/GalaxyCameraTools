#!/system/bin/sh
PATH="/data/adb/ksu/bin:/data/adb/ap/bin:/data/adb/magisk:$PATH"
MODDIR=${0%/*}
. "$MODDIR/common.sh"
start_log

fallback() {
    echo "post-fs-data: removing both HAL overrides"
    clear_pair
    resetprop -n "$prop" 0 || true
    resetprop -n "${prop}_state" patch_failed || true
    resetprop -n "${prop}_proc" none || true
    exit 0
}

supported_device && prepare_pair "$MODDIR" boot || fallback
for stock in "$sat" "$mcx"; do
    target="$MODDIR/system$stock"
    chmod 0644 "$target" && chcon u:object_r:vendor_file:s0 "$target" || fallback
done
resetprop -n "$prop" 1 || fallback
resetprop -n "${prop}_state" pending_mount || fallback
resetprop -n "${prop}_proc" pending || true
