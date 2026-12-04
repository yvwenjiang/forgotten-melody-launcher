# SPDX-License-Identifier: LGPL-3.0-or-later
# Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
# 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。

"""界面翻译：内置词条 → 词库缓存 → 在线翻译。

上游界面的「中英双语」靠一个在线翻译接口。启动器不该为了翻译一句界面文案就依赖某个
服务，所以这里三层：

1. **内置词条**：启动器界面里真正会出现的那批词（离线、立即、免费）；
2. **词库**：查过一次的原文落盘，第二次起离线可用；
3. **在线**：只在上面都没命中、且明确允许联网时试一次，8 秒超时，失败就当没命中。

在线用的是 translate.googleapis.com 的公开单条接口（无需密钥）。它哪天关门了，
前两层照常工作，界面不会崩。
"""

import json
import os
import urllib.parse
import urllib.request

ONLINE_URL = ("https://translate.googleapis.com/translate_a/single"
              "?client=gtx&sl=%s&tl=%s&dt=t&q=%s")
UA = "Mozilla/5.0 (compatible; UnfinishedStrings/1.0)"

#: 启动器界面里真会出现的词。宁可少写，也别写玩家一眼看出别扭的句子。
BUILTIN = {
    "launch": "启动",
    "launch game": "启动游戏",
    "settings": "设置",
    "close": "关闭",
    "cancel": "取消",
    "confirm": "确定",
    "save": "保存",
    "delete": "删除",
    "download": "下载",
    "install": "安装",
    "update": "更新",
    "repair": "修复",
    "search": "搜索",
    "loading": "加载中",
    "finished": "已完成",
    "failed": "失败",
    "retry": "重试",
    "mods": "模组",
    "modpacks": "整合包",
    "resource packs": "材质包",
    "shaders": "光影",
    "worlds": "存档",
    "accounts": "账号",
    "offline": "离线",
    "microsoft account": "微软账号",
    "java runtime": "Java 运行环境",
    "memory": "内存",
    "game directory": "游戏目录",
    "versions": "版本",
    "instance": "实例",
    "favorites": "收藏",
    "no result": "没有结果",
    "not installed": "未安装",
    "already latest": "已是最新",
}


class Translator:
    def __init__(self, cache_path):
        self.path = cache_path
        self.cache = self._load()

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
            json.dump(self.cache, handle, ensure_ascii=False, indent=1)
        os.replace(tmp, self.path)

    def translate(self, text, target="zh-CN", online=True, source="auto"):
        text = (text or "").strip()
        if not text:
            return "", "empty"
        key = target + "|" + text
        hit = self.cache.get(key)
        if hit:
            return hit, "cache"
        builtin = BUILTIN.get(text.lower())
        if builtin and target.lower().startswith("zh"):
            return builtin, "builtin"
        if not online:
            return "", ""
        try:
            result = self._online(text, source, target)
        except Exception:
            return "", ""
        if result:
            self.cache[key] = result
            return result, "online"
        return "", ""

    def _online(self, text, source, target, timeout=8):
        url = ONLINE_URL % (urllib.parse.quote(source), urllib.parse.quote(target),
                            urllib.parse.quote(text))
        request = urllib.request.Request(url, headers={"User-Agent": UA})
        with urllib.request.urlopen(request, timeout=timeout) as response:
            payload = json.loads(response.read(256 * 1024).decode("utf-8", "replace"))
        # 返回形状：[["译文", "原文", ...], ...], ...；把各段拼起来
        if not isinstance(payload, list) or not payload:
            return ""
        chunks = []
        for piece in payload[0] or []:
            if isinstance(piece, list) and piece and isinstance(piece[0], str):
                chunks.append(piece[0])
        return "".join(chunks).strip()

    def batch(self, texts, target="zh-CN", online=True):
        out = {}
        for text in texts:
            value, how = self.translate(text, target, online)
            if value:
                out[text] = value
        return out
