#!/bin/zsh
# Runs the real scripts/undo.sh against a simulated TV (fake-adb) in many starting states.
set -uo pipefail
cd "${0:A:h}/../.."
ROOT=$(mktemp -d "${TMPDIR:-/tmp}/undo-test.XXXXXX"); trap 'rm -rf "$ROOT"' EXIT
mkdir -p $ROOT/bin; ln -s "$PWD/scripts/tests/fake-adb" $ROOT/bin/adb
SVC=com.homeswitch.tv/com.homeswitch.tv.HomeKeyService
LX=com.google.android.apps.tv.launcherx
pass=0
UNDO=${UNDO:-scripts/undo.sh}   # override to test another version
fail() { echo "FAILED [$NAME]: $*"; tail -20 $ROOT/out; exit 1; }
ok() { pass=$((pass + 1)); }

# new_tv: fresh simulated TV with Bedroom TV installed, the launcher as home, and Google TV disabled by the user.
new_tv() {
  NAME=$1; T=$ROOT/tv-$NAME; H=$ROOT/home-$NAME
  mkdir -p $T/pkgs $T/settings/{secure,global,system} $H; touch $T/reachable
  for p in com.homeswitch.apex com.homeswitch.launcher com.homeswitch.airplay com.homeswitch.tv \
           com.example.reader com.plexapp.android; do echo enabled > $T/pkgs/$p; done
  for p in $LX com.google.android.tungsten.setupwraith com.netflix.ninja; do echo disabled > $T/pkgs/$p; done
  print -l com.homeswitch.launcher/.HomeActivity $LX/.home.HomeActivity com.omeda.arc/.MainActivity > $T/homes
  echo com.homeswitch.launcher/.HomeActivity > $T/home
  echo 1 > $T/settings/secure/accessibility_enabled
  echo 0.5 > $T/settings/global/window_animation_scale
}
state() { mkdir -p $H/.bedroom-tv/state; print -l "$@" > $H/.bedroom-tv/state/tv_5555.env; }
run_undo() { FAKE_TV=$T HOME=$H PATH="$ROOT/bin:$PATH" TV=tv:5555 zsh "$UNDO" "$@" > $ROOT/out 2>&1; RC=$?; }
get() { cat $T/settings/$1/$2 2>/dev/null || echo "<unset>"; }
pkg() { cat $T/pkgs/$1 2>/dev/null || echo "<gone>"; }

# 1. Another accessibility service stays on; only Home Switch is removed; master switch untouched.
new_tv keep-others; echo "com.example.reader/.Reader:${SVC}:com.b/com.b.Keys\$Inner" > $T/settings/secure/enabled_accessibility_services
echo enabled > $T/pkgs/com.omeda.arc
run_undo
[[ $(get secure enabled_accessibility_services) == 'com.example.reader/.Reader:com.b/com.b.Keys$Inner' ]] || fail "list is $(get secure enabled_accessibility_services)"; ok
[[ $(get secure accessibility_enabled) == 1 ]] || fail "master switch changed"; ok
for p in com.homeswitch.apex com.homeswitch.launcher com.homeswitch.airplay com.homeswitch.tv; do [[ $(pkg $p) == "<gone>" ]] || fail "$p still installed"; ok; done
[[ $(pkg com.plexapp.android) == enabled && $(pkg com.example.reader) == enabled ]] || fail "unrelated app touched"; ok
[[ $(pkg com.netflix.ninja) == disabled ]] || fail "user-disabled bloatware re-enabled"; ok
[[ $(pkg $LX) == disabled ]] || fail "Google TV launcher re-enabled although Arc is available"; ok
[[ $RC == 0 ]] || fail "exit $RC"; ok

# 2. Home Switch was the only service and the switch was off before install → list cleared, switch off.
new_tv only-ours; echo $SVC > $T/settings/secure/enabled_accessibility_services
state "PREV_A11Y_ENABLED=0" "PREV_HOME=''"
echo enabled > $T/pkgs/com.omeda.arc
run_undo
[[ $(get secure enabled_accessibility_services) == "<unset>" ]] || fail "list not cleared"; ok
[[ $(get secure accessibility_enabled) == 0 ]] || fail "switch not restored to off"; ok
[[ ! -f $H/.bedroom-tv/state/tv_5555.env ]] || fail "state file not retired after success"; ok

# 3. Only ours, but the switch was already on before install → leave it on.
new_tv switch-was-on; echo $SVC > $T/settings/secure/enabled_accessibility_services
state "PREV_A11Y_ENABLED=1"; echo enabled > $T/pkgs/com.omeda.arc
run_undo
[[ $(get secure accessibility_enabled) == 1 ]] || fail "switch turned off although it was on before"; ok

# 4. Recorded previous home (Arc) is restored; Google TV stays disabled.
new_tv prev-home; echo enabled > $T/pkgs/com.omeda.arc; state "PREV_HOME=com.omeda.arc/.MainActivity"
run_undo
[[ $(cat $T/home) == com.omeda.arc/.MainActivity ]] || fail "home is $(cat $T/home)"; ok
[[ $(pkg $LX) == disabled ]] || fail "stock launcher enabled without being asked"; ok

# 5. No other home screen left → Google TV launcher restored automatically so the TV stays usable.
new_tv no-home-left
run_undo
[[ $(pkg $LX) == enabled && $(pkg com.google.android.tungsten.setupwraith) == enabled ]] || fail "stock launcher not restored"; ok
[[ $(cat $T/home) == $LX/.home.HomeActivity ]] || fail "home not set to Google TV"; ok
grep -q "No home screen is left" $ROOT/out || fail "no explanation printed"; ok

# 6. --restore-stock-launcher forces it even when another home exists.
new_tv forced; echo enabled > $T/pkgs/com.omeda.arc
run_undo --restore-stock-launcher
[[ $(pkg $LX) == enabled && $(cat $T/home) == $LX/.home.HomeActivity ]] || fail "flag ignored"; ok

# 7. --restore-settings puts back recorded values; "null" means delete (back to default).
new_tv settings; echo enabled > $T/pkgs/com.omeda.arc
state "PREV_WINDOW_ANIM=1.0" "PREV_TRANSITION_ANIM=null" "PREV_ANIMATOR=0.5" "PREV_TIME_12_24=24"
echo 0.5 > $T/settings/global/transition_animation_scale; echo 12 > $T/settings/system/time_12_24
run_undo --restore-settings
[[ $(get global window_animation_scale) == 1.0 && $(get global transition_animation_scale) == "<unset>" \
   && $(get global animator_duration_scale) == 0.5 && $(get system time_12_24) == 24 ]] || fail "settings not restored"; ok
# ...and without the flag they are left alone.
new_tv settings-untouched; echo enabled > $T/pkgs/com.omeda.arc; state "PREV_WINDOW_ANIM=1.0"
run_undo
[[ $(get global window_animation_scale) == 0.5 ]] || fail "settings changed without --restore-settings"; ok

# 8. Already removed / nothing to do → succeeds, changes nothing.
new_tv nothing; for p in com.homeswitch.apex com.homeswitch.launcher com.homeswitch.airplay com.homeswitch.tv; do rm $T/pkgs/$p; done
echo enabled > $T/pkgs/com.omeda.arc; echo "com.example.reader/.Reader" > $T/settings/secure/enabled_accessibility_services
run_undo
[[ $RC == 0 && $(get secure enabled_accessibility_services) == com.example.reader/.Reader ]] || fail "rerun not harmless"; ok

# 9. A failing step is reported and makes the exit status non-zero (state file kept for a retry).
new_tv failing; echo enabled > $T/pkgs/com.omeda.arc; state "PREV_HOME=''"
print -r -- '#!/bin/zsh
[[ "$*" == *uninstall\ com.homeswitch.airplay* ]] && exit 1
exec '"$PWD"'/scripts/tests/fake-adb "$@"' > $ROOT/bin/adb.fail; chmod +x $ROOT/bin/adb.fail
mkdir -p $ROOT/binfail; ln -sf $ROOT/bin/adb.fail $ROOT/binfail/adb
FAKE_TV=$T HOME=$H PATH="$ROOT/binfail:$PATH" TV=tv:5555 zsh "$UNDO" > $ROOT/out 2>&1; RC=$?
[[ $RC != 0 ]] && grep -q "✗ uninstalled com.homeswitch.airplay" $ROOT/out || fail "failure not reported"; ok
[[ -f $H/.bedroom-tv/state/tv_5555.env ]] || fail "state file dropped after a failed run"; ok

# 10. Unreachable TV → clear error, nothing changed.
new_tv offline; rm $T/reachable; echo $SVC > $T/settings/secure/enabled_accessibility_services
run_undo
[[ $RC != 0 ]] && grep -q "Can't reach" $ROOT/out || fail "offline not detected"; ok
[[ $(get secure enabled_accessibility_services) == $SVC ]] || fail "changed something while offline"; ok

# 11. Full cycle on a clean simulated TV: install.sh → install.sh again → undo.sh → back where it started.
NAME=cycle; T=$ROOT/tv-cycle; H=$ROOT/home-cycle
mkdir -p $T/pkgs $T/settings/{secure,global,system} $H; touch $T/reachable
for p in com.example.reader com.plexapp.android com.omeda.arc; do echo enabled > $T/pkgs/$p; done
for p in $LX com.google.android.tungsten.setupwraith; do echo disabled > $T/pkgs/$p; done
print -l com.omeda.arc/.MainActivity com.homeswitch.launcher/.HomeActivity > $T/homes
echo com.omeda.arc/.MainActivity > $T/home
echo "com.example.reader/.Reader" > $T/settings/secure/enabled_accessibility_services
echo 0 > $T/settings/secure/accessibility_enabled
echo 1.0 > $T/settings/global/window_animation_scale
before=$(cd $T && for f in settings/*/* pkgs/* home; do print -r -- "$f=$(cat $f)"; done)
# install.sh runs from a scratch copy with placeholder APKs, independent of real build output.
mkdir -p $ROOT/repo/scripts; cp scripts/*.sh $ROOT/repo/scripts/
for app in home-switch home-launcher airplay-receiver apex; do mkdir -p $ROOT/repo/$app/build; touch $ROOT/repo/$app/build/$app.apk; done
inst() { (cd $ROOT/repo && FAKE_TV=$T HOME=$H PATH="$ROOT/bin:$PATH" TV=tv:5555 BEDROOM_TV_SKIP_BUILD=1 zsh scripts/install.sh > $ROOT/out 2>&1); RC=$?; }
inst
[[ $RC == 0 ]] || fail "install.sh exit $RC"; ok
for p in com.homeswitch.tv com.homeswitch.launcher com.homeswitch.airplay com.homeswitch.apex; do [[ $(pkg $p) == enabled ]] || fail "$p not installed"; ok; done
[[ $(get secure enabled_accessibility_services) == "com.example.reader/.Reader:$SVC" ]] || fail "install list: $(get secure enabled_accessibility_services)"; ok
[[ $(get secure accessibility_enabled) == 1 && $(cat $T/home) == com.homeswitch.launcher/.HomeActivity ]] || fail "install didn't enable/set home"; ok
grep -q "PREV_HOME=com.omeda.arc/.MainActivity" $H/.bedroom-tv/state/tv_5555.env && grep -q "PREV_A11Y_ENABLED=0" $H/.bedroom-tv/state/tv_5555.env || fail "state not recorded: $(cat $H/.bedroom-tv/state/tv_5555.env)"; ok
rec=$(cat $H/.bedroom-tv/state/tv_5555.env)
inst                                        # reinstall must not overwrite the original record or add the service twice
[[ "$(cat $H/.bedroom-tv/state/tv_5555.env)" == "$rec" ]] || fail "reinstall overwrote the record"; ok
[[ $(get secure enabled_accessibility_services) == "com.example.reader/.Reader:$SVC" ]] || fail "service added twice"; ok
run_undo
[[ $RC == 0 ]] || fail "undo exit $RC"; ok
after=$(cd $T && for f in settings/*/* pkgs/* home; do print -r -- "$f=$(cat $f)"; done)
[[ "$before" == "$after" ]] || { diff <(print -r -- "$before") <(print -r -- "$after"); fail "TV not back to its original state"; }; ok

echo "undo-test: ALL PASSED ($pass checks)"
