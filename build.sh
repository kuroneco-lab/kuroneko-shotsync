#!/bin/bash
# ShotSync build script (plain javac + Android SDK build-tools; no Gradle).
#
# Requirements:
#   - JDK 17 (java / javac / keytool on PATH, or JAVA_HOME set)
#   - Android SDK with build-tools 34.0.0 and platform android-34
#     (set ANDROID_HOME or ANDROID_SDK_ROOT to your SDK location)
# On the first build, a debug.keystore is generated automatically in this
# directory and used for signing. Keep it: reinstalls (upgrades) of the app
# require the same signing key, otherwise Android refuses the update and
# app data (including saved cloud connections) would be lost on uninstall.
set -e
if [ -n "$JAVA_HOME" ]; then export PATH=$JAVA_HOME/bin:$PATH; fi
SDK=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}
BT=$SDK/build-tools/34.0.0
AJ=$SDK/platforms/android-34/android.jar
cd "$(dirname "$0")"
# Launcher icons are stored in this repository as Base64 text files
# (res-icons/ic_launcher-<density>.b64); restore the PNGs here when they
# are missing. If the PNGs already exist, nothing happens.
for d in mdpi hdpi xhdpi xxhdpi xxxhdpi; do
  png="res/mipmap-$d/ic_launcher.png"
  b64="res-icons/ic_launcher-$d.b64"
  if [ ! -f "$png" ] && [ -f "$b64" ]; then
    mkdir -p "res/mipmap-$d"
    base64 -d "$b64" > "$png"
    echo "Restored $png from $b64"
  fi
done
rm -rf build && mkdir -p build/classes build/apk build/gen
$BT/aapt2 compile --dir res -o build/res.zip
$BT/aapt2 link -o build/base.apk -I "$AJ" --manifest AndroidManifest.xml --min-sdk-version 26 --target-sdk-version 34 --java build/gen build/res.zip
javac -encoding UTF-8 -source 8 -target 8 -classpath "$AJ" -d build/classes $(find src -name '*.java') $(find build/gen -name '*.java')
$BT/d8 --lib "$AJ" --output build/apk $(find build/classes -name '*.class')
cd build && zip -q base.apk -j apk/classes.dex && cd ..
cp build/base.apk build/app-unsigned.apk
if ! unzip -l build/app-unsigned.apk | grep -q classes.dex; then
  (cd build/apk && zip -q ../app-unsigned.apk classes.dex)
fi
$BT/zipalign -f 4 build/app-unsigned.apk build/app-aligned.apk
if [ ! -f debug.keystore ]; then
  keytool -genkeypair -keystore debug.keystore -alias debug -keyalg RSA -keysize 2048 -validity 10000 -storepass android -keypass android -dname "CN=Debug,O=ShotSync,C=JP"
fi
$BT/apksigner sign --ks debug.keystore --ks-pass pass:android --key-pass pass:android --out ShotSync-v1.02.apk build/app-aligned.apk
$BT/apksigner verify --print-certs ShotSync-v1.02.apk | head -3
ls -lh ShotSync-v1.02.apk
