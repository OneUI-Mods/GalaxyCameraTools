#!/system/bin/sh
PATH="/data/adb/ksu/bin:/data/adb/ap/bin:/data/adb/magisk:$PATH"
MODDIR=${0%/*}
. "$MODDIR/common.sh"
start_log
provider=vendor.samsung.hardware.camera.provider-service_64
bound=

in_init() {
    nsenter -t 1 -m -- "$@"
}

fail_hal() {
    echo "service: $1 ($2)"
    # 今回追加したマウントだけを巻き戻し、管理アプリ側のマウントには触れない。
    for file in $bound; do
        in_init umount "$file" || true
    done
    resetprop "$prop" 0 || true
    resetprop "${prop}_state" "$1" || true
    resetprop "${prop}_proc" "$2" || true
    exit 0
}

verify_mount() {
    in_init cmp -s "$1" "$MODDIR/system$1" &&
        in_init "$patcher" --verify-only "$1"
}

supported_device || fail_hal patch_failed none
for stock in "$sat" "$mcx"; do
    "$patcher" --verify-only "$MODDIR/system$stock" || fail_hal patch_failed none
done
in_init true || fail_hal mount_failed none
for stock in "$sat" "$mcx"; do
    if ! verify_mount "$stock"; then
        if ! cmp -s "$stock" "$MODDIR/system$stock" &&
           { [ -d /data/adb/ksu ] || [ -d /data/adb/ap ]; } && ! has_metamodule boot; then
            fail_hal no_metamodule none
        fi
        in_init mount -o bind "$MODDIR/system$stock" "$stock" || fail_hal mount_failed none
        bound="$stock $bound"
        verify_mount "$stock" || fail_hal mount_failed none
    fi
done

# maps のパス名だけでは、マウント前のファイルを読み続けているか判定できない。
# map_files から実ファイルを開き、検証済みの対象と比較できたときだけ不一致とする。
inspect_process() {
    local directory library ranges range entry link result stock
    directory="/proc/$1"
    stale=
    unknown=
    loaded=
    for stock in "$sat" "$mcx"; do
        library=${stock##*/}
        ranges=$(awk -v lib="/$library" '
            $1 ~ /^[0-9a-f]+-[0-9a-f]+$/ && length($6) >= length(lib) &&
            substr($6, length($6) - length(lib) + 1) == lib {print $1}
        ' "$directory/maps" 2>/dev/null) || { unknown=1; continue; }
        [ -n "$ranges" ] || continue
        if [ "$stock" = "$sat" ]; then loaded=${loaded}s; else loaded=${loaded}m; fi
        for range in $ranges; do
            entry="$directory/map_files/$range"
            link=$(readlink "$entry" 2>/dev/null) || { unknown=1; continue; }
            # 同名のファイルをアプリ内に持つだけの無関係なプロセスを除外する。
            case "$link" in
                *"$stock"|*"$stock (deleted)") ;;
                *) unknown=1; continue ;;
            esac
            # SELinux による拒否やマッピングの消滅をバイナリの不一致と混同しない。
            [ -r "$entry" ] && true 2>/dev/null < "$entry" || { unknown=1; continue; }
            result=0
            cmp -s "$entry" "$MODDIR/system$stock" || result=$?
            case "$result" in
                0) ;;
                1) stale=1 ;;
                *) unknown=1 ;;
            esac
        done
    done
}

scan_processes() {
    local mapped pid name
    pids=
    outdated=
    unreadable=
    verified=
    replacements=
    mapped=$(grep -lF -e "${sat##*/}" -e "${mcx##*/}" /proc/[0-9]*/maps 2>/dev/null |
        sed 's|/maps$||; s|.*/||')
    for pid in $(pidof "$provider" 2>/dev/null) $mapped; do
        case "$pid" in ''|*[!0-9]*|0*|1|"$$") continue ;; esac
        case " $pids " in *" $pid "*) continue ;; esac
        [ -d "/proc/$pid" ] || continue
        pids="$pids $pid"
        name=$(tr -cd '[:alnum:]_.-' < "/proc/$pid/comm" 2>/dev/null)
        inspect_process "$pid"
        if [ -n "$stale" ]; then
            outdated="$outdated $pid"
            if [ -z "$initial" ]; then
                required="$required $name/$loaded"
            fi
        elif [ -n "$unknown" ]; then
            unreadable=1
        elif [ -n "$loaded" ]; then
            verified=1
            # 元から動作していた別プロセスを、後継プロセスとして数えない。
            case " $initial " in *" $pid "*) continue ;; esac
            replacements="$replacements $name/$loaded"
            if [ "$loaded" = sm ]; then
                replacements="$replacements $name/s $name/m"
            fi
        fi
    done
}

reloaded() {
    local item
    [ -z "$outdated" ] || return 1
    for item in $required; do
        case " $replacements " in *" $item "*) ;; *) return 1 ;; esac
    done
}

initial=
required=
scan_processes
if [ -n "$outdated" ]; then
    initial=$pids
    for pid in $outdated; do
        # PID の再利用や直前のプロセス終了を考慮して再照合する。再起動要求は各 PID に一度だけ。
        inspect_process "$pid"
        [ -n "$stale" ] || continue
        echo "service: restarting stale camera HAL process $pid"
        kill "$pid" || true
    done
    # 全プロセスの走査に要した時間も待機時間に含める。
    deadline=
    if [ -r /proc/uptime ] && read -r now rest < /proc/uptime; then
        deadline=$((${now%%.*} + 12))
    fi
    attempt=0
    while [ "$attempt" -lt 12 ]; do
        if [ -n "$deadline" ] && read -r now rest < /proc/uptime; then
            [ "${now%%.*}" -lt "$deadline" ] || break
        fi
        attempt=$((attempt + 1))
        sleep 1
        scan_processes
        reloaded && break
    done
    [ -z "$outdated" ] || fail_hal mount_failed unpatched_in_proc
    reloaded || fail_hal mount_failed restart_unverified
    proc_state=restarted_verified
elif [ -n "$verified" ]; then
    proc_state=verified
elif [ -n "$pids" ]; then
    proc_state=not_loaded
else
    proc_state=not_running
fi
if [ -n "$unreadable" ]; then
    proc_state=unreadable
elif [ -n "$bound" ]; then
    proc_state=bind_$proc_state
fi
resetprop "${prop}_proc" "$proc_state" || true
resetprop "$prop" 1 || fail_hal mount_failed "$proc_state"
resetprop "${prop}_state" active || true
