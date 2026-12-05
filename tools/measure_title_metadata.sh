#!/bin/zsh
# Runs the production title ladder on the dev machine using Android Studio's Android runtime.
# Optional environment variables match the keys.json names in upper case.
set -euo pipefail
cd "${0:A:h}/.."
STUDIO=${ANDROID_STUDIO:-/Applications/Android Studio.app}
LAYOUTLIB=${ANDROID_LAYOUTLIB:-$STUDIO/Contents/plugins/design-tools/lib/layoutlib.jar}
[[ -f "$LAYOUTLIB" ]] || { echo "Set ANDROID_LAYOUTLIB to Android Studio's layoutlib.jar." >&2; exit 2; }
if [[ -z "${JAVA_HOME:-}" ]]; then
  for j in "$STUDIO/Contents/jbr/Contents/Home" "$(/usr/libexec/java_home 2>/dev/null || true)"; do
    [[ -n "$j" && -x "$j/bin/javac" ]] && { export JAVA_HOME=$j; break; }
  done
fi
[[ -n "${JAVA_HOME:-}" ]] && export PATH="$JAVA_HOME/bin:$PATH"
SDK=${ANDROID_SDK:-/opt/homebrew/share/android-commandlinetools}
PLATFORM=$SDK/platforms/android-30/android.jar
[[ -f "$PLATFORM" ]] || { echo "Set ANDROID_SDK to an SDK with platforms/android-30." >&2; exit 2; }
command -v javac >/dev/null || { echo "Set JAVA_HOME to a JDK (17+)." >&2; exit 2; }
OUT=$(mktemp -d "${TMPDIR:-/tmp}/bedroom-tv-metadata.XXXXXX")
trap 'rm -rf "$OUT"' EXIT
javac -nowarn -Xlint:-options -source 8 -target 8 -bootclasspath "$PLATFORM" -d "$OUT" \
  $(find home-launcher/src shared/src -name '*.java') home-launcher/test-device/MetadataBenchmark.java
# The host has no Android playback or main Looper to coordinate.
cat > "$OUT/Workers.java" <<'JAVA'
package com.homeswitch.launcher;
final class Workers {
    static void waitForNetworkWindow() { }
    static void waitForBulkWindow() { }
}
JAVA
cat > "$OUT/SystemClock.java" <<'JAVA'
package android.os;
public final class SystemClock {
    public static long elapsedRealtime() { return System.nanoTime() / 1_000_000L; }
}
JAVA
javac -d "$OUT" "$OUT/Workers.java" "$OUT/SystemClock.java"
java -cp "$OUT:$LAYOUTLIB" com.homeswitch.launcher.MetadataBenchmark tools/metadata_titles.tsv home-launcher/assets/providers.json "$@"
