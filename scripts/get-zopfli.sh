#!/usr/bin/env bash
# 准备 zopfli（可选）：比 zlib -9 再多压 3–5% 的 classes.bin。
#
# 装到 build/py（venv），packjar.py 会自动从这里 import；
# 装不上就静默跳过，打包退回 zlib（结果稍大但完全一致）。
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
