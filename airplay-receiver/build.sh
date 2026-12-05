#!/bin/zsh
# Builds and signs the AirPlay receiver without Gradle. Output: build/airplay-receiver.apk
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
# The NDK ships one prebuilt toolchain per host OS (on Apple Silicon too it is darwin-x86_64).
case "$(uname -s)" in Darwin) HOST=darwin-x86_64 ;; Linux) HOST=linux-x86_64 ;; *) echo "Unsupported build host $(uname -s)" >&2; exit 1 ;; esac
NDK=$SDK/ndk/27.2.12479018/toolchains/llvm/prebuilt/$HOST/bin

rm -rf build && mkdir -p build/classes build/apk/lib/armeabi-v7a
# 1. Native FairPlay library (playfair, GPL-3.0) for the box's 32-bit ARM CPU
$NDK/armv7a-linux-androideabi26-clang -shared -fPIC -O2 -w -Ijni -Ijni/playfair \
  jni/playfair_jni.c jni/playfair/*.c -lm -Wl,--no-undefined -o build/apk/lib/armeabi-v7a/libplayfair.so
$NDK/llvm-strip build/apk/lib/armeabi-v7a/libplayfair.so
# 2. Manifest/resources, Java, dex
$BT/aapt2 link -I $JAR --manifest AndroidManifest.xml -o build/base.apk
javac -nowarn -Xlint:-options -source 8 -target 8 -bootclasspath $JAR -d build/classes $(find src ../shared/src/com/homeswitch/reliability -name '*.java')
(cd build/classes && jar cf ../classes.jar .)
$BT/d8 --min-api 26 --lib $JAR --output build/apk build/classes.jar
(cd build/apk && zip -q -r ../base.apk classes.dex lib)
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
$BT/apksigner sign --ks "$KS" --ks-pass "$KSPASS" --out build/airplay-receiver.apk build/aligned.apk
echo "Built: $PWD/build/airplay-receiver.apk"
