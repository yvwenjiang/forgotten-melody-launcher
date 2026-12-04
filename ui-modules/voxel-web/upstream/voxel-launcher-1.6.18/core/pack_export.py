# -*- coding: utf-8 -*-
"""整合包导出 / 实例差异对比

导出：把当前实例里「已启用」的模组锁到精确版本，生成 Modrinth .mrpack。
对比：按 sha1 / modid 对齐两个实例的模组，列出相同、仅 A、仅 B、版本不同。
"""
import hashlib
import json
import os
import re
import shutil
import time
import zipfile
from concurrent.futures import ThreadPoolExecutor

from . import sources, updates
from .util import GAME_ROOT, ensure_dir, safe_name, sha1_file, effective_game_dir

OUT_DIR = os.path.join(GAME_ROOT, "导出整合包")
OVERRIDE_DIRS = ("config", "scripts", "kubejs", "defaultconfigs")
_LOADER_KEY = {"fabric": "fabric-loader", "quilt": "quilt-loader",
               "forge": "forge", "neoforge": "neoforge"}


def _norm(s):
    return re.sub(r"[^a-z0-9]+", "", str(s or "").lower())


def _sha512(path):
    h = hashlib.sha512()
    with open(path, "rb") as fh:
        for chunk in iter(lambda: fh.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def _mr_versions(pids):
    out = {}
    def one(pid):
        try:
            return pid, sources.modrinth_versions(pid)
        except Exception:
            return pid, []
    if pids:
        with ThreadPoolExecutor(max_workers=6) as ex:
            for pid, vers in ex.map(one, pids):
                out[pid] = vers
    return out


def export_mrpack(cfg, instance_id, name=None, summary=None, progress=None, cancel=None):
    """把一个实例导出成 .mrpack，返回 {path, files, overrides, skipped, warnings}。"""
    inst = cfg.get_instance(instance_id)
    if not inst:
        raise RuntimeError("找不到这个实例")
    game_dir = effective_game_dir(inst.get("gameDir"), inst.get("versionId"))
    mods = [x for x in sources.list_installed(game_dir, "mod", inst.get("versionId"))
            if x.get("enabled")]
    if not mods:
        raise RuntimeError("这个实例没有已启用的模组，无法导出整合包")

    def step(pct, msg):
        if progress:
            progress(pct, msg)
        if cancel and cancel():
            raise RuntimeError("已取消导出")

    step(3, "计算 %d 个模组的指纹" % len(mods))
    hashes, by_hash = [], {}
    for it in mods:
        h = sha1_file(it["path"])
        if not h:
            continue
        it["sha1"] = h
        hashes.append(h)
        by_hash.setdefault(h, it)

    step(15, "向 Modrinth 反查精确版本")
    vmap = updates._version_files(hashes)

    step(30, "查询 %d 个项目的版本信息" % len({v.get("project_id") for v in vmap.values() if v.get("project_id")}))
    pids = sorted({v.get("project_id") for v in vmap.values() if v.get("project_id")})
    versions_by_pid = _mr_versions(pids)

    # Modrinth 没认出来的走 CurseForge 指纹
    step(55, "向 CurseForge 反查剩余模组")
    cf_map = {}
    for h, it in list(by_hash.items()):
        if vmap.get(h):
            continue
        try:
            with open(it["path"], "rb") as fh:
                cf_map[updates._murmur2(fh.read())] = it
        except Exception:
            pass
    cf_match = updates._cf_fingerprints(list(cf_map.keys())) if cf_map else {}

    files, override_jars, warnings = [], [], []
    matched = 0
    for h, it in by_hash.items():
        v = vmap.get(h)
        entry = None
        if v:
            pid, vid = v.get("project_id"), v.get("id")
            ver = next((x for x in versions_by_pid.get(pid, []) if x.get("id") == vid), None)
            f = (ver or {}).get("file") or {}
            url = f.get("url")
            if url:
                entry = {
                    "path": "mods/" + it["name"],
                    "hashes": {"sha1": h, "sha512": _sha512(it["path"])},
                    "env": {"client": "required", "server": "required"},
                    "downloads": [url],
                    "fileSize": it.get("size") or f.get("size") or 0,
                }
                matched += 1
        else:
            fp = None
            for k, item in cf_map.items():
                if item is it:
                    fp = k
                    break
            cfile = cf_match.get(fp) or {}
            url = cfile.get("downloadUrl")
            if url:
                entry = {
                    "path": "mods/" + it["name"],
                    "hashes": {"sha1": h, "sha512": _sha512(it["path"])},
                    "env": {"client": "required", "server": "required"},
                    "downloads": [url],
                    "fileSize": cfile.get("fileLength") or it.get("size") or 0,
                }
                matched += 1
        if entry:
            files.append(entry)
        else:
            # 反查不到或平台不给直链：原样放进 overrides，保证包仍可用
            override_jars.append(it)
            warnings.append(it["name"] + " 无可用直链，已作为覆盖文件打包（包会更大）")

    step(70, "收集配置与脚本")
    loader = (inst.get("loader") or "vanilla").lower()
    deps = {"minecraft": inst.get("mcVersion") or ""}
    lkey = _LOADER_KEY.get(loader)
    if lkey and inst.get("loaderVersion"):
        deps[lkey] = str(inst["loaderVersion"])
    elif lkey:
        warnings.append("没有记录加载器版本，导入后会自动选适配版本")

    pack_name = (name or (inst.get("name") or "我的整合包") + " · 联机包").strip()
    index = {
        "formatVersion": 1,
        "game": "minecraft",
        "versionId": "1.0.0",
        "name": pack_name,
        "summary": (summary or "从 Voxel Launcher 导出 · 版本与模组已锁定").strip(),
        "files": files,
        "dependencies": deps,
    }

    ensure_dir(OUT_DIR)
    stamp = time.strftime("%Y%m%d-%H%M")
    out = os.path.join(OUT_DIR, safe_name(pack_name) + "-" + stamp + ".mrpack")
    step(80, "写入 %s" % os.path.basename(out))
    n_over = 0
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED, compresslevel=6) as zf:
        zf.writestr("modrinth.index.json", json.dumps(index, ensure_ascii=False, indent=2))
        for d in OVERRIDE_DIRS:
            src = os.path.join(game_dir, d)
            if not os.path.isdir(src):
                continue
            for root, _dirs, names in os.walk(src):
                for fn in names:
                    p = os.path.join(root, fn)
                    rel = os.path.relpath(p, game_dir).replace(os.sep, "/")
                    try:
                        zf.write(p, "overrides/" + rel)
                        n_over += 1
                    except Exception:
                        pass
        for it in override_jars:
            try:
                zf.write(it["path"], "overrides/mods/" + it["name"])
                n_over += 1
            except Exception:
                pass
    step(100, "导出完成")
    return {"path": out, "name": pack_name, "files": len(files),
            "overrides": n_over, "skipped": len(override_jars), "warnings": warnings[:20]}


def _mod_keys(path, name):
    """只返回一个规范键：优先 modid，其次文件名。多键会让同一模组出现重复行。"""
    meta = sources._parse_mod_meta(path)
    ids = [i for i, _v in meta.get("ids", []) if i]
    base = re.sub(r"(?i)\.jar(\.disabled)?$", "", name or "")
    key = "mod:" + _norm(ids[0]) if ids else "file:" + _norm(base)
    return {key}, (meta.get("name") or base), ids


def compare_pack_info(cfg, instance_id, info):
    """对比本地实例与一个整合包文件的清单（peek_pack 的结果）。"""
    inst = cfg.get_instance(instance_id)
    if not inst:
        raise RuntimeError("找不到这个实例")
    gd = effective_game_dir(inst.get("gameDir"), inst.get("versionId"))
    mods = [x for x in sources.list_installed(gd, "mod", inst.get("versionId")) if x.get("enabled")]

    by_sha, by_mod, by_file = {}, {}, {}
    for it in mods:
        sh = sha1_file(it["path"])
        keys, disp, _ids = _mod_keys(it["path"], it["name"])
        row = {"name": disp, "file": it["name"], "version": "", "path": it["path"], "sha1": sh}
        if sh:
            by_sha[sh] = row
        for k in keys:
            by_mod[k] = row
        by_file["file:" + _norm(it["name"])] = row

    same, only_b, diff = [], [], []
    matched = set()
    for f in info.get("mods") or []:
        name = os.path.basename(f.get("path") or f.get("name") or "")
        sh = f.get("sha1")
        row = {"name": f.get("name") or name, "file": name, "version": "",
               "path": "", "sha1": sh}
        arow = (by_sha.get(sh) if sh else None) or by_file.get("file:" + _norm(name))
        if arow:
            matched.add(id(arow))
            if sh and arow.get("sha1") and sh != arow["sha1"]:
                diff.append({"name": row["name"], "a": arow, "b": row})
            else:
                same.append(arow)
        else:
            only_b.append(row)
    only_a = [r for r in by_mod.values() if id(r) not in matched]

    def brief(inst):
        return {"id": inst.get("id"), "name": inst.get("name"),
                "mcVersion": inst.get("mcVersion"), "loader": inst.get("loader"),
                "loaderVersion": inst.get("loaderVersion")}

    return {
        "pack": True,
        "a": brief(inst),
        "b": {"name": info.get("name"), "mcVersion": info.get("mcVersion"),
              "loader": info.get("loader"), "loaderVersion": info.get("loaderVersion"),
              "file": info.get("file"), "path": info.get("path")},
        "metaMatch": {
            "minecraft": inst.get("mcVersion") == info.get("mcVersion"),
            "loader": (inst.get("loader") or "vanilla") == (info.get("loader") or "vanilla"),
            "loaderVersion": (inst.get("loaderVersion") or "") == (info.get("loaderVersion") or ""),
        },
        "same": len(same), "onlyA": only_a, "onlyB": only_b, "diff": diff,
        "counts": {"same": len(same), "onlyA": len(only_a), "onlyB": len(only_b), "diff": len(diff)},
    }


def sync_from(cfg, a_id, b_id, picks):
    """把 B 里选中的模组文件复制到 A；同名不同版本的旧文件改成 .disabled 保留。"""
    a = cfg.get_instance(a_id)
    b = cfg.get_instance(b_id)
    if not a or not b:
        raise RuntimeError("找不到要同步的实例")
    gd_a = effective_game_dir(a.get("gameDir"), a.get("versionId"))
    gd_b = effective_game_dir(b.get("gameDir"), b.get("versionId"))
    dst_dir = os.path.join(gd_a, "mods")
    ensure_dir(dst_dir)
    n = 0
    for p in picks or []:
        src = p.get("path") if isinstance(p, dict) else p
        if not src or not os.path.isfile(src):
            continue
        try:
            src = os.path.abspath(src)
            root = os.path.abspath(gd_b)
            if os.path.commonpath([src, root]) != root:
                continue
        except Exception:
            continue
        name = os.path.basename(src)
        dst = os.path.join(dst_dir, name)
        if os.path.abspath(dst) == src:
            continue
        try:
            if os.path.exists(dst) and sha1_file(dst) == sha1_file(src):
                continue
        except Exception:
            pass
        # 同一个 modid 的旧 jar 即使文件名不同也要停用，否则游戏里会重复加载
        try:
            src_key = next(iter(_mod_keys(src, name)[0]))
        except Exception:
            src_key = ""
        if src_key.startswith("mod:"):
            for fn in os.listdir(dst_dir):
                if not fn.lower().endswith(".jar"):
                    continue
                p2 = os.path.join(dst_dir, fn)
                if os.path.abspath(p2) == os.path.abspath(dst):
                    continue
                try:
                    if next(iter(_mod_keys(p2, fn)[0])) != src_key:
                        continue
                except Exception:
                    continue
                old = p2 + ".disabled"
                i = 1
                while os.path.exists(old):
                    old = "%s.%d.disabled" % (p2, i)
                    i += 1
                try:
                    shutil.move(p2, old)
                except Exception:
                    pass
        if os.path.exists(dst):
            old = dst + ".disabled"
            i = 1
            while os.path.exists(old):
                old = "%s.%d.disabled" % (dst, i)
                i += 1
            try:
                shutil.move(dst, old)
            except Exception:
                continue
        try:
            shutil.copy2(src, dst)
            n += 1
        except Exception:
            continue
    return {"copied": n, "to": dst_dir}


def compare_instances(cfg, a_id, b_id):
    """对比两个实例，返回元信息差异与四类模组差异。"""
    a = cfg.get_instance(a_id)
    b = cfg.get_instance(b_id)
    if not a or not b:
        raise RuntimeError("找不到要对比的实例")

    def meta(inst):
        gd = effective_game_dir(inst.get("gameDir"), inst.get("versionId"))
        mods = [x for x in sources.list_installed(gd, "mod", inst.get("versionId")) if x.get("enabled")]
        table = {}
        try:
            ver = sources.installed_mod_versions(gd, inst.get("versionId"))
        except Exception:
            ver = {}
        for it in mods:
            try:
                keys, disp, ids = _mod_keys(it["path"], it["name"])
            except Exception:
                keys, disp, ids = {"file:" + _norm(it["name"])}, it["name"], []
            v = ""
            for mid in ids:
                v = (ver.get(_norm(mid)) or {}).get("version") or ""
                if v:
                    break
            row = {"name": disp, "file": it["name"], "version": v,
                   "path": it["path"], "sha1": sha1_file(it["path"])}
            for k in keys:
                table.setdefault(k, row)
        return gd, table

    gd_a, ma = meta(a)
    _gd_b, mb = meta(b)
    keys = set(ma) | set(mb)
    same, only_a, only_b, diff = [], [], [], []
    for k in sorted(keys):
        ra, rb = ma.get(k), mb.get(k)
        if ra and rb:
            if ra["sha1"] and rb["sha1"] and ra["sha1"] == rb["sha1"]:
                same.append(ra)
            elif ra["file"] == rb["file"] and (ra["version"] or rb["version"]) and ra["version"] != rb["version"]:
                diff.append({"name": ra["name"], "a": ra, "b": rb})
            elif ra["version"] and rb["version"] and ra["version"] == rb["version"]:
                same.append(ra)
            else:
                diff.append({"name": ra["name"], "a": ra, "b": rb})
        elif ra:
            only_a.append(ra)
        else:
            only_b.append(rb)

    def brief(inst):
        return {"id": inst.get("id"), "name": inst.get("name"),
                "mcVersion": inst.get("mcVersion"), "loader": inst.get("loader"),
                "loaderVersion": inst.get("loaderVersion")}

    return {
        "a": brief(a), "b": brief(b),
        "metaMatch": {
            "minecraft": a.get("mcVersion") == b.get("mcVersion"),
            "loader": (a.get("loader") or "vanilla") == (b.get("loader") or "vanilla"),
            "loaderVersion": (a.get("loaderVersion") or "") == (b.get("loaderVersion") or ""),
        },
        "same": len(same), "onlyA": only_a, "onlyB": only_b, "diff": diff,
        "counts": {"same": len(same), "onlyA": len(only_a), "onlyB": len(only_b), "diff": len(diff)},
    }
