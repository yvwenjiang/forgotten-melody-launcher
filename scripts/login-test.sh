#!/usr/bin/env bash
# SPDX-License-Identifier: LGPL-3.0-or-later
# Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
# 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。

set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "$HERE/.." && pwd)"

JAR="$ROOT/dist/linux/launcher.jar"
EXTRA=()

for arg in "$@"; do
  case "$arg" in
    --auto|-auto) EXTRA+=("--auto") ;;
    *)            JAR="$arg" ;;
  esac
done

if [[ ! -f "$JAR" ]]; then
  echo "缺少 $JAR，请先运行 scripts/build.sh" >&2
  exit 1
fi

OUT="$ROOT/tools/out"
mkdir -p "$OUT"
javac --release 8 -encoding UTF-8 -cp "$JAR" -d "$OUT" "$ROOT/tools/LoginTestWindow.java"
exec java -Dfile.encoding=UTF-8 -cp "$JAR:$OUT" LoginTestWindow ${EXTRA[@]+"${EXTRA[@]}"}
