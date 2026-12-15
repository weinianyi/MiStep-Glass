#!/bin/bash
# Linux 等价 build.ps1：固定签名钥匙复用，dex/so 不压缩存储，zipalign -P16，v1+v2 签名
set -euo pipefail
cd "$(dirname "$0")"
export JAVA_HOME=$HOME/workspace/android-tools/jdk-17.0.21.1+2
export PATH=$JAVA_HOME/bin:$PATH
SDK=$HOME/workspace/android-tools/sdk
BT=$SDK/build-tools/37.0.0
ANDROID=$SDK/platforms/android-34/android.jar
XPOSED=libs/xposed-api-82.jar
SRC=module/src/main
KS=$HOME/workspace/mistep/mistep-test.keystore
ALIAS=mistep
# 固定钥匙：不存在才生成，密码存 signing.env(600) 复用
if [ ! -f signing.env ]; then
  echo "MISTEP_KS_PASS=$(head -c 18 /dev/urandom | base64 | tr -d '/+=')" > signing.env
  chmod 600 signing.env
fi
source signing.env
if [ ! -f "$KS" ]; then
  keytool -genkeypair -keystore "$KS" -alias "$ALIAS" -keyalg RSA -keysize 2048 \
    -validity 10000 -storepass "$MISTEP_KS_PASS" -keypass "$MISTEP_KS_PASS" \
    -dname "CN=MiStep Test"
  chmod 600 "$KS"
fi
rm -rf build-linux && mkdir -p build-linux/classes build-linux/native build-linux/dex build-linux/stage/lib/arm64-v8a dist
export MISTEP_JAVA_BIN=$JAVA_HOME/bin MISTEP_ANDROID_JAR=$ANDROID MISTEP_CLASSES=$PWD/build-linux/classes
for t in java javac javap jar; do export MISTEP_$(echo $t|tr a-z A-Z)=$JAVA_HOME/bin/$t; done
find $SRC/java -name '*.java' > build-linux/sources.txt
echo "java sources: $(wc -l < build-linux/sources.txt)"
javac -encoding UTF-8 -nowarn --release 17 -classpath "$ANDROID:$XPOSED" -d build-linux/classes @build-linux/sources.txt
CLANG=$(find $SDK/ndk -path '*linux-x86_64/bin/clang++' | head -1)
"$CLANG" --target=aarch64-linux-android28 -std=c++17 -O2 -fPIC -fno-exceptions -fno-rtti \
  -fvisibility=hidden -static-libstdc++ -Wall -Wextra -Werror -Wl,-z,max-page-size=16384 \
  -shared $SRC/cpp/native_raw_input.cpp -Wl,-z,defs -Wl,-z,relro,-z,now -llog -ldl -lm \
  -o build-linux/native/libmistep_raw.so
$BT/aapt2 compile --dir $SRC/res -o build-linux/resources.zip
mkdir -p build-linux/assets/mistep/licenses
cp LICENSE THIRD_PARTY_NOTICES.md build-linux/assets/mistep/licenses/
cp libs/licenses/* build-linux/assets/mistep/licenses/ 2>/dev/null || true
printf 'MiStep-Glass 1.0.40 (maintained by weinianyi, based on JIUSIS/MiStep)\nPackage: com.jiusis.mistep\nSource: https://github.com/JIUSIS/MiStep\n' > build-linux/assets/mistep/licenses/SOURCE.txt
$BT/aapt2 link -o build-linux/base.apk -I $ANDROID --manifest $SRC/AndroidManifest.xml \
  -A $SRC/assets --min-sdk-version 34 --target-sdk-version 37 build-linux/resources.zip
jar --create --file build-linux/classes.jar -C build-linux/classes .
$BT/d8 --min-api 34 --lib $ANDROID --lib $XPOSED --output build-linux/dex build-linux/classes.jar
cp build-linux/dex/classes.dex build-linux/stage/
cp build-linux/native/libmistep_raw.so build-linux/stage/lib/arm64-v8a/
cp build-linux/base.apk build-linux/packed.apk
# 关键：dex 与 so 必须 Stored 不压缩（extractNativeLibs=false，压缩 so 会装不上报损坏）
jar --update --file build-linux/packed.apk --no-compress \
  -C build-linux/stage classes.dex \
  -C build-linux/stage lib/arm64-v8a/libmistep_raw.so \
  -C build-linux assets/mistep/licenses
$BT/zipalign -f -P 16 4 build-linux/packed.apk build-linux/aligned.apk
$BT/apksigner sign --ks "$KS" --ks-key-alias "$ALIAS" \
  --ks-pass "pass:$MISTEP_KS_PASS" --key-pass "pass:$MISTEP_KS_PASS" \
  --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled false \
  --out dist/MiStep-Glass-1.0.40.apk build-linux/aligned.apk
$BT/apksigner verify --verbose --print-certs dist/MiStep-Glass-1.0.40.apk
$BT/zipalign -c -P 16 4 dist/MiStep-Glass-1.0.40.apk && echo "zipalign -P16 OK"
$BT/aapt dump badging dist/MiStep-Glass-1.0.40.apk | head -3
unzip -lv dist/MiStep-Glass-1.0.40.apk | grep -E 'classes.dex|libmistep|resources.arsc'
cp dist/MiStep-Glass-1.0.40.apk ~/workspace/your_files/MiStep-Glass-v1.0.40-发布候选.apk
md5sum ~/workspace/your_files/MiStep-Glass-v1.0.40-发布候选.apk; ls -l ~/workspace/your_files/MiStep-Glass-v1.0.40-发布候选.apk
