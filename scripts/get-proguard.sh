#!/usr/bin/env bash
# SPDX-License-Identifier: LGPL-3.0-or-later
# Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
# 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。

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
