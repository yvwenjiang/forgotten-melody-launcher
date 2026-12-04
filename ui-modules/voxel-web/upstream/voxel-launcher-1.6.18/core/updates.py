# -*- coding: utf-8 -*-
"""已装模组的更新检测

原理：模组 jar 的 sha1 是它在 Modrinth 上的"身份证"。
把已装 jar 的 sha1 批量发给 Modrinth 的 version_files 接口，就能知道
「这个 jar 是哪个项目的哪个版本」，再去查该项目在当前 MC 版本 / 加载器下的最新版，
两者不一样就说明有更新。

CurseForge 用的是 murmur2 指纹（算法不一样），这里先不动，
Modrinth 没收录的会标成「未收录」，不给假结果。
"""
import os
import re
import sys
import time
import threading

from . import net, sources
from .util import sha1_file, GAME_ROOT, ensure_dir, read_json, write_json

MR = "https://api.modrinth.com/v2"
CACHE_DIR = os.path.join(GAME_ROOT, "cache", "updates")
_mem = {}                 # key -> (ts, value)
TTL = 30 * 60             # 30 分钟内复用结果
_LOCK = threading.Lock()


def _cache_get(key):
    with _LOCK:
        hit = _mem.get(key)
    if hit and time.time() - hit[0] < TTL:
        return hit[1]
    return None


def _cache_put(key, val):
    with _LOCK:
        _mem[key] = (time.time(), val)


def _version_files(hashes):
    """批量用 sha1 反查 Modrinth 版本（一次最多几百个）"""
    if not hashes:
        return {}
    try:
        return net.http_post_json(
            MR + "/version_files",
            {"hashes": hashes, "algorithm": "sha1"},
            timeout=30, use_mirror="official") or {}
    except Exception:
        return {}


def _project_versions(pid, mc, loader):
    """某项目在该 MC 版本 + 加载器下可用的版本（按时间倒序）"""
    key = "pv:%s:%s:%s" % (pid, mc, loader)
    hit = _cache_get(key)
    if hit is not None:
        return hit
    import json
    import urllib.parse
    # 注意：/project/{id}/version 用的是 game_versions / loaders 两个参数，
    # 不是 search 那套 facets —— 之前写成 facets 被接口直接忽略，
    # 结果把别的 MC 版本、别的加载器的包当成"最新版"推给用户。
    params = []
    if mc:
        params.append("game_versions=" + urllib.parse.quote(json.dumps([mc])))
    if loader:
        params.append("loaders=" + urllib.parse.quote(json.dumps([loader])))
    url = MR + "/project/%s/version" % pid + ("?" + "&".join(params) if params else "")
    try:
        arr = net.http_get_json(url, timeout=25, use_mirror="official") or []
    except Exception:
        arr = []

    # 再在本地兜一层过滤，接口哪天改了行为也不会推错包
    def ok(v):
        gv = v.get("game_versions") or []
        ld = [str(x).lower() for x in (v.get("loaders") or [])]
        if mc and gv and mc not in gv:
            return False
        if loader and ld and loader not in ld:
            return False
        return True

    arr = [v for v in arr if ok(v)]
    _cache_put(key, arr)
    return arr


def _pick_file(ver):
    """从版本里挑主文件（优先 primary）"""
    files = ver.get("files") or []
    if not files:
        return None
    f = next((x for x in files if x.get("primary")), files[0])
    return f


CF_API = "https://mod.mcimirror.top/curseforge/v1"


_WS_DELETE = b"\t\n\r "   # 0x09 TAB / 0x0A LF / 0x0D CR / 0x20 SPACE


def _murmur2(data, seed=1):
    """CurseForge 给文件打指纹用的 32-bit MurmurHash2（seed=1）。

    与标准 MurmurHash2 的唯一区别：先剔除「空白字节」
    (0x09 TAB / 0x0A LF / 0x0D CR / 0x20 SPACE)，再用 seed=1 计算。
    CF 的尾段处理是把剩余 1~3 字节拼成一个数、异或一次、再乘以 m 一次
    （不是每个尾字节都乘一次）。参考 CurseForgeCommunity/.NET-APIClient 官方实现。
    """
    # 剔除空白字节（C 速度，避免大文件逐字节 Python 循环）
    data = data.translate(None, _WS_DELETE)
    length = len(data)
    if length == 0:
        return 0
    m = 0x5bd1e995
    r = 24
    h = (seed ^ length) & 0xffffffff
    length4 = length // 4
    for i in range(length4):
        i4 = i * 4
        k = (data[i4] & 0xff) | ((data[i4 + 1] & 0xff) << 8) | \
            ((data[i4 + 2] & 0xff) << 16) | ((data[i4 + 3] & 0xff) << 24)
        k = (k * m) & 0xffffffff
        k ^= k >> r
        k = (k * m) & 0xffffffff
        h = (h * m) & 0xffffffff
        h ^= k
    extra = length & 3
    i = length4 * 4
    if extra == 3:
        h ^= (data[i] & 0xff) | ((data[i + 1] & 0xff) << 8) | ((data[i + 2] & 0xff) << 16)
        h = (h * m) & 0xffffffff
    elif extra == 2:
        h ^= (data[i] & 0xff) | ((data[i + 1] & 0xff) << 8)
        h = (h * m) & 0xffffffff
    elif extra == 1:
        h ^= data[i] & 0xff
        h = (h * m) & 0xffffffff
    h ^= h >> 13
    h = (h * m) & 0xffffffff
    h ^= h >> 15
    return h & 0xffffffff


def _cf_fingerprints(fps):
    """批量把 murmur2 指纹发给 CF，返回 {fingerprint: file_dict}"""
    if not fps:
        return {}
    try:
        data = net.http_post_json(CF_API + "/fingerprints", {"fingerprints": fps}, timeout=30)
    except Exception:
        return {}
    res = (data or {}).get("data") or {}
    # 返回的 exactMatches 与 exactFingerprints 是「位置对应」的并行数组：
    # exactMatches[i] = {"id": modId, "file": {...}, "latestFiles": [...]}
    # exactFingerprints[i] = 我方提交的第 i 个指纹
    matches = res.get("exactMatches") or []
    matched_fps = res.get("exactFingerprints") or []
    out = {}
    for f, fp in zip(matches, matched_fps):
        file_dict = (f or {}).get("file") or {}
        if isinstance(fp, int) and file_dict:
            out[fp] = file_dict
    return out


def _cf_latest_file(mod_id, mc, loader):
    """CF 项目在该 MC 版本 + 加载器下的最新正式版文件"""
    if not mod_id:
        return None
    try:
        files = net.http_get_json(CF_API + "/mods/%s/files" % mod_id, timeout=25)
    except Exception:
        return None
    arr = files if isinstance(files, list) else ((files or {}).get("data") or [])
    if not arr:
        return None
    def ok(f):
        gv = f.get("gameVersions") or []
        blob = " ".join(gv).lower()
        if mc and mc not in gv:
            return False
        if loader and loader not in blob:
            return False
        return True
    cands = [f for f in arr if ok(f)] or arr
    cands.sort(key=lambda f: f.get("fileDate") or "", reverse=True)
    return cands[0] if cands else None


def _guess_name(fname):
    """从文件名里猜个像样的名字，Modrinth 查不到时用作兜底"""
    base = re.sub(r"\.(jar|zip|disabled)$", "", fname or "", flags=re.I)
    base = re.sub(r"[-+]mc[\d.]+.*$", "", base, flags=re.I)
    base = re.sub(r"[-_]?(fabric|forge|neoforge|quilt)$", "", base, flags=re.I)
    return base.replace("-", " ").replace("_", " ").strip() or fname


def check(inst, kind="mod", progress=None):
    """检查某个实例的已装内容有没有更新。

    返回 [{name, file, path, size, enabled, status, current, latest, url, project, sizeNew}]
    status: update | latest | unknown | skipped
    """
    items = sources.list_installed(inst["gameDir"], kind, inst.get("versionId"))
    items = [x for x in items if os.path.isfile(x["path"])]
    if not items:
        return []

    if progress:
        progress(5, "计算 %d 个文件的指纹" % len(items))

    hashes, by_hash = [], {}
    for it in items:
        try:
            h = sha1_file(it["path"])
        except Exception:
            h = None
        if not h:
            continue
        it["sha1"] = h
        hashes.append(h)
        by_hash.setdefault(h, it)

    if progress:
        progress(25, "向 Modrinth 查询 %d 个文件" % len(hashes))

    vmap = _version_files(hashes)

    mc = inst.get("mcVersion")
    loader = (inst.get("loader") or "vanilla").lower()
    if loader == "vanilla":
        loader = None

    # 项目版本查询并行做，模组多的时候不至于一个一个等
    pids = sorted({v.get("project_id") for v in vmap.values() if v.get("project_id")})
    if progress:
        progress(45, "查询 %d 个项目的最新版本" % len(pids))
    if pids:
        try:
            from concurrent.futures import ThreadPoolExecutor
            with ThreadPoolExecutor(max_workers=6) as ex:
                list(ex.map(lambda p: _project_versions(p, mc, loader) if _cache_get(
                    "pv:%s:%s:%s" % (p, mc, loader)) is None else None, pids))
        except Exception:
            pass

    out = []
    seen = set()
    for h, it in by_hash.items():
        ver = vmap.get(h)
        if not ver:
            out.append({
                "name": _guess_name(it["name"]), "file": it["name"], "path": it["path"],
                "size": it.get("size") or 0, "enabled": it.get("enabled", True),
                "status": "unknown", "current": None, "latest": None,
                "url": None, "project": None, "sizeNew": 0,
                "note": "Modrinth 没收录（可能是 CurseForge 专属模组）",
            })
            continue
        seen.add(h)
        pid = ver.get("project_id")
        cur_vid = ver.get("id")
        cur_num = ver.get("version_number") or ver.get("name") or "当前版本"
        cur_date = ver.get("date_published") or ""

        versions = _project_versions(pid, mc, loader)
        # 只要正式版，别把 beta 推给用户
        stable = [v for v in versions if (v.get("version_type") or "release") == "release"]
        cand = stable or versions
        newest = cand[0] if cand else None
        if not newest or newest.get("id") == cur_vid:
            out.append({
                "name": _guess_name(it["name"]), "file": it["name"], "path": it["path"],
                "size": it.get("size") or 0, "enabled": it.get("enabled", True),
                "status": "latest", "current": cur_num, "latest": cur_num,
                "url": None, "project": pid, "sizeNew": 0,
                "note": "已是最新", "currentDate": cur_date,
            })
            continue

        f = _pick_file(newest)
        if not f:
            continue
        if (newest.get("date_published") or "") < cur_date:
            newer = False
        else:
            newer = True
        out.append({
            "name": _guess_name(it["name"]), "file": it["name"], "path": it["path"],
            "size": it.get("size") or 0, "enabled": it.get("enabled", True),
            "status": "update" if newer else "latest",
            "current": cur_num, "latest": newest.get("version_number") or newest.get("name"),
            "url": f.get("url"), "project": pid,
            "sizeNew": f.get("size") or 0,
            "newFile": f.get("filename"),
            "currentDate": cur_date,
            "latestDate": newest.get("date_published") or "",
            "note": ("有新版本" if newer else "当前比最新版还新（可能是测试版）"),
        })

    # CurseForge 侧：Modrinth 没认出来的，用 murmur2 指纹反查
    cf_items = [it for it in by_hash.values() if it.get("status") == "unknown"]
    if cf_items and progress:
        progress(62, "向 CurseForge 查询 %d 个文件" % len(cf_items))
    cf_map = {}
    for it in cf_items:
        try:
            with open(it["path"], "rb") as fh:
                cf_map[_murmur2(fh.read())] = it
        except Exception:
            pass
    cf_match = _cf_fingerprints(list(cf_map.keys())) if cf_map else {}
    for fp, it in cf_map.items():
        f = cf_match.get(fp)
        if not f:
            it["note"] = "未收录（可能是 CurseForge 专属模组，暂无法验证更新）"
            continue
        mod_id = f.get("modId")
        cur_fid = f.get("id")
        cur_name = f.get("displayName") or f.get("fileName") or "当前版本"
        newest = _cf_latest_file(mod_id, mc, loader) if mod_id else None
        if newest is None:
            # 在 CF 找到了这个文件，但按本实例的 MC 版本/加载器筛不到对应版本，
            # 不瞎报「已是最新」，标记为无法确认，避免漏掉真实更新。
            it.update(status="unknown", current=cur_name, latest=None,
                      source="curseforge", project=str(mod_id) if mod_id else None,
                      url=None, note="已识别为 CurseForge 模组，但找不到对应游戏版本的更新信息")
        elif newest.get("id") == cur_fid:
            it.update(status="latest", current=cur_name, latest=cur_name,
                      source="curseforge", project=str(mod_id) if mod_id else None,
                      url=None, note="已是最新")
        else:
            it.update(status="update", current=cur_name,
                      latest=newest.get("displayName") or newest.get("fileName"),
                      source="curseforge", project=str(mod_id) if mod_id else None,
                      url=newest.get("downloadUrl"), newFile=newest.get("fileName"),
                      sizeNew=newest.get("fileLength") or 0,
                      note=("有新版本" if newest.get("downloadUrl") else "有新版本（作者关闭了第三方下载）"))

    if progress:
        progress(100, "检查完成")
    out.sort(key=lambda x: (0 if x["status"] == "update" else
                            1 if x["status"] == "unknown" else 2, x["name"].lower()))
    return out


def apply_updates(inst, picks, task=None):
    """把选中的模组更新到最新版。picks = [{path, url, newFile, name, sha1?}]"""
    mods_dir = os.path.dirname(picks[0]["path"]) if picks else None
    done, errs = [], []

    def prog(d, t=None):
        if task and t:
            task.progress(min(95, 10 + d * 85.0 / max(t, 1)), "下载更新中")

    items = []
    for p in picks:
        url = p.get("url")
        name = p.get("newFile") or os.path.basename(p["path"])
        if not url:
            continue
        dest = os.path.join(os.path.dirname(p["path"]), name)
        # 同名就写成 xxx.jar.new，让用户自己决定；不同名直接下新的
        if os.path.abspath(dest) == os.path.abspath(p["path"]):
            dest = os.path.join(os.path.dirname(p["path"]), name)
        items.append({"url": url, "dest": dest, "name": name})

    if not items:
        return {"done": [], "errors": []}

    errs = net.download_parallel(items, workers=net.parallel_workers(len(items)),
                                progress=prog, use_mirror="auto",
                                cancel=getattr(task, "cancel_event", None) if task else None)
    bad = {e[0] for e in errs} if errs else set()
    for p, it in zip([x for x in picks if x.get("url")], items):
        if it["name"] in bad:
            errs_names = it["name"]
            continue
        # 下载成功且文件名和旧的不一样 -> 把旧的禁用（改名 .disabled），避免两个版本同时加载
        old = p["path"]
        new = it["dest"]
        if os.path.isfile(new) and os.path.abspath(new) != os.path.abspath(old):
            try:
                dis = old if old.endswith(".disabled") else old + ".disabled"
                if os.path.isfile(dis):
                    os.remove(dis)
                os.rename(old, dis)
                if task:
                    task.log("已停用旧版：%s" % os.path.basename(dis))
            except Exception as e:
                if task:
                    task.log("停用旧版失败：%s" % e)
            done.append({"name": p.get("name"), "new": os.path.basename(new),
                         "old": os.path.basename(old)})
        elif os.path.isfile(new):
            done.append({"name": p.get("name"), "new": os.path.basename(new), "old": None})

    return {"done": done, "errors": [e[0] for e in (errs or [])]}



