# -*- coding: utf-8 -*-
"""Mojang 版本清单、元数据合并、原版安装"""
import os
import json
import zipfile
import platform
import copy
import time

from . import net
from .util import ensure_dir, read_json, write_json, GAME_ROOT, human_size

MANIFEST_URL = "https://launchermeta.mojang.com/mc/game/version_manifest_v2.json"
VERSIONS_DIR = os.path.join(GAME_ROOT, "versions")
LIBRARIES_DIR = os.path.join(GAME_ROOT, "libraries")
ASSETS_DIR = os.path.join(GAME_ROOT, "assets")
MANIFEST_CACHE = os.path.join(VERSIONS_DIR, "version_manifest_v2.json")

_manifest_mem = {"data": None, "ts": 0}
WORKERS = 24   # 并发下载线程数，可由设置覆盖


def os_name():
    p = platform.system()
    return {"Windows": "windows", "Darwin": "osx", "Linux": "linux"}.get(p, "windows")


def os_arch():
    return "x86" if platform.machine().endswith("32") or platform.architecture()[0] == "32bit" else "x64"


def rules_allow(rules, features=None):
    if not rules:
        return True
    features = features or {}
    allowed = not any(r.get("action") == "allow" for r in rules)
    for r in rules:
        match = True
        osr = r.get("os")
        if osr:
            if osr.get("name") and osr["name"] != os_name():
                match = False
            if osr.get("arch") and osr["arch"] != os_arch():
                match = False
            if osr.get("version") and match:
                try:
                    import re
                    if not re.search(osr["version"], platform.version()):
                        match = False
                except Exception:
                    pass
        fr = r.get("features")
        if fr and match:
            for k, v in fr.items():
                if bool(features.get(k, False)) != bool(v):
                    match = False
        if match:
            allowed = (r.get("action") == "allow")
    return allowed


def get_manifest(force=False):
    now = time.time()
    if not force and _manifest_mem["data"] and now - _manifest_mem["ts"] < 1800:
        return _manifest_mem["data"]
    ensure_dir(VERSIONS_DIR)
    data = None
    try:
        data = net.http_get_json(MANIFEST_URL, timeout=20, use_mirror="auto")
    except Exception:
        data = read_json(MANIFEST_CACHE)
    if not data:
        raise RuntimeError("无法获取游戏版本清单，请检查网络")
    write_json(MANIFEST_CACHE, data)
    _manifest_mem["data"] = data
    _manifest_mem["ts"] = now
    return data


def version_list(include_snapshot=True, include_old=False):
    m = get_manifest()
    out = []
    seen = set()
    for v in m.get("versions", []):
        t = v.get("type")
        if t == "release":
            pass
        elif t == "snapshot":
            if not include_snapshot:
                continue
        elif t in ("old_beta", "old_alpha"):
            if not include_old:
                continue
        else:
            continue
        if v["id"] in seen:
            continue
        seen.add(v["id"])
        out.append({
            "id": v["id"],
            "type": t,
            "releaseTime": v.get("releaseTime", ""),
            "url": v["url"],
        })
    out.sort(key=lambda x: x.get("releaseTime") or "", reverse=True)
    return out


def get_version_meta(version_id, url=None):
    """下载（并缓存）单个版本 json"""
    p = os.path.join(VERSIONS_DIR, version_id, version_id + ".json")
    cached = read_json(p)
    if cached and not url:
        return cached
    if not url:
        for v in get_manifest().get("versions", []):
            if v["id"] == version_id:
                url = v["url"]
                break
    if not url:
        raise RuntimeError("找不到版本: %s" % version_id)
    data = net.http_get_json(url, timeout=30)
    ensure_dir(os.path.dirname(p))
    write_json(p, data)
    return data


def load_meta(version_id, _depth=0):
    """读取版本 json 并解析 inheritsFrom 继承链，返回合并后的完整元数据"""
    if _depth > 5:
        raise RuntimeError("版本继承链过深: %s" % version_id)
    p = os.path.join(VERSIONS_DIR, version_id, version_id + ".json")
    meta = read_json(p)
    if not meta:
        meta = get_version_meta(version_id)
    parent_id = meta.get("inheritsFrom")
    if not parent_id:
        meta["_id"] = version_id
        return meta
    parent = load_meta(parent_id, _depth + 1)
    merged = copy.deepcopy(parent)
    merged["_id"] = version_id
    merged["id"] = meta.get("id", version_id)

    # 库：子在前（优先）
    libs = list(meta.get("libraries") or []) + list(parent.get("libraries") or [])
    merged["libraries"] = libs

    # 主类
    if meta.get("mainClass"):
        merged["mainClass"] = meta["mainClass"]

    # 启动参数
    if meta.get("minecraftArguments"):
        merged["minecraftArguments"] = meta["minecraftArguments"]
    pa = parent.get("arguments") or {}
    ca = meta.get("arguments") or {}
    if pa or ca:
        merged["arguments"] = {
            "game": list(pa.get("game") or []) + list(ca.get("game") or []),
            "jvm": list(pa.get("jvm") or []) + list(ca.get("jvm") or []),
        }
    for k in ("assetIndex", "assets", "javaVersion", "type", "releaseTime", "complianceLevel", "logging"):
        if meta.get(k):
            merged[k] = meta[k]
    if meta.get("downloads", {}).get("client"):
        merged.setdefault("downloads", {})["client"] = meta["downloads"]["client"]
    merged["_inheritsFrom"] = parent_id
    return merged


def has_client_jar(version_id):
    return os.path.isfile(os.path.join(VERSIONS_DIR, version_id, version_id + ".jar"))


def library_path(lib):
    dl = (lib.get("downloads") or {}).get("artifact") or {}
    if dl.get("path"):
        return os.path.join(LIBRARIES_DIR, dl["path"].replace("/", os.sep))
    name = lib.get("name") or ""
    parts = name.split(":")
    if len(parts) >= 3:
        group, artifact, version = parts[0], parts[1], parts[2]
        classifier = ""
        if len(parts) >= 4:
            classifier = "-" + parts[3]
        return os.path.join(LIBRARIES_DIR, *group.split("."), artifact, version,
                            "%s-%s%s.jar" % (artifact, version, classifier))
    return None


def _native_classifier(lib):
    nat = lib.get("natives") or {}
    key = nat.get(os_name())
    if not key:
        return None, None
    key = key.replace("${arch}", "32" if os_arch() == "x86" else "64")
    classifiers = (lib.get("downloads") or {}).get("classifiers") or {}
    return key, classifiers.get(key)


def resolve_client_jar(version_id):
    """沿继承链找到实际 client jar 路径"""
    meta = read_json(os.path.join(VERSIONS_DIR, version_id, version_id + ".json")) or {}
    cur = version_id
    depth = 0
    while cur and depth < 6:
        if meta.get("downloads", {}).get("client") or os.path.isfile(
                os.path.join(VERSIONS_DIR, cur, cur + ".jar")):
            return os.path.join(VERSIONS_DIR, cur, cur + ".jar")
        parent = meta.get("inheritsFrom")
        if not parent:
            break
        cur = parent
        meta = read_json(os.path.join(VERSIONS_DIR, cur, cur + ".json")) or {}
        depth += 1
    return os.path.join(VERSIONS_DIR, version_id, version_id + ".jar")


class InstallPlan:
    def __init__(self):
        self.files = []       # {url, dest, sha1, size, name}
        self.natives = []     # (jar_path, dest_dir, excludes)
        self.meta = None
        self.version_id = None

    @property
    def total_size(self):
        return sum((f.get("size") or 0) for f in self.files)


def build_plan(version_id, include_assets=True, include_client=True):
    meta = load_meta(version_id)
    plan = InstallPlan()
    plan.meta = meta
    plan.version_id = version_id
    feat = {"is_demo_user": False, "has_custom_resolution": False, "has_quick_plays_support": False,
            "is_quick_play_singleplayer": False, "is_quick_play_multiplayer": False,
            "is_quick_play_realms": False}

    # 1. client jar
    dl = (meta.get("downloads") or {}).get("client")
    jar_path = os.path.join(VERSIONS_DIR, version_id, version_id + ".jar")
    if include_client and dl and dl.get("url"):
        plan.files.append({"url": dl["url"], "dest": jar_path, "sha1": dl.get("sha1"),
                           "size": dl.get("size"), "name": "客户端主文件"})

    # 2. libraries
    natives_dir = os.path.join(VERSIONS_DIR, version_id, "natives")
    for lib in meta.get("libraries") or []:
        if not rules_allow(lib.get("rules"), feat):
            continue
        art = (lib.get("downloads") or {}).get("artifact")
        if art and art.get("url"):
            path = art.get("path") or ""
            dest = os.path.join(LIBRARIES_DIR, path.replace("/", os.sep)) if path else library_path(lib)
            plan.files.append({"url": art["url"], "dest": dest, "sha1": art.get("sha1"),
                               "size": art.get("size"), "name": os.path.basename(dest)})
        elif lib.get("name") and not art:
            # 少数库没有 downloads（Forge 自定义 maven），用默认 maven 拼
            lp = library_path(lib)
            if lp and not os.path.isfile(lp):
                url = lib.get("url") or "https://libraries.minecraft.net/"
                parts = lib["name"].split(":")
                if len(parts) >= 3:
                    a, v = parts[1], parts[2]
                    cls = "-" + parts[3] if len(parts) > 3 else ""
                    rel = "%s/%s/%s/%s-%s%s.jar" % ("/".join(parts[0].split(".")), a, v, a, v, cls)
                    plan.files.append({"url": url.rstrip("/") + "/" + rel, "dest": lp,
                                       "sha1": None, "size": None,
                                       "name": os.path.basename(lp),
                                       # 老版本里有些依赖 Mojang 已下架（404），不该拖垮整个安装
                                       "optional": not lib.get("url")})
        key, cls = _native_classifier(lib)
        if key and cls and cls.get("url"):
            dest = os.path.join(LIBRARIES_DIR, (cls.get("path") or "").replace("/", os.sep))
            plan.files.append({"url": cls["url"], "dest": dest, "sha1": cls.get("sha1"),
                               "size": cls.get("size"), "name": os.path.basename(dest)})
            excludes = lib.get("extract", {}).get("exclude") or ["META-INF/"]
            plan.natives.append((dest, natives_dir, excludes))

    # 3. assets
    if include_assets:
        ai = meta.get("assetIndex")
        if ai and ai.get("url"):
            index_path = os.path.join(ASSETS_DIR, "indexes", (ai.get("id") or "legacy") + ".json")
            idx = None
            if os.path.isfile(index_path):
                idx = read_json(index_path)
            if not idx:
                idx = net.http_get_json(ai["url"], timeout=60)
                write_json(index_path, idx)
            for name, obj in (idx.get("objects") or {}).items():
                h = obj.get("hash")
                if not h:
                    continue
                dest = os.path.join(ASSETS_DIR, "objects", h[:2], h)
                if os.path.isfile(dest) and os.path.getsize(dest) == obj.get("size"):
                    continue
                plan.files.append({
                    "url": "https://resources.download.minecraft.net/%s/%s" % (h[:2], h),
                    "dest": dest, "sha1": h, "size": obj.get("size"), "name": name,
                })
            plan.asset_index = idx

    # 4. logging config
    lg = (meta.get("logging") or {}).get("client")
    if lg and lg.get("file", {}).get("url"):
        dest = os.path.join(ASSETS_DIR, "log_configs", lg["file"].get("id") or "client.xml")
        plan.files.append({"url": lg["file"]["url"], "dest": dest,
                           "sha1": lg["file"].get("sha1"), "size": lg["file"].get("size"),
                           "name": "日志配置"})
    return plan


def extract_natives(pairs):
    for jar, dest, excludes in pairs:
        if not os.path.isfile(jar):
            continue
        ensure_dir(dest)
        try:
            with zipfile.ZipFile(jar) as z:
                for info in z.infolist():
                    n = info.filename
                    if info.is_dir():
                        continue
                    if any(n.startswith(e) for e in excludes):
                        continue
                    target = os.path.join(dest, n)
                    ensure_dir(os.path.dirname(target))
                    with z.open(info) as src, open(target, "wb") as out:
                        out.write(src.read())
        except Exception:
            pass


def install(version_id, task=None, include_assets=True, include_client=True):
    """安装/补全一个版本，返回 (plan, 缺失文件数)"""

    def log(msg, pct=None):
        if task:
            task.log(msg)
            if pct is not None:
                task.progress(pct, msg)

    log("正在获取版本信息 %s ..." % version_id)
    plan = build_plan(version_id, include_assets=include_assets, include_client=include_client)
    total = plan.total_size
    log("需要下载 %d 个文件，共 %s" % (len(plan.files), human_size(total)), 2)

    src = "mirror" if (task and getattr(task, "download_source", None) == "mirror") else "auto"
    cancel = getattr(task, "cancel_event", None) if task else None
    done = [0]
    lock = __import__("threading").Lock()
    spd = {"t": time.time(), "b": 0}

    def prog(delta, tot):
        with lock:
            done[0] += delta
            spd["b"] += delta
            now = time.time()
            speed = ""
            if now - spd["t"] >= 0.8:
                bps = spd["b"] / max(0.001, now - spd["t"])
                speed = " · %s/s" % human_size(bps)
                if tot and bps > 1024:
                    left = max(0, (tot - done[0]) / bps)
                    if left > 1:
                        speed += " · 剩 %s" % (("%d 分 %02d 秒" % (left // 60, left % 60))
                                               if left >= 60 else ("%d 秒" % left))
                spd["t"] = now
                spd["b"] = 0
            if total > 0:
                pct = 2 + min(93, done[0] * 93.0 / total)
                if task:
                    task.progress(pct, "下载中 %s / %s%s" % (human_size(done[0]),
                                                            human_size(total), speed))

    if cancel and cancel.is_set():
        raise net.Cancelled()

    errors = net.download_parallel(plan.files, workers=WORKERS, progress=prog,
                                   use_mirror=src, cancel=cancel)
    if cancel and cancel.is_set():
        raise net.Cancelled()
    if errors:
        optional = {f.get("name") for f in plan.files if f.get("optional")}
        fatal = [(n, m) for n, m in errors if n not in optional]
        skipped = [n for n, _ in errors if n in optional]
        if skipped:
            log("有 %d 个可选依赖拿不到（多为老版本已被官方下架），已跳过：%s"
                % (len(skipped), "、".join(skipped[:4])))
        if fatal:
            msgs = ["%s: %s" % e for e in fatal[:8]]
            raise RuntimeError("有 %d 个文件下载失败\n%s" % (len(fatal), "\n".join(msgs)))

    log("正在解压系统库文件 ...", 95)
    extract_natives(plan.natives)

    # 旧版本资源目录映射（1.6 及更早）
    idx = getattr(plan, "asset_index", None)
    if idx:
        idx_id = (plan.meta.get("assetIndex") or {}).get("id") or "legacy"
        if idx.get("map_to_resources"):
            _map_assets(idx, os.path.join(GAME_ROOT, "resources"), None)
        elif idx.get("virtual"):
            _map_assets(idx, os.path.join(ASSETS_DIR, "virtual", idx_id), idx)

    log("安装完成 ✓", 100)
    return plan


def _map_assets(idx, target_dir, subdir_style):
    ensure_dir(target_dir)
    for name, obj in (idx.get("objects") or {}).items():
        h = obj.get("hash")
        if not h:
            continue
        src = os.path.join(ASSETS_DIR, "objects", h[:2], h)
        if not os.path.isfile(src):
            continue
        if subdir_style:
            dest = os.path.join(target_dir, name)
        else:
            dest = os.path.join(target_dir, os.path.basename(name))
        ensure_dir(os.path.dirname(dest))
        if not os.path.isfile(dest):
            try:
                import shutil
                shutil.copyfile(src, dest)
            except Exception:
                pass
