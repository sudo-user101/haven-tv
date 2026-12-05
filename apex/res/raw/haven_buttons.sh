#!/system/bin/sh
pidfile=/data/local/tmp/haven-buttons.pid
log=/data/local/tmp/haven-buttons.log

# Apex removes stale PID files before starting a new session. Claim the PID file
# without overwriting it in case a second start arrives during an ADB retry.
(set -C; echo "$$" > "$pidfile") || exit 0

while :; do
    device=$(getevent -pl | awk '
        /^add device [0-9]+:/ { path = $NF }
        /^[[:space:]]*name:[[:space:]]*"Xiaomi RC Consumer Control"[[:space:]]*$/ && !found {
            print path
            found = 1
        }')
    # With no matching name, getevent watches all devices.
    set --
    [ -z "$device" ] || set -- "$device"
    getevent -qlt "$@" | (
        held_key=
        while IFS= read -r line; do
            case "$line" in
                *']'*EV_KEY*) ;;
                *) continue ;;
            esac
            stamp=${line%%]*}
            stamp=${stamp#*[}
            read -r stamp <<STAMP
$stamp
STAMP
            # In all-device mode the fields before EV_KEY include the device path.
            read -r key value extra <<EVENT
${line#*EV_KEY}
EVENT
            [ -z "$extra" ] || continue
            case "$key" in
                KEY_CHAT|KEY_ALL_APPLICATIONS|KEY_APPSELECT) ;;
                *) continue ;;
            esac
            case "$value" in
                UP) [ "$held_key" != "$key" ] || held_key=; continue ;;
                DOWN) [ "$held_key" != "$key" ] || continue; held_key=$key ;;
                *) continue ;;
            esac
            second=${stamp%.*}
            microsecond=$((1${stamp#*.} - 1000000))
            pressed_at=$((second * 1000 + microsecond / 1000))
            if [ -f "$log" ] && [ "$(wc -c < "$log")" -ge 65536 ]; then
                mv -f "$log" "$log.1"
            fi
            printf '%s triggered\n' "$(date '+%Y-%m-%d %H:%M:%S')" >> "$log"
            # NEW_TASK | MULTIPLE_TASK | NO_ANIMATION: use a disposable NoDisplay task.
            am start -n com.homeswitch.apex/.AppsButtonActivity -f 0x18010000 --el inputTime "$pressed_at"
        done
    )
    sleep 2
done
