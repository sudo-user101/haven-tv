#!/usr/bin/env bash
# On an authorized TV, select a viewing mode and start full-screen playback before running.
# Repeat in each mode. For a restart check, force-stop/reopen Haven in the same mode and set
# ROTATION_PREVIOUS to the first run's label when starting the second run.
set -euo pipefail

if [[ $# -lt 1 || $# -gt 3 || ! $1 =~ ^[a-zA-Z0-9][a-zA-Z0-9._-]*$ ]]; then
    echo "Usage: $0 LABEL [NEXTS=50] [WAIT_SECONDS=8]" >&2
    exit 2
fi

app=com.homeswitch.launcher
adb_cmd=${ADB:-adb}
root=${ROTATION_OUT:-rotation-check}
out=$root/$1
previous=${ROTATION_PREVIOUS:-}
if [[ -n $previous && ( ! $previous =~ ^[a-zA-Z0-9][a-zA-Z0-9._-]*$ || $previous == "$1" ) ]]; then
    exit 2
fi
nexts=${2:-50}
wait_seconds=${3:-8}
[[ $nexts =~ ^[1-9][0-9]*$ && $wait_seconds =~ ^[1-9][0-9]*$ ]] || exit 2
mkdir -p "$out"
"$adb_cmd" shell pidof "$app" >"$out/pid"
"$adb_cmd" shell dumpsys meminfo "$app" >"$out/before.meminfo"
"$adb_cmd" logcat -T 1 -v threadtime -s HomeLauncher >"$out/logcat" &
log_pid=$!
trap 'kill "$log_pid" 2>/dev/null || true; wait "$log_pid" 2>/dev/null || true' EXIT
sleep 1
for ((step=0; step < nexts; step++)); do
    "$adb_cmd" shell input keyevent KEYCODE_MEDIA_NEXT
    sleep "$wait_seconds"
done
"$adb_cmd" shell dumpsys meminfo "$app" >"$out/after.meminfo"
kill "$log_pid" 2>/dev/null || true
wait "$log_pid" 2>/dev/null || true
trap - EXIT

python3 - "$out" "$nexts" "$previous" <<'PY'
from pathlib import Path
import re
import sys

out, requested = Path(sys.argv[1]), int(sys.argv[2])
log = (out / "logcat").read_text(errors="replace")
pattern = r"rotation shown: id=(.*?) parent=(.*?) app=(\S+) mode=(\S+)"
rows = re.findall(pattern, log)
for app, mode in sorted({(app, mode) for _, _, app, mode in rows}):
    played = [(video, parent) for video, parent, a, m in rows if (a, m) == (app, mode)]
    unique = len({video for video, _ in played})
    same_parent = sum(
        parent == previous and parent != "null" and not parent.startswith("channel:")
        for (_, parent), (_, previous) in zip(played[1:], played)
    )
    print(f"{app} / {mode}: {unique} unique / {len(played)} starts ({requested} Nexts sent), "
          f"{same_parent} consecutive same-parent starts")
for op in ("read", "write"):
    timings = sorted(map(int, re.findall(rf"catalogue {op}: .*?ms=(\d+)", log)))
    if timings:
        print(f"Catalogue {op}: {len(timings)} samples, p50 {timings[len(timings)//2]} ms, "
              f"max {timings[-1]} ms")
for label in ("before", "after"):
    info = (out / f"{label}.meminfo").read_text()
    match = re.search(r"TOTAL PSS:\s*(\d+)|^\s*TOTAL\s+(\d+)", info, re.M)
    if match:
        print(f"{label} PSS: {next(value for value in match.groups() if value)} KiB")
print(f"Catalogue/adjacent/verified plans: {len(re.findall(r'full next: .* tier=[123] ', log))}")
previous_label = sys.argv[3]
if previous_label:
    previous = out.parent / previous_label
    previous_rows = re.findall(pattern, (previous / "logcat").read_text(errors="replace"))
    def title_parents(entries):
        return {(parent, app, mode) for _, parent, app, mode in entries
                if parent.startswith(("title:", "tmdb:", "imdb:", "tvmaze:"))}
    restarted = (previous / "pid").read_text() != (out / "pid").read_text()
    overlap = title_parents(previous_rows) & title_parents(rows)
    print(f"Restart PID changed: {restarted}. Shared exact title parents across runs: {len(overlap)}")
if not rows:
    sys.exit("No observed playback starts. Verify the TV is in full screen and use a mode that logs playback history.")
PY
