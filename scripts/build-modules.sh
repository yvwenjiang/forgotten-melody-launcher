#!/usr/bin/env bash
# SPDX-License-Identifier: LGPL-3.0-or-later
# Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
# 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。

set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
CORE_CLASSES="$(cd "$(dirname "${1:-$ROOT/build/classes-core}")" && pwd)/$(basename "${1:-$ROOT/build/classes-core}")"
OUT_DIR="${2:-$ROOT/dist/modules}"
VERSION="$(sed -n 's/.*LAUNCHER_VERSION = "\([^"]*\)".*/\1/p' \
    "$ROOT/launcher-java/core/src/main/java/com/forgottenmelody/mc/MinecraftLauncher.java")"
[[ -n "$VERSION" ]] || VERSION="10.0.0"

# voxel-web 的品牌标记由 tools/GenBrand.java 生成（自有美术，属 LGPL）。
# 兜一层：这两个文件被清掉过，缺了会让网页显示破图。
BRAND_DIR="$ROOT/ui-modules/voxel-web/src/main/resources/web"
if [[ ! -f "$BRAND_DIR/logo.png" || ! -f "$BRAND_DIR/favicon.png" ]]; then
    echo "     生成 voxel-web 品牌标记（tools/GenBrand.java）"
    GEN="$ROOT/build/genbrand"
    mkdir -p "$GEN"
    javac --release 8 -nowarn -encoding UTF-8 -d "$GEN" "$ROOT/tools/GenBrand.java"
    java -Djava.awt.headless=true -cp "$GEN" GenBrand "$BRAND_DIR"
fi

if [[ ! -d "$CORE_CLASSES/com/forgottenmelody" ]]; then
    echo "缺少 core class 目录：$CORE_CLASSES" >&2
    echo "先运行 ./scripts/compile-java.sh build/classes --separate" >&2
    exit 2
fi
mkdir -p "$OUT_DIR"
WORK="$ROOT/build/modules"
rm -rf "$WORK"
mkdir -p "$WORK"

build_module() {
    local name="$1" main="$2"
    local src="$ROOT/ui-modules/$name/src/main/java"
    local res="$ROOT/ui-modules/$name/src/main/resources"
    local classes="$WORK/$name"
    local jar="$OUT_DIR/$name.jar"

    if [[ ! -d "$src" ]]; then
        echo "跳过 $name（没有源码目录）"
        return
    fi
    echo "== $name =="
    mkdir -p "$classes"
    ( cd "$src" && javac --release 8 -g:none -encoding UTF-8 \
        -cp "$CORE_CLASSES" -d "$classes" $(find . -name '*.java') )
    if [[ -d "$res" ]]; then
        cp -r "$res/." "$classes/"
    fi
    # 许可证随 JAR 走：rtml-tui 是 GPL-3.0，voxel-web 保留上游 MIT。
    for extra in COPYING LICENSE NOTICE.md; do
        if [[ -f "$ROOT/ui-modules/$name/$extra" ]]; then
            cp "$ROOT/ui-modules/$name/$extra" "$classes/$extra"
        fi
    done

    local manifest="$WORK/$name-manifest.txt"
    {
        echo "Manifest-Version: 1.0"
        echo "Main-Class: $main"
        echo "Implementation-Title: Forgotten Melody Launcher UI Module - $name"
        echo "Implementation-Version: $VERSION"
        echo "Implementation-Vendor: yvwenjiang"
        echo ""
    } > "$manifest"

    rm -f "$jar"
    jar cfm "$jar" "$manifest" -C "$classes" .
    echo "   -> $jar ($(stat -c%s "$jar" 2>/dev/null || stat -f%z "$jar") B)"
}

build_module rtml-tui com.forgottenmelody.ui.rtml.RtmlMain
build_module voxel-web com.forgottenmelody.ui.voxel.VoxelMain

echo "模块产物目录：$OUT_DIR"
echo "运行示例：java -jar dist/linux/launcher-core.jar --ui-module $OUT_DIR/voxel-web.jar"
