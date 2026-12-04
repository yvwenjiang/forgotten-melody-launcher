#!/usr/bin/env python3
# SPDX-License-Identifier: LGPL-3.0-or-later
# Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
# 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。

"""给每个源文件刷上 SPDX 许可头（按目录分片授权）。

    python3 scripts/license-apply.py          # 改写
    python3 scripts/license-apply.py --check  # 只检查，不写（tools/license-check.py 用它）

分片规则见 PARTITIONS。一个目录一个许可：

    ui-modules/voxel-web/  → MIT        （源自 Voxel Launcher，MIT）
    ui-modules/rtml-tui/   → GPL-3.0+   （源自 RTML，GPL-3.0）
    其它所有自有代码        → LGPL-3.0+  （本项目主体）

上游原始代码放在各模块的 upstream/ 下，保留它们原来的 LICENSE，这里不碰。
"""

import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

# (路径前缀, SPDX id, 「这部分是什么」, 额外版权行)
PARTITIONS = [
    ("ui-modules/voxel-web/", "MIT", "网页界面", "Copyright (c) 2026 FlashyBow2077（Voxel Launcher 原作者）"),
    ("ui-modules/rtml-tui/", "GPL-3.0-or-later", "终端界面", "Copyright (C) MEKCCK 及 RTML 贡献者"),
    ("", "LGPL-3.0-or-later", "启动器本体", None),
]

SKIP_PREFIXES = (
    "build/", "dist/", "logs/", ".git/", "assets/",
    "ui-modules/voxel-web/upstream/",
    "ui-modules/rtml-tui/upstream/",
)

EXTS = {
    ".java": "c", ".rs": "c", ".js": "c", ".css": "c",
    ".py": "hash", ".sh": "hash",
    ".ps1": "hash", ".bat": "rem",
    ".html": "html",
}

LICENSE_FILE = {
    "MIT": "LICENSES/MIT.txt",
    "GPL-3.0-or-later": "LICENSES/GPL-3.0.txt",
    "LGPL-3.0-or-later": "LICENSES/LGPL-3.0.txt",
}

LICENSE_TITLE = {
    "MIT": "MIT",
    "GPL-3.0-or-later": "GNU 通用公共许可证第 3 版或更新版本（GPL-3.0-or-later）",
    "LGPL-3.0-or-later": "GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）",
}

# 老版本文件头（中文说明块）的识别特征
OLD_MARKERS = re.compile(r"(SPDX-License-Identifier|本文件以|Copyright \(C\)|Copyright \(c\)|"
                         r"忘却的旋律启动器重制版|未尽之弦|与本项目的关系|Voxel Launcher|"
                         r"全文见|授权。)")


def partition_of(relative):
    for prefix, spdx, part, extra in PARTITIONS:
        if prefix == "" or relative.startswith(prefix):
            return spdx, part, extra
    raise AssertionError(relative)


def header_lines(spdx, part, extra, style):
    """生成该文件的许可头（不含缩进）。"""
    copyrights = ["Copyright (C) 2025 yvwenjiang 及贡献者"]
    if extra:
        copyrights.append(extra)
    body = [
        "SPDX-License-Identifier: " + spdx,
    ] + copyrights + [
        "",
        "本文件属于「%s」部分，以%s发布，全文见 %s。" % (part, LICENSE_TITLE[spdx], LICENSE_FILE[spdx]),
        "各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。",
    ]
    if style == "c":
        out = ["/*"]
        for line in body:
            out.append((" * " + line).rstrip())
        out.append(" */")
        return out
    if style == "hash":
        return [("# " + line).rstrip() for line in body]
    if style == "rem":
        return [("REM " + line).rstrip() for line in body]
    if style == "html":
        out = ["<!--"]
        for line in body:
            out.append(("     " + line).rstrip())
        out.append("-->")
        return out
    raise AssertionError(style)


def strip_old_header(text, style):
    """去掉文件开头那段老的许可/说明注释，保留 shebang。"""
    lines = text.split("\n")
    start = 0
    if lines and lines[0].startswith("#!"):
        start = 1
    if style == "c":
        # 第一条 /* ... */ 块：只有内容像许可/说明才删
        if start < len(lines) and lines[start].strip().startswith("/*"):
            end = start
            while end < len(lines) and "*/" not in lines[end]:
                end += 1
            block = "\n".join(lines[start:end + 1])
            if OLD_MARKERS.search(block):
                return "\n".join(lines[:start] + lines[end + 1:])
        return text
    if style in ("hash", "rem"):
        end = start
        while end < len(lines):
            line = lines[end]
            bare = line.lstrip("#").lstrip()
            bare = bare[3:].lstrip() if bare.upper().startswith("REM") else bare
            if line.strip() == "" or line.lstrip().startswith("#") or \
                    line.upper().lstrip().startswith("REM"):
                if line.strip() == "" and end + 1 < len(lines) and \
                        not (lines[end + 1].lstrip().startswith("#")
                             or lines[end + 1].upper().lstrip().startswith("REM")):
                    break
                end += 1
                continue
            break
        block = "\n".join(lines[start:end])
        if OLD_MARKERS.search(block):
            return "\n".join(lines[:start] + lines[end:])
        return text
    if style == "html":
        stripped = text.lstrip("\ufeff")
        if "<!DOCTYPE html>" in stripped.split("\n")[0]:
            return text
        return text
    return text


def apply_to(path, relative, check_only):
    ext = os.path.splitext(path)[1].lower()
    style = EXTS.get(ext)
    if not style:
        return None
    with open(path, encoding="utf-8") as handle:
        text = handle.read()
    spdx, part, extra = partition_of(relative)

    if style == "html":
        # HTML：在 <!DOCTYPE html> 之后插一行注释
        lines = text.split("\n")
        if any("SPDX-License-Identifier: " + spdx in line for line in lines[:6]):
            return True
        insert_at = 1 if lines and lines[0].lstrip().lower().startswith("<!doctype") else 0
        block = header_lines(spdx, part, extra, "html")
        new = "\n".join(lines[:insert_at] + block + lines[insert_at:])
    else:
        header = "\n".join(header_lines(spdx, part, extra, style))
        stripped = strip_old_header(text, style)
        shebang = ""
        if stripped.startswith("#!"):
            shebang, _, stripped = stripped.partition("\n")
            shebang += "\n"
        # 原有「模块说明」注释（不是许可）保留：它跟在许可头后面
        new = shebang + header + "\n\n" + stripped.lstrip("\n")

    if new == text:
        return True
    if check_only:
        return False
    with open(path, "w", encoding="utf-8") as handle:
        handle.write(new)
    return True


def main():
    check_only = "--check" in sys.argv
    changed, failed = [], []
    for base, dirs, files in os.walk(ROOT):
        dirs[:] = [d for d in dirs if d not in (".git", "build", "dist", "logs", "node_modules")]
        for name in files:
            path = os.path.join(base, name)
            relative = os.path.relpath(path, ROOT).replace(os.sep, "/")
            if relative.startswith(SKIP_PREFIXES):
                continue
            result = apply_to(path, relative, check_only)
            if result is None:
                continue
            if result:
                changed.append(relative)
            else:
                failed.append(relative)
    for item in sorted(failed):
        print("缺/错许可头：%s" % item)
    print("%s %d 个文件" % ("检查通过，" if check_only else "已处理", len(changed)))
    if failed:
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
