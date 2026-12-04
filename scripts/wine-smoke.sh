#!/usr/bin/env bash
# SPDX-License-Identifier: LGPL-3.0-or-later
# Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
# 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。

set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SCALE="${1:-1}"
JRE="${WINDOWS_JRE:-}"
STAGE="$ROOT/build/wine-smoke"
JAR="$STAGE/probe.jar"

command -v wine >/dev/null || { echo "!!! 未安装 wine" >&2; exit 1; }
if [[ -z "$JRE" || ! -x "$JRE/bin/java.exe" ]]; then
    cat >&2 <<'MSG'
!!! 需要一份 Windows x64 JRE（只用于冒烟测试）。
    例如：WINDOWS_JRE=/path/to/zulu17-win64 ./scripts/wine-smoke.sh 1.5
    可用 Azul Zulu / Adoptium 的 Windows JRE 压缩包，解压后把根目录传进来即可。
MSG
    exit 1
fi

rm -rf "$STAGE" && mkdir -p "$STAGE/classes"

echo "== 编译并打包 probe JAR =="
"$ROOT/scripts/compile-java.sh" "$STAGE/classes" >/dev/null
python3 "$ROOT/scripts/packjar.py" "$STAGE/classes" \
    "$ROOT/launcher-java/ui/src/main/resources" "$JAR" >/dev/null
javac --release 8 -nowarn -cp "$STAGE/classes" -d "$STAGE" "$ROOT/tools/WinProbe.java"

echo "== 启动 Xvfb =="
DISPLAY_NUM=:94
if ! pgrep -f "[X]vfb $DISPLAY_NUM" >/dev/null 2>&1; then
    setsid Xvfb $DISPLAY_NUM -screen 0 1024x600x24 >/dev/null 2>&1 < /dev/null &
    sleep 2
fi
export DISPLAY=$DISPLAY_NUM
export WINEDEBUG=-all

echo "== 运行 WinProbe（uiScale=$SCALE）=="
cd "$STAGE"
# Windows Java 默认按 GBK 输出，强制 UTF-8 便于在 Linux 终端里阅读
wine "$JRE/bin/java.exe" -Dfile.encoding=UTF-8 -Dsun.java2d.uiScale="$SCALE" \
    -cp 'probe.jar;.' WinProbe 2>&1 | tr -d '\000' | grep -av "MESA\|DRI3\|fixme\|err:" || true
