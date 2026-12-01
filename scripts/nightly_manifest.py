# 忘却的旋律启动器重制版 — Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
# 全文见项目根目录 LICENSE；第三方组件与原版素材的版权说明见 NOTICE。

#!/usr/bin/env python3
"""给临时 crate 的 Cargo.toml 打开 panic-immediate-abort（体积优化的关键）。

用法：python3 scripts/nightly_manifest.py <Cargo.toml>
"""
import sys

path = sys.argv[1]
text = open(path).read()
if "cargo-features" not in text:
    text = 'cargo-features = ["panic-immediate-abort"]\n\n' + text
text = text.replace('panic = "abort"', 'panic = "immediate-abort"')
open(path, "w").write(text)
