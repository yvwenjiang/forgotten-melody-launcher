#!/usr/bin/env bash
# 安全性实测：把已实装 + 实验室功能在沙盘目录里跑一遍，校验「不会损坏玩家目录/存档」。
#
#   ./scripts/safety-test.sh              # 沙盘场景（无网络），约 1–2 分钟
#   SAFETY_REAL_PACK=1 ./scripts/safety-test.sh   # 追加真实整合包（Zombie Invade 100 Days）
#
# 所有场景都在 $TMPDIR/safety-work 与临时 user.home 下进行，不会碰真实的 .minecraft。
set -euo pipefail
cd "$(dirname "$0")/.."

CLASSES="${SAFETY_CLASSES:-/tmp/mcclasses_nog}"
NATIVE="${SAFETY_NATIVE:-native-rust/target/release}"
TOOLS="${SAFETY_TOOLS:-/tmp/tools}"
HOMEDIR="${SAFETY_HOME:-$(mktemp -d /tmp/safety-home.XXXXXX)}"

echo "== 编译主程序 =="
rm -rf "$CLASSES"
( cd launcher-java/src/main/java && javac --release 8 -g:none -encoding UTF-8 -d "$CLASSES" \
    $(find . -name '*.java') 2>/dev/null )

echo "== 编译测试 =="
mkdir -p "$TOOLS"
javac --release 8 -nowarn -encoding UTF-8 -cp "$CLASSES" -d "$TOOLS" tools/SafetyTest.java

echo "== 运行（沙盘 user.home=$HOMEDIR）=="
java -Xmx1g -Duser.home="$HOMEDIR" \
     -Djava.library.path="$NATIVE" \
     --enable-native-access=ALL-UNNAMED \
     -cp "$CLASSES:$TOOLS" SafetyTest
