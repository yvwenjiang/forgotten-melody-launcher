# -*- coding: utf-8 -*-
"""本地模组信息：jar / 资源包内的元数据、图标与中文名（可完全离线）。

PCL2 断网也能显示图标和中文名，靠的是两件事：
  1) 图标本来就打包在资源包里（fabric.mod.json 的 icon / mods.toml 的 logoFile
     / 资源包的 pack.png），不需要联网；
  2) 中文名来自随程序分发的离线对照表，是「查表」而不是「在线翻译」。
本模块用同样的思路实现，并额外把联网时学到的中文名、图标落盘，越用越全。

对外主要接口：
  enrich(items, kind)                给 list_installed() 结果补 displayName/modid/icon/zhName
  lookup_zh(name, modid, filename)   纯本地查中文名（绝不联网）
  remember_zh(name, zh, keys)        联网查到中文名后落盘
  icon_file(key) / icon_mime(data)   图标二进制读取
  cache_icon(url, key, online)       把远程图标缓存到本地
  en_for_zh(zh)                      中文 -> 英文名（本地反查）
  reset()                            切换数据目录后清内存缓存
"""
import os
import re
import sys
import json
import time
import hashlib
import zipfile
import threading
from concurrent.futures import ThreadPoolExecutor

from . import util
from .util import read_json, write_json, ensure_dir

_lock = threading.Lock()
_meta_mem = [None]
_zh_mem = [None]
_idx_mem = [None]
_net_fail = [0.0]        # 网络失败后短暂熔断，离线时别反复发一堆无用请求
_custom_stamp = [0.0]    # 用户自定义词库改了就自动重建索引，不用重启启动器

MAX_ICON = 2 * 1024 * 1024       # 单个图标上限，防压缩包炸弹
MAX_META_ENTRIES = 6000          # 元数据缓存条目上限
_SAFE_KEY = re.compile(r"^[A-Za-z0-9_-]{1,80}$")

# 文件名里那些只是版本 / 加载器 / 构建号的片段，拼进名字没有意义
LOADER_WORDS = {
    "fabric", "forge", "neoforge", "quilt", "forge", "bukkit", "spigot", "paper",
    "mc", "minecraft", "release", "beta", "alpha", "snapshot", "final", "build",
    "universal", "client", "server", "fabricapi", "api", "mod", "jar", "zip",
    "neo", "forgemod", "remapped", "obf", "dev", "sources", "all", "mcversion",
}


def _root():
    """所有路径实时从 GAME_ROOT 取，切换数据目录后不需要手工重绑常量"""
    return os.path.join(util.GAME_ROOT, "cache")


def _icon_dir():
    return os.path.join(_root(), "mod_icons")


def meta_cache_file():
    return os.path.join(_root(), "mods_meta.json")


def zh_cache_file():
    return os.path.join(_root(), "mod_zh.json")


def zh_custom_file():
    return os.path.join(_root(), "mod_zh_custom.json")


def reset():
    with _lock:
        _meta_mem[0] = None
        _zh_mem[0] = None
        _idx_mem[0] = None


# ---------------- key 归一化 ----------------

def norm_key(s):
    """统一成「只留字母数字和中文」的小写形式，用于对照表查找"""
    return re.sub(r"[^a-z0-9\u4e00-\u9fff]+", "", (s or "").lower())


def _safe_key(k):
    k = (k or "").strip()
    if _SAFE_KEY.match(k):
        return k
    return "h" + hashlib.sha1(k.encode("utf-8", "replace")).hexdigest()[:20]


def file_key(path, mtime=0, size=0):
    """文件内容指纹：路径 + 修改时间 + 大小，文件一变缓存自动失效"""
    raw = "%s|%s|%s" % (path or "", mtime or 0, size or 0)
    return hashlib.sha1(raw.encode("utf-8", "replace")).hexdigest()[:20]


def name_keys(name="", modid="", filename=""):
    """按「最具体到最宽泛」生成候选 key，避免 sodium-extra 被误判成 sodium"""
    base = re.sub(r"(?i)\.(jar|zip)(\.disabled)?$", "", filename or "")
    toks = [t for t in re.split(r"[-_+.\[\]() ]+", base) if t]
    keep = [t for t in toks
            if not re.match(r"^(?:mc|v)?\d", t, re.I)
            and t.lower() not in LOADER_WORDS and len(t) > 1]
    exact = [norm_key(name), norm_key(modid)]
    combos = []
    for i in range(len(keep) - 1):
        combos.append(norm_key(keep[i] + keep[i + 1]))
    if len(keep) >= 3:
        combos.append(norm_key("".join(keep[:3])))
    if len(keep) >= 2:
        combos.append(norm_key("".join(keep)))
    singles = [norm_key(t) for t in keep]
    out = []
    for k in exact + combos + singles:
        if k and k not in out:
            out.append(k)
    return out


def guess_display(filename):
    """读不到元数据时，从文件名里剥掉版本号 / 加载器，给一个能看的显示名"""
    base = re.sub(r"(?i)\.(jar|zip)(\.disabled)?$", "", filename or "")
    toks = [t for t in re.split(r"[-_+.\[\]() ]+", base) if t]
    keep = [t for t in toks
            if not re.match(r"^(?:mc|v)?\d", t, re.I)
            and t.lower() not in LOADER_WORDS]
    if not keep:
        keep = toks[:1]
    return " ".join(keep[:4]) or base


# ---------------- 中文名对照表 ----------------

def _seed_dict():
    """复用 mcmod 的种子词库（随包分发，不联网）"""
    try:
        from . import mcmod
        return mcmod.seed() or {}
    except Exception:
        return {}


def _zh_load():
    with _lock:
        if _zh_mem[0] is None:
            d = read_json(zh_cache_file(), {}) or {}
            _zh_mem[0] = d.get("entries") if isinstance(d, dict) else {}
            if not isinstance(_zh_mem[0], dict):
                _zh_mem[0] = {}
        return _zh_mem[0]


def _zh_save(entries):
    ensure_dir(_root())
    write_json(zh_cache_file(), {"version": 1, "entries": entries})


def _index():
    """合并三张表：随包词库 < 运行中学到的 < 用户自定义。

    自定义词库文件的 mtime 变了就自动重建，用户改完刷新列表即可生效。
    """
    try:
        stamp = os.path.getmtime(zh_custom_file())
    except Exception:
        stamp = 0.0
    with _lock:
        if _idx_mem[0] is not None and stamp == _custom_stamp[0]:
            return _idx_mem[0]
        _custom_stamp[0] = stamp
    idx = {}
    seed = _seed_dict()
    for en, zh in (seed.get("names") or {}).items():
        k = norm_key(en)
        if k and zh:
            idx.setdefault(k, str(zh))
    for zh, ens in (seed.get("reverse") or {}).items():
        for en in (ens or []):
            k = norm_key(en)
            if k and zh:
                idx.setdefault(k, str(zh))
    for k, v in _zh_load().items():
        if isinstance(v, dict):
            zh = v.get("zh")
        else:
            zh = v
        if k and zh:
            idx[str(k)] = str(zh)
    custom = read_json(zh_custom_file(), {}) or {}
    if isinstance(custom, dict):
        for k, zh in custom.items():
            k2 = norm_key(k)
            if k2 and zh:
                idx[k2] = str(zh)
    with _lock:
        _idx_mem[0] = idx
    return idx


def lookup_zh(name="", modid="", filename=""):
    """纯本地查中文名，绝不联网。没收录就返回空串，由调用方退回英文显示名。"""
    idx = _index()
    for k in name_keys(name, modid, filename):
        if k in idx:
            return idx[k]
    return ""


def related_zh(name):
    """标题里包含已收录模组名时，给一个中文关联提示。

    例如 More Mouse Tweaks / AE2 + Mouse Tweaks Fix 没有正式译名，
    但含 Mouse Tweaks → 返回「鼠标手势」。只给提示，不替换原标题、不编造译名。
    """
    low = (name or "").lower()
    if len(low) < 5:
        return ""
    seed = _seed_dict().get("names") or {}
    best_en = ""
    for en in seed:
        e = str(en)
        if len(e) >= 5 and e.lower() in low and len(e) > len(best_en):
            best_en = e
    return str(seed[best_en]) if best_en else ""


def remember_zh(name, zh, keys=()):
    """联网查到中文名后按多个归一 key 落盘，下次断网也能用"""
    zh = (zh or "").strip()
    name = (name or "").strip()
    if not zh or not name:
        return False
    ks = {norm_key(name)}
    for x in (keys or ()):
        k = norm_key(x)
        if k:
            ks.add(k)
    if not ks:
        return False
    _zh_load()                 # 先在锁外确保已加载，避免与 _zh_load 的非可重入锁死锁
    with _lock:
        entries = dict(_zh_mem[0] or {})
        changed = False
        now = int(time.time())
        for k in ks:
            cur = entries.get(k)
            old = cur.get("zh") if isinstance(cur, dict) else cur
            if old != zh:
                entries[k] = {"zh": zh, "en": name, "ts": now}
                changed = True
        if changed:
            if len(entries) > MAX_META_ENTRIES:
                entries = dict(sorted(entries.items(),
                                      key=lambda kv: (kv[1] or {}).get("ts", 0)
                                      if isinstance(kv[1], dict) else 0,
                                      reverse=True)[:MAX_META_ENTRIES])
            _zh_mem[0] = entries
            try:
                _zh_save(entries)
            except Exception:
                pass
            _idx_mem[0] = None
        return changed


def en_for_zh(zh):
    """中文 -> 英文检索词（本地反查，给中文搜索用，不联网）"""
    k = norm_key(zh)
    if not k:
        return []
    out = []
    seed = _seed_dict()
    for en, z in (seed.get("names") or {}).items():
        if norm_key(z) == k:
            out.append(en)
    for z, ens in (seed.get("reverse") or {}).items():
        if norm_key(z) == k:
            out.extend(ens or [])
    for _kk, v in _zh_load().items():
        if isinstance(v, dict) and norm_key(v.get("zh")) == k and v.get("en"):
            out.append(v["en"])
    seen, res = set(), []
    for x in out:
        xl = (x or "").lower()
        if xl and xl not in seen:
            seen.add(xl)
            res.append(x)
        if len(res) >= 3:
            break
    return res


def zh_status():
    """给界面 / 测试看的本地词库规模（logoGuess 也用来确认新版模块已进包）"""
    return {"seed": len((_seed_dict().get("names") or {})),
            "learned": len(_zh_load()),
            "index": len(_index()),
            "logoGuess": True,
            "cacheFile": zh_cache_file(),
            "customFile": zh_custom_file()}


# ---------------- 图标 ----------------

def image_mime(data):
    if not data:
        return ""
    d = data[:16]
    if d[:8] == b"\x89PNG\r\n\x1a\n":
        return "image/png"
    if d[:3] == b"\xff\xd8\xff":
        return "image/jpeg"
    if d[:6] in (b"GIF87a", b"GIF89a"):
        return "image/gif"
    if d[:4] == b"RIFF" and data[8:12] == b"WEBP":
        return "image/webp"
    head = data.lstrip()[:120].lower()
    if head.startswith(b"<?xml") or head.startswith(b"<svg"):
        if b"<svg" in head:
            return "image/svg+xml"
    return ""


def icon_file(key):
    k = _safe_key(key)
    if not k:
        return None
    p = os.path.join(_icon_dir(), k + ".bin")
    return p if os.path.isfile(p) else None


def icon_url(key, version=0):
    u = "/api/icon/" + _safe_key(key) if key else ""
    if u and version:
        u += "?v=%d" % int(version)
    return u


def _store_icon(key, data):
    if not data or len(data) > MAX_ICON or not image_mime(data):
        return False
    try:
        ensure_dir(_icon_dir())
        p = os.path.join(_icon_dir(), _safe_key(key) + ".bin")
        tmp = p + ".tmp"
        with open(tmp, "wb") as f:
            f.write(data)
        os.replace(tmp, p)
        return True
    except Exception:
        return False


def item_icon_key(it):
    """搜索结果 / 收藏的图标缓存 key。

    除了「源 + 项目 id」，还把图标 URL 的指纹拼进去：CurseForge / Modrinth
    换图标时 URL 会变（CF 带时间戳，Modrinth 带内容 hash），这样旧缓存不会
    被一直复用 —— 之前只按 id 命名，项目更新后永远显示老图标。
    """
    src = str(it.get("source") or "x")[:12]
    pid = str(it.get("id") or it.get("slug") or "x")[:40]
    u = str(it.get("icon") or "")
    if u:
        return "src-%s-%s-%s" % (src, pid, hashlib.sha1(u.encode("utf-8", "replace")).hexdigest()[:8])
    return "src-%s-%s" % (src, pid)


def legacy_item_icon_key(it):
    """1.6.7 之前的旧 key（不含图标 URL 指纹），只用于收藏的离线兜底"""
    return "src-%s-%s" % (str(it.get("source") or "x")[:12],
                          str(it.get("id") or it.get("slug") or "x")[:40])


def icon_cache_state(it):
    """new = 有当前 URL 对应的缓存；legacy = 只有 1.6.7 之前按 id 存的老图"""
    try:
        if icon_file(item_icon_key(it)):
            return "new"
        if icon_file(legacy_item_icon_key(it)):
            return "legacy"
    except Exception:
        pass
    return ""


def cached_icon(item_or_key, allow_legacy=False):
    if isinstance(item_or_key, str):
        p = icon_file(item_or_key)
    else:
        p = icon_file(item_icon_key(item_or_key))
        if not p and allow_legacy:
            # 收藏是以前存的：旧 key 下可能还有一张老图，断网时总比裂图强。
            # 搜索 / 项目详情不这么干 —— 那里必须优先拿 URL 对应的新图。
            p = icon_file(legacy_item_icon_key(item_or_key))
    if not p:
        return ""
    try:
        ver = int(os.path.getmtime(p))
    except Exception:
        ver = 0
    return icon_url(os.path.splitext(os.path.basename(p))[0], ver)


ICON_REFRESH_SEC = 6 * 24 * 3600   # 远程图标最长复用 6 天；URL 变了会立刻重新下载


def cache_icon(url, key, online=True, max_age=ICON_REFRESH_SEC):
    """把远程图标下到本地。

    - 文件不存在：下载；
    - 文件存在但 URL 已变（key 含 URL 指纹）：调用方拿到的是新 key，自然 Miss；
    - 文件存在但超过 max_age：后台/调用线程重新拉一次，拉失败继续用旧图。
    """
    if not url or not key:
        return ""
    k = _safe_key(key)
    old = icon_file(k)
    if old:
        try:
            age = time.time() - os.path.getmtime(old)
        except Exception:
            age = 0
        if age < max_age:
            try:
                return icon_url(k, int(os.path.getmtime(old)))
            except Exception:
                return icon_url(k)
    if not online or not str(url).startswith(("http://", "https://")):
        return icon_url(k) if old else ""
    if time.time() - _net_fail[0] < 60:
        return icon_url(k) if old else ""
    try:
        from . import net
        data = net.http_get(url, timeout=8, retries=0, raw=True, use_mirror="official")
        if _store_icon(k, data):
            _net_fail[0] = 0.0
            p = icon_file(k)
            try:
                return icon_url(k, int(os.path.getmtime(p))) if p else icon_url(k)
            except Exception:
                return icon_url(k)
    except Exception:
        _net_fail[0] = time.time()
    return icon_url(k) if old else ""


def cache_icons_bg(items, online=True):
    """后台补齐搜索结果图标，不阻塞接口响应"""
    if not items or not online:
        return
    todo = []
    for it in items[:40]:
        u = it.get("icon")
        if not u or not str(u).startswith(("http://", "https://")):
            continue
        k = _safe_key(item_icon_key(it))
        p = icon_file(k)
        stale = False
        if p:
            try:
                stale = (time.time() - os.path.getmtime(p)) > ICON_REFRESH_SEC
            except Exception:
                stale = True
        if not p or stale:
            todo.append((u, k))
    if not todo:
        return

    def run():
        try:
            with ThreadPoolExecutor(max_workers=min(4, len(todo))) as ex:
                list(ex.map(lambda t: cache_icon(t[0], t[1], True), todo))
        except Exception:
            pass

    try:
        threading.Thread(target=run, name="modicon-cache", daemon=True).start()
    except Exception:
        pass


# ---------------- 读包内元数据 ----------------

def _unquote(v):
    v = (v or "").strip()
    if len(v) >= 2 and v[0] == v[-1] and v[0] in "\"'":
        return v[1:-1]
    return v


_IMG_EXT = (".png", ".jpg", ".jpeg", ".webp")
_GAME_TEX = ("/textures/item/", "/textures/block/", "/textures/gui/",
             "/textures/entity/", "/textures/models/", "/textures/misc/advancement")


def _guess_logo(names):
    """元数据没声明图标时，找包里「像 logo」的图片。

    实测有模组把 logo 放在 assets/<id>/textures/misc/mod_logo.png 却完全不写
    logoFile（Alex's Caves、Citadel、RetroDamageIndicators…）。只认 basename
    含 logo 的，以及不在游戏纹理路径下的 pack/icon，避免抓到物品或进度图标。
    """
    best = []
    for n in names:
        low = n.replace("\\", "/").lower()
        if not low.endswith(_IMG_EXT):
            continue
        base = low.rsplit("/", 1)[-1]
        if "logo" in base:
            score = 3 if base.startswith(("mod_logo", "modlogo")) else 2
            if "/advancement/" in low:
                score -= 2
            # 物品 / 方块 / GUI 纹理里的 xxx_logo.png 通常是贴图，不是模组图标
            if any(s in ("/" + low) for s in ("/textures/item/", "/textures/block/",
                                              "/textures/gui/", "/textures/entity/")):
                score -= 2
        elif base in ("pack.png", "icon.png", "modicon.png", "mod_icon.png", "favicon.png"):
            score = 0 if any(s in ("/" + low) for s in _GAME_TEX) else 1
        else:
            continue
        if score > 0:
            best.append((score, -len(n), n))
    if not best:
        return ""
    best.sort(reverse=True)
    return best[0][2]


def _find_member(names, hint):
    """icon / logoFile 声明的路径在 zip 里大小写、前缀都可能对不上，逐级兜底。

    最后一级是启发式：没声明就找包里像 logo 的图片（很多 NeoForge 模组省了这行）。
    """
    norm = {n.replace("\\", "/"): n for n in names}
    h = (hint or "").replace("\\", "/").lstrip("/")
    if h and h in norm:
        return norm[h]
    if h:
        for n in norm:
            if n.lower() == h.lower():
                return norm[n]
        base = h.rsplit("/", 1)[-1].lower()
        for n in norm:
            if n.lower().endswith("/" + base) or n.lower() == base:
                return norm[n]
    for cand in ("pack.png", "icon.png", "logo.png", "logoFile.png", "modicon.png"):
        for n in norm:
            if n.lower().endswith("/" + cand) or n.lower() == cand:
                return norm[n]
    return _guess_logo(names)


def read_jar_meta(path, key=""):
    """读 jar / zip 内的元数据并导出图标。返回可 JSON 序列化的 dict。

    支持 fabric.mod.json / quilt.mod.json / mcmod.info /
    META-INF/mods.toml / neoforge.mods.toml / pack.mcmeta。
    只做轻量解析，任何异常都降级成「按文件名猜」。
    """
    out = {"name": "", "modid": "", "version": "", "description": "", "icon": ""}
    if not path or not os.path.isfile(path):
        return out
    try:
        with zipfile.ZipFile(path) as z:
            names = [n for n in z.namelist() if n and not n.endswith("/")]
            nset = set(names)

            def txt(n):
                try:
                    return z.read(n).decode("utf-8", "replace")
                except Exception:
                    return ""

            icon_hint = ""
            for fn in ("fabric.mod.json", "quilt.mod.json"):
                if fn not in nset:
                    continue
                try:
                    d = json.loads(txt(fn))
                    out["modid"] = out["modid"] or str(
                        d.get("id") or ((d.get("quilt_loader") or {}).get("id")) or "")
                    out["name"] = out["name"] or str(d.get("name") or "")
                    out["version"] = out["version"] or str(d.get("version") or "")
                    out["description"] = out["description"] or str(d.get("description") or "")
                    ic = d.get("icon")
                    if isinstance(ic, dict):
                        try:
                            ic = sorted(ic.items(), key=lambda kv: int(kv[0]))[-1][1]
                        except Exception:
                            ic = next(iter(ic.values()), "")
                    icon_hint = icon_hint or str(ic or "")
                except Exception:
                    pass
            if "mcmod.info" in nset:
                try:
                    d = json.loads(txt("mcmod.info"))
                    lst = (d if isinstance(d, list)
                           else (d.get("modList") or [d]) if isinstance(d, dict) else [])
                    for m in lst:
                        if not isinstance(m, dict):
                            continue
                        out["modid"] = out["modid"] or str(m.get("modid") or m.get("id") or "")
                        out["name"] = out["name"] or str(m.get("name") or "")
                        out["version"] = out["version"] or str(m.get("version") or "")
                        out["description"] = out["description"] or str(m.get("description") or "")
                        icon_hint = icon_hint or str(m.get("logoFile") or "")
                except Exception:
                    pass
            for fn in ("META-INF/mods.toml", "META-INF/neoforge.mods.toml"):
                if fn not in nset:
                    continue
                t = txt(fn)
                m = re.search(r'(?mi)^\s*modId\s*=\s*"([^"]+)"', t)
                if m:
                    out["modid"] = out["modid"] or m.group(1)
                m = re.search(r'(?mi)^\s*version\s*=\s*"([^"]+)"', t)
                if m:
                    out["version"] = out["version"] or m.group(1)
                m = re.search(r'(?mi)^\s*displayName\s*=\s*"([^"]+)"', t)
                if m:
                    out["name"] = out["name"] or m.group(1)
                m = re.search(r'(?mi)^\s*logoFile\s*=\s*"([^"]+)"', t)
                if m:
                    icon_hint = icon_hint or m.group(1)
                m = re.search(r"(?mi)^\s*description\s*=\s*['\"]([^'\"]{1,300})", t)
                if m:
                    out["description"] = out["description"] or m.group(1)
            if "pack.mcmeta" in nset:
                try:
                    d = json.loads(txt("pack.mcmeta"))
                    pack = d.get("pack") or {}
                    desc = pack.get("description")
                    if isinstance(desc, dict):
                        desc = desc.get("text") or ""
                    out["description"] = out["description"] or str(desc or "")
                    icon_hint = icon_hint or str(pack.get("icon") or "")
                except Exception:
                    pass
            # NeoForge 的 ${file.jarVersion} 真值在 MANIFEST.MF
            if out["version"].startswith("${") and "META-INF/MANIFEST.MF" in nset:
                m = re.search(r"(?mi)^Implementation-Version:\s*(\S+)",
                              txt("META-INF/MANIFEST.MF"))
                if m:
                    out["version"] = m.group(1)
            member = _find_member(names, icon_hint)
            if member:
                # 别为了一张图片把几十 MB 的纹理读进内存
                try:
                    if z.getinfo(member).file_size > MAX_ICON:
                        member = ""
                except Exception:
                    pass
            if member:
                try:
                    data = z.read(member)
                    if _store_icon(key or file_key(path), data):
                        out["icon"] = _safe_key(key or file_key(path))
                except Exception:
                    pass
    except Exception:
        pass
    out["description"] = out["description"][:200]
    return out


# ---------------- 已安装列表增强 ----------------

def _meta_load():
    with _lock:
        if _meta_mem[0] is None:
            d = read_json(meta_cache_file(), {}) or {}
            _meta_mem[0] = d.get("items") if isinstance(d, dict) else {}
            if not isinstance(_meta_mem[0], dict):
                _meta_mem[0] = {}
        return _meta_mem[0]


def _meta_save(items):
    ensure_dir(_root())
    write_json(meta_cache_file(), {"version": 1, "items": items})


def _apply_meta(it, meta):
    fn = it.get("name") or ""
    it["displayName"] = meta.get("name") or guess_display(fn)
    it["modid"] = meta.get("modid") or ""
    it["modVersion"] = meta.get("version") or ""
    it["description"] = meta.get("description") or ""
    it["icon"] = icon_url(meta["icon"]) if meta.get("icon") else ""
    it["iconLocal"] = it["icon"]


def enrich(items, kind="mod"):
    """给 list_installed() 的每一项补显示名 / modid / 版本 / 图标 / 中文名。

    全程只读本地文件，绝不联网；大整合包靠 path+mtime+size 缓存避免反复开包。
    """
    if not items:
        return items
    supported = kind in ("mod", "plugin", "shader", "resourcepack", "datapack")
    cache = _meta_load()
    todo = []
    for it in items:
        if not supported or not it.get("path"):
            _apply_meta(it, {})
            continue
        k = file_key(it.get("path"), it.get("mtime"), it.get("size"))
        hit = cache.get(k)
        if isinstance(hit, dict):
            _apply_meta(it, hit)
        else:
            todo.append((it, k))
    if todo:
        def work(t):
            it, k = t
            return read_jar_meta(it.get("path"), k)
        try:
            with ThreadPoolExecutor(max_workers=min(6, len(todo))) as ex:
                metas = list(ex.map(work, todo))
        except Exception:
            metas = [work(t) for t in todo]
        with _lock:
            for (it, k), meta in zip(todo, metas):
                cache[k] = meta
                _apply_meta(it, meta)
            if len(cache) > MAX_META_ENTRIES:
                keep = dict(list(cache.items())[-MAX_META_ENTRIES:])
                cache.clear()
                cache.update(keep)
            try:
                _meta_save(cache)
            except Exception:
                pass
    # 中文名一律走本地对照表（含用户自定义），列表刷新不会被网络拖慢
    for it in items:
        it["zhName"] = lookup_zh(name=it.get("displayName") or "",
                                 modid=it.get("modid") or "",
                                 filename=it.get("name") or "")
    return items
