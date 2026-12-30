#!/bin/bash
# Offline APK build. Requires Android SDK, JDK 21 and Kotlin CLI 2.x.
set -euo pipefail
cd "$(dirname "$0")"
: "${ANDROID_HOME:=$HOME/Library/Android/sdk}"
: "${KOTLIN_HOME:=/Applications/Android Studio.app/Contents/plugins/Kotlin/kotlinc}"
BT="$ANDROID_HOME/build-tools/35.0.0"
SDK="$ANDROID_HOME/platforms/android-35/android.jar"
SRC=app/src/main
SIGN="${SIGN_DIR:-$PWD/.local-signing}"
APK="$PWD/build/Metro-Launcher.apk"
LINK_ARGS=(--manifest "$SRC/AndroidManifest.xml")
TEST_APK=""
if (( $# )); then
    if [[ $# != 3 || $1 != --test || ! $2 =~ ^[0-9]+\.[0-9]+\.[0-9]+$ || ! $3 =~ ^[1-9][0-9]*$ ]]; then
        echo "Usage: ./build.sh [--test VERSION VERSION_CODE]" >&2
        exit 2
    fi
    # Test builds must update the published app in place. Never generate a new key here.
    SIGN="${SIGN_DIR:-$PWD/../signing}"
    RELEASE_CERT="2908b7f5ecabcf6e55d3d3626e7b8e9bdab42a493b0bd7e7f90a703809363c0d"
    if [[ ! -r "$SIGN/metro.p12" || ! -r "$SIGN/keypass" ]]; then
        echo "Missing release signing files. Set SIGN_DIR to the existing release key directory." >&2
        exit 1
    fi
    cert=$(keytool -exportcert -alias metro -keystore "$SIGN/metro.p12" -storepass:file "$SIGN/keypass" | shasum -a 256)
    if [[ ${cert%% *} != "$RELEASE_CERT" ]]; then
        echo "Signing certificate does not match the published Metro Launcher." >&2
        exit 1
    fi
    LINK_ARGS+=(--replace-version --version-name "$2-test" --version-code "$3")
    TEST_APK="$PWD/build/Metro-Launcher-$2-test.apk"
fi
mkdir -p build
OUT="$(mktemp -d "$PWD/build/tmp.XXXXXXXX")"
mkdir -p "$OUT/gen" "$OUT/r" "$OUT/dex" "$OUT/sdk"
(cd libs && shasum -a 256 -c SHA256SUMS)
LIBS=(libs/annotation-1.3.0.jar libs/bc*-jdk15to18-1.84.jar)
for aar in libs/shizuku-*.aar; do
    jarfile="$OUT/sdk/$(basename "$aar" .aar).jar"
    unzip -p "$aar" classes.jar > "$jarfile"
    LIBS+=("$jarfile")
done
CLASSPATH_EXTRA="$(IFS=:; echo "${LIBS[*]}")"
"$BT/aapt2" compile --dir "$SRC/res" -o "$OUT/res.zip"
"$BT/aapt2" link "${LINK_ARGS[@]}" -A "$SRC/assets" -I "$SDK" --java "$OUT/gen" -o "$OUT/metro.apk" "$OUT/res.zip"
for source in "$SRC/aidl/com/metrostart/launcher/"*.aidl; do
    "$BT/aidl" -p"${SDK%/*}/framework.aidl" -I"$SRC/aidl" -o"$OUT/gen" "$source"
done
javac -Xlint:-options --release 8 -classpath "$SDK" -d "$OUT/r" "$OUT/gen/com/metrostart/launcher/"*.java
# Use only the library sources from the pinned upstream archive. Keep our small
# transport/lifecycle changes reviewable separately from the dependency.
unzip -q libs/libadb-android-bc-b6c301d.zip '*/libadb/src/main/java/*' -d "$OUT/sdk"
ADB_SRC=("$OUT"/sdk/libadb-*/libadb/src/main/java)
patch -s -p1 -d "$ADB_SRC/io/github/muntashirakon/adb" < libs/libadb-metro.patch
find "$ADB_SRC" -name '*.java' -print0 | xargs -0 javac -Xlint:-options --release 8 -classpath "$SDK:$CLASSPATH_EXTRA" -d "$OUT/r"
"$KOTLIN_HOME/bin/kotlinc" -Xjdk-release=8 -classpath "$SDK:$OUT/r:$CLASSPATH_EXTRA" "$SRC/java" -d "$OUT/metro.jar"
jar cf "$OUT/res.jar" -C "$OUT/r" .
R8_JAR="${R8_JAR:-/Applications/Android Studio.app/Contents/plugins/android/lib/r8.jar}"
if [ -f "$R8_JAR" ]; then
    DEX=(java -cp "$R8_JAR" com.android.tools.r8.D8)
else
    DEX=("$BT/d8")
fi
"${DEX[@]}" --release --min-api 26 --lib "$SDK" --output "$OUT/dex" "$OUT/metro.jar" "$OUT/res.jar" "${LIBS[@]}" "$KOTLIN_HOME/lib/kotlin-stdlib.jar" "$KOTLIN_HOME/lib/annotations-13.0.jar"
zip -qj "$OUT/metro.apk" "$OUT/dex/"*.dex
"$BT/zipalign" -f -p 4 "$OUT/metro.apk" "$OUT/aligned.apk"
umask 077
if [[ -z "$TEST_APK" && ! -f "$SIGN/metro.p12" ]]; then
  mkdir -p "$SIGN"
  openssl rand -hex 24 > "$SIGN/keypass"
  keytool -genkeypair -keyalg RSA -keysize 3072 -validity 10000 -keystore "$SIGN/metro.p12" -alias metro -dname "CN=Metro Launcher Local Builds" -storetype PKCS12 -storepass:file "$SIGN/keypass"
fi
"$BT/apksigner" sign --ks "$SIGN/metro.p12" --ks-key-alias metro --ks-pass "file:$SIGN/keypass" --out "$OUT/signed.apk" "$OUT/aligned.apk"
"$BT/apksigner" verify --verbose --print-certs "$OUT/signed.apk" | tee "$OUT/verification.txt"
"$BT/zipalign" -c -p 4 "$OUT/signed.apk"
if [[ -n "$TEST_APK" ]]; then
    grep -Fxq "Signer #1 certificate SHA-256 digest: $RELEASE_CERT" "$OUT/verification.txt"
    cp "$OUT/signed.apk" "$TEST_APK"
    echo "Built $TEST_APK"
fi
mv "$OUT/signed.apk" "$APK"
if [[ -f "$OUT/signed.apk.idsig" ]]; then mv "$OUT/signed.apk.idsig" "$APK.idsig"; fi
echo "Built $APK"
