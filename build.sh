#!/bin/bash
# ============================================================================
# 家机锁 com.as.jiajilock · 手工打包（不碰 gradle、不联网）
# aapt2 -> javac -> d8 -> zip -> zipalign -> apksigner
# 用法：bash build.sh
# ============================================================================
set -u

SDK=/root/android-sdk
BT=$SDK/build-tools/34.0.0
PLATFORM=$SDK/platforms/android-34/android.jar
# build-tools 里的 aapt2 是 x86_64，这台是 aarch64，跑不动；用系统里这份 arm 版
AAPT=/usr/local/bin/aapt2w
HERE=$(cd "$(dirname "$0")" && pwd)
OUT=$HERE/build

# Shizuku 客户端库（手工下载的 classes.jar）
JARS="$HERE/libs/shizuku-api.jar:$HERE/libs/shizuku-provider.jar:$HERE/libs/shizuku-aidl.jar"

VERSION_NAME=2.7.3+2
# versionCode 由版本名推导：major*100000 + minor*1000 + patch*10 + build号
# 2.7.0+2 -> 207002 / 2.7.10+0 -> 207100 / 2.8.0+0 -> 208000（旧公式这后两个都算成 20800 会撞）
# 以前要和 Manifest 两处手改，忘改一次更新通道就永远 noop
VERSION_CODE=$(python3 - "$VERSION_NAME" <<'PYV'
import re, sys
v = sys.argv[1]
m = re.match(r"(\d+)\.(\d+)\.(\d+)(?:\+(\d+))?", v)
a, b_, c, d = m.groups() if m else ("2", "7", "0", "0")
print(int(a) * 100000 + int(b_) * 1000 + int(c) * 10 + int(d or 0))
PYV
)
# 顺手把 Manifest 里的版本号同步成一致（aapt2 会覆盖，但源码里看着一致）
python3 - "$HERE/AndroidManifest.xml" "$VERSION_CODE" "$VERSION_NAME" <<'PYM'
import io, re, sys
p, code, name = sys.argv[1], sys.argv[2], sys.argv[3]
s = io.open(p, encoding="utf-8").read()
s = re.sub(r'android:versionCode="[^"]*"', 'android:versionCode="%s"' % code, s, count=1)
s = re.sub(r'android:versionName="[^"]*"', 'android:versionName="%s"' % name, s, count=1)
io.open(p, "w", encoding="utf-8").write(s)
PYM
echo "versionName=$VERSION_NAME versionCode=$VERSION_CODE"
MIN_SDK=26
TARGET_SDK=30

KS=${KS:-$HERE/ds.keystore}
KS_ALIAS=${KS_ALIAS:-ds}
# 签名密码不写在仓库里：优先环境变量 KS_PASS，其次本地 sign.properties（已 gitignore）
KS_PASS=${KS_PASS:-}
if [ -z "$KS_PASS" ] && [ -f "$HERE/sign.properties" ]; then
    KS_PASS=$(sed -n 's/^pass=//p' "$HERE/sign.properties" | head -1)
fi
if [ -z "$KS_PASS" ]; then
    echo "缺少签名密码：export KS_PASS=xxx，或在项目根写 sign.properties（一行 pass=xxx）"; exit 1
fi

rm -rf "$OUT"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"

echo "[1/6] aapt2 compile 资源"
"$AAPT" compile --dir "$HERE/res" -o "$OUT/res.zip" || exit 1

echo "[2/6] aapt2 link"
"$AAPT" link \
  -o "$OUT/base.apk" \
  -I "$PLATFORM" \
  --manifest "$HERE/AndroidManifest.xml" \
  --java "$OUT/gen" \
  --min-sdk-version $MIN_SDK \
  --target-sdk-version $TARGET_SDK \
  --version-code $VERSION_CODE \
  --version-name "$VERSION_NAME" \
  "$OUT/res.zip" || exit 1

echo "[3/6] javac"
find "$HERE/src" "$OUT/gen" -name '*.java' > "$OUT/sources.txt"
javac -encoding UTF-8 -nowarn -source 8 -target 8 \
  -bootclasspath "$PLATFORM" -classpath "$PLATFORM:$JARS" \
  -d "$OUT/classes" @"$OUT/sources.txt" > "$OUT/javac.log" 2>&1
if [ $? -ne 0 ]; then echo "javac 失败："; tail -40 "$OUT/javac.log"; exit 1; fi
echo "      $(find "$OUT/classes" -name '*.class' | wc -l) 个 class"

echo "[4/6] d8 -> dex"
"$BT/d8" --release --min-api $MIN_SDK --lib "$PLATFORM" \
  --output "$OUT/dex" $(find "$OUT/classes" -name '*.class') \
  "$HERE/libs/shizuku-api.jar" "$HERE/libs/shizuku-provider.jar" "$HERE/libs/shizuku-aidl.jar" > "$OUT/d8.log" 2>&1
if [ $? -ne 0 ]; then echo "d8 失败："; tail -40 "$OUT/d8.log"; exit 1; fi

echo "[5/6] 合包 + 对齐"
cp "$OUT/base.apk" "$OUT/unsigned.apk"
( cd "$OUT/dex" && zip -q "$OUT/unsigned.apk" classes.dex ) || exit 1
if "$BT/zipalign" -f 4 "$OUT/unsigned.apk" "$OUT/aligned.apk" 2>/dev/null; then
  echo "      zipalign ok"
  SIGN_IN="$OUT/aligned.apk"
else
  echo "      zipalign 跳过（x86_64 二进制跑不动，不影响安装）"
  SIGN_IN="$OUT/unsigned.apk"
fi

echo "[6/6] 签名"
APK="$OUT/jiaji-lock-$VERSION_NAME.apk"
"$BT/apksigner" sign --ks "$KS" --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" \
  --ks-key-alias "$KS_ALIAS" --out "$APK" "$SIGN_IN" || exit 1
"$BT/apksigner" verify --print-certs "$APK" | head -4
echo
echo "OK -> $APK"
ls -la "$APK"