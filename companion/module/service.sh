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
# ソフトリブート中にプロバイダを止めると、カメラが再登録されないことがある。
waited=0
while [ "$(getprop sys.boot_completed)" != 1 ]; do
    [ "$waited" -lt 60 ] || fail_hal mount_failed boot_timeout
    sleep 1
    waited=$((waited + 1))
done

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
    matched=
    for stock in "$sat" "$mcx"; do
        library=${stock##*/}
        ranges=$(awk -v lib="/$library" '
            $1 ~ /^[0-9a-f]+-[0-9a-f]+$/ && length($6) >= length(lib) &&
            substr($6, length($6) - length(lib) + 1) == lib {print $1}
        ' "$directory/maps" 2>/dev/null) || { unknown=1; continue; }
        [ -n "$ranges" ] || continue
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
                0) matched=1 ;;
                1) stale=1 ;;
                *) unknown=1 ;;
            esac
        done
    done
}

provider_pids() {
    local pid
    for pid in $(pidof "$provider" 2>/dev/null); do
        case "$pid" in ''|*[!0-9]*|0*|1|"$$") continue ;; esac
        [ -d "/proc/$pid" ] && printf '%s ' "$pid"
    done
}

scan_processes() {
    local mapped pid
    pids=
    outdated=
    unreadable=
    verified=
    mapped=$(grep -lF -e "${sat##*/}" -e "${mcx##*/}" /proc/[0-9]*/maps 2>/dev/null |
        sed 's|/maps$||; s|.*/||')
    providers=$(provider_pids)
    for pid in $providers $mapped; do
        case "$pid" in ''|*[!0-9]*|0*|1|"$$") continue ;; esac
        case " $pids " in *" $pid "*) continue ;; esac
        [ -d "/proc/$pid" ] || continue
        pids="$pids $pid"
        inspect_process "$pid"
        if [ -n "$stale" ]; then
            outdated="$outdated $pid"
        else
            [ -z "$matched" ] || verified="$verified $pid"
            [ -z "$unknown" ] || unreadable="$unreadable $pid"
        fi
    done
}

process_start() {
    # 起動時刻（第22フィールド）は、空白や括弧を含み得るプロセス名の末尾から数えて20番目。
    awk '{sub(/^.*\) /, ""); if ($20 ~ /^[0-9]+$/) print $20}' "/proc/$1/stat" 2>/dev/null
}

restart_process() {
    local pid started
    pid=$1
    started=$(process_start "$pid")
    if [ "$2" = stale ]; then
        # 走査後に終了したプロセスや再利用された PID を誤って止めないよう再照合する。
        inspect_process "$pid"
        [ -n "$stale" ] || return 0
    else
        case " $(provider_pids) " in *" $pid "*) ;; *) return 0 ;; esac
    fi
    [ "$(process_start "$pid")" = "$started" ] || return 0
    echo "service: restarting $2 camera HAL process $pid"
    # シグナル送信に失敗した場合も、同じ PID のまま再起動成功とは判定しない。
    killed_pids="$killed_pids $pid:$started"
    if kill "$pid"; then
        case " $providers " in *" $pid "*) provider_restarted=1 ;; esac
    fi
}

reloaded() {
    local item pid started
    [ -z "$outdated" ] && [ -n "$providers" ] || return 1
    for item in $killed_pids; do
        pid=${item%%:*}
        case " $providers " in *" $pid "*) return 1 ;; esac
        if [ -d "/proc/$pid" ]; then
            # 旧 PID が別用途に再利用された場合だけ、終了済みとして扱う。
            started=$(process_start "$pid")
            [ -n "$started" ] && [ -n "${item#*:}" ] && [ "$started" != "${item#*:}" ] || return 1
        fi
    done
    # 両ライブラリは最初のカメラセッションまでロードされないことがある。
    verify_mount "$sat" && verify_mount "$mcx" && [ "$(provider_pids)" = "$providers" ]
}

# 走査や dumpsys の実行時間も待機時間に含める。稼働時間を読めない場合も回数で制限する。
begin_wait() {
    local now rest
    remaining=$1
    deadline=
    if [ -r /proc/uptime ] && read -r now rest < /proc/uptime; then
        deadline=$((${now%%.*} + remaining))
    fi
}

wait_tick() {
    local now rest
    [ "$remaining" -gt 0 ] || return 1
    if [ -n "$deadline" ] && read -r now rest < /proc/uptime; then
        [ "${now%%.*}" -lt "$deadline" ] || return 1
    fi
    remaining=$((remaining - 1))
    sleep 1
}

wait_for_provider() {
    begin_wait 15
    while wait_tick; do
        scan_processes
        reloaded && return 0
    done
    [ -z "$outdated" ] || fail_hal mount_failed unpatched_in_proc
    fail_hal mount_failed restart_unverified
}

camera_devices_missing() {
    command -v timeout >/dev/null 2>&1 && command -v dumpsys >/dev/null 2>&1 || return 1
    begin_wait 10
    while :; do
        # 大きな出力をコマンド引数にせず、末尾のマーカーで dumpsys の成否を判定する。
        {
            if timeout 5 dumpsys media.camera 2>/dev/null; then
                # 出力の末尾に改行がなくてもマーカーを独立した行にする。
                echo
                echo "__GCT_DUMP_OK__"
            else
                echo "__GCT_DUMP_FAILED__"
            fi
        } | awk '
            { last = $0 }
            /DUMP TIMEOUT/ { failed = 1 }
            sub(/^[[:space:]]*Number of camera devices:[[:space:]]*/, "") {
                n++
                zero = /^0[[:space:]]*$/
            }
            END { exit (last != "__GCT_DUMP_OK__" || failed || n != 1 || !zero) }
        ' || return 1
        wait_tick || return 0
    done
}

killed_pids=
provider_restarted=
scan_processes
if [ -n "$outdated" ]; then
    for pid in $outdated; do
        restart_process "$pid" stale
    done
    wait_for_provider
    if [ -n "$provider_restarted" ] && camera_devices_missing; then
        # 0 台のままなら一度だけ再起動し、cameraserver への再登録を促す。
        for pid in $providers; do
            restart_process "$pid" unregistered
        done
        wait_for_provider
        # プロセスの復帰だけでは、カメラの再登録まで完了したとは限らない。
        camera_devices_missing && fail_hal registration_failed no_devices
    fi
    proc_state=restarted_ready
    for pid in $providers; do
        case " $verified " in *" $pid "*) proc_state=restarted_verified; break ;; esac
        case " $unreadable " in *" $pid "*) proc_state=unreadable ;; esac
    done
elif [ -n "$unreadable" ]; then
    proc_state=unreadable
elif [ -n "$verified" ]; then
    proc_state=verified
elif [ -n "$pids" ]; then
    proc_state=not_loaded
else
    proc_state=not_running
fi
if [ -n "$bound" ] && [ "$proc_state" != unreadable ]; then
    proc_state=bind_$proc_state
fi
resetprop "${prop}_proc" "$proc_state" || true
resetprop "$prop" 1 || fail_hal mount_failed "$proc_state"
resetprop "${prop}_state" active || true
