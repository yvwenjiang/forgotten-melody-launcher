#!/usr/bin/env bash
# 忘却的旋律启动器重制版 — Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
# 全文见项目根目录 LICENSE；第三方组件与原版素材的版权说明见 NOTICE。

# 下载 ProGuard（混淆 + 体积优化用）到 build/proguard/。
#
#   用法：./scripts/get-proguard.sh
#
# ProGuard 只在构建期使用，不进发行物；下载失败时 build.sh 会自动跳过混淆，
# 产出的 JAR/EXE 稍大但功能完全一致。
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DEST="$ROOT/build/proguard"
BASE_VER="7.10.0"
CORE_VER="9.4.0"

if [[ -f "$DEST/proguard-base.jar" && -f "$DEST/proguard-core.jar" ]]; then
    echo "ProGuard 已就绪：$DEST"
    exit 0
fi
mkdir -p "$DEST"

fetch() {
    local url="$1" out="$2"
    if [[ -f "$out" ]]; then
        return 0
    fi
    echo "     下载 $(basename "$out")"
    curl -fsSL --retry 3 -o "$out.part" "$url"
    mv "$out.part" "$out"
}

fetch "https://repo1.maven.org/maven2/com/guardsquare/proguard-base/$BASE_VER/proguard-base-$BASE_VER.jar" \
    "$DEST/proguard-base.jar"
fetch "https://repo1.maven.org/maven2/com/guardsquare/proguard-core/$CORE_VER/proguard-core-$CORE_VER.jar" \
    "$DEST/proguard-core.jar"
fetch "https://repo1.maven.org/maven2/org/apache/logging/log4j/log4j-api/2.20.0/log4j-api-2.20.0.jar" \
    "$DEST/log4j-api.jar"
fetch "https://repo1.maven.org/maven2/org/apache/logging/log4j/log4j-core/2.20.0/log4j-core-2.20.0.jar" \
    "$DEST/log4j-core.jar"
fetch "https://repo1.maven.org/maven2/org/json/json/20231013/json-20231013.jar" \
    "$DEST/json.jar"

echo "ProGuard 就绪：$DEST"
