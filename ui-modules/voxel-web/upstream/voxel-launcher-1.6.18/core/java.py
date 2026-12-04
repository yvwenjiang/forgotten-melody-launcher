# -*- coding: utf-8 -*-
"""Java 探测、自动选择、自动下载（Mojang 官方 JRE 运行时）"""
import os
import re
import glob
import json
import time
import subprocess
import threading

from . import net
from .util import ensure_dir, BASE_DIR, read_json, write_json, IS_WIN

JAVA_DIR = os.path.join(BASE_DIR, "java")
RUNTIME_MANIFEST = ("https://launchermeta.mojang.com/v1/products/java-runtime/"
                    "2ec0cc96c44e5a76b9c8b7c39df7210883d12871/all.json")

# 组件 -> 大版本（旧命名兜底，新组件按版本号解析）
COMPONENT_MAJOR = {
    "jre-legacy": 8,
    "java-runtime-alpha": 16,
    "java-runtime-beta": 17,
    "java-runtime-gamma": 17,
    "java-runtime-delta": 21,
}


def _major_of_version(ver, comp=None):
    """从 '25.0.1' / '17.0.15' / '8u202' / '1.8.0_202' 解析大版本"""
    if comp in COMPONENT_MAJOR:
        return COMPONENT_MAJOR[comp]
    m = re.match(r"(\d+)(?:\.(\d+))?", ver or "")
    if not m:
        return 0
    n = int(m.group(1))
    if n == 1:
        return int(m.group(2)) if m.group(2) else 8
    return n if n >= 8 else 0

_cache = {"list": None, "ts": 0}

# 扫描结果落盘：一次 java -version 探测要几百毫秒，没必要每次开机都重跑。
# 启动时先用手上的结果秒开界面，再在后台校准一遍（换过 JDK 也能自己更新）。
SCAN_CACHE_FILE = os.path.join(BASE_DIR, "cache", "java_scan.json")
_bg_lock = threading.Lock()
_bg_running = [False]


def _scan_cache_load():
    """读上次扫描结果；文件已被删 / 被替换的 JDK 自动剔除"""
    try:
        d = read_json(SCAN_CACHE_FILE, {}) or {}
        items = d.get("items") if isinstance(d, dict) else None
        out = []
        for it in items or []:
            if not isinstance(it, dict):
                continue
            p = it.get("path")
            if not p or not os.path.isfile(p):
                continue
            try:
                mt = int(os.path.getmtime(p))
            except Exception:
                mt = 0
            # JDK 原地升级过：版本号可能变了，这次先不用缓存，等重新扫描
            if it.get("mtime") and mt and int(it["mtime"]) != mt:
                continue
            it["mtime"] = mt
            it.setdefault("version", str(it.get("major") or ""))
            it.setdefault("vendor", "Java")
            it.setdefault("arch", "64")
            it.setdefault("custom", False)
            out.append(it)
        return out
    except Exception:
        return []


def _scan_cache_save(items):
    # 空列表不落盘：测试或临时环境扫出 0 个时，别把用户正常的缓存覆盖掉
    if not items:
        return
    try:
        write_json(SCAN_CACHE_FILE, {"version": 1, "items": items})
    except Exception:
        pass


def _platform_key():
    if IS_WIN:
        return "windows-x64" if os.environ.get("PROCESSOR_ARCHITECTURE", "AMD64").endswith("64") else "windows-x86"
    return "linux"


def java_major_from_release(java_exe):
    home = os.path.dirname(os.path.dirname(java_exe))
    rel = os.path.join(home, "release")
    if os.path.isfile(rel):
        try:
            with open(rel, "r", encoding="utf-8", errors="ignore") as f:
                for line in f:
                    if line.startswith("JAVA_VERSION="):
                        v = line.split("=", 1)[1].strip().strip('"')
                        return _parse_major(v), v
        except Exception:
            pass
    return None, None


def _parse_major(v):
    m = re.match(r"(\d+)", v or "")
    if not m:
        return None
    n = int(m.group(1))
    if n == 1:
        m2 = re.match(r"1\.(\d+)", v)
        return int(m2.group(1)) if m2 else None
    return n


def probe_java(path, verify=False):
    """探测一个 java 可执行文件，返回信息 dict 或 None
    verify=True 时强制真正跑一次 java -version：目录里 release 还在、
    但 jvm.cfg / DLL 已经损坏的 JDK 只有真跑才知道用不了。"""
    if not path or not os.path.isfile(path):
        return None
    major, ver = java_major_from_release(path)
    if verify or not major:
        try:
            flags = 0x08000000 if IS_WIN else 0
            out = subprocess.run([path, "-version"], capture_output=True, timeout=12,
                                 creationflags=flags)
            txt = (out.stderr or b"").decode("utf-8", "replace") + (out.stdout or b"").decode("utf-8", "replace")
            m = re.search(r'version "([^"]+)"', txt)
            if m:
                ver = m.group(1)
                major = _parse_major(ver)
            elif verify:
                return None          # 跑完拿不到版本号（jvm.cfg 坏了之类）→ 不可用
            if verify and out.returncode not in (0, None):
                return None
        except Exception:
            return None
    if not major:
        return None
    try:
        size = os.path.getsize(path)
    except Exception:
        size = 0
    return {
        "path": path,
        "major": major,
        "version": ver or str(major),
        "arch": "64",
        "vendor": _vendor_of(path),
        "size": size,
    }


# ---------------- 手动登记的 Java（任意发行版 / 任意安装位置） ----------------
CUSTOM_FILE = os.path.join(BASE_DIR, "java_custom.json")
_JAVA_NAME_HINT = re.compile(
    r"(graalvm|zulu|jdk|jre|java|temurin|adoptium|corretto|liberica|"
    r"dragonwell|bellsoft|sapmachine|openjdk|microsoft|oracle|graal)", re.I)


def _read_custom():
    try:
        with open(CUSTOM_FILE, "r", encoding="utf-8") as f:
            d = json.load(f)
        return [p for p in (d or []) if isinstance(p, str) and p.strip()]
    except Exception:
        return []


def _write_custom(paths):
    try:
        ensure_dir(os.path.dirname(CUSTOM_FILE))
        with open(CUSTOM_FILE, "w", encoding="utf-8") as f:
            json.dump(paths, f, ensure_ascii=False, indent=2)
    except Exception:
        pass


def _norm(p):
    return os.path.normcase(os.path.abspath(str(p or "")))


def add_custom_path(path):
    """手动登记一个 java.exe：Zulu / GraalVM 解压在自定义目录、又不写注册表时用。"""
    path = os.path.abspath(os.path.normpath(str(path or "")))
    if not os.path.isfile(path) or os.path.basename(path).lower() not in ("java.exe", "java"):
        raise ValueError("请选择 JDK 的 bin 目录里的 java.exe")
    info = probe_java(path, verify=True)
    if not info:
        raise ValueError("这个文件不是可用的 Java（读不到版本号）")
    cur = _read_custom()
    if _norm(path) not in {_norm(p) for p in cur}:
        cur.append(path)
        _write_custom(cur)
    _cache["list"] = None
    return info


def remove_custom_path(path):
    n = _norm(path)
    cur = _read_custom()
    left = [p for p in cur if _norm(p) != n]
    _write_custom(left)
    _cache["list"] = None
    return len(cur) - len(left)


def _vendor_from_release(java_exe):
    """读 JDK 的 release 里的 IMPLEMENTOR，比按路径字符串猜准得多。"""
    home = os.path.dirname(os.path.dirname(java_exe))
    try:
        with open(os.path.join(home, "release"), "r", encoding="utf-8", errors="ignore") as f:
            for line in f:
                if line.startswith("IMPLEMENTOR="):
                    return line.split("=", 1)[1].strip().strip('"')
    except Exception:
        pass
    return ""


def _vendor_of(path):
    # 路径可能来自原生对话框（反斜杠）或配置（正斜杠），先统一
    plow = str(path or "").lower().replace("/", "\\")
    # 内置运行时要优先标记，find_java / analyze 靠这个字符串排序，不能被 release 覆盖
    if os.path.join(BASE_DIR, "java").lower().replace("/", "\\") in plow:
        return "启动器内置"
    # 优先用 JDK 自带的厂商声明：解压到 D:\Tools\xxx 也能认出 Zulu / GraalVM
    rel = _vendor_from_release(path)
    if rel:
        low = rel.lower()
        for key, name in (("azul", "Zulu"), ("zulu", "Zulu"), ("graal", "GraalVM"),
                          ("adoptium", "Temurin"), ("temurin", "Temurin"),
                          ("amazon", "Corretto"), ("corretto", "Corretto"),
                          ("microsoft", "Microsoft"), ("bellsoft", "Liberica"),
                          ("liberica", "Liberica"), ("alibaba", "Dragonwell"),
                          ("dragonwell", "Dragonwell"), ("sap", "SapMachine"),
                          ("oracle", "Oracle")):
            if key in low:
                return name
        return rel[:24]
    if "adoptium" in plow or "temurin" in plow:
        return "Temurin"
    if "zulu" in plow:
        return "Zulu"
    if "corretto" in plow:
        return "Corretto"
    if "microsoft" in plow:
        return "Microsoft"
    if "graalvm" in plow or "graal" in plow:
        return "GraalVM"
    if "liberica" in plow or "bellsoft" in plow:
        return "Liberica"
    if "dragonwell" in plow or "alibaba" in plow:
        return "Dragonwell"
    if "sapmachine" in plow:
        return "SapMachine"
    if "jdk8" in plow or "jdk17" in plow or "jdk25" in plow:
        return "Oracle/OpenJDK"
    return "Java"


def _collect_java_homes(folder, out):
    for pat in ("bin/java.exe", "bin/java", "*/bin/java.exe", "*/bin/java"):
        for exe in glob.glob(os.path.join(folder, pat)):
            if os.path.isfile(exe):
                out.add(os.path.dirname(os.path.dirname(exe)))


def _discover_roots(timeout=2.5):
    """按目录名在各盘符浅层找 JDK，只扫两层、有总时限，不做全盘递归。

    GraalVM / Zulu 解压版常落在 D:\\Tools\\graalvm-jdk-21 之类的位置，
    既不写 JavaSoft 注册表，也通常不在 PATH 里，硬编码目录永远列不全。
    """
    import time as _time
    started = _time.time()
    out = set()
    skip = {"windows", "programdata", "$recycle.bin", "system volume information",
            "appdata", "node_modules", "perflogs", "recovery"}
    tool_dirs = {"tools", "dev", "develop", "software", "apps", "java", "jdk", "jdks",
                 "env", "opt", "scoop", "program files", "program files (x86)"}
    for letter in "CDEFGH":
        root = letter + ":\\"
        if not os.path.isdir(root):
            continue
        try:
            entries = list(os.scandir(root))[:200]
        except Exception:
            continue
        for e in entries:
            if _time.time() - started > timeout:
                return out
            try:
                if not e.is_dir():
                    continue
            except OSError:
                continue
            low = e.name.lower()
            if low in skip or low.startswith("$"):
                continue
            if _JAVA_NAME_HINT.search(e.name):
                _collect_java_homes(e.path, out)
            if low in tool_dirs:
                try:
                    for e2 in list(os.scandir(e.path))[:200]:
                        if _time.time() - started > timeout:
                            return out
                        if e2.is_dir() and _JAVA_NAME_HINT.search(e2.name):
                            _collect_java_homes(e2.path, out)
                except Exception:
                    pass
    return out


def _candidate_paths():
    paths = set()
    if IS_WIN:
        try:
            import winreg
            roots = [
                (winreg.HKEY_LOCAL_MACHINE, r"SOFTWARE\JavaSoft\JDK"),
                (winreg.HKEY_LOCAL_MACHINE, r"SOFTWARE\JavaSoft\JRE"),
                (winreg.HKEY_LOCAL_MACHINE, r"SOFTWARE\JavaSoft\Java Development Kit"),
                (winreg.HKEY_LOCAL_MACHINE, r"SOFTWARE\JavaSoft\Java Runtime Environment"),
                (winreg.HKEY_LOCAL_MACHINE, r"SOFTWARE\WOW6432Node\JavaSoft\JDK"),
            ]
            for hive, sub in roots:
                try:
                    with winreg.OpenKey(hive, sub) as k:
                        n = winreg.QueryInfoKey(k)[0]
                        for i in range(n):
                            name = winreg.EnumKey(k, i)
                            try:
                                with winreg.OpenKey(k, name) as k2:
                                    home, _ = winreg.QueryValueEx(k2, "JavaHome")
                                    paths.add(home)
                            except Exception:
                                pass
                except Exception:
                    pass
        except Exception:
            pass

    dirs = [
        os.path.join(BASE_DIR, "java"),
        r"C:\Program Files\Java", r"C:\Program Files (x86)\Java",
        r"C:\Program Files\Eclipse Adoptium", r"C:\Program Files\Microsoft",
        r"C:\Program Files\Zulu", r"C:\Program Files\Amazon Corretto",
        r"C:\Program Files\BellSoft", r"C:\Program Files\LibericaJDK",
        r"C:\Program Files\GraalVM", r"C:\Program Files\Oracle\GraalVM",
        r"C:\Program Files\Alibaba", r"C:\Program Files\SAP\SapMachine",
        r"C:\ProgramData\Oracle\Java\javapath",
        os.path.expanduser(r"~\AppData\Local\Programs\Eclipse Adoptium"),
        os.path.expanduser(r"~\AppData\Local\Programs\Zulu"),
        os.path.expanduser(r"~\AppData\Local\Programs\GraalVM"),
        os.path.expanduser(r"~\.jdks"),
        os.path.expanduser(r"~\scoop\apps"),
        r"D:\Java", r"D:\JDK", r"D:\Program Files\Java",
        r"E:\Java", r"E:\JDK", r"E:\Java17", r"E:\Program Files\Java",
        os.path.join(BASE_DIR, ".minecraft", "runtime"),
    ]
    for d in dirs:
        if not os.path.isdir(d):
            continue
        for pat in ("*/bin/java.exe", "*/bin/javaw.exe", "bin/java.exe", "bin/javaw.exe",
                    "*/*/bin/java.exe", "*/*/*/bin/java.exe"):
            for p in glob.glob(os.path.join(d, pat)):
                paths.add(os.path.dirname(os.path.dirname(p)))
    # 解压在任意盘符的 GraalVM / Zulu：按目录名浅层发现
    try:
        paths |= _discover_roots()
    except Exception:
        pass
    return {p for p in paths if p}


def _scan_all(known=None):
    """真正跑一遍探测。多个 JDK 并行问 -version，串行要 1 秒左右，并行后约 200ms。

    known: 上次已验证过的 {路径: 信息}。命中的直接复用，不再起 java 进程 ——
    后台校准只负责发现「新装的 JDK」，没必要每次开机把 8 个 JVM 全拉起来。
    """
    known = known or {}
    found = []
    seen = set()
    custom = {_norm(p): p for p in _read_custom()}
    exes = [os.path.join(home, "bin", "java.exe" if IS_WIN else "java")
            for home in _candidate_paths()]
    exes += list(custom.values())
    todo = []
    for exe in exes:
        if not os.path.isfile(exe):
            continue
        rp = os.path.realpath(exe).lower()
        if rp in seen:
            continue
        seen.add(rp)
        todo.append((exe, rp))

    def one(t):
        exe, rp = t
        old = known.get(_norm(exe))
        if old is not None:
            return rp, exe, dict(old)
        try:
            return rp, exe, probe_java(exe, verify=True)
        except Exception:
            return rp, exe, None

    results = []
    if todo:
        try:
            from concurrent.futures import ThreadPoolExecutor
            with ThreadPoolExecutor(max_workers=min(4, len(todo))) as ex:
                results = list(ex.map(one, todo))
        except Exception:
            results = [one(t) for t in todo]
    for _rp, exe, info in results:
        if not info:
            continue
        info["custom"] = _norm(exe) in custom
        try:
            info["mtime"] = int(os.path.getmtime(exe))
        except Exception:
            info["mtime"] = 0
        found.append(info)
    # PATH 里的
    try:
        import shutil
        p = shutil.which("java")
        if p and os.path.realpath(p).lower() not in seen:
            info = probe_java(p, verify=True)
            if info:
                info["custom"] = _norm(p) in custom
                try:
                    info["mtime"] = int(os.path.getmtime(p))
                except Exception:
                    info["mtime"] = 0
                found.append(info)
    except Exception:
        pass
    found.sort(key=lambda x: (-x["major"], x["path"]))
    return found


def _warm_async():
    """后台重新校准 Java 列表，不挡界面"""
    with _bg_lock:
        if _bg_running[0]:
            return
        _bg_running[0] = True

    def work():
        try:
            known = {_norm(it.get("path")): it for it in (_cache["list"] or [])}
            found = _scan_all(known=known)
            _cache["list"] = found
            _cache["ts"] = time.time()
            _scan_cache_save(found)
        except Exception:
            pass
        finally:
            with _bg_lock:
                _bg_running[0] = False

    threading.Thread(target=work, name="java-scan-bg", daemon=True).start()


def scan_java(force=False):
    """扫描本机所有 Java（含手动登记的任意发行版 / 任意位置）

    优先返回上次落盘的结果（毫秒级），同时在后台校准；只有第一次运行
    或用户主动点「重新扫描」才同步跑完整探测。
    """
    if not force and _cache["list"] is not None:
        return _cache["list"]
    if not force:
        cached = _scan_cache_load()
        if cached:
            _cache["list"] = cached
            _cache["ts"] = time.time()
            _warm_async()
            return cached
    found = _scan_all()
    _cache["list"] = found
    _cache["ts"] = time.time()
    _scan_cache_save(found)
    return found


def refresh():
    _cache["list"] = None
    return scan_java(force=True)


def find_java(major, require=None):
    """找一个满足 major 的 Java（优先精确匹配）"""
    lst = scan_java()
    exact = [j for j in lst if j["major"] == major]
    if exact:
        # 优先启动器自带的
        exact.sort(key=lambda j: (0 if "启动器内置" in j["vendor"] else 1, -j["major"]))
        return exact[0]
    higher = [j for j in lst if j["major"] >= major]
    if higher and major >= 16:
        higher.sort(key=lambda j: j["major"])
        return higher[0]
    if require is not None:
        return None
    return None


def required_major(mc_version, meta=None):
    """根据版本判断需要的 Java 大版本"""
    if meta and isinstance(meta, dict):
        jv = meta.get("javaVersion") or {}
        if jv.get("majorVersion"):
            return int(jv["majorVersion"])
    # 兜底按版本号推断
    def ver_tuple(v):
        try:
            parts = re.findall(r"\d+", v)
            return tuple(int(x) for x in parts[:3])
        except Exception:
            return (0,)
    t = ver_tuple(mc_version or "1.0")
    if t >= (1, 20, 5):
        return 21
    if t >= (1, 18, 0):
        return 17
    if t >= (1, 17, 0):
        return 17
    if t >= (1, 12, 0):
        return 8
    return 8


def pick_for_instance(inst, meta=None):
    """选择实例应该使用的 Java 路径（选中的一律真跑一次，坏 JDK 直接跳过）"""
    jp = inst.get("javaPath")
    if jp and os.path.isfile(jp):
        info = probe_java(jp, verify=True)
        if info:
            return jp, info
    need = required_major(inst.get("mcVersion"), meta)
    cands = []
    j = find_java(need)
    if j:
        cands.append(j)
    for it in scan_java():
        if it.get("path") not in [c.get("path") for c in cands]:
            cands.append(it)
    ok_exact = None
    ok_any = None
    for it in cands:
        info = probe_java(it["path"], verify=True)
        if not info:
            # 缓存里记一下它坏了，避免每次都重试
            it["broken"] = True
            continue
        if is_compatible(info.get("major"), need):
            ok_exact = info
            break
        if ok_any is None:
            ok_any = info
    if ok_exact:
        return ok_exact["path"], ok_exact
    if ok_any:
        return ok_any["path"], ok_any
    return None, None


def is_compatible(major, need):
    """判断 Java 大版本能否运行目标游戏版本"""
    if major is None:
        return False
    if need <= 8:
        return major == 8
    if need == 16:
        return 16 <= major <= 21
    if need == 17:
        return 17 <= major <= 23
    return major >= need and major - need <= 8


def analyze(inst, meta=None):
    """启动前体检：分析所需 Java 与本机 Java 情况"""
    from . import mojang
    if meta is None:
        vid = inst.get("versionId") or inst.get("mcVersion")
        try:
            meta = mojang.load_meta(vid)
        except Exception:
            meta = None
    need = required_major(inst.get("mcVersion"), meta)
    lst = scan_java()

    def score(j):
        exact = 0 if j["major"] == need else 1
        builtin = 0 if "启动器内置" in (j.get("vendor") or "") else 1
        return (exact, builtin, abs(j["major"] - need))

    compatible = sorted([j for j in lst if is_compatible(j["major"], need)], key=score)
    best = compatible[0] if compatible else None

    cur_path = inst.get("javaPath")
    current = None
    if cur_path and os.path.isfile(cur_path):
        current = probe_java(cur_path)
    if not current:
        current = best or (lst[0] if lst else None)

    if current and is_compatible(current["major"], need):
        status = "ok"
    elif best:
        status = "mismatch"
    elif lst:
        status = "mismatch"
    else:
        status = "missing"

    return {
        "status": status,
        "need": need,
        "needText": "Java %d" % need,
        "current": current,
        "best": best,
        "javas": [dict(j, compatible=is_compatible(j["major"], need)) for j in lst],
        "hasCompatible": bool(best),
        "mcVersion": inst.get("mcVersion"),
        "instanceName": inst.get("name"),
        "message": {
            "ok": "Java 环境正常",
            "mismatch": "需要 %s，当前是 %s" % (
                "Java %d" % need,
                "Java %d" % current["major"] if current else "未检测到 Java"),
            "missing": "本机没有检测到任何 Java，需要先安装 Java %d" % need,
        }[status],
    }



# ------------------ 下载 Mojang 官方 JRE ------------------

def available_components():
    """返回可下载的运行时列表 [{component, major, version, url}]，同一大版本只保留最新一个"""
    plat = _platform_key()
    data = net.http_get_json(RUNTIME_MANIFEST, timeout=20)
    out = {}
    for comp, arr in (data.get(plat) or {}).items():
        if not arr:
            continue
        if not (comp.startswith("java-runtime") or comp == "jre-legacy"):
            continue  # 过滤 minecraft-java-exe 等非运行时组件
        if comp.endswith("-snapshot"):
            continue  # 跳过快照运行时
        m = arr[-1]
        url = (m.get("manifest") or {}).get("url")
        ver = (m.get("version") or {}).get("name", "")
        if not url:
            continue
        major = _major_of_version(ver, comp)
        if not major:
            continue
        cur = out.get(major)
        if cur and _ver_key(cur["version"]) >= _ver_key(ver):
            continue
        out[major] = {"component": comp, "major": major, "version": ver, "url": url}
    res = sorted(out.values(), key=lambda x: x["major"])
    return res


def _ver_key(v):
    return [int(p) if p.isdigit() else 0 for p in re.split(r"[._\-+]", str(v))]


def download_runtime(major, task=None):
    """下载并解压指定大版本的 Mojang JRE，返回 java.exe 路径"""
    comps = available_components()
    cand = [c for c in comps if c["major"] == int(major)]
    if not cand:
        raise RuntimeError("官方没有提供 Java %s 的运行时，请手动安装" % major)
    comp = cand[-1]
    dest_root = os.path.join(JAVA_DIR, comp["component"])
    java_exe = os.path.join(dest_root, "bin", "java.exe" if IS_WIN else "java")
    if os.path.isfile(java_exe):
        if task:
            task.log("已存在 Java %s 运行时" % major)
            task.progress(100, "完成")
        return java_exe

    if task:
        task.log("获取 Java %s 运行时清单 (%s)..." % (major, comp["version"]))
        task.progress(3, "获取清单")
    man = net.http_get_json(comp["url"], timeout=30)
    files = man.get("files") or {}
    items = []
    for rel, info in files.items():
        if info.get("type") != "file":
            continue
        raw = (info.get("downloads") or {}).get("raw") or {}
        if not raw.get("url"):
            continue
        dest = os.path.join(dest_root, rel.replace("/", os.sep))
        items.append({"url": raw["url"], "dest": dest, "sha1": raw.get("sha1"),
                      "size": raw.get("size"), "name": rel, "executable": info.get("executable")})
    if task:
        task.log("共 %d 个文件需要下载" % len(items))
    src = "mirror" if (task and getattr(task, "download_source", None) == "mirror") else "auto"
    done = [0]
    total = sum(i.get("size") or 0 for i in items) or 1

    def prog(d, t):
        done[0] += d
        if task:
            task.progress(min(97, done[0] * 94.0 / total + 3), "下载 Java 运行时 %d%%" % int(done[0] * 100 / total))

    errs = net.download_parallel(items, workers=12, progress=prog, use_mirror=src)
    if errs and len(errs) > len(items) // 3:
        raise RuntimeError("Java 运行时下载失败：%s" % errs[0][1])
    if IS_WIN:
        try:
            os.chmod(java_exe, 0o755)
        except Exception:
            pass
    if not os.path.isfile(java_exe):
        raise RuntimeError("Java 运行时解压异常，未找到 java.exe")
    # 写入 release 标记，便于识别
    write_json(os.path.join(dest_root, ".ysxm.json"),
               {"major": major, "component": comp["component"], "version": comp["version"]})
    if task:
        task.progress(100, "Java %s 安装完成" % major)
    refresh()
    return java_exe


def ensure_java(mc_version, meta, inst, task=None):
    """确保实例可用的 Java，必要时自动下载"""
    path, info = pick_for_instance(inst, meta)
    need = required_major(mc_version, meta)
    if path and info and info["major"] >= (need if need >= 16 else 8):
        # Java 8 的版本用更高版本通常也能跑，但 Forge 老版本不行
        if need == 8 and info["major"] > 8 and inst.get("loader") in ("forge", "neoforge"):
            pass
        else:
            return path, info
    if task:
        task.log("未找到合适的 Java %s，正在自动下载..." % need)
    exe = download_runtime(need, task)
    return exe, probe_java(exe)
