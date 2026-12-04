# -*- coding: utf-8 -*-
"""导入已有游戏目录 / 整合包目录：自动识别版本、加载器并补全文件"""
import os
import re
import json
import time

from .util import ensure_dir, read_json, human_size, GAME_ROOT

VERSION_RE = re.compile(r"^\d+\.\d+(\.\d+)?$")


def _count_jars(p):
    if not os.path.isdir(p):
        return 0
    return len([f for f in os.listdir(p) if f.lower().endswith(".jar")])


def _loader_from_libs(libs):
    names = " ".join((l.get("name") or "") for l in (libs or []))
    if "net.fabricmc:fabric-loader" in names:
        m = re.search(r"net\.fabricmc:fabric-loader:([\w.\-]+)", names)
        return "fabric", (m.group(1) if m else None)
    if "net.neoforged" in names or "neoforge" in names.lower():
        m = re.search(r"net\.neoforged[^:]*:[^:]+:([\w.\-]+)", names)
        return "neoforge", (m.group(1) if m else None)
    if "net.minecraftforge:forge" in names or "net.minecraftforge:fmlloader" in names:
        m = re.search(r"net\.minecraftforge:(?:forge|fmlloader):([\w.\-]+)", names)
        return "forge", (m.group(1) if m else None)
    if "org.quiltmc" in names:
        m = re.search(r"quilt-loader:([\w.\-]+)", names)
        return "quilt", (m.group(1) if m else None)
    return None, None


def _loader_from_id(vid):
    low = vid.lower()
    m = re.match(r"^(.+?)-forge-(.+)$", low)
    if m:
        return "forge", m.group(2), m.group(1)
    m = re.match(r"^(.+?)-neoforge-(.+)$", low)
    if m:
        return "neoforge", m.group(2), m.group(1)
    m = re.match(r"^neoforge-(.+)$", low)
    if m:
        return "neoforge", m.group(1), None
    m = re.match(r"^fabric-loader-([\d.]+)-(.+)$", low)
    if m:
        return "fabric", m.group(1), m.group(2)
    m = re.match(r"^(.+?)-fabric-(.+)$", low)
    if m:
        return "fabric", m.group(2), m.group(1)
    m = re.match(r"^(.+?)-quilt-(.+)$", low)
    if m:
        return "quilt", m.group(2), m.group(1)
    if VERSION_RE.match(vid):
        return "vanilla", None, vid
    return None, None, None


def _mc_hint(meta, vid, inh):
    """从 inheritsFrom / --fml.mcVersion / libraries 里推断真正的 MC 版本"""
    if inh and VERSION_RE.match(inh):
        return inh
    # inheritsFrom 可能是 fabric-loader-0.14.23-1.20.1 这种，抠尾部版本号
    if inh:
        m = re.search(r"(\d+\.\d+(?:\.\d+)?)$", inh)
        if m and VERSION_RE.match(m.group(1)):
            return m.group(1)
    # Forge / NeoForge 会在启动参数里写死 mc 版本
    args = (meta.get("arguments") or {}).get("game") or []
    for i, a in enumerate(args):
        if isinstance(a, str) and a == "--fml.mcVersion" and i + 1 < len(args):
            v = args[i + 1]
            if isinstance(v, str) and VERSION_RE.match(v):
                return v
    # libraries 里的 forge / neoforge 坐标
    for l in meta.get("libraries") or []:
        n = l.get("name") or ""
        m = re.match(r"net\.minecraftforge:forge:(\d+\.\d+(?:\.\d+)?)-", n)
        if m:
            return m.group(1)
        m = re.match(r"net\.fabricmc:intermediary:(\d+\.\d+(?:\.\d+)?)", n)
        if m:
            return m.group(1)
        m = re.match(r"net\.neoforged:neoforge:(\d+\.\d+)\.", n)
        if m:
            head = m.group(1)
            return head if head.startswith("1.") else ("1." + head)
    return None


def scan_versions(root):
    """扫描 root/versions 下所有可用版本"""
    vdir = os.path.join(root, "versions")
    out = []
    if not os.path.isdir(vdir):
        return out
    for name in sorted(os.listdir(vdir)):
        jp = os.path.join(vdir, name, name + ".json")
        if not os.path.isfile(jp):
            continue
        meta = read_json(jp) or {}
        ld, ldver, mc = _loader_from_id(meta.get("id") or name)
        inh = meta.get("inheritsFrom")
        if not ld:
            ld, ldver = _loader_from_libs(meta.get("libraries"))
            mc = mc or (name if VERSION_RE.match(name) else None)
        if not ld and inh and "fabric-loader" in str(inh).lower():
            m = re.match(r"fabric-loader-([\d.]+)-", str(inh).lower())
            if m:
                ld, ldver = "fabric", m.group(1)
        if not mc or not VERSION_RE.match(str(mc)):
            mc = _mc_hint(meta, name, inh)
        out.append({
            "id": name,
            "mcVersion": mc,
            "loader": ld or "vanilla",
            "loaderVersion": ldver,
            "mainClass": meta.get("mainClass"),
            "hasClient": bool((meta.get("downloads") or {}).get("client")),
            "mtime": int(os.path.getmtime(jp)),
        })
    out.sort(key=lambda x: (x["hasClient"], x["mtime"]), reverse=True)
    return out


def scan(path):
    """识别目录类型"""
    path = os.path.abspath(path)
    res = {
        "path": path,
        "type": "unknown",
        "name": os.path.basename(path.rstrip("\\/")) or "导入实例",
        "versions": [],
        "mcVersion": None,
        "loader": None,
        "loaderVersion": None,
        "mods": 0,
        "resourcepacks": 0,
        "shaderpacks": 0,
        "saves": 0,
        "totalSize": 0,
        "notes": [],
    }
    if not os.path.isdir(path):
        raise RuntimeError("目录不存在：%s" % path)

    # 1. Modrinth 整合包目录
    mp = os.path.join(path, "modrinth.index.json")
    if os.path.isfile(mp):
        idx = read_json(mp) or {}
        deps = idx.get("dependencies") or {}
        res["type"] = "modrinth_pack"
        res["mcVersion"] = deps.get("minecraft")
        for k, v in (("fabric-loader", "fabric"), ("quilt-loader", "quilt"),
                     ("forge", "forge"), ("neoforge", "neoforge")):
            if deps.get(k):
                res["loader"], res["loaderVersion"] = v, str(deps[k])
                break
        res["notes"].append("检测到 Modrinth 整合包清单")
        return res

    # 2. CurseForge 整合包目录
    cf = os.path.join(path, "manifest.json")
    if os.path.isfile(cf):
        man = read_json(cf) or {}
        if man.get("minecraft"):
            mc = man["minecraft"]
            res["type"] = "curseforge_pack"
            res["mcVersion"] = mc.get("version")
            for l in (mc.get("modLoaders") or []):
                lid = (l.get("id") or "").lower()
                for key, name in (("forge-", "forge"), ("neoforge-", "neoforge"),
                                  ("fabric-", "fabric"), ("quilt-", "quilt")):
                    if lid.startswith(key):
                        res["loader"], res["loaderVersion"] = name, lid.split("-", 1)[1]
                        break
                if res["loader"]:
                    break
            res["notes"].append("检测到 CurseForge 整合包清单（%d 个文件）" % len(man.get("files") or []))
            return res

    # 3. 带 versions 的游戏目录
    vs = scan_versions(path)
    if vs:
        res["type"] = "game"
        res["versions"] = vs
        best = vs[0]
        # 优先挑一个「最像要玩的」：最近修改的
        for v in vs:
            if v["mtime"] > best["mtime"]:
                best = v
        res["mcVersion"] = best["mcVersion"]
        res["loader"] = best["loader"]
        res["loaderVersion"] = best["loaderVersion"]
        res["notes"].append("检测到 %d 个已安装版本" % len(vs))
    elif os.path.isdir(os.path.join(path, "mods")) or os.path.isfile(os.path.join(path, "options.txt")):
        res["type"] = "instance"
        res["notes"].append("看起来是一个实例目录（没有 versions 信息，需要手动选择游戏版本）")

    res["mods"] = _count_jars(os.path.join(path, "mods"))
    res["resourcepacks"] = len([f for f in os.listdir(os.path.join(path, "resourcepacks"))
                                if f.lower().endswith(".zip")]) if os.path.isdir(os.path.join(path, "resourcepacks")) else 0
    res["shaderpacks"] = len([f for f in os.listdir(os.path.join(path, "shaderpacks"))
                              if f.lower().endswith(".zip")]) if os.path.isdir(os.path.join(path, "shaderpacks")) else 0
    res["saves"] = len([d for d in os.listdir(os.path.join(path, "saves"))
                        if os.path.isdir(os.path.join(path, "saves", d))]) if os.path.isdir(os.path.join(path, "saves")) else 0
    return res


def _lib_rel_path(lib):
    """库在 libraries 下的相对路径"""
    art = (lib.get("downloads") or {}).get("artifact") or {}
    p = (art.get("path") or "").replace("\\", "/")
    if p:
        return p
    name = (lib.get("name") or "").split("@")[0]
    parts = name.split(":")
    if len(parts) < 3:
        return ""
    group, artifact, version = parts[0], parts[1], parts[2]
    classifier = parts[3] if len(parts) > 3 else ""
    fn = "%s-%s%s.jar" % (artifact, version, ("-" + classifier) if classifier else "")
    return "/".join(group.split(".") + [artifact, version, fn])


def _copy_version_core(src_v, dst_v, vid):
    """只复制启动必需的：版本 json、客户端 jar、natives。
    （有些整合包会把整个游戏目录塞进 versions/<id>/，动辄几万个文件，不能整目录搬）"""
    import shutil as _sh
    ensure_dir(dst_v)
    n = 0
    try:
        entries = os.listdir(src_v)
    except Exception:
        return 0
    for f in entries:
        sp = os.path.join(src_v, f)
        if not os.path.isfile(sp):
            continue
        low = f.lower()
        if low.endswith(".disabled"):
            continue
        if not (low.endswith(".json") or low.endswith(".jar") or low.endswith(".zip")):
            continue
        dp = os.path.join(dst_v, f)
        try:
            if os.path.isfile(dp) and os.path.getsize(dp) == os.path.getsize(sp):
                continue
            _sh.copyfile(sp, dp)
            n += 1
        except Exception:
            pass
    # natives 里的 dll/so
    nv = os.path.join(src_v, "natives")
    if os.path.isdir(nv):
        dv = os.path.join(dst_v, "natives")
        ensure_dir(dv)
        for f in os.listdir(nv):
            sp = os.path.join(nv, f)
            if not os.path.isfile(sp):
                continue
            if not f.lower().endswith((".dll", ".so", ".dylib", ".jnilib")):
                continue
            dp = os.path.join(dv, f)
            if os.path.isfile(dp) and os.path.getsize(dp) == os.path.getsize(sp):
                continue
            try:
                _sh.copyfile(sp, dp)
                n += 1
            except Exception:
                pass
    return n


def adopt_version(cfg, src_dir, mc, loader, loader_version, task=None, version_id=None):
    """把源目录里已经装好的版本「接管」过来：复制 versions + 缺的 libraries。
    这样导入老启动器的游戏就不用重新下载/跑安装器（几百 MB）。返回 versionId 或 None"""
    import shutil as _sh
    from . import mojang
    try:
        vs = scan_versions(src_dir)
    except Exception:
        return None
    cand = None
    if version_id:
        cand = next((v for v in vs if v["id"] == version_id), None)
    for v in ([] if cand else vs):
        if str(v.get("mcVersion") or "") != str(mc or ""):
            continue
        if (v.get("loader") or "vanilla") != (loader or "vanilla"):
            continue
        if loader_version and v.get("loaderVersion") and \
                str(v["loaderVersion"]) != str(loader_version):
            continue
        cand = v
        break
    if not cand:
        return None

    vid = cand["id"]
    copied_libs = 0
    todo = [vid]
    seen = set()
    while todo:
        cur = todo.pop()
        if cur in seen:
            continue
        seen.add(cur)
        src_v = os.path.join(src_dir, "versions", cur)
        if not os.path.isdir(src_v):
            continue
        dst_v = os.path.join(mojang.VERSIONS_DIR, cur)
        try:
            _copy_version_core(src_v, dst_v, cur)
        except Exception as e:
            if task:
                task.log("复制版本 %s 失败：%s" % (cur, e))
            continue
        meta = read_json(os.path.join(dst_v, cur + ".json")) or {}
        for lib in meta.get("libraries") or []:
            rel = _lib_rel_path(lib)
            if rel:
                s1 = os.path.join(src_dir, "libraries", rel.replace("/", os.sep))
                d1 = os.path.join(mojang.LIBRARIES_DIR, rel.replace("/", os.sep))
                if os.path.isfile(s1) and not os.path.isfile(d1):
                    try:
                        ensure_dir(os.path.dirname(d1))
                        _sh.copyfile(s1, d1)
                        copied_libs += 1
                    except Exception:
                        pass
            for _k, c in ((lib.get("downloads") or {}).get("classifiers") or {}).items():
                rel2 = (c.get("path") or "").replace("\\", "/")
                if not rel2:
                    continue
                s2 = os.path.join(src_dir, "libraries", rel2.replace("/", os.sep))
                d2 = os.path.join(mojang.LIBRARIES_DIR, rel2.replace("/", os.sep))
                if os.path.isfile(s2) and not os.path.isfile(d2):
                    try:
                        ensure_dir(os.path.dirname(d2))
                        _sh.copyfile(s2, d2)
                        copied_libs += 1
                    except Exception:
                        pass
        inh = meta.get("inheritsFrom")
        if inh:
            todo.append(inh)
    if task:
        task.log("已接管 %s 的版本文件（复制 %d 个依赖库，只搬启动必需的核心文件）"
                 % (vid, copied_libs))
    return vid


def import_folder(cfg, path, task, name=None, mc=None, loader=None, loader_version=None,
                  version_id=None):
    """把一个已有游戏目录注册为实例，并补齐原版/加载器文件"""
    from . import loader as loader_mod, java as java_mod
    info = scan(path)
    task.log("扫描目录：%s" % path)
    task.log("识别类型：%s" % info["type"])
    for n in info["notes"]:
        task.log("  · %s" % n)

    if info["type"] == "curseforge_pack":
        from . import modpack
        return modpack.install_folder_pack(cfg, path, task, name)
    if info["type"] == "modrinth_pack":
        raise RuntimeError("这是 Modrinth 整合包目录，请改用「导入整合包文件（.mrpack）」")

    # 指定了具体版本（PCL2 那种「选版本」）就按那个版本来
    if version_id:
        picked = next((v for v in (info.get("versions") or []) if v["id"] == version_id), None)
        if picked:
            mc = mc or picked.get("mcVersion")
            loader = loader or picked.get("loader")
            loader_version = loader_version or picked.get("loaderVersion")
        name = name or version_id

    mc = mc or info["mcVersion"]
    loader = loader or info["loader"] or "vanilla"
    loader_version = loader_version or info["loaderVersion"]
    if not mc:
        raise RuntimeError("无法自动识别游戏版本，请手动选择")
    if loader != "vanilla" and not loader_version:
        raise RuntimeError("无法识别加载器版本，请手动选择")

    # 已经导入过同一个目录就别重复建实例
    try:
        ap = os.path.normcase(os.path.abspath(path))
        for x in cfg.instances:
            gd = x.get("gameDir") or ""
            if not gd or os.path.normcase(os.path.abspath(gd)) != ap:
                continue
            if version_id and x.get("versionId") != version_id:
                continue        # 同一个目录下的别的版本，可以再建实例
            raise RuntimeError("这个版本已经导入过了：实例「%s」" % x.get("name"))
    except RuntimeError:
        raise
    except Exception:
        pass

    task.progress(8, "准备安装 %s" % mc)
    # 默认名用「MC 版本 + 加载器」，比目录名（Roaming / Install / minecraft）好认
    loader_cn = {"vanilla": "原版", "fabric": "Fabric", "forge": "Forge",
                 "neoforge": "NeoForge", "quilt": "Quilt"}.get((loader or "vanilla").lower(),
                                                              loader or "原版")
    default_name = version_id or (("%s %s" % (mc, loader_cn)) if mc else info["name"])
    inst = cfg.create_instance(name or default_name, mc, loader, loader_version, game_dir=path)
    task.log("已创建实例：%s（游戏目录 = %s）" % (inst["name"], path))

    need = java_mod.required_major(mc)
    jpath, _ = java_mod.pick_for_instance(inst, None)
    if not jpath:
        task.log("本机没有 Java %s，自动下载…" % need)
        jpath = java_mod.download_runtime(need, task)

    # 优先接管源目录里已经装好的版本文件（老启动器/整合包目录一般都很全）
    vid = adopt_version(cfg, path, mc, loader, loader_version, task, version_id=version_id)
    if vid:
        task.progress(60, "校验补全文件")
        try:
            from . import mojang as mojang_mod
            # 只补核心文件：资源文件（贴图/声音，几百 MB）留到第一次启动时再补，
            # 导入阶段先把实例建好，别让人干等
            mojang_mod.install(vid, task, include_assets=False, include_client=False)
            task.log("游戏资源文件会在第一次启动时自动补全")
        except Exception as e:
            task.log("文件校验提示：%s（缺的资源会在启动前自动补）" % e)
    else:
        vid = loader_mod.install(mc, loader, loader_version, jpath, task)
    cfg.update_instance(inst["id"], {"versionId": vid, "javaPath": jpath})
    task.progress(100, "导入完成")
    task.log("导入完成，可直接启动 ✓")
    return {"instanceId": inst["id"], "name": inst["name"], "mcVersion": mc,
            "loader": loader, "loaderVersion": loader_version, "versionId": vid}
