#!/usr/bin/env bash
# 忘却的旋律启动器重制版 — Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
# 全文见项目根目录 LICENSE；第三方组件与原版素材的版权说明见 NOTICE。

# 启动「微软账号登录测试窗口」（诊断用，不随发行包分发）。
#
# 用法：
#   ./scripts/login-test.sh            # 打开窗口，手动点「开始微软登录」
#   ./scripts/login-test.sh --auto     # 打开窗口并立即申请验证码
#   ./scripts/login-test.sh <jar> [--auto]   # 指定 launcher.jar
#
# 前置：已有 launcher.jar（dist/linux/launcher.jar）与本机 JDK 8+。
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
