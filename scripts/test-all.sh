#!/usr/bin/env bash
# 忘却的旋律启动器重制版 — Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
# 全文见项目根目录 LICENSE；第三方组件与原版素材的版权说明见 NOTICE。

# 一键跑完所有测试（默认离线快通路，整套 ≈ 30 秒）。
#
#   ./scripts/test-all.sh                  # 日常：单元 + Rust + 打包 + 界面 + 安全沙盘 + 附加模块
#   FULL=1 ./scripts/test-all.sh           # 发布前：额外跑联网/真实整合包场景
#   SKIP_SHOTS=1 ./scripts/test-all.sh     # 跳过界面截图（再省 10 秒，CI 常用）
#
# 说明：自测默认打开 -Dmclauncher.selftest.offline=true，
# 整合包安装只校验文件布局/存档安全，不下载 300 MB 游戏本体。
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
