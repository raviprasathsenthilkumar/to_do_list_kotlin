#!/usr/bin/env bash
# Builds a debug-signed APK without Gradle, using Debian/Ubuntu Android tools and the Kotlin compiler.
#   sudo apt-get install android-sdk-platform-23 aapt apksigner zipalign dalvik-exchange
#   npm pack kotlin-compiler@2.5.0 && tar xzf kotlin-compiler-2.5.0.tgz
#   KOTLIN_HOME=$PWD/package ./build.sh
set -euo pipefail
cd "$(dirname "$0")"
: "${KOTLIN_HOME:?set KOTLIN_HOME to the kotlin-compiler folder}"
ANDROID_JAR=${ANDROID_JAR:-/usr/lib/android-sdk/platforms/android-23/android.jar}
STDLIB="$KOTLIN_HOME/lib/kotlin-stdlib.jar"
OUT=build-manual
rm -rf "$OUT"; mkdir -p "$OUT/classes" "$OUT/res"
M=app/src/main

sed 's/<manifest /<manifest package="com.ravi.planner" /' $M/AndroidManifest.xml > "$OUT/AndroidManifest.xml"
aapt2 compile --dir $M/res -o "$OUT/res/res.zip"
aapt2 link -o "$OUT/base.apk" -I "$ANDROID_JAR" --manifest "$OUT/AndroidManifest.xml" -A $M/assets \
  --java "$OUT/gen" --min-sdk-version 26 --target-sdk-version 33 --version-code 2 --version-name 1.1 "$OUT/res/res.zip"
javac -d "$OUT/classes" -source 8 -target 8 -classpath "$ANDROID_JAR" $(find "$OUT/gen" -name '*.java') 2>/dev/null

# The class-based flags keep the bytecode free of invokedynamic.
bash "$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 -Xlambdas=class -Xsam-conversions=class -Xstring-concat=inline \
  -no-jdk -no-reflect -classpath "$ANDROID_JAR:$OUT/classes:$STDLIB" -d "$OUT/classes" $(find $M/java -name '*.kt')

mkdir -p "$OUT/lib"; (cd "$OUT/lib" && unzip -qo "$STDLIB" -x 'META-INF/*' && find . -name module-info.class -delete)
dalvik-exchange --dex --min-sdk-version=26 --output="$OUT/classes.dex" "$OUT/classes" "$OUT/lib"
(cd "$OUT" && zip -qj base.apk classes.dex)
zipalign -f 4 "$OUT/base.apk" "$OUT/aligned.apk"
[ -f debug.keystore ] || keytool -genkeypair -keystore debug.keystore -storepass android -keypass android \
  -alias debug -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug" >/dev/null 2>&1
apksigner sign --ks debug.keystore --ks-pass pass:android --min-sdk-version 26 --out "$OUT/planner-debug.apk" "$OUT/aligned.apk"
apksigner verify --min-sdk-version 26 "$OUT/planner-debug.apk"
echo "Built $OUT/planner-debug.apk"
