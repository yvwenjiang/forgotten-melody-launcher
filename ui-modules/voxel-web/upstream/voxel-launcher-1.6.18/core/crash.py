# -*- coding: utf-8 -*-
"""游戏崩溃 / 异常退出自动分析。

两阶段：先从崩溃报告里提取结构化事实（缺失前置、嫌疑模组、根因、阶段），
再用带置信度 / 阶段 / 加载器的规则表匹配，最后合并排序、主因置顶。

历史教训：旧版 13 条规则里有个裸关键词 `duplicate mod`，会命中 NeoForge
日志里正常的 `ignoring duplicate module on securemodule...`，导致三份真实
崩溃报告全部误报「模组重复」。现在只认明确的异常名，并对整份报告保留
原始大小写（旧版 hay.lower() 让日志片段里的类名全变小写）。
"""
import os
import re
import glob

from .util import LOG_DIR, effective_game_dir


# ---------------------------------------------------------------- 规则表
# conf  = 置信度（0~100），用于主因排序；<=25 视为线索而非原因
# stage = 崩溃阶段；actions 给前端渲染可点建议
def _rule(rid, p, title, why, tips, conf=70, stage="", loader="any", actions=None,
          level="error"):
    return {"id": rid, "p": p, "title": title, "why": why, "tips": tips,
            "conf": conf, "stage": stage, "loader": loader,
            "actions": actions or [], "level": level}


RULES = [
    # ---- 加载器 / 模组加载阶段 ----
    _rule("neoforge_loading",
          r"Mod loading has failed|Mod loading failures have occurred|"
          r"CrashReportExtender\$ModLoadingCrashException|"
          r"net\.neoforged\.(?:fml|neoforge).*ModLoadingException|"
          r"-- Mod loading issue for:",
          "NeoForge 模组加载失败",
          "游戏在加载模组阶段就失败了，通常是某个模组缺前置、版本不对或本身报错。"
          "下面会尽量列出具体模组与缺失的前置。",
          ["打开「已安装内容」查看报错模组", "按下方列出的缺失前置补装对应版本",
           "若刚更新过模组，先退回上一版本试试"],
          90, "模组加载阶段", "neoforge", ["mods", "copy"]),
    _rule("forge_loading",
          # 不能用裸 `net.minecraftforge.fml.loading`：它会出现在 log4j 的
          # logger 名和普通堆栈里，不是错误，曾让三份报告全部误报
          r"net\.minecraftforge\.fml\.ModLoadingException|"
          r"net\.minecraftforge\.fml\.loading\.FailedModList|"
          r"Incompatible mod set|ModResolutionException|Failed to complete mod loading|"
          r"ModLoadingException:",
          "Forge 模组加载失败",
          "Forge 在解析 / 加载模组时失败，常见于缺前置、模组版本与 Forge 版本不匹配。",
          ["打开「已安装内容」检查报错模组", "确认 Forge 版本与模组要求一致"],
          86, "模组加载阶段", "forge", ["mods", "copy"]),
    _rule("fabric_loading",
          r"net\.fabricmc\.loader.*(?:Exception|Error)|"
          r"Incompatible mod set|ModResolutionException|"
          r"fabric\.loader.*Failed to load|Fabric Loader.*could not",
          "Fabric 模组加载失败",
          "Fabric Loader 解析模组时失败，常见于缺 fabric-api / 前置或模组版本不匹配。",
          ["确认已装 Fabric API 且版本匹配", "打开「已安装内容」检查报错模组"],
          86, "模组加载阶段", "fabric", ["mods", "copy"]),
    _rule("missing_dep_text",
          r"Missing or unsupported mandatory dependencies|MissingDependencyException|"
          r"requires\s+[\w.\-]+\s+which is missing|Missing dependency|"
          r"dependency .* is missing|is not installed|requires .* or above",
          "缺少前置模组 / 版本过低",
          "某个模组声明了必需的前置，但它没装或版本不符合要求。",
          ["按下方列出的缺失前置补装", "注意游戏版本与加载器要一致"],
          92, "模组加载阶段", "any", ["mods", "search"]),
    # 注意：这里不再用裸 `duplicate mod`，那会命中 NeoForge 的
    # "ignoring duplicate module on securemodule..."（正常日志，不是错误）
    _rule("duplicate_mod",
          r"DuplicateModsFoundException|Duplicate mods found|Duplicate mod id|"
          r"Found duplicate mod|duplicate modid|mod .* is already installed",
          "模组重复 / 装了多个版本",
          "同一个模组被装了两份（常见于整合包 + 手动加模组）。",
          ["打开「已安装内容」，删掉重复的那个版本", "保留文件名里版本号较新的一个"],
          88, "模组加载阶段", "any", ["mods"]),
    _rule("mixin_conflict",
          r"MixinTransformerError|MixinApplyError|Mixin apply failed|"
          r"InvalidInjectionException|mixin\.MixinException|"
          r"Critical injection failure|could not find any targets matching|"
          r"Mixin \[.*\] .*FAILED during APPLY",
          "Mixin 注入失败（模组冲突）",
          "某个模组的 Mixin 没能注入到目标类：可能是它与另一个模组改了同一处、"
          "目标模组缺失，或模组与游戏版本不匹配。下面会列出嫌疑模组。",
          ["先禁用下方列出的嫌疑模组再启动", "确认该模组支持当前游戏版本与加载器",
           "更新相关模组到最新版"],
          87, "游戏初始化", "any", ["mods", "copy"]),
    _rule("java_version",
          r"UnsupportedClassVersionError|class file version (\d+\.\d+)|"
          r"has been compiled by a more recent version|Unsupported class file major",
          "Java 版本不匹配",
          "当前 Java 版本低于游戏 / 模组要求，无法加载 class 文件。",
          ["到「Java 环境」下载对应版本（1.20.5+ 需 Java 21，1.18~1.20.4 需 17，1.16.5 及更早需 8）",
           "在实例设置里手动指定正确的 Java 路径"],
          92, "启动阶段", "any", ["java", "inst"]),
    _rule("oom",
          r"java\.lang\.OutOfMemoryError|GC overhead limit exceeded|Java heap space|"
          r"内存不足|OutOfMemory",
          "内存不足（OutOfMemoryError）",
          "游戏分配的内存不够用，或整合包本身需求过高。",
          ["到实例设置里把内存调大（推荐 4096~8192 MB）",
           "关闭浏览器等占内存的程序后重试", "大型整合包建议 8G 以上内存"],
          94, "游戏运行中", "any", ["inst"]),
    _rule("jvm_crash",
          r"EXCEPTION_ACCESS_VIOLATION|A fatal error has been detected by the Java Runtime Environment|"
          r"hs_err_pid|SIGSEGV",
          "JVM 崩溃（显卡 / 驱动相关）",
          "Java 虚拟机被底层驱动强制终止，多见于显卡驱动或 OpenGL 问题。",
          ["更新显卡驱动（NVIDIA / AMD / Intel 官网）", "尝试换用另一个 Java 版本",
           "关闭游戏内光影 / 高画质选项后测试"],
          88, "启动阶段", "any", ["java"]),
    _rule("opengl",
          r"Pixel format not accelerated|GLFW error|Failed to create window|"
          r"OpenGL.*not supported|Couldn't set pixel format|\bWGL\b|显卡驱动",
          "OpenGL / 图形驱动异常",
          "系统显卡驱动不支持游戏需要的 OpenGL 版本。",
          ["更新显卡驱动", "远程桌面 / 虚拟机请在本机运行"],
          82, "渲染初始化", "any", []),
    _rule("glfw",
          r"java\.lang\.IllegalStateException: GLFW|Failed to initialise|"
          r"org\.lwjgl\..*Exception",
          "图形库初始化失败",
          "LWJGL 原生库加载异常，常见于缺少系统运行库或 natives 损坏。",
          ["安装 / 修复 Microsoft Visual C++ 运行库", "删除实例目录下 natives 后重新校验补全"],
          78, "渲染初始化", "any", ["repair"]),
    _rule("main_class",
          r"Could not find or load main class|Error: Could not find or load main class|"
          r"ClassNotFoundError: net\.minecraft",
          "启动核心文件缺失",
          "版本文件不完整或被其他启动器覆盖。",
          ["在实例菜单里点「校验补全文件」修复", "仍然失败可删除该实例后重新安装"],
          90, "启动阶段", "any", ["repair"]),
    _rule("heap_arg",
          r"Invalid maximum heap size|Could not reserve enough space for object heap|"
          r"Error occurred during initialization of VM",
          "内存参数无效",
          "分配的内存超过系统可承受范围，或参数写法有误。",
          ["把实例内存调小一些（不超过物理内存的一半）", "检查自定义 JVM 参数里是否有 -Xmx 冲突"],
          92, "启动阶段", "any", ["inst"]),
    _rule("noclass",
          r"NoClassDefFoundError|ClassNotFoundException|NoSuchMethodError|NoSuchFieldError|找不到类",
          "缺少类 / 版本不兼容",
          "通常是模组与游戏版本不匹配，或缺少前置库。",
          ["检查模组是否支持当前游戏版本与加载器版本", "把报错里提到的模组更新或移除"],
          72, "游戏初始化", "any", ["mods"]),
    _rule("config_error",
          r"TomlParseException|NightConfig|Failed to load config|"
          r"Config file.*(?:invalid|error)|Parsing error|配置文件.*(?:错误|损坏)",
          "模组配置文件损坏",
          "某个模组的配置文件格式坏了，通常在崩溃报告里会指出是哪个文件。",
          ["把对应 config 文件删掉让模组重新生成", "检查最近是否手改过配置"],
          76, "模组加载阶段", "any", ["copy"]),
    _rule("file_lock",
          r"java\.io\.FileNotFoundException.*(?:mods|config)|AccessDeniedException|"
          r"The process cannot access the file|文件被占用|权限不足",
          "文件被占用 / 权限不足",
          "文件被杀毒软件或其他程序占用，或没有写入权限。",
          ["关闭杀毒软件实时防护后重试", "不要把启动器放在 C:\\Program Files 等受保护目录"],
          70, "启动阶段", "any", []),
    _rule("world_corrupt",
          r"Corrupted (?:world|chunk)|Failed to load level|level\.dat|"
          r"NBT.*(?:error|exception)|An exception occurred when loading level|存档损坏",
          "存档 / 区块读取失败",
          "世界文件或某个区块数据损坏，也可能是断电 / 强制退出导致。",
          ["先备份整个存档文件夹", "尝试用游戏内「编辑世界 → 备份」或删除损坏区块"],
          76, "加载世界", "any", []),
    _rule("ticking_entity",
          r"Ticking entity|Entity being ticked|Description: Ticking",
          "实体 / 方块实体运行出错",
          "游戏运行时某个实体或方块实体报错，通常与该实体所属模组有关。",
          ["记住崩溃时所在的坐标，用 MCEdit 之类工具移除问题实体",
           "若反复发生，禁用对应模组测试"],
          70, "游戏运行中", "any", ["mods"]),
    _rule("runtime_exception",
          r"java\.lang\.(?:NullPointerException|IllegalStateException|"
          r"IllegalArgumentException|IndexOutOfBoundsException|"
          r"ConcurrentModificationException|StackOverflowError|AssertionError)",
          "游戏运行中抛出异常",
          "游戏运行期间出现未捕获的异常。这类崩溃往往与某个模组的具体玩法有关，"
          "需要结合下方异常信息与报告里的警示段落判断。",
          ["先看下面的根因与警示信息", "回想崩溃前在做什么，临时移除相关模组测试",
           "把崩溃报告发给整合包作者"],
          66, "游戏运行中", "any", ["copy", "report"]),
    # ---- 低置信：只作线索，不抢占主因 ----
    _rule("connector_warning",
          r"SINYTRA CONNECTOR IS PRESENT|tainted by mods",
          "Sinytra Connector / 渲染模组兼容提示",
          "报告里带有 Connector 或 Embeddium 的兼容性警示。它不一定是崩溃原因，"
          "但这类组合确实容易引发运行时异常，排查时值得优先怀疑。",
          ["先临时移除警示里点名的模组试试", "向整合包作者反馈时附上这段警示"],
          20, "线索", "any", ["copy"], "info"),
    _rule("network",
          r"Failed to download|Unable to download|Connection refused|"
          r"UnknownHostException|java\.net\.ConnectException",
          "网络请求失败（线索）",
          "日志里出现联网失败，多数情况下与崩溃无关，只作为线索列出。",
          ["检查网络连接与代理设置"],
          12, "线索", "any", [], "info"),
    _rule("zh_keywords",
          r"内存不足|缺少前置|模组加载失败|版本不兼容|模组冲突",
          "日志中出现中文错误描述",
          "日志里有中文报错关键词，可作为辅助线索。",
          ["结合下方日志片段判断"],
          40, "线索", "any", ["copy"], "info"),
]

EXIT_HINTS = {
    -1073741819: "进程被系统强制结束（0xC0000005 内存访问冲突），通常是显卡驱动或 JVM 崩溃",
    -1073741571: "栈溢出导致进程异常终止（0xC00000FD）",
    -1: "游戏异常退出",
    1: "游戏报告了错误后退出",
    0: "正常退出",
}

_STAGE_BY_DESC = [
    (r"mod loading|模组加载", "模组加载阶段"),
    (r"initializing game|初始化", "游戏初始化"),
    (r"rendering|渲染", "渲染阶段"),
    (r"ticking|updating|更新", "游戏运行中"),
    (r"loading world|loading level|加载世界", "加载世界"),
    (r"unexpected error|报错|意外", "游戏运行中"),
    (r"saving|保存", "保存世界"),
]


# ---------------------------------------------------------------- 文件查找
def _latest(patterns):
    files = []
    for p in patterns:
        files += glob.glob(p)
    files = [f for f in files if os.path.isfile(f)]
    if not files:
        return None
    files.sort(key=lambda f: os.path.getmtime(f), reverse=True)
    return files[0]


def find_logs(game_dir, version_id=None):
    """返回 (游戏日志, 崩溃报告)。

    日志有硬优先级：latest.log > debug.log > 其它 .log > 启动器日志，
    不再把所有候选混在一起按 mtime 竞争（旧版会误选 debug.log 或旧日志）。
    """
    logs_dir = os.path.join(game_dir, "logs") if game_dir else ""
    ordered = []
    if logs_dir:
        ordered += [os.path.join(logs_dir, "latest.log"),
                    os.path.join(logs_dir, "debug.log")]
        others = sorted(glob.glob(os.path.join(logs_dir, "*.log")),
                        key=os.path.getmtime, reverse=True)
        ordered += [p for p in others if p not in ordered]
    if version_id:
        ordered += sorted(glob.glob(os.path.join(LOG_DIR, "game-%s-*.log" % version_id)),
                          key=os.path.getmtime, reverse=True)
    log = next((p for p in ordered if os.path.isfile(p)), None)
    crash = None
    if game_dir:
        crash = _latest([os.path.join(game_dir, "crash-reports", "crash-*.txt")])
    return log, crash


def _read(path, limit=400000, head=65536):
    """超长日志保留「开头 + 末尾」：早期 Mod 加载错误和最后的堆栈都不能丢。"""
    try:
        with open(path, "rb") as f:
            data = f.read()
        if len(data) <= limit:
            return data.decode("utf-8", "replace")
        sep = "\n... [日志中段已省略] ...\n".encode("utf-8")
        return (data[:head] + sep + data[-(limit - head):]).decode("utf-8", "replace")
    except Exception:
        return ""


# ---------------------------------------------------------------- 事实提取
def _uniq(seq):
    out = []
    for x in seq:
        if x and x not in out:
            out.append(x)
    return out


def extract_facts(crash_text, text):
    """从崩溃报告 / 日志里提取结构化事实，不改动原文大小写。"""
    c = crash_text or ""
    both = (c + "\n" + (text or ""))
    f = {"description": "", "stage": "", "missing": [], "suspect": [],
         "warnings": [], "rootCause": "", "exception": "", "modFiles": [], "loader": ""}

    m = re.search(r"(?mi)^\s*Description:\s*(.+)$", c)
    if m:
        f["description"] = m.group(1).strip()[:200]
        for pat, stage in _STAGE_BY_DESC:
            if re.search(pat, f["description"], re.I):
                f["stage"] = stage
                break

    # NeoForge 的「-- Mod loading issue for: xxx --」段落
    for m in re.finditer(
            r"-- Mod loading issue for:\s*([^\s-]+)\s*--([\s\S]{0,1400}?)(?=\n-- |\Z)", c):
        mod, block = m.group(1), m.group(2)
        req = re.search(r"requires\s+([\w.\-]+)\s+([^\r\n]+)", block, re.I)
        notinst = re.search(r"Currently,\s*([\w.\-]+)\s+is not installed", block, re.I)
        mf = re.search(r"Mod file:\s*(\S+\.jar)", block, re.I)
        miss = (notinst.group(1) if notinst else (req.group(1) if req else ""))
        f["missing"].append({
            "mod": miss,
            "requiredBy": mod,
            "version": req.group(2).strip()[:80] if req else "",
            "file": os.path.basename(mf.group(1)) if mf else "",
        })
        f["suspect"].append(mod)
        if mf:
            f["modFiles"].append(os.path.basename(mf.group(1)))

    # 其它形式的缺前置
    for m in re.finditer(r"(?:Mod\s+)?([\w.\-]+)\s+requires\s+([\w.\-]+)[^\r\n]{0,80}"
                         r"which is missing|requires\s+([\w.\-]+)[^\r\n]{0,80}is not installed",
                         both, re.I):
        name = m.group(2) or m.group(3)
        if name and not any(x["mod"] == name for x in f["missing"]):
            f["missing"].append({"mod": name, "requiredBy": m.group(1) or "",
                                 "version": "", "file": ""})

    # Mixin 嫌疑模组：先找真正报错的那一行（FAILED during APPLY / MixinApplyError /
    # Critical injection failure），再补充其它线索；超长堆栈行里那几十个
    # `pl:mixin:APP:... from mod xxx` 不是嫌疑模组，必须排除。
    primary_suspects, generic_suspects = [], []
    for line in c.splitlines():
        if len(line) > 1600:
            continue
        strong = re.search(r"MixinApplyError|FAILED during APPLY|"
                           r"InvalidInjectionException|Critical injection failure", line, re.I)
        for m in re.finditer(r"from mod\s+([\w.\-]+)", line, re.I):
            (primary_suspects if strong else generic_suspects).append(m.group(1))
        if strong:
            # 注入目标里点名的另一个模组（如 dev.creoii.luckyblock.mixin.*）
            for m in re.finditer(r"mixin=['\"]?([\w.]+)\.mixin\.", line, re.I):
                seg = m.group(1).split(".")
                if len(seg) >= 2:
                    primary_suspects.append(seg[-1])
    for m in re.finditer(r"-- MOD\s+([^\s-]+)\s*--", c):
        generic_suspects.append(m.group(1))
    f["suspect"] = _uniq(primary_suspects + generic_suspects)[:12]
    f["modFiles"] = _uniq(f["modFiles"])[:12]

    # 根因 / 首个异常
    causes = re.findall(r"(?mi)^\s*Caused by:\s*(.+)$", c)
    if causes:
        f["rootCause"] = causes[-1].strip()[:400]
    m = re.search(r"(?mi)^\s*([\w.$]+(?:Exception|Error)):\s*(.{0,220})", c)
    if m:
        f["exception"] = (m.group(1) + ": " + m.group(2)).strip()[:300]
    if not f["exception"]:
        m = re.search(r"(?mi)^\s*([\w.$]+(?:Exception|Error)):\s*(.{0,220})", text or "")
        if m:
            f["exception"] = (m.group(1) + ": " + m.group(2)).strip()[:300]

    # 报告开头的兼容性警示
    if re.search(r"SINYTRA CONNECTOR IS PRESENT", c):
        f["warnings"].append("检测到 Sinytra Connector：报告要求先排除它引起的兼容问题再向模组作者反馈")
    m = re.search(r"tainted by mods:\s*\[([^\]]+)\]", c, re.I)
    if m:
        f["warnings"].append("Embeddium 被以下模组污染（官方不支持此组合）：" + m.group(1).strip())

    # 加载器
    if "net.neoforged" in c or "neoforge.mods.toml" in c:
        f["loader"] = "neoforge"
    elif "net.minecraftforge" in c or "forge" in c.lower():
        f["loader"] = "forge"
    elif "fabricmc" in c.lower():
        f["loader"] = "fabric"

    return f


# ---------------------------------------------------------------- 规则匹配
def _snippet(hay, m):
    try:
        start = max(0, m.start() - 90)
        return re.sub(r"\s+", " ", hay[start:m.end() + 150]).strip()[:280]
    except Exception:
        return ""


def _match_rules(hay, facts):
    out = []
    for r in RULES:
        try:
            m = re.search(r["p"], hay, re.I | re.M)
        except Exception:
            m = None
        if not m:
            continue
        # 与事实一致的规则加分；线索类不抢主因
        conf = r["conf"]
        if facts.get("loader") and r["loader"] not in ("any", facts["loader"]):
            conf -= 12
        out.append({
            "id": r["id"], "title": r["title"], "why": r["why"],
            "tips": list(r["tips"]), "actions": list(r["actions"]),
            "stage": r["stage"] or facts.get("stage") or "",
            "confidence": max(0, conf), "level": r["level"],
            "mods": [], "snippet": _snippet(hay, m),
        })
    return out


def _fact_conclusions(facts, crash_text):
    """把提取到的具体事实变成高置信结论（比通用规则更准）。"""
    out = []
    miss = [x for x in facts["missing"] if x.get("mod")]
    if miss:
        names = ", ".join(_uniq([x["mod"] for x in miss])[:5])
        pairs = "；".join(
            "%s 需要 %s%s" % (x.get("requiredBy") or "某模组", x["mod"],
                              (" " + x["version"]) if x.get("version") else "")
            for x in miss[:3])
        out.append({
            "id": "missing_dependency", "title": "缺少前置模组：" + names,
            "why": pairs + "，但该前置未安装或版本过低。这是本次模组加载失败的直接原因。",
            "tips": [{"text": "打开已安装内容核对", "act": "mods"},
                     {"text": "在资源下载里搜索 " + names, "act": "search", "q": names.split(",")[0].strip()},
                     "补装时注意游戏版本与加载器要一致"],
            "actions": ["mods", "search", "copy"],
            "stage": "模组加载阶段", "confidence": 98, "level": "error",
            "mods": _uniq([x["mod"] for x in miss] + [x.get("requiredBy") for x in miss])[:8],
            "snippet": re.sub(r"\s+", " ", next(
                (x for x in crash_text.splitlines() if "requires" in x.lower()), ""))[:280],
        })
    if facts.get("suspect") and re.search(r"MixinTransformerError|MixinApplyError|"
                                          r"InvalidInjectionException|Critical injection failure",
                                          crash_text, re.I):
        names = ", ".join(facts["suspect"][:4])
        extra = ""
        if facts.get("rootCause"):
            extra = " 根因：" + facts["rootCause"][:180]
        out.append({
            "id": "mixin_suspect", "title": "Mixin 冲突，嫌疑模组：" + names,
            "why": "崩溃报告点名了这些模组的 Mixin，优先禁用 / 更新它们再试。" + extra,
            "tips": [{"text": "打开已安装内容定位这些模组", "act": "mods"},
                     "先单独禁用嫌疑模组启动一次", "确认它与游戏版本、加载器版本匹配"],
            "actions": ["mods", "copy", "report"],
            "stage": "游戏初始化", "confidence": 95, "level": "error",
            "mods": facts["suspect"][:6],
            "snippet": facts.get("rootCause", "")[:280],
        })
    if facts.get("warnings"):
        out.append({
            "id": "warnings", "title": "崩溃报告里的兼容性警示",
            "why": "；".join(facts["warnings"][:3]),
            "tips": ["排查时优先临时移除警示点名的模组", "向整合包作者反馈时附上这段内容"],
            "actions": ["copy"], "stage": "线索", "confidence": 28,
            "level": "info", "mods": [], "snippet": "",
        })
    return out


def _fallback(facts, hay, crashed, exit_code):
    if not hay.strip():
        title, why = "没有找到可用的日志", "本次没有读到游戏日志，也没有崩溃报告，无法判断原因。"
        tips = ["先启动一次游戏让它生成日志", "确认实例的游戏目录设置正确",
                {"text": "打开日志页看看", "act": "log"}]
    elif not crashed:
        title = "没有发现明显的错误特征"
        why = ("日志和崩溃报告里都没有匹配到已知问题。这可能是游戏内偶发报错、"
               "尚未收录的新错误，或者你只是手动查看历史日志。")
        tips = [{"text": "复制日志末尾发给整合包作者", "act": "copy"},
                {"text": "查看完整日志", "act": "log"},
                "若确实崩溃了，把崩溃报告一起发来可继续补充规则"]
    else:
        title = "游戏异常退出，未能匹配到具体原因"
        why = EXIT_HINTS.get(int(exit_code or 0),
                             "退出码 %s；日志里没有已知错误特征。" % exit_code)
        if facts.get("exception"):
            why += " 报告里的异常是：" + facts["exception"][:160]
        tips = [{"text": "复制日志末尾", "act": "copy"},
                {"text": "查看完整日志", "act": "log"},
                "临时移除最近添加的模组再试",
                {"text": "校验补全游戏文件", "act": "repair"}]
    return [{"id": "unknown", "title": title, "why": why, "tips": tips,
             "actions": ["copy", "log"], "stage": facts.get("stage") or "",
             "confidence": 0, "level": "warn", "mods": [], "snippet": ""}]


# ---------------------------------------------------------------- 主入口
def analyze(inst, exit_code=None, log_path=None, crash_path=None):
    inst = inst or {}
    vid = inst.get("versionId") or inst.get("mcVersion") or ""
    game_dir = effective_game_dir(inst.get("gameDir") or "", vid)
    log, crash_file = find_logs(game_dir, vid)
    if crash_path and os.path.isfile(crash_path):
        crash_file = crash_path
    if log_path and os.path.isfile(log_path):
        log = log_path
    text = _read(log) if log else ""
    crash_text = _read(crash_file, 400000) if crash_file else ""
    hay = (crash_text + "\n" + text).strip()

    facts = extract_facts(crash_text, text)
    matched = _match_rules(hay, facts) + _fact_conclusions(facts, crash_text or text)

    # 同 id 去重 + 冲突规则降权：有明确缺前置 / Mixin 嫌疑时，通用规则退居其次
    seen, dedup = set(), []
    for m in sorted(matched, key=lambda x: -x["confidence"]):
        if m["id"] in seen:
            continue
        seen.add(m["id"])
        dedup.append(m)
    has_fact = any(x["id"] in ("missing_dependency", "mixin_suspect") for x in dedup)
    if has_fact:
        # 已经有精确到模组的结论时，通用规则降为线索，语义重复的整条去掉
        drop = {"missing_dep_text"} if any(x["id"] == "missing_dependency" for x in dedup) else set()
        dedup = [x for x in dedup if x["id"] not in drop]
        for x in dedup:
            if x["id"] in ("neoforge_loading", "forge_loading", "fabric_loading",
                           "mixin_conflict", "noclass"):
                x["confidence"] = min(x["confidence"], 45)
                x["level"] = "info"
    dedup.sort(key=lambda x: -x["confidence"])

    crashed = exit_code not in (None, 0)
    if not dedup or all(x["id"] == "unknown" for x in dedup):
        dedup = _fallback(facts, hay, crashed, exit_code)

    mods_dir = os.path.join(game_dir, "mods") if game_dir else ""
    mod_count = 0
    if mods_dir and os.path.isdir(mods_dir):
        mod_count = len([f for f in os.listdir(mods_dir) if f.lower().endswith(".jar")])

    info = {}
    m = re.search(r"Java [Vv]ersion:\s*([^,\r\n]+)", hay)
    if m:
        info["java"] = m.group(1).strip()[:60]
    m = re.search(r"Memory:\s*(\d+)\s*MB", hay)
    if m:
        info["memory"] = int(m.group(1))
    m = re.search(r"Loading (\d+) mods", hay)
    if m:
        info["mods"] = int(m.group(1))
    if crash_file:
        info["crashReport"] = crash_file
    if facts.get("description"):
        info["description"] = facts["description"]
    if facts.get("exception"):
        info["exception"] = facts["exception"]
    info["stage"] = facts.get("stage") or ""
    info["loader"] = facts.get("loader") or ""

    tail = [l for l in (text or "").splitlines() if l.strip()][-40:]
    if not tail:
        # 只有崩溃报告、没有游戏日志时，用报告尾部兜底，诊断卡才不会缺这一段
        tail = [l for l in (crash_text or "").splitlines() if l.strip()][-40:]
    result = {
        "crashed": crashed,
        "exitCode": exit_code,
        "matched": dedup,
        "primary": dedup[0] if dedup else None,
        "facts": facts,
        "info": info,
        "modCount": mod_count,
        "logPath": log,
        "crashReport": crash_file,
        "tail": tail,
        "instance": inst.get("name"),
        "mcVersion": inst.get("mcVersion"),
    }
    result["card"] = build_card(result, has_log=bool((text or "").strip()))
    return result


# ---------------- 诊断卡：可直接粘到群聊 / AI 对话框 ----------------

def _scrub(text):
    """脱敏：本机用户名、常见 IP、凭证。只处理诊断卡，不改原日志。"""
    s = str(text or "")
    home = os.path.expanduser("~")
    if home and home not in ("~", "/", "\\"):
        s = s.replace(home, "<用户目录>")
        s = s.replace(home.replace("\\", "/"), "<用户目录>")
    s = re.sub(r"(?i)([A-Z]:\\Users\\)[^\\\r\n]+", r"\1<用户>", s)
    s = re.sub(r"(?i)(/home/)[^/\s]+", r"\1<用户>", s)
    s = re.sub(r"\b(?:\d{1,3}\.){3}\d{1,3}(?::\d{1,5})?\b", "<IP>", s)
    s = re.sub(r"\beyJ[A-Za-z0-9_\-]{8,}\.[A-Za-z0-9_\-]{8,}\.[A-Za-z0-9_\-]{8,}", "<token>", s)
    s = re.sub(r"\b[0-9a-fA-F]{32}\b", "<hash>", s)
    s = re.sub(r"\b[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\b",
               "<uuid>", s)
    return s


_NOISE_MARKS = ("|manifest:", "mixin pluginservice", "mixin transformationservice",
                "|modlauncher|", "|mixin|", "|minecraft|")


def _log_excerpt(lines, limit=22):
    """从日志尾部挑「有用」的行：优先异常/错误/缺失，其次最后几行。
    过滤掉 mod 清单这类占地方但没诊断价值的行。"""
    lines = [str(l).rstrip() for l in (lines or []) if str(l).strip()]
    if not lines:
        return []
    keys = ("exception", "caused by", "error", "fatal", "crash", "failed",
            "missing", "not installed", "mixin", "noclassdef", "unsupported",
            "requires", "incompatible")
    hits = []
    for i, l in enumerate(lines):
        low = l.lower()
        if any(m in low for m in _NOISE_MARKS) and not any(k in low for k in ("exception", "caused by")):
            continue
        if any(k in low for k in keys):
            hits.append(i)
    picked = hits[-limit:] if hits else list(range(max(0, len(lines) - 14), len(lines)))
    out, seen = [], set()
    for i in picked:
        ln = lines[i]
        low = ln.lower()
        key = ln.strip()
        if not key or key in seen:
            continue
        if any(m in low for m in _NOISE_MARKS) and not any(k in low for k in ("exception", "caused by")):
            continue
        seen.add(key)
        out.append(ln)
    return out


def _tip_text(t):
    if isinstance(t, dict):
        return str(t.get("text") or "").strip()
    return str(t or "").strip()


_LOADER_NAMES = {
    "neoforge": "NeoForge", "forge": "Forge", "fabric": "Fabric",
    "quilt": "Quilt", "vanilla": "原版", "liteloader": "LiteLoader",
}


def _pretty_loader(raw):
    s = str(raw or "").strip()
    if not s:
        return ""
    low = s.lower()
    return _LOADER_NAMES.get(low, s)


def build_card(d, log_limit=16, has_log=True):
    """把 analyze() 的结果整理成一段纯文本诊断卡，供用户一键复制外发。

    has_log=False（只有崩溃报告、没有游戏日志）时不硬凑日志段，
    【关键信息】已经覆盖了报告里的异常与缺失前置。
    """
    d = d or {}
    p = d.get("primary") or {}
    info = d.get("info") or {}
    facts = d.get("facts") or {}

    mc = d.get("mcVersion") or ""
    loader = _pretty_loader(info.get("loader"))
    java = info.get("java") or ""
    mods = info.get("mods")
    if mods is None:
        mods = d.get("modCount")

    head = "Minecraft %s" % (mc or "未知版本")
    if loader:
        head += " · %s" % loader
    if java:
        head += " · Java %s" % java
    if mods:
        head += " · %s 个模组" % mods

    title = str(p.get("title") or "未能匹配到明确原因").strip()
    conf = p.get("confidence")
    if conf not in (None, "") and title != "未能匹配到明确原因":
        one = "%s（置信度 %s%%）" % (title, conf)
    else:
        one = title

    L = []
    L.append("━━━━━━━━━━━━━━━━━━")
    L.append("Voxel Launcher · 崩溃诊断卡")
    L.append("━━━━━━━━━━━━━━━━━━")
    L.append("")
    L.append("【一句话结论】")
    L.append(one)
    L.append("")
    L.append("【实例信息】")
    L.append(head)
    bits = []
    if info.get("stage"):
        bits.append("崩溃阶段：%s" % info["stage"])
    if d.get("exitCode") is not None:
        bits.append("退出码：%s" % d["exitCode"])
    if not d.get("crashed"):
        bits.append("游戏未崩溃（本次为错误提示）")
    if bits:
        L.append(" · ".join(bits))
    L.append("")

    why = str(p.get("why") or "").strip()
    if why:
        L.append("【详细原因】")
        L.append(why)
        L.append("")

    tips = [_tip_text(t) for t in (p.get("tips") or [])]
    tips = [t for t in tips if t]
    if tips:
        L.append("【建议操作】")
        for i, t in enumerate(tips[:6], 1):
            L.append("%d. %s" % (i, t))
        L.append("")

    miss = facts.get("missing") or []
    key = []
    if info.get("exception"):
        key.append("首个异常：%s" % info["exception"])
    if info.get("description"):
        key.append("报告描述：%s" % info["description"])
    if facts.get("rootCause"):
        key.append("根因：%s" % facts["rootCause"])
    for m in miss[:4]:
        seg = "缺失前置：%s" % (m.get("mod") or "?")
        if m.get("requiredBy"):
            seg += "（由 %s 要求" % m["requiredBy"]
            seg += "，需要 %s）" % m["version"] if m.get("version") else "）"
        key.append(seg)
    suspect = [x for x in (facts.get("suspect") or []) if x]
    if suspect:
        key.append("疑似模组：%s" % "、".join(suspect[:6]))
    if key:
        L.append("【关键信息】")
        L.extend(key)
        L.append("")

    excerpt = _log_excerpt(d.get("tail"), log_limit) if has_log else []
    if len(excerpt) >= 2:
        L.append("【日志末尾】")
        L.extend(excerpt)
        L.append("")

    L.append("—— 本地生成，未上传任何数据。可直接粘贴给懂的人或 AI。")
    return _scrub("\n".join(L))
