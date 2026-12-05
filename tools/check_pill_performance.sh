#!/usr/bin/env bash
# Run on a dev machine with an authorized adb connection. Select the TV with ANDROID_SERIAL.
set -euo pipefail

home=com.homeswitch.launcher
switch=com.homeswitch.tv
airplay=com.homeswitch.airplay
out=${PILL_PERF_OUT:-pill-perf}
adb_cmd=${ADB:-adb}

debug() {
    "$adb_cmd" shell am broadcast -a "$home.DEBUG_FRAMES" -p "$home" \
        --ez on "$1" --es ringGlow "${2:-shadow}" --ez freezePulse "${3:-false}" \
        --ez redrawRing "${4:-false}" >/dev/null
    "$adb_cmd" shell am broadcast -a "$switch.DEBUG_FRAMES" -p "$switch" --ez on "$1" >/dev/null
}

reset_gfx() {
    for pkg in "$home" "$switch"; do
        "$adb_cmd" shell dumpsys gfxinfo "$pkg" reset >/dev/null
    done
}

capture() {
    local label=$1 since=${2:-} count
    [[ "$label" =~ ^[a-zA-Z0-9._-]+$ && "$label" != "." && "$label" != ".." ]] || exit 2
    mkdir -p "$out/$label"
    for pkg in "$home" "$switch"; do
        "$adb_cmd" shell dumpsys gfxinfo "$pkg" >"$out/$label/$pkg.gfxinfo"
    done
    "$adb_cmd" shell cat /proc/meminfo >"$out/$label/meminfo"
    local -a flags=(-d -v threadtime)
    [[ -z "$since" ]] || flags+=(-T "$since")
    "$adb_cmd" logcat "${flags[@]}" -s HomeLauncher HomeSwitch Apex AirPlayRx >"$out/$label/logcat"
    count=$(awk '/renderer event=|DEBUG_FRAMES|AirPlay START/{n++} END {print n+0}' "$out/$label/logcat")
    echo "$out/$label ($count matching log lines)"
}

compare() {
    python3 - "$out" "$1" "$2" <<'PY'
import pathlib
import re
import sys

root, before, after = sys.argv[1:]

def read(label, package):
    text = (pathlib.Path(root) / label / (package + ".gfxinfo")).read_text()
    header = re.search(r"(?m)^\*\* Graphics info for pid \d+ \[" + re.escape(package) + r"\]", text)
    if not header:
        return None
    block = text[header.end():].split("** Graphics info for pid ", 1)[0]
    frames = re.search(r"(?m)^Total frames rendered: (\d+)", block)
    janky = re.search(r"(?m)^Janky frames: (\d+)", block)
    p90 = re.search(r"(?m)^90th percentile: (\d+)ms", block)
    if not frames or not janky or int(frames[1]) == 0:
        return None
    return int(frames[1]), int(janky[1]), p90[1] + "ms" if p90 else "unavailable"

for package in ("com.homeswitch.launcher", "com.homeswitch.tv"):
    left, right = (read(label, package) for label in (before, after))
    print(package)
    for label, sample in ((before, left), (after, right)):
        if sample:
            frames, janky, p90 = sample
            print(f"  {label}  {janky}/{frames} janky ({100*janky/frames:.1f}%), p90 {p90}")
        else:
            print(f"  {label}  no frames")
    if left and right:
        print(f"  jank change {100*(right[1]/right[0]-left[1]/left[0]):+.1f} percentage points")
PY
}

case ${1:-} in
    measure)
        [[ $# -ge 3 && $# -le 6 ]] || exit 2
        label=$2 seconds=$3
        [[ "$seconds" =~ ^[1-9][0-9]*$ && "${4:-shadow}" =~ ^(shadow|off|soft)$ \
            && "${5:-false}" =~ ^(true|false)$ && "${6:-false}" =~ ^(true|false)$ ]] || exit 2
        until_date=$("$adb_cmd" shell date '+%m-%d\ %H:%M:%S.000' | tr -d '\r')
        debug true "${4:-shadow}" "${5:-false}" "${6:-false}"
        trap 'debug false || true' EXIT
        reset_gfx
        echo "Run the matched workload now for $seconds seconds."
        sleep "$seconds"
        debug false
        trap - EXIT
        capture "$label" "$until_date"
        ;;
    reset)
        reset_gfx
        ;;
    capture)
        [[ $# -eq 2 ]] || exit 2
        capture "$2"
        ;;
    compare)
        [[ $# -eq 3 ]] || exit 2
        compare "$2" "$3"
        ;;
    fit)
        [[ $# -eq 2 ]] || exit 2
        capture "$2"
        "$adb_cmd" exec-out screencap -p >"$out/$2/screen.png"
        awk '/DEBUG_FRAMES pill fit=/{print}' "$out/$2/logcat" | tail -n 15
        ;;
    airplay)
        "$adb_cmd" shell pidof "$airplay" || true
        "$adb_cmd" shell dumpsys -t 3 activity -a services "$airplay"
        "$adb_cmd" shell cmd deviceidle whitelist | tr -d '\r' | awk -F, -v pkg="$airplay" '$2 == pkg'
        port=$("$adb_cmd" forward tcp:0 tcp:7000 | tr -d '\r')
        trap '"$adb_cmd" forward --remove "tcp:$port" >/dev/null' EXIT
        curl --fail --max-time 2 --silent --show-error --dump-header - --output /dev/null \
            "http://127.0.0.1:$port/info"
        ;;
    *)
        cat <<'USAGE'
Usage
  check_pill_performance.sh measure LABEL SECONDS [shadow|off|soft] [freezePulse] [redrawRing]
  check_pill_performance.sh reset
  check_pill_performance.sh capture LABEL
  check_pill_performance.sh compare BEFORE AFTER
  check_pill_performance.sh fit LABEL
  check_pill_performance.sh airplay

Before installing a candidate, record a baseline for each workload on the same TV.
Run matched workloads on the candidate. Keep process age, source video, and input cadence equal.
For ring isolation, start the same live preview and collect at least three trials per condition.
  shadow true true vs off true true  isolates glow with forced 30 fps redraws
  off false vs off true      isolates the pulse and its redraws
  shadow false vs soft false compares the visual alternatives at the same pulse rate
Count frames as well as jank. A frozen, otherwise static pill may produce no frames.
After glow/pulse runs, measure matched Home, fullscreen, switcher, All Apps from Home and
from an app, and volume HUD interactions. Inspect DEBUG_FRAMES for the worst phase and stage.
Run fit LABEL while Up Next or a long cast role is visible at normal and enlarged font scales.
Check the screenshot and the pill fit lines produced during measure. Repeat with reduced
motion. Check that remote seek keeps the bubble steady and that the doorbell overrides the pill.
For steady state, allow three hours without installs, reset at T0 and capture at +1 h/+3 h.
For AirPlay, inspect the Apex Performance row and run airplay while idle and during a cast.
After an idle receiver failure, allow up to five minutes plus the 10-second follow-up.
Review the Apex activity log for before/after state and check the ten-minute cooldown.
USAGE
        exit 2
        ;;
esac
