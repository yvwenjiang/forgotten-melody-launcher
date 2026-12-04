# SPDX-License-Identifier: LGPL-3.0-or-later
# Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
# 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。

"""版本比较与上游 Release 查询（只用标准库，可单测）。

原版启动器的 checkversion 会下载 update.exe 再跑 update.bat 把自己换掉。
重制版**不做自我替换**：单文件 EXE / deb / AppImage / tar.gz 各有各的升级方式，
自己改自己的二进制很容易把玩家搞成半坏状态。这个插件只负责「告诉你有没有新版」，
安装仍然交给发行包（或包管理器 / 手动下载）。
"""

import json
import os
import re
import urllib.request

DEFAULT_REPO = "yvwenjiang/forgotten-melody-launcher"
USER_AGENT = "unfinished-strings-update-plugin/1.0"


def parse_version(text):
    """把 "10.0.0" / "v10.0.0" / "10.0.0-beta.2" 变成可比较的元组。

    返回 (数字段, 是否预发布, 预发布序号)：
        10.0.0        → ((10, 0, 0), False, 0)
        10.1.0-beta.2 → ((10, 1, 0), True, 2)
    """
    raw = str(text or "").strip().lstrip("vV")
    if not raw:
        raise ValueError("空版本号")
    core, _, pre = raw.partition("-")
    numbers = []
    for part in core.split("."):
        digits = re.match(r"\d+", part)
        numbers.append(int(digits.group()) if digits else 0)
    while len(numbers) < 3:
        numbers.append(0)
    pre_number = 0
    if pre:
        tail = re.search(r"(\d+)$", pre)
        pre_number = int(tail.group()) if tail else 1
    return tuple(numbers), bool(pre), pre_number


def compare(left, right):
    """返回 -1（left 旧）/ 0（一样）/ 1（left 新）。预发布永远小于正式版。"""
    lnum, lpre, ltail = parse_version(left)
    rnum, rpre, rtail = parse_version(right)
    if lnum != rnum:
        return -1 if lnum < rnum else 1
    if lpre != rpre:
        return -1 if lpre else 1
    if ltail != rtail:
        return -1 if ltail < rtail else 1
    return 0


def fetch_latest(repo=DEFAULT_REPO, timeout=10):
    """查 GitHub 最新 Release。返回 {tag, name, url, published, notes, assets}。

    网络不通时抛异常，调用方决定是「提示稍后再试」还是静默。
    """
    url = "https://api.github.com/repos/%s/releases/latest" % repo
    request = urllib.request.Request(url, headers={
        "User-Agent": USER_AGENT,
        "Accept": "application/vnd.github+json",
    })
    with urllib.request.urlopen(request, timeout=timeout) as response:
        payload = json.loads(response.read().decode("utf-8"))
    assets = []
    for asset in payload.get("assets") or []:
        assets.append({
            "name": asset.get("name", ""),
            "size": asset.get("size", 0),
            "url": asset.get("browser_download_url", ""),
        })
    notes = (payload.get("body") or "").strip()
    if len(notes) > 4000:
        notes = notes[:4000] + "\n…（说明太长，完整内容见发布页）"
    return {
        "tag": payload.get("tag_name", ""),
        "name": payload.get("name", "") or payload.get("tag_name", ""),
        "url": payload.get("html_url", ""),
        "published": payload.get("published_at", ""),
        "prerelease": bool(payload.get("prerelease")),
        "notes": notes,
        "assets": assets,
    }


def check(current, repo=DEFAULT_REPO, timeout=10):
    """比对当前版本与上游最新版；网络失败时返回 ok=False 而不是抛异常。"""
    result = {"ok": False, "current": str(current or ""), "repo": repo}
    try:
        latest = fetch_latest(repo, timeout=timeout)
    except Exception as exc:                      # noqa: BLE001
        result["error"] = "%s: %s" % (type(exc).__name__, exc)
        return result
    result["ok"] = True
    result["latest"] = latest["tag"]
    result["url"] = latest["url"]
    result["notes"] = latest["notes"]
    result["published"] = latest["published"]
    result["prerelease"] = latest["prerelease"]
    result["assets"] = latest["assets"]
    try:
        result["update"] = compare(latest["tag"], current) > 0
    except ValueError as exc:
        result["update"] = False
        result["error"] = "版本号无法比较：%s" % exc
    return result


def local_flavor():
    """当前跑的是哪种发行包——决定页面上推荐哪个下载资产。"""
    if os.environ.get("APPIMAGE"):
        return "appimage"
    if os.name == "nt":
        return "windows"
    return "linux"
