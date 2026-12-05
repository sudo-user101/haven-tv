#!/bin/zsh
# Runs the tests that need Android's own classes (org.json) on the TV itself, through app_process.
# Nothing is installed and nothing appears on screen; the files are removed afterwards.
# Usage: TV=192.168.1.50:5555 ./scripts/device-test.sh
set -euo pipefail
cd "${0:A:h}/.."
: ${TV:?Set TV to the box address, e.g. TV=192.168.1.50:5555}
if [[ -z "${JAVA_HOME:-}" ]]; then
  JAVA_HOME=$HOME/Library/Java/JavaVirtualMachines/jbr-21.0.11/Contents/Home
  [[ -x "$JAVA_HOME/bin/javac" ]] || JAVA_HOME=$(/usr/libexec/java_home 2>/dev/null || true)
fi
export PATH="$JAVA_HOME/bin:$PATH"
SDK=${ANDROID_SDK:-/opt/homebrew/share/android-commandlinetools}
BT=$SDK/build-tools/35.0.0
JAR=$SDK/platforms/android-30/android.jar
adb connect "$TV" >/dev/null 2>&1 || true
[[ "$(adb -s "$TV" get-state 2>/dev/null)" == "device" ]] || { echo "Can't reach $TV over adb." >&2; exit 1; }

OUT=$(mktemp -d "${TMPDIR:-/tmp}/bedroom-tv-devtest.XXXXXX")
trap 'rm -rf "$OUT"' EXIT
mkdir -p "$OUT/classes"
javac -nowarn -Xlint:-options -source 8 -target 8 -bootclasspath "$JAR" -d "$OUT/classes" \
  $(find home-launcher/src shared/src -name '*.java') home-launcher/test-device/*.java
(cd "$OUT/classes" && jar cf ../t.jar .)
"$BT/d8" --min-api 26 --lib "$JAR" --output "$OUT" "$OUT/t.jar"
R=/data/local/tmp/bedroom-tv-tests
adb -s "$TV" shell "mkdir -p $R"
adb -s "$TV" push "$OUT/classes.dex" "$R/tests.dex" >/dev/null
adb -s "$TV" push home-launcher/assets/providers.json "$R/providers.json" >/dev/null
rc=0
echo "== com.homeswitch.launcher.FeedDeviceTest (on $TV)"
adb -s "$TV" shell "CLASSPATH=$R/tests.dex app_process /system/bin com.homeswitch.launcher.FeedDeviceTest $R/providers.json" || rc=1
adb -s "$TV" shell "rm -rf $R"
exit $rc
