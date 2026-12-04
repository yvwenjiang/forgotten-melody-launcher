# -*- coding: utf-8 -*-
"""整合包安装：Modrinth (.mrpack) / CurseForge (zip + manifest)"""
import os
import io
import json
import time
import zipfile
import shutil
import threading

from . import net, mojang, loader as loader_mod
from .util import ensure_dir, read_json, write_json, human_size, GAME_ROOT, safe_name

CACHE = os.path.join(GAME_ROOT, "cache", "packs")


def _cancel_of(task):
    return getattr(task, "cancel_event", None) if task is not None else None


def _dl_progress(task, items, base, span, label):
    """按磁盘上实际写入了多少字节来算进度，重试 / 续传都不会超过 100%"""
    lock = threading.Lock()
    state = {"ts": 0.0, "bytes": 0}
    total = sum((i.get("size") or 0) for i in items) or 1

    def prog(_d, _t=None):
        _check_cancel(task)
        now = time.time()
        if not lock.acquire(blocking=False):
            return
        try:
            if now - state["ts"] < 0.25:
                return
            state["ts"] = now
            b = 0
            for it in items:
                try:
                    b += os.path.getsize(it["dest"])
                except OSError:
                    pass
            b = min(b, total)
            state["bytes"] = b
        finally:
            lock.release()
        task.progress(base + min(span, b * float(span) / total),
                      "%s %s / %s" % (label, human_size(b), human_size(total)))

    return prog


def _check_cancel(task):
    if task is not None and task.cancelled():
        raise net.Cancelled()


def _verify(game_dir, items, task):
    """安装后核对下载文件存在、且大小与清单一致，结果写进任务日志"""
    if not items:
        return []
    bad = []
    for it in items:
        fp = it.get("dest")
        if not fp or not os.path.isfile(fp):
            bad.append(it.get("name") or "?")
            continue
        exp = it.get("size")
        if exp:
            try:
                if os.path.getsize(fp) != exp:
                    bad.append(it.get("name") or "?")
            except Exception:
                pass
    if bad:
        task.log("⚠ 文件校验未通过：%d 个缺失或大小不符（%s）" % (len(bad), "、".join(bad[:5])))
    else:
        task.log("✓ 文件完整性校验通过（%d 个文件）" % len(items))
    return bad


def _fetch(url, dest, task=None, pct_base=0, pct_span=20, label=""):
    ensure_dir(os.path.dirname(dest))
    if os.path.isfile(dest) and os.path.getsize(dest) > 0:
        return dest
    last = [0]

    def prog(d, t):
        if task and t:
            last[0] += d
            task.progress(pct_base + min(pct_span, last[0] * pct_span / max(t, 1)),
                          "%s %d%%" % (label or "下载", int(last[0] * 100 / max(t, 1))))
    net.download(url, dest, progress=prog, use_mirror="auto", retries=3, timeout=90,
                 cancel=_cancel_of(task))
    return dest


def _detect_loader(deps):
    deps = deps or {}
    for key, lid in (("fabric-loader", "fabric"), ("quilt-loader", "quilt"),
                     ("forge", "forge"), ("neoforge", "neoforge")):
        if deps.get(key):
            return lid, str(deps[key])
    return "vanilla", None


def _extract_overrides(zf, prefix, target):
    n = 0
    for info in zf.infolist():
        name = info.filename
        if not name.startswith(prefix):
            continue
        rel = name[len(prefix):].lstrip("/")
        if not rel or info.is_dir():
            continue
        dest = os.path.join(target, rel.replace("/", os.sep))
        ensure_dir(os.path.dirname(dest))
        try:
            with zf.open(info) as src, open(dest, "wb") as out:
                shutil.copyfileobj(src, out)
            n += 1
        except Exception:
            pass
    return n


def install_modrinth_pack(cfg, project_id, version_id, task, name=None, mc_override=None, game_dir=None):
    task.progress(2, "获取整合包信息")
    proj = net.http_get_json("https://api.modrinth.com/v2/project/%s" % project_id, timeout=20)
    vers = net.http_get_json("https://api.modrinth.com/v2/project/%s/version" % project_id, timeout=20)
    ver = None
    for v in vers or []:
        if v.get("id") == version_id:
            ver = v
            break
    if not ver and vers:
        ver = vers[0]
    if not ver:
        raise RuntimeError("找不到该整合包版本")
    files = ver.get("files") or []
    target = next((f for f in files if (f.get("filename") or "").endswith(".mrpack")), files[0] if files else None)
    if not target:
        raise RuntimeError("该版本没有可下载文件")
    pack_name = name or proj.get("title") or "整合包"
    fn = safe_name(target.get("filename") or (project_id + ".mrpack"))
    dest = os.path.join(CACHE, fn)
    task.log("下载整合包：%s (%s)" % (fn, human_size(target.get("size"))))
    _fetch(target["url"], dest, task, 4, 16, "下载整合包")
    return _install_mrpack_zip(cfg, dest, task, pack_name, mc_override, game_dir)


def _install_mrpack_zip(cfg, dest, task, pack_name, mc_override=None, game_dir=None):
    task.progress(22, "解析整合包")
    try:
        zf = zipfile.ZipFile(dest)
    except Exception as e:
        raise RuntimeError("整合包文件损坏：%s" % e)
    idx_name = None
    for n in zf.namelist():
        if n.endswith("modrinth.index.json"):
            idx_name = n
            break
    if not idx_name:
        raise RuntimeError("不是有效的 Modrinth 整合包（缺少 modrinth.index.json）")
    index = json.loads(zf.read(idx_name).decode("utf-8", "replace"))
    deps = index.get("dependencies") or {}
    mcver = mc_override or deps.get("minecraft")
    ld, ldver = _detect_loader(deps)
    if not mcver:
        raise RuntimeError("整合包未声明游戏版本")

    task.log("目标：Minecraft %s / %s %s" % (mcver, ld, ldver or ""))
    inst = cfg.create_instance(pack_name, mcver, ld, ldver, game_dir=game_dir)
    task.log("已创建实例：%s" % inst["name"])

    # 安装原版 + 加载器
    from . import java as java_mod
    need = java_mod.required_major(mcver)
    jpath, jinfo = java_mod.pick_for_instance(inst, None)
    if not jpath:
        task.log("未检测到 Java %s，自动下载中…" % need)
        jpath = java_mod.download_runtime(need, task)
    vid = loader_mod.install(mcver, ld, ldver, jpath, task)
    cfg.update_instance(inst["id"], {"versionId": vid, "javaPath": jpath})

    # 下载文件
    files = index.get("files") or []
    task.progress(55, "下载整合包内容 (%d 项)" % len(files))
    task.log("需要下载 %d 个文件" % len(files))
    items = []
    for f in files:
        path = f.get("path") or ""
        downloads = f.get("downloads") or []
        if not path or not downloads:
            continue
        dest2 = os.path.join(inst["gameDir"], path.replace("/", os.sep))
        ensure_dir(os.path.dirname(dest2))
        items.append({
            "url": downloads[0], "dest": dest2,
            "sha1": (f.get("hashes") or {}).get("sha1"),
            "size": f.get("fileSize"), "name": os.path.basename(path),
        })
    prog = _dl_progress(task, items, 55, 35, "下载内容")
    errs = net.download_parallel(items, workers=net.parallel_workers(len(items)),
                              progress=prog, cancel=_cancel_of(task))
    _check_cancel(task)
    if errs:
        task.log("有 %d 个文件下载失败（可稍后重试）" % len(errs))
        for n, e in errs[:5]:
            task.log("  失败：%s" % n)
    bad = _verify(inst["gameDir"], items, task)

    # 解压 overrides
    _check_cancel(task)
    task.progress(92, "释放配置与覆盖文件")
    n1 = _extract_overrides(zf, "overrides/", inst["gameDir"])
    n2 = _extract_overrides(zf, "client-overrides/", inst["gameDir"])
    zf.close()
    task.log("覆盖文件释放完成：%d 个" % (n1 + n2))
    task.progress(100, "整合包安装完成")
    return {"instanceId": inst["id"], "name": inst["name"], "mcVersion": mcver,
            "loader": ld, "loaderVersion": ldver, "verify": bad}


def install_curseforge_pack(cfg, mod_id, file_id, task, name=None, game_dir=None):
    task.progress(2, "获取整合包信息")
    detail = net.http_get_json("https://mod.mcimirror.top/curseforge/v1/mods/%s" % mod_id, timeout=25)
    d = detail.get("data") or detail
    pack_name = name or d.get("name") or "整合包"
    files = net.http_get_json("https://mod.mcimirror.top/curseforge/v1/mods/%s/files?pageSize=50" % mod_id,
                             timeout=25)
    flist = files.get("data") or []
    target = next((f for f in flist if str(f.get("id")) == str(file_id)), flist[0] if flist else None)
    if not target:
        raise RuntimeError("找不到该整合包文件")
    url = target.get("downloadUrl")
    if not url:
        raise RuntimeError(
            "这个整合包的作者关闭了第三方分发，启动器没法直接帮你下载。\n"
            "解决办法：到 CurseForge 项目页手动下载整合包压缩包（.zip），"
            "回到启动器点「导入整合包」选那个文件就行，后面的步骤一样自动完成。")
    fn = safe_name(target.get("fileName") or "%s.zip" % mod_id)
    dest = os.path.join(CACHE, fn)
    task.log("下载整合包：%s (%s)" % (fn, human_size(target.get("fileLength"))))
    _fetch(url, dest, task, 4, 16, "下载整合包")
    return _install_cf_zip(cfg, dest, task, pack_name)


# ---------------- CurseForge 文件信息：批量查询 ----------------
# 以前是「一个模组一次请求」，200 个模组的整合包要串行等 200 次（约 80 秒），
# 进度条还一直卡在「解析模组 x/200」。CurseForge 有批量接口：
#   POST /v1/mods/files  {"fileIds":[...]}  实测 10 个 id 一次返回，0.27 秒
CF_API = "https://mod.mcimirror.top/curseforge/v1"
CF_BATCH = 50


def _cf_files_batch(entries, task=None):
    """批量查 CurseForge 文件信息，返回 {fileId: 文件数据}"""
    ids = []
    for f in entries:
        fid = f.get("fileID")
        if fid and str(fid) not in ids:
            ids.append(str(fid))
    fmap = {}
    if not ids:
        return fmap

    chunks = [ids[i:i + CF_BATCH] for i in range(0, len(ids), CF_BATCH)]

    def one(chunk):
        try:
            r = net.http_post_json(CF_API + "/mods/files", {"fileIds": [int(x) for x in chunk]},
                                   timeout=30, use_mirror="official") or {}
            for x in (r.get("data") or []):
                if x.get("id"):
                    fmap[str(x["id"])] = x
        except Exception:
            pass

    try:
        from concurrent.futures import ThreadPoolExecutor
        with ThreadPoolExecutor(max_workers=4) as ex:
            list(ex.map(one, chunks))
    except Exception:
        for c in chunks:
            one(c)

    # 批量没拿到的，逐个补（限 30 个，别又把时间搭进去）
    miss = [f for f in entries if str(f.get("fileID")) not in fmap][:30]
    for f in miss:
        try:
            r = net.http_get_json(
                CF_API + "/mods/%s/files/%s" % (f.get("projectID"), f.get("fileID")),
                timeout=15, use_mirror="official")
            d = r.get("data") or r
            if d.get("id"):
                fmap[str(d["id"])] = d
        except Exception:
            pass
    return fmap


def _cf_subdir(fname):
    low = (fname or "").lower()
    if low.endswith(".jar"):
        return "mods"
    if low.endswith(".zip"):
        return "resourcepacks" if "resourcepack" in low else "mods"
    return "mods"


def _install_cf_zip(cfg, dest, task, pack_name, game_dir=None):
    task.progress(22, "解析整合包")
    try:
        zf = zipfile.ZipFile(dest)
    except Exception as e:
        raise RuntimeError("整合包文件损坏：%s" % e)
    manifest = None
    for n in zf.namelist():
        if n.lower().endswith("manifest.json"):
            try:
                manifest = json.loads(zf.read(n).decode("utf-8", "replace"))
                break
            except Exception:
                pass
    if not manifest:
        raise RuntimeError("不是有效的 CurseForge 整合包（缺少 manifest.json）")
    mc = (manifest.get("minecraft") or {})
    mcver = mc.get("version")
    ld, ldver = "vanilla", None
    for l in (mc.get("modLoaders") or []):
        lid = (l.get("id") or "").lower()
        if lid.startswith("forge-"):
            ld, ldver = "forge", lid.split("-", 1)[1]
            break
        if lid.startswith("neoforge-"):
            ld, ldver = "neoforge", lid.split("-", 1)[1]
            break
        if lid.startswith("fabric-"):
            ld, ldver = "fabric", lid.split("-", 1)[1]
            break
        if lid.startswith("quilt-"):
            ld, ldver = "quilt", lid.split("-", 1)[1]
            break
    task.log("目标：Minecraft %s / %s %s" % (mcver, ld, ldver or ""))

    inst = cfg.create_instance(pack_name, mcver, ld, ldver, game_dir=game_dir)
    from . import java as java_mod
    need = java_mod.required_major(mcver)
    jpath, _ = java_mod.pick_for_instance(inst, None)
    if not jpath:
        jpath = java_mod.download_runtime(need, task)
    vid = loader_mod.install(mcver, ld, ldver, jpath, task)
    cfg.update_instance(inst["id"], {"versionId": vid, "javaPath": jpath})

    entries = [f for f in (manifest.get("files") or []) if f.get("required", True)]
    task.progress(55, "解析 %d 个模组的下载地址" % len(entries))
    task.log("批量查询 %d 个文件信息（CurseForge）" % len(entries))
    fmap = _cf_files_batch(entries, task)
    items = []
    failed = []
    for f in entries:
        fd = fmap.get(str(f.get("fileID")))
        if not fd:
            failed.append("文件 %s（查不到）" % f.get("fileID"))
            continue
        url = fd.get("downloadUrl")
        fname = fd.get("fileName") or str(f.get("fileID"))
        if not url:
            failed.append("%s（作者关闭了分发）" % fname)
            continue
        dest2 = os.path.join(inst["gameDir"], _cf_subdir(fname), fname)
        items.append({"url": url, "dest": dest2, "sha1": None,
                      "size": fd.get("fileLength"), "name": fname})
    task.log("解析完成：%d 个可直接下载，%d 个拿不到" % (len(items), len(failed)))

    prog = _dl_progress(task, items, 60, 30, "下载模组")
    errs = net.download_parallel(items, workers=net.parallel_workers(len(items)),
                              progress=prog, cancel=_cancel_of(task))
    _check_cancel(task)
    if errs:
        task.log("下载失败 %d 个" % len(errs))
    if failed:
        task.log("无法获取 %d 个文件（作者禁止第三方下载）" % len(failed))
    bad = _verify(inst["gameDir"], items, task)

    task.progress(94, "释放覆盖文件")
    ov = manifest.get("overrides") or "overrides"
    n = _extract_overrides(zf, ov + "/", inst["gameDir"])
    zf.close()
    task.log("覆盖文件释放完成：%d 个" % n)
    return {"instanceId": inst["id"], "name": inst["name"], "mcVersion": mcver,
            "loader": ld, "loaderVersion": ldver, "failed": len(failed), "verify": bad}


def install_local_pack(cfg, path, task, name=None, game_dir=None):
    """导入本地整合包文件（.mrpack / CurseForge zip）"""
    if not os.path.isfile(path):
        raise RuntimeError("文件不存在：%s" % path)
    fn = os.path.basename(path)
    pack_name = name or os.path.splitext(fn)[0]
    task.log("导入本地整合包：%s" % fn)
    task.progress(5, "读取整合包")
    try:
        zf = zipfile.ZipFile(path)
    except Exception as e:
        raise RuntimeError("不是有效的压缩包：%s" % e)
    names = zf.namelist()
    has_mr = any(n.endswith("modrinth.index.json") for n in names)
    has_cf = any(n.lower().endswith("manifest.json") for n in names)
    zf.close()
    if has_mr:
        return _install_mrpack_zip(cfg, path, task, pack_name, None, game_dir)
    if has_cf:
        return _install_cf_zip(cfg, path, task, pack_name, game_dir)

    # 既没有 mrpack 清单也没有 manifest.json —— 很可能是直接把 .minecraft / 整合包文件夹
    # 压缩成的 zip。这种情况以前直接报「无法识别」，现在自动解压后按普通实例导入。
    game_hint = False
    for n in names:
        low = n.lower().strip("/")
        if low.startswith(("mods/", "versions/", "config/", "saves/", "resourcepacks/",
                           "shaderpacks/", "server.properties")):
            game_hint = True
            break
        head = low.split("/")[0]
        if head in ("mods", "versions", "config", "saves"):
            game_hint = True
            break
    if game_hint:
        return _install_folder_zip(cfg, path, task, pack_name, game_dir)

    raise RuntimeError("这个压缩包里既没有 Modrinth 的 modrinth.index.json，"
                       "也没有 CurseForge 的 manifest.json，也没有 mods / versions 目录，"
                       "认不出是什么内容。请确认下载的是整合包本体，而不是别的文件。")


def _install_folder_zip(cfg, zippath, task, pack_name, game_dir=None):
    """把「整个游戏目录压成的 zip」解压成新实例，再走目录导入流程"""
    from .util import INSTANCE_ROOT
    from . import importer as importer_mod

    dest = game_dir or os.path.join(INSTANCE_ROOT, safe_name(pack_name, "整合包"))
    i = 2
    while (not game_dir) and os.path.isdir(dest) and os.listdir(dest):
        dest = os.path.join(INSTANCE_ROOT, safe_name("%s-%d" % (pack_name, i), "整合包"))
        i += 1
    ensure_dir(dest)

    task.progress(8, "解压整合包")
    zf = zipfile.ZipFile(zippath)
    names = [n for n in zf.namelist() if not n.endswith("/")]
    if not names:
        raise RuntimeError("压缩包是空的")
    # 如果所有文件都套在一个顶层文件夹里，剥掉这一层
    roots = {n.split("/")[0] for n in names}
    strip = None
    if len(roots) == 1:
        only = roots.pop()
        if all("/" in n for n in names) and not only.lower().endswith((".jar", ".zip", ".json")):
            strip = only + "/"
    task.log("解压到：%s" % dest)
    for info in zf.infolist():
        n = info.filename
        if info.is_dir():
            continue
        if strip:
            if not n.startswith(strip):
                continue
            n = n[len(strip):]
        if not n:
            continue
        out = os.path.join(dest, n.replace("/", os.sep))
        ensure_dir(os.path.dirname(out))
        try:
            with zf.open(info) as src, open(out, "wb") as f:
                shutil.copyfileobj(src, f)
        except Exception:
            pass
        if task is not None and task.cancelled():
            zf.close()
            raise net.Cancelled()
    zf.close()
    task.log("解压完成，开始识别目录内容")
    return importer_mod.import_folder(cfg, dest, task, pack_name)


def install_folder_pack(cfg, folder, task, name=None, manifest=None):
    """导入已解压的 CurseForge 整合包文件夹：补下载缺失模组，直接以该目录为游戏目录"""
    manifest = manifest or read_json(os.path.join(folder, "manifest.json"))
    if not manifest:
        raise RuntimeError("该文件夹里没有 manifest.json")
    mc = (manifest.get("minecraft") or {})
    mcver = mc.get("version")
    ld, ldver = "vanilla", None
    for l in (mc.get("modLoaders") or []):
        lid = (l.get("id") or "").lower()
        for key, lid_name in (("forge-", "forge"), ("neoforge-", "neoforge"),
                              ("fabric-", "fabric"), ("quilt-", "quilt")):
            if lid.startswith(key):
                ld, ldver = lid_name, lid.split("-", 1)[1]
                break
        if ld != "vanilla":
            break

    from . import java as java_mod
    pack_name = name or os.path.basename(folder.rstrip("\\/")) or "整合包"
    task.log("识别为 CurseForge 整合包：MC %s / %s %s" % (mcver, ld, ldver or ""))
    inst = cfg.create_instance(pack_name, mcver, ld, ldver, game_dir=folder)
    jpath, _ = java_mod.pick_for_instance(inst, None)
    if not jpath:
        jpath = java_mod.download_runtime(java_mod.required_major(mcver), task)
    vid = loader_mod.install(mcver, ld, ldver, jpath, task)
    cfg.update_instance(inst["id"], {"versionId": vid, "javaPath": jpath})

    entries = [f for f in (manifest.get("files") or []) if f.get("required", True)]
    mods_dir = os.path.join(folder, "mods")
    ensure_dir(mods_dir)
    have = {f.lower() for f in os.listdir(mods_dir)}
    task.log("批量查询 %d 个文件信息（CurseForge）" % len(entries))
    fmap = _cf_files_batch(entries, task)
    todo = []
    for f in entries:
        fd = fmap.get(str(f.get("fileID")))
        if not fd:
            continue
        fname = fd.get("fileName") or ""
        if not fname or fname.lower() in have or not fd.get("downloadUrl"):
            continue
        todo.append({"url": fd["downloadUrl"],
                     "dest": os.path.join(mods_dir, fname),
                     "size": fd.get("fileLength"), "name": fname})
    if todo:
        task.log("补下载 %d 个缺失模组" % len(todo))
        prog = _dl_progress(task, todo, 60, 35, "下载模组")
        net.download_parallel(todo, workers=net.parallel_workers(len(todo)),
                              progress=prog, cancel=_cancel_of(task))
        _check_cancel(task)
    else:
        task.log("模组已齐全，无需下载")
        task.progress(95, "完成")
    return {"instanceId": inst["id"], "name": inst["name"], "mcVersion": mcver,
            "loader": ld, "loaderVersion": ldver}


# ---------------- 整合包内容预览 ----------------
# 选好文件后先解析一遍，让用户看清楚「这是什么包、什么版本、装了多少东西」再决定导不导入

PEEK_NAMES = 18      # 最多查多少个 CurseForge 项目名
PEEK_BUDGET = 6.0    # 查名字最多花几秒，超时就用占位名


def _cf_project_names(ids):
    """批量查 CurseForge 项目名（有限并发 + 总时长预算）"""
    if not ids:
        return {}
    from concurrent.futures import ThreadPoolExecutor
    deadline = time.time() + PEEK_BUDGET
    out = {}

    def one(pid):
        if time.time() > deadline:
            return
        try:
            d = net.http_get_json(
                "https://mod.mcimirror.top/curseforge/v1/mods/%s" % pid, timeout=8)
            m = d.get("data") or d
            name = m.get("name")
            if name:
                out[str(pid)] = name
        except Exception:
            pass

    try:
        with ThreadPoolExecutor(max_workers=6) as ex:
            list(ex.map(one, ids))
    except Exception:
        pass
    return out


def peek_pack(path):
    """解析整合包文件，返回内容概览（不安装、不改磁盘）"""
    path = (path or "").strip()
    if not os.path.isfile(path):
        raise RuntimeError("文件不存在：%s" % path)
    fn = os.path.basename(path)
    out = {
        "file": fn, "path": path, "size": os.path.getsize(path),
        "type": "unknown", "typeLabel": "未识别",
        "name": os.path.splitext(fn)[0],
        "mcVersion": None, "loader": None, "loaderVersion": None,
        "modCount": 0, "mods": [], "overrides": 0, "warnings": [],
    }
    try:
        zf = zipfile.ZipFile(path)
    except Exception as e:
        raise RuntimeError("不是有效的压缩包（%s）。请确认文件没有损坏。" % e)
    try:
        names = zf.namelist()
    finally:
        pass

    def _loader_of(deps):
        for key, lid in (("fabric-loader", "fabric"), ("quilt-loader", "quilt"),
                         ("forge", "forge"), ("neoforge", "neoforge")):
            if deps.get(key):
                return lid, str(deps[key])
        return "vanilla", None

    idx_name = next((n for n in names if n.endswith("modrinth.index.json")), None)
    cf_name = next((n for n in names if n.lower().endswith("manifest.json")), None)

    if idx_name:
        try:
            idx = json.loads(zf.read(idx_name).decode("utf-8", "replace"))
        except Exception:
            idx = {}
        deps = idx.get("dependencies") or {}
        ld, ldv = _loader_of(deps)
        files = idx.get("files") or []
        out.update(type="mrpack", typeLabel="Modrinth 整合包 (.mrpack)",
                   name=idx.get("name") or out["name"],
                   mcVersion=deps.get("minecraft"), loader=ld, loaderVersion=ldv,
                   modCount=len(files))
        mods = [{
            "name": os.path.basename(f.get("path") or "") or "未命名文件",
            "path": f.get("path") or "",
            "size": f.get("fileSize") or 0,
            "required": True,
            "sha1": (f.get("hashes") or {}).get("sha1"),
            "projectId": f.get("projectID"),
            "versionId": f.get("versionID"),
        } for f in files]
        # 自己导出的包可能把无直链的模组放在 overrides/mods/ 里。
        # 不把它们算进来，包 ↔ 实例对比就会误报「包里没有模组」。
        for n in names:
            low = n.replace("\\", "/").lower()
            if low.startswith("overrides/mods/") and low.endswith(".jar"):
                mods.append({"name": os.path.basename(n), "path": n, "size": 0,
                             "required": True, "sha1": None, "fromOverride": True})
        out["mods"] = mods
        out["modCount"] = len(mods)
        out["overrides"] = sum(1 for n in names
                               if n.startswith("overrides/") or n.startswith("client-overrides/"))
        out["warnings"].append("按清单下载 %d 个文件，随包附带 %d 个模组" %
                               (len(files), len(mods) - len(files)))

    elif cf_name:
        try:
            man = json.loads(zf.read(cf_name).decode("utf-8", "replace"))
        except Exception:
            man = {}
        mc = man.get("minecraft") or {}
        ld, ldv = "vanilla", None
        for l in (mc.get("modLoaders") or []):
            lid = (l.get("id") or "").lower()
            for key, nm in (("neoforge-", "neoforge"), ("forge-", "forge"),
                            ("fabric-", "fabric"), ("quilt-", "quilt")):
                if lid.startswith(key):
                    ld, ldv = nm, lid.split("-", 1)[1]
                    break
            if ld != "vanilla":
                break
        files = [f for f in (man.get("files") or []) if f.get("required", True)]
        out.update(type="curseforge", typeLabel="CurseForge 整合包 (.zip)",
                   name=man.get("name") or out["name"],
                   mcVersion=mc.get("version"), loader=ld, loaderVersion=ldv,
                   modCount=len(files))
        head = files[:PEEK_NAMES]
        pids = [str(f.get("projectID")) for f in head if f.get("projectID")]
        pmap = _cf_project_names(pids)
        mods = []
        for f in files:
            pid = str(f.get("projectID") or "")
            mods.append({
                "name": pmap.get(pid) or ("项目 %s" % pid if pid else "未知项目"),
                "path": "file %s" % f.get("fileID"),
                "size": 0,
                "required": True,
                "projectId": pid,
            })
        out["mods"] = mods
        out["overrides"] = sum(1 for n in names if n.startswith(("overrides/", "Overrides/")))
        out["warnings"].append("模组按 CurseForge 项目编号补下载，名称需要联网查询")

    else:
        # 没有清单：看看像不像一个直接压起来游戏目录
        game_hint = False
        for n in names:
            low = n.lower().lstrip("/")
            if low.startswith(("mods/", "versions/", "config/", "saves/",
                               "resourcepacks/", "shaderpacks/", "server.properties")):
                game_hint = True
                break
        if game_hint:
            mods = 0
            for n in names:
                low = n.lower()
                if "/mods/" in low or low.startswith("mods/"):
                    if low.endswith((".jar", ".jar.disabled")):
                        mods += 1
            out.update(type="folder_zip", typeLabel="游戏目录压缩包（会自动识别版本）",
                       modCount=mods)
            out["mods"] = []
            out["warnings"].append("没有整合包清单，会解压后按目录内容自动识别版本与加载器")
        else:
            out["warnings"].append("认不出这个压缩包的内容")

    try:
        zf.close()
    except Exception:
        pass
    try:
        from . import java as _java
        if out.get("mcVersion"):
            out["requiresJava"] = _java.required_major(out["mcVersion"])
    except Exception:
        pass
    return out
