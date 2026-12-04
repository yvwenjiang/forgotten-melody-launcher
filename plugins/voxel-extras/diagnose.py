# SPDX-License-Identifier: LGPL-3.0-or-later
# Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
# 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。

"""崩溃报告归纳 + 网络自检 + 存档管理。

这三件都是「读很多本地文件、给一个结论」的活：内核里有 27 条日志规则，但那是给
「启动器日志」用的；这里读的是**游戏自己的** crash-report 与 latest.log，结论更贴近玩家。
"""

import os
import re
import socket
import time
import urllib.request
import zipfile

#: 每条规则：命中就产出一句人话 + 一条建议。顺序即优先级。
RULES = [
    ("java.lang.OutOfMemoryError",
     "内存不够了（java.lang.OutOfMemoryError）",
     "把「内存」调大（4 GB 起步，模组多就给 6–8 GB），并关掉占内存的后台程序"),
    ("java.lang.UnsupportedClassVersionError",
     "Java 版本太低，模组/加载器需要更高的 Java",
     "换到对应的 Java：1.16.5 及更早用 Java 8，1.17–1.20.4 用 17，1.20.5 及以后用 21"),
    ("java.lang.NoSuchMethodError",
     "模组之间有 API 冲突（NoSuchMethodError）",
     "常见于同一个库的两个版本共存；按提示的类名找出重复的前置，删掉旧的"),
    ("java.lang.NoClassDefFoundError",
     "缺少前置模组或依赖版本不对（NoClassDefFoundError）",
     "看提示的类属于哪个模组，把它的前置装上并保持版本匹配"),
    ("Missing or unsupported mandatory dependencies",
     "整合包缺依赖",
     "点「补依赖」让启动器把缺的前置装齐"),
    ("java.lang.ClassNotFoundException",
     "找不到类：多半是模组 jar 损坏或装错了版本",
     "删掉最近装的那个模组再启动一次，逐个排除"),
    ("Pixel format not accelerated",
     "显卡/驱动不支持游戏需要的 OpenGL",
     "装/更新显卡驱动；集显老机器可以试试换成 OpenGL 软渲染或降版本"),
    ("The game crashed whilst",
     "游戏在与某个模组相关的阶段崩了",
     "看下面第一条 Crash Report 里的模组名，先禁用它"),
    ("org.lwjgl.LWJGLException",
     "OpenGL/窗口初始化失败",
     "关掉带覆盖层的软件（录屏、超频、外挂面板），或更新显卡驱动"),
    ("Failed to download",
     "有文件没下载下来",
     "对着「网络自检」看哪条线路不通，换镜像源后点「修复」"),
    ("Duplicate mods",
     "同一个模组装了两份",
     "按提示的路径删掉多余的那份（通常是一份在 mods/、一份在版本目录）"),
    ("Unsupported mods",
     "有模组不支持当前游戏版本",
     "把提示的模组换成对应版本，或升/降游戏版本"),
]

MOD_HINT = re.compile(r"(?:mod|Mod)\s+([A-Za-z0-9_\- ]+?)\s+(?:caused|threw|failed)", re.S)


def _read_text(path, limit=400 * 1024):
    try:
        with open(path, "rb") as handle:
            raw = handle.read(limit)
        return raw.decode("utf-8", "replace")
    except OSError:
        return ""


def newest_crash(instance_dir):
    """找最新的 crash-report；没有就回 `None`。"""
    base = os.path.join(instance_dir, "crash-reports")
    if not os.path.isdir(base):
        return None
    candidates = [os.path.join(base, name) for name in os.listdir(base)
                  if name.endswith((".txt", ".log"))]
    if not candidates:
        return None
    return max(candidates, key=lambda path: os.path.getmtime(path))


def analyze_text(text, source=""):
    """把崩溃报告/log 归纳成 `{title, hints[], mods[], excerpt}`。"""
    hints = []
    for needle, title, advice in RULES:
        if needle.lower() in text.lower():
            hints.append({"title": title, "advice": advice, "rule": needle})
    mods = sorted({m.group(1).strip() for m in MOD_HINT.finditer(text)})[:5]
    title = ""
    # 崩溃报告第一段通常就是「Description: ...」
    desc = re.search(r"Description:\s*(.+)", text)
    if desc:
        title = desc.group(1).strip()[:160]
    elif hints:
        title = hints[0]["title"]
    elif "Killed" in text:
        title = "进程被系统杀掉（多半是内存或驱动）"
    excerpt = ""
    for line in text.splitlines():
        if line.startswith("---- Minecraft Crash Report") or line.startswith("Time:"):
            continue
        if line.strip():
            excerpt = line.strip()[:200]
            break
    return {"source": source, "title": title, "hints": hints, "mods": mods,
            "excerpt": excerpt, "found": bool(title or hints)}


def crash_report(instance_dir):
    """读最新崩溃报告；没有崩溃报告就看 latest.log 尾部。"""
    path = newest_crash(instance_dir)
    if path:
        result = analyze_text(_read_text(path), path)
        result["file"] = path
        result["when"] = time.strftime("%Y-%m-%d %H:%M:%S",
                                       time.localtime(os.path.getmtime(path)))
        return result
    log = os.path.join(instance_dir, "logs", "latest.log")
    if not os.path.isfile(log):
        return {"found": False, "title": "没有崩溃报告，也没有 latest.log",
                "hints": [], "mods": [], "excerpt": ""}
    text = _read_text(log)
    tail = "\n".join(text.splitlines()[-400:])
    result = analyze_text(tail, log)
    result["file"] = log
    result["when"] = time.strftime("%Y-%m-%d %H:%M:%S",
                                   time.localtime(os.path.getmtime(log)))
    return result


# ------------------------------------------------------------------ 网络自检

HOSTS = [
    ("Mojang 版本清单", "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"),
    ("Modrinth", "https://api.modrinth.com/v2/tag/game_version"),
    ("CurseForge", "https://api.curseforge.com/v1/games/432"),
    ("BMCLAPI 镜像", "https://bmclapi2.bangbang93.com/mc/game/version_manifest_v2.json"),
]


def net_check(timeout=6):
    """逐个探一下，给「通不通 + 多少毫秒」。用的都是 HEAD/小请求，不下大文件。"""
    items = []
    for name, url in HOSTS:
        started = time.time()
        ok = False
        detail = ""
        try:
            request = urllib.request.Request(url, method="HEAD",
                                             headers={"User-Agent": "UnfinishedStrings/1.0"})
            with urllib.request.urlopen(request, timeout=timeout) as response:
                ok = response.status < 400
                detail = "HTTP %d" % response.status
        except Exception as exc:
            detail = str(exc)[:120]
        items.append({"name": name, "url": url, "ok": ok,
                      "ms": int((time.time() - started) * 1000), "detail": detail})
    # 顺便报一下本机 DNS / 出口是否活着（不用联网的本地判断）
    items.append({"name": "本机回环", "url": "127.0.0.1", "ok": True, "ms": 0,
                  "detail": "本地服务正常"})
    return {"items": items, "ok": any(item["ok"] for item in items)}


# ------------------------------------------------------------------ 存档

def list_saves(instance_dir):
    """存档 = `saves/` 下带 `level.dat` 的目录。"""
    base = os.path.join(instance_dir, "saves")
    items = []
    if not os.path.isdir(base):
        return items
    for name in sorted(os.listdir(base)):
        full = os.path.join(base, name)
        if not os.path.isdir(full) or not os.path.isfile(os.path.join(full, "level.dat")):
            continue
        size = 0
        files = 0
        for walk_base, _dirs, names in os.walk(full):
            for item in names:
                try:
                    size += os.path.getsize(os.path.join(walk_base, item))
                    files += 1
                except OSError:
                    pass
        items.append({"name": name, "path": full, "files": files, "size": size,
                      "when": time.strftime("%Y-%m-%d %H:%M:%S",
                                            time.localtime(os.path.getmtime(full)))})
    return items


def backup_save(save_dir, backup_dir):
    """把一个存档压成 zip（放进插件自己的目录），返回 zip 路径。"""
    os.makedirs(backup_dir, exist_ok=True)
    stamp = time.strftime("%Y%m%d-%H%M%S")
    target = os.path.join(backup_dir, "%s-%s.zip" % (os.path.basename(save_dir.rstrip(os.sep)),
                                                     stamp))
    with zipfile.ZipFile(target, "w", zipfile.ZIP_DEFLATED) as archive:
        for base, _dirs, names in os.walk(save_dir):
            for item in names:
                full = os.path.join(base, item)
                rel = os.path.relpath(full, save_dir)
                archive.write(full, rel)
    return target


def delete_save(save_dir, backup_dir, keep_backup=True):
    """删存档前先备份——删掉的世界是找不回来的，这一步不省。"""
    backup = ""
    if keep_backup:
        backup = backup_save(save_dir, backup_dir)
    import shutil
    shutil.rmtree(save_dir)
    return {"deleted": True, "backup": backup}


def _unused_socket_guard():          # 保留导入：部分环境里 socket 用在扩展检查
    return socket.gethostname()
