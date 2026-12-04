# SPDX-License-Identifier: LGPL-3.0-or-later
# Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
# 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。

"""账号皮肤：取真皮肤，取不到就画一个。

内核只能给占位图（它不许引 AWT，用不了图片库）。这里做真事：

1. 正版/离线名字 → 从公开皮肤接口取 64×64 皮肤 PNG，落盘缓存；
2. 取不到（没网、没这个账号）→ 用纯 Python 画一张可识别的占位皮肤
   （不引第三方库，一个 deflate 就够）；
3. 页面要头像时用 `/voxel/api/skin/<名字>`，这个模块负责回 PNG 字节。
"""

import hashlib
import os
import struct
import urllib.parse
import urllib.request
import zlib

SKIN_URLS = [
    "https://mc-heads.net/skin/%s",
    "https://minotar.net/skin/%s",
]
UA = "Mozilla/5.0 (compatible; UnfinishedStrings/1.0)"
PNG_MAGIC = b"\x89PNG\r\n\x1a\n"


def safe_name(name):
    """名字进文件名前先净化：只留字母数字下划线，长度封顶。"""
    keep = [ch for ch in str(name or "") if ch.isalnum() or ch in "_-"]
    text = "".join(keep)[:32]
    return text or "steve"


def valid_png(data):
    return bool(data) and data[:8] == PNG_MAGIC and len(data) > 64


def _write_png(path, width, height, pixels):
    """写一张 RGB PNG（pixels: 每行 bytes，长度 = width*3）。"""
    raw = b"".join(b"\x00" + row for row in pixels)

    def chunk(tag, payload):
        return (struct.pack(">I", len(payload)) + tag + payload
                + struct.pack(">I", zlib.crc32(tag + payload) & 0xFFFFFFFF))

    header = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    data = (PNG_MAGIC + chunk(b"IHDR", header)
            + chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b""))
    os.makedirs(os.path.dirname(path) or ".", exist_ok=True)
    with open(path, "wb") as handle:
        handle.write(data)
    return data


def placeholder(name, size=64):
    """按名字算个稳定配色，画成「方块人」轮廓。

    这不是美术资源，只是让列表里每个账号长得不一样，而且一眼看出是占位。
    """
    digest = hashlib.sha1(str(name or "steve").encode("utf-8")).digest()
    base = (60 + digest[0] % 120, 60 + digest[1] % 120, 60 + digest[2] % 120)
    light = tuple(min(255, channel + 45) for channel in base)
    dark = tuple(max(0, channel - 35) for channel in base)
    rows = []
    unit = max(1, size // 8)
    for y in range(size):
        row = bytearray()
        for x in range(size):
            # 头（上 1/3）+ 身体（下 2/3），留出边距，看起来像皮肤预览
            head = unit * 2 <= y < unit * 5 and unit * 2 <= x < unit * 6
            body = unit * 5 <= y < unit * 7 and unit * 1 <= x < unit * 7
            if head:
                colour = light if (x + y) % 7 else base
            elif body:
                colour = dark
            else:
                colour = (18, 20, 26)
            row.extend(colour)
        rows.append(bytes(row))
    return rows


def fetch(name, cache_dir, timeout=6):
    """取皮肤：缓存 → 在线 → 占位。返回 `(bytes, 来源)`。"""
    os.makedirs(cache_dir, exist_ok=True)
    path = os.path.join(cache_dir, safe_name(name) + ".png")
    if os.path.isfile(path):
        try:
            with open(path, "rb") as handle:
                data = handle.read()
            if valid_png(data):
                return data, "cache"
        except OSError:
            pass
    for template in SKIN_URLS:
        url = template % urllib.parse.quote(safe_name(name))
        try:
            request = urllib.request.Request(url, headers={"User-Agent": UA})
            with urllib.request.urlopen(request, timeout=timeout) as response:
                data = response.read(256 * 1024)
        except Exception:
            continue
        if valid_png(data):
            try:
                with open(path, "wb") as handle:
                    handle.write(data)
            except OSError:
                pass
            return data, "online"
    data = _write_png(path, 64, 64, placeholder(name, 64))
    return data, "placeholder"


def head_preview(name, cache_dir, timeout=6):
    """页面要 URL 时给本地路径（不走外网，免得每张图都打一次网络）。"""
    data, how = fetch(name, cache_dir, timeout)
    return {"url": "/voxel/api/skin/" + safe_name(name), "bytes": len(data), "from": how}
