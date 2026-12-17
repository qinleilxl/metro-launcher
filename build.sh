#!/bin/bash
# Offline APK build. Requires Android SDK, JDK 21 and Kotlin CLI 2.x.
set -euo pipefail
cd "$(dirname "$0")"
: "${ANDROID_HOME:=$HOME/Library/Android/sdk}"
: "${KOTLIN_HOME:=/Applications/Android Studio.app/Contents/plugins/Kotlin/kotlinc}"
BT="$ANDROID_HOME/build-tools/35.0.0"
SDK="$ANDROID_HOME/platforms/android-35/android.jar"
SRC=app/src/main
mkdir -p build
OUT="$(mktemp -d "$PWD/build/tmp.XXXXXXXX")"
mkdir -p "$OUT/gen" "$OUT/r" "$OUT/dex" "$OUT/sdk"
(cd libs && shasum -a 256 -c SHA256SUMS)
LIBS=(libs/annotation-1.3.0.jar)
for aar in libs/shizuku-*.aar; do
    jarfile="$OUT/sdk/$(basename "$aar" .aar).jar"
    unzip -p "$aar" classes.jar > "$jarfile"
    LIBS+=("$jarfile")
done
CLASSPATH_EXTRA="$(IFS=:; echo "${LIBS[*]}")"
"$BT/aapt2" compile --dir "$SRC/res" -o "$OUT/res.zip"
"$BT/aapt2" link --manifest "$SRC/AndroidManifest.xml" -A "$SRC/assets" -I "$SDK" --java "$OUT/gen" -o "$OUT/metro.apk" "$OUT/res.zip"
"$BT/aidl" -I"$SRC/aidl" -o"$OUT/gen" "$SRC/aidl/com/metrostart/launcher/INavigationGrant.aidl"
javac -Xlint:-options --release 8 -classpath "$SDK" -d "$OUT/r" "$OUT/gen/com/metrostart/launcher/"*.java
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
SIGN="${SIGN_DIR:-$PWD/.local-signing}"
umask 077
mkdir -p "$SIGN"
if [ ! -f "$SIGN/metro.p12" ]; then
  openssl rand -hex 24 > "$SIGN/keypass"
  keytool -genkeypair -keyalg RSA -keysize 3072 -validity 10000 -keystore "$SIGN/metro.p12" -alias metro -dname "CN=Metro Launcher Local Builds" -storetype PKCS12 -storepass:file "$SIGN/keypass"
fi
"$BT/apksigner" sign --ks "$SIGN/metro.p12" --ks-key-alias metro --ks-pass "file:$SIGN/keypass" --out "$PWD/build/Metro-Launcher.apk" "$OUT/aligned.apk"
"$BT/apksigner" verify --verbose --print-certs build/Metro-Launcher.apk
"$BT/zipalign" -c -p 4 build/Metro-Launcher.apk
echo "Built $PWD/build/Metro-Launcher.apk"
