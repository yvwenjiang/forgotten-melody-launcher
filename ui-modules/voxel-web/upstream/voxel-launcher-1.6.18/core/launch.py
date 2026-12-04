# -*- coding: utf-8 -*-
"""启动参数构建与游戏进程管理"""
import os
import re
import sys
import json
import time
import shlex
import threading
import subprocess

from . import mojang
from . import util
from .util import GAME_ROOT, ensure_dir, auto_memory, total_memory_mb, LOG_DIR, IS_WIN

CREATE_NO_WINDOW = 0x08000000 if IS_WIN else 0
_running = {}   # inst_id -> {proc, started, log_path}
_lock = threading.Lock()


def _subst(s, ctx):
    if not isinstance(s, str):
        return s
    for k, v in ctx.items():
        s = s.replace("${%s}" % k, "" if v is None else str(v))
    return s


def _external_library_roots(inst):
    """实例自身 .minecraft 下的 libraries 目录（PCL2 / 官方启动器导入的实例）。

    这些启动器把 Forge/NeoForge 的运行时 jar 放在自己的 libraries 下，
    而导入时我们只把版本 json + 常用库搬到了数据目录，Forge 运行时 jar 往往没搬全。
    """
    roots = []
    gd = (inst.get("gameDir") or "").strip()
    if not gd:
        return roots
    cands = [os.path.join(gd, "libraries")]
    # 兼容 gameDir 被填成 versions/<版本名> 的情况：往上两层才是 .minecraft
    up = os.path.dirname(os.path.dirname(gd))
    if up and up != gd:
        cands.append(os.path.join(up, "libraries"))
    ours = os.path.normcase(os.path.abspath(mojang.LIBRARIES_DIR))
    for c in cands:
        ac = os.path.normcase(os.path.abspath(c))
        if ac != ours and os.path.isdir(c) and c not in roots:
            roots.append(c)
    return roots


def _forge_runtime_rel(meta):
    """Forge 1.17+ 运行时按 libraryDirectory 拼 fmlcore 路径，返回其相对路径。

    版本串取自 net.minecraftforge:fmlloader:<ver>（与 fmlcore 目录名一致）。
    非 Forge 版本返回 None，走原来的逻辑。
    """
    ver = None
    for lib in meta.get("libraries") or []:
        parts = (lib.get("name") or "").split(":")
        if len(parts) >= 3 and parts[0] == "net.minecraftforge" and parts[1] == "fmlloader":
            ver = parts[2]
            break
    if not ver:
        return None
    return os.path.join("net", "minecraftforge", "fmlcore", ver,
                        "fmlcore-%s.jar" % ver)


def _library_root_for(inst, meta):
    """决定 ${library_directory} 指向哪：优先自己的数据目录，缺 Forge 运行时 jar 时
    改用实例自身的 libraries（否则 Forge 会报 Invalid paths argument / contained no existing paths）。"""
    ours = mojang.LIBRARIES_DIR
    rel = _forge_runtime_rel(meta)
    if not rel:
        return ours
    if os.path.isfile(os.path.join(ours, rel)):
        return ours
    for root in _external_library_roots(inst):
        if os.path.isfile(os.path.join(root, rel)):
            return root
    return ours


def build_context(inst, account, meta, java_path):
    version_id = inst.get("versionId") or inst.get("mcVersion")
    # 版本隔离（PCL2 布局）：--gameDir 必须指到 versions/<版本名>，
    # 否则游戏会去读 .minecraft 根目录，玩家在这个版本里的存档/模组会「消失」
    gamedir = util.effective_game_dir(inst["gameDir"], version_id)
    ensure_dir(gamedir)
    assets_index = (meta.get("assetIndex") or {}).get("id") or meta.get("assets") or version_id
    mem = inst.get("memoryMB")
    if not mem or inst.get("autoMemory"):
        mem = auto_memory(total_memory_mb()[0])
    acc_type = "msa" if (account and account.get("type") == "microsoft") else "legacy"
    return {
        "auth_player_name": (account or {}).get("name", "Player"),
        "version_name": version_id,
        "game_directory": gamedir,
        "assets_root": mojang.ASSETS_DIR,
        "game_assets": os.path.join(mojang.ASSETS_DIR, "virtual", assets_index or "legacy"),
        "assets_index_name": assets_index,
        "auth_uuid": (account or {}).get("uuid", "0" * 32),
        "auth_access_token": (account or {}).get("accessToken", "0"),
        "auth_session": "token:%s:%s" % ((account or {}).get("accessToken", "0"),
                                         (account or {}).get("uuid", "0" * 32)),
        "auth_xuid": (account or {}).get("xuid", ""),
        "clientid": (account or {}).get("clientId", ""),
        "user_type": acc_type,
        "user_properties": "{}",
        "version_type": meta.get("type", "release"),
        "natives_directory": os.path.join(mojang.VERSIONS_DIR, version_id, "natives"),
        "launcher_name": "YunShenXiYueMing",
        "launcher_version": "1.0.0",
        "classpath": "",
        "classpath_separator": os.pathsep,
        "library_directory": _library_root_for(inst, meta),
        "resolution_width": 1280,
        "resolution_height": 720,
        "_mem": mem,
    }


def _has_patched_client(meta):
    """Forge 1.17+ / NeoForge 会在 libraries 里放打好补丁的 client（srg / extra）。
    这种版本下原版 jar 绝对不能进 classpath，否则会变成自动模块
    （_1._20._1）跟 minecraft 模块抢包名，抛 ResolutionException 直接退出。"""
    for lib in meta.get("libraries") or []:
        name = (lib.get("name") or "").lower()
        if name.startswith("net.minecraft:client:"):
            return True
        art = ((lib.get("downloads") or {}).get("artifact") or {})
        p = (art.get("path") or "").replace("\\", "/").lower()
        if p.startswith("net/minecraft/client/"):
            return True
    mc = (meta.get("mainClass") or "")
    return mc.endswith("bootstraplauncher.BootstrapLauncher")


def build_classpath(inst, meta):
    version_id = inst.get("versionId") or inst.get("mcVersion")
    feat = {"is_demo_user": False, "has_custom_resolution": False, "has_quick_plays_support": False,
            "is_quick_play_singleplayer": False, "is_quick_play_multiplayer": False,
            "is_quick_play_realms": False}
    jars = []
    seen = set()
    ext_roots = _external_library_roots(inst)
    for lib in meta.get("libraries") or []:
        if not mojang.rules_allow(lib.get("rules"), feat):
            continue
        if not (lib.get("downloads") or {}).get("artifact") and lib.get("natives"):
            continue  # 纯 native 库不进 classpath
        p = mojang.library_path(lib)
        if not p:
            continue
        # 数据目录里没有的库，去实例自身 .minecraft/libraries 找（导入的外部版本）
        if not os.path.isfile(p) and ext_roots:
            rel = os.path.relpath(p, mojang.LIBRARIES_DIR)
            for root in ext_roots:
                alt = os.path.join(root, rel)
                if os.path.isfile(alt):
                    p = alt
                    break
        key = os.path.basename(p).lower()
        if key in seen:
            continue
        seen.add(key)
        jars.append(p)
    cj = mojang.resolve_client_jar(version_id)
    if not _has_patched_client(meta):
        jars.append(cj)
    return os.pathsep.join(jars), cj


def supports_quick_play(mc_version):
    """Mojang 从 23w14a / 正式版 1.20 起才支持 --quickPlay*。

    1.19 及更早只有 --server 直连服务器，没有「跳过主菜单直达单人世界」
    的官方办法（除非装 Mod），所以老版本必须灰掉这个功能。
    """
    nums = [int(x) for x in re.findall(r"\d+", str(mc_version or ""))[:3]]
    while len(nums) < 3:
        nums.append(0)
    return tuple(nums) >= (1, 20, 0)


def build_command(inst, account, settings, java_path, meta=None, quick_play=None):
    version_id = inst.get("versionId") or inst.get("mcVersion")
    meta = meta or mojang.load_meta(version_id)
    ctx = build_context(inst, account, meta, java_path)
    cp, client_jar = build_classpath(inst, meta)
    ctx["classpath"] = cp

    feat = {"is_demo_user": False, "has_custom_resolution": False, "has_quick_plays_support": False,
            "is_quick_play_singleplayer": False, "is_quick_play_multiplayer": False,
            "is_quick_play_realms": False}
    mem = ctx["_mem"]
    xms = max(512, min(mem // 2, 4096))

    jvm = [java_path]
    jvm += ["-Xmx%dM" % mem, "-Xms%dM" % xms]
    jvm += ["-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8"]
    jvm += ["-Dminecraft.launcher.brand=%s" % ctx["launcher_name"],
            "-Dminecraft.launcher.version=%s" % ctx["launcher_version"]]
    jvm += ["-Djava.library.path=%s" % ctx["natives_directory"]]
    jvm += ["-Dminecraft.applet.TargetDirectory=%s" % ctx["game_directory"]]

    # 版本 json 自带的 jvm 参数（去掉其中的 -cp，classpath 由我们统一构建）
    args_obj = meta.get("arguments") or {}
    raw_jvm = []
    for a in args_obj.get("jvm") or []:
        if isinstance(a, dict):
            if not mojang.rules_allow(a.get("rules"), feat):
                continue
            a = a.get("value")
            if isinstance(a, list):
                raw_jvm += [_subst(x, ctx) for x in a]
            elif a:
                raw_jvm.append(_subst(a, ctx))
        else:
            raw_jvm.append(_subst(a, ctx))
    skip = False
    for x in raw_jvm:
        if skip:
            skip = False
            continue
        if x in ("-cp", "-classpath", "--class-path"):
            skip = True
            continue
        jvm.append(x)

    # log4j 配置
    lg = (meta.get("logging") or {}).get("client")
    if lg:
        fid = (lg.get("file") or {}).get("id")
        if fid:
            jvm.append("-Dlog4j.configurationFile=%s" % os.path.join(mojang.ASSETS_DIR, "log_configs", fid))

    # 用户自定义 JVM 参数
    jvm.append("-Dfml.ignoreInvalidMinecraftCertificates=true")
    jvm.append("-Dfml.ignorePatchDiscrepancies=true")
    user_jvm = (inst.get("extraJvmArgs") or "").strip() or (settings.get("jvmArgs") or "").strip()
    if user_jvm:
        try:
            jvm += shlex.split(user_jvm)
        except Exception:
            jvm += user_jvm.split()

    game = []
    if meta.get("minecraftArguments"):
        try:
            legacy = shlex.split(meta["minecraftArguments"])
        except Exception:
            legacy = meta["minecraftArguments"].split()
        game = [_subst(x, ctx) for x in legacy]
    else:
        for a in args_obj.get("game") or []:
            if isinstance(a, dict):
                if not mojang.rules_allow(a.get("rules"), feat):
                    continue
                a = a.get("value")
                if isinstance(a, list):
                    game += [_subst(x, ctx) for x in a]
                elif a:
                    game.append(_subst(a, ctx))
            else:
                game.append(_subst(a, ctx))

    # Quick Play（MC 1.20+）：把参数追加在 game 参数最后。
    # --quickPlaySingleplayer 不带值时游戏会自己进「最近游玩的世界」，
    # 所以省略 target 的情况必须保证它后面没有别的参数。
    if isinstance(quick_play, dict) and quick_play.get("mode"):
        mode = quick_play.get("mode")
        target = str(quick_play.get("target") or "").strip()
        if mode == "singleplayer":
            game.append("--quickPlaySingleplayer")
            if target:
                game.append(target)
        elif mode == "multiplayer" and target:
            game += ["--quickPlayMultiplayer", target]

    main_class = meta.get("mainClass")
    if not main_class:
        raise RuntimeError("版本信息缺少 mainClass，可能安装不完整")
    cmd = jvm + ["-cp", cp, main_class] + game
    return cmd, ctx


def start_game(inst, account, settings, java_path, meta=None, quick_play=None):
    version_id = inst.get("versionId") or inst.get("mcVersion")
    ensure_dir(os.path.join(mojang.VERSIONS_DIR, version_id, "natives"))
    cmd, ctx = build_command(inst, account, settings, java_path, meta, quick_play)
    ensure_dir(LOG_DIR)
    # 文件名带毫秒 + 冲突兜底：同一秒内重复点启动也不会「文件已存在」
    stamp = time.strftime("%m%d-%H%M%S") + "-%03d" % (int(time.time() * 1000) % 1000)
    log_path = os.path.join(LOG_DIR, "game-%s-%s.log" % (version_id, stamp))
    n = 2
    while os.path.exists(log_path):
        log_path = os.path.join(LOG_DIR, "game-%s-%s-%d.log" % (version_id, stamp, n))
        n += 1
    env = dict(os.environ)
    env.pop("JAVA_TOOL_OPTIONS", None)
    env.pop("_JAVA_OPTIONS", None)
    ensure_dir(os.path.dirname(log_path))
    logf = open(log_path, "ab", buffering=0)
    proc = subprocess.Popen(
        cmd, cwd=util.effective_game_dir(inst["gameDir"], version_id), env=env,
        stdout=logf, stderr=subprocess.STDOUT,
        creationflags=CREATE_NO_WINDOW if IS_WIN else 0,
        bufsize=0,
    )
    with _lock:
        _running[inst["id"]] = {"proc": proc, "started": time.time(), "log": log_path,
                                "version": version_id, "cmd": cmd, "logf": logf}
    threading.Thread(target=_watch, args=(inst["id"], proc), daemon=True).start()
    return proc, log_path, ctx


def _watch(inst_id, proc):
    code = proc.wait()
    with _lock:
        info = _running.get(inst_id)
        if info:
            info["exitCode"] = code
            info["ended"] = time.time()
    time.sleep(0)
    return code


def is_running(inst_id):
    with _lock:
        info = _running.get(inst_id)
        if not info:
            return False
        return info["proc"].poll() is None


def stop_game(inst_id):
    with _lock:
        info = _running.get(inst_id)
    if not info:
        return False
    p = info["proc"]
    if p.poll() is not None:
        # 游戏其实已经退出了，只是界面还没刷新 —— 顺手把记录清掉
        with _lock:
            _running.pop(inst_id, None)
        return False
    try:
        # 用户主动停止会产生非零退出码，标记一下，别把它当崩溃弹分析
        with _lock:
            info["userStopped"] = True
        p.terminate()
        try:
            p.wait(timeout=8)
        except Exception:
            p.kill()
        return True
    except Exception:
        return False


def running_info():
    """返回各实例的运行状态。已经结束超过 2 分钟的记录会被丢掉，
    避免界面上一直留着一个"曾经运行过"的壳。"""
    out = {}
    now = time.time()
    with _lock:
        for iid, info in list(_running.items()):
            ended = info.get("ended")
            if ended is not None and now - ended > 120 and info["proc"].poll() is not None:
                _running.pop(iid, None)
        items = list(_running.items())
    for iid, info in items:
        running = info["proc"].poll() is None
        out[iid] = {
            "running": running,
            "pid": info["proc"].pid,
            "started": info["started"],
            "log": info["log"],
            "exitCode": info.get("exitCode"),
            "ended": info.get("ended"),
            "userStopped": bool(info.get("userStopped")),
            "elapsed": int((info.get("ended") or time.time()) - info["started"]),
        }
    return out


def tail_log(path, n=200):
    try:
        with open(path, "rb") as f:
            data = f.read()[-120000:]
        lines = data.decode("utf-8", "replace").splitlines()
        return lines[-n:]
    except Exception:
        return []
