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
