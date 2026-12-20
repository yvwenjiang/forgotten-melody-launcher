#!/usr/bin/env bash
# SPDX-License-Identifier: LGPL-3.0-or-later
# Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
# 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。

set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="${1:?用法: compile-java.sh <输出目录> [--separate]}"
SEPARATE=0
for a in "${@:2}"; do
    [[ "$a" == "--separate" ]] && SEPARATE=1
done

CORE_SRC="$ROOT/launcher-java/core/src/main/java"
UI_SRC="$ROOT/launcher-java/ui/src/main/java"
CORE_OUT="$ROOT/build/classes-core"
UI_OUT="$ROOT/build/classes-ui"

JAVAC_ARGS=(--release 8 -g:none -encoding UTF-8)

rm -rf "$CORE_OUT" "$UI_OUT"
mkdir -p "$CORE_OUT" "$UI_OUT"

# ---- 1) 业务：绝对不能看到界面源码 ----
( cd "$CORE_SRC" && javac "${JAVAC_ARGS[@]}" -d "$CORE_OUT" $(find . -name '*.java') )
cp -r "$ROOT/launcher-java/core/src/main/resources/." "$CORE_OUT/"
cp "$ROOT/plugins/plugin_ipc.py" "$CORE_OUT/melody/"

# ---- 2) 界面：只以 core 的 class 为 classpath ----
( cd "$UI_SRC" && javac "${JAVAC_ARGS[@]}" -cp "$CORE_OUT" -d "$UI_OUT" $(find . -name '*.java') )

# ---- 2b) 网页界面：同一份源码既进「独立模块 JAR」，也进 launcher-ui.jar ----
# 为什么要编两遍：单文件 EXE 与 launcher-ui.jar 不该再要求玩家额外拿一个
# voxel-web.jar 才能用网页界面（java -jar launcher-ui.jar --web）。
# 网页类只依赖 core（不 import Swing），所以放在界面阶段编译不会破坏分层。
WEB_SRC="$ROOT/ui-modules/voxel-web/src/main/java"
if [[ -d "$WEB_SRC" ]]; then
    ( cd "$WEB_SRC" && javac "${JAVAC_ARGS[@]}" -cp "$CORE_OUT" -d "$UI_OUT" $(find . -name '*.java') )
fi

# ---- 3) 合并到调用方要的目录 ----
rm -rf "$OUT"
mkdir -p "$OUT"
cp -r "$CORE_OUT/." "$OUT/"
cp -r "$UI_OUT/." "$OUT/"

if [[ "$SEPARATE" -eq 1 ]]; then
    echo "core classes: $(find "$CORE_OUT" -name '*.class' | wc -l)　-> $CORE_OUT"
    echo "ui   classes: $(find "$UI_OUT" -name '*.class' | wc -l)　-> $UI_OUT"
fi
echo "merged classes: $(find "$OUT" -name '*.class' | wc -l)　-> $OUT"
