#!/usr/bin/env bash
# Run against the TV with Haven in the foreground on a tile with a long, working preview.
# ANDROID_SERIAL selects the TV. SMOOTHNESS_OUT saves the raw captures for a later report.
set -euo pipefail

home=com.homeswitch.launcher
adb_cmd=${ADB:-adb}
seconds=60

report() {
    python3 - "$home" "$seconds" "$@" <<'PY'
import collections
import pathlib
import re
import sys

package, seconds, preview, stills, log, sample = sys.argv[1:]
seconds = int(seconds)


def metrics(label, path):
    gfx = pathlib.Path(path).read_text()
    header = re.search(r"^\*\* Graphics info for pid \d+ \[" + re.escape(package) + r"\]", gfx, re.M)
    if header is None:
        raise SystemExit(f"{label}: launcher process missing from gfxinfo")
    block = gfx[header.end():].split("** Graphics info for pid ", 1)[0]

    def value(name):
        match = re.search(r"^" + name + r":\s*(\d+)", block, re.M)
        return int(match[1]) if match else None

    frames, janky = value("Total frames rendered"), value("Janky frames")
    if frames is None or janky is None or janky > frames:
        raise SystemExit(f"{label}: invalid frame counters")
    percent = 100 * janky / frames if frames else 0
    p50, p90 = (value(f"{n}th percentile") if frames else None for n in (50, 90))
    p50, p90 = (f"{n} ms" if n is not None else "n/a" for n in (p50, p90))
    print(f"{label} ({seconds} s): {frames} frames, {frames / seconds:.2f} fps, "
          f"{janky} janky ({percent:.2f}%), p50 {p50}, p90 {p90}")
    return frames, percent


on_frames, on_jank = metrics("Preview on", preview)
off_frames, _ = metrics("Preview off", stills)
lines = pathlib.Path(log).read_text().splitlines()
token = re.compile(r"\bsample=" + re.escape(sample) + r"(?:\s|$)")
trace = [line for line in lines if token.search(line)]
if not all(any(f"DEBUG_INVALIDATE {phase} " in line for line in trace) for phase in ("start", "end")):
    raise SystemExit("Incomplete DEBUG_INVALIDATE capture")

counts = collections.Counter(dict.fromkeys((
    "PillView", "PillSlot", "PillPlayback", "AvatarRing", "ModeDot", "ImageView",
    "BackdropScrim", "PlayerInfoSheet", "ScrollView", "MorphText",
), 0))
images = collections.Counter()
for line in trace:
    target = re.search(r"\binvalidate target=(\S+)", line)
    if target:
        counts[target[1].rsplit(".", 1)[-1]] += 1
        view = re.search(r"\bview=(.+)$", line)
        if view:
            images[view[1]] += 1

print(f"DEBUG_INVALIDATE idle (7 s): {sum(counts.values())} total")
for name, count in sorted(counts.items(), key=lambda entry: (-entry[1], entry[0])):
    print(f"  {name}: {count}")
for name, count in images.most_common():
    print(f"  Backdrop {name}: {count}")

idle_ok = off_frames <= seconds
preview_ok = on_frames > 0 and on_jank <= 15
print(f"Targets: idle ≤ 1 fps {'PASS' if idle_ok else 'FAIL'}, "
      f"preview jank ≤ 15% {'PASS' if preview_ok else 'FAIL'}")
sys.exit(0 if idle_ok and preview_ok else 1)
PY
}

if [[ ${1:-} == report && $# == 3 ]]; then
    report "$2/preview-on.gfxinfo" "$2/preview-off.gfxinfo" "$2/idle.logcat" "$3"
    exit
fi
if [[ $# != 0 ]]; then
    echo "Usage: $0 [report CAPTURE_DIRECTORY SAMPLE_ID]" >&2
    exit 2
fi

preview_status() {
    "$adb_cmd" shell am broadcast -a "$home.DEBUG_PREVIEW" -p "$home" --ez status true |
        sed -n 's/.*data="\([^"]*\)".*/\1/p'
}

preview() {
    "$adb_cmd" shell am broadcast -a "$home.DEBUG_PREVIEW" -p "$home" \
        --ez on "$1" --ez hold "${2:-false}" >/dev/null
}

[[ $("$adb_cmd" get-state) == device ]] || { echo "Connect adb to the TV first." >&2; exit 1; }
initial=$(preview_status)
case $initial in
    enabled,held,*) restore_on=true; restore_hold=true ;;
    enabled,rotating,*) restore_on=true; restore_hold=false ;;
    disabled,rotating,*) restore_on=false; restore_hold=false ;;
    *) echo "Open the updated Haven launcher on the TV first." >&2; exit 1 ;;
esac

if [[ -n ${SMOOTHNESS_OUT:-} ]]; then
    out=$SMOOTHNESS_OUT
    mkdir -p "$out"
else
    out=$(mktemp -d)
fi
cleanup() {
    preview "$restore_on" "$restore_hold" || true
    if [[ -z ${SMOOTHNESS_OUT:-} ]]; then rm -rf "$out"; fi
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

capture() {
    "$adb_cmd" shell dumpsys gfxinfo "$home" reset >/dev/null
    echo "Measuring $1 for $seconds seconds. Leave the remote idle."
    sleep "$seconds"
    "$adb_cmd" shell dumpsys gfxinfo "$home" >"$out/$1.gfxinfo"
}

preview false
preview true true
echo "Waiting for the preview to play."
deadline=$((SECONDS + 30))
until [[ $(preview_status) == enabled,held,playing ]]; do
    if (( SECONDS >= deadline )); then
        echo "Preview did not start. Focus a tile with a working preview and enable previews in Settings." >&2
        exit 1
    fi
    sleep 1
done
sleep 2  # Let the reveal finish before resetting gfxinfo.
capture preview-on
preview_end=$(preview_status)
preview false
sleep 2  # Let the still and pill settle before resetting gfxinfo.
[[ $(preview_status) == disabled,rotating,still ]] || { echo "Preview did not stop." >&2; exit 1; }
capture preview-off
sample="smoothness-$(date +%s)-$$"
"$adb_cmd" shell am broadcast -a "$home.DEBUG_INVALIDATE" -p "$home" \
    --ei durationMs 7000 --es sample "$sample" >/dev/null
echo "Tracing idle invalidations for 7 seconds."
sleep 7
"$adb_cmd" logcat -d -s HomeLauncher:D >"$out/idle.logcat"
if [[ -n ${SMOOTHNESS_OUT:-} ]]; then echo "Captures: $out (sample $sample)"; fi
rc=0
report "$out/preview-on.gfxinfo" "$out/preview-off.gfxinfo" "$out/idle.logcat" "$sample" || rc=$?
if [[ $preview_end != enabled,held,playing ]]; then
    echo "Preview ended during the sample. Rerun with a preview that stays playing for the full minute." >&2
    exit 1
fi
exit "$rc"
