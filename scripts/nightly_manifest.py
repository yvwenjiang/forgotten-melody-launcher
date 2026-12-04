# SPDX-License-Identifier: LGPL-3.0-or-later
# Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
# 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。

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
