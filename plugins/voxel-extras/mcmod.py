# SPDX-License-Identifier: LGPL-3.0-or-later
# Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
# 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。

"""模组中文名：MC百科查表（带词库缓存与限额）。

内核里有一份内置词库（55 条常见模组），够覆盖大多数整合包。这个模块做内核不做的事：
**真去 MC百科查**，把结果落进插件自己的词库，下次离线也能用。

三条自我约束（MC百科没有公开 API，抓页面要有分寸）：

1. **每小时最多 40 次**，两次之间至少 3 秒；
2. **只查没有任何本地结果的名字**；
3. 抓不到就返回「未命中」，不重试、不猜、不编。
"""

import json
import os
import re
import time
import urllib.parse
import urllib.request

SEARCH_URL = "https://search.mcmod.cn/s?key=%s"
ITEM_URL = "https://www.mcmod.cn/item/%s.html"
HOUR_LIMIT = 40
MIN_GAP = 3.0
UA = "Mozilla/5.0 (compatible; UnfinishedStrings/1.0; +https://github.com/yvwenjiang/forgotten-melody-launcher)"

#: MC百科搜索结果的标题形如 `钠 (Sodium) - MC百科|最大的Minecraft中文MOD百科`
TITLE_RE = re.compile(r"<div class=\"result-item-title\">(.*?)</div>", re.S)
LINK_RE = re.compile(r"<a[^>]+href=\"([^\"]*/(?:class|item)/\d+\.html)\"[^>]*>(.*?)</a>", re.S)
TAG_RE = re.compile(r"<[^>]+>")


class ZhDict:
    """中英对照词库（落盘 JSON）。

    文件里存三种键：
    - `mod:<小写英文名>` → 中文名
    - `cat:<分类 id>` → 中文标签
    - `url:<小写英文名>` → MC百科条目地址
    """

    def __init__(self, path):
        self.path = path
        self.data = self._load()

    def _load(self):
        try:
            with open(self.path, encoding="utf-8") as handle:
                loaded = json.load(handle)
            return loaded if isinstance(loaded, dict) else {}
        except Exception:
            return {}

    def save(self):
        os.makedirs(os.path.dirname(self.path) or ".", exist_ok=True)
        tmp = self.path + ".tmp"
        with open(tmp, "w", encoding="utf-8") as handle:
            json.dump(self.data, handle, ensure_ascii=False, indent=1)
        os.replace(tmp, self.path)

    def get(self, key):
        value = self.data.get(key)
        return value if isinstance(value, str) and value.strip() else None

    def put(self, key, value):
        self.data[key] = value

    def __len__(self):
        return len(self.data)


class RateLimiter:
    """每小时 N 次 + 最小间隔。进程内计时，重启清零（够用，也不想写文件状态）。"""

    def __init__(self, limit=HOUR_LIMIT, gap=MIN_GAP):
        self.limit = limit
        self.gap = gap
        self.stamps = []
        self.cool_until = 0.0
        self.reason = ""

    def _prune(self):
        now = time.time()
        self.stamps = [stamp for stamp in self.stamps if now - stamp < 3600]

    def may(self):
        now = time.time()
        self._prune()
        if self.cool_until > now:
            return False
        if self.stamps and now - self.stamps[-1] < self.gap:
            return False
        if len(self.stamps) >= self.limit:
            self.cool_until = now + 3600
            self.reason = "本小时额度用完了"
            return False
        return True

    def record(self):
        self.stamps.append(time.time())
        self._prune()

    def status(self):
        self._prune()
        now = time.time()
        return {
            "used": len(self.stamps),
            "limit": self.limit,
            "cool": int(max(0, self.cool_until - now)),
            "reason": self.reason,
        }


def _clean(text):
    text = TAG_RE.sub("", text or "")
    return re.sub(r"\s+", " ", text).strip()


def parse_search(html, english):
    """从搜索结果页里取第一条中文名。

    返回 `(中文名, 条目地址)` 或 `(None, None)`。只在标题里确实出现英文名时才认，
    免得把「随机推荐」当成结果。
    """
    if not html or "<" not in html:
        return None, None
    want = (english or "").strip().lower()
    blocks = TITLE_RE.findall(html)
    candidates = []
    for block in blocks:
        text = _clean(block)
        link = LINK_RE.search(block)
        if text:
            candidates.append((text, link.group(1) if link else ""))
    if not candidates:
        for link, raw in LINK_RE.findall(html):
            text = _clean(raw)
            if text:
                candidates.append((text, link))
    for text, link in candidates:
        low = text.lower()
        if want and want not in low:
            continue
        name = split_title(text)
        if name:
            return name, link
    return None, None


def split_title(text):
    """`钠 (Sodium) - MC百科|...` → `钠`；`Sodium - MC百科` → `None`（没有中文）。"""
    head = text.split(" - ")[0]
    head = re.sub(r"\([^)]*\)", "", head).strip()
    if not head:
        return None
    if not re.search(r"[\u4e00-\u9fff]", head):
        return None
    return head


def search_online(english, timeout=8):
    url = SEARCH_URL % urllib.parse.quote(english)
    request = urllib.request.Request(url, headers={"User-Agent": UA, "Accept-Language": "zh-CN"})
    with urllib.request.urlopen(request, timeout=timeout) as response:
        raw = response.read(400 * 1024)
    html = raw.decode("utf-8", "replace")
    return parse_search(html, english)


def lookup(english, zh, limiter, offline=True):
    """查一个名字：先本地，再（允许时）在线。返回 `(中文名 or None, 来源)`。"""
    key = "mod:" + (english or "").strip().lower()
    hit = zh.get(key)
    if hit:
        return hit, "cache"
    if offline or not limiter.may():
        return None, ""
    limiter.record()
    try:
        name, link = search_online(english)
    except Exception:
        return None, ""
    if not name:
        return None, ""
    zh.put(key, name)
    if link:
        zh.put("url:" + (english or "").strip().lower(), link)
    return name, "mcmod"
