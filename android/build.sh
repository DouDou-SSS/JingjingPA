#!/bin/sh
set -eu

src=$(CDPATH='' cd "$(dirname "$0")" && pwd)
out=${1:?Specify a build output directory}
: "${JAVA_HOME:?Specify a JDK 17 directory}"
: "${PA_BUILD_TOOLS:?Specify an Android Build Tools directory}"
: "${PA_ANDROID_JAR:?Specify android.jar for Android API 27}"
: "${PA_SIGNING_KEY:?Specify a local keystore outside this checkout}"
: "${PA_WAKE_DEPS:?Specify the directory staged by android/prepare-wake.py}"

test ! -e "$out" || { echo "Use a fresh build directory"; exit 1; }
mkdir -p "$out/classes" "$out/dex"
out=$(CDPATH='' cd "$out" && pwd)
export JAVA_HOME
python3 -B "$src/clock_editor.py" > "$out/DialSpec.java"
"$JAVA_HOME/bin/javac" --release 8 \
    -classpath "$PA_ANDROID_JAR:$PA_WAKE_DEPS/sherpa.jar:$PA_WAKE_DEPS/kotlin-stdlib.jar" \
    -d "$out/classes" "$out/DialSpec.java" "$src"/src/local/pa/lx04/*.java
"$JAVA_HOME/bin/jar" --create --file "$out/compiled.jar" -C "$out/classes" .
"$PA_BUILD_TOOLS/d8" --min-api 27 --lib "$PA_ANDROID_JAR" --output "$out/dex" \
    "$out/compiled.jar" "$PA_WAKE_DEPS/sherpa.jar" "$PA_WAKE_DEPS/kotlin-stdlib.jar"
mkdir -p "$out/voice-assets/voice"
cp "$src/voice/awake.wav" "$out/voice-assets/voice/"
# Use the current keyword even when reusing an older model cache.
cp -R "$PA_WAKE_DEPS/assets/wake" "$out/voice-assets/"
cp "$src/wake/keywords.txt" "$src/wake/whale.txt" "$out/voice-assets/wake/"
"$PA_BUILD_TOOLS/aapt2" link -I "$PA_ANDROID_JAR" -A "$out/voice-assets" -A "$src/assets" \
    --manifest "$src/AndroidManifest.xml" -o "$out/base.apk"
(cd "$out/dex" && zip -q "$out/base.apk" classes*.dex)
(cd "$PA_WAKE_DEPS" && zip -q "$out/base.apk" lib/armeabi-v7a/libsherpa-onnx-jni.so)
"$PA_BUILD_TOOLS/zipalign" -f 4 "$out/base.apk" "$out/aligned.apk"
: "${PA_SIGNING_PASS_FILE:?Specify password file outside this checkout}"
"$PA_BUILD_TOOLS/apksigner" sign --ks "$PA_SIGNING_KEY" --ks-pass "file:$PA_SIGNING_PASS_FILE" \
    --out "$out/JingjingPA.apk" "$out/aligned.apk"
"$PA_BUILD_TOOLS/apksigner" verify --min-sdk-version 27 --verbose "$out/JingjingPA.apk"
