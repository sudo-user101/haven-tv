#!/bin/zsh
# Removes Bedroom TV from a TV box and reverses only the changes Bedroom TV made.
#
# Usage: TV=192.168.1.50:5555 ./scripts/undo.sh [--restore-stock-launcher] [--restore-settings]
#
#   (default)                 Uninstall the four apps, remove only Bedroom TV's accessibility service
#                             (other services stay on), and give Home back to the launcher that was
#                             in use before install.sh ran (recorded in ~/.bedroom-tv/state/).
#   --restore-stock-launcher  Also re-enable the Google TV launcher and its setup app
#                             (launcherx, setupwraith) and make it the home screen. Use this if you
#                             disabled them yourself. Done automatically only if no home screen
#                             would be left at all.
#   --restore-settings        Put back the animation speeds and 12/24-hour clock recorded at install
#                             (changed later from Bedroom TV's Settings app).
set -uo pipefail
cd "${0:A:h}/.."
: ${TV:?Set TV to the box address, e.g. TV=192.168.1.50:5555}

RESTORE_STOCK=0; RESTORE_SETTINGS=0
for arg in "$@"; do
  case $arg in
    --restore-stock-launcher) RESTORE_STOCK=1 ;;
    --restore-settings) RESTORE_SETTINGS=1 ;;
    *) echo "Unknown option: $arg" >&2; exit 2 ;;
  esac
done

adb connect "$TV" >/dev/null 2>&1
A() { adb -s "$TV" "$@"; }
sh_() { A shell "$@" 2>/dev/null | tr -d '\r'; }
if [[ "$(A get-state 2>/dev/null)" != "device" ]]; then
  echo "Can't reach $TV over adb (is USB debugging on, and the prompt accepted?)." >&2; exit 1
fi

failures=0
step() {  # step "description" command...
  if "${@:2}" >/dev/null 2>&1; then echo "  ✓ $1"; else echo "  ✗ $1 (failed — continuing)"; failures=$((failures + 1)); fi
}

STATE="$HOME/.bedroom-tv/state/${TV//[^A-Za-z0-9._-]/_}.env"
PREV_HOME=""; PREV_A11Y_ENABLED=""; PREV_WINDOW_ANIM=""; PREV_TRANSITION_ANIM=""; PREV_ANIMATOR=""; PREV_TIME_12_24=""
if [[ -f "$STATE" ]]; then
  source "$STATE"
  echo "Using the state recorded at install: $STATE"
else
  echo "No install record for $TV (installed before records existed); using safe defaults."
fi

SVC=com.homeswitch.tv/com.homeswitch.tv.HomeKeyService
APPS=(com.homeswitch.apex com.homeswitch.launcher com.homeswitch.airplay com.homeswitch.tv)

echo "1. Accessibility: removing only Home Switch"
CUR=$(sh_ settings get secure enabled_accessibility_services)
if [[ "$CUR" == *"$SVC"* ]]; then
  NEW=$(print -r -- "$CUR" | tr ':' '\n' | grep -v -x -F "$SVC" | grep -v '^$' | paste -sd: -)
  if [[ -z "$NEW" ]]; then
    step "no other accessibility services were on; clearing the list" A shell settings delete secure enabled_accessibility_services
  else
    step "kept: $NEW" A shell settings put secure enabled_accessibility_services "'$NEW'"
  fi
  # Master switch: back to its recorded value; if nothing was recorded, off only when no service is left.
  if [[ "$PREV_A11Y_ENABLED" == "0" || ( -z "$NEW" && ( -z "$PREV_A11Y_ENABLED" || "$PREV_A11Y_ENABLED" == "null" ) ) ]]; then
    step "accessibility master switch back off" A shell settings put secure accessibility_enabled 0
  fi
else
  echo "  ✓ Home Switch was not in the list (nothing to change)"
fi

echo "2. Uninstalling the apps"
for p in $APPS; do
  if sh_ pm list packages "$p" | grep -q -x "package:$p"; then step "uninstalled $p" A uninstall "$p"
  else echo "  ✓ $p not installed"; fi
done

echo "3. Home screen"
resolve_home() { sh_ cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME | tail -1; }
pkg_enabled() { sh_ pm list packages -e "$1" | grep -q -x "package:$1"; }
if (( RESTORE_STOCK )); then
  step "enabled Google TV setup (setupwraith)" A shell pm enable com.google.android.tungsten.setupwraith
  step "enabled Google TV launcher (launcherx)" A shell pm enable com.google.android.apps.tv.launcherx
  step "Google TV launcher is the home screen" A shell cmd package set-home-activity com.google.android.apps.tv.launcherx/.home.HomeActivity
elif [[ -n "$PREV_HOME" && "$PREV_HOME" != com.homeswitch.* ]] && pkg_enabled "${PREV_HOME%%/*}"; then
  step "home screen back to $PREV_HOME" A shell cmd package set-home-activity "$PREV_HOME"
else
  H=$(resolve_home)
  if [[ -z "$H" || "$H" == *"No activity"* ]]; then
    echo "  No home screen is left on the TV; restoring the Google TV launcher so the TV stays usable."
    step "enabled Google TV setup (setupwraith)" A shell pm enable com.google.android.tungsten.setupwraith
    step "enabled Google TV launcher (launcherx)" A shell pm enable com.google.android.apps.tv.launcherx
    step "Google TV launcher is the home screen" A shell cmd package set-home-activity com.google.android.apps.tv.launcherx/.home.HomeActivity
  else
    echo "  ✓ Home now opens: $H"
  fi
fi

if (( RESTORE_SETTINGS )); then
  echo "4. Display settings recorded at install"
  for pair in "window_animation_scale:$PREV_WINDOW_ANIM" "transition_animation_scale:$PREV_TRANSITION_ANIM" "animator_duration_scale:$PREV_ANIMATOR"; do
    k=${pair%%:*}; v=${pair#*:}
    if [[ -z "$v" || "$v" == "null" ]]; then step "$k back to default" A shell settings delete global "$k"
    else step "$k = $v" A shell settings put global "$k" "$v"; fi
  done
  if [[ -z "$PREV_TIME_12_24" || "$PREV_TIME_12_24" == "null" ]]; then step "clock format back to default" A shell settings delete system time_12_24
  else step "clock format = $PREV_TIME_12_24" A shell settings put system time_12_24 "$PREV_TIME_12_24"; fi
fi

echo
echo "Apex's helper key: revoke it on the TV under Developer options → Revoke USB debugging authorisations."
echo "Disabled bloatware is not touched: re-enable it with 'adb shell pm enable <package>' if you want it back."
if (( failures )); then echo "Finished with $failures failed step(s) — see ✗ above."; exit 1; fi
[[ -f "$STATE" ]] && mv "$STATE" "$STATE.undone-$(date +%Y%m%d-%H%M%S)"
echo "Bedroom TV removed."
