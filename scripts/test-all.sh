#!/usr/bin/env bash
# SPDX-License-Identifier: LGPL-3.0-or-later
# Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
# 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。

set -euo pipefail
SECONDS=0

if [[ "${FULL:-0}" == "1" ]]; then
    export SAFETY_ONLINE=1
    export SAFETY_REAL_PACK=1
fi

./scripts/selftest.sh "$@"
./scripts/safety-test.sh
./scripts/plugin-test.sh

echo
echo "全部测试通过 ✓（总耗时 ${SECONDS}s）"
