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
        echo "Implementation-Title: Unfinished Strings UI Module - $name"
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

write_launcher() {
    local name="$1"
    {
        printf '#!/usr/bin/env bash\n'
        printf 'set -eu\n'
        printf '%s\n' 'cd -- "$(dirname -- "$0")"'
        printf '%s\n' 'core="${FM_CORE_JAR:-launcher-core.jar}"'
        printf '%s\n' 'if [[ -z "${FM_CORE_JAR:-}" && ! -f "$core" ]]; then core=../linux/launcher-core.jar; fi'
        printf '%s\n' 'if [[ ! -f "$core" ]]; then echo "Missing launcher-core.jar; set FM_CORE_JAR." >&2; exit 1; fi'
        printf 'exec "${FM_JAVA:-java}" -Xms16m -Xmx256m -XX:+UseSerialGC -jar "$core" --ui-module "%s.jar" "$@"\n' "$name"
    } > "$OUT_DIR/run-$name.sh"
    chmod +x "$OUT_DIR/run-$name.sh"
    {
        printf '%s\r\n' '@echo off' 'setlocal' 'cd /d "%~dp0"' \
            'if not defined FM_JAVA set "FM_JAVA=java"' \
            'set "CORE=%FM_CORE_JAR%"' \
            'if not defined CORE set "CORE=launcher-core.jar"' \
            'if not defined FM_CORE_JAR if not exist "%CORE%" set "CORE=..\linux\launcher-core.jar"' \
            'if not exist "%CORE%" (' '    echo Missing launcher-core.jar; set FM_CORE_JAR. 1>&2' '    exit /b 1' ')'
        printf '"%%FM_JAVA%%" -Xms16m -Xmx256m -XX:+UseSerialGC -jar "%%CORE%%" --ui-module "%s.jar" %%*\r\n' "$name"
        printf '%s\r\n' 'exit /b %errorlevel%'
    } > "$OUT_DIR/run-$name.bat"
}

write_launcher rtml-tui
write_launcher voxel-web

echo "模块产物目录：$OUT_DIR"
echo "运行示例：$OUT_DIR/run-rtml-tui.sh 或 $OUT_DIR/run-voxel-web.sh"
