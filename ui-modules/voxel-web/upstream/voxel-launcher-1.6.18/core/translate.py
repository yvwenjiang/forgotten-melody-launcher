# -*- coding: utf-8 -*-
"""中文关键词 -> 英文资源检索词 映射
用于「插件/模组支持中文关联搜索英文资源」
"""
import re
import os

from .util import GAME_ROOT, read_json, write_json

CJK = re.compile(r"[\u4e00-\u9fff]")

# 常用功能词 / 分类词
TERMS = {
    # 资源类型
    "整合包": ["modpack"], "整合": ["modpack"], "懒人包": ["modpack"],
    "模组": ["mod"], "模组包": ["mod"], "插件": ["plugin"], "插件包": ["plugin"],
    "光影": ["shader"], "光影包": ["shader"], "着色器": ["shader"],
    "材质": ["resource pack", "texture"], "材质包": ["resource pack"],
    "资源包": ["resource pack"], "数据包": ["datapack"], "行为包": ["datapack"],
    "地图": ["map"], "存档": ["world save"], "建筑": ["building"],
    "皮肤": ["skin"],
    # 优化 / 性能
    "优化": ["optimization"], "性能": ["performance"], "帧数": ["fps"],
    "帧率": ["fps"], "流畅": ["performance smooth"], "加速": ["accelerate"],
    "内存": ["memory"], "崩溃": ["crash fix"], "修复": ["fix"],
    "区块": ["chunk"], "渲染": ["render"], "剔除": ["culling"],
    "动态光源": ["dynamic lights"], "抗锯齿": ["antialiasing"],
    "连接纹理": ["connected textures"],
    # 界面 / 体验
    "小地图": ["minimap"], "地图导航": ["journeymap"], "旅行地图": ["journeymap", "xaero"],
    "一键整理": ["inventory sorting"], "整理": ["sorting"], "背包整理": ["inventory sorting"],
    "物品管理器": ["recipe viewer"], "合成表": ["recipe"], "配方": ["recipe"],
    "界面": ["ui"], "菜单": ["menu"], "抬头显示": ["hud"], "准星": ["crosshair"],
    "动画": ["animation"], "音效": ["sound"], "音乐": ["music"], "字体": ["font"],
    "汉化": ["chinese translation"], "中文": ["chinese"], "翻译": ["translation"],
    "缩放": ["zoom"], "视角": ["camera"], "第一人称": ["first person"],
    "光影兼容": ["shader compatibility"],
    # 玩法
    "科技": ["tech"], "工业": ["industrial"], "机械": ["machinery"],
    "魔法": ["magic"], "冒险": ["adventure"], "探索": ["exploration"],
    "生存": ["survival"], "创造": ["creative"], "硬核": ["hardcore"],
    "农业": ["farming"], "食物": ["food"], "烹饪": ["cooking"], "料理": ["cooking"],
    "建筑": ["building"], "装饰": ["decoration"], "家具": ["furniture"],
    "战斗": ["combat"], "武器": ["weapon"], "装备": ["armor", "equipment"],
    "附魔": ["enchantment"], "法术": ["spell"], "技能": ["skill"],
    "任务": ["quest"], "剧情": ["story"], "成就": ["advancement"],
    "生物": ["mob"], "怪物": ["mob"], "宠物": ["pet"], "载具": ["vehicle"],
    "太空": ["space"], "火箭": ["rocket"], "星系": ["galactic"],
    "地下": ["underground"], "地牢": ["dungeon"], "遗迹": ["ruins"],
    "村庄": ["village"], "城市": ["city"], "生存建筑": ["structures"],
    "存储": ["storage"], "箱子": ["chest"], "管道": ["pipe"], "运输": ["transport"],
    "能量": ["energy"], "电力": ["power"], "反应堆": ["reactor"], "核": ["nuclear"],
    "枪械": ["gun"], "载具": ["vehicle"], "飞机": ["aircraft"], "汽车": ["car"],
    # 火焰 / 喷射器（中文直译名常见，如 Sticky Fire Flamethrower）
    "粘性": ["sticky"], "黏性": ["sticky"],
    "粘性火焰": ["sticky fire"], "黏性火焰": ["sticky fire"],
    "火焰": ["fire", "flame"],
    "喷射器": ["flamethrower"], "喷火器": ["flamethrower"],
    # 服务器 / 插件
    "服务器": ["server"], "服务端": ["server"], "反作弊": ["anticheat"],
    "领地": ["protection"], "圈地": ["protection"], "地皮": ["plot"],
    "经济": ["economy"], "商店": ["shop"], "权限": ["permission"],
    "传送": ["teleport"], "聊天": ["chat"], "语音": ["voice"],
    "白名单": ["whitelist"], "管理": ["admin"], "登录": ["login"],
    "箱子锁": ["lockette"], "锁": ["lock"], "菜单插件": ["menu"],
    "公会": ["guild"], "副本": ["instance"], "世界管理": ["world management"],
    "多世界": ["multiverse"], "备份": ["backup"], "网页地图": ["webmap", "dynmap"],
    "计分板": ["scoreboard"], "排行榜": ["leaderboard"], "称号": ["tag"],
    "抽奖": ["crate"], "任务插件": ["quests"], "职业": ["jobs"], "技能插件": ["skills"],
    "跨服": ["bungee"], "代理": ["proxy"], "聊天格式": ["chat format"],
    # 常见模组名（音译/意译）
    "钠": ["sodium"], "锂": ["lithium"], "磷": ["phosphor"], "氪": ["krypton"],
    "铱": ["iridium"], "铷": ["rubidium"], "镁": ["magnesium"], "氙": ["xenon"],
    "锘": ["noisium"], "钡": ["barium"], "钙": ["calcium"], "钛": ["titanium"],
    "星光": ["starlight"], "星月": ["stellar"], "铍": ["beryllium"],
    "机械动力": ["create"], "通用机械": ["mekanism"], "沉浸工程": ["immersive engineering"],
    "热力膨胀": ["thermal expansion"], "末影接口": ["ender io"],
    "工业时代": ["industrial craft"], "工业2": ["industrial craft 2", "ic2"],
    "建筑工坊": ["buildcraft"], "林业": ["forestry"], "铁路": ["railcraft"],
    "应用能源": ["applied energistics"], "精致存储": ["refined storage"],
    "植物魔法": ["botania"], "血魔法": ["blood magic"], "神秘时代": ["thaumcraft"],
    "匠魂": ["tinkers construct"], "虚无世界": ["advent of ascension"],
    "深渊国": ["abyssalcraft"], "暮色森林": ["twilight forest"],
    "以太": ["aether"], "星系": ["galacticraft"], "高级火箭": ["advanced rocketry"],
    "农夫乐事": ["farmers delight"], "潘马斯": ["pams harvestcraft"],
    "更多箱子": ["iron chests"], "精致背包": ["sophisticated backpacks"],
    "旅行者背包": ["travelers backpack"], "抽屉": ["storage drawers"],
    "简单存储": ["simple storage network"], "科技复兴": ["tech reborn"],
    "格雷科技": ["gregtech"], "建筑魔法": ["ars nouveau"],
    "不祥": ["ominous"], "魔法艺术": ["ars magica"], "古代战争": ["ancient warfare"],
    "拔刀剑": ["slashblade"], "匠魂2": ["tinkers construct"],
    "加速火把": ["torchmaster"], "搬箱": ["carry on"], "箱子搬运": ["carry on"],
    "砍树": ["treecapitator"], "连锁挖矿": ["vein mining"],
    "死亡不掉落": ["grave", "keep inventory"], "墓碑": ["gravestone"],
    "更好的": ["better"], "更多": ["more"], "简单": ["simple"], "沉浸": ["immersive"],
    "极致": ["ultimate"], "无尽": ["infinite"], "无限": ["infinite"],
    "起源": ["origins"], "村民": ["villager"], "守卫": ["guard"],
    "凋灵": ["wither"], "末影龙": ["ender dragon"], "下界": ["nether"],
    "地狱": ["nether"], "天堂": ["aether"], "异界": ["otherworld"],
    "维度": ["dimension"], "生物群系": ["biome"], "地形": ["terrain"],
    "天气": ["weather"], "季节": ["seasons"], "温度": ["temperature"],
    "口渴": ["thirst"], "饥饿": ["hunger"], "生命": ["health"],
    "掉落": ["loot"], "战利品": ["loot"], "稀有": ["rare"],
    # 光影/材质常用
    "写实": ["realistic"], "卡通": ["toon"], "像素": ["pixel"],
    "高清": ["high resolution"], "水": ["water"], "云": ["cloud"],
    "阴影": ["shadow"], "反射": ["reflection"], "景深": ["depth of field"],
    "泛光": ["bloom"], "光追": ["ray tracing"], "路径追踪": ["path tracing"],
    "夜色": ["night"], "星空": ["starry"], "极光": ["aurora"],
}

# 常见英文别名词 -> 规范检索词
ALIAS = {
    "hmcl": ["hmcl"], "pcl": ["plain craft launcher"],
    "forge": ["forge"], "fabric": ["fabric"], "neoforge": ["neoforge"],
    "quilt": ["quilt"], "optifine": ["optifine"], "iris": ["iris"],
}

STOPWORDS = {"一个", "的", "了", "和", "与", "或", "有", "能", "可以", "怎么", "什么", "我", "要", "找", "下载", "包"}


def has_cjk(s):
    return bool(s and CJK.search(s))


def expand(query):
    """返回 (英文检索词, 命中的映射列表)
    - 纯英文：原样返回
    - 含中文：按词典映射为英文词，未命中的中文词保留（用于提示）
    """
    q = (query or "").strip()
    if not q:
        return "", []
    if not has_cjk(q):
        low = q.lower()
        if low in ALIAS:
            return " ".join(ALIAS[low]), [(q, ALIAS[low])]
        return q, []

    tokens = re.findall(r"[\u4e00-\u9fff]+|[A-Za-z0-9_.\-]+", q)
    hits = []
    out = []
    unknown = []
    for t in tokens:
        if not has_cjk(t):
            out.append(t)
            continue
        if t in TERMS:
            hits.append((t, TERMS[t]))
            out.extend(TERMS[t])
            continue
        # 最长子串匹配
        matched = False
        keys = sorted([k for k in TERMS if k in t], key=len, reverse=True)
        if keys:
            for k in keys[:2]:
                hits.append((k, TERMS[k]))
                out.extend(TERMS[k])
            matched = True
        if not matched and t not in STOPWORDS:
            unknown.append(t)
    seen = set()
    words = []
    for w in out:
        if w not in seen:
            seen.add(w)
            words.append(w)
    return " ".join(words), hits


def suggest(query):
    """根据中文输入给出相关检索建议（供前端提示）"""
    q = (query or "").strip()
    if not has_cjk(q):
        return []
    res = []
    for k, v in TERMS.items():
        if k in q or q in k:
            for w in v:
                if w not in res:
                    res.append(w)
    return res[:6]


ZH2EN_FILE = os.path.join(GAME_ROOT, "cache", "zh2en.json")
_zh2en = [None]


def _zh2en_load():
    if _zh2en[0] is None:
        try:
            _zh2en[0] = read_json(ZH2EN_FILE, {}) or {}
        except Exception:
            _zh2en[0] = {}
    return _zh2en[0]


def _zh2en_save():
    try:
        write_json(ZH2EN_FILE, _zh2en[0] or {})
    except Exception:
        pass


def queries(q):
    """把用户输入变成多条候选检索词（中文场景）
    顺序：MC百科给出的官方英文名 -> 词典展开 -> 机翻 -> 原文兜底
    """
    q = (q or "").strip()
    if not q:
        return [""]
    if not has_cjk(q):
        return [q]

    mc_names, mt_names = [], []

    def by_mcmod():
        try:
            from . import mcmod
            if mcmod.status().get("cool", 0) > 0:
                return []            # 正在冷却就直跳过，不打扰人家
            return mcmod.english_names(q, limit=2)
        except Exception:
            return []

    def by_mt():
        try:
            from . import trans as _tr
            e = _tr.to_english(q)
            return [e] if e else []
        except Exception:
            return []

    # 本地对照表最优先（不联网、最准）：随包词库 + 运行中学到的 / 用户自定义的映射
    seed_names = []
    try:
        from . import mcmod as _mm
        seed_names = _mm.seed_en(q)
    except Exception:
        seed_names = []
    if not seed_names:
        try:
            from . import modinfo as _mi
            seed_names = _mi.en_for_zh(q)
        except Exception:
            seed_names = []

    learned = None if seed_names else _zh2en_load().get(q)
    if seed_names:
        mc_names = list(seed_names)
    elif learned:
        mc_names = list(learned)
        try:
            from . import trans as _tr
            e = _tr.to_english(q)
            mt_names = [e] if e else []
        except Exception:
            mt_names = []
    else:
        try:
            from concurrent.futures import ThreadPoolExecutor
            with ThreadPoolExecutor(max_workers=2) as ex:
                f1 = ex.submit(by_mcmod)
                f2 = ex.submit(by_mt)
                mc_names = f1.result(timeout=6) or []
                mt_names = f2.result(timeout=6) or []
        except Exception:
            pass
        if mc_names:
            _zh2en_load()[q] = mc_names[:3]
            _zh2en_save()

    out = []

    def add(x):
        x = " ".join(str(x or "").split())
        if x and x.lower() not in [y.lower() for y in out]:
            out.append(x)

    for n in mc_names:
        add(n)
    en2, _hits = expand(q)
    add(en2)
    for n in mt_names:
        add(n)
    add(q)
    return out[:4]
