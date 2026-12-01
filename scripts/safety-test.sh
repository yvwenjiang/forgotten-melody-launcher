#!/usr/bin/env bash
# 忘却的旋律启动器重制版 — Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
# 全文见项目根目录 LICENSE；第三方组件与原版素材的版权说明见 NOTICE。

# 安全性实测：把已实装 + 实验室功能在沙盘目录里跑一遍，校验「不会损坏玩家目录/存档」。
#
#   ./scripts/safety-test.sh                      # 沙盘场景（离线快通路），约 5 秒
#   SAFETY_ONLY=S10 ./scripts/safety-test.sh      # 只跑某个场景
#   SAFETY_ONLINE=1 ./scripts/safety-test.sh      # 关掉离线快通路（会真下游戏本体，很慢）
#   SAFETY_REAL_PACK=1 ./scripts/safety-test.sh   # 追加真实整合包（Zombie Invade 100 Days）
#
# 所有场景都在 $TMPDIR/safety-work 与临时 user.home 下进行，不会碰真实的 .minecraft。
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
