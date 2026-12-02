#!/usr/bin/env bash
# 忘却的旋律启动器重制版 — Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
# 全文见项目根目录 LICENSE；第三方组件与原版素材的版权说明见 NOTICE。

# 构建「附加界面模块」（ui-modules/*），产物与主启动器分开发行。
#
#   ./scripts/build-modules.sh [core-classes-dir] [输出目录]
#   默认：build/classes-core  dist/modules
#
# 模块只依赖 launcher-core 的公开 API，不引用 launcher-ui；编译时 classpath
# 只有 core 的 class 目录，因此「模块反向依赖主界面」会直接编译失败。
#
# 每个模块 JAR 的清单只写 Main-Class；业务类由主启动器的 Boot 解出 classes.bin
# 后通过父类加载器提供，因此模块不能直接 `java -jar <模块>.jar`（core 的 class
# 在 classes.bin 里，不在类路径上）。正确入口：
#   java -jar launcher-core.jar --ui-module <模块>.jar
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
