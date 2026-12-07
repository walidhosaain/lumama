#!/bin/bash
# Manual LUMA PLAYER build (no Gradle): aapt2 + javac + d8 + zipalign + apksigner.
# Toolchain: JDK 17, Android SDK platform-34, build-tools 34.0.0.
# Native libs: arm64-v8a only (from libvlc-all 3.6.0 AAR in build/deps/).
set -e
export _JAVA_OPTIONS="-Xmx384m"
JDK="$HOME/tools/jdk17/bin"
BT="$HOME/android-sdk/build-tools/34.0.0"
export PATH="$JDK:$BT:$PATH"
ANDROID_JAR="$HOME/android-sdk/platforms/android-34/android.jar"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DEPS="$ROOT/build/deps"
WORK="$ROOT/build/work"
rm -rf "$WORK"
mkdir -p "$WORK/compiled" "$WORK/gen" "$WORK/classes" "$WORK/dex" "$ROOT/build/signer"

# Unpack the LibVLC AAR (download it into build/deps/ first, see README).
if [ ! -f "$DEPS/aar/classes.jar" ]; then
  mkdir -p "$DEPS/aar"
  unzip -o -q "$DEPS/libvlc-all-3.6.0.aar" -d "$DEPS/aar"
fi

# Extract classes.jar from small AndroidX AARs that LibVLC references.
for aar in livedata core; do
  if [ ! -f "$DEPS/$aar-classes.jar" ]; then
    unzip -o -q "$DEPS/$aar.aar" classes.jar -d "$WORK/$aar-aar"
    cp "$WORK/$aar-aar/classes.jar" "$DEPS/$aar-classes.jar"
  fi
done

echo "--- aapt2 compile ---"
"$BT/aapt2" compile --dir "$ROOT/app/src/main/res" -o "$WORK/compiled/app.zip"
"$BT/aapt2" compile --dir "$DEPS/aar/res" -o "$WORK/compiled/libvlc.zip"

echo "--- aapt2 link ---"
"$BT/aapt2" link -o "$WORK/unsigned.apk" \
  -I "$ANDROID_JAR" \
  --manifest "$ROOT/app/src/main/AndroidManifest.xml" \
  --java "$WORK/gen" \
  --extra-packages org.videolan \
  --min-sdk-version 23 \
  --target-sdk-version 34 \
  --version-code 7 \
  --version-name 1.5 \
  -A "$DEPS/aar/assets" \
  "$WORK/compiled/app.zip" "$WORK/compiled/libvlc.zip"

echo "--- javac ---"
find "$WORK/gen" -name '*.java' > "$WORK/sources.txt"
echo "$ROOT/app/src/main/java/com/luma/player/MainActivity.java" >> "$WORK/sources.txt"
"$JDK/javac" -encoding UTF-8 -source 8 -target 8 \
  -bootclasspath "$ANDROID_JAR:$BT/core-lambda-stubs.jar" \
  -classpath "$DEPS/aar/classes.jar" \
  -d "$WORK/classes" @"$WORK/sources.txt"
echo "compiled OK"

echo "--- d8 ---"
"$BT/d8" --lib "$ANDROID_JAR" --min-api 23 --output "$WORK/dex" \
  $(find "$WORK/classes" -name '*.class') \
  "$DEPS/aar/classes.jar" \
  "$DEPS/annotation.jar"
# Note: LibVLC's DisplayManager/RendererDiscoverer reference AndroidX
# lifecycle/collection/core, but this app never instantiates them
# (attachViews is called with a null DisplayManager), so those jars are
# deliberately not dexed.
ls -lh "$WORK/dex"

echo "--- package dex + native libs (arm64-v8a) ---"
cp "$WORK/unsigned.apk" "$WORK/packaged.apk"
python3 - "$WORK/packaged.apk" "$WORK/dex/classes.dex" "$DEPS/aar/jni/arm64-v8a" <<'PY'
import sys, zipfile, os
apk, dex, jni = sys.argv[1], sys.argv[2], sys.argv[3]
with zipfile.ZipFile(apk, "a", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
    z.write(dex, "classes.dex")
    for name in sorted(os.listdir(jni)):
        if name.endswith(".so"):
            z.write(os.path.join(jni, name), "lib/arm64-v8a/" + name)
            print("added lib/arm64-v8a/" + name)
PY

echo "--- zipalign ---"
"$BT/zipalign" -f 4 "$WORK/packaged.apk" "$WORK/aligned.apk"
"$BT/zipalign" -c -v 4 "$WORK/aligned.apk" | tail -3

echo "--- sign ---"
KEYSTORE="$ROOT/build/signer/luma.keystore"
if [ -z "${LUMA_KEYSTORE_PASS:-}" ]; then
  echo "Set LUMA_KEYSTORE_PASS to your keystore password before building." >&2
  exit 1
fi
if [ ! -f "$KEYSTORE" ]; then
  "$JDK/keytool" -genkeypair -keystore "$KEYSTORE" -storepass "$LUMA_KEYSTORE_PASS" \
    -keypass "$LUMA_KEYSTORE_PASS" -alias luma -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Walid Hossain, O=LUMA PLAYER, C=BD"
  echo "generated persisted signer identity"
fi
export PATH="$JDK:$BT:$PATH"
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass "pass:$LUMA_KEYSTORE_PASS" \
  --key-pass "pass:$LUMA_KEYSTORE_PASS" --ks-key-alias luma \
  --out "$ROOT/luma-player.apk" "$WORK/aligned.apk"
"$BT/apksigner" verify --verbose "$ROOT/luma-player.apk"
echo "--- badging ---"
"$BT/aapt2" dump badging "$ROOT/luma-player.apk"
ls -lh "$ROOT/luma-player.apk"
sha256sum "$ROOT/luma-player.apk"
