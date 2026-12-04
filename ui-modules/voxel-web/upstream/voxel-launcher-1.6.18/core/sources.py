# -*- coding: utf-8 -*-
"""资源源适配：Modrinth（官方 API） + CurseForge（镜像代理）"""
import os
import re
import json
import time
import threading
import urllib.parse

from . import net
from .util import (ensure_dir, human_size, GAME_ROOT, read_json, write_json,
                   isolated_game_dir)

MODRINTH = "https://api.modrinth.com/v2"
CF = "https://mod.mcimirror.top/curseforge/v1"
CF_OFFICIAL = "https://api.curseforge.com/v1"
CF_API_KEY = ""   # 由 server.py 从 settings.cfApiKey 注入，不写死任何人的密钥


def set_cf_api_key(key):
    global CF_API_KEY, CF
    CF_API_KEY = (key or "").strip()
    # 有自己的 key 就走官方 API（快得多）；没有才用 MCIM 镜像
    CF = CF_OFFICIAL if CF_API_KEY else "https://mod.mcimirror.top/curseforge/v1"

# 允许的资源类型
KINDS = ["mod", "modpack", "shader", "resourcepack", "plugin", "datapack"]

KIND_CN = {
    "mod": "模组",
    "modpack": "整合包",
    "shader": "光影",
    "resourcepack": "材质包",
    "plugin": "插件",
    "datapack": "数据包 / 行为包",
}

CF_CLASS = {
    "mod": 6,
    "modpack": 4471,
    "shader": 6552,
    "resourcepack": 12,
    "plugin": 5,
    "datapack": 6945,
}

CF_LOADER = {"forge": 1, "fabric": 4, "quilt": 5, "neoforge": 6}

# Modrinth 类别名里代表加载器/光影加载器的
MODRINTH_LOADERS = {"forge", "fabric", "quilt", "neoforge", "iris", "optifine", "canvas", "vanilla"}

# 分类中文名（尽量覆盖常用项；没收录的会尝试机翻，再不行显示原名）
CAT_CN = {
    # 通用
    "adventure": "冒险", "cursed": "诡异", "decoration": "装饰", "economy": "经济",
    "equipment": "装备", "food": "食物", "game-mechanics": "游戏机制", "library": "前置/API",
    "magic": "魔法", "management": "管理", "minigame": "小游戏", "mobs": "生物",
    "optimization": "性能优化", "social": "社交", "storage": "存储", "technology": "科技",
    "transportation": "交通", "utility": "实用工具", "worldgen": "世界生成",
    # 整合包
    "challenging": "硬核挑战", "combat": "战斗", "kitchen-sink": "大杂烩",
    "lightweight": "轻量", "multiplayer": "多人", "quests": "任务线",
    # 材质包：分辨率
    "8x-": "8x-", "16x": "16x", "32x": "32x", "48x": "48x",
    "64x": "64x", "128x": "128x", "256x": "256x", "512x+": "512x+",
    # 材质包：风格
    "audio": "音效", "blocks": "方块", "entities": "实体", "environment": "环境",
    "fonts": "字体", "gui": "界面", "items": "物品", "locale": "语言/汉化",
    "modded": "模组兼容", "models": "模型", "realistic": "写实", "simplistic": "简约",
    "themed": "主题", "tweaks": "细节调整", "vanilla-like": "原版风格",
    "core-shaders": "核心光影",
    # 光影
    "atmosphere": "氛围", "bloom": "泛光", "cartoon": "卡通", "colored-lighting": "彩色光照",
    "fantasy": "奇幻", "foliage": "植被", "high": "高配", "medium": "中配", "low": "低配",
    "potato": "极低配/土豆机", "path-tracing": "光追", "pbr": "PBR 材质",
    "reflections": "反射", "screenshot": "截图向", "semi-realistic": "半写实",
    "shadows": "阴影",
    # 服务器/插件
    "adventure-mode": "冒险模式", "anarchy": "无政府", "bedwars": "起床战争",
    "bosses": "Boss", "classes": "职业", "creative-mode": "创造模式", "crossplay": "跨平台",
    "factions": "阵营", "hardcore-mode": "硬核模式", "lifesteal": "吸血生存",
    "minigames": "小游戏", "mmo": "MMO", "oneblock": "单方块", "parkour": "跑酷",
    "pve": "PvE", "pvp": "PvP", "rpg": "RPG", "skyblock": "空岛", "smp": "SMP 生存服",
    "survival-mode": "生存模式", "technical": "科技", "roleplay": "角色扮演",
    # CurseForge 常见英文名
    "map and information": "地图与信息", "armor, tools, and weapons": "装备与武器",
    "adventure and rpg": "冒险与 RPG", "utility & qol": "实用与体验",
    "api and library": "前置 / API", "miscellaneous": "杂项", "education": "教育",
    "server utility": "服务端工具", "world gen": "世界生成", "armor": "装备",
    "cosmetic": "外观", "dimensions": "维度", "energy": "能源", "farming": "农业",
    "genetics": "基因", "magic": "魔法", "ores and resources": "矿物与资源",
    "player transport": "玩家交通", "processing": "加工", "redstone": "红石",
    "structures": "结构", "tinkering": "改造", "transport": "运输", "automation": "自动化",
}


# ---------------------------------------------------------------------------
# 补充词典：把两个平台剩下的英文分类都翻成中文
# （上面 CAT_CN 是主表，这里是运行时实测漏掉的项，直接合并进去）
# ---------------------------------------------------------------------------
CAT_CN.update({
    # ---- Modrinth 插件/服务器 ----
    "battle-royale": "大逃杀", "competitive": "竞技", "creator-community": "主播/创作者社区",
    "custom-content": "自定义内容", "dungeons": "地牢", "gens": "资源生成",
    "keep-inventory": "保留物品", "kitpvp": "装备 PvP", "media": "媒体/录制",
    "microgames": "小游戏合集", "network": "服务器网络", "offline-mode": "离线模式（盗版可进）",
    "op": "OP 管理员服", "personal-worlds": "个人世界", "plots": "地块/领地",
    "pokemon": "宝可梦", "prison": "监狱服", "questing": "任务", "racing": "竞速",
    "recording-smp": "录制生存服", "teams": "队伍", "towns": "城镇",
    "whitelisted": "白名单服", "world-resets": "定期重置",
    # ---- CurseForge 模组 ----
    "integrated dynamics": "整合动力", "tinker's construct": "匠魂",
    "addons": "附属/扩展", "industrial craft": "工业时代", "blood magic": "血魔法",
    "bug fixes": "Bug 修复", "applied energistics 2": "应用能源 2", "create": "机械动力",
    "galacticraft": "星系", "crafttweaker": "CraftTweaker", "twitch integration": "Twitch 联动",
    "mcreator": "MCreator", "kubejs": "KubeJS", "performance": "性能优化",
    "buildcraft": "建筑（BC 系）", "thaumcraft": "神秘时代", "skyblock": "空岛",
    "utility & qol": "实用与体验优化", "utility & qol ": "实用与体验优化",
    # ---- CurseForge 整合包 ----
    "small / light": "小型 / 轻量", "sci-fi": "科幻", "ftb official pack": "FTB 官方包",
    "vanilla+": "原版增强", "mini game": "小游戏", "combat / pvp": "战斗 / PvP",
    "map based": "地图向", "extra large": "超大型", "horror": "恐怖",
    "expert": "专家模式", "rlcraft": "RLCraft",
    # ---- CurseForge 光影 ----
    "vanilla": "原版风格",
    # ---- CurseForge 材质包 ----
    "512x and higher": "512x+", "miscellaneous": "杂项", "traditional": "传统",
    "photo realistic": "照片级写实", "animated": "动画", "steampunk": "蒸汽朋克",
    "modern": "现代", "font packs": "字体包", "mod support": "模组支持",
    "data packs": "数据包", "medieval": "中世纪", "modjam 2025": "ModJam 2025",
    # ---- CurseForge 插件 ----
    "world generators": "世界生成器", "role playing": "角色扮演", "mechanics": "机制",
    "teleportation": "传送", "admin tools": "管理工具",
    "anti-griefing tools": "防破坏工具", "developer tools": "开发者工具",
    "general": "通用", "world editing and management": "世界编辑与管理",
    "fixes": "修复", "fun": "趣味", "website administration": "网站管理",
    "informational": "信息类", "chat related": "聊天相关",
    # ---- CurseForge 数据包 ----
    "library": "前置 / 库", "tech": "科技", "mod support ": "模组支持",
    # ---- 专有名词（保留品牌名，补中文说明）----
    "crafttweaker": "CraftTweaker 魔改", "mcreator": "MCreator 可视化制作",
    "kubejs": "KubeJS 脚本扩展", "rlcraft": "RLCraft 整合包",
    "modjam 2025": "ModJam 2025 参赛作品",
    # ---- 常见模组系分类 ----
    "biomes": "生物群系", "twilight forest": "暮光森林",
    "thermal expansion": "热力膨胀", "forestry": "林业", "hardcore": "硬核",
    "exploration": "探索", "integrated dynamics ": "整合动力",
})


def _norm_modrinth(h, ptype):
    return {
        "source": "modrinth",
        "id": h.get("project_id") or h.get("slug"),
        "slug": h.get("slug"),
        "name": h.get("title"),
        "summary": h.get("description"),
        "icon": h.get("icon_url"),
        "downloads": h.get("downloads") or 0,
        "follows": h.get("follows") or 0,
        "author": h.get("author"),
        "categories": h.get("display_categories") or h.get("categories") or [],
        "versions": h.get("versions") or [],
        "loaders": [c for c in (h.get("categories") or []) if c in MODRINTH_LOADERS],
        "projectType": ptype,
        "updated": h.get("date_modified") or "",
        "url": "https://modrinth.com/%s/%s" % (ptype, h.get("slug") or h.get("project_id")),
    }


def modrinth_search(query, ptype="mod", mcver=None, loader=None, offset=0, limit=20,
                    sort="relevance", cats=None, catmode="all"):
    facets = [["project_type:%s" % ptype]]
    if cats:
        if catmode == "all" and len(cats) > 1:
            # 每个分类单独一个分组 = 必须同时满足（AND）
            for c in cats:
                facets.append(["categories:%s" % c])
        else:
            facets.append(["categories:%s" % c for c in cats])   # 任一满足（OR）
    if mcver:
        facets.append(["versions:%s" % mcver])
    if loader and loader != "any":
        facets.append(["categories:%s" % loader])
    index = {"relevance": "relevance", "downloads": "downloads", "follows": "follows",
             "newest": "newest", "updated": "updated"}.get(sort, "relevance")
    params = {
        "query": query or "",
        "facets": json.dumps(facets, separators=(",", ":")),
        "index": index,
        "offset": max(0, int(offset)),
        "limit": min(50, max(1, int(limit))),
    }
    url = MODRINTH + "/search?" + urllib.parse.urlencode(params)
    data = net.http_get_json(url, timeout=20)
    hits = data.get("hits") or []
    return {
        "total": data.get("total_hits", len(hits)),
        "items": [_norm_modrinth(h, ptype) for h in hits],
    }


def modrinth_tags():
    try:
        return net.http_get_json(MODRINTH + "/tag/game_version", timeout=15)
    except Exception:
        return []


def _with_local_icon(out):
    """项目详情带上本地图标地址（有就优先用，没有就让前端走远程新图）"""
    try:
        from . import modinfo
        out["iconLocal"] = modinfo.cached_icon(out)
        # 顺带把这张图补进本地缓存（新图标 / 过期图标），下次离线也能用；
        # 已有且没过期时 cache_icons_bg 会直接返回，不会反复下载
        modinfo.cache_icons_bg([out], online=True)
    except Exception:
        out["iconLocal"] = ""
    return out


def modrinth_project(pid):
    p = net.http_get_json(MODRINTH + "/project/" + urllib.parse.quote(pid), timeout=20)
    out = {
        "source": "modrinth",
        "id": p.get("id"),
        "slug": p.get("slug"),
        "name": p.get("title"),
        "summary": p.get("description"),
        "body": p.get("body") or "",
        "icon": p.get("icon_url"),
        "downloads": p.get("downloads") or 0,
        "follows": p.get("followers") or 0,
        "categories": p.get("categories") or [],
        "loaders": p.get("loaders") or [],
        "versions": p.get("game_versions") or [],
        "projectType": p.get("project_type"),
        "license": (p.get("license") or {}).get("id"),
        "source_url": (p.get("source_url") or ""),
        "issues_url": p.get("issues_url") or "",
        "updated": p.get("updated") or "",
    }
    return _with_local_icon(out)


def modrinth_versions(pid, mcver=None, loader=None):
    params = {}
    if mcver:
        params["game_versions"] = json.dumps([mcver])
    if loader and loader != "any":
        params["loaders"] = json.dumps([loader])
    url = MODRINTH + "/project/%s/version" % urllib.parse.quote(pid)
    if params:
        url += "?" + urllib.parse.urlencode(params)
    vers = net.http_get_json(url, timeout=20)
    out = []
    for v in vers or []:
        files = v.get("files") or []
        prim = next((f for f in files if f.get("primary")), files[0] if files else None)
        out.append({
            "id": v.get("id"),
            "name": v.get("name"),
            "number": v.get("version_number"),
            "type": v.get("version_type"),
            "gameVersions": v.get("game_versions") or [],
            "loaders": v.get("loaders") or [],
            "date": v.get("date_published"),
            "downloads": v.get("downloads") or 0,
            "file": {
                "url": (prim or {}).get("url"),
                "name": (prim or {}).get("filename"),
                "size": (prim or {}).get("size"),
                "sha1": ((prim or {}).get("hashes") or {}).get("sha1"),
            } if prim else None,
            "dependencies": v.get("dependencies") or [],
        })
    return out


# ---------------- CurseForge ----------------

def _norm_cf(m, ptype):
    loaders = []
    for idx in (m.get("latestFilesIndexes") or []):
        ml = idx.get("modLoader")
        for name, v in CF_LOADER.items():
            if v == ml and name not in loaders:
                loaders.append(name)
    cats = [c.get("name") for c in (m.get("categories") or []) if c.get("name")]
    return {
        "source": "curseforge",
        "id": str(m.get("id")),
        "slug": m.get("slug"),
        "name": m.get("name"),
        "summary": m.get("summary"),
        "icon": (m.get("logo") or {}).get("thumbnailUrl") or (m.get("logo") or {}).get("url"),
        "downloads": m.get("downloadCount") or 0,
        "follows": m.get("favoriteCount") or 0,
        "author": ((m.get("authors") or [{}])[0] or {}).get("name", ""),
        "categories": cats,
        "versions": sorted({i.get("gameVersion") for i in (m.get("latestFilesIndexes") or []) if i.get("gameVersion")},
                           reverse=True),
        "loaders": loaders,
        "projectType": ptype,
        "updated": m.get("dateModified") or "",
        "url": "https://www.curseforge.com/minecraft/%s/%s" % (
            {"mod": "mc-mods", "modpack": "modpacks", "shader": "shaders",
             "resourcepack": "texture-packs", "plugin": "bukkit-plugins",
             "datapack": "data-packs"}.get(ptype, "mc-mods"), m.get("slug") or m.get("id")),
    }


def cf_search(query, ptype="mod", mcver=None, loader=None, offset=0, limit=20,
              sort="relevance", cats=None, catmode="all"):
    params = {
        "gameId": 432,
        "classId": CF_CLASS.get(ptype, 6),
        "index": max(0, int(offset)),
        "pageSize": min(50, max(1, int(limit))),
    }
    if query:
        params["searchFilter"] = query
    if mcver:
        params["gameVersion"] = mcver
    if loader and loader in CF_LOADER:
        params["modLoaderType"] = CF_LOADER[loader]
    if cats:
        try:
            params["categoryId"] = int(str(cats[0]).split(":")[-1])
        except Exception:
            pass
    params["sortField"] = {"relevance": 1, "downloads": 6, "updated": 3,
                           "newest": 11, "follows": 2}.get(sort, 1)
    params["sortOrder"] = "desc"
    url = CF + "/mods/search?" + urllib.parse.urlencode(params)
    if CF_API_KEY:
        # 用户自己的官方 key：直连 api.curseforge.com，通常 1–2 秒
        data = net.http_get_json(url, timeout=10, retries=0, headers={"x-api-key": CF_API_KEY},
                                 use_mirror="official")
    else:
        # MCIM 的 /mods/search 是反代官方 API，慢时要 15s 左右，但结果更全。
        # 这里只试一次、给足 25s；首屏由 server._search 的渐进式返回保证。
        data = net.http_get_json(url, timeout=25, retries=0)
    return {
        "total": (data.get("pagination") or {}).get("totalCount", len(data.get("data") or [])),
        "items": [_norm_cf(m, ptype) for m in (data.get("data") or [])],
    }


def cf_project(mid):
    m = net.http_get_json(CF + "/mods/%s" % mid, timeout=20)
    d = m.get("data") or m
    out = _norm_cf(d, {"6": "mod", "4471": "modpack", "6552": "shader",
                       "12": "resourcepack", "5": "plugin", "6945": "datapack"}.get(str(d.get("classId")), "mod"))
    out["body"] = d.get("summary") or ""
    out["source_url"] = (d.get("links") or {}).get("sourceUrl") or ""
    return _with_local_icon(out)


def cf_files(mid, mcver=None, loader=None, limit=50):
    params = {"pageSize": min(50, max(1, limit))}
    if mcver:
        params["gameVersion"] = mcver
    if loader and loader in CF_LOADER:
        params["modLoaderType"] = CF_LOADER[loader]
    url = CF + "/mods/%s/files?%s" % (mid, urllib.parse.urlencode(params))
    data = net.http_get_json(url, timeout=25)
    out = []
    for f in data.get("data") or []:
        out.append({
            "id": str(f.get("id")),
            "name": f.get("displayName"),
            "number": f.get("displayName"),
            "type": {1: "release", 2: "beta", 3: "alpha"}.get(f.get("releaseType"), "release"),
            "gameVersions": f.get("gameVersions") or [],
            "loaders": [],
            "date": f.get("fileDate"),
            "downloads": f.get("downloadCount") or 0,
            "file": {
                "url": f.get("downloadUrl"),
                "name": f.get("fileName"),
                "size": f.get("fileLength"),
                "sha1": next((h.get("value") for h in (f.get("hashes") or []) if h.get("algo") == 1), None),
            },
            # CurseForge 的文件列表本来就带 dependencies（modId + relationType）。
            # 以前直接写死空数组，导致 CF 模组永远查不到前置；这里原样透传，
            # 由 resolve_dependencies() 统一解析成可下载项。
            "dependencies": [
                {"modId": d.get("modId"), "relationType": d.get("relationType")}
                for d in (f.get("dependencies") or []) if d.get("modId")
            ],
        })
    return out


# ---------------- 统一入口 ----------------

def search(source, query, ptype="mod", mcver=None, loader=None, offset=0, limit=20,
           sort="relevance", cats=None, catmode="all"):
    if source == "curseforge":
        return cf_search(query, ptype, mcver, loader, offset, limit, sort, cats, catmode)
    return modrinth_search(query, ptype, mcver, loader, offset, limit, sort, cats, catmode)


def project(source, pid):
    if source == "curseforge":
        return cf_project(pid)
    return modrinth_project(pid)


def versions(source, pid, mcver=None, loader=None):
    if source == "curseforge":
        return cf_files(pid, mcver, loader)
    return modrinth_versions(pid, mcver, loader)


# ---------------- 已安装内容 ----------------

SUBDIR = {
    "mod": "mods",
    "save": "saves",
    "modpack": "",
    "shader": "shaderpacks",
    "resourcepack": "resourcepacks",
    "plugin": "plugins",
    "datapack": "datapacks",
}


def _inst_dirs(game_dir, kind, version_id=None):
    """这个实例实际会用到的目录。

    版本隔离（PCL2 布局）时游戏只读 versions/<版本名>/<子目录>，
    根目录下的同名文件夹它根本不看 —— 所以这里也只能给一个。
    """
    sub = SUBDIR.get(kind, "mods")
    iso = isolated_game_dir(game_dir, version_id)
    if iso:
        return [os.path.join(iso, sub)] if sub else [iso]
    return [os.path.join(game_dir, sub) if sub else game_dir]


def list_installed(game_dir, kind="mod", version_id=None, with_size=False, with_meta=True):
    """列出已安装内容。老启动器常把 mods/光影放在 versions/<id>/ 下（版本隔离），
    这里两处都看，同名文件只算一次。存档（save）是目录，交给 saves 模块。

    with_size / with_meta 只对存档有意义：只数个数时两个都关掉，不读 level.dat。
    """
    if kind == "save":
        from . import saves as saves_mod
        return saves_mod.list_saves(_inst_dirs(game_dir, "save", version_id),
                                    with_size=with_size, with_meta=with_meta)
    out = []
    seen = set()
    exts = {
        "mod": (".jar", ".jar.disabled"),
        "plugin": (".jar", ".jar.disabled"),
        "shader": (".zip", ".zip.disabled"),
        "resourcepack": (".zip", ".zip.disabled"),
        "datapack": (".zip", ".zip.disabled"),
    }.get(kind, (".jar", ".zip"))
    for d in _inst_dirs(game_dir, kind, version_id):
        if not os.path.isdir(d):
            continue
        try:
            names = sorted(os.listdir(d))
        except Exception:
            continue
        for f in names:
            p = os.path.join(d, f)
            if not os.path.isfile(p):
                continue
            if not f.lower().endswith(exts):
                continue
            key = f.lower()
            if key in seen:
                continue
            seen.add(key)
            try:
                st = os.stat(p)
            except Exception:
                continue
            out.append({
                "name": f,
                "path": p,
                "dir": d,
                "size": st.st_size,
                "sizeText": human_size(st.st_size),
                "mtime": int(st.st_mtime),
                "enabled": not f.lower().endswith(".disabled"),
                "kind": kind,
            })
    return out


def target_dir(game_dir, kind, version_id=None):
    """下载放哪里：版本隔离的实例必须放进版本目录，否则游戏读不到"""
    sub = SUBDIR.get(kind, "mods")
    iso = isolated_game_dir(game_dir, version_id)
    if iso:
        return ensure_dir(os.path.join(iso, sub) if sub else iso)
    d = os.path.join(game_dir, sub) if sub else game_dir
    return ensure_dir(d)


# ---------------- 光影 / 材质包 / 数据包 的排序（启动器侧记忆） ----------------
# 仅用于「已安装内容」视图里的展示顺序，不碰游戏的 options.txt，避免误改游戏设置。
# 唯一的例外是用户在设置页主动开启的「自动设为简体中文」（util.ensure_game_lang），
# 它只改 options.txt 的 lang 一行、且每个游戏目录只写一次；与本排序记忆互不相干。
_PACK_KINDS = ("shader", "resourcepack", "datapack")


def _pack_order_path(game_dir):
    return os.path.join(game_dir, ".launcher", "pack_order.json")


def load_pack_order(game_dir):
    """返回 {kind: [name, ...]}，name 含 .disabled 后缀（与 list_installed 一致）"""
    try:
        return read_json(_pack_order_path(game_dir)) or {}
    except Exception:
        return {}


def save_pack_order(game_dir, order):
    try:
        d = _pack_order_path(game_dir)
        ensure_dir(os.path.dirname(d))
        write_json(d, order)
    except Exception:
        pass


def apply_pack_order(items, kind, game_dir):
    """按保存的顺序排列表里的光影 / 材质 / 数据包；新出现的放最后。

    按「去掉 .disabled 后的基名」匹配，这样禁用了又启用不会把文件踢出原位置。
    """
    if kind not in _PACK_KINDS:
        return items
    seq = (load_pack_order(game_dir) or {}).get(kind) or []
    if not seq:
        return items
    def _base(n):
        n = n or ""
        return n[:-9] if n.lower().endswith(".disabled") else n
    rank = {_base(n): i for i, n in enumerate(seq)}
    items.sort(key=lambda x: rank.get(_base(x.get("name", "")), 1 << 30))
    return items


def detect_file(path, name=None):
    """识别拖进来的文件是什么，返回 {kind, isPack, label, hint}。

    .jar 基本都是模组；.zip 有歧义：整合包 / 材质包 / 光影 / 数据包 / 存档，
    靠包内特征文件区分。识别不出来时按整合包处理（保持原来的行为）。
    """
    import zipfile
    name = name or os.path.basename(path or "")
    low = name.lower()
    is_jar = low.endswith(".jar")
    fallback = {"kind": "mod" if is_jar else "modpack",
                "isPack": not is_jar,
                "label": "模组" if is_jar else "整合包", "hint": ""}
    if low.endswith(".mrpack"):
        return {"kind": "modpack", "isPack": True, "label": "整合包", "hint": ""}
    if not (is_jar or low.endswith(".zip")) or not path or not os.path.isfile(path):
        return fallback
    try:
        with zipfile.ZipFile(path) as z:
            norm = [n.replace("\\", "/") for n in z.namelist() if n and not n.endswith("/")]
            tops = {n.split("/")[0].lower() for n in norm}
            # 有些包外面套了一层同名目录，把第二层也纳入特征判断
            inner = {n.split("/")[1].lower() for n in norm if "/" in n}
            # 再补上所有「目录段」：像 Root/Sub/pack.mcmeta 这种多层套壳，
            # 只看前两层会漏判（探索性测试 K5 发现）
            dirs = set()
            for n in norm[:2000]:
                for seg in n.split("/")[:-1]:
                    dirs.add(seg.lower())
            has = tops | inner | dirs

            def hit(*keys):
                return any(k in has for k in keys)

            if hit("manifest.json", "modrinth.index.json", "overrides"):
                return {"kind": "modpack", "isPack": True, "label": "整合包", "hint": ""}
            if hit("fabric.mod.json", "mods.toml", "mcmod.info"):
                return {"kind": "mod", "isPack": False, "label": "模组", "hint": ""}
            if hit("shaders"):
                return {"kind": "shader", "isPack": False, "label": "光影", "hint": ""}
            if hit("level.dat"):
                return {"kind": "save", "isPack": False, "label": "存档", "hint": ""}
            if hit("pack.mcmeta"):
                if hit("data"):
                    return {"kind": "datapack", "isPack": False, "label": "数据包", "hint": ""}
                return {"kind": "resourcepack", "isPack": False, "label": "材质包", "hint": ""}
            if hit("assets"):
                return {"kind": "resourcepack", "isPack": False, "label": "材质包", "hint": ""}
            if hit("data"):
                return {"kind": "datapack", "isPack": False, "label": "数据包", "hint": ""}
    except Exception:
        pass
    return fallback


# ---------------- 模组前置依赖：下载前提示 / 版本核对 ----------------
# Modrinth 的 version 带 dependencies（project_id / version_id / dependency_type），
# CurseForge 的 file 带 dependencies（modId / relationType）。两家都不提供 semver
# 版本区间，只有「依赖哪个项目、哪个文件」，所以版本核对只做到
# 「装没装 / 装的是不是同一个版本」这一级，不做 >= 之类的区间判断。

_CF_RELATION = {1: "embedded", 2: "optional", 3: "required",
                4: "tool", 5: "incompatible", 6: "embedded"}
_MR_RELATION = {"required", "optional", "incompatible", "embedded"}


def _dep_key(s):
    """把项目名 / slug / modid / 文件名归一成可比对的键"""
    return re.sub(r"[^a-z0-9]", "", str(s or "").lower())


def _guess_mod_key(base):
    """从文件名猜 modid：sodium-fabric-1.20.1-0.5.3 -> sodium"""
    return re.split(r"[-_+]\d|[-_](?:fabric|forge|neoforge|quilt|mc|v?\d)",
                    str(base or ""), maxsplit=1, flags=re.I)[0]


def _primary_file(files):
    return next((f for f in files if f.get("primary")), None) or (files[0] if files else None)


def _mr_resolve_dep(d, mc, loader):
    """Modrinth 的一条依赖 → 可下载信息"""
    pid = d.get("project_id")
    vid = d.get("version_id")
    v = None
    if vid:
        try:
            v = net.http_get_json(MODRINTH + "/version/" + urllib.parse.quote(str(vid)), timeout=15)
        except Exception:
            v = None
        if isinstance(v, dict) and not pid:
            pid = v.get("project_id")
    if not pid:
        return {"name": d.get("file_name") or "未知前置", "slug": "", "icon": None,
                "projectId": None, "version": None, "fileName": d.get("file_name"),
                "url": None, "size": None,
                "note": "平台只给了文件名，没有项目 ID，请自行搜索这个前置"}
    p = None
    try:
        p = net.http_get_json(MODRINTH + "/project/" + urllib.parse.quote(str(pid)), timeout=15)
    except Exception:
        pass
    if not isinstance(v, dict) or not v:
        try:
            params = {}
            if mc:
                params["game_versions"] = json.dumps([mc])
            if loader and loader != "any":
                params["loaders"] = json.dumps([loader])
            u = MODRINTH + "/project/%s/version" % urllib.parse.quote(str(pid))
            if params:
                u += "?" + urllib.parse.urlencode(params)
            vs = net.http_get_json(u, timeout=15) or []
            v = vs[0] if vs else None
        except Exception:
            v = None
    f = _primary_file((v or {}).get("files") or [])
    return {
        "name": (p or {}).get("title") or d.get("file_name") or str(pid),
        "slug": (p or {}).get("slug") or "",
        "icon": (p or {}).get("icon_url"),
        "projectId": str(pid),
        "version": (v or {}).get("version_number") or None,
        "fileName": (f or {}).get("filename") or d.get("file_name"),
        "url": (f or {}).get("url"),
        "size": (f or {}).get("size"),
        "pageUrl": ("https://modrinth.com/mod/" + str((p or {}).get("slug") or pid)),
        "note": "" if f and f.get("url") else "没找到适配当前版本的可下载地址，请到项目页手动下载",
    }


def _cf_resolve_dep(d, mc, loader):
    """CurseForge 的一条依赖 → 可下载信息"""
    mid = str(d.get("modId"))
    p = None
    try:
        r = net.http_get_json(CF + "/mods/" + mid, timeout=15)
        p = r.get("data") or r
    except Exception:
        pass
    params = {"pageSize": 20}
    if mc:
        params["gameVersion"] = mc
    if loader in CF_LOADER:
        params["modLoaderType"] = CF_LOADER[loader]
    f = None
    try:
        r = net.http_get_json(CF + "/mods/%s/files?%s" % (mid, urllib.parse.urlencode(params)), timeout=15)
        files = r.get("data") or []
        f = (next((x for x in files if x.get("downloadUrl") and x.get("releaseType") == 1), None)
             or next((x for x in files if x.get("downloadUrl")), None)
             or (files[0] if files else None))
    except Exception:
        pass
    slug = (p or {}).get("slug") or ""
    logo = (p or {}).get("logo") or {}
    return {
        "name": (p or {}).get("name") or ("CurseForge 项目 " + mid),
        "slug": slug,
        "icon": logo.get("thumbnailUrl") or logo.get("url"),
        "projectId": mid,
        # CF 没有独立版本号字段，displayName 通常就是「模组名 版本 for MC版本」
        "version": (f or {}).get("displayName") or None,
        "fileName": (f or {}).get("fileName"),
        "url": (f or {}).get("downloadUrl"),
        "size": (f or {}).get("fileLength"),
        "pageUrl": ("https://www.curseforge.com/minecraft/mc-mods/" + slug) if slug else None,
        "note": "" if f and f.get("downloadUrl") else "该前置没有开放第三方直链，请到 CurseForge 页面手动下载",
    }


def resolve_dependencies(source, deps, mc=None, loader=None):
    """把平台原始依赖数组解析成 {required, optional, incompatible, embedded, unknown}。

    单个依赖查不动只降级成占位，绝不因为一个前置挂掉整个下载流程。
    """
    out = {"required": [], "optional": [], "incompatible": [],
           "embedded": [], "unknown": []}
    raw = []
    for d in deps or []:
        if not isinstance(d, dict):
            continue
        if source == "curseforge":
            try:
                t = _CF_RELATION.get(int(d.get("relationType") or 0), "unknown")
            except (TypeError, ValueError):
                t = "unknown"
        else:
            t = str(d.get("dependency_type") or "").lower()
            if t not in _MR_RELATION:
                t = "unknown"
        raw.append((t, d))
    # 异常数据不该把接口打爆；正常模组的依赖一般不超过 10 个
    raw = raw[:30]

    def work(pair):
        t, d = pair
        try:
            info = (_cf_resolve_dep(d, mc, loader) if source == "curseforge"
                    else _mr_resolve_dep(d, mc, loader))
        except Exception as e:
            info = {"name": "前置 %s" % (d.get("modId") or d.get("project_id") or "?"),
                    "slug": "", "icon": None, "projectId": None, "version": None,
                    "fileName": None, "url": None, "size": None,
                    "note": "查询失败：%s" % e}
        info["type"] = t
        info["source"] = source
        return info

    if raw:
        from concurrent.futures import ThreadPoolExecutor
        with ThreadPoolExecutor(max_workers=min(5, len(raw))) as ex:
            for info in ex.map(work, raw):
                out.setdefault(info.get("type") or "unknown", []).append(info)
    return out


def _parse_mod_meta(path):
    """读 jar 里的模组元数据，拿到 [(modid, version)] 和显示名。

    Fabric/Quilt: fabric.mod.json / quilt.mod.json
    Forge/NeoForge: META-INF/mods.toml / neoforge.mods.toml（手写正则，避免
      tomllib 遇到 `${...}` 占位或非标准写法直接整包解析失败）
    老版本: mcmod.info
    """
    import zipfile
    ids, name = [], ""
    try:
        with zipfile.ZipFile(path) as z:
            names = set(z.namelist())

            def txt(n):
                try:
                    return z.read(n).decode("utf-8", "replace")
                except Exception:
                    return ""

            for fn in ("fabric.mod.json", "quilt.mod.json"):
                if fn not in names:
                    continue
                try:
                    d = json.loads(txt(fn))
                    mid = d.get("id") or ((d.get("quilt_loader") or {}).get("id"))
                    if mid:
                        ids.append((str(mid), str(d.get("version") or "")))
                    name = name or str(d.get("name") or "")
                except Exception:
                    pass
            if "mcmod.info" in names:
                try:
                    d = json.loads(txt("mcmod.info"))
                    lst = (d if isinstance(d, list)
                           else (d.get("modList") or [d]) if isinstance(d, dict) else [])
                    for m in lst:
                        if isinstance(m, dict) and (m.get("modid") or m.get("id")):
                            ids.append((str(m.get("modid") or m.get("id")),
                                        str(m.get("version") or "")))
                            name = name or str(m.get("name") or "")
                except Exception:
                    pass
            for fn in ("META-INF/mods.toml", "META-INF/neoforge.mods.toml"):
                if fn not in names:
                    continue
                t = txt(fn)
                for block in re.split(r"(?m)^\s*\[\[mods\]\]", t)[1:]:
                    m1 = re.search(r'(?m)^\s*modId\s*=\s*"([^"]+)"', block)
                    m2 = re.search(r'(?m)^\s*version\s*=\s*"([^"]+)"', block)
                    if m1:
                        ids.append((m1.group(1), m2.group(1) if m2 else ""))
                m3 = re.search(r'(?m)^\s*displayName\s*=\s*"([^"]+)"', t)
                if m3:
                    name = name or m3.group(1)
            # NeoForge 常用 ${file.jarVersion}，真值在 MANIFEST.MF 里
            if any(str(v).startswith("${") for _, v in ids) and "META-INF/MANIFEST.MF" in names:
                m = re.search(r"(?mi)^Implementation-Version:\s*(\S+)", txt("META-INF/MANIFEST.MF"))
                if m:
                    ids = [(i, (m.group(1) if str(v).startswith("${") else v)) for i, v in ids]
    except Exception:
        pass
    return {"ids": ids, "name": name}


def installed_mod_versions(game_dir, version_id=None):
    """扫描实例已装 jar → {归一key: {modid, version, name, file, enabled}}。

    读不到元数据的 jar 也留一个按文件名猜出来的 key（version 为空），
    这样至少能提示「疑似已装」，而不是误报缺失。
    """
    out = {}
    if not game_dir:
        return out
    for it in list_installed(game_dir, "mod", version_id):
        meta = _parse_mod_meta(it["path"])
        base = re.sub(r"(?i)\.jar(\.disabled)?$", "", it["name"])
        keys = {_dep_key(base), _dep_key(_guess_mod_key(base))}
        for mid, _v in meta["ids"]:
            keys.add(_dep_key(mid))
        ver = ""
        for _i, v in meta["ids"]:
            if v and not str(v).startswith("${"):
                ver = str(v)
                break
        for k in keys:
            if not k:
                continue
            cur = out.get(k)
            if cur and cur.get("version") and not ver:
                continue
            out[k] = {"modid": (meta["ids"][0][0] if meta["ids"] else base),
                      "version": ver, "name": meta["name"] or base,
                      "file": it["name"], "enabled": it["enabled"]}
    return out


def _version_match(declared, current):
    """粗略判断两个版本是不是同一个。平台不给区间，只做相等/互相包含。"""
    if not declared or not current:
        return None
    a = re.sub(r"^v", "", str(declared).strip().lower())
    b = re.sub(r"^v", "", str(current).strip().lower())
    if not a or not b:
        return None
    return a == b or a in b or b in a


def check_dependencies(source, deps, mc, loader, game_dir, version_id=None):
    """解析依赖并对照实例里已装的前置，标出所需版本 / 当前版本 / 符合状态。"""
    resolved = resolve_dependencies(source, deps, mc, loader)
    local = installed_mod_versions(game_dir, version_id) if game_dir else {}
    for bucket in resolved.values():
        for it in bucket:
            keys = [_dep_key(it.get("slug")), _dep_key(it.get("name"))]
            if it.get("fileName"):
                fn = re.sub(r"(?i)\.(jar|zip)$", "", str(it["fileName"]))
                keys += [_dep_key(fn), _dep_key(_guess_mod_key(fn))]
            hit = next((local[k] for k in keys if k and k in local), None)
            if hit:
                it["installed"] = True
                it["current"] = hit.get("version") or "未知版本"
                m = _version_match(it.get("version"), hit.get("version"))
                it["status"] = "match" if m is True else ("mismatch" if m is False else "installed")
                it["installedFile"] = hit.get("file")
                it["enabled"] = hit.get("enabled", True)
            else:
                it["installed"] = False
                it["current"] = None
                it["status"] = "missing"
                it["installedFile"] = None
                it["enabled"] = False
            it["downloadable"] = bool(it.get("url"))
    return resolved


# ---------------- 分类清单 ----------------

CAT_CACHE_FILE = os.path.join(GAME_ROOT, "cache", "categories.json")
_cat_mem = {}
CAT_TTL = 6 * 3600


_RES_RE = re.compile(r"^(\d+)x([-+]?)$")


def _res_num(name, label=None):
    """16x / 32x / 8x- / 512x+ 这类分辨率分类，返回倍率数字，否则 None"""
    for t in (name, label):
        m = _RES_RE.match(str(t or "").strip().lower())
        if m:
            return int(m.group(1))
    return None


def _sort_cats(data):
    """分辨率排在最前面并按数值升序（8x 16x 32x 48x 64x 128x 256x 512x+），
    风格类保持平台原本的顺序跟在后面"""
    res, rest = [], []
    for it in data:
        k = _res_num(it.get("name"), it.get("label"))
        if k is None:
            rest.append(it)
        else:
            res.append((k, it))
    if not res:
        return data
    res.sort(key=lambda x: x[0])
    return [it for _k, it in res] + rest


def _label(name):
    key = str(name).strip().lower()
    if key in CAT_CN:
        return CAT_CN[key]
    # 分辨率类的直接显示（16x / 32x ...）
    if re.fullmatch(r"\d+x[-+]?", key):
        return name
    for pre, cn in CAT_CN.items():
        if key.startswith(pre):
            return cn
    return name


def categories(source="modrinth", kind="mod"):
    """返回某源某类型的分类列表 [{id, name, label}]，带缓存，源不可达时用旧缓存"""
    if source == "both":
        return _unified_categories(kind)
    key = "%s:%s" % (source, kind)
    now = time.time()
    if key in _cat_mem and now - _cat_mem[key][0] < CAT_TTL:
        return _cat_mem[key][1]

    data = None
    try:
        if source == "curseforge":
            cid = CF_CLASS.get(kind, 6)
            j = net.http_get_json(CF + "/categories?gameId=432&classId=%d" % cid, timeout=20)
            rows = j.get("data") or []
            data = [{"id": c["id"], "name": c["name"], "label": _label(c["name"])}
                    for c in rows if c.get("name")]
        else:
            pt = {"plugin": "minecraft_java_server"}.get(kind, kind)
            tags = net.http_get_json(MODRINTH + "/tag/category", timeout=20)
            names = [t["name"] for t in (tags or []) if t.get("project_type") == pt]
            data = [{"id": n, "name": n, "label": _label(n)} for n in names]
    except Exception:
        data = None

    if data:
        data = _sort_cats(data)
        _apply_cat_zh(data)
        try:
            cache = read_json(CAT_CACHE_FILE, {}) or {}
            cache[key] = {"ts": int(now), "data": data}
            write_json(CAT_CACHE_FILE, cache)
        except Exception:
            pass
        _cat_mem[key] = (now, data)
        return data

    try:
        cache = read_json(CAT_CACHE_FILE, {}) or {}
        old = cache.get(key)
        if old and old.get("data"):
            _cat_mem[key] = (now, old["data"])
            return old["data"]
    except Exception:
        pass
    return []


# ---------------- 分类机翻兜底 ----------------
# 词典没收录的英文分类，后台慢慢翻好存起来，下次直接是中文
CAT_ZH_CACHE = os.path.join(GAME_ROOT, "cache", "cat_zh.json")
_cat_zh = None


def _load_cat_zh():
    global _cat_zh
    if _cat_zh is None:
        try:
            _cat_zh = read_json(CAT_ZH_CACHE, {}) or {}
        except Exception:
            _cat_zh = {}
    return _cat_zh


def _has_word(name):
    return bool(re.search(r"[A-Za-z]{3,}", str(name or "")))


def _translate_cats_bg(names):
    def work():
        try:
            from . import trans
        except Exception:
            return
        cache = _load_cat_zh()
        changed = False
        for n in names:
            if n in cache:
                continue
            try:
                zh = (trans.translate(n) or "").strip()
            except Exception:
                continue
            if zh and zh != n:
                cache[n] = zh
                changed = True
        if changed:
            try:
                write_json(CAT_ZH_CACHE, cache)
            except Exception:
                pass
            _cat_mem.clear()          # 下次请求就能拿到中文标签

    threading.Thread(target=work, daemon=True).start()


# ---------------- 两平台分类对映 ----------------

def _nk(s):
    """归一化：小写、只留字母数字，用来把 Modrinth 的 slug 对上 CurseForge 的英文名"""
    return re.sub(r"[^a-z0-9]", "", str(s or "").lower())


# Modrinth slug -> CurseForge 分类英文名（两边叫法不一样的部分）
MR_TO_CF = {
    "optimization": "performance",
    "utility": "utility & qol",
    "library": "api and library",
    "equipment": "armor, tools, and weapons",
    "transportation": "player transport",
    "adventure": "adventure and rpg",
    "decoration": "cosmetic",
    "cursed": "miscellaneous",
    "management": "server utility",
    "lightweight": "small / light",
    "kitchen-sink": "extra large",
    "challenging": "hardcore",
    "combat": "combat / pvp",
    "technology": "technology",
    "vanilla-like": "vanilla",
    "realistic": "photo realistic",
    "modded": "mod support",
    "fonts": "font packs",
    "themed": "miscellaneous",
    "512x+": "512x and higher",
}


def cf_cats_from_mr(cats, kind):
    """把 Modrinth 的分类 slug 转成 CurseForge 的分类 id；对不上就返回空"""
    if not cats:
        return []
    try:
        rows = categories("curseforge", kind) or []
    except Exception:
        return []
    byname = {}
    for c in rows:
        byname[_nk(c.get("name"))] = c.get("id")
        byname[_nk(c.get("slug"))] = c.get("id")
    ids = []
    for slug in cats:
        name = MR_TO_CF.get(str(slug).lower(), str(slug))
        cid = byname.get(_nk(name)) or byname.get(_nk(slug))
        if cid is not None and cid not in ids:
            ids.append(cid)
    return ids


def _unified_categories(kind):
    """双平台共用的中文分类表（以 Modrinth 为准，同时带上 CurseForge 的 id）"""
    mr = categories("modrinth", kind) or []
    cfmap = {}
    try:
        rows = categories("curseforge", kind) or []
        for c in rows:
            cfmap[_nk(c.get("name"))] = c.get("id")
            cfmap[_nk(c.get("slug"))] = c.get("id")
    except Exception:
        pass

    if not mr:
        # Modrinth 没有这个类型的分类（比如数据包），就用 CurseForge 的
        out = []
        for c in categories("curseforge", kind) or []:
            out.append({"id": "cf:%s" % c["id"], "name": c["name"],
                        "label": _label(c["name"]), "cf": c["id"], "mr": None})
        _apply_cat_zh(out)
        return out

    out = []
    for c in mr:
        slug = c.get("id")
        name = MR_TO_CF.get(str(slug).lower(), str(slug))
        cid = cfmap.get(_nk(name)) or cfmap.get(_nk(slug))
        out.append({"id": slug, "name": c.get("name"), "label": c.get("label"),
                    "mr": slug, "cf": cid})
    # 分辨率永远排最前，其次两个平台都能筛的，最后只对 Modrinth 生效的
    out.sort(key=lambda x: (0 if _res_num(x.get("name"), x.get("label")) is not None
                            else (1 if x.get("cf") is not None else 2)))
    _apply_cat_zh(out)
    return out


def _apply_cat_zh(data):
    """词典外的补上机翻缓存；还没翻好的标记 tr=1，让前端即时补翻"""
    cache = _load_cat_zh()
    missing = []
    for it in data:
        if not it.get("label"):
            it["label"] = it.get("name")
        if it["label"] == it.get("name") and _has_word(it["name"]):
            if it["name"] in cache:
                it["label"] = cache[it["name"]]
            else:
                it["tr"] = 1
                missing.append(it["name"])
        else:
            it["tr"] = 0
    if missing:
        _translate_cats_bg(missing[:40])
    return data


# ---------------- 双平台同时搜索 + 去重 ----------------

def _name_key(name):
    return re.sub(r"[^a-z0-9\u4e00-\u9fff]", "", str(name or "").lower())


def merge_dedupe(groups, limit=20):
    """groups: [(source, result)] —— 交错合并、按名字去重，同名的只留人气更高的那个"""
    seq = []
    pos = [0] * len(groups)
    while True:
        added = False
        for gi, (_s, r) in enumerate(groups):
            items = r.get("items") or []
            if pos[gi] < len(items):
                seq.append(items[pos[gi]])
                pos[gi] += 1
                added = True
        if not added:
            break

    seen = {}
    order = 0
    plain = []
    for it in seq:
        k = _name_key(it.get("name"))
        if not k:
            plain.append(it)
            continue
        if k in seen:
            seen[k].append(it)
        else:
            seen[k] = [it]
            order += 1

    buckets = list(seen.values())
    # 先按「第一次出现的位置」排，再按来源交错，保证两个平台都有机会露脸
    out = []
    for bucket in buckets:
        if len(bucket) == 1:
            out.append(bucket[0])
            continue
        prim = max(bucket, key=lambda x: (x.get("downloads") or 0, x.get("follows") or 0))
        rest = [x for x in bucket if x is not prim]
        prim = dict(prim)
        prim["multi"] = True
        prim["dupes"] = [{"source": x.get("source"), "id": x.get("id"),
                          "slug": x.get("slug"), "name": x.get("name"),
                          "downloads": x.get("downloads") or 0,
                          "url": x.get("url")} for x in rest]
        out.append(prim)

    out.extend(plain)
    return out[:limit] if limit else out


def search_multi(query, ptype="mod", mcver=None, loader=None, offset=0, limit=20,
                 sort="relevance", cats=None, catmode="all"):
    """同时查 Modrinth 和 CurseForge，返回 [(source, result)]"""
    from concurrent.futures import ThreadPoolExecutor
    fetch = min(50, max(1, limit))
    cf_cats = cf_cats_from_mr(cats or [], ptype)

    def do_mr():
        return modrinth_search(query, ptype, mcver, loader, offset, fetch, sort, cats, catmode)

    def do_cf():
        if cats and not cf_cats:
            return None      # 该分类在 CF 没对映，这个源不参与
        return cf_search(query, ptype, mcver, loader, offset, fetch, sort, cf_cats, catmode)

    out = []
    with ThreadPoolExecutor(max_workers=2) as ex:
        f1 = ex.submit(do_mr)
        f2 = ex.submit(do_cf)
        for name, f in (("modrinth", f1), ("curseforge", f2)):
            try:
                r = f.result()
                if r and (r.get("items") or not cats):
                    out.append((name, r))
            except Exception:
                continue
    return out
