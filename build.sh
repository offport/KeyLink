#!/usr/bin/env bash
# Build and sign the APK without Gradle or Android Studio. Works on Linux, macOS, Windows (Git Bash) and in Termux.
#   ANDROID_JAR=/path/to/platforms/android-35/android.jar BUILD_TOOLS=/path/to/build-tools/35.0.0 ./build.sh [version-code] [version-name]
# Needs a JDK (javac, java, jar, keytool) on PATH or in JAVA_HOME. In Termux, where d8, aapt2, zipalign and apksigner
# are ordinary commands, leave BUILD_TOOLS unset. Output: out/<name>.apk, signed with a local debug key.
set -e
cd "$(dirname "$0")"
NAME=$(sed -n 's/.*android:label="\([^"]*\)".*/\1/p' AndroidManifest.xml | head -1 | tr 'A-Z' 'a-z')
VC=${1:-1}; VN=${2:-1.0}; MIN=26; TARGET=35
: "${ANDROID_JAR:?set ANDROID_JAR to an android.jar (API 35)}"
J=${JAVA_HOME:+$JAVA_HOME/bin/}
if [ -n "$BUILD_TOOLS" ]; then
  d8() { "${J}java" -cp "$BUILD_TOOLS/lib/d8.jar" com.android.tools.r8.D8 "$@"; }
  apksigner() { "${J}java" -jar "$BUILD_TOOLS/lib/apksigner.jar" "$@"; }
  aapt2() { "$BUILD_TOOLS/aapt2" "$@"; }
  zipalign() { "$BUILD_TOOLS/zipalign" "$@"; }
fi
rm -rf obj out && mkdir -p obj out
find src -name '*.java' > out/sources.txt
"${J}javac" -nowarn -Xlint:-options --release 8 -cp "$ANDROID_JAR" -d obj @out/sources.txt
find obj -name '*.class' > out/classes.txt
d8 --lib "$ANDROID_JAR" --min-api $MIN --output out @out/classes.txt
aapt2 compile --dir res -o out/res.zip
aapt2 link -o out/unsigned.apk -I "$ANDROID_JAR" --manifest AndroidManifest.xml -R out/res.zip --auto-add-overlay \
  --min-sdk-version $MIN --target-sdk-version $TARGET --version-code "$VC" --version-name "$VN"
(cd out && "${J}jar" uf unsigned.apk classes.dex)
"${J}jar" uf out/unsigned.apk assets        # added here, not with aapt2 -A: on Windows that stores sub-folder paths with backslashes
zipalign -f -p 4 out/unsigned.apk out/aligned.apk
KS=${KEYSTORE:-$HOME/.android-debug.keystore}
[ -f "$KS" ] || "${J}keytool" -genkeypair -keystore "$KS" -storepass android -keypass android -alias debug \
  -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Debug" >/dev/null 2>&1
apksigner sign --ks "$KS" --ks-pass "pass:${KEYSTORE_PASS:-android}" --out "out/$NAME.apk" out/aligned.apk
rm -f out/unsigned.apk out/aligned.apk out/res.zip out/sources.txt out/classes.txt out/classes.dex "out/$NAME.apk.idsig"
ls -la "out/$NAME.apk"
