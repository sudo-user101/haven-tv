#!/bin/zsh
# Collects Bedroom TV logs from the TV: the four apps' log tags plus crashes.
# Usage: TV=192.168.1.50:5555 ./scripts/logs.sh [-f]     (-f = follow live)
set -euo pipefail
: ${TV:?Set TV to the box address, e.g. TV=192.168.1.50:5555}
adb connect "$TV" >/dev/null 2>&1
[[ "$(adb -s "$TV" get-state 2>/dev/null)" == "device" ]] || { echo "Can't reach $TV over adb." >&2; exit 1; }
TAGS=(HomeLauncher:V AirPlayRx:V Apex:V HomeSwitch:V AndroidRuntime:E '*:S')
if [[ "${1:-}" == "-f" ]]; then
  exec adb -s "$TV" logcat -v time $TAGS
fi
OUT="bedroom-tv-logs-$(date +%Y%m%d-%H%M%S).txt"
adb -s "$TV" logcat -d -v time $TAGS > "$OUT"
echo "Saved $(wc -l < "$OUT" | tr -d ' ') lines to $OUT"
