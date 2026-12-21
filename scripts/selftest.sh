#!/usr/bin/env bash
# SPDX-License-Identifier: LGPL-3.0-or-later
# Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
# 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。

set -euo pipefail
SECONDS=0

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
CLASSES="$ROOT/build/selftest-classes"
STAGE="$ROOT/build/selftest-stage"
rm -rf "$CLASSES" "$STAGE"
mkdir -p "$CLASSES" "$STAGE"

echo "== [1/7] 编译 Java（--release 8 -g:none） =="
"$ROOT/scripts/compile-java.sh" "$CLASSES" | sed 's/^/     /' 
echo "     OK"

echo "== [2/7] 单元测试（JSON / 版本模型 / 启动参数） =="
javac --release 8 -encoding UTF-8 -cp "$CLASSES" -d "$CLASSES" \
    "$ROOT/tools/LauncherTest.java" "$ROOT/tools/ReuseSafetyTest.java" \
    "$ROOT/tools/NetworkSecurityTest.java" "$ROOT/tools/PreflightTest.java" \
    "$ROOT/tools/TransferSnapshotTest.java" "$ROOT/tools/JavaPluginSmokeTest.java"
java -Dmclauncher.selftest.offline=true -cp "$CLASSES" LauncherTest
(cd "$ROOT" && java -cp "$CLASSES" com.forgottenmelody.mc.ReuseSafetyTest)
java -cp "$CLASSES" NetworkSecurityTest
java -cp "$CLASSES" PreflightTest
(cd "$ROOT" && java -cp "$CLASSES" TransferSnapshotTest)
(cd "$ROOT" && java -cp "$CLASSES" JavaPluginSmokeTest)

echo "== [3/7] Rust 核心测试 =="
(cd "$ROOT/native-rust" && cargo test --offline --quiet)

echo "== [4/7] 打包 JAR（classes.bin + 资源） =="
SELFTEST_RES="$ROOT/build/selftest-resources"
rm -rf "$SELFTEST_RES" && mkdir -p "$SELFTEST_RES"
cp -r "$ROOT/launcher-java/ui/src/main/resources/." "$SELFTEST_RES/" 2>/dev/null || true
[[ -d "$ROOT/plugins" ]] && { mkdir -p "$SELFTEST_RES/plugins"; cp -r "$ROOT/plugins/." "$SELFTEST_RES/plugins/"; }
python3 "$ROOT/scripts/packjar.py" "$CLASSES" "$SELFTEST_RES" \
    "$ROOT/build/selftest.jar"
cp "$ROOT/build/selftest.jar" "$STAGE/"
cp "$SELFTEST_RES/"* "$STAGE/" 2>/dev/null || true

echo "== [5/7] 打包 JAR 完整性（类定义 / 原生库） =="
if [[ -f "$ROOT/dist/linux/libmc_download.so" ]]; then
    cp "$ROOT/dist/linux/libmc_download.so" "$STAGE/"
elif [[ -f "$ROOT/dist/linux/libmc_download.so.deflate" ]]; then
    # 发行版放的是压缩库：顺带验证 NativeCore 能解压并加载
    cp "$ROOT/dist/linux/libmc_download.so.deflate" "$STAGE/"
fi
javac --release 8 -cp "$CLASSES" -d "$STAGE" "$ROOT/tools/PackedCheck.java"
(cd "$STAGE" && java --enable-native-access=ALL-UNNAMED -cp selftest.jar:. PackedCheck)

echo "== [6/7] 离屏渲染（4 个界面程序并行） =="
if [[ "${SKIP_SHOTS:-0}" == "1" ]]; then
    echo "     SKIP_SHOTS=1，跳过界面截图（省约 10 秒）"
else
javac --release 8 -cp "$CLASSES:$STAGE" -d "$STAGE" "$ROOT/tools/UiShot3.java" \
    "$ROOT/tools/DialogShot.java" "$ROOT/tools/RetroShot.java" "$ROOT/tools/FavoritesShot.java"
SHOT_LOGS="$ROOT/build/selftest-shots"
rm -rf "$SHOT_LOGS" && mkdir -p "$SHOT_LOGS"
JAVA_OPTS="-Dmclauncher.selftest.offline=true -Djava.awt.headless=false"
java $JAVA_OPTS -cp "$CLASSES:$STAGE" UiShot3 > "$SHOT_LOGS/ui.log" 2>&1 &
SHOT_UI=$!
java $JAVA_OPTS --enable-native-access=ALL-UNNAMED -cp "$CLASSES:$STAGE" DialogShot \
    > "$SHOT_LOGS/dialog.log" 2>&1 &
SHOT_DIALOG=$!
java $JAVA_OPTS -cp "$CLASSES:$STAGE" RetroShot "$ROOT/build/selftest-home" \
    > "$SHOT_LOGS/retro.log" 2>&1 &
SHOT_RETRO=$!
java $JAVA_OPTS -cp "$CLASSES:$STAGE" FavoritesShot "$ROOT/build/selftest-home" \
    > "$SHOT_LOGS/fav.log" 2>&1 &
SHOT_FAV=$!
SHOT_FAIL=0
for pair in "主界面:$SHOT_UI:ui" "对话框:$SHOT_DIALOG:dialog" "复古界面:$SHOT_RETRO:retro" "收藏/Java:$SHOT_FAV:fav"; do
    NAME="${pair%%:*}"; REST="${pair#*:}"; PID="${REST%%:*}"; LOG="${REST#*:}"
    if wait "$PID"; then
        echo "     $NAME OK（$(tail -1 "$SHOT_LOGS/$LOG.log")）"
    else
        SHOT_FAIL=1
        echo "     $NAME 失败："; tail -5 "$SHOT_LOGS/$LOG.log"
    fi
done
[[ $SHOT_FAIL == 0 ]] || exit 1
fi

echo "== [7/7] 动态库可单独发布（C ABI / ctypes） =="
"$ROOT/scripts/test-capi.sh" | tail -6

echo
echo "全部自测通过 ✓（耗时 ${SECONDS}s）"
