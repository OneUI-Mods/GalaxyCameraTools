#!/system/bin/sh
PATH="/data/adb/ksu/bin:/data/adb/ap/bin:/data/adb/magisk:$PATH"
MODDIR=${0%/*}
. "$MODDIR/common.sh"
rm -f "$log" "$log.prev" "$MODDIR/stock.sha256" "$MODDIR/stock.build"
rm -rf "$stage"
for key in "$prop" "${prop}_state" "${prop}_ver" "${prop}_proc"; do
    resetprop -n --delete "$key" >/dev/null 2>&1 || true
done
