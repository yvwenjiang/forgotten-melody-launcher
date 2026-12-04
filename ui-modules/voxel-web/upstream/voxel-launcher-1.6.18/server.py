# -*- coding: utf-8 -*-
"""Voxel Launcher 本地服务：REST API + 静态前端"""
import os
import sys
import io
import re
import json
import time
import socket
import shutil
import threading
import traceback
import subprocess
import atexit
import tempfile
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

BASE = os.path.dirname(os.path.abspath(__file__))
if getattr(sys, "frozen", False):
    BASE = getattr(sys, "_MEIPASS", BASE)
sys.path.insert(0, BASE)

_T0 = time.time()


def _startup_mark(tag):
    """启动耗时诊断：只在 YSXM_STARTUP_LOG 指定文件时写，正常启动零开销"""
    p = os.environ.get("YSXM_STARTUP_LOG")
    if not p:
        return
    try:
        with open(p, "a", encoding="utf-8") as f:
            f.write("%.3f %.3f %s\n" % (time.time(), time.time() - _T0, tag))
    except Exception:
        pass


_startup_mark("module_start")


def _set_process_dpi_awareness():
    """进程级 DPI 感知：否则高 DPI 屏上 Windows 会把整个窗口位图放大 1.5x，字体发糊。"""
    try:
        import ctypes
        u = ctypes.windll.user32
        # Windows 10 1703+：PER_MONITOR_AWARE_V2
        if hasattr(u, "SetProcessDpiAwarenessContext"):
            u.SetProcessDpiAwarenessContext.argtypes = [ctypes.c_void_p]
            u.SetProcessDpiAwarenessContext.restype = ctypes.c_bool
            u.SetProcessDpiAwarenessContext(ctypes.c_void_p(-4))
        else:
            ctypes.windll.shcore.SetProcessDpiAwareness(2)
    except Exception:
        pass


_set_process_dpi_awareness()


def _lan_ip():
    """取本机在局域网里的 IP；UDP connect 不会真的发包，断网也有兜底。"""
    s = None
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.connect(("223.5.5.5", 80))
        return s.getsockname()[0]
    except Exception:
        try:
            return socket.gethostbyname(socket.gethostname())
        except Exception:
            return ""
    finally:
        if s:
            try:
                s.close()
            except Exception:
                pass


def _preload_webview():
    """webview / .NET 首次导入要 150–300ms，放后台和 core 模块导入重叠"""
    try:
        import webview  # noqa
    except Exception:
        pass


if os.environ.get("YSXM_NO_UI") != "1":
    threading.Thread(target=_preload_webview, name="webview-preload", daemon=True).start()

from core import net, mojang, java as java_mod, auth, sources, loader as loader_mod, modpack, util  # noqa
from core import launch as launch_mod, translate, crash, importer, dialog, trans, mcmod, updates as updates_mod
from core import scanner, modinfo, pack_export
from core.config import Config                    # noqa
from core.tasks import TASKS                      # noqa
from core.util import (GAME_ROOT, INSTANCE_ROOT, LOG_DIR, BASE_DIR, ensure_dir, IS_WIN,
                       total_memory_mb, auto_memory, open_folder, read_json, write_json, human_size)

_startup_mark("core_imports_done")

if getattr(sys, "frozen", False) and os.path.isdir(os.path.join(BASE_DIR, "app", "web")):
    WEB = os.path.join(BASE_DIR, "app", "web")   # 打包版优先用外部界面目录，方便更新
else:
    WEB = os.path.join(BASE, "web")
VERSION = "1.6.18"
APP_NAME = "Voxel Launcher"


def init_data_dir():
    """应用自定义数据目录（游戏 / 实例 / Java / 配置都在这）；首次运行让用户选一次"""
    # 1) 以前选过：直接用
    try:
        ptr = util.read_data_ptr()
        if ptr and os.path.isdir(ptr):
            util.apply_data_dir(ptr, write_ptr=False)
            return ptr
        if ptr:
            # 目录没了（盘拔了 / 被删了）：回退到程序所在目录，别开天窗
            try:
                os.makedirs(ptr, exist_ok=True)
                util.apply_data_dir(ptr, write_ptr=False)
                return ptr
            except Exception:
                pass
    except Exception:
        pass

    # 2) 首次运行（这台机器上还没生成过配置）：弹一次选择框
    fresh = (not os.path.isfile(util.CONFIG_FILE)) and (not os.path.isfile(util.DATA_PTR_FILE))
    if not fresh or os.environ.get("YSXM_NO_UI") == "1" or os.environ.get("YSXM_NO_FIRST_RUN") == "1":
        return util.BASE_DIR
    if not dialog.available():
        return util.BASE_DIR
    try:
        suggest = util.default_data_dir()
        picked = dialog.pick_folder(
            "选择「%s」的安装位置\n游戏本体、模组、Java 都会装到你选的这个文件夹里（取消则装在程序旁边：%s）"
            % (APP_NAME, util.BASE_DIR))
        if picked:
            util.apply_data_dir(picked, write_ptr=True)
            return picked
        # 取消了：记下「就用程序旁边」，下次不再问
        try:
            util.write_data_ptr(util.BASE_DIR)
        except Exception:
            pass
    except Exception:
        pass
    return util.BASE_DIR


init_data_dir()

CFG = Config()
sources.set_cf_api_key(CFG.settings.get("cfApiKey", ""))


def sync_workers():
    try:
        n = max(8, min(128, int(CFG.settings.get("concurrentDownloads") or 24)))
    except Exception:
        n = 24
    mojang.WORKERS = n
    net.set_concurrency(n)      # 整合包 / 模组下载也跟着这个设置走


sync_workers()

MIME = {
    ".html": "text/html; charset=utf-8",
    ".css": "text/css; charset=utf-8",
    ".js": "application/javascript; charset=utf-8",
    ".json": "application/json; charset=utf-8",
    ".png": "image/png", ".jpg": "image/jpeg", ".svg": "image/svg+xml",
    ".ico": "image/x-icon", ".woff2": "font/woff2",
}

# 搜索结果短缓存：翻页回来 / 改排序再切回来 / 重复搜同一个词都不必再打一遍网络
_SEARCH_CACHE = {}
_SEARCH_TTL = 300   # 搜索结果缓存 5 分钟；模组列表变化慢，减少重复联网
_SEARCH_MAX = 48


def _mask_acc(a):
    if not a:
        return None
    out = dict(a)
    out.pop("accessToken", None)
    out.pop("refreshToken", None)
    out.pop("msToken", None)
    return out


def _skin_dir():
    return os.path.join(util.BASE_DIR, "skins")


def _skin_file(acc):
    """账号本地皮肤在磁盘上的位置（可能已被删掉）"""
    fn = (acc or {}).get("skinFile")
    if not fn:
        return None
    p = os.path.join(_skin_dir(), os.path.basename(str(fn)))
    return p if os.path.isfile(p) else None


def _bg_dir():
    return os.path.join(util.BASE_DIR, "背景")


def _bg_file():
    """自定义背景图在磁盘上的位置（可能不存在）"""
    d = _bg_dir()
    if not os.path.isdir(d):
        return None
    for n in os.listdir(d):
        if n.startswith("bg_custom"):
            p = os.path.join(d, n)
            if os.path.isfile(p):
                return p
    return None


def _png_size(path):
    """读 PNG 的 IHDR 拿宽高（前端画 3D 头要按皮肤实际布局换算）"""
    try:
        with open(path, "rb") as f:
            head = f.read(33)
        if len(head) >= 24 and head[:8] == b"\x89PNG\r\n\x1a\n" and head[12:16] == b"IHDR":
            import struct
            w, h = struct.unpack(">II", head[16:24])
            return int(w), int(h)
    except Exception:
        pass
    return None, None


def set_account_skin(body):
    """导入本地皮肤：把图片复制到数据目录，账号头像就用它"""
    acc = CFG.get_account((body or {}).get("accountId"))
    if not acc:
        return {"ok": False, "error": "没有找到这个账号"}
    if (body or {}).get("clear"):
        old = _skin_file(acc)
        if old:
            try:
                os.remove(old)
            except Exception:
                pass
        acc.pop("skinFile", None)
        acc["skinLocal"] = False
        acc["skin"] = acc.get("skinOnline") or None
        CFG.update_account(acc)
        return {"ok": True, "data": {"account": _mask_acc(acc)}}

    path = ((body or {}).get("path") or "").strip().strip('"')
    if not path:
        if not dialog.available():
            return {"ok": False, "error": "当前系统不支持原生选择框"}
        path = dialog.pick_file("选择一张 Minecraft 皮肤图片（64×64 的 PNG）", dialog.IMAGE_FILTER)
        if not path:
            return {"ok": True, "data": {"cancelled": True}}
    if not os.path.isfile(path):
        return {"ok": False, "error": "文件不存在：" + path}
    ext = os.path.splitext(path)[1].lower()
    if ext not in (".png", ".jpg", ".jpeg"):
        return {"ok": False, "error": "请选择 PNG 图片（Minecraft 皮肤就是 64×64 的 png）"}
    try:
        if os.path.getsize(path) > 8 * 1024 * 1024:
            return {"ok": False, "error": "这张图太大了，正常皮肤只有几十 KB"}
    except Exception:
        pass
    sd = _skin_dir()
    ensure_dir(sd)
    fname = util.safe_name(str(acc.get("id") or "account"), "account")
    dest = os.path.join(sd, fname + ext)
    try:
        shutil.copyfile(path, dest)
    except Exception as e:
        return {"ok": False, "error": "复制皮肤失败：" + str(e)}
    # 记住在线皮肤，之后「移除本地皮肤」能还原
    if acc.get("skin") and not acc.get("skinLocal"):
        acc["skinOnline"] = acc.get("skin")
    acc["skinFile"] = os.path.basename(dest)
    acc["skinLocal"] = True
    w, h = _png_size(dest)
    if w and h:
        acc["skinW"], acc["skinH"] = w, h
    acc["skin"] = "/api/skin/%s?t=%d" % (urllib.parse.quote(str(acc.get("id") or "")), int(time.time()))
    CFG.update_account(acc)
    return {"ok": True, "data": {"account": _mask_acc(acc)}}


def _learn_zh_names(names):
    """后台慢慢查 MC百科补中文名，查到就落盘；绝不阻塞 /api/names_zh 的响应。

    以前把联网查询塞进批量接口里，一批里只要有一个词库外的名字（几十秒超时），
    连本来能秒回的「Mouse Tweaks → 鼠标手势」也要跟着等，界面上就一直显示英文。
    """
    def work(n):
        try:
            zh = mcmod.zh_name(n, timeout=8)
            if zh and zh.strip().lower() != n.strip().lower():
                modinfo.remember_zh(n, zh.strip(), keys=[n.replace(" ", "")])
        except Exception:
            pass
    try:
        from concurrent.futures import ThreadPoolExecutor
        with ThreadPoolExecutor(max_workers=2) as ex:
            list(ex.map(work, names))
    except Exception:
        pass


def _log_candidates(inst):
    """列出该实例允许读取的日志 / 崩溃报告。

    /api/game_log 与 /api/crash 共用同一份白名单：path 来自 URL，本地服务没有
    鉴权，不校验会变成「任意文件读取」。
    """
    files = []
    if inst:
        gd = util.effective_game_dir(inst.get("gameDir") or "",
                                     inst.get("versionId") or inst.get("mcVersion") or "")
        for nm in ("logs/latest.log", "logs/debug.log"):
            fp = os.path.join(gd, nm.replace("/", os.sep))
            if os.path.isfile(fp):
                files.append(fp)
        crdir = os.path.join(gd, "crash-reports")
        if os.path.isdir(crdir):
            try:
                for f in os.listdir(crdir):
                    fp = os.path.join(crdir, f)
                    if os.path.isfile(fp):
                        files.append(fp)
            except Exception:
                pass
    try:
        vid = (inst.get("versionId") or inst.get("mcVersion") or "") if inst else ""
        prefix = ("game-%s-" % vid) if vid else "game-"
        for f in os.listdir(LOG_DIR):
            if f.startswith(prefix) and f.endswith(".log"):
                files.append(os.path.join(LOG_DIR, f))
    except Exception:
        pass
    return [f for f in files if os.path.isfile(f)]


def _favorites_payload():
    out = []
    for f in CFG.favorites:
        d = dict(f)
        try:
            d["iconLocal"] = modinfo.cached_icon(d, allow_legacy=True)
            d["iconLegacy"] = modinfo.icon_cache_state(d) == "legacy"
        except Exception:
            d["iconLocal"] = ""
            d["iconLegacy"] = False
        out.append(d)
    return out


def state_payload():
    total, free = total_memory_mb()
    # 老版本导入的皮肤没记尺寸，这里补一次（前端画 3D 头要知道 64×64 / 64×32 / 128×128）
    for _a in CFG.accounts:
        if _a.get("skinLocal") and not _a.get("skinH"):
            _p = _skin_file(_a)
            if _p:
                _w, _h = _png_size(_p)
                if _w and _h:
                    _a["skinW"], _a["skinH"] = _w, _h
    acc = CFG.get_account()
    return {
        "app": {"name": APP_NAME, "version": VERSION, "gameRoot": util.GAME_ROOT,
                "instanceRoot": util.INSTANCE_ROOT, "baseDir": util.BASE_DIR,
                "anchorDir": util.ANCHOR_DIR, "logDir": util.LOG_DIR,
                "defaultDataDir": util.default_data_dir(),
                "canPickFolder": dialog.available(), "build": BUILD_ID},
        "settings": CFG.settings,
        "accounts": [_mask_acc(a) for a in CFG.accounts],
        "currentAccount": _mask_acc(acc),
        "instances": CFG.instances,
        # 收藏里的远程图标一旦缓存到本地就补上 iconLocal，前端优先用它，
        # 这样断网时收藏也不会裂图（越用越全）
        "favorites": _favorites_payload(),
        "running": launch_mod.running_info(),
        "memory": {"total": total, "free": free, "auto": auto_memory(total)},
        "tasks": TASKS.active(),
        "java": java_mod.scan_java(),
    }


def _install_world_zip(src, name, inst):
    """存档 zip 解压到实例 saves/<名字>/；常见的一层同名外壳目录会自动剥掉"""
    import zipfile
    from core.util import safe_name
    target = sources.target_dir(inst["gameDir"], "save", inst.get("versionId"))
    base = safe_name(os.path.splitext(name)[0], "新存档")
    dest = os.path.join(target, base)
    i = 1
    while os.path.exists(dest):
        dest = os.path.join(target, "%s_%d" % (base, i))
        i += 1
    ensure_dir(dest)
    with zipfile.ZipFile(src) as z:
        infos = [it for it in z.infolist() if not it.is_dir()]
        norm = [it.filename.replace("\\", "/") for it in infos]
        tops = {n.split("/")[0] for n in norm if "/" in n}
        strip = (next(iter(tops)) + "/") if len(tops) == 1 and all("/" in n for n in norm) else ""
        for info, rel0 in zip(infos, norm):
            rel = rel0[len(strip):] if strip and rel0.startswith(strip) else rel0
            parts = [x for x in rel.split("/") if x]
            if not parts or ".." in parts or rel0.startswith("/"):
                continue
            out = os.path.join(dest, *parts)
            ensure_dir(os.path.dirname(out))
            with z.open(info) as fsrc, open(out, "wb") as fdst:
                shutil.copyfileobj(fsrc, fdst)
    return target, dest


def _allowed_resource_dirs(inst_id=None, include_save=True):
    """各实例真正会用到的资源目录（含版本隔离布局），供文件改名/删除类接口做白名单。

    本地 HTTP 服务无鉴权，任何接受 path 的写操作都必须先过这道门禁，
    否则「修好一个接口、漏掉另一个」的情况会反复出现（mod/delete 修过，
    mod/toggle 与 save/delete 又漏了）。
    """
    cand = list(CFG.instances or []) + [current_instance()]
    if inst_id:
        cand.append(CFG.get_instance(inst_id))
    kinds = ("mod", "resourcepack", "shader", "datapack", "plugin")
    if include_save:
        kinds += ("save",)
    out = []
    for _i in cand:
        if not _i:
            continue
        _gd = _i.get("gameDir") or ""
        _vid = _i.get("versionId") or _i.get("mcVersion") or ""
        if not _gd:
            continue
        for _k in kinds:
            for _d in sources._inst_dirs(_gd, _k, _vid):
                _ad = os.path.normcase(os.path.abspath(_d))
                if _ad not in out:
                    out.append(_ad)
    return out


def _path_under(p, dirs):
    """p 是否位于 dirs 中某个目录之下（不含目录自身）"""
    ap = os.path.normcase(os.path.abspath(p))
    return any(ap.startswith(d + os.sep) for d in dirs)


def _open_file_roots():
    """允许「用默认程序打开」的目录：日志、实例目录、启动器数据目录。

    崩溃报告和游戏日志都是文件，而 open_folder 只接受目录 —— 以前这两个
    按钮点了没反应就是这个原因。这里放行文本类文件，但目录必须先过白名单。
    """
    roots = [LOG_DIR, util.BASE_DIR, util.GAME_ROOT]
    for inst in CFG.instances or []:
        gd = inst.get("gameDir")
        if not gd:
            continue
        roots.append(gd)
        roots.append(util.effective_game_dir(gd, inst.get("versionId")))
    out = []
    for r in roots:
        if not r:
            continue
        ra = os.path.normcase(os.path.abspath(r))
        if ra not in out:
            out.append(ra)
    return out


def current_instance():
    """最近实例（当前实例）：手动指定的 > 最近玩过的 > 最近创建的"""
    inst = CFG.settings.get("lastInstance")
    inst = CFG.get_instance(inst) if inst else None
    if inst:
        return inst
    lst = list(CFG.instances or [])
    if not lst:
        return None
    played = [i for i in lst if i.get("lastPlayed")]
    if played:
        return max(played, key=lambda x: x.get("lastPlayed") or 0)
    return max(lst, key=lambda x: x.get("createdAt") or 0)


def resolve_instance(body):
    iid = body.get("instanceId")
    inst = CFG.get_instance(iid) if iid else None
    if not inst:
        inst = current_instance()
    if not inst and CFG.instances:
        inst = CFG.instances[0]
    return inst


# ---------------- 业务动作 ----------------

def act_install(body, task):
    mc = body.get("mcVersion")
    ld = body.get("loader") or "vanilla"
    ldver = body.get("loaderVersion")
    name = body.get("name") or ("%s %s" % (mc, ("-" + ld) if ld != "vanilla" else ""))
    if not mc:
        raise ValueError("请选择游戏版本")
    gd = (body.get("gameDir") or "").strip()
    if gd:
        gd = os.path.abspath(gd)
        for x in CFG.instances:
            if os.path.normcase(x.get("gameDir") or "") == os.path.normcase(gd):
                raise ValueError("这个目录已经被实例「%s」占用了，换一个" % x.get("name"))
    inst = CFG.create_instance(name, mc, ld, ldver, game_dir=gd or None)
    CFG.settings["lastInstance"] = inst["id"]
    CFG.save()
    task.log("创建实例：%s" % inst["name"])
    task.progress(1, "准备安装")
    need = java_mod.required_major(mc)
    jpath = body.get("javaPath")
    if not jpath:
        j, _ = java_mod.pick_for_instance(inst, None)
        if j:
            jpath = j
        else:
            task.log("本机没有 Java %s，正在自动下载…" % need)
            jpath = java_mod.download_runtime(need, task)
    # 版本要求的 Java 和手边这个不一致（比如 1.21.1 要 21，本机只有 25 或 21 是坏的）：
    # 官方运行时最稳，安装器和游戏都用它，避免"装得上玩不了 / 装都装不上"
    if not body.get("javaPath") and jpath:
        jinfo = java_mod.probe_java(jpath, verify=True)
        if not jinfo or jinfo.get("major") != need:
            try:
                task.log("目标版本需要 Java %s，当前用的是 %s，自动下载官方 Java %s…"
                         % (need, (jinfo or {}).get("major") or "未知", need))
                jpath = java_mod.download_runtime(need, task)
            except Exception as e:
                task.log("官方 Java 下载失败（%s），继续用现有 Java 尝试安装" % e)
    vid = loader_mod.install(mc, ld, ldver, jpath, task)
    CFG.update_instance(inst["id"], {"versionId": vid, "javaPath": jpath})
    task.progress(100, "安装完成")
    return {"instanceId": inst["id"], "versionId": vid, "name": inst["name"]}


def act_repair(body, task):
    inst = CFG.get_instance(body.get("instanceId"))
    if not inst:
        raise ValueError("实例不存在")
    vid = inst.get("versionId") or inst.get("mcVersion")
    task.log("校验并补全 %s 的文件…" % vid)
    mojang.install(vid, task, include_assets=True, include_client=False)
    return {"ok": True}


def _refresh_capped(acc, cap=6):
    """刷新正版令牌，但最多等 cap 秒，避免断网时启动卡住"""
    box = {}

    def work():
        try:
            box["acc"] = auth.ms_refresh(acc)
        except Exception as e:
            box["err"] = e

    th = threading.Thread(target=work, daemon=True)
    th.start()
    th.join(cap)
    if th.is_alive():
        raise TimeoutError("网络无响应（超过 %d 秒）" % cap)
    if "err" in box:
        raise box["err"]
    return box["acc"]


def act_launch(body, task):
    inst = CFG.get_instance(body.get("instanceId"))
    if not inst:
        raise ValueError("实例不存在，请先创建一个")
    if launch_mod.is_running(inst["id"]):
        raise RuntimeError("该实例已经在运行中")
    vid = inst.get("versionId") or inst.get("mcVersion")
    task.log("启动实例：%s (%s)" % (inst["name"], vid))
    task.progress(2, "检查游戏文件")

    qp = body.get("quickPlay") if isinstance(body, dict) else None
    if qp and not launch_mod.supports_quick_play(inst.get("mcVersion")):
        task.log("当前版本 %s 不支持 Quick Play（需要 1.20+），已按普通方式启动"
                 % inst.get("mcVersion"))
        qp = None
    elif isinstance(qp, dict):
        task.log("Quick Play：直接进入 %s" % (qp.get("target") or "最近游玩的世界"))

    if not os.path.isfile(os.path.join(mojang.VERSIONS_DIR, vid, vid + ".json")):
        task.log("版本文件缺失，开始安装…")
        try:
            j0 = inst.get("javaPath") or (java_mod.pick_for_instance(inst)[0])
            if not j0:
                j0 = java_mod.download_runtime(java_mod.required_major(inst.get("mcVersion")), task)
            loader_mod.install(inst.get("mcVersion"), inst.get("loader") or "vanilla",
                               inst.get("loaderVersion"), j0, task)
        except Exception as e:
            if net.is_network_error(e):
                raise RuntimeError("这个实例的游戏文件还没装完整，补全需要联网，但当前网络不可用。\n"
                                   "请连上网络后重试（已下好的文件会保留，不会白下）。")
            raise
    elif not os.path.isdir(os.path.join(mojang.VERSIONS_DIR, vid, "natives")) or \
            not os.path.isfile(mojang.resolve_client_jar(vid)):
        task.log("补全缺失的核心文件…")
        try:
            mojang.install(vid, task, include_assets=True, include_client=False)
        except Exception as e:
            if net.is_network_error(e):
                raise RuntimeError("游戏核心文件不完整，补全需要联网，但当前网络不可用。\n"
                                   "请连上网络后重试。")
            raise

    meta = mojang.load_meta(vid)
    task.progress(20, "分析 Java 环境")
    need = java_mod.required_major(inst.get("mcVersion"), meta)
    mode = body.get("javaMode") or "auto"
    jpath = body.get("javaPath")
    jinfo = None

    if jpath and os.path.isfile(jpath):
        jinfo = java_mod.probe_java(jpath)
        task.log("使用手动指定的 Java：%s" % jpath)
    elif mode == "force":
        jpath, jinfo = java_mod.pick_for_instance(inst, meta)
        if jpath:
            task.log("按你的选择强制使用 Java %s（版本要求 %s，可能不稳定）" %
                     (jinfo.get("version") if jinfo else "?", need))
    elif mode == "download":
        task.log("按你的选择下载 Java %s 运行时…" % need)
        jpath = java_mod.download_runtime(need, task)
        jinfo = java_mod.probe_java(jpath)
        CFG.update_instance(inst["id"], {"javaPath": jpath})
    else:
        jpath, jinfo = java_mod.pick_for_instance(inst, meta)
        if not (jpath and jinfo and java_mod.is_compatible(jinfo.get("major"), need)):
            if jpath:
                task.log("当前 Java %s 不满足要求（需要 Java %s），自动下载中…" %
                         (jinfo.get("major") if jinfo else "?", need))
            else:
                task.log("本机未检测到可用 Java，自动下载 Java %s…" % need)
            jpath = java_mod.download_runtime(need, task)
            jinfo = java_mod.probe_java(jpath)
            CFG.update_instance(inst["id"], {"javaPath": jpath})

    if not jpath:
        raise RuntimeError("找不到可用的 Java，请到「Java 环境」页面下载")
    if jinfo and not java_mod.is_compatible(jinfo.get("major"), need):
        task.log("警告：Java %s 与目标版本要求的 Java %s 不一致，可能出现崩溃" %
                 (jinfo.get("major"), need))
    task.log("版本要求 Java %s，实际使用 Java %s (%s)" %
             (need, jinfo.get("version") if jinfo else "?", jpath))

    acc = CFG.get_account(body.get("accountId"))
    if not acc:
        # 以前这里会偷偷塞一个叫 "Player" 的离线账号 —— 所有没设置 ID 的人
        # 都顶着同一个名字，联机直接重名打群架。现在必须先设置。
        raise RuntimeError(
            "还没设置游戏 ID，不能启动。\n"
            "请到「账号」页面：用微软账号登录，或者填一个离线玩家名再启动。\n"
            "（离线模式下同局域网联机，每个人都要用不一样的名字）")
    if not (acc.get("name") or "").strip():
        raise RuntimeError("当前账号没有游戏 ID，请到「账号」页面设置后再启动。")
    if acc.get("type") == "microsoft":
        exp = acc.get("expiresAt") or 0
        if exp and exp - 300 < time.time():
            task.log("正版令牌即将过期，正在刷新…")
            try:
                new = _refresh_capped(acc)
                CFG.update_account(new)
                acc = new
                task.log("令牌刷新成功")
            except Exception as e:
                task.log("刷新失败：%s（继续使用旧令牌尝试启动）" % e)

    # 启动前设置游戏语言（用户可在设置页关闭）。普通启动和「进入世界」共用这条路径。
    # 必须用 effective_game_dir：PCL2 版本隔离实例的 options.txt 在 versions/<id>/ 下。
    try:
        _lr = util.ensure_game_lang(
            util.effective_game_dir(inst["gameDir"], vid),
            inst.get("mcVersion") or vid,
            CFG.settings.get("autoGameLang") is not False)
        if _lr.get("changed"):
            task.log("已把游戏语言设为简体中文（lang:%s）；只改 options.txt 的一行，"
                     "之后你在游戏里改语言不会被覆盖" % _lr.get("lang"))
        elif _lr.get("reason"):
            task.log("游戏语言未改动：%s" % _lr["reason"])
    except Exception as e:
        task.log("写入游戏语言失败（忽略，不影响启动）：%s" % e)

    task.progress(35, "构建启动参数")
    proc, log_path, ctx = launch_mod.start_game(inst, acc, CFG.settings, jpath, meta,
                                                quick_play=qp)
    CFG.update_instance(inst["id"], {"lastPlayed": int(time.time())})
    CFG.settings["lastInstance"] = inst["id"]
    CFG.save()
    task.log("游戏进程已启动 (PID %s)" % proc.pid)
    task.log("库目录：%s" % ctx.get("library_directory", ""))
    task.log("内存分配：%s MB" % ctx["_mem"])
    task.progress(100, "游戏已启动")
    return {"pid": proc.pid, "log": log_path, "instanceId": inst["id"]}


def act_java_download(body, task):
    major = int(body.get("major") or 17)
    task.log("开始下载 Java %s 运行时（Mojang 官方）" % major)
    exe = java_mod.download_runtime(major, task)
    return {"path": exe, "java": java_mod.probe_java(exe)}


def act_download_resource(body, task):
    inst = resolve_instance(body)
    kind = body.get("kind") or "mod"
    url = body.get("url")
    fname = body.get("fileName") or "download.bin"
    if not url:
        raise ValueError("缺少下载地址")
    custom = (body.get("dir") or "").strip()
    if custom:
        target = os.path.abspath(custom)
    elif inst:
        target = sources.target_dir(inst["gameDir"], kind, inst.get("versionId"))
    else:
        raise ValueError("请先创建一个实例，或者指定要保存到的文件夹")
    ensure_dir(target)
    task.log("保存到：%s" % target)
    dest = os.path.join(target, fname)
    if os.path.isfile(dest):
        base, ext = os.path.splitext(fname)
        dest = os.path.join(target, "%s_%d%s" % (base, int(time.time()) % 10000, ext))
    task.log("下载 %s" % fname)
    last = [0]

    def prog(d, t):
        last[0] += d
        if t:
            task.progress(min(98, last[0] * 100.0 / t), "下载中 %s / %s" % (human_size(last[0]), human_size(t)))
        else:
            task.progress(50, "下载中 %s" % human_size(last[0]))
    net.download(url, dest, progress=prog, use_mirror="official", retries=3, timeout=90)
    task.log("已保存到 %s" % dest)
    return {"path": dest, "dir": target, "kind": kind,
            "instanceId": inst["id"] if inst else None}


def act_download_many(body, task):
    """一次下完「本体 + 选中的前置」。

    单个文件失败不中断后面的下载，并在日志里点名，方便用户之后单独补下。
    """
    from core.util import safe_name
    items = [x for x in (body.get("items") or [])
             if isinstance(x, dict) and x.get("url") and x.get("fileName")]
    if not items:
        raise ValueError("没有有效的下载地址")
    inst = resolve_instance(body)
    kind = body.get("kind") or "mod"
    custom = (body.get("dir") or "").strip()
    if custom:
        target = os.path.abspath(custom)
    elif inst:
        target = sources.target_dir(inst["gameDir"], kind, inst.get("versionId"))
    else:
        raise ValueError("请先创建一个实例，或者指定要保存到的文件夹")
    ensure_dir(target)
    n = len(items)
    task.log("保存到：%s（共 %d 个文件）" % (target, n))
    done, failed, paths = 0, [], []
    for i, it in enumerate(items):
        fname = safe_name(str(it.get("fileName") or "download.bin"), fallback="download.bin")
        dest = os.path.join(target, fname)
        if os.path.isfile(dest):
            base, ext = os.path.splitext(fname)
            dest = os.path.join(target, "%s_%d%s" % (base, int(time.time()) % 10000, ext))
        task.log("[%d/%d] 下载 %s" % (i + 1, n, fname))
        task.progress(int(i * 100.0 / n), "下载中 %d/%d" % (i + 1, n))
        try:
            net.download(it["url"], dest, use_mirror="official", retries=3, timeout=90)
            done += 1
            paths.append(dest)
        except Exception as e:
            task.log("失败：%s（%s）—— 稍后可以单独重新下载" % (fname, e))
            failed.append({"fileName": fname, "error": str(e)})
            if os.path.isfile(dest):
                try:
                    os.remove(dest)
                except Exception:
                    pass
    task.progress(100, "完成：成功 %d / %d" % (done, n))
    if failed:
        task.log("有 %d 个文件没下成，可在详情页单独补下" % len(failed))
    return {"dir": target, "ok": done, "failed": failed, "paths": paths,
            "kind": kind, "instanceId": inst["id"] if inst else None}


def act_scan_games(body, task):
    """扫描本机所有磁盘，找出以前装过的 Minecraft（老启动器 / 整合包）"""
    task.log("开始扫描本机磁盘（C/D/E/F…）")
    task.progress(0, "准备扫描")
    items, stats = scanner.scan_all(task,
                                    max_depth=int(body.get("depth") or 5),
                                    time_limit=int(body.get("timeout") or 300),
                                    with_size=bool(body.get("size", True)))
    # 当前启动器自己的 .minecraft 不用列出来（本来就在用）
    try:
        gameroot = os.path.normcase(os.path.abspath(util.GAME_ROOT))
        items = [x for x in items if os.path.normcase(os.path.abspath(x["path"])) != gameroot]
    except Exception:
        pass
    dirs = {os.path.normcase(i.get("gameDir") or "") for i in CFG.instances}
    pairs = {(os.path.normcase(i.get("gameDir") or ""), i.get("versionId")) for i in CFG.instances}
    for it in items:
        it["imported"] = os.path.normcase(it["path"]) in dirs
        # 逐个版本标记是否已导入（同一个 .minecraft 里的不同版本可以分别导入）
        for v in it.get("versions") or []:
            v["imported"] = (os.path.normcase(it["path"]), v.get("id")) in pairs
    task.log("扫描了 %d 个文件夹，用时 %s 秒" % (stats.get("dirs"), stats.get("elapsed")))
    task.log("找到 %d 个可导入的游戏目录" % len(items))
    for it in items[:10]:
        task.log("  · %s（%s %s）" % (it["path"], it.get("mcVersion") or "未知版本",
                                      it.get("loader") or ""))
    return {"items": items, "stats": stats}


class _SubProgress:
    """批量导入时把单个子任务的进度映射到整体进度条上"""

    def __init__(self, task, idx, total):
        self.task = task
        self.idx = idx
        self.total = total

    def log(self, msg):
        self.task.log("  " + str(msg))

    def progress(self, pct, msg=None):
        try:
            base = self.idx * 100.0 / max(1, self.total)
            span = 100.0 / max(1, self.total)
            self.task.progress(base + max(0.0, min(100.0, float(pct or 0))) * span / 100.0, msg)
        except Exception:
            pass

    def cancelled(self):
        try:
            return self.task.cancelled()
        except Exception:
            return False


def act_import_versions(body, task):
    """一键导入多个版本（扫描结果里的「全部导入」）"""
    items = body.get("items") or []
    if not items:
        raise ValueError("没有要导入的版本")
    total = len(items)
    task.log("共 %d 个版本要导入" % total)
    ok, failed = [], []
    for i, it in enumerate(items):
        if task.cancelled():
            task.log("已取消")
            break
        path = (it.get("path") or "").strip()
        vid = (it.get("versionId") or "").strip()
        nm = (it.get("name") or vid or "").strip()
        task.log("【%d/%d】%s" % (i + 1, total, nm or path))
        sub = _SubProgress(task, i, total)
        try:
            r = importer.import_folder(CFG, path, sub, nm or None, None, None, None,
                                       version_id=vid or None)
            ok.append({"name": r.get("name"), "instanceId": r.get("instanceId"),
                       "path": path, "versionId": vid})
        except Exception as e:
            failed.append({"name": nm, "path": path, "error": str(e)[:300]})
            task.log("  跳过/失败：%s" % e)
    task.progress(100, "批量导入完成")
    task.log("完成：成功 %d 个，失败 %d 个" % (len(ok), len(failed)))
    return {"imported": len(ok), "failed": failed, "instances": ok}


def act_install_pack(body, task):
    src = body.get("source") or "modrinth"
    gd = (body.get("gameDir") or "").strip() or None
    if gd:
        gd = os.path.abspath(gd)
    if src == "curseforge":
        return modpack.install_curseforge_pack(CFG, body.get("projectId"), body.get("fileId"),
                                               task, body.get("name"), game_dir=gd)
    return modpack.install_modrinth_pack(CFG, body.get("projectId"), body.get("versionId"),
                                         task, body.get("name"), game_dir=gd)


def change_data_dir(body):
    """切换数据目录（安装位置），可选把已有数据一起搬过去"""
    path = ((body or {}).get("path") or "").strip().strip('"')
    if not path:
        return {"ok": False, "error": "请先选择一个目录"}
    try:
        path = os.path.abspath(path)
    except Exception:
        return {"ok": False, "error": "路径不合法"}
    # 本地接口无鉴权，而这里会把目录持久写进 dataPath.json（重启后仍生效）。
    # 拒绝盘符根与系统关键目录，正常「新建一个文件夹再选」的做法不受影响。
    _drive, _rest = os.path.splitdrive(path)
    if _rest in ("", "\\", "/"):
        return {"ok": False, "error": "不能把盘符根目录当数据目录，请在里面新建一个文件夹"}
    _blocked = [os.environ.get("WINDIR"), os.environ.get("ProgramFiles"),
                os.environ.get("ProgramFiles(x86)"), os.environ.get("ProgramData"),
                os.path.expanduser("~")]
    for _b in _blocked:
        if _b and os.path.normcase(path) == os.path.normcase(os.path.abspath(_b)):
            return {"ok": False, "error": "这个目录不适合放游戏数据，请换一个文件夹"}
    old = util.BASE_DIR
    if os.path.normcase(path) == os.path.normcase(old):
        return {"ok": False, "error": "这就是当前的数据目录"}
    n_old = os.path.normcase(os.path.join(old, ""))
    if os.path.normcase(path).startswith(n_old):
        return {"ok": False, "error": "不能把数据目录放到当前目录里面，请换一个"}
    try:
        running = launch_mod.running_info() or {}
        if any((v or {}).get("running") for v in running.values() if isinstance(v, dict)):
            return {"ok": False, "error": "游戏还在运行，先退出游戏再改目录"}
    except Exception:
        pass

    logs = []
    migrate = bool((body or {}).get("migrate"))
    try:
        util.apply_data_dir(path, write_ptr=True)
    except Exception as e:
        return {"ok": False, "error": str(e)}
    moved, failed = [], []
    if migrate:
        r = util.migrate_data(old, path, on_log=logs.append)
        moved, failed = r.get("moved") or [], r.get("failed") or []
        logs.append("已切换到 %s" % path)
    else:
        logs.append("目录已切换（旧数据仍留在 %s，需要的话可以手动搬）" % old)
    try:
        CFG.reload()
        ensure_dir(util.LOG_DIR)
        ensure_dir(util.GAME_ROOT)
        ensure_dir(util.INSTANCE_ROOT)
    except Exception as e:
        logs.append("初始化新目录失败：%s" % e)
    return {"ok": True, "logs": logs, "data": {
        "baseDir": util.BASE_DIR, "gameRoot": util.GAME_ROOT,
        "instanceRoot": util.INSTANCE_ROOT, "logDir": util.LOG_DIR,
        "moved": moved, "failed": failed,
    }}


# ---------------- HTTP ----------------

class Handler(BaseHTTPRequestHandler):
    server_version = "YunShenXiYueMing/" + VERSION
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):
        pass

    def _send(self, code, body, ctype="application/json; charset=utf-8", extra=None, cache=None):
        if isinstance(body, str):
            body = body.encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        # 接口数据默认不缓存；静态资源 / 图标传 cache 覆盖，避免每次重绘都重新下载
        self.send_header("Cache-Control", cache or "no-store")
        if extra:
            for k, v in extra.items():
                self.send_header(k, v)
        self.end_headers()
        try:
            self.wfile.write(body)
        except Exception:
            pass

    def _send_file(self, fp, ctype, cache="no-cache", sniff=False):
        """带 ETag 的文件响应：没变就 304，不再把几 MB 的图片/JS 重读一遍"""
        try:
            st = os.stat(fp)
        except OSError:
            self._send(404, b"", ctype)
            return
        etag = '"%x-%x"' % (int(st.st_mtime_ns), st.st_size)
        if self.headers.get("If-None-Match") == etag:
            self.send_response(304)
            self.send_header("ETag", etag)
            self.send_header("Cache-Control", cache)
            self.end_headers()
            return
        try:
            with open(fp, "rb") as f:
                data = f.read()
        except Exception:
            self._send(404, b"", ctype)
            return
        if sniff:
            ctype = modinfo.image_mime(data) or ctype
        self._send(200, data, ctype, {"ETag": etag}, cache=cache)

    def _json(self, obj, code=200):
        self._send(code, json.dumps(obj, ensure_ascii=False), "application/json; charset=utf-8")

    def _err(self, msg, code=400):
        self._json({"ok": False, "error": str(msg)}, code)

    def _body(self):
        try:
            n = int(self.headers.get("Content-Length") or 0)
            if n <= 0:
                return {}
            # 本地接口只收小 JSON；不设上限时，伪造超大 Content-Length 会让
            # read(n) 预分配等量的内存，属于可被本机任意进程触发的拒绝服务
            if n > 10 * 1024 * 1024:
                return {}
            raw = self.rfile.read(n)
            out = json.loads(raw.decode("utf-8", "replace") or "{}")
            # 畸形 body（123 / [] / null）不能流到 api_post 里当 dict 用
            return out if isinstance(out, dict) else {}
        except Exception:
            return {}

    # ---- GET ----
    def do_GET(self):
        _touch()
        try:
            parsed = urllib.parse.urlparse(self.path)
            path = parsed.path
            q = dict(urllib.parse.parse_qsl(parsed.query))
            if path.startswith("/api/"):
                return self.api_get(path[5:], q)
            return self.static(path)
        except Exception as e:
            return self._err("服务端错误: %s" % e, 500)

    def do_POST(self):
        _touch()
        try:
            parsed = urllib.parse.urlparse(self.path)
            path = parsed.path
            if path == "/api/import_pack_upload":
                return self.upload_pack()
            if path == "/api/bg_upload":
                return self.upload_bg()
            body = self._body()
            if path.startswith("/api/"):
                return self.api_post(path[5:], body)
            return self._err("未知接口", 404)
        except Exception as e:
            traceback.print_exc()
            return self._err("服务端错误: %s" % e, 500)

    def upload_pack(self):
        """接收浏览器拖入的文件（原始 body 写入磁盘）——不只是整合包，模组/材质/光影也走这里"""
        from core.util import LOG_DIR, safe_name
        try:
            fname = urllib.parse.unquote(self.headers.get("X-File-Name") or "pack.zip")
            fname = safe_name(os.path.basename(fname), "pack.zip", maxlen=120)
            try:
                total = int(self.headers.get("Content-Length") or 0)
            except Exception:
                total = 0
            # 上限 3 GB：整合包再大也不该无限写盘
            MAX_UPLOAD = 3 * 1024 * 1024 * 1024
            if total and total > MAX_UPLOAD:
                return self._json({"ok": False, "error": "文件太大了（最多 3 GB）"})
            # 空 body 时下面的 read() 会一直等到连接关闭才返回，把请求挂死；
            # 直接拒绝，别去读
            if total <= 0:
                return self._json({"ok": False, "error": "没有收到文件内容"})
            updir = os.path.join(LOG_DIR, "upload")
            ensure_dir(updir)
            # 毫秒 + 序号：一次拖多个文件时，按秒命名会互相覆盖
            base = "%d_%s" % (int(time.time() * 1000), fname)
            dest = os.path.join(updir, base)
            n = 1
            while os.path.exists(dest):
                dest = os.path.join(updir, "%d_%s" % (int(time.time() * 1000) + n, fname))
                n += 1
            got = 0
            with open(dest, "wb") as f:
                while True:
                    # 必须按「还剩多少读多少」来读：read(n) 读不满会一直等，
                    # 直接 read(1MB) 在文件不足 1MB 时会把连接卡死，前端永远收不到响应
                    want = 1024 * 1024
                    if total:
                        want = min(want, total - got)
                        if want <= 0:
                            break
                    chunk = self.rfile.read(want)
                    if not chunk:
                        break
                    f.write(chunk)
                    got += len(chunk)
                    if total and got >= total:
                        break
            if got == 0:
                return self._json({"ok": False, "error": "没有收到文件内容"})
            # 只把文件存下来，等前端预览确认后再真正导入
            return self._json({"ok": True, "data": {"path": dest, "name": fname,
                                                    "size": got,
                                                    "detect": sources.detect_file(dest, fname)}})
        except Exception as e:
            return self._json({"ok": False, "error": str(e)})

    def upload_bg(self):
        """接收前端选的自定义背景图（原始 body 写入数据目录）"""
        try:
            fname = urllib.parse.unquote(self.headers.get("X-File-Name") or "bg.png")
            ext = os.path.splitext(fname)[1].lower()
            if ext not in (".png", ".jpg", ".jpeg", ".webp", ".bmp", ".gif"):
                ext = ".png"
            try:
                total = int(self.headers.get("Content-Length") or 0)
            except Exception:
                total = 0
            if total and total > 40 * 1024 * 1024:
                return self._json({"ok": False, "error": "图片太大了（最多 40 MB）"})
            # 必须在删旧图之前拦住空 body：否则会先把用户当前背景删掉再挂死连接
            if total <= 0:
                return self._json({"ok": False, "error": "没有收到图片内容"})
            d = _bg_dir()
            ensure_dir(d)
            for old in os.listdir(d):
                if old.startswith("bg_custom"):
                    try:
                        os.remove(os.path.join(d, old))
                    except Exception:
                        pass
            dest = os.path.join(d, "bg_custom" + ext)
            got = 0
            with open(dest, "wb") as f:
                while True:
                    # 同上：按剩余字节数读，读满 1MB 的写法会在小文件上把连接卡死
                    want = 1024 * 1024
                    if total:
                        want = min(want, total - got)
                        if want <= 0:
                            break
                    chunk = self.rfile.read(want)
                    if not chunk:
                        break
                    f.write(chunk)
                    got += len(chunk)
                    if total and got >= total:
                        break
            if got == 0:
                return self._json({"ok": False, "error": "没有收到图片内容"})
            url = "/api/bg?t=%d" % int(time.time())
            CFG.set_settings({"bgImage": url})
            return self._json({"ok": True, "data": {"url": url, "size": got}})
        except Exception as e:
            return self._json({"ok": False, "error": str(e)})

    def static(self, path):
        if path in ("/", ""):
            path = "/index.html"
        rel = os.path.normpath(path.lstrip("/").replace("/", os.sep))
        if rel.startswith("..") or os.path.isabs(rel):
            self._send(403, "403 Forbidden", "text/plain; charset=utf-8")
            return
        fp = os.path.join(WEB, rel)
        if not os.path.isfile(fp) or not os.path.abspath(fp).startswith(os.path.abspath(WEB)):
            self._send(404, "404 Not Found", "text/plain; charset=utf-8")
            return
        ext = os.path.splitext(fp)[1].lower()
        # 前端脚本/样式每次打开窗口都会拿，但版本没变时走 304 就行；
        # lib 里的第三方库很少变，直接给 7 天缓存
        cache = "public, max-age=604800" if rel.replace(os.sep, "/").startswith("lib/") \
            else "no-cache"
        self._send_file(fp, MIME.get(ext, "application/octet-stream"), cache=cache)

    # ---- API GET ----
    def api_get(self, ep, q):
        if ep == "focus":
            try:
                focus_ui()
            except Exception:
                pass
            return self._json({"ok": True})
        if ep == "bg":
            fp = _bg_file()
            if not fp:
                self._send(404, b"", "image/png")
                return
            ext = os.path.splitext(fp)[1].lower()
            self._send_file(fp, MIME.get(ext, "application/octet-stream"))
        if ep == "ping":
            return self._json({"ok": True, "name": APP_NAME, "version": VERSION, "build": BUILD_ID})
        if ep == "net_check":
            try:
                return self._json({"ok": True, "data": net_status(bool(q.get("force")))})
            except Exception as e:
                return self._json({"ok": True, "data": {"online": True, "error": str(e)}})
        if ep == "state":
            return self._json({"ok": True, "data": state_payload()})
        if ep.startswith("skin/"):
            aid = urllib.parse.unquote(ep[5:] or "")
            fp = _skin_file(CFG.get_account(aid))
            if not fp:
                self._send(404, b"", "image/png")
                return
            ext = os.path.splitext(fp)[1].lower()
            self._send_file(fp, MIME.get(ext, "image/png"))
            return
        if ep.startswith("icon/"):
            # 图标都落在 <GAME_ROOT>/cache/mod_icons/，key 经白名单/哈希收敛，
            # 不接受任意路径，避免目录穿越
            key = urllib.parse.unquote(ep[5:] or "")
            fp = modinfo.icon_file(key)
            if not fp:
                self._send(404, b"", "image/png")
                return
            # 本地图标 key 含 path+mtime+size，内容一变 URL 就变，可以放心长缓存；
            # 远程搜索图标 key 只含项目 id，给 1 天，避免平台换图后一直旧图
            cache = "public, max-age=86400" if key.startswith("src-") \
                else "public, max-age=604800"
            self._send_file(fp, "image/png", cache=cache, sniff=True)
            return
        if ep == "versions":
            include_snap = q.get("snapshot", "0") in ("1", "true")
            include_old = q.get("old", "0") in ("1", "true")
            return self._json({"ok": True, "data": mojang.version_list(include_snap, include_old)})
        if ep == "loaders":
            return self._json({"ok": True, "data": loader_mod.LOADERS})
        if ep == "loader_versions":
            ld = q.get("loader") or "fabric"
            mc = q.get("mc")
            try:
                return self._json({"ok": True, "data": loader_mod.loader_versions(ld, mc)})
            except Exception as e:
                return self._json({"ok": False, "error": str(e), "data": []})
        if ep == "java":
            return self._json({"ok": True, "data": java_mod.scan_java()})
        if ep == "preflight":
            inst = CFG.get_instance(q.get("instanceId"))
            if not inst:
                return self._json({"ok": False, "error": "实例不存在"})
            try:
                info = java_mod.analyze(inst)
                info["javaMode"] = "auto" if CFG.settings.get("autoJava", True) else "ask"
                return self._json({"ok": True, "data": info})
            except Exception as e:
                return self._json({"ok": False, "error": str(e)})
        if ep == "java_available":
            try:
                return self._json({"ok": True, "data": java_mod.available_components()})
            except Exception as e:
                return self._json({"ok": False, "error": str(e), "data": []})
        if ep == "lan_ip":
            return self._json({"ok": True, "data": {"ip": _lan_ip()}})
        if ep == "tasks":
            return self._json({"ok": True, "data": TASKS.active()})
        if ep == "tasks":
            lst = [t.to_dict(False) for t in TASKS.tasks.values()]
            lst.sort(key=lambda x: x.get("started") or 0, reverse=True)
            return self._json({"ok": True, "data": lst[:40]})
        if ep.startswith("task/"):
            t = TASKS.get(ep.split("/", 1)[1])
            if not t:
                return self._err("任务不存在", 404)
            return self._json({"ok": True, "data": t.to_dict()})
        if ep == "search":
            return self._search(q)
        if ep == "project":
            try:
                return self._json({"ok": True, "data": sources.project(q.get("source", "modrinth"), q.get("id"))})
            except Exception as e:
                return self._json({"ok": False, "error": str(e)})
        if ep == "project_versions":
            try:
                data = sources.versions(q.get("source", "modrinth"), q.get("id"),
                                        q.get("mc") or None, q.get("loader") or None)
                return self._json({"ok": True, "data": data})
            except Exception as e:
                return self._json({"ok": False, "error": str(e), "data": []})
        if ep == "mcmod":
            try:
                data = mcmod.lookup(q.get("name") or "")
                return self._json({"ok": True, "data": data})
            except Exception as e:
                return self._json({"ok": False, "error": str(e), "data": {"found": False}})
        if ep == "translate":
            text = q.get("text") or ""
            if not text.strip():
                return self._json({"ok": True, "data": {"zh": text}})
            try:
                zh = trans.translate(text[:4000])
                return self._json({"ok": True, "data": {"zh": zh, "changed": zh != text}})
            except Exception as e:
                return self._json({"ok": False, "error": str(e), "data": {"zh": text}})
        if ep == "translate_old":
            text = q.get("q") or ""
            en, hits = translate.expand(text)
            return self._json({"ok": True, "data": {"en": en, "hits": [{"cn": h[0], "en": h[1]} for h in hits],
                                                   "suggest": translate.suggest(text)}})
        if ep == "crash":
            inst = CFG.get_instance(q.get("instanceId")) or (CFG.instances[0] if CFG.instances else None)
            if not inst:
                return self._json({"ok": False, "error": "没有实例"})
            code = q.get("exitCode")
            try:
                code = int(code) if code not in (None, "", "null") else None
            except Exception:
                code = None
            # 用户在日志页选中的文件要真正参与分析；必须过白名单
            want = q.get("path") or ""
            allowed = {os.path.normcase(os.path.abspath(p)) for p in _log_candidates(inst)}
            ok_path = (want and os.path.isfile(want) and
                       os.path.normcase(os.path.abspath(want)) in allowed)
            is_report = bool(ok_path) and (want.lower().endswith(".txt") or
                                           "crash-reports" in want.replace("\\", "/").lower())
            data = crash.analyze(inst, code,
                                 log_path=None if is_report else (want if ok_path else None),
                                 crash_path=want if is_report else None)
            # 补充启动器已知的信息（日志里不一定有）
            info = data.setdefault("info", {})
            if not info.get("memory"):
                info["memory"] = inst.get("memoryMB") or auto_memory()
            if not info.get("java") and inst.get("javaPath"):
                j = java_mod.probe_java(inst["javaPath"])
                if j:
                    info["java"] = j.get("version")
            return self._json({"ok": True, "data": data})
        if ep == "scan_folder":
            try:
                return self._json({"ok": True, "data": importer.scan(q.get("path") or "")})
            except Exception as e:
                return self._json({"ok": False, "error": str(e)})
        if ep == "pack_peek":
            # 前端 doPeek 用的是 GET('pack_peek', {path})，必须放在 api_get 里；
            # 之前误放在 api_post 且引用了不存在的 q，导致整合包预览一直拿不到数据
            path = (q.get("path") or "").strip('" ')
            try:
                return self._json({"ok": True, "data": modpack.peek_pack(path)})
            except Exception as e:
                return self._json({"ok": False, "error": str(e)})
        if ep == "favorites":
            favs = CFG.favorites
            return self._json({"ok": True, "data": favs})
        if ep == "favorite/check":
            return self._json({"ok": True, "data": CFG.is_favorite(q.get("source"), q.get("id"))})
        if ep == "running":
            return self._json({"ok": True, "data": launch_mod.running_info()})
        if ep == "game_log":
            iid = q.get("instanceId")
            try:
                n = max(1, min(5000, int(q.get("n", 400))))
            except (TypeError, ValueError):
                n = 400
            want = q.get("path") or ""
            inst = CFG.get_instance(iid) if iid else None
            # 与 /api/crash 共用同一份候选 / 白名单，避免两边行为不一致
            files = _log_candidates(inst)
            files.sort(key=lambda p: os.path.getmtime(p), reverse=True)
            listing = []
            for p in files[:12]:
                try:
                    listing.append({"path": p, "name": os.path.basename(p),
                                    "dir": os.path.basename(os.path.dirname(p)),
                                    "size": os.path.getsize(p),
                                    "mtime": os.path.getmtime(p)})
                except Exception:
                    pass
            # 只允许读本实例已经列出来的日志文件：path 参数来自 URL，本地服务没有鉴权，
            # 直接 os.path.isfile(want) 会变成「任意文件读取」（能读走本机任何文本）。
            allowed = {os.path.normcase(os.path.abspath(p)) for p in files}
            running = launch_mod.running_info().get(iid) if iid else None
            if running and running.get("log"):
                allowed.add(os.path.normcase(os.path.abspath(running["log"])))
            want_ok = bool(want) and os.path.isfile(want) and \
                      os.path.normcase(os.path.abspath(want)) in allowed
            target = want if want_ok else (listing[0]["path"] if listing else "")
            if running and not want and running.get("log") and os.path.isfile(running["log"]):
                target = running["log"]
            lines = launch_mod.tail_log(target, n) if target else []
            return self._json({"ok": True, "data": {
                "lines": lines, "path": target, "files": listing,
                "running": bool(running),
                "instance": inst.get("name") if inst else "",
            }})
        if ep == "mcmod_status":
            try:
                return self._json({"ok": True, "data": mcmod.status()})
            except Exception as e:
                return self._json({"ok": False, "error": str(e)})
        if ep == "mod_zh_status":
            try:
                return self._json({"ok": True, "data": modinfo.zh_status()})
            except Exception as e:
                return self._json({"ok": False, "error": str(e)})
        if ep == "names_zh":
            raw = q.get("names") or ""
            names = [n.strip() for n in raw.split("|") if n and n.strip()][:40]
            out, pending, hints = {}, [], {}
            # 离线 / MC百科冷却时一律只读本地对照表，绝不发起网络请求
            offline = q.get("offline") in ("1", "true")
            try:
                if not offline and mcmod.status().get("cool", 0) > 0:
                    offline = True
            except Exception:
                pass

            def one(n):
                """只做本地查表，保证接口毫秒级返回"""
                try:
                    local = modinfo.lookup_zh(name=n)
                    if local:
                        out[n] = local
                        return
                    cached = mcmod.zh_name(n, offline=True)   # 内置词库 + 磁盘缓存
                    if cached:
                        out[n] = cached
                        modinfo.remember_zh(n, cached, keys=[n.replace(" ", "")])
                        return
                    if not offline:
                        pending.append(n)
                    rel = modinfo.related_zh(n)
                    if rel:
                        hints[n] = rel
                except Exception:
                    pass

            if names:
                try:
                    from concurrent.futures import ThreadPoolExecutor
                    with ThreadPoolExecutor(max_workers=6) as ex:
                        list(ex.map(one, names))
                except Exception:
                    pass
            learning = pending[:12]
            if learning and not offline:
                try:
                    threading.Thread(target=_learn_zh_names, args=(learning,),
                                     name="names-zh-learn", daemon=True).start()
                except Exception:
                    pass
            return self._json({"ok": True, "data": out, "hints": hints,
                               "offline": bool(offline), "learning": len(learning)})
        if ep == "categories":
            try:
                data = sources.categories(q.get("source") or "modrinth", q.get("kind") or "mod")
                return self._json({"ok": True, "data": data})
            except Exception as e:
                return self._json({"ok": True, "data": [], "error": str(e)})
        if ep == "sources":
            return self._json({"ok": True, "data": net.source_report()})
        if ep == "updates":
            inst = CFG.get_instance(q.get("instanceId")) or current_instance()
            if not inst:
                return self._json({"ok": False, "error": "请先创建一个实例"})
            try:
                return self._json({"ok": True,
                                   "data": updates_mod.check(inst, q.get("kind", "mod"))})
            except Exception as e:
                return self._json({"ok": False, "error": str(e)})
        if ep == "installed":
            inst = CFG.get_instance(q.get("instanceId")) or current_instance()
            if not inst:
                return self._json({"ok": True, "data": []})
            kind = q.get("kind", "mod")
            # 只有「已安装内容」弹窗需要显示存档体积；首页下拉只要名字，别为它走一遍世界目录
            sizes = kind == "save" and q.get("sizes") == "1"
            data = sources.list_installed(inst["gameDir"], kind, inst.get("versionId"),
                                          with_size=sizes)
            data = sources.apply_pack_order(data, kind, inst["gameDir"])
            # 图标 / 显示名 / 中文名全部来自本地（包内元数据 + 本地对照表），断网可用
            if kind != "save":
                data = modinfo.enrich(data, kind)
            return self._json({"ok": True, "data": data})
        if ep == "counts":
            inst = CFG.get_instance(q.get("instanceId")) or current_instance()
            if not inst:
                return self._json({"ok": True, "data": {}})
            data = {}
            for k in ("mod", "shader", "resourcepack", "datapack", "plugin"):
                try:
                    data[k] = len(sources.list_installed(inst["gameDir"], k, inst.get("versionId")))
                except Exception:
                    data[k] = 0
            try:
                data["world"] = len(sources.list_installed(inst["gameDir"], "save",
                                                           inst.get("versionId"),
                                                           with_meta=False))
            except Exception:
                data["world"] = 0
            return self._json({"ok": True, "data": data})
        if ep == "current":
            inst = current_instance()
            if not inst:
                return self._json({"ok": True, "data": None})
            counts = {}
            for k in ("mod", "shader", "resourcepack", "datapack", "plugin"):
                try:
                    counts[k] = len(sources.list_installed(inst["gameDir"], k, inst.get("versionId")))
                except Exception:
                    counts[k] = 0
            try:
                counts["world"] = len(sources.list_installed(inst["gameDir"], "save",
                                                             inst.get("versionId"),
                                                             with_meta=False))
            except Exception:
                counts["world"] = 0
            run = (launch_mod.running_info() or {}).get(inst["id"]) or {}
            data = dict(inst)
            data["counts"] = counts
            data["running"] = bool(run.get("running"))
            data["isCurrent"] = True
            return self._json({"ok": True, "data": data})
        if ep == "instance_dir":
            inst = CFG.get_instance(q.get("instanceId"))
            return self._json({"ok": True, "data": inst["gameDir"] if inst else util.GAME_ROOT})
        if ep == "delete_preview":
            # 删除前先问后端：这个实例的文件到底能不能删、删哪个目录
            return self._json({"ok": True, "data": CFG.delete_preview(q.get("instanceId"))})
        if ep == "data_dir":
            return self._json({"ok": True, "data": {
                "baseDir": util.BASE_DIR, "gameRoot": util.GAME_ROOT,
                "instanceRoot": util.INSTANCE_ROOT, "logDir": util.LOG_DIR,
                "anchorDir": util.ANCHOR_DIR, "default": util.default_data_dir(),
                "canPick": dialog.available(),
                "hasData": os.path.isdir(os.path.join(util.BASE_DIR, ".minecraft"))
                           or os.path.isdir(os.path.join(util.BASE_DIR, "实例")),
            }})
        if ep == "free_space":
            p = (q.get("path") or "").strip()
            out = {}
            try:
                import shutil as _sh
                u = _sh.disk_usage(p if os.path.isdir(p) else os.path.dirname(p) or p)
                out = {"free": u.free, "total": u.total}
            except Exception as e:
                out = {"error": str(e)}
            return self._json({"ok": True, "data": out})
        return self._err("未知接口 /api/%s" % ep, 404)

    def _search(self, q):
        src = q.get("source") or "modrinth"
        kind = q.get("kind") or "mod"
        text = q.get("q") or ""
        page = int(q.get("page") or 0)
        limit = min(40, int(q.get("limit") or 20))
        sort = q.get("sort") or "relevance"
        mc = q.get("mc") or None
        loader = q.get("loader") or None
        if loader == "any":
            loader = None
        if kind in ("shader", "resourcepack") and loader in ("forge", "fabric", "neoforge", "quilt"):
            loader = None if loader != "iris" else loader
        cats = [c for c in (q.get("cats") or "").split(",") if c.strip()][:6]
        catmode = "any" if (q.get("catmode") or "all") == "any" else "all"

        ck = (src, kind, text, page, limit, sort, mc, loader, tuple(cats), catmode)
        hit = _SEARCH_CACHE.get(ck)
        if hit and time.time() - hit[0] < _SEARCH_TTL:
            return self._json(hit[1])

        en, hits = translate.expand(text)
        # 中文查询：MC百科给的英文名 + 词典展开 + 机翻，一起搜再合并，避免只靠一张窄词表
        queries = translate.queries(text) if text else [""]

        want = ["modrinth", "curseforge"] if src == "both" else [src]
        jobs = [(qq, s) for qq in (queries or [""]) for s in want]

        from concurrent.futures import ThreadPoolExecutor

        def _call(src_name, qq, timeout):
            # 硬超时：urllib 的 timeout 对「慢慢吐 body」的镜像不管用，
            # 这里用 future 卡时间；超时就放它自己慢慢跑，响应先回去。
            one = ThreadPoolExecutor(max_workers=1)
            try:
                fut = one.submit(sources.search, src_name, qq, kind, mc, loader,
                                 page * limit, limit, sort, cats, catmode)
                return fut.result(timeout=timeout)
            finally:
                one.shutdown(wait=False)

        def run(job, timeout):
            """单条检索词；主源失败/超时时自动换另一个源"""
            qq, s = job
            try:
                return _call(s, qq, timeout), s, False
            except Exception:
                other = "curseforge" if s == "modrinth" else "modrinth"
                try:
                    return _call(other, qq, timeout), other, True
                except Exception:
                    return None

        def run_jobs(jj, timeout=5):
            outs = []
            with ThreadPoolExecutor(max_workers=min(8, max(1, len(jj)))) as ex:
                for r in ex.map(lambda j: run(j, timeout), jj):
                    if r:
                        outs.append(r)
            return outs

        def notes_of(outs):
            ns = []
            for _r, s, fb in outs:
                if fb:
                    label = "CurseForge" if s == "curseforge" else "Modrinth"
                    if src == "both":
                        want_label = "Modrinth" if s == "curseforge" else "CurseForge"
                        ns.append("%s 镜像超时或不可用，本次只用 %s" % (want_label, label))
                    else:
                        ns.append("主源不可用，已切换到 %s" % label)
                    break
            return ns

        def compose(groups, notes):
            if len(groups) == 1:
                res = groups[0][1]
                out_src = groups[0][0]
            else:
                items = sources.merge_dedupe(groups, limit)
                used = []
                for s, _r in groups:
                    nm = "Modrinth" if s == "modrinth" else "CurseForge"
                    if nm not in used:
                        used.append(nm)
                res = {
                    "items": items,
                    "total": sum(int(r.get("total") or 0) for _s, r in groups),
                    "pageSize": limit,
                    "merged": len(set(s for s, _r in groups)) > 1,
                    "sources": used,
                }
                out_src = "both" if len(set(s for s, _r in groups)) > 1 else groups[0][0]
            if notes and not res.get("note"):
                res["note"] = "；".join(notes)
            res["ok"] = True
            try:
                st = mcmod.status()
                if st.get("cool", 0) > 0 and not res.get("note"):
                    res["note"] = "MC百科暂时限速（%d 分钟后恢复），本次用机翻兜底" % max(1, st["cool"] // 60)
            except Exception:
                pass
            for it in (res.get("items") or []):
                try:
                    it["iconLocal"] = modinfo.cached_icon(it)
                except Exception:
                    it["iconLocal"] = ""
            modinfo.cache_icons_bg(res.get("items") or [], online=True)
            res["query"] = {"raw": text, "en": en, "queries": queries,
                            "hits": [{"cn": h[0], "en": h[1]} for h in hits]}
            res["source"] = out_src
            res["page"] = page
            res["pageSize"] = limit
            return res

        def remember(res, groups):
            try:
                _SEARCH_CACHE[ck] = (time.time(), res, groups)
                if len(_SEARCH_CACHE) > _SEARCH_MAX:
                    for old in list(_SEARCH_CACHE.keys())[:-_SEARCH_MAX]:
                        _SEARCH_CACHE.pop(old, None)
            except Exception:
                pass

        # 默认只走 Modrinth；CurseForge 慢镜像不后台补齐（等拿到官方 API Key 再启用）。
        # 用户手动选「只看 CurseForge」时仍走 mirror，但同步返回、不转圈。
        if src == "both":
            jobs = [(qq, "modrinth") for qq in (queries or [""])]
        outs = run_jobs(jobs)
        if not outs:
            return self._json({"ok": False, "error": "搜索失败：两个资源源都不可用"})

        notes = notes_of(outs)
        if src == "both":
            notes.append("当前只显示 Modrinth 结果；CurseForge 待官方 API 密钥生效后接入")

        groups = [(s, r) for r, s, _fb in outs]
        res = compose(groups, notes)
        remember(res, groups)
        return self._json(res)

    # ---- API POST ----
    def api_post(self, ep, body):
        if ep == "ui_ready":
            UI_READY.set()
            return self._json({"ok": True})
        if ep == "set_current":
            iid = (body or {}).get("instanceId")
            inst = CFG.get_instance(iid)
            if not inst:
                return self._json({"ok": False, "error": "实例不存在"})
            CFG.settings["lastInstance"] = inst["id"]
            CFG.save()
            return self._json({"ok": True, "data": {"instanceId": inst["id"], "name": inst["name"]}})
        if ep == "settings":
            b = dict(body or {})
            if "bgImage" in b and not b["bgImage"]:      # 恢复内置背景：删掉存下来的图
                _old = _bg_file()
                if _old:
                    try:
                        os.remove(_old)
                    except Exception:
                        pass
            data = CFG.set_settings(b)
            if "cfApiKey" in b:
                sources.set_cf_api_key(CFG.settings.get("cfApiKey", ""))
                _SEARCH_CACHE.clear()   # 换 key 后源变了，旧缓存不能继续用
            sync_workers()
            return self._json({"ok": True, "data": data})
        if ep == "install":
            t = TASKS.create("安装 Minecraft %s" % body.get("mcVersion"), lambda tk: act_install(body, tk),
                             "install", CFG.settings.get("downloadSource", "auto"))
            return self._json({"ok": True, "data": t.to_dict(False)})
        if ep == "repair":
            t = TASKS.create("校验游戏文件", lambda tk: act_repair(body, tk), "repair",
                             CFG.settings.get("downloadSource", "auto"))
            return self._json({"ok": True, "data": t.to_dict(False)})
        if ep == "launch":
            t = TASKS.create("启动游戏", lambda tk: act_launch(body, tk), "launch",
                             CFG.settings.get("downloadSource", "auto"))
            return self._json({"ok": True, "data": t.to_dict(False)})
        if ep == "stop":
            return self._json({"ok": launch_mod.stop_game(body.get("instanceId"))})
        if ep == "java_download":
            t = TASKS.create("下载 Java %s" % body.get("major"), lambda tk: act_java_download(body, tk), "java",
                             CFG.settings.get("downloadSource", "auto"))
            return self._json({"ok": True, "data": t.to_dict(False)})
        if ep == "java_scan":
            return self._json({"ok": True, "data": java_mod.refresh()})
        if ep == "java_add":
            # 手动登记任意发行版 / 任意位置的 java.exe（Zulu、GraalVM 解压版常用）
            try:
                java_mod.add_custom_path((body or {}).get("path"))
                return self._json({"ok": True, "data": java_mod.scan_java(force=True)})
            except Exception as e:
                return self._err(str(e))
        if ep == "java_remove":
            java_mod.remove_custom_path((body or {}).get("path") or "")
            return self._json({"ok": True, "data": java_mod.scan_java(force=True)})
        if ep == "download":
            t = TASKS.create("下载 %s" % (body.get("fileName") or "资源"),
                             lambda tk: act_download_resource(body, tk), "download",
                             CFG.settings.get("downloadSource", "auto"))
            return self._json({"ok": True, "data": t.to_dict(False)})
        if ep == "download_many":
            items = (body or {}).get("items") or []
            if not items:
                return self._err("没有要下载的文件")
            t = TASKS.create("下载 %d 个文件" % len(items),
                             lambda tk: act_download_many(body, tk), "download",
                             CFG.settings.get("downloadSource", "auto"))
            return self._json({"ok": True, "data": t.to_dict(False)})
        if ep == "dependencies":
            b = body or {}
            try:
                inst = resolve_instance(b)
                gd = inst.get("gameDir") if inst else None
                vid = inst.get("versionId") if inst else None
                if not gd:
                    # 「下载到…」自定义目录时，也尽量扫一下那个实例里已装的模组
                    custom = (b.get("dir") or "").strip()
                    if custom:
                        p = os.path.abspath(custom)
                        if os.path.basename(p).lower() in ("mods", "plugins"):
                            p = os.path.dirname(p)
                        gd = p
                data = sources.check_dependencies(
                    b.get("source") or "modrinth", b.get("deps") or [],
                    b.get("mc") or None, b.get("loader") or None, gd, vid)
                return self._json({"ok": True, "data": data})
            except Exception as e:
                # 依赖查询失败绝不能堵住下载：前端会降级成「仅下载本体」
                return self._json({"ok": False, "error": str(e),
                                   "data": {"required": [], "optional": [],
                                            "incompatible": [], "embedded": [], "unknown": []}})
        if ep == "import_resource":
            # 拖入的模组 / 材质包 / 光影 / 数据包 / 存档，装进当前实例的对应文件夹
            b = body or {}
            from core.util import safe_name
            updir = os.path.abspath(os.path.join(LOG_DIR, "upload"))
            try:
                src = os.path.abspath(str(b.get("path") or ""))
            except Exception:
                src = ""
            if not src.startswith(updir + os.sep) or not os.path.isfile(src):
                return self._err("文件已失效，请重新拖入")
            kind = str(b.get("kind") or "mod")
            if kind not in ("mod", "shader", "resourcepack", "datapack", "plugin", "save"):
                return self._err("不支持的资源类型")
            inst = CFG.get_instance(b.get("instanceId")) or current_instance()
            if not inst:
                return self._err("还没有实例，请先在首页创建一个实例")
            name = safe_name(os.path.basename(str(b.get("name") or os.path.basename(src))),
                             "resource", maxlen=120)
            try:
                if kind == "save":
                    target, dest = _install_world_zip(src, name, inst)
                else:
                    target = sources.target_dir(inst["gameDir"], kind, inst.get("versionId"))
                    dest = os.path.join(target, name)
                    if os.path.exists(dest):
                        base, ext = os.path.splitext(name)
                        dest = os.path.join(target, "%s_%d%s" % (
                            base, int(time.time()) % 100000, ext))
                    shutil.copyfile(src, dest)
                try:
                    os.remove(src)          # 临时文件已用完，别在上传目录里堆垃圾
                except Exception:
                    pass
                return self._json({"ok": True, "data": {
                    "path": dest, "dir": target, "kind": kind,
                    "name": os.path.basename(dest),
                    "instanceName": inst.get("name") or ""}})
            except Exception as e:
                return self._err("安装失败：%s" % e)
        if ep == "import_versions":
            t = TASKS.create("批量导入 %d 个版本" % len(body.get("items") or []),
                             lambda tk: act_import_versions(body, tk), "import",
                             CFG.settings.get("downloadSource", "auto"))
            return self._json({"ok": True, "data": t.to_dict(False)})
        if ep == "scan_games":
            t = TASKS.create("扫描本机已有的游戏", lambda tk: act_scan_games(body, tk), "scan",
                             CFG.settings.get("downloadSource", "auto"))
            return self._json({"ok": True, "data": t.to_dict(False)})
        if ep == "install_pack":
            t = TASKS.create("安装整合包", lambda tk: act_install_pack(body, tk), "modpack",
                             CFG.settings.get("downloadSource", "auto"))
            return self._json({"ok": True, "data": t.to_dict(False)})
        if ep == "pack/export":
            t = TASKS.create("导出联机整合包",
                             lambda tk: pack_export.export_mrpack(
                                 CFG, body.get("instanceId"), body.get("name"), body.get("summary"),
                                 tk.progress, tk.cancelled),
                             "export", CFG.settings.get("downloadSource", "auto"))
            return self._json({"ok": True, "data": t.to_dict(False)})
        if ep == "pack/compare":
            try:
                data = pack_export.compare_instances(CFG, body.get("a"), body.get("b"))
                return self._json({"ok": True, "data": data})
            except Exception as e:
                return self._json({"ok": False, "error": str(e)})
        if ep == "pack/compare_file":
            try:
                path = (body.get("path") or "").strip('" ')
                if not path.lower().endswith((".mrpack", ".zip")):
                    return self._json({"ok": False, "error": "请选择 .mrpack 或 .zip 整合包"})
                info = modpack.peek_pack(path)
                data = pack_export.compare_pack_info(CFG, body.get("instanceId"), info)
                return self._json({"ok": True, "data": data})
            except Exception as e:
                return self._json({"ok": False, "error": str(e)})
        if ep == "pack/sync":
            try:
                data = pack_export.sync_from(CFG, body.get("a"), body.get("b"), body.get("picks"))
                return self._json({"ok": True, "data": data})
            except Exception as e:
                return self._json({"ok": False, "error": str(e)})
        if ep == "pick":
            try:
                if (body.get("kind") == "folder"):
                    path = dialog.pick_folder(body.get("title"), body.get("initial"))
                elif body.get("kind") == "java":
                    path = dialog.pick_file(
                        "选择 JDK 的 bin 目录里的 java.exe",
                        "Java 可执行文件 (java.exe)\0java.exe\0所有文件 (*.*)\0*.*\0\0")
                else:
                    path = dialog.pick_file()
                return self._json({"ok": True, "data": {"path": path}})
            except Exception as e:
                return self._json({"ok": False, "error": str(e)})
        if ep == "data_dir":
            return self._json(change_data_dir(body or {}))
        if ep == "update_mods":
            inst = (CFG.get_instance((body or {}).get("instanceId")) or current_instance())
            if not inst:
                return self._json({"ok": False, "error": "请先创建一个实例"})
            picks = (body or {}).get("picks") or []
            if not picks:
                return self._json({"ok": False, "error": "没有选中要更新的内容"})
            t = TASKS.create("更新 %d 个内容" % len(picks),
                             lambda tk: updates_mod.apply_updates(inst, picks, tk),
                             "update", CFG.settings.get("downloadSource", "auto"))
            return self._json({"ok": True, "data": t.to_dict(False)})
        if ep == "import_pack_path":
            path = (body.get("path") or "").strip('" ')
            if not os.path.isfile(path):
                return self._json({"ok": False, "error": "文件不存在：%s" % path})
            t = TASKS.create("导入整合包 %s" % os.path.basename(path),
                             lambda tk: modpack.install_local_pack(CFG, path, tk, body.get("name")),
                             "modpack", CFG.settings.get("downloadSource", "auto"))
            return self._json({"ok": True, "data": t.to_dict(False)})
        if ep == "import_folder":
            path = (body.get("path") or "").strip('" ')
            if not os.path.isdir(path):
                return self._json({"ok": False, "error": "目录不存在：%s" % path})
            t = TASKS.create("导入游戏目录 %s" % os.path.basename(path.rstrip("\\/")),
                             lambda tk: importer.import_folder(
                                 CFG, path, tk, body.get("name"), body.get("mcVersion"),
                                 body.get("loader"), body.get("loaderVersion"),
                                 version_id=body.get("versionId")),
                             "import", CFG.settings.get("downloadSource", "auto"))
            return self._json({"ok": True, "data": t.to_dict(False)})
        if ep.startswith("task/") and ep.endswith("/cancel"):
            return self._json({"ok": TASKS.cancel(ep.split("/")[1])})
        if ep == "account/offline":
            try:
                acc = auth.make_offline(body.get("name"))
                CFG.add_account(acc)
                CFG.set_current_account(acc["id"])
                return self._json({"ok": True, "data": _mask_acc(acc)})
            except Exception as e:
                return self._json({"ok": False, "error": str(e)})
        if ep == "account/ms/start":
            try:
                cid = body.get("clientId") or CFG.settings.get("msClientId")
                info = auth.ms_start_device(cid)
                return self._json({"ok": True, "data": info})
            except Exception as e:
                return self._json({"ok": False, "error": str(e)})
        if ep == "account/ms/poll":
            try:
                r = auth.ms_poll(body.get("deviceCode"))
                if r.get("status") == "ok":
                    acc = r["account"]
                    CFG.add_account(acc)
                    CFG.set_current_account(acc["id"])
                    return self._json({"ok": True, "data": {"status": "ok", "account": _mask_acc(acc)}})
                return self._json({"ok": True, "data": r})
            except Exception as e:
                return self._json({"ok": False, "error": str(e)})
        if ep == "account/skin":
            try:
                return self._json(set_account_skin(body))
            except Exception as e:
                return self._json({"ok": False, "error": str(e)})
        if ep == "account/switch":
            CFG.set_current_account(body.get("id"))
            return self._json({"ok": True, "data": _mask_acc(CFG.get_account())})
        if ep == "account/rename":
            # 只改启动器里的显示名：正版账号不改 name（游戏内 ID 要用微软给的真名）
            acc = CFG.get_account(body.get("id"))
            if not acc:
                return self._json({"ok": False, "error": "没有找到这个账号"})
            name = str(body.get("name") or "").strip()
            if not name:
                return self._json({"ok": False, "error": "名字不能为空"})
            name = name[:32]
            if acc.get("type") in ("microsoft", "msa"):
                acc["displayName"] = name
            else:
                acc["name"] = name
                acc.pop("displayName", None)
            CFG.update_account(acc)
            return self._json({"ok": True, "data": _mask_acc(acc)})
        if ep == "account/refresh":
            acc = CFG.get_account(body.get("id"))
            if not acc:
                return self._json({"ok": False, "error": "没有找到这个账号"})
            if acc.get("type") not in ("microsoft", "msa"):
                return self._json({"ok": False, "error": "离线账号不需要刷新"})
            try:
                new = auth.ms_refresh(acc)
                CFG.update_account(new)
                return self._json({"ok": True, "data": _mask_acc(new)})
            except Exception as e:
                return self._json({"ok": False, "error": "刷新失败：%s（可能需要重新登录）" % e})
        if ep == "open_url":
            u = str((body or {}).get("url") or "").strip()
            if not u.lower().startswith(("http://", "https://")):
                return self._json({"ok": False, "error": "链接无效：" + u})
            import webbrowser
            threading.Thread(target=lambda: webbrowser.open(u), daemon=True).start()
            return self._json({"ok": True})
        if ep == "account/remove":
            CFG.remove_account(body.get("id"))
            return self._json({"ok": True})
        if ep == "translate_batch":
            texts = body.get("texts") or []
            if not isinstance(texts, list) or not texts:
                return self._json({"ok": True, "data": []})
            texts = [str(t)[:600] for t in texts[:40]]
            try:
                out = trans.translate_batch(texts)
                return self._json({"ok": True, "data": out})
            except Exception as e:
                return self._json({"ok": False, "error": str(e), "data": texts})
        if ep == "favorite/add":
            ok = CFG.add_favorite(body or {})
            if ok:
                modinfo.cache_icons_bg([body or {}], online=True)
            return self._json({"ok": True, "data": {"added": ok, "count": len(CFG.favorites)}})
        if ep == "favorite/update":
            # 项目改了图标 / 简介：详情页拿到新数据后顺手把收藏也刷新掉
            ok = CFG.update_favorite(body or {})
            return self._json({"ok": True, "data": {"updated": ok}})
        if ep == "favorite/remove":
            ok = CFG.remove_favorite(body.get("source"), body.get("id"), body.get("key"))
            return self._json({"ok": True, "data": {"removed": ok, "count": len(CFG.favorites)}})
        if ep == "instance/update":
            inst = CFG.update_instance(body.get("id"), body.get("patch") or {})
            return self._json({"ok": bool(inst), "data": inst})
        if ep == "instance/delete":
            ok = CFG.delete_instance(body.get("id"), bool(body.get("deleteFiles")),
                                     bool(body.get("deleteGameDir")))
            return self._json({"ok": ok})
        if ep == "open_folder":
            p = body.get("path")
            if body.get("instanceId"):
                inst = CFG.get_instance(body.get("instanceId"))
                if inst:
                    base = inst.get("gameDir") or GAME_ROOT
                    sub = (body.get("sub") or "").strip()
                    vid = inst.get("versionId") or ""
                    if sub:
                        iso = util.isolated_game_dir(base, vid)
                        p = os.path.join(iso or base, sub)
                    else:
                        # 版本隔离布局：mods/saves/光影都在 versions/<版本名>/ 下，
                        # 打开那个目录才是这个版本真正在用的地方
                        p = util.effective_game_dir(base, vid)
            if not p:
                p = GAME_ROOT
            if p and not os.path.isabs(p):
                p = os.path.join(GAME_ROOT, p)
            if p and os.path.isfile(p):
                # 日志 / 崩溃报告是文件：用默认程序打开；类型或目录不在白名单时
                # 退回打开所在文件夹，至少让用户能看到文件，而不是点了没反应
                ok = _path_under(p, _open_file_roots()) and util.open_file(p)
                if not ok:
                    ok = open_folder(os.path.dirname(p))
                return self._json({"ok": bool(ok), "data": p, "kind": "file"})
            return self._json({"ok": open_folder(p), "data": p, "kind": "dir"})
        if ep == "reveal_file":
            # 在资源管理器里打开所在目录并选中该文件（只定位，不执行文件）
            _p = body.get("path")
            if not isinstance(_p, str) or not _p.strip('" '):
                return self._json({"ok": False, "error": "路径参数无效"})
            ap = os.path.abspath(_p.strip('" '))
            if not _path_under(ap, _allowed_resource_dirs(body.get("instanceId"))):
                return self._json({"ok": False, "error": "只能定位实例资源目录里的文件"})
            return self._json({"ok": util.reveal_file(ap)})
        if ep == "mod/bulk_toggle":
            # 一键禁用 / 启用：对所有传入路径做与单个 toggle 相同的门禁，
            # 任一路径不合格整批拒绝，避免批量接口绕过白名单。
            action = body.get("action")
            paths = body.get("paths")
            if action not in ("disable", "enable") or not isinstance(paths, list) or not paths:
                return self._json({"ok": False, "error": "参数无效"})
            allowed = _allowed_resource_dirs(body.get("instanceId"))
            targets = []
            for _p in paths[:200]:
                if not isinstance(_p, str) or not _p.strip('" '):
                    return self._json({"ok": False, "error": "路径参数无效"})
                ap = os.path.abspath(_p.strip('" '))
                if not _path_under(ap, allowed):
                    return self._json({"ok": False, "error": "只能操作实例资源目录里的文件"})
                low = os.path.normcase(ap)
                if not low.endswith((".jar", ".zip", ".jar.disabled", ".zip.disabled")):
                    return self._json({"ok": False, "error": "只能操作模组 / 资源包文件"})
                targets.append((ap, low))
            done = 0
            try:
                for ap, low in targets:
                    if action == "disable":
                        np = ap if low.endswith(".disabled") else ap + ".disabled"
                    else:
                        np = ap[:-9] if low.endswith(".disabled") else ap
                    if np != ap and os.path.isfile(ap) and not os.path.exists(np):
                        os.rename(ap, np)
                        done += 1
                    elif np != ap and os.path.isfile(np):
                        done += 1  # 已经是目标状态
                return self._json({"ok": True, "data": {"done": done, "total": len(targets)}})
            except Exception as e:
                return self._json({"ok": False, "error": str(e)})
        if ep == "mod/toggle":
            _p = body.get("path")
            if not isinstance(_p, str) or not _p.strip('" '):
                return self._json({"ok": False, "error": "路径参数无效"})
            p = _p.strip('" ')
            try:
                # 原来直接 os.rename(body.path)：等于允许把任意文件改名（例如把
                # config.json 改成 config.json.disabled，启动器下次就像「失忆」）
                ap = os.path.abspath(p)
                if not _path_under(ap, _allowed_resource_dirs(body.get("instanceId"))):
                    return self._json({"ok": False, "error": "只能禁用 / 启用实例资源目录里的文件"})
                low = os.path.normcase(ap)
                if not low.endswith((".jar", ".zip", ".jar.disabled", ".zip.disabled")):
                    return self._json({"ok": False, "error": "只能禁用 / 启用模组或资源包文件"})
                if not os.path.isfile(ap):
                    return self._json({"ok": False, "error": "文件不存在"})
                np = ap[:-9] if low.endswith(".disabled") else ap + ".disabled"
                os.rename(ap, np)
                return self._json({"ok": True, "data": np})
            except Exception as e:
                return self._json({"ok": False, "error": str(e)})
        if ep == "save/delete":
            # 原来只校验「父目录叫 saves + 有 level.dat」，没绑定到实例，
            # 等于可以删掉本机任意位置符合这个形状的文件夹（递归 rmtree）。
            _p = body.get("path")
            if not isinstance(_p, str) or not _p.strip('" '):
                return self._json({"ok": False, "error": "路径参数无效"})
            p = _p.strip('" ').rstrip("\\/")
            try:
                if not p or not os.path.isdir(p):
                    return self._json({"ok": False, "error": "存档目录不存在"})
                if os.path.basename(os.path.dirname(p)).lower() != "saves":
                    return self._json({"ok": False, "error": "只能删除 saves 目录下的存档"})
                if not os.path.isfile(os.path.join(p, "level.dat")):
                    return self._json({"ok": False, "error": "这个文件夹不是存档（缺少 level.dat）"})
                ap = os.path.abspath(p)
                parent = os.path.normcase(os.path.dirname(ap))
                save_dirs = [d for d in _allowed_resource_dirs(body.get("instanceId"))
                             if os.path.basename(d).lower() == "saves"]
                # 必须是某个实例 saves 目录的「直接子目录」，不能是更深层或别处
                if parent not in save_dirs:
                    return self._json({"ok": False, "error": "只能删除当前实例的存档"})
                shutil.rmtree(p)
                return self._json({"ok": True})
            except Exception as e:
                return self._json({"ok": False, "error": str(e)})
        if ep == "mod/delete":
            _p = body.get("path")
            if not isinstance(_p, str) or not _p.strip('" '):
                return self._json({"ok": False, "error": "路径参数无效"})
            p = _p.strip('" ')
            try:
                # 与 mod/toggle、save/delete 共用同一道门禁，避免逻辑漂移
                ap = os.path.abspath(p)
                if not _path_under(ap, _allowed_resource_dirs(body.get("instanceId"))):
                    return self._json({"ok": False, "error": "只能删除实例模组 / 资源目录里的文件"})
                if not os.path.normcase(ap).endswith(
                        (".jar", ".zip", ".jar.disabled", ".zip.disabled")):
                    return self._json({"ok": False, "error": "只能删除模组 / 资源包文件"})
                if os.path.isfile(ap):
                    os.remove(ap)
                return self._json({"ok": True})
            except Exception as e:
                return self._json({"ok": False, "error": str(e)})
        if ep == "pack/order":
            # 保存光影 / 材质 / 数据包在「已安装内容」里的展示顺序（启动器侧记忆，不碰 options.txt；
            # 游戏语言是另一个由用户显式开启的独立功能，见 act_launch 里的 ensure_game_lang）
            inst = CFG.get_instance(body.get("instanceId")) or current_instance()
            if not inst:
                return self._json({"ok": False, "error": "找不到实例"})
            kind = body.get("kind")
            names = body.get("order") or []
            if kind not in ("shader", "resourcepack", "datapack") or not isinstance(names, list):
                return self._json({"ok": False, "error": "参数无效"})
            order = sources.load_pack_order(inst["gameDir"])
            order[kind] = [str(n) for n in names]
            sources.save_pack_order(inst["gameDir"], order)
            return self._json({"ok": True})
        if ep == "window/move":
            return self._json({"ok": _move_window(body.get("dx") or 0, body.get("dy") or 0)})
        if ep == "shutdown":
            threading.Thread(target=shutdown_now, args=("用户点了退出",), daemon=True).start()
            return self._json({"ok": True})
        return self._err("未知接口 /api/%s" % ep, 404)


class QuietServer(ThreadingHTTPServer):
    """浏览器关闭连接时不要刷一堆 traceback"""

    daemon_threads = True
    block_on_close = False
    # 一次打开示例列表会并发拉几十张图标；默认 5 的监听队列太窄
    request_queue_size = 64

    def handle_error(self, request, client_address):
        import sys as _sys
        et = _sys.exc_info()[0]
        if et and issubclass(et, (ConnectionResetError, ConnectionAbortedError, BrokenPipeError)):
            return
        super().handle_error(request, client_address)


# ---------------- 只允许运行一个启动器 ----------------
LOCK_FILE = os.path.join(GAME_ROOT, ".launcher.lock")


def _pid_alive(pid):
    try:
        pid = int(pid)
    except Exception:
        return False
    if pid <= 0:
        return False
    if IS_WIN:
        try:
            import ctypes
            k32 = ctypes.windll.kernel32
            h = k32.OpenProcess(0x1000, False, pid)      # PROCESS_QUERY_LIMITED_INFORMATION
            if h:
                k32.CloseHandle(h)
                return True
            return False
        except Exception:
            pass
    try:
        os.kill(pid, 0)
        return True
    except Exception:
        return False


def _read_lock():
    try:
        with open(LOCK_FILE, "r", encoding="utf-8") as f:
            return json.loads(f.read() or "{}")
    except Exception:
        return None


def lock_holder():
    """返回正在运行的那个实例的 (pid, port)；没有就返回 None"""
    d = _read_lock()
    if not d:
        return None
    pid = d.get("pid")
    if pid and _pid_alive(pid) and int(pid) != os.getpid():
        return (int(pid), int(d.get("port") or 0))
    return None


def acquire_lock():
    """抢占单实例锁。True = 我是唯一的那个；False = 已经有人在运行"""
    try:
        ensure_dir(os.path.dirname(LOCK_FILE))
    except Exception:
        pass
    for _ in range(3):
        h = lock_holder()
        if h:
            return False
        try:
            os.remove(LOCK_FILE)
        except Exception:
            pass
        try:
            fd = os.open(LOCK_FILE, os.O_CREAT | os.O_EXCL | os.O_WRONLY)
            with os.fdopen(fd, "w", encoding="utf-8") as f:
                f.write(json.dumps({"pid": os.getpid(), "port": CUR_PORT[0],
                                    "time": int(time.time())}))
            return True
        except FileExistsError:
            time.sleep(0.35)
        except Exception:
            return True          # 拿不到锁也别把用户挡在门外
    return True


def write_lock(port):
    """端口定下来以后把端口写进锁文件，方便别的实例找到我们"""
    try:
        with open(LOCK_FILE, "w", encoding="utf-8") as f:
            f.write(json.dumps({"pid": os.getpid(), "port": int(port),
                                "time": int(time.time())}))
    except Exception:
        pass


def release_lock():
    try:
        d = _read_lock()
        if d and int(d.get("pid") or 0) == os.getpid():
            os.remove(LOCK_FILE)
    except Exception:
        pass


def _port_open(port, timeout=0.15):
    """先用一次超短的 TCP 握手试探，关闭的端口立刻就能排除"""
    try:
        with socket.create_connection(("127.0.0.1", port), timeout=timeout):
            return True
    except Exception:
        return False


def find_existing(base_port, span=12):
    """找出已经在跑的实例，返回 (port, info)；优先看锁文件里记的端口"""
    cands = []
    d = _read_lock()
    if d and d.get("port"):
        try:
            cands.append(int(d["port"]))
        except Exception:
            pass
    cands.extend(range(base_port, base_port + span))
    seen = set()
    for p in cands:
        if p in seen:
            continue
        seen.add(p)
        if not _port_open(p):
            continue
        info = probe_instance(p)
        if info:
            return (p, info)
    return None


def _http_get(port, path, timeout=2.0):
    import urllib.request as _u
    try:
        op = _u.build_opener(_u.ProxyHandler({}))
        with op.open("http://127.0.0.1:%d%s" % (port, path), timeout=timeout) as r:
            return r.read().decode("utf-8", "replace")
    except Exception:
        return None


def focus_existing(port):
    """让已经在跑的那个实例把窗口弹到前面；老版本没有这个接口就直接给它开窗口"""
    txt = _http_get(port, "/api/focus")
    if txt and '"ok"' in txt:
        return
    open_ui(port)


def request_shutdown(port):
    """请旧版本的实例自己退出，好让新版本接管（退出接口是 POST）"""
    import urllib.request as _u
    try:
        op = _u.build_opener(_u.ProxyHandler({}))
        req = _u.Request("http://127.0.0.1:%d/api/shutdown" % port, data=b"{}",
                         headers={"Content-Type": "application/json"}, method="POST")
        with op.open(req, timeout=2.5) as r:
            txt = r.read().decode("utf-8", "replace")
        return bool(txt and '"ok"' in txt)
    except Exception:
        return False


def focus_ui():
    """窗口还在就顶到前台"""
    w = UI_WINDOW[0]
    if w is not None:
        try:
            w.restore()
        except Exception:
            pass
    return _bring_to_front(APP_NAME)


def _move_window(dx, dy):
    """网页顶部条拖动窗口（pywebview 原生移动）"""
    w = UI_WINDOW[0]
    if w is None:
        return False
    try:
        w.move(w.x + int(dx), w.y + int(dy))
        return True
    except Exception:
        return False


UI_WINDOW = [None]
MAIN_WINDOW_SHOWN = threading.Event()
UI_READY = threading.Event()      # 前端首屏真正画完（JS 发 POST ui_ready）


def _splash_watch():
    """主窗口在页面加载完成前保持隐藏，先用启动画面兜住，避免白屏。"""
    if os.environ.get("YSXM_NO_SPLASH") == "1":
        return
    try:
        from core import splash as splash_mod
        icon = os.path.join(BASE, "图标.ico")
        if not os.path.isfile(icon):
            icon = os.path.join(os.path.dirname(BASE), "图标.ico")
        splash_mod.show(icon)
        _startup_mark("splash_shown")
    except Exception:
        pass


def _close_splash():
    MAIN_WINDOW_SHOWN.set()
    try:
        from core import splash as splash_mod
        splash_mod.close()
    except Exception:
        pass


def _close_splash_when_ready():
    """主窗口已经在启动画面后面显示，等前端首屏画完再撤启动画面，避免白屏闪一下"""
    try:
        UI_READY.wait(2.5)
    except Exception:
        pass
    time.sleep(0.12)
    _close_splash()


def _bring_to_front(keyword):
    """按窗口标题把 WebView2 窗口顶到前台（pywebview 没直接暴露置顶，枚举 hwnd）"""
    if not IS_WIN:
        return False
    try:
        import ctypes
        from ctypes import wintypes
        u = ctypes.windll.user32
        hits = []
        WNDENUMPROC = ctypes.WINFUNCTYPE(ctypes.c_bool, wintypes.HWND, wintypes.LPARAM)

        def cb(hwnd, _lp):
            try:
                if not u.IsWindowVisible(hwnd):
                    return True
                n = u.GetWindowTextLengthW(hwnd)
                if n <= 0:
                    return True
                buf = ctypes.create_unicode_buffer(n + 1)
                u.GetWindowTextW(hwnd, buf, n + 1)
                if keyword in (buf.value or ""):
                    hits.append(hwnd)
            except Exception:
                pass
            return True

        u.EnumWindows(WNDENUMPROC(cb), 0)
        if not hits:
            return False
        hwnd = hits[0]
        if u.IsIconic(hwnd):
            u.ShowWindow(hwnd, 9)          # SW_RESTORE
        u.SetForegroundWindow(hwnd)
        u.BringWindowToTop(hwnd)
        return True
    except Exception:
        return False


_GWL_STYLE = -16
_WS_CAPTION = 0x00C00000
_WS_THICKFRAME = 0x00040000
_WS_SYSMENU = 0x00080000
# 要去掉的样式：标题栏 / 可调边框（不去掉顶部会残留黑边）/ 系统菜单
_STRIP = _WS_CAPTION | _WS_THICKFRAME | _WS_SYSMENU


def _find_launcher_hwnd(keyword):
    """按窗口标题找到启动器主窗口句柄（找不到返回 None）"""
    import ctypes
    from ctypes import wintypes
    u = ctypes.windll.user32
    WNDENUMPROC = ctypes.WINFUNCTYPE(ctypes.c_bool, wintypes.HWND, wintypes.LPARAM)
    hits = []

    def cb(h, _l):
        try:
            n = u.GetWindowTextLengthW(h)
            if n <= 0:
                return True
            b = ctypes.create_unicode_buffer(n + 1)
            u.GetWindowTextW(h, b, n + 1)
            if keyword in (b.value or ""):
                hits.append(h)
        except Exception:
            pass
        return True

    u.EnumWindows(WNDENUMPROC(cb), 0)
    return hits[0] if hits else None


def _get_window_rect(hwnd):
    """返回 (left, top, width, height)，失败返回 None"""
    try:
        import ctypes
        from ctypes import wintypes
        u = ctypes.windll.user32
        r = wintypes.RECT()
        if not u.GetWindowRect(hwnd, ctypes.byref(r)):
            return None
        return (r.left, r.top, r.right - r.left, r.bottom - r.top)
    except Exception:
        return None


def _set_window_rect(hwnd, rc):
    """把窗口钉到指定矩形（SWP_FRAMECHANGED | NOZORDER | NOACTIVATE）"""
    try:
        import ctypes
        u = ctypes.windll.user32
        l, t, w, h = rc
        u.SetWindowPos(hwnd, 0, l, t, w, h, 0x0020 | 0x0004 | 0x0010)
    except Exception:
        pass


# 记住窗口在"正常状态"下的位置，最小化还原后强制归位（否则会往下掉一截）
_WINDOW_RECT = {}
_WAS_ICONIC = [False]


def _strip_caption(hwnd):
    """去掉标题栏样式（若已去掉则返回 False，避免无谓重绘）。

    关键：去掉 WS_CAPTION 时 Windows 会为了"保持客户区大小不变"自动挪动窗口矩形，
    表现就是每去一次标题栏窗口就往下掉一点。所以先记下当前矩形，改完样式立刻钉回去。
    """
    import ctypes
    from ctypes import wintypes
    u = ctypes.windll.user32
    get_long = getattr(u, "GetWindowLongPtrW", u.GetWindowLongW)
    set_long = getattr(u, "SetWindowLongPtrW", u.SetWindowLongW)
    style = get_long(hwnd, _GWL_STYLE)
    if style & _STRIP:
        before = _get_window_rect(hwnd)
        set_long(hwnd, _GWL_STYLE, style & ~_STRIP)
        # 先让系统重算非客户区：SWP_FRAMECHANGED | NOMOVE | NOSIZE | NOZORDER | NOACTIVATE
        u.SetWindowPos(hwnd, 0, 0, 0, 0, 0, 0x0020 | 0x0002 | 0x0001 | 0x0004 | 0x0010)
        if before:
            # 再把矩形钉回原位，抵消系统的自动位移（否则窗口会一点点往下掉）
            _set_window_rect(hwnd, before)
        _round_corners(hwnd)
        return True
    return False


def _fix_window_style(keyword, timeout=20):
    """启动时反复去标题栏：WinForms 初始化过程中会把标题栏加回来，循环到确认去掉"""
    if not IS_WIN:
        return
    t0 = time.time()
    centered = False
    while time.time() - t0 < timeout:
        try:
            hwnd = _find_launcher_hwnd(keyword)
            if hwnd and _strip_caption(hwnd):
                if not centered:
                    _center_window(hwnd)   # 去掉边框后位置会偏移，首次成功才重新居中
                    centered = True
                if not (getattr(ctypes.windll.user32, "GetWindowLongPtrW", ctypes.windll.user32.GetWindowLongW)(hwnd, _GWL_STYLE) & _STRIP):
                    return
        except Exception:
            pass
        time.sleep(0.2)


def _guard_window_style(keyword, interval=0.5):
    """守护线程，干三件事：
    1. 标题栏偶尔会被 WinForms / WebView2 重新加回来（"有时候冒出标题栏"），持续盯防去掉；
    2. 不再重新居中（否则会把用户挪动的窗口拽回中央）；
    3. 最小化再还原时，WinForms 重建窗口会把标题栏加回来并把窗口挪下去一截 ——
       还原瞬间按记忆的位置强制归位，所以还原后回到原位（居中或用户拖到的地方）。
    """
    if not IS_WIN:
        return
    time.sleep(2.5)   # 先让启动去标题栏稳定下来
    while True:
        try:
            hwnd = _find_launcher_hwnd(keyword)
            if hwnd:
                import ctypes
                u = ctypes.windll.user32
                iconic = bool(u.IsIconic(hwnd))
                zoomed = bool(u.IsZoomed(hwnd))
                if not iconic and not zoomed:
                    if _WAS_ICONIC[0]:
                        # 刚从最小化还原：先按记忆位置钉回去，再去标题栏
                        rc = _WINDOW_RECT.get(keyword)
                        if rc:
                            _set_window_rect(hwnd, rc)
                    _strip_caption(hwnd)
                    cur = _get_window_rect(hwnd)
                    if cur:
                        _WINDOW_RECT[keyword] = cur
                _WAS_ICONIC[0] = iconic
        except Exception:
            pass
        time.sleep(interval)


def _center_window(hwnd):
    """把窗口移到屏幕工作区中央（CenterScreen 有 DPI 偏移，这里手动居中）"""
    try:
        import ctypes
        from ctypes import wintypes
        u = ctypes.windll.user32
        r = wintypes.RECT()
        if not u.SystemParametersInfoW(0x0030, 0, ctypes.byref(r), 0):   # SPI_GETWORKAREA
            return
        wr = wintypes.RECT()
        if not u.GetWindowRect(hwnd, ctypes.byref(wr)):
            return
        w = wr.right - wr.left
        h = wr.bottom - wr.top
        x = r.left + max(0, (r.right - r.left - w) // 2)
        y = r.top + max(0, (r.bottom - r.top - h) // 2)
        u.SetWindowPos(hwnd, 0, x, y, 0, 0, 0x0001 | 0x0004)   # NOSIZE | NOZORDER
    except Exception:
        pass


def _round_corners(hwnd):
    """Win11 去掉窗口边框后会变直角，用 DWM 加回圆角（Win10 上静默失败）"""
    try:
        import ctypes
        dwm = ctypes.windll.dwmapi
        DWMWA_WINDOW_CORNER_PREFERENCE = 33
        DWMWCP_ROUND = 2
        pref = ctypes.c_int(DWMWCP_ROUND)
        dwm.DwmSetWindowAttribute(hwnd, DWMWA_WINDOW_CORNER_PREFERENCE,
                                  ctypes.byref(pref), ctypes.sizeof(pref))
    except Exception:
        pass


class _UiApi:
    """暴露给前端 JS 的原生窗口操作（走 pywebview 桥接，不依赖 HTTP fetch）"""

    def shutdown(self):
        """点 ✕ 直接关：销毁窗口 → webview.start 返回 → main 里退出"""
        w = UI_WINDOW[0]
        if w is not None:
            try:
                w.destroy()
            except Exception:
                pass

    def minimize(self):
        w = UI_WINDOW[0]
        if w is not None:
            try:
                w.minimize()
            except Exception:
                pass


def run_ui(port):
    """用内嵌 WebView2 组件显示前端（不再是借 Edge 浏览器当窗口）"""
    # 模块导入阶段已在后台预加载过，这里通常是缓存命中；没命中时 import 会等预加载完成
    _startup_mark("run_ui_enter")
    import webview
    url = "http://127.0.0.1:%d/" % port
    icon = os.path.join(BASE, "图标.ico")
    if not os.path.isfile(icon):
        icon = os.path.join(os.path.dirname(BASE), "图标.ico")
    if not os.path.isfile(icon):
        icon = None
    w = webview.create_window(
        APP_NAME, url,
        width=1120, height=740,
        resizable=True,          # 普通窗口：保留最小化/最大化，标题栏由 _fix_window_style 去掉
        easy_drag=False,         # 不用整页拖动，避免干扰按钮/输入框/列表滚动
        hidden=True,                 # 先隐藏，页面加载完成再显示（中间由启动画面兜住）
        background_color="#121722",
        js_api=_UiApi(),         # 前端点 ✕ 走这个桥接销毁窗口，绕开 fetch 的坑
    )
    UI_WINDOW[0] = w
    _startup_mark("window_created")

    def _show_main():
        if os.environ.get("YSXM_HIDDEN") == "1":
            return
        # 显示前把标题栏 / 位置一次处理好，避免用户看到「左上角 → 移回中间 → 缩小」
        try:
            hwnd = _find_launcher_hwnd(APP_NAME)
            if hwnd:
                _strip_caption(hwnd)
                _center_window(hwnd)
        except Exception:
            pass
        try:
            w.show()
        except Exception:
            pass
        MAIN_WINDOW_SHOWN.set()
        threading.Thread(target=_close_splash_when_ready, name="splash-close", daemon=True).start()

    def _on_shown():
        # 注意：hidden=True 时 pywebview 也可能触发 shown，不能在这里关启动画面，
        # 否则页面还没加载完就露出白板。只在 page_loaded / _show_main 里关。
        _startup_mark("window_shown")

    def _on_loaded():
        _startup_mark("page_loaded")
        if os.environ.get("YSXM_AUTO_CLOSE") == "1":
            _close_splash()
            threading.Timer(0.4, w.destroy).start()
            return
        # 页面已加载：显示主窗口并撤掉启动画面；给 WebView 一帧时间上屏
        threading.Timer(0.08, _show_main).start()

    try:
        w.events.shown += _on_shown
        w.events.loaded += _on_loaded
    except Exception:
        pass
    # 去标题栏但保留最小化/最大化，点任务栏图标能最小化/还原
    threading.Thread(target=_fix_window_style, args=(APP_NAME,), daemon=True).start()
    # 守护线程：标题栏偶尔会被重新加回来，持续盯防去掉（否则有时候会冒出系统标题栏）
    threading.Thread(target=_guard_window_style, args=(APP_NAME,), daemon=True).start()
    _startup_mark("webview_start")
    threading.Timer(15.0, _show_main).start()   # 极端情况兜底，别让窗口一直藏着
    try:
        webview.start(gui="edgechromium", icon=icon)   # 任务栏图标：传完整 ico，避免默认提取 16×16 小图发糊
    finally:
        _close_splash()
        _startup_mark("webview_exit")


def build_id():
    """用可执行文件（或源码）的修改时间当构建号，用于识别新旧实例"""
    try:
        p = sys.executable if getattr(sys, "frozen", False) else os.path.abspath(__file__)
        return int(os.path.getmtime(p))
    except Exception:
        return 0


BUILD_ID = build_id()

LAST_REQ = [time.time()]
CUR_PORT = [0]
NET_STATE = {"ts": 0.0, "online": True}


def net_status(force=False, timeout=4):
    """检测外网是否可用（结果缓存 60 秒）。只用于给界面提示，不影响本地启动"""
    now = time.time()
    if not force and now - NET_STATE["ts"] < 60:
        return {"online": NET_STATE["online"], "checked": int(NET_STATE["ts"])}
    online = False
    try:
        net.http_get("https://launchermeta.mojang.com/mc/game/version_manifest_v2.json",
                     timeout=timeout, retries=1)
        online = True
    except Exception:
        try:
            net.http_get("https://bmclapi2.bangbang93.com/mc/game/version_manifest_v2.json",
                         timeout=timeout, retries=1, use_mirror="official")
            online = True
        except Exception:
            online = False
    NET_STATE.update({"ts": now, "online": online})
    return {"online": online, "checked": int(now)}


def _touch():
    LAST_REQ[0] = time.time()


def shutdown_now(reason=""):
    """干净退出：关掉服务和所有线程"""
    try:
        release_lock()
    except Exception:
        pass
    try:
        if reason:
            print("[退出] %s" % reason)
    except Exception:
        pass
    time.sleep(0.2)
    os._exit(0)


def _idle_watch():
    """兜底：长时间没有任何界面请求，也退出"""
    while True:
        time.sleep(20)
        try:
            idle = time.time() - LAST_REQ[0]
            if idle > 300:
                running = launch_mod.running_info()
                if running and any(v.get("running") for v in running.values()):
                    continue
                shutdown_now("超过 5 分钟无界面请求")
        except Exception:
            pass


def probe_instance(port):
    """探测端口上是不是我们的服务，返回 ping 数据"""
    import urllib.request as _u
    try:
        op = _u.build_opener(_u.ProxyHandler({}))     # 本地请求必须绕开系统代理
        with op.open("http://127.0.0.1:%d/api/ping" % port, timeout=1.5) as r:
            data = json.loads(r.read().decode("utf-8", "replace"))
        return data if data.get("ok") else None
    except Exception:
        return None


def already_running(port):
    try:
        with socket.create_connection(("127.0.0.1", port), timeout=1) as s:
            s.sendall(b"GET /api/ping HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n")
            data = s.recv(200)
            return b"YunShenXiYueMing" in data or b"\xe4\xba\x91" in data or b"ok" in data
    except Exception:
        return False


def main():
    ensure_dir(LOG_DIR)
    ensure_dir(GAME_ROOT)
    ensure_dir(INSTANCE_ROOT)
    base_port = int(os.environ.get("YSXM_PORT") or 24876)
    port = base_port
    httpd = None

    # —— 只允许一个启动器在跑 ——
    if os.environ.get("YSXM_NEW_INSTANCE") != "1":
        # 1) 文件锁挡住「同时双击两次」这种并发启动
        if not acquire_lock():
            for _ in range(40):
                time.sleep(0.25)
                ex = find_existing(base_port)
                if ex:
                    focus_existing(ex[0])
                    return
            # 一直等不到，多半是刚才那个已经退了，再抢一次锁
            acquire_lock()
        # 2) 已经有一个在跑：把它的窗口弹出来，绝不新开第二个
        ex = find_existing(base_port)
        if ex:
            p0, info = ex
            if info.get("build") == BUILD_ID:
                focus_existing(p0)
                release_lock()
                return
            # 版本不一样（比如刚换了新 exe）：先请旧的退出，新版本接管
            request_shutdown(p0)
            for _ in range(30):
                time.sleep(0.2)
                if not probe_instance(p0):
                    break
            if probe_instance(p0):
                focus_existing(p0)      # 旧的不肯退，那就继续用它，也不开第二个
                release_lock()
                return

    if os.environ.get("YSXM_NO_UI") != "1" and os.environ.get("YSXM_HIDDEN") != "1":
        # 冷启动超过 1.1 秒才弹原生启动画面；主窗口一显示立即关闭
        threading.Thread(target=_splash_watch, name="splash-watch", daemon=True).start()

    for p in range(base_port, base_port + 20):
        try:
            httpd = QuietServer(("127.0.0.1", p), Handler)
            port = p
            break
        except OSError:
            continue
    if httpd is None:
        raise RuntimeError("没有可用端口")
    CUR_PORT[0] = port
    if os.environ.get("YSXM_NEW_INSTANCE") != "1":
        write_lock(port)

    print("%s %s 已启动: http://127.0.0.1:%d" % (APP_NAME, VERSION, port))
    threading.Thread(target=_idle_watch, daemon=True).start()
    if os.environ.get("YSXM_NO_UI") != "1":
        # HTTP 服务放到后台线程，主线程跑 WebView2 原生窗口（webview.start 必须主线程）
        threading.Thread(target=httpd.serve_forever, daemon=True).start()
        run_ui(port)
        # 窗口关闭：游戏若还在跑就只提示，否则退出启动器
        try:
            ri = launch_mod.running_info()
            if ri and any(v.get("running") for v in ri.values()):
                print("[退出] 窗口已关闭（游戏仍在运行）")
        except Exception:
            pass
        shutdown_now("窗口已关闭")
        return
    try:
        httpd.serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    try:
        main()
    except Exception as e:
        from core.util import msgbox
        msgbox("Voxel Launcher 启动失败", "%s\n\n%s" % (e, traceback.format_exc()[-800:]), error=True)
        raise
