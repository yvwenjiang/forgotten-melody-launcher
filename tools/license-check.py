#!/usr/bin/env python3
# SPDX-License-Identifier: LGPL-3.0-or-later
# Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
# 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。

"""许可分片自检：每个源文件的 SPDX 头必须与它所在目录的策略一致。

    python3 tools/license-check.py

检查三件事：
  1. 每个源文件都有 SPDX-License-Identifier，且 id 与目录策略一致；
  2. 每个分片目录都有自己的 LICENSE 文件；
  3. upstream/ 下的上游代码保持原样（有 SPDX 头反而是错的——那是别人写的）。
"""

import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, os.path.join(ROOT, "scripts"))

EXPECTED = [
    ("ui-modules/voxel-web/", "MIT"),
    ("ui-modules/rtml-tui/", "GPL-3.0-or-later"),
    ("", "LGPL-3.0-or-later"),
]
SKIP = ("build/", "dist/", "logs/", ".git/", "assets/", "node_modules/",
        "ui-modules/voxel-web/upstream/", "ui-modules/rtml-tui/upstream/")
EXTS = (".java", ".rs", ".js", ".css", ".py", ".sh", ".ps1", ".bat", ".html")

# 每个分片必须有的 LICENSE 文件
LICENSE_FILES = [
    "LICENSE",
    "LICENSES/LGPL-3.0.txt",
    "LICENSES/MIT.txt",
    "LICENSES/GPL-3.0.txt",
    "launcher-java/LICENSE",
    "ui-modules/voxel-web/LICENSE",
    "ui-modules/rtml-tui/LICENSE",
    "ui-modules/voxel-web/upstream/voxel-launcher-1.6.18/LICENSE",
    "ui-modules/rtml-tui/upstream/LICENSE",
]

SPDX = re.compile(r"SPDX-License-Identifier:\s*(\S+)")


def expected_for(relative):
    for prefix, spdx in EXPECTED:
        if prefix == "" or relative.startswith(prefix):
            return spdx
    return "LGPL-3.0-or-later"


def main():
    failures = []
    checked = 0
    for base, dirs, files in os.walk(ROOT):
        dirs[:] = [d for d in dirs if d not in (".git", "build", "dist", "logs", "node_modules")]
        for name in files:
            if not name.endswith(EXTS):
                continue
            path = os.path.join(base, name)
            relative = os.path.relpath(path, ROOT).replace(os.sep, "/")
            if relative.startswith(SKIP):
                continue
            checked += 1
            with open(path, encoding="utf-8") as handle:
                head = handle.read(1200)
            match = SPDX.search(head)
            want = expected_for(relative)
            if not match:
                failures.append("%s：没有 SPDX 头（应为 %s）" % (relative, want))
            elif match.group(1) != want:
                failures.append("%s：SPDX 是 %s，按目录应为 %s" % (relative, match.group(1), want))

    for relative in LICENSE_FILES:
        if not os.path.isfile(os.path.join(ROOT, relative)):
            failures.append("%s：许可证文本缺失" % relative)

    # 上游代码保持原样：不该被我们刷上 SPDX 头
    upstream = os.path.join(ROOT, "ui-modules/voxel-web/upstream/voxel-launcher-1.6.18")
    if os.path.isdir(upstream):
        for name in ("server.py",):
            path = os.path.join(upstream, name)
            if os.path.isfile(path):
                with open(path, encoding="utf-8", errors="replace") as handle:
                    if "SPDX-License-Identifier" in handle.read(400):
                        failures.append("%s：上游代码被改了（不该加我们的 SPDX 头）" % name)

    for item in failures:
        print("  ✗ " + item)
    print("%s：检查 %d 个文件，%d 处不符" % (
        "通过" if not failures else "失败", checked, len(failures)))
    return 0 if not failures else 1


if __name__ == "__main__":
    sys.exit(main())
