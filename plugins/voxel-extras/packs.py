# SPDX-License-Identifier: LGPL-3.0-or-later
# Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
# 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。

"""整合包三件事：逐文件比对、同步到实例、把实例导出成 .mrpack。

内核只能做「描述」和「按索引安装」；这三件它不做，因为它们都是**批量改玩家文件**的活，
放在插件里做，出了问题也不至于连启动器一起坏。

支持两种包：
- `.mrpack`（Modrinth）：`modrinth.index.json` + `overrides/`
- `.zip`（CurseForge 风格）：`manifest.json` + `overrides/`
"""

import hashlib
import json
import os
import shutil
import zipfile

META = ("modrinth.index.json", "manifest.json")


def sha1_file(path, chunk=1 << 20):
    digest = hashlib.sha1()
    with open(path, "rb") as handle:
        while True:
            block = handle.read(chunk)
            if not block:
                break
            digest.update(block)
    return digest.hexdigest()


def read_index(path):
    """读包的清单。返回 `(格式, 清单 dict)`；不认识就 `(None, {})`。"""
    try:
        with zipfile.ZipFile(path) as archive:
            names = set(archive.namelist())
            for name in META:
                if name in names:
                    raw = archive.read(name).decode("utf-8", "replace")
                    data = json.loads(raw)
                    return ("mrpack" if name.startswith("modrinth") else "curseforge",
                            data if isinstance(data, dict) else {})
    except Exception:
        return None, {}
    return None, {}


def pack_files(index, fmt):
    """清单里声明的文件路径集合（相对实例目录）。"""
    out = set()
    if fmt == "mrpack":
        for item in index.get("files") or []:
            path = str(item.get("path") or "").replace("\\", "/").lstrip("/")
            if path:
                out.add(path)
    elif fmt == "curseforge":
        for item in index.get("files") or []:
            # CurseForge 清单只给 projectID/fileID，不给路径；跳过
            if item.get("path"):
                out.add(str(item["path"]).replace("\\", "/").lstrip("/"))
    return out


def overrides_peek(path):
    """包里带了多少覆盖文件（config/、defaultconfigs/ …）。"""
    try:
        with zipfile.ZipFile(path) as archive:
            items = [name for name in archive.namelist()
                     if name.startswith(("overrides/", "client-overrides/"))]
        return {"count": len(items), "names": sorted(items)[:50]}
    except Exception:
        return {"count": 0, "names": []}


def compare(instance_dir, pack_path):
    """逐文件比对：谁多、谁少、哪些两边都有但内容不同。

    比对口径是**文件名**（整合包里的 mods 文件名通常带版本号，同名即同版本），
    外加对两边都存在的文件算 sha1，能看出「同名但被改过」。
    """
    fmt, index = read_index(pack_path)
    declared = pack_files(index, fmt)
    present = set()
    for sub in ("mods", "resourcepacks", "shaderpacks", "datapacks"):
        base = os.path.join(instance_dir, sub)
        if not os.path.isdir(base):
            continue
        for name in sorted(os.listdir(base)):
            if os.path.isfile(os.path.join(base, name)):
                present.add(sub + "/" + name)
    only_pack = sorted(declared - present)
    only_instance = sorted(present - declared)
    both = sorted(declared & present)
    changed = []
    if fmt == "mrpack":
        wanted = {}
        for item in index.get("files") or []:
            path = str(item.get("path") or "").lstrip("/")
            hashes = item.get("hashes") or {}
            if path and hashes.get("sha1"):
                wanted[path] = hashes["sha1"]
        for rel in both:
            target = os.path.join(instance_dir, rel.replace("/", os.sep))
            if rel in wanted and os.path.isfile(target):
                try:
                    if sha1_file(target) != wanted[rel]:
                        changed.append(rel)
                except OSError:
                    pass
    return {
        "format": fmt or "unknown",
        "onlyInPack": only_pack,
        "onlyInInstance": only_instance,
        "same": both,
        "changed": changed,
        "counts": {"pack": len(declared), "instance": len(present),
                   "onlyInPack": len(only_pack), "onlyInInstance": len(only_instance),
                   "changed": len(changed)},
        "overrides": overrides_peek(pack_path),
    }


def sync(instance_dir, pack_path, dry_run=True):
    """把包里的 `overrides/` 写进实例；`dryRun=false` 才真写。

    **只写覆盖文件，不删玩家自己的东西**：删文件是不可逆的，这个接口不做。
    要「删掉包里没有的」，先跑 compare，让玩家自己看清再决定。
    """
    written = []
    skipped = []
    fmt, _index = read_index(pack_path)
    try:
        with zipfile.ZipFile(pack_path) as archive:
            for name in archive.namelist():
                prefix = None
                for candidate in ("overrides/", "client-overrides/"):
                    if name.startswith(candidate):
                        prefix = candidate
                        break
                if prefix is None or name.endswith("/"):
                    continue
                rel = name[len(prefix):].replace("\\", "/")
                if not rel or rel.startswith("../") or "/../" in rel:
                    skipped.append(name)          # 防路径穿越
                    continue
                target = os.path.join(instance_dir, rel.replace("/", os.sep))
                if os.path.exists(target):
                    skipped.append(rel)           # 已有同名文件：不覆盖玩家改过的
                    continue
                written.append(rel)
                if dry_run:
                    continue
                os.makedirs(os.path.dirname(target) or ".", exist_ok=True)
                with archive.open(name) as source, open(target, "wb") as sink:
                    shutil.copyfileobj(source, sink)
    except Exception as exc:
        return {"ok": False, "error": "读整合包失败：%s" % exc}
    return {
        "ok": True,
        "format": fmt or "unknown",
        "dryRun": bool(dry_run),
        "written": len(written),
        "skipped": len(skipped),
        "files": written[:200],
    }


def export(instance_dir, out_path, name, version, mc_version, loader):
    """把实例导出成 `.mrpack`。

    只收 `mods/` 与若干覆盖目录；每个模组算 sha1（Modrinth 允许只给 hashes +
    `downloads` 为空，缺失的由启动器按哈希去查）。图标之类的外网资源不写死。
    """
    files = []
    mods_dir = os.path.join(instance_dir, "mods")
    if os.path.isdir(mods_dir):
        for entry in sorted(os.listdir(mods_dir)):
            full = os.path.join(mods_dir, entry)
            if not os.path.isfile(full) or not entry.lower().endswith(".jar"):
                continue
            files.append({
                "path": "mods/" + entry,
                "hashes": {"sha1": sha1_file(full), "sha512": ""},
                "env": {"client": "required", "server": "required"},
                "downloads": [],
                "fileSize": os.path.getsize(full),
            })
    index = {
        "formatVersion": 1,
        "game": "minecraft",
        "versionId": version or "1.0.0",
        "name": name or os.path.basename(instance_dir.rstrip(os.sep)),
        "summary": "由「未尽之弦」从实例导出",
        "files": files,
        "dependencies": {"minecraft": mc_version or ""},
    }
    if loader and ":" in str(loader):
        kind, ver = str(loader).split(":", 1)
        index["dependencies"][kind] = ver
    tmp = out_path + ".tmp"
    os.makedirs(os.path.dirname(out_path) or ".", exist_ok=True)
    with zipfile.ZipFile(tmp, "w", zipfile.ZIP_DEFLATED) as archive:
        archive.writestr("modrinth.index.json", json.dumps(index, ensure_ascii=False, indent=2))
        for sub in ("config", "defaultconfigs", "options.txt", "servers.dat"):
            full = os.path.join(instance_dir, sub)
            if os.path.isfile(full):
                archive.write(full, "overrides/" + sub)
            elif os.path.isdir(full):
                for base, _dirs, names in os.walk(full):
                    for item in names:
                        src = os.path.join(base, item)
                        rel = os.path.relpath(src, instance_dir).replace(os.sep, "/")
                        archive.write(src, "overrides/" + rel)
    os.replace(tmp, out_path)
    return {"ok": True, "path": out_path, "files": len(files),
            "size": os.path.getsize(out_path)}
