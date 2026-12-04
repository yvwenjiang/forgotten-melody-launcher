# -*- coding: utf-8 -*-
"""模组加载器：Fabric / Quilt / Forge / NeoForge 安装"""
import os
import re
import json
import time
import shutil
import zipfile
import tempfile
import subprocess
import threading

from . import net, mojang
from .util import ensure_dir, write_json, read_json, GAME_ROOT, human_size, IS_WIN

FABRIC_META = "https://meta.fabricmc.net"
QUILT_META = "https://meta.quiltmc.org"
# 版本清单也走多源：官方优先（更新快），镜像兜底（国内可达）
FORGE_METAS = [
    "https://maven.minecraftforge.net/net/minecraftforge/forge/maven-metadata.xml",
    "https://bmclapi2.bangbang93.com/maven/net/minecraftforge/forge/maven-metadata.xml",
]
FORGE_META = FORGE_METAS[0]
FORGE_MAVENS = [
    "https://maven.minecraftforge.net",
    "https://bmclapi2.bangbang93.com/maven",
    "https://files.minecraftforge.net/maven",
]
NEOFORGE_METAS = [
    "https://bmclapi2.bangbang93.com/maven/net/neoforged/neoforge/maven-metadata.xml",
    "https://maven.neoforged.net/releases/net/neoforged/neoforge/maven-metadata.xml",
]
NEOFORGE_META = NEOFORGE_METAS[0]
NEOFORGE_MAVENS = [
    "https://bmclapi2.bangbang93.com/maven",
    "https://maven.neoforged.net/releases",
]

# 安装器内部下依赖用的 maven 镜像（官方 maven.neoforged.net 在国内经常连不上，
# 走 BMCLAPI 的 maven 镜像；NeoForge / Forge 安装器都支持 --mirror）
INSTALLER_MIRROR = "https://bmclapi2.bangbang93.com/maven/"

# BMCLAPI 的「按 MC 版本查 Forge」接口：几十 KB，比 4MB 的 maven 清单快得多也稳得多
FORGE_API = "https://bmclapi2.bangbang93.com/forge/minecraft/%s"
_forge_api_cache = {}       # mc_version -> (ts, list)
FORGE_API_TTL = 900

LOADERS = [
    {"id": "vanilla", "name": "原版 (Vanilla)", "desc": "官方纯净版，无需加载器"},
    {"id": "fabric", "name": "Fabric", "desc": "轻量、更新快，适合性能模组与最新版本"},
    {"id": "forge", "name": "Forge", "desc": "模组数量最多，大型整合包首选"},
    {"id": "neoforge", "name": "NeoForge", "desc": "Forge 社区分支，1.20.2+ 主流选择"},
    {"id": "quilt", "name": "Quilt", "desc": "Fabric 分支，兼容大部分 Fabric 模组"},
]


def _xml_versions(xml):
    return re.findall(r"<version>([^<]+)</version>", xml or "")


META_CACHE = os.path.join(GAME_ROOT, "cache", "meta")
_meta_mem = {}   # name -> (text, ts)
META_TTL = 900   # 15 分钟内复用内存结果


def _fetch_meta_all(name, urls, timeout=10):
    """并行抓取所有源的版本清单并合并；带内存 + 磁盘缓存（15 分钟）"""
    ensure_dir(META_CACHE)
    now = time.time()
    if name in _meta_mem and now - _meta_mem[name][1] < META_TTL:
        return _meta_mem[name][0]
    cache_file = os.path.join(META_CACHE, name + ".xml")
    if os.path.isfile(cache_file) and now - os.path.getmtime(cache_file) < META_TTL:
        try:
            txt = open(cache_file, encoding="utf-8").read()
            if len(re.findall(r"<version>", txt)) >= 20:
                _meta_mem[name] = (txt, now)
                return txt
        except Exception:
            pass

    texts = []
    lock = threading.Lock()

    def _get(u):
        try:
            txt = net.http_get(u, timeout=timeout, retries=1, use_mirror="official")
            # 必须是完整文件：截断的清单会漏掉大量版本（比如 1.20.1 整个消失）
            if not txt or "</versioning>" not in txt or "<version>" not in txt:
                return
            if len(re.findall(r"<version>", txt)) < 20:
                return
            with lock:
                texts.append(txt)
        except Exception:
            pass

    threads = [threading.Thread(target=_get, args=(u,), daemon=True) for u in urls]
    t0 = time.time()
    for t in threads:
        t.start()
    # 拿到第一个源后再给 3 秒，避免被不可达的域名拖住
    while time.time() - t0 < timeout + 2:
        if texts and (time.time() - t0 > 3.0 or not any(t.is_alive() for t in threads)):
            break
        time.sleep(0.15)

    if not texts:
        if os.path.isfile(cache_file):
            try:
                txt = open(cache_file, encoding="utf-8").read()
                _meta_mem[name] = (txt, now)
                return txt
            except Exception:
                pass
        raise RuntimeError("版本清单源均不可达")

    merged = "<versions>" + "".join(
        "<version>%s</version>" % v
        for v in sorted(set(re.findall(r"<version>([^<]+)</version>", "".join(texts))))) + "</versions>"
    try:
        with open(cache_file, "w", encoding="utf-8") as f:
            f.write(merged)
    except Exception:
        pass
    _meta_mem[name] = (merged, now)
    return merged


def _ver_tuple(v):
    return [int(p) if p.isdigit() else 0 for p in re.split(r"[.\-]", str(v))]


def _forge_by_api(mc_version):
    """按 MC 版本直查 Forge 构建列表（快、小），失败返回空列表"""
    now = time.time()
    hit = _forge_api_cache.get(mc_version)
    if hit and now - hit[0] < FORGE_API_TTL:
        return list(hit[1])
    try:
        arr = net.http_get_json(FORGE_API % mc_version, timeout=15)
    except Exception:
        return []
    out = []
    for it in arr or []:
        v = it.get("version")
        if not v:
            continue
        out.append({"version": v, "full": "%s-%s" % (mc_version, v), "stable": True})
    out.sort(key=lambda x: _ver_tuple(x["version"]), reverse=True)
    if out:
        _forge_api_cache[mc_version] = (now, out)
    return list(out)


def loader_versions(loader, mc_version, limit=40):
    """获取某加载器在指定 MC 版本下可用的版本列表"""
    loader = (loader or "vanilla").lower()
    if loader == "vanilla":
        return [{"version": mc_version, "stable": True}]
    try:
        if loader == "fabric":
            arr = net.http_get_json("%s/v2/versions/loader/%s" % (FABRIC_META, mc_version), timeout=20)
            out = []
            for it in arr or []:
                l = it.get("loader") or {}
                out.append({"version": l.get("version"), "stable": bool(l.get("stable"))})
            return [x for x in out if x["version"]][:limit]

        if loader == "quilt":
            arr = net.http_get_json("%s/v3/versions/loader/%s" % (QUILT_META, mc_version), timeout=20)
            out = []
            for it in arr or []:
                l = it.get("loader") or {}
                out.append({"version": l.get("version"), "stable": True})
            return [x for x in out if x["version"]][:limit]

        if loader == "forge":
            api = _forge_by_api(mc_version)
            if api:
                return api[:limit]
            xml = _fetch_meta_all("forge-metadata", FORGE_METAS)
            allv = _xml_versions(xml)
            if len(allv) < 20:
                raise RuntimeError("没拿到 Forge 版本清单（网络或镜像异常），请稍后重试")
            vers = [v for v in allv if v.startswith(mc_version + "-")]
            if not vers:
                # 少数版本用的是别的分隔符，宽松再找一次
                pat = re.compile(r"^%s[._-]" % re.escape(mc_version))
                vers = [v for v in allv if pat.match(v)]
            out = [{"version": v.split("-", 1)[1], "full": v, "stable": True} for v in vers]
            out.sort(key=lambda x: [int(p) if p.isdigit() else 0
                                    for p in re.split(r"[.\-]", x["version"])], reverse=True)
            return out[:limit]

        if loader == "neoforge":
            # NeoForge 从 1.20.2 才开始有，早期版本直接返回空
            try:
                _t = tuple(int(x) for x in re.findall(r"\d+", mc_version)[:3])
                if _t and _t < (1, 20, 2):
                    return []
            except Exception:
                pass
            # 版本号与 MC 对应：1.20.4 -> 20.4.x，1.21.1 -> 21.1.x
            parts = mc_version.split(".")
            prefix = ("%s.%s." % (parts[1], parts[2])) if len(parts) >= 3 else ("%s." % parts[1])
            xml = _fetch_meta_all("neoforge-metadata", NEOFORGE_METAS)
            allv = _xml_versions(xml)
            if len(allv) < 20:
                raise RuntimeError("没拿到 NeoForge 版本清单（网络或镜像异常），请稍后重试")
            vers = [v for v in allv if v.startswith(prefix)]
            out = [{"version": v, "full": v, "stable": True} for v in vers]
            out.sort(key=lambda x: [int(p) if p.isdigit() else 0
                                    for p in x["version"].split(".")], reverse=True)
            return out[:limit]
    except Exception as e:
        raise RuntimeError("获取 %s 版本列表失败：%s" % (loader, e))
    return []


def _profile_install_version_json(mc_version, loader, loader_version, task=None):
    """从 meta 获取 profile json 并写入 versions 目录，返回 versionId"""
    if loader == "fabric":
        url = "%s/v2/versions/loader/%s/%s/profile/json" % (FABRIC_META, mc_version, loader_version)
    elif loader == "quilt":
        url = "%s/v3/versions/loader/%s/%s/profile/json" % (QUILT_META, mc_version, loader_version)
    else:
        raise ValueError("不支持的加载器: %s" % loader)
    data = net.http_get_json(url, timeout=30)
    vid = "%s-%s-%s" % (mc_version, loader, loader_version)
    data["id"] = vid
    p = os.path.join(mojang.VERSIONS_DIR, vid, vid + ".json")
    ensure_dir(os.path.dirname(p))
    write_json(p, data)
    if task:
        task.log("已写入 %s 版本描述文件" % vid)
    return vid


def _ensure_launcher_profiles(game_dir):
    p = os.path.join(game_dir, "launcher_profiles.json")
    if not os.path.isfile(p):
        write_json(p, {
            "profiles": {}, "settings": {"enableSnapshots": False},
            "version": 3,
        })


def _run_java(args, cwd, task, timeout=900):
    """跑安装器 / java 命令。取消时立刻杀进程，不再傻等它自己跑完"""
    cmd = args
    if task:
        task.log("执行：" + " ".join('"%s"' % a if " " in a else a for a in cmd[:4]) + " ...")
    flags = 0x08000000 if IS_WIN else 0
    p = subprocess.Popen(cmd, cwd=cwd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                         creationflags=flags, bufsize=0)
    tail = []
    start = time.time()
    killed = False
    while True:
        if task is not None and task.cancelled() and not killed:
            killed = True
            try:
                p.kill()
            except Exception:
                pass
        line = p.stdout.readline()
        if not line:
            if p.poll() is not None:
                break
            if time.time() - start > timeout:
                try:
                    p.kill()
                    p.wait(timeout=10)
                except Exception:
                    pass
                tail.append("… 安装器超过 %d 秒没结束，已停止" % timeout)
                return -1, tail
            time.sleep(0.05)
            continue
        try:
            txt = line.decode("utf-8", "replace").rstrip()
        except Exception:
            continue
        if not txt.strip():
            continue
        tail.append(txt)
        if len(tail) > 300:
            del tail[:100]
        if task:
            task.log("  " + txt[:300])
    code = p.wait()
    if killed:
        from . import net as _net
        raise _net.Cancelled()
    return code, tail


def _maven_rel(coord):
    """maven 坐标 -> 仓库内相对路径（net.neoforged:neoforge:1.2:all@jar -> net/neoforged/...）"""
    coord = (coord or "").strip().strip("[]")
    if not coord:
        return ""
    ext = "jar"
    if "@" in coord:
        coord, ext = coord.split("@", 1)
    parts = coord.split(":")
    if len(parts) < 3:
        return ""
    group, artifact, version = parts[0], parts[1], parts[2]
    classifier = parts[3] if len(parts) > 3 else ""
    fn = "%s-%s%s.%s" % (artifact, version, ("-" + classifier) if classifier else "", ext)
    return "/".join(group.split(".") + [artifact, version, fn])


def _profile_coords(prof):
    """install_profile.json 里需要的全部 maven 依赖"""
    out = []
    for lib in prof.get("libraries") or []:
        if isinstance(lib, dict) and lib.get("name"):
            out.append(lib["name"])
    for p in prof.get("processors") or []:
        if p.get("jar"):
            out.append(p["jar"])
        for c in p.get("classpath") or []:
            out.append(c)
    for v in (prof.get("data") or {}).values():
        for m in re.findall(r"\[([A-Za-z0-9_.\-]+:[^\]]+)\]", json.dumps(v)):
            out.append(m)
    return out


def _fetch_installer_libs(prof, task, cancel=None):
    """把安装器要用的库全部从国内镜像拉到 libraries/

    官方安装器会自己联网下这些（maven.neoforged.net，国内基本超时），
    先备齐了再让它只做本地补丁步骤。"""
    root = mojang.LIBRARIES_DIR
    todo, seen = [], set()
    for c in _profile_coords(prof):
        rel = _maven_rel(c)
        if not rel or rel in seen:
            continue
        seen.add(rel)
        dest = os.path.join(root, rel.replace("/", os.sep))
        if os.path.isfile(dest) and os.path.getsize(dest) > 0:
            continue
        todo.append((rel, dest))
    if not todo:
        return 0, 0
    if task:
        task.log("补齐安装器依赖 %d 个（走国内镜像）" % len(todo))
    ok = fail = 0
    for i, (rel, dest) in enumerate(todo):
        if cancel is not None and getattr(cancel, "is_set", lambda: False)():
            break
        url = INSTALLER_MIRROR.rstrip("/") + "/" + rel
        try:
            net.download(url, dest, use_mirror="official", retries=2, timeout=60, cancel=cancel)
            ok += 1
        except Exception:
            fail += 1
        if task:
            task.progress(35 + int(22.0 * (i + 1) / len(todo)),
                          "补齐安装器依赖 %d/%d" % (i + 1, len(todo)))
    return ok, fail


def _fetch_mojmaps(prof, mc_version, task, cancel=None):
    """补 client mappings：安装器的 MERGE_MAPPING 要用它，
    官方安装器会自己去 Mojang 下（国内常超时），这里提前放到它期望的位置"""
    moj = (prof.get("data") or {}).get("MOJMAPS") or {}
    rel = _maven_rel(moj.get("client") or "")
    if not rel:
        return False
    dest = os.path.join(mojang.LIBRARIES_DIR, rel.replace("/", os.sep))
    if os.path.isfile(dest) and os.path.getsize(dest) > 1024:
        return True
    if task:
        task.log("补 client mappings（安装器的映射合并要用）")
    cm = {}
    try:
        vjson = os.path.join(mojang.VERSIONS_DIR, mc_version, mc_version + ".json")
        data = read_json(vjson) or {}
        cm = (data.get("downloads") or {}).get("client_mappings") or {}
    except Exception:
        cm = {}
    if not (cm.get("url")):
        try:
            data = net.get_json("https://bmclapi2.bangbang93.com/version/%s/json" % mc_version)
            cm = (data.get("downloads") or {}).get("client_mappings") or {}
        except Exception:
            cm = {}
    if not cm.get("url"):
        return False
    try:
        net.download(cm["url"], dest, sha1=cm.get("sha1"), use_mirror="official",
                     retries=2, timeout=180, cancel=cancel)
        return True
    except Exception as e:
        if task:
            task.log("mappings 下载失败：%s" % str(e)[:120])
        return False


def _patch_installer(src, prof, out_path):
    """复制一份安装器并改写 install_profile.json（去掉 DOWNLOAD_MOJMAPS 处理器）"""
    with zipfile.ZipFile(src) as z:
        with zipfile.ZipFile(out_path, "w", zipfile.ZIP_DEFLATED) as zo:
            for item in z.infolist():
                data = z.read(item.filename)
                if item.filename == "install_profile.json":
                    data = json.dumps(prof, ensure_ascii=False).encode("utf-8")
                zo.writestr(item, data)
    return out_path


def install_forge(mc_version, forge_version, java_path, task=None, neo=False):
    """下载并运行 Forge / NeoForge 安装器"""
    full = "%s-%s" % (mc_version, forge_version)
    if neo:
        fname = "neoforge-%s-installer.jar" % forge_version
        rel = "net/neoforged/neoforge/%s/%s" % (forge_version, fname)
        mavens = NEOFORGE_MAVENS
        vid_guess = "neoforge-%s" % forge_version
    else:
        fname = "forge-%s-installer.jar" % full
        rel = "net/minecraftforge/forge/%s/%s" % (full, fname)
        mavens = FORGE_MAVENS
        vid_guess = "%s-forge-%s" % (mc_version, forge_version)

    # 装过一次就别再跑安装器了（它要联网、还慢）：版本清单在就直接校验补全
    _vjson = os.path.join(mojang.VERSIONS_DIR, vid_guess, vid_guess + ".json")
    _vok = os.path.join(mojang.VERSIONS_DIR, vid_guess, ".ysxm-install-ok")
    if os.path.isfile(_vjson) and os.path.isfile(_vok):
        if task:
            task.log("检测到 %s 已完整安装，跳过安装器，直接校验补全文件" % vid_guess)
        return vid_guess

    cache = os.path.join(GAME_ROOT, "installers")
    ensure_dir(cache)
    dest = os.path.join(cache, fname)
    if not os.path.isfile(dest) or os.path.getsize(dest) < 100000:
        last = None
        # use_mirror=mirror：BMCLAPI 镜像优先，官方兜底（直连 maven.minecraftforge.net 国内很慢）
        cancel = getattr(task, "cancel_event", None) if task else None
        url = mavens[0].rstrip("/") + "/" + rel
        if task:
            task.log("下载安装器：%s" % url)
        try:
            net.download(url, dest,
                         progress=lambda d, t: task and task.progress(
                             10, "下载安装器 %s" % human_size(min(
                                 os.path.getsize(dest) if os.path.isfile(dest) else 0,
                                 t or 0)) if t else "下载安装器"),
                         use_mirror="mirror", retries=3, timeout=90, cancel=cancel)
        except Exception as e:
            for m in mavens:
                u2 = m.rstrip("/") + "/" + rel
                try:
                    net.download(u2, dest, use_mirror="official", retries=2,
                                 timeout=90, cancel=cancel)
                    break
                except Exception as e2:
                    last = e2
            else:
                raise RuntimeError("无法下载 %s 安装器（%s）" % ("NeoForge" if neo else "Forge",
                                                              last or e))

    if task is not None and task.cancelled():
        from . import net as _net
        raise _net.Cancelled()

    mcdir = GAME_ROOT
    _ensure_launcher_profiles(mcdir)
    if task:
        task.progress(35, "运行安装器（可能需要几分钟）")
        task.log("正在运行安装器，请耐心等待…")
    base_args = [java_path, "-jar", dest, "--installClient", mcdir]
    code, tail = 1, []

    # ---- 先走「国内镜像备齐依赖 + 离线跑补丁」这条路（PCL2 也是这么干的）----
    prof = None
    try:
        with zipfile.ZipFile(dest) as z:
            prof = json.loads(z.read("install_profile.json"))
    except Exception:
        prof = None

    if prof and prof.get("processors"):
        try:
            cancel = getattr(task, "cancel_event", None) if task else None
            _fetch_installer_libs(prof, task, cancel)
            _fetch_mojmaps(prof, mc_version, task, cancel)
            prof["processors"] = [p for p in (prof.get("processors") or [])
                                  if "DOWNLOAD_MOJMAPS" not in (p.get("args") or [])]
            patched = os.path.join(cache, fname[:-4] + "-prefetched.jar")
            _patch_installer(dest, prof, patched)
            if task:
                task.progress(62, "运行安装器补丁步骤")
                task.log("依赖已备齐，安装器改为离线执行（跳过联网、跳过 mojmap 下载）")
            code, tail = _run_java([java_path, "-jar", patched, "--installClient", mcdir,
                                    "--offline"], mcdir, task, timeout=900)
            if code != 0 and task:
                task.log("离线安装没成功，改用在线方式重试…")
        except Exception as e:
            if task:
                task.log("预置安装失败：%s，改用在线方式" % str(e)[:150])
            code = 1

    if code != 0:
        # 老版本 Forge（1.12.2 之类）没有 processors，或预置失败 → 原来的在线方式
        if neo:
            if task:
                task.log("使用国内 maven 镜像运行安装器（maven.neoforged.net 国内常超时）")
            code, tail = _run_java(base_args + ["--mirror", INSTALLER_MIRROR], mcdir, task,
                                   timeout=300)
            if code != 0:
                if task:
                    task.log("镜像安装失败，改用官方源重试一次…")
                code, tail = _run_java(base_args, mcdir, task, timeout=300)
        else:
            code, tail = _run_java(base_args, mcdir, task, timeout=600)
            if code != 0:
                if task:
                    task.log("官方源安装失败，改用国内镜像重试安装器…")
                code2, tail2 = _run_java(base_args + ["--mirror", INSTALLER_MIRROR], mcdir, task)
                if code2 == 0:
                    code, tail = code2, tail2
    if code != 0:
        # 安装器虽然没下完依赖，但版本清单通常已经写出来了。
        # 这时候别直接判死刑：清单在，就交给启动器自己的镜像下载器补齐（比 installer 快得多）
        vjson = os.path.join(mojang.VERSIONS_DIR, vid_guess, vid_guess + ".json")
        if os.path.isfile(vjson):
            if task:
                task.log("安装器没能下完依赖（网络问题），但版本清单已生成")
                task.log("改用启动器国内镜像补齐剩余文件…")
            code = 0
    if code != 0:
        msg = "\n".join(tail[-12:])
        extra = ""
        if "failed to download" in msg.lower() or "timed out" in msg.lower():
            extra = ("\n\n这通常是网络问题：安装器要从国外 maven 下载依赖。\n"
                     "建议：① 稍后重试 ② 换用 Fabric / Forge 版本 ③ 或在「设置」里把下载源换成国内镜像后重试")
        raise RuntimeError("安装器返回错误码 %d\n%s%s" % (code, msg, extra))

    # 找到实际生成的版本
    vdir = os.path.join(mojang.VERSIONS_DIR, vid_guess)
    if os.path.isfile(os.path.join(vdir, vid_guess + ".json")):
        try:
            # 打上「安装完整」标记：以后只有看到它才跳过安装器，
            # 免得上次装了一半（只有 json、没打补丁）也被当成装好了
            with open(os.path.join(vdir, ".ysxm-install-ok"), "w", encoding="utf-8") as f:
                f.write(time.strftime("%Y-%m-%d %H:%M:%S"))
        except Exception:
            pass
        return vid_guess
    # 模糊匹配
    for name in os.listdir(mojang.VERSIONS_DIR):
        if not os.path.isdir(os.path.join(mojang.VERSIONS_DIR, name)):
            continue
        low = name.lower()
        if (neo and low.startswith("neoforge-" + forge_version)) or \
           ((not neo) and low == vid_guess.lower()):
            if os.path.isfile(os.path.join(mojang.VERSIONS_DIR, name, name + ".json")):
                return name
    raise RuntimeError("安装器执行完成，但未找到生成的版本目录，请查看日志")


def install(mc_version, loader, loader_version, java_path, task=None):
    """安装加载器，返回实际 versionId；同时确保原版已安装"""
    loader = (loader or "vanilla").lower()
    # 没指定加载器版本时自动取最新（否则会拼出 .../loader/1.20.1/None/profile/json 这种坏地址）
    if loader != "vanilla" and not loader_version:
        try:
            lst = loader_versions(loader, mc_version) or []
            pick = next((x for x in lst if x.get("stable")), lst[0] if lst else None)
            if pick and pick.get("version"):
                loader_version = pick["version"]
                if task:
                    task.log("未指定加载器版本，自动选用：%s" % loader_version)
        except Exception as e:
            if task:
                task.log("获取加载器版本失败：%s" % e)
    if loader != "vanilla" and not loader_version:
        raise RuntimeError("没查到 %s 在 %s 下的可用版本，请手动选一个版本再装"
                           % (loader.capitalize(), mc_version))
    if task:
        task.log("步骤 1/3：安装原版 %s 核心文件" % mc_version)
        task.progress(3, "安装原版核心")
    mojang.install(mc_version, task)

    if loader == "vanilla":
        return mc_version

    if loader in ("fabric", "quilt"):
        if task:
            task.log("步骤 2/3：写入 %s 启动配置" % loader.capitalize())
            task.progress(60, "写入加载器配置")
        vid = _profile_install_version_json(mc_version, loader, loader_version, task)
        if task:
            task.log("步骤 3/3：下载 %s 依赖库" % loader.capitalize())
            task.progress(65, "下载加载器依赖")
        mojang.install(vid, task, include_assets=False, include_client=False)
        return vid

    if loader in ("forge", "neoforge"):
        if task:
            task.log("步骤 2/3：获取 %s 安装器" % ("NeoForge" if loader == "neoforge" else "Forge"))
        vid = install_forge(mc_version, loader_version, java_path, task, neo=(loader == "neoforge"))
        if task:
            task.log("步骤 3/3：补齐 %s 依赖库" % vid)
            task.progress(80, "补齐依赖库")
        try:
            mojang.install(vid, task, include_assets=False, include_client=False)
        except Exception as e:
            if task:
                task.log("依赖补全提示：%s （若启动失败请重试）" % e)
        return vid

    raise ValueError("不支持的加载器: %s" % loader)
