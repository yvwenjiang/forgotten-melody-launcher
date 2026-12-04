# -*- coding: utf-8 -*-
"""MC百科（mcmod.cn）查询：拿中文简介 + 详情页链接"""
import os
import re
import html
import time
import random
import threading
import urllib.parse
import urllib.request
import ssl
import sys

from .util import GAME_ROOT, read_json, write_json, ensure_dir

CACHE_FILE = os.path.join(GAME_ROOT, "cache", "mcmod.json")
UA = ("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
      "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
SEARCH = "https://search.mcmod.cn/s?key=%s"
CLASS = "https://www.mcmod.cn/class/%s.html"
TTL = 7 * 86400

_lock = threading.Lock()
_cache = None
_dirty = [False]
_ctx = ssl.create_default_context()
_ctx.check_hostname = False
_ctx.verify_mode = ssl.CERT_NONE


def _load():
    global _cache
    if _cache is None:
        _cache = read_json(CACHE_FILE, {}) or {}
    return _cache


def _save():
    if not _dirty[0]:
        return
    ensure_dir(os.path.dirname(CACHE_FILE))
    try:
        write_json(CACHE_FILE, _cache)
        _dirty[0] = False
    except Exception:
        pass


_rate_lock = threading.Lock()
_rate_last = [0.0]
MIN_GAP = 1.0           # 单通道，至少间隔 1 秒（再叠随机抖动），不做"机器人式"连击
JITTER = 0.6
HOURLY_LIMIT = 120      # 每小时最多 120 次，超了就歇一会儿
_guard = {"until": 0.0, "stamps": [], "reason": ""}

BLOCK_MARKS = ("人机验证", "安全验证", "访问验证", "请求过于频繁", "验证码",
               "captcha", "too many requests", "access denied")


def _throttle():
    with _rate_lock:
        gap = MIN_GAP - (time.time() - _rate_last[0])
        if gap > 0:
            time.sleep(gap + random.uniform(0, JITTER))
        _rate_last[0] = time.time()


def _guard_ok():
    now = time.time()
    with _rate_lock:
        _guard["stamps"] = [t for t in _guard["stamps"] if now - t < 3600]
        if _guard["until"] > now:
            return False
        if len(_guard["stamps"]) >= HOURLY_LIMIT:
            _guard["until"] = now + 600
            _guard["reason"] = "每小时请求数已达上限"
            return False
        _guard["stamps"].append(now)
    return True


def _cooldown(seconds, reason):
    with _rate_lock:
        _guard["until"] = max(_guard["until"], time.time() + seconds)
        _guard["reason"] = reason


def status():
    """给界面/日志看的礼貌请求状态"""
    now = time.time()
    with _rate_lock:
        _guard["stamps"] = [t for t in _guard["stamps"] if now - t < 3600]
        return {"cool": max(0, int(_guard["until"] - now)), "used": len(_guard["stamps"]),
                "limit": HOURLY_LIMIT, "reason": _guard["reason"]}


def _looks_blocked(page):
    if not page or len(page) < 600:
        return True
    low = page[:5000].lower()
    return any(m.lower() in low for m in BLOCK_MARKS)


def _get(url, timeout=15, retries=2):
    last = None
    for i in range(retries + 1):
        try:
            if not _guard_ok():
                raise RuntimeError("MC百科请求已暂停（%s）" % (status().get("reason") or "冷却中"))
            _throttle()
            req = urllib.request.Request(url, headers={
                "User-Agent": UA,
                "Accept": "text/html,application/xhtml+xml",
                "Accept-Language": "zh-CN,zh;q=0.9,en;q=0.8",
            })
            with urllib.request.urlopen(req, timeout=timeout, context=_ctx) as r:
                return r.read().decode("utf-8", "replace")
        except Exception as e:
            last = e
            if i < retries:
                time.sleep(0.6 * (i + 1))
    raise last


def _strip(s):
    s = re.sub(r"<script[\s\S]*?</script>", " ", s)
    s = re.sub(r"<style[\s\S]*?</style>", " ", s)
    s = re.sub(r"<[^>]+>", " ", s)
    s = html.unescape(s).replace("\xa0", " ")
    s = re.sub(r"\s+", " ", s).strip()
    return s


def search_url(name):
    return SEARCH % urllib.parse.quote(name or "")


def lookup(name, timeout=15):
    """按名称查 MC百科，返回 {found,id,title,summary,url,match}"""
    name = (name or "").strip()
    if not name:
        return {"found": False, "url": search_url("")}
    key = name.lower()
    c = _load()
    hit = c.get(key)
    if hit and time.time() - hit.get("ts", 0) < TTL:
        return hit

    out = {"found": False, "url": search_url(name), "name": name}
    try:
        page = _get(search_url(name), timeout=timeout)
        items = []
        for m in re.finditer(r'<a[^>]+href="(?:https?://www\.mcmod\.cn)?/class/(\d+)\.html"[^>]*>([\s\S]{0,240}?)</a>', page):
            cid, raw = m.group(1), _strip(m.group(2))
            if raw and cid not in [i[0] for i in items]:
                items.append((cid, raw))
        if not items:
            raise RuntimeError("没有搜索结果")

        # 优先选标题里带英文名的（MC百科标题常见「中文名 (English Name)」）
        chosen = None
        low = key.replace(" ", "")
        for cid, title in items:
            t = title.lower().replace(" ", "")
            if low and low in t:
                chosen = (cid, title)
                break
        match = "exact"
        if not chosen:
            chosen, match = items[0], "loose"

        cid, title = chosen
        detail = _get(CLASS % cid, timeout=timeout)
        summary = ""
        m = re.search(r'class="[^"]*\bcommon-text\b[^"]*"[^>]*>', detail)
        if m:
            tail = detail[m.end():m.end() + 6000]
            summary = _strip(tail)[:900]
        if len(summary) > 900:
            summary = summary[:900].rstrip() + "…"
        if not summary:
            m2 = re.search(r'<meta name="description" content="([^"]*)"', detail)
            summary = html.unescape(m2.group(1)) if m2 else ""
        out = {
            "found": True, "id": cid, "title": title, "summary": summary,
            "url": CLASS % cid, "match": match, "name": name,
            "searchUrl": search_url(name), "ts": int(time.time()),
        }
        with _lock:
            c[key] = out
            _dirty[0] = True
        _save()
        return out
    except Exception:
        # 失败只短暂记住（2 分钟），否则一次限速会让这个词永久查不到
        out["ts"] = int(time.time()) - TTL + 120
        with _lock:
            c[key] = out
            _dirty[0] = True
        _save()
        return out


CACHE_KEY_PREFIX = "s::"
EN_IN_TITLE = re.compile(r"[（(]\s*([A-Za-z0-9][A-Za-z0-9 '&+\-_.:!?/]*?)\s*[)）]")
CJK_HEAD = re.compile(r"^([^()（）]+)")


def _clean_title(html):
    """搜索结果标题：去标签、去掉混进来的 URL、把被标签拆开的中文空格合并回去"""
    t = _strip(html)
    if not t:
        return ""
    if "mcmod.cn" in t or "/class/" in t or t.lower().endswith(".html"):
        return ""
    t = re.sub(r"(?<=[\u4e00-\u9fff])\s+(?=[\u4e00-\u9fff])", "", t)
    return t.strip()


def search_titles(keyword, limit=6, timeout=15):
    """MC百科搜索结果的标题列表（形如 「鼠标手势 ( Mouse Tweaks )」）"""
    keyword = (keyword or "").strip()
    if not keyword:
        return []
    key = CACHE_KEY_PREFIX + keyword.lower()
    c = _load()
    hit = c.get(key)
    if hit and time.time() - hit.get("ts", 0) < TTL:
        return hit.get("titles") or []
    titles = []
    for attempt in (0, 1):
        try:
            page = _get(search_url(keyword), timeout=timeout)
            if _looks_blocked(page):
                _cooldown(1800, "疑似触发人机验证")
                return []
            for m in re.finditer(
                    r'<a[^>]+href="(?:https?://www\.mcmod\.cn)?/class/(\d+)\.html"[^>]*>([\s\S]{0,240}?)</a>', page):
                raw = _clean_title(m.group(2))
                if raw and raw not in titles:
                    titles.append(raw)
        except Exception:
            pass
        if titles:
            break
        time.sleep(0.5)
    titles = titles[:max(1, limit)]
    if not titles:
        c[key] = {"ts": int(time.time()) - TTL + 15, "titles": []}   # 负缓存 15 秒
        _save()
        return []
    c[key] = {"ts": int(time.time()), "titles": titles}
    _save()
    return titles


def english_names(keyword, limit=3, timeout=15):
    """从搜索结果标题里抽出官方英文名：『鼠标手势 ( Mouse Tweaks )』-> Mouse Tweaks"""
    out = list(seed_en(keyword))
    if len(out) >= limit:
        return out[:limit]
    if status().get("cool", 0) > 0:
        return out[:limit]
    for t in search_titles(keyword, limit=8, timeout=timeout):
        found = False
        for m in EN_IN_TITLE.finditer(t):
            en = m.group(1).strip(" .-")
            if 2 <= len(en) <= 40 and re.search(r"[A-Za-z]", en):
                if en.lower() not in [x.lower() for x in out]:
                    out.append(en)
                found = True
        # 标题本身就是英文（没括号）
        if not found and not re.search(r"[\u4e00-\u9fff]", t) and 2 <= len(t) <= 40:
            if t.lower() not in [x.lower() for x in out]:
                out.append(t)
        if len(out) >= limit:
            break
    return out[:limit]


def chinese_name(title):
    """从『[XMM] 中文名 ( English )』里取中文名"""
    t = (title or "").strip()
    if not t:
        return ""
    t = re.sub(r"^\[[^\]]{1,14}\]\s*", "", t)      # 去掉 [FD] / [ JEI ] 这类缩写前缀
    m = CJK_HEAD.match(t)
    head = (m.group(1) if m else t).strip(" ·-—")
    if re.search(r"[\u4e00-\u9fff]", head):
        return head
    return ""


def zh_name(name, timeout=12, offline=False):
    """只查搜索页就拿中文名（不请求详情页，快且不易被限速）。

    offline=True 时只读内置词库与已有磁盘缓存，绝不发起任何网络请求。
    """
    name = (name or "").strip()
    if not name:
        return ""
    builtin = seed_zh(name)
    if builtin:
        return builtin
    key = name.lower()
    c = _load()
    hit = c.get(key)
    if hit and hit.get("found") and hit.get("title"):
        zh = chinese_name(hit["title"])
        if zh:
            return zh
    if offline:
        return ""
    titles = search_titles(name, limit=8, timeout=timeout)
    if not titles:
        return ""
    low = key.replace(" ", "").replace("-", "").replace("'", "")
    best = None
    for t in titles:
        tt = t.lower().replace(" ", "").replace("-", "").replace("'", "")
        if low and low in tt:
            best = t
            break
    if best is None:
        # 英文名里的每个词都出现（如 Xaero's Minimap -> xaero 的小地图）
        words = [w for w in re.split(r"[^a-z0-9]+", key) if len(w) > 2]
        for t in titles:
            tt = t.lower()
            if words and all(w in tt for w in words):
                best = t
                break
    if best is None:
        return ""
    return chinese_name(best)


# ---------------- 内置词库（不联网，优先使用） ----------------

def _asset_path(name):
    cands = []
    try:
        from .util import BASE_DIR
        cands.append(os.path.join(BASE_DIR, "app", "assets", name))
    except Exception:
        pass
    base = getattr(sys, "_MEIPASS", "") or ""
    if base:
        cands.append(os.path.join(base, "assets", name))
    cands.append(os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))),
                              "assets", name))
    for c in cands:
        if c and os.path.isfile(c):
            return c
    return ""


_SEED = [None]


def seed():
    if _SEED[0] is None:
        p = _asset_path("zh_names.json")
        try:
            _SEED[0] = read_json(p, {}) if p else {}
        except Exception:
            _SEED[0] = {}
    return _SEED[0]


def seed_zh(name):
    """从内置词库取中文名（大小写不敏感）"""
    names = seed().get("names") or {}
    if name in names:
        return names[name]
    low = name.strip().lower()
    for k, v in names.items():
        if k.lower() == low:
            return v
    return ""


def seed_en(keyword):
    """从内置词库反查英文名"""
    rev = seed().get("reverse") or {}
    return list(rev.get(keyword) or [])
