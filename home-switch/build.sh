#!/bin/zsh
# Builds and signs Home Switch without Gradle. Output: build/home-switch.apk
set -euo pipefail
cd "${0:A:h}"
# JDK: $JAVA_HOME, else the JetBrains Runtime used so far, else the system JDK.
if [[ -z "${JAVA_HOME:-}" ]]; then
  JAVA_HOME=$HOME/Library/Java/JavaVirtualMachines/jbr-21.0.11/Contents/Home
  [[ -x "$JAVA_HOME/bin/javac" ]] || JAVA_HOME=$(/usr/libexec/java_home 2>/dev/null || { j=$(command -v javac) && echo "${j:A:h:h}"; } || true)
fi
[[ -x "$JAVA_HOME/bin/javac" ]] || { echo "No JDK found: set JAVA_HOME (JDK 17+)." >&2; exit 1; }
export JAVA_HOME
export PATH="$JAVA_HOME/bin:$PATH"
SDK=${ANDROID_SDK:-/opt/homebrew/share/android-commandlinetools}
BT=$SDK/build-tools/35.0.0
JAR=$SDK/platforms/android-30/android.jar

rm -rf build && mkdir -p build/classes build/dex
$BT/aapt2 compile --dir res -o build/res.zip
mkdir -p build/assets/fonts
cp ../home-launcher/assets/fonts/{Inter-SemiBold.ttf,Inter-OFL.txt} build/assets/fonts/
$BT/aapt2 link -A build/assets -I $JAR --manifest AndroidManifest.xml -o build/base.apk build/res.zip
javac -nowarn -Xlint:-options -source 8 -target 8 -bootclasspath $JAR -d build/classes $(find src ../shared/src -name '*.java')
(cd build/classes && jar cf ../classes.jar .)
$BT/d8 --min-api 26 --lib $JAR --output build/dex build/classes.jar
(cd build/dex && zip -q ../base.apk classes.dex)
$BT/zipalign -f -p 4 build/base.apk build/aligned.apk

# Sign with the private key kept outside the repo (~/.bedroom-tv); created on first build.
KS=${BEDROOM_TV_KEYSTORE:-$HOME/.bedroom-tv/signing.jks}
if [ ! -f "$KS" ]; then
  mkdir -p "${KS:h}" && chmod 700 "${KS:h}"
  openssl rand -hex 16 > "${KS:h}/key.pass" && chmod 600 "${KS:h}/key.pass"
  keytool -genkeypair -keystore "$KS" -storepass:file "${KS:h}/key.pass" -keypass:file "${KS:h}/key.pass" \
    -alias homeswitch -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Bedroom TV" >/dev/null 2>&1
  chmod 600 "$KS"
fi
# The password is passed by file or environment, never on the command line (visible in `ps`).
if [[ -n "${BEDROOM_TV_KEY_PASS:-}" ]]; then KSPASS=env:BEDROOM_TV_KEY_PASS; else KSPASS=file:${KS:h}/key.pass; fi
$BT/apksigner sign --ks "$KS" --ks-pass "$KSPASS" --out build/home-switch.apk build/aligned.apk
echo "Built: $PWD/build/home-switch.apk"
