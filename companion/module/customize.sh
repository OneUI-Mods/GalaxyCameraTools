#!/system/bin/sh
[ "$ARCH" = arm64 ] || abort "! This module requires arm64."
MODDIR=$MODPATH
. "$MODPATH/common.sh"
chmod 0755 "$patcher" || abort "! Cannot prepare the camera HAL patcher."
supported_device || abort "! A compatible CamX SAT and MCX HAL pair is required. Stock HALs unchanged."

previous=/data/adb/modules/galaxy_camera_tools_skip_tele_3x
if ! message=$(prepare_pair "$previous" install 2>&1); then
    [ -z "$message" ] || ui_print "! $message"
    clear_pair
    abort "! Cannot prepare both camera HALs. Stock HALs unchanged."
fi
for stock in "$sat" "$mcx"; do
    target="$MODPATH/system$stock"
    set_perm "$target" 0 0 0644 u:object_r:vendor_file:s0 || {
        clear_pair
        abort "! Cannot set camera HAL permissions."
    }
done
if [ "${KSU:-false}" = true ] || [ "${APATCH:-false}" = true ]; then
    if ! has_metamodule install; then
        ui_print "! No mount metamodule detected. Install one such as Hybrid Mount if required by your root manager."
    fi
fi
ui_print "- Perform a full reboot to apply both camera HALs."
