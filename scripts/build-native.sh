#!/usr/bin/env bash
# 用 GraalVM native-image 构建「免 Java 运行时」的原生可执行文件（无 JVM）。
#
#   用法：./scripts/build-native.sh [--windows]
#   前置：GraalVM（含 native-image）在 PATH 或设置 GRAALVM_HOME；
#         --windows 需要在 **Windows** 上运行（native-image 不支持交叉编译），
#         并要求已安装 Visual Studio 生成工具（MSVC）。
#
# 产物：
#   产物目录：build/native-out/（可执行文件 + native-image 生成的 lib*.so，需同目录存放）
#
# 注意：native-image 在**构建期**就要确定所有类，所以这里不用 classes.bin
# 打包，而是直接编译出一份普通 class 目录再喂给 native-image；Boot 打包器
# 在原生构建里不参与。
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
BUILD="$ROOT/build"
CLASSES="$BUILD/native-classes"
RES="$BUILD/native-resources"
DIST="$ROOT/dist"

TARGET_WINDOWS=0
[[ "${1:-}" == "--windows" ]] && TARGET_WINDOWS=1

NATIVE_IMAGE=""
if [[ -n "${GRAALVM_HOME:-}" && -x "$GRAALVM_HOME/bin/native-image" ]]; then
    NATIVE_IMAGE="$GRAALVM_HOME/bin/native-image"
elif command -v native-image >/dev/null 2>&1; then
    NATIVE_IMAGE="$(command -v native-image)"
elif [[ -x "$JAVA_HOME/bin/native-image" ]]; then
    NATIVE_IMAGE="$JAVA_HOME/bin/native-image"
fi
if [[ -z "$NATIVE_IMAGE" ]]; then
    cat >&2 <<'MSG'
!!! 找不到 native-image。
    请安装 GraalVM（https://www.graalvm.org/downloads/），然后：
      export GRAALVM_HOME=/path/to/graalvm
      export PATH="$GRAALVM_HOME/bin:$PATH"
    GraalVM 21+ 的 JDK 自带 native-image；旧版需 `gu install native-image`。
MSG
    exit 1
fi
echo "== native-image：$NATIVE_IMAGE"
"$NATIVE_IMAGE" --version | head -2

echo "== 编译 class（普通 class 目录，不走 classes.bin）=="
rm -rf "$CLASSES" "$RES"
mkdir -p "$CLASSES" "$RES"
(cd "$ROOT/launcher-java/src/main/java" \
    && javac --release 17 -g:none -encoding UTF-8 -d "$CLASSES" $(find . -name '*.java'))
cp "$ROOT/launcher-java/src/main/resources/"* "$RES/"

echo "== 准备内嵌原生下载库 =="
mkdir -p "$RES/native"
if [[ "$TARGET_WINDOWS" -eq 1 ]]; then
    SRC="$BUILD/native-windows/mc_download.dll"
    [[ -f "$SRC" ]] || SRC="$ROOT/dist/windows-native/mc_download.dll"
    if [[ -f "$SRC" ]]; then
        cp "$SRC" "$RES/native/mc_download.dll"
        echo "     mc_download.dll $(stat -c%s "$SRC") B"
    else
        echo "     !!! 未找到 mc_download.dll（可先运行 scripts/build.sh --windows）"
    fi
    OUT_DIR="$BUILD/native-out"
    OUT="$OUT_DIR/forgotten-melody-native.exe"
else
    SRC="$ROOT/native-rust/target/release/libmc_download.so"
    if [[ -f "$SRC" ]]; then
        cp "$SRC" "$RES/native/libmc_download.so"
        echo "     libmc_download.so $(stat -c%s "$SRC") B"
    fi
    OUT_DIR="$BUILD/native-out"
    OUT="$OUT_DIR/forgotten-melody-native"
fi
mkdir -p "$OUT_DIR"

echo "== native-image 构建（几分钟，取决于机器）=="
set -x
"$NATIVE_IMAGE" \
    --no-fallback -O1 \
    -H:+AddAllCharsets \
    -H:+UnlockExperimentalVMOptions \
    -H:EnableURLProtocols=http,https \
    -H:+ReportExceptionStackTraces \
    -H:ConfigurationFileDirectories="$ROOT/scripts/native-image" \
    -H:IncludeResources='bgskin\.jpg|mclauncher\.png|native/.*' \
    -cp "$CLASSES:$RES" \
    com.forgottenmelody.Main \
    -o "$OUT"
set +x

SIZE=$(stat -c%s "$OUT")
echo "     -> $OUT（$SIZE B / $((SIZE / 1048576)) MB）"
cat <<MSG
提示：
  - 原生版不需要系统 Java；原生下载库已内嵌，首次运行释放到缓存目录；
  - 产物默认放在 build/native-out/（native-image 会同时生成若干 lib*.so / *.dll，
    它们必须和可执行文件放在同一目录）；
  - 请先在目标系统上试跑，确认能打开界面后再复制到 dist/ 发布。
MSG
