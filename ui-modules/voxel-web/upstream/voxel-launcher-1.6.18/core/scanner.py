# -*- coding: utf-8 -*-
"""全盘扫描本机已有的 Minecraft 游戏目录（老启动器留下的 .minecraft、整合包实例等）

只认特征目录，不碰系统目录；扫到命中点就不再往里钻，避免重复和爆量。
"""
import os
import time
import ctypes

from . import importer
from .util import IS_WIN, human_size


# 明确没戏 / 进去纯浪费时间的目录
SKIP_DIRS = {
    "windows", "program files", "program files (x86)", "programdata",
    "$recycle.bin", "system volume information", "recovery", "perflogs",
    "msocache", "windows.old", "drivers", "driverstore", "winsxs",
    "node_modules", ".git", ".svn", ".hg", ".idea", ".vscode",
    "temp", "tmp", "cache", "caches", "logs", "crash-reports",
    "site-packages", "dist-info", "__pycache__", "vendor", "packages",
    "steamapps", "epic games", "riot games", "tencent", "wegame",
    "qq", "wechat", "dingtalk", "wps", "office",
    # Gradle / 模组开发工程里的 run 目录，长得很像实例，其实不是
    "run", "run-data", "runclient", "runserver", "build", "out", "gradle",
    "test", "tests", "src", "bin", "obj", "target",
}

# 这些目录名本身就是 Minecraft 目录，命中后不要再往下钻
MC_DIR_NAMES = {".minecraft", "minecraft", ".minecraft_backup", "minecraft_backup"}

LOADER_CN = {"vanilla": "原版", "fabric": "Fabric", "forge": "Forge",
             "neoforge": "NeoForge", "quilt": "Quilt"}

# 目录名是这些的话，它不可能是「游戏根目录」，避免 mods 目录自己被当成实例
NOT_ROOT_NAMES = {"mods", "config", "saves", "logs", "resourcepacks", "shaderpacks",
                  "versions", "libraries", "assets", "runtime", "crash-reports",
                  "screenshots", "backups", "downloads", "cache"}


def fixed_drives():
    """返回本机所有固定磁盘根目录（C:/、D:/ ...）"""
    if not IS_WIN:
        return ["/"]
    out = []
    try:
        mask = ctypes.windll.kernel32.GetLogicalDrives()
        for i in range(26):
            if mask & (1 << i):
                root = "%s:\\" % chr(65 + i)
                try:
                    if ctypes.windll.kernel32.GetDriveTypeW(root) == 3:   # DRIVE_FIXED
                        out.append(root)
                except Exception:
                    pass
    except Exception:
        pass
    return out or ["C:\\"]


def _display_name(path, mc, loader):
    """给人看的名字：优先「MC 版本 + 加载器」，比 Roaming / Install / Game 这种目录名好认"""
    if mc:
        return "%s %s" % (mc, LOADER_CN.get((loader or "vanilla").lower(), loader or "原版"))
    return _nice_name(path)


def _nice_name(path):
    """目录叫 .minecraft 时，用上一级目录名更好认（E://mc//.minecraft -> mc）"""
    base = os.path.basename(path.rstrip("\\/"))
    if base.lower() in (".minecraft", "minecraft"):
        parent = os.path.basename(os.path.dirname(path.rstrip("\\/")))
        if parent:
            return parent
    return base or path


def _dir_size(path, limit=2 * 1024 * 1024 * 1024):
    """目录大小（最多数到 limit 就停，防止卡住）"""
    total = 0
    try:
        for root, dirs, files in os.walk(path):
            for f in files:
                try:
                    total += os.path.getsize(os.path.join(root, f))
                except Exception:
                    pass
                if total > limit:
                    return total
    except Exception:
        pass
    return total


def _probe(path):
    """看这个目录像不像 Minecraft 安装；像就返回概要，不像返回 None"""
    name = os.path.basename(path.rstrip("\\/")).lower()
    try:
        with os.scandir(path) as it:
            dirs, files = set(), set()
            for e in it:
                try:
                    if e.is_dir(follow_symlinks=False):
                        dirs.add(e.name.lower())
                    elif e.is_file(follow_symlinks=False):
                        files.add(e.name.lower())
                except Exception:
                    pass
    except Exception:
        return None

    # 1) 游戏根目录：有 versions/<id>/<id>.json
    if "versions" in dirs and name not in NOT_ROOT_NAMES:
        try:
            vs = importer.scan_versions(path)
        except Exception:
            vs = []
        if vs:
            info = importer.scan(path)
            vnames = [v["id"] for v in vs]
            # 只有一个版本就用版本名（MRYH / 建筑 / 自然之旅），多版本用目录名
            one = vnames[0] if len(vnames) == 1 else None
            nm = one or _nice_name(path)
            return {
                "path": path, "type": "game", "name": nm,
                "versionNames": vnames[:30],
                "mcVersion": info.get("mcVersion"), "loader": info.get("loader"),
                "loaderVersion": info.get("loaderVersion"),
                "versions": [{"id": v["id"], "mcVersion": v["mcVersion"],
                              "loader": v["loader"], "loaderVersion": v.get("loaderVersion")}
                             for v in vs[:20]],
                "versionCount": len(vs),
                "mods": info.get("mods") or 0, "saves": info.get("saves") or 0,
                "resourcepacks": info.get("resourcepacks") or 0,
                "shaderpacks": info.get("shaderpacks") or 0,
                "mtime": int(os.path.getmtime(path)),
            }

    # 2) 整合包目录
    if "modrinth.index.json" in files or "manifest.json" in files:
        try:
            info = importer.scan(path)
        except Exception:
            info = None
        if info and info.get("type") in ("modrinth_pack", "curseforge_pack"):
            return {
                "path": path, "type": "pack",
                "name": _display_name(path, info.get("mcVersion"), info.get("loader")),
                "mcVersion": info.get("mcVersion"), "loader": info.get("loader"),
                "loaderVersion": info.get("loaderVersion"),
                "versions": [], "versionCount": 0,
                "mods": info.get("mods") or 0, "saves": info.get("saves") or 0,
                "resourcepacks": 0, "shaderpacks": 0,
                "mtime": int(os.path.getmtime(path)),
            }

    # 3) 实例目录：mods + （存档 或 options.txt）——只有 config 的不算，那是模组开发工程
    if "mods" in dirs and name not in NOT_ROOT_NAMES and (
            "saves" in dirs or "options.txt" in files):
        try:
            info = importer.scan(path)
        except Exception:
            info = None
        if info and info.get("type") == "instance":
            return {
                "path": path, "type": "instance", "name": os.path.basename(path.rstrip("\\/")) or path,
                "mcVersion": info.get("mcVersion"), "loader": None, "loaderVersion": None,
                "versions": [], "versionCount": 0,
                "mods": info.get("mods") or 0, "saves": info.get("saves") or 0,
                "resourcepacks": info.get("resourcepacks") or 0,
                "shaderpacks": info.get("shaderpacks") or 0,
                "mtime": int(os.path.getmtime(path)),
            }
    return None


def _common_locations():
    """官方启动器 / 常见启动器的默认位置（这些目录在遍历时会被跳过，单独补一下）"""
    out = []
    try:
        home = os.path.expanduser("~")
        appdata = os.environ.get("APPDATA") or os.path.join(home, "AppData", "Roaming")
        local = os.environ.get("LOCALAPPDATA") or os.path.join(home, "AppData", "Local")
        out += [os.path.join(appdata, ".minecraft"), os.path.join(home, ".minecraft"),
                os.path.join(local, "Packages")]
        # UWP / 基岩版路径顺带看一眼（没装也不影响）
        for base in (local,):
            pk = os.path.join(base, "Packages")
            if os.path.isdir(pk):
                try:
                    for d in os.listdir(pk)[:200]:
                        if "minecraft" in d.lower():
                            out.append(os.path.join(pk, d))
                except Exception:
                    pass
    except Exception:
        pass
    return [p for p in out if os.path.isdir(p)]


def scan_all(task=None, max_depth=5, time_limit=300, with_size=True):
    """扫描所有固定磁盘。返回 (结果列表, 统计信息)"""
    t0 = time.time()
    seen = set()
    found = []
    # 先把默认位置收了（不进遍历队列，直接探测）
    for p in _common_locations():
        hit = _probe(p)
        if hit:
            hit["source"] = "默认位置"
            found.append(hit)
    stats = {"dirs": 0, "drives": fixed_drives(), "elapsed": 0, "truncated": False}

    def progress(msg):
        if task:
            task.progress(0, msg)

    for drive in stats["drives"]:
        if task is not None and task.cancelled():
            break
        stack = [(drive, 0)]
        while stack:
            if task is not None and task.cancelled():
                break
            if time.time() - t0 > time_limit:
                stats["truncated"] = True
                break
            path, depth = stack.pop()
            key = os.path.normcase(path)
            if key in seen:
                continue
            seen.add(key)
            try:
                with os.scandir(path) as it:
                    entries = list(it)
            except Exception:
                continue
            stats["dirs"] += 1
            if stats["dirs"] % 100 == 0:
                progress("已扫描 %d 个文件夹，找到 %d 个…" % (stats["dirs"], len(found)))

            hit = _probe(path)
            if hit:
                if with_size:
                    hit["sizeBytes"] = _dir_size(path)
                    hit["sizeText"] = human_size(hit["sizeBytes"])
                found.append(hit)
                progress("已扫描 %d 个文件夹，找到 %d 个…" % (stats["dirs"], len(found)))
                continue        # 命中就不再往里钻

            if depth >= max_depth:
                continue
            for e in entries:
                try:
                    if not e.is_dir(follow_symlinks=False):
                        continue
                except Exception:
                    continue
                low = e.name.lower()
                if low in SKIP_DIRS or low in NOT_ROOT_NAMES:
                    continue
                if e.name.startswith("$") or e.name.startswith("."):
                    # 隐藏目录里只有 .minecraft 值得看
                    if low not in MC_DIR_NAMES:
                        continue
                stack.append((e.path, depth + 1))

    # 去掉互相包含的重复项（父目录已经是游戏根目录时，里面的 mods 不算）
    found.sort(key=lambda x: (len(x["path"]), x["type"] != "game"))
    uniq = []
    for it in found:
        p = os.path.normcase(it["path"]) + os.sep
        if any(os.path.normcase(u["path"]) + os.sep in p and u["type"] == "game" for u in uniq):
            continue
        uniq.append(it)
    uniq.sort(key=lambda x: (x["type"] != "game", -x["mtime"]))
    stats["elapsed"] = round(time.time() - t0, 1)
    stats["found"] = len(uniq)
    return uniq, stats
