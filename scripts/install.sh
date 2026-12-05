#!/bin/zsh
# Installs all four apps on an Android TV / Google TV box and grants their permissions.
# Usage: TV=192.168.1.50:5555 ./scripts/install.sh      (the box needs USB debugging on)
set -euo pipefail
cd "${0:A:h}/.."
: ${TV:?Set TV to the box address, e.g. TV=192.168.1.50:5555}
adb connect "$TV" >/dev/null
# A function, not A="adb -s $TV": zsh does not split variables into words, so "A shell ..." would fail.
A() { adb -s "$TV" "$@"; }
[[ "$(adb -s "$TV" get-state 2>/dev/null)" == "device" ]] || { echo "Can't reach $TV over adb." >&2; exit 1; }

# Record what this TV looked like before Bedroom TV, so scripts/undo.sh can put back exactly that.
# Written only once per TV: reinstalling never replaces the original record with Bedroom TV's own settings.
STATE_DIR="$HOME/.bedroom-tv/state"
STATE="$STATE_DIR/${TV//[^A-Za-z0-9._-]/_}.env"
if [[ ! -f "$STATE" ]]; then
  mkdir -p "$STATE_DIR" && chmod 700 "$HOME/.bedroom-tv" "$STATE_DIR"
  g() { A shell "$@" 2>/dev/null | tr -d '\r' | tail -1; }
  HOME_NOW=$(g cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME)
  [[ "$HOME_NOW" == com.homeswitch.* || "$HOME_NOW" == *"No activity"* ]] && HOME_NOW=""
  {
    echo "# Bedroom TV install record for $TV, $(date '+%Y-%m-%d %H:%M')"
    echo "PREV_HOME=${(q)HOME_NOW}"
    echo "PREV_A11Y_ENABLED=${(q)$(g settings get secure accessibility_enabled)}"
    echo "PREV_WINDOW_ANIM=${(q)$(g settings get global window_animation_scale)}"
    echo "PREV_TRANSITION_ANIM=${(q)$(g settings get global transition_animation_scale)}"
    echo "PREV_ANIMATOR=${(q)$(g settings get global animator_duration_scale)}"
    echo "PREV_TIME_12_24=${(q)$(g settings get system time_12_24)}"
  } > "$STATE"
  chmod 600 "$STATE"
  echo "Recorded this TV's current settings in $STATE (used by scripts/undo.sh)."
fi

# BEDROOM_TV_SKIP_BUILD=1 installs the APKs already in */build (e.g. to reinstall without rebuilding).
if [[ -z "${BEDROOM_TV_SKIP_BUILD:-}" ]]; then for app in home-switch home-launcher airplay-receiver apex; do ./$app/build.sh; done; fi
# Home Switch first: it defines the shared signature permission the others use.
A install -r home-switch/build/home-switch.apk
A install -r home-launcher/build/home-launcher.apk
A install -r airplay-receiver/build/airplay-receiver.apk
A install -r apex/build/apex.apk

# Home Switch: Home/Back button handling + Control Center
CUR=$(A shell settings get secure enabled_accessibility_services | tr -d '\r')
SVC=com.homeswitch.tv/com.homeswitch.tv.HomeKeyService
if [[ "$CUR" != *"$SVC"* ]]; then
  [[ -z "$CUR" || "$CUR" == "null" ]] && NEW=$SVC || NEW="${CUR}:${SVC}"
  A shell settings put secure enabled_accessibility_services "'$NEW'"
  A shell settings put secure accessibility_enabled 1
fi
A shell cmd notification allow_listener com.homeswitch.tv/com.homeswitch.tv.MediaListener
A shell pm grant com.homeswitch.tv android.permission.ACCESS_FINE_LOCATION

# Launcher: becomes the home screen; Settings may change motion/clock and read the Wi-Fi name
A shell cmd package set-home-activity com.homeswitch.launcher/.HomeActivity
A shell pm grant com.homeswitch.launcher android.permission.ACCESS_FINE_LOCATION
A shell pm grant com.homeswitch.launcher android.permission.WRITE_SECURE_SETTINGS
A shell appops set com.homeswitch.launcher WRITE_SETTINGS allow

# AirPlay receiver: may open its full-screen view from the background; start it now
A shell appops set com.homeswitch.airplay SYSTEM_ALERT_WINDOW allow
A shell am broadcast -a com.homeswitch.airplay.START -n com.homeswitch.airplay/.BootReceiver >/dev/null
# Apex: app sizes, file clean-up and corner alerts. Its helper asks once on the TV ("Always allow").
for op in GET_USAGE_STATS MANAGE_EXTERNAL_STORAGE SYSTEM_ALERT_WINDOW; do A shell appops set com.homeswitch.apex $op allow; done
A shell pm grant com.homeswitch.apex android.permission.ACCESS_FINE_LOCATION
echo "Done. Press Home on the remote."
