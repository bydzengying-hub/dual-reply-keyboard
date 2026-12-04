#!/usr/bin/env bash
# 打包脚本：
#   ./tools/package.sh            # 有签名配置就打 release，没有就打 debug
#   ./tools/package.sh debug      # 强制 debug
#   ./tools/package.sh release    # 强制 release（缺签名配置会直接报错退出）
#
# 签名配置放在仓库外，用 JEV_KEYSTORE_PROPS 指定路径；默认读 ./keystore.properties。
set -euo pipefail

cd "$(dirname "$0")/.."
ROOT="$(pwd)"

MODE="${1:-auto}"

# ---- JDK ----
if [[ -z "${JAVA_HOME:-}" ]]; then
  if command -v /usr/libexec/java_home >/dev/null 2>&1 && /usr/libexec/java_home -v 17 >/dev/null 2>&1; then
    JAVA_HOME="$(/usr/libexec/java_home -v 17)"
  elif command -v javac >/dev/null 2>&1; then
    JAVA_HOME="$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")"
  else
    echo "!! 找不到 JDK，请先安装 JDK 17+ 或设置 JAVA_HOME" >&2
    exit 1
  fi
fi
export JAVA_HOME
echo "== JDK: $JAVA_HOME"

# ---- Android SDK ----
if [[ -z "${ANDROID_HOME:-}" ]]; then
  if [[ -f local.properties ]]; then
    ANDROID_HOME="$(grep -E '^sdk\.dir=' local.properties | head -1 | cut -d= -f2- || true)"
  fi
  if [[ -z "${ANDROID_HOME:-}" && -d "/opt/android-sdk" ]]; then
    ANDROID_HOME="/opt/android-sdk"
  fi
  if [[ -z "${ANDROID_HOME:-}" && -d "$HOME/Android/Sdk" ]]; then
    ANDROID_HOME="$HOME/Android/Sdk"
  fi
  if [[ -z "${ANDROID_HOME:-}" && -d "$HOME/Library/Android/sdk" ]]; then
    ANDROID_HOME="$HOME/Library/Android/sdk"
  fi
  if [[ -z "${ANDROID_HOME:-}" ]]; then
    echo "!! 找不到 Android SDK：export ANDROID_HOME=<路径> 或在 local.properties 写 sdk.dir=" >&2
    exit 1
  fi
fi
export ANDROID_HOME
echo "== SDK: $ANDROID_HOME"

# ---- 签名配置 ----
PROPS_PATH="${JEV_KEYSTORE_PROPS:-$ROOT/keystore.properties}"
HAS_SIGNING=0
if [[ -f "$PROPS_PATH" ]]; then
  HAS_SIGNING=1
  echo "== 签名: $PROPS_PATH"
else
  echo "== 签名: 没有（$PROPS_PATH 不存在，将输出 debug 签名包）"
fi

if [[ "$MODE" == "release" && $HAS_SIGNING -eq 0 ]]; then
  echo "!! 要打 release 但没有签名配置。" >&2
  echo "   创建 ${PROPS_PATH}，写入 storeFile / storePassword / keyAlias / keyPassword 后重试。" >&2
  exit 1
fi

if [[ "$MODE" == "debug" || ( "$MODE" == "auto" && $HAS_SIGNING -eq 0 ) ]]; then
  TASK=assembleDebug
  OUT_APK="app/build/outputs/apk/debug/app-debug.apk"
else
  TASK=assembleRelease
  OUT_APK="app/build/outputs/apk/release/app-release.apk"
fi

echo "== gradlew $TASK"
./gradlew "$TASK" --no-daemon

if [[ ! -f "$OUT_APK" ]]; then
  echo "!! 没找到产物 $OUT_APK" >&2
  exit 1
fi

# ---- 签名校验 ----
APKSIGNER="$ANDROID_HOME/build-tools/35.0.0/apksigner"
if [[ -x "$APKSIGNER" ]]; then
  echo "== apksigner verify"
  "$APKSIGNER" verify --print-certs "$OUT_APK" | head -8
fi

# ---- 输出到 apk/ ----
VERSION="$(grep -E 'versionName *= *"' app/build.gradle.kts | head -1 | sed -E 's/.*"([^"]*)".*/\1/')"
if [[ "$TASK" == "assembleDebug" ]]; then
  CHANNEL=debug
else
  CHANNEL=release
fi
mkdir -p apk
DEST="apk/dual-reply-keyboard-v${VERSION}-${CHANNEL}.apk"
cp "$OUT_APK" "$DEST"

SIZE="$(du -h "$DEST" | cut -f1)"
echo
echo "✅ 打包完成：${DEST}（${SIZE}）"
echo "   安装：adb install -r \"$DEST\""
