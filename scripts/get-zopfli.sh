#!/usr/bin/env bash
# SPDX-License-Identifier: LGPL-3.0-or-later
# Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
# 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。

set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TARGET="$ROOT/build/py"
if PYTHONPATH="$TARGET/lib" python3 -c "import zopfli" >/dev/null 2>&1; then
    exit 0
fi
for lib in "$TARGET"/lib/python*/site-packages; do
    [[ -d "$lib" ]] || continue
    if PYTHONPATH="$lib" python3 -c "import zopfli" >/dev/null 2>&1; then
        exit 0
    fi
done
python3 -m venv "$TARGET" >/dev/null 2>&1 || exit 1
"$TARGET/bin/pip" install -q --disable-pip-version-check zopfli >/dev/null 2>&1 || exit 1
