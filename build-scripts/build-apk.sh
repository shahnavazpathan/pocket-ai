#!/bin/bash
# Builds PocketAI.apk without Gradle: aapt2 -> javac -> d8 -> add native libs -> zipalign -> apksigner
# Settings (environment variables):
#   BUILD_DIR     folder with the tools, NDK, prebuilt libraries and native builds (default: ../pocket-ai-build)
#   TOOLS         folder with jdk/, bt/ (build-tools) and plat/ (android.jar)   (default: $BUILD_DIR/tools)
#   KEYSTORE      your signing keystore (.jks) — never commit it
#   KEY_PASS_FILE text file holding the keystore password — never commit it
#   VN / VC       override versionName / versionCode (normally read from version.properties)
set -e
SRC="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
B="${BUILD_DIR:-$SRC/../pocket-ai-build}"
T="${TOOLS:-$B/tools}"
# version comes from version.properties (Semantic Versioning); VN/VC environment variables override it for test builds
if [ -f "$SRC/version.properties" ]; then
  : ${VN:=$(sed -n 's/^versionName=//p' "$SRC/version.properties" | tr -d '\r')}
  : ${VC:=$(sed -n 's/^versionCode=//p' "$SRC/version.properties" | tr -d '\r')}
fi
echo "Building Pocket AI $VN (build $VC)"
OUT="${OUT_DIR:-$SRC}"
[ -n "$KEYSTORE" ] && [ -f "$KEYSTORE" ] || { echo "Set KEYSTORE to your signing keystore (.jks)"; exit 1; }
[ -n "$KEY_PASS_FILE" ] && [ -f "$KEY_PASS_FILE" ] || { echo "Set KEY_PASS_FILE to a file containing the keystore password"; exit 1; }
JAVA_HOME=$(ls -d "$T"/jdk/*/ | head -1); export JAVA_HOME; export PATH="$JAVA_HOME/bin:$PATH"
BT=$(ls -d "$T"/bt/*/ | head -1); JAR=$(ls "$T"/plat/*/android.jar | head -1)
NDK=$B/android-ndk-r27c
W=$B/apkwork; rm -rf $W; mkdir -p $W/gen $W/classes $W/dex $W/lib/arm64-v8a
CP="$(cygpath -m "$JAR");$(cygpath -m "$B/libs/vosk/classes.jar");$(cygpath -m "$B/libs/jna/classes.jar")"
"$BT/aapt2.exe" compile --dir "$SRC/res" -o $W/res.zip
"$BT/aapt2.exe" link -o $W/base.apk -I "$JAR" --manifest "$SRC/AndroidManifest.xml" -A "$SRC/assets" $W/res.zip \
  --java $W/gen --min-sdk-version 26 --target-sdk-version 34 --version-code ${VC:-1} --version-name ${VN:-1.0} \
  -0 gguf -0 json
{ find $W/gen -name '*.java'; find "$SRC/src/java" -name '*.java'; } | while read -r f; do echo "\"$(cygpath -m "$f")\""; done > $W/sources.txt
javac -encoding UTF-8 --release 8 -classpath "$CP" -nowarn -Xlint:-options -d $W/classes \
  @$W/sources.txt
java -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --lib "$JAR" --min-api 26 --release --output $W/dex \
  $(find $W/classes -name '*.class') $B/libs/vosk/classes.jar $B/libs/jna/classes.jar
"$NDK/toolchains/llvm/prebuilt/windows-x86_64/bin/llvm-strip.exe" --strip-unneeded -o $W/lib/arm64-v8a/libpocketai.so $B/native-arm64/libpocketai.so
"$NDK/toolchains/llvm/prebuilt/windows-x86_64/bin/llvm-strip.exe" --strip-unneeded -o $W/lib/arm64-v8a/libpocketwhisper.so $B/whisper-arm64/libpocketwhisper.so
cp $B/libs/vosk/jni/arm64-v8a/libvosk.so $B/libs/jna/jni/arm64-v8a/libjnidispatch.so $B/sherpa/jniLibs/arm64-v8a/libsherpa-onnx-jni.so $B/sherpa/jniLibs/arm64-v8a/libonnxruntime.so $W/lib/arm64-v8a/
cd $W
python - <<'PY'
import zipfile, shutil, os
shutil.copy("base.apk","unsigned.apk")
with zipfile.ZipFile("unsigned.apk","a") as z:
    z.write("dex/classes.dex","classes.dex", compress_type=zipfile.ZIP_DEFLATED)
    for f in os.listdir("lib/arm64-v8a"):
        z.write("lib/arm64-v8a/"+f, "lib/arm64-v8a/"+f, compress_type=zipfile.ZIP_STORED)
PY
"$BT/zipalign.exe" -p -f 4 unsigned.apk aligned.apk
PW=$(tr -d '\r\n' < "$KEY_PASS_FILE")
java -jar "$BT/lib/apksigner.jar" sign --ks "$KEYSTORE" --ks-pass "pass:$PW" --key-pass "pass:$PW" --out "$OUT/PocketAI.apk" aligned.apk
java -jar "$BT/lib/apksigner.jar" verify "$OUT/PocketAI.apk" && echo SIGNED_OK
ls -la "$OUT/PocketAI.apk"
