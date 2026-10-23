#!/usr/bin/env bash
# 发布前自测：编译 Java、跑单元测试、Rust 测试、离屏渲染、打包 JAR 完整性。
# 用法：./scripts/selftest.sh
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
CLASSES="$ROOT/build/selftest-classes"
STAGE="$ROOT/build/selftest-stage"
rm -rf "$CLASSES" "$STAGE"
mkdir -p "$CLASSES" "$STAGE"

echo "== [1/8] 编译 Java（--release 8 -g:none） =="
(cd "$ROOT/launcher-java/src/main/java" \
    && javac --release 8 -g:none -encoding UTF-8 -d "$CLASSES" $(find . -name '*.java'))
echo "     OK"

echo "== [2/8] 单元测试（JSON / 版本模型 / 启动参数） =="
javac -encoding UTF-8 -cp "$CLASSES" -d "$CLASSES" "$ROOT/tools/LauncherTest.java" 2>/dev/null \
    || javac --release 8 -encoding UTF-8 -cp "$CLASSES" -d "$CLASSES" "$ROOT/tools/LauncherTest.java"
java -cp "$CLASSES" LauncherTest

echo "== [3/8] Rust 核心测试 =="
(cd "$ROOT/native-rust" && cargo test --offline --quiet)

echo "== [4/8] 打包 JAR（classes.bin + 资源） =="
python3 "$ROOT/scripts/packjar.py" "$CLASSES" "$ROOT/launcher-java/src/main/resources" \
    "$ROOT/build/selftest.jar"
cp "$ROOT/build/selftest.jar" "$STAGE/"
cp "$ROOT/launcher-java/src/main/resources/"* "$STAGE/" 2>/dev/null || true

echo "== [5/8] 打包 JAR 完整性（类定义 / 原生库） =="
if [[ -f "$ROOT/dist/linux/libmc_download.so" ]]; then
    cp "$ROOT/dist/linux/libmc_download.so" "$STAGE/"
elif [[ -f "$ROOT/dist/linux/libmc_download.so.deflate" ]]; then
    # 发行版放的是压缩库：顺带验证 NativeCore 能解压并加载
    cp "$ROOT/dist/linux/libmc_download.so.deflate" "$STAGE/"
fi
javac --release 8 -cp "$CLASSES" -d "$STAGE" "$ROOT/tools/PackedCheck.java"
(cd "$STAGE" && java --enable-native-access=ALL-UNNAMED -cp selftest.jar:. PackedCheck)

echo "== [6/8] 离屏渲染（主界面 + 对话框） =="
javac --release 8 -cp "$CLASSES:$STAGE" -d "$STAGE" "$ROOT/tools/UiShot3.java" \
    "$ROOT/tools/DialogShot.java" "$ROOT/tools/RetroShot.java"
java -cp "$CLASSES:$STAGE" UiShot3
java --enable-native-access=ALL-UNNAMED -cp "$CLASSES:$STAGE" DialogShot
java -cp "$CLASSES:$STAGE" RetroShot "$ROOT/build/selftest-home"

echo "== [7/8] 新增界面渲染（收藏页 / Java 管理） =="
javac --release 8 -cp "$CLASSES:$STAGE" -d "$STAGE" "$ROOT/tools/FavoritesShot.java"
java -cp "$CLASSES:$STAGE" FavoritesShot "$ROOT/build/selftest-home"

echo "== [8/8] 动态库可单独发布（C ABI / ctypes） =="
"$ROOT/scripts/test-capi.sh" | tail -6

echo
echo "全部自测通过 ✓"
