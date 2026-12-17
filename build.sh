#!/bin/bash
# 纯命令行构建 APK：aapt2 + javac + d8 + zipalign + apksigner
set -e

SDK="${ANDROID_HOME:-$HOME/android-sdk}"
BT="$SDK/build-tools/34.0.0"
AJ="$SDK/platforms/android-34/android.jar"
ROOT="$(cd "$(dirname "$0")" && pwd)"
cd "$ROOT"

echo "== 1/7 图标：使用已生成的 PNG，跳过自动绘制 =="

echo "== 2/7 编译资源 =="
rm -rf build/gen build/classes build/dex
mkdir -p build/gen build/classes build/dex
"$BT/aapt2" compile --dir res -o build/res.zip

echo "== 3/7 链接资源 + 生成 R.java =="
"$BT/aapt2" link -o build/app-unsigned.apk \
  -I "$AJ" \
  --manifest AndroidManifest.xml \
  --auto-add-overlay \
  build/res.zip \
  --java build/gen \
  --min-sdk-version 26 --target-sdk-version 34 \
  --version-code 1 --version-name 1.0

echo "== 4/7 编译 Java =="
find src build/gen -name "*.java" > build/sources.txt
javac -encoding UTF-8 -source 11 -target 11 -nowarn -cp "$AJ" -d build/classes @build/sources.txt

echo "== 5/7 转 dex =="
"$BT/d8" --release --min-api 26 --lib "$AJ" --output build/dex \
  $(find build/classes -name "*.class")
(cd build/dex && zip -q ../app-unsigned.apk classes.dex)

echo "== 6/7 对齐 =="
"$BT/zipalign" -f -p 4 build/app-unsigned.apk build/app-aligned.apk

echo "== 7/7 签名 =="
if [ ! -f build/ks.jks ]; then
  keytool -genkeypair -keystore build/ks.jks -alias speakscreen \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass speakscreen -keypass speakscreen \
    -dname "CN=SpeakScreen, O=Personal, L=Guangzhou, C=CN" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks build/ks.jks --ks-pass pass:speakscreen --key-pass pass:speakscreen \
  --v1-signing-enabled true --v2-signing-enabled true \
  --out "$ROOT/点读屏-1.0.apk" build/app-aligned.apk

"$BT/apksigner" verify --print-certs "$ROOT/点读屏-1.0.apk" | head -5
ls -lh "$ROOT/点读屏-1.0.apk"
echo "BUILD OK"
