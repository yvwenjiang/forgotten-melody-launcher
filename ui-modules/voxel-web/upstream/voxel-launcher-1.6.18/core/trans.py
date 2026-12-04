# -*- coding: utf-8 -*-
"""资源简介自动汉化：多源免费翻译接口 + 本地缓存"""
import os
import re
import json
import time
import hashlib
import threading
import urllib.parse
import http.cookiejar
import urllib.request
import ssl

from . import net
from .util import GAME_ROOT, ensure_dir, read_json, write_json

CACHE_FILE = os.path.join(GAME_ROOT, "cache", "translate.json")
SEP = "\n@@@\n"
MAX_CHUNK = 450          # 单次请求字符上限（MyMemory 限制约 500）
_latin = re.compile(r"[A-Za-z]")
_cjk = re.compile(r"[\u4e00-\u9fff]")

_lock = threading.Lock()
_cache = None
_dirty = [False]
_last_call = [0.0]


CACHE_VER = 3


def _load():
    global _cache
    if _cache is None:
        data = read_json(CACHE_FILE, {}) or {}
        if data.get("__ver") != CACHE_VER:
            data = {"__ver": CACHE_VER}   # 词表/引擎升级后旧译文作废
            _dirty[0] = True
        _cache = data
    return _cache


def _save():
    if not _dirty[0]:
        return
    c = _load()
    if len(c) > 4000:   # 控制体积，保留最近 2500 条
        items = [("__ver", CACHE_VER)] + [kv for kv in list(c.items()) if kv[0] != "__ver"][-2500:]
        c = dict(items)
        _cache.clear()
        _cache.update(c)
    try:
        write_json(CACHE_FILE, c)
        _dirty[0] = False
    except Exception:
        pass


def _key(text):
    return hashlib.md5(text.encode("utf-8")).hexdigest()[:16]


def need_translate(text):
    """判断是否值得翻译：有英文、且中文占比很低"""
    if not text or len(text.strip()) < 3:
        return False
    if not _latin.search(text):
        return False
    cn = len(_cjk.findall(text))
    return cn * 4 < len(text)


def _chunks(text, limit=MAX_CHUNK):
    """按句子边界切分，保证每段不超过 limit"""
    text = text.strip()
    if len(text) <= limit:
        return [text]
    parts = re.split(r"(?<=[.!?;:])\s+|\n+", text)
    out, buf = [], ""
    for p in parts:
        if not p:
            continue
        if len(buf) + len(p) + 1 <= limit:
            buf = (buf + " " + p).strip()
        else:
            if buf:
                out.append(buf)
            while len(p) > limit:
                cut = p.rfind(" ", 0, limit)
                cut = cut if cut > limit * 0.5 else limit
                out.append(p[:cut])
                p = p[cut:].strip()
            buf = p
    if buf:
        out.append(buf)
    return out


def _throttle():
    with _lock:
        dt = time.time() - _last_call[0]
        if dt < 0.35:
            time.sleep(0.35 - dt)
        _last_call[0] = time.time()


UA_BROWSER = ("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
              "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
_bing = {"opener": None, "ig": None, "key": None, "token": None, "ts": 0}


def _bing_session(force=False):
    """Bing 需要先取页面拿到 IG / key / token，并保留会话 Cookie"""
    if not force and _bing["opener"] and time.time() - _bing["ts"] < 1500:
        return _bing
    ctx = ssl.create_default_context()
    ctx.check_hostname = False
    ctx.verify_mode = ssl.CERT_NONE
    cj = http.cookiejar.CookieJar()
    op = urllib.request.build_opener(urllib.request.HTTPSHandler(context=ctx),
                                     urllib.request.HTTPCookieProcessor(cj))
    req = urllib.request.Request("https://cn.bing.com/translator",
                                 headers={"User-Agent": UA_BROWSER})
    html = op.open(req, timeout=15).read().decode("utf-8", "replace")
    m_ig = re.search(r'IG:"([^"]+)"', html)
    m_pk = re.search(r"params_AbusePreventionHelper\s*=\s*\[([^\]]+)\]", html)
    if not m_ig or not m_pk:
        raise RuntimeError("bing 页面结构变化")
    parts = [x.strip().strip('"') for x in m_pk.group(1).split(",")]
    _bing.update({"opener": op, "ig": m_ig.group(1), "key": parts[0],
                  "token": parts[1] if len(parts) > 1 else "", "ts": time.time()})
    return _bing


def _bing_translate(text, to="zh-CN", retry=True):
    for attempt in range(2 if retry else 1):
        st = _bing_session(force=attempt > 0)
        form = urllib.parse.urlencode({
            "fromLang": "auto-detect", "text": text,
            "to": "zh-Hans" if to.startswith("zh") else to,
            "token": st["token"], "key": st["key"],
        }).encode()
        url = "https://cn.bing.com/ttranslatev3?isVertical=1&IG=%s&IID=translator.5028.1" % st["ig"]
        req = urllib.request.Request(url, data=form, headers={
            "User-Agent": UA_BROWSER,
            "Content-Type": "application/x-www-form-urlencoded",
            "Referer": "https://cn.bing.com/translator",
            "Origin": "https://cn.bing.com",
        })
        try:
            data = json.loads(st["opener"].open(req, timeout=15).read().decode("utf-8", "replace"))
            if isinstance(data, dict) and data.get("statusCode"):
                raise RuntimeError("bing: %s" % data.get("statusCode"))
            out = data[0]["translations"][0]["text"]
            if not out:
                raise RuntimeError("bing 无译文")
            return out
        except Exception:
            if attempt == 0:
                continue
            raise
    raise RuntimeError("bing 失败")


def _mymemory(text, to="zh-CN", src=None):
    lang = "zh-CN" if to.startswith("zh") else to
    source = src or ("zh-CN" if _cjk.search(text) and to != "zh-CN" else "en")
    url = "https://api.mymemory.translated.net/get?q=%s&langpair=%s|%s" % (
        urllib.parse.quote(text), source, lang)
    data = net.http_get_json(url, timeout=15, retries=1, use_mirror="official")
    if str(data.get("responseStatus")) != "200":
        raise RuntimeError("mymemory: %s" % data.get("responseDetails"))
    out = (data.get("responseData") or {}).get("translatedText") or ""
    if not out or out.strip().upper() == text.strip().upper():
        raise RuntimeError("mymemory 无有效译文")
    return out


def _google(text, to="zh-CN"):
    url = ("https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=%s&dt=t&q=%s"
           % (to, urllib.parse.quote(text)))
    data = net.http_get_json(url, timeout=10, retries=1, use_mirror="official")
    # 返回 [[["译文","原文",...],...], ...]
    try:
        segs = data[0] or []
        out = "".join(s[0] for s in segs if s and s[0])
    except Exception:
        out = ""
    if not out:
        raise RuntimeError("google 无译文")
    return out


PROVIDERS = [("bing", _bing_translate), ("mymemory", _mymemory), ("google", _google)]

# 机器翻译常见的 MC 术语误译，统一纠正
GLOSSARY = [
    ("库存排序", "背包整理"), ("库存管理", "背包管理"), ("库存", "背包"),
    ("物品排序", "背包整理"), ("物品栏管理", "背包管理"),
    ("排序模块", "整理模组"), ("物品栏", "背包"),
    ("模块", "模组"), ("插件模组", "插件"),
    ("暴民", "怪物"), ("生物群落", "生物群系"),
    ("纹理包", "材质包"), ("纹理", "材质"), ("资源包", "资源包"),
    ("着色器", "光影"), ("阴影包", "光影"),
    ("红石粉", "红石"), ("工艺", "合成"),
    ("区块加载器", "区块加载器"), ("世界生成", "世界生成"),
    ("原版游戏", "原版"), ("游戏模式", "游戏模式"),
]


def _fix(text, src=""):
    if not text:
        return text
    for a, b in GLOSSARY:
        if a != b:
            text = text.replace(a, b)
    low = (src or "").lower()
    if re.search(r"\bmobs?\b", low):
        text = text.replace("群体", "怪物").replace("暴民", "怪物")
    if re.search(r"\binventor", low):
        text = text.replace("库存", "背包")
    if re.search(r"\bshaders?\b", low):
        text = text.replace("着色器", "光影")
    return text


def _translate_raw(text):
    """翻译一段文本（不超过 MAX_CHUNK）"""
    last = None
    for name, fn in PROVIDERS:
        try:
            _throttle()
            return fn(text)
        except Exception as e:
            last = e
            continue
    raise RuntimeError(str(last) if last else "翻译服务不可用")


def translate(text, to="zh-CN"):
    """翻译任意长度文本；失败时返回原文"""
    if not need_translate(text):
        return text
    c = _load()
    k = _key(text)
    if k in c:
        return c[k]
    try:
        outs = []
        for ch in _chunks(text):
            ck = _key("chunk:" + ch)
            if ck in c:
                outs.append(c[ck])
                continue
            zh = _fix(_translate_raw(ch), ch)
            with _lock:
                c[ck] = zh
                _dirty[0] = True
            outs.append(zh)
        result = "".join(outs) if _cjk.search("".join(outs)) else " ".join(outs)
        with _lock:
            c[k] = result
            _dirty[0] = True
        _save()
        return result
    except Exception:
        return text


def translate_batch(texts, to="zh-CN", chunk_chars=MAX_CHUNK):
    """批量翻译短文本（用分隔符一次请求），返回与输入等长的列表"""
    n = len(texts)
    result = list(texts)
    c = _load()
    todo = []
    for i, t in enumerate(texts):
        if not need_translate(t):
            continue
        k = _key(t)
        if k in c:
            result[i] = c[k]
        else:
            todo.append((i, t))
    if not todo:
        return result

    # 分组打包，避免超长
    groups, cur, size = [], [], 0
    for i, t in todo:
        if size + len(t) + len(SEP) > chunk_chars and cur:
            groups.append(cur)
            cur, size = [], 0
        cur.append((i, t))
        size += len(t) + len(SEP)
    if cur:
        groups.append(cur)

    for g in groups:
        joined = SEP.join(t for _, t in g)
        try:
            _throttle()
            zh_joined = _translate_raw(joined) if len(g) == 1 else None
            if zh_joined is None:
                zh_joined = _translate_raw(joined)
            parts = zh_joined.split("@@@")
            if len(parts) != len(g):
                # 分隔符被吞了，退回逐条翻译
                for i, t in g:
                    result[i] = translate(t, to)
                continue
            for (i, t), zh in zip(g, parts):
                zh = zh.strip()
                if zh:
                    zh = _fix(zh, t)
                    result[i] = zh
                    with _lock:
                        c[_key(t)] = zh
                        _dirty[0] = True
        except Exception:
            for i, t in g:
                result[i] = t
    _save()
    return result


EN_FIX = [
    (r"\bmodules?\b", "mod"), (r"\bmod pack\b", "modpack"),
    (r"\btexture packs?\b", "resource pack"), (r"\bshadow packs?\b", "shader"),
    (r"\blight and shadow\b", "shader"), (r"\bshader pack\b", "shader"),
    (r"\binventory (sorting|organizing)\b", "inventory sorting"),
    (r"\bplug-?ins?\b", "plugin"), (r"\bdata packs?\b", "datapack"),
    (r"\bmini-?maps?\b", "minimap"), (r"\bautomated?\b", "auto"),
]


def _fix_en(text):
    out = text or ""
    for pat, rep in EN_FIX:
        out = re.sub(pat, rep, out, flags=re.I)
    return out


def to_english(text, timeout=12):
    """中 -> 英（把中文搜索词换成英文，用于检索英文资源）

    成功结果落盘缓存：翻译服务偶尔限速/抽风，不能这次翻出来、下次又变回原文。
    依次尝试 Bing / MyMemory / Google，任一成功即可。
    """
    text = (text or "").strip()
    if not text:
        return ""
    if not _cjk.search(text):
        return text
    k = "en:" + _key(text)
    try:
        hit = _load().get(k)
        if hit and not _cjk.search(hit):
            return hit
    except Exception:
        pass
    providers = (
        lambda: _bing_translate(text, to="en"),
        lambda: _mymemory(text, to="en", src="zh-CN"),
        lambda: _google(text, to="en"),
    )
    for call in providers:
        try:
            _throttle()
            out = call()
            if out and not _cjk.search(out):
                out = _fix_en(out)
                try:
                    c = _load()
                    with _lock:
                        c[k] = out
                        _dirty[0] = True
                    _save()
                except Exception:
                    pass
                return out
        except Exception:
            continue
    return ""
