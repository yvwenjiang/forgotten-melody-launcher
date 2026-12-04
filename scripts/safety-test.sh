#!/usr/bin/env bash
# SPDX-License-Identifier: LGPL-3.0-or-later
# Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
# 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。

set -euo pipefail


# 注意：编译时脚本会 cd 到源码目录，路径必须转成绝对路径
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
CLASSES="${SAFETY_CLASSES:-$ROOT/build/selftest-classes}"
NATIVE="${SAFETY_NATIVE:-$ROOT/native-rust/target/release}"
TOOLS="${SAFETY_TOOLS:-$ROOT/build/safety-tools}"
HOMEDIR="${SAFETY_HOME:-$(mktemp -d /tmp/safety-home.XXXXXX)}"

echo "== 编译主程序（已是最新则跳过）=="
NEWEST=$(find launcher-java/core/src/main/java launcher-java/ui/src/main/java \
    -name '*.java' -newer "$CLASSES" -print -quit 2>/dev/null || true)
if [[ -z "$NEWEST" && -d "$CLASSES" ]]; then
    echo "     复用 $CLASSES（无改动）"
else
    rm -rf "$CLASSES"
    "$(dirname "$0")/compile-java.sh" "$CLASSES" >/dev/null
fi

echo "== 编译测试 =="
mkdir -p "$TOOLS"
javac --release 8 -nowarn -encoding UTF-8 -cp "$CLASSES" -d "$TOOLS" tools/SafetyTest.java

FAST_FLAG="-Dmclauncher.selftest.offline=true"
if [[ "${SAFETY_ONLINE:-0}" == "1" ]]; then
    FAST_FLAG="-Dmclauncher.selftest.offline=false"
fi

echo "== 运行（沙盘 user.home=$HOMEDIR）=="
java -Xmx1g $FAST_FLAG -Duser.home="$HOMEDIR" \
     -Djava.library.path="$NATIVE" \
     --enable-native-access=ALL-UNNAMED \
     -cp "$CLASSES:$TOOLS" SafetyTest
