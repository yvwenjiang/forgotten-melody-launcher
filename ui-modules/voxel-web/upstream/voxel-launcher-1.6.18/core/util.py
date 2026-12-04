# -*- coding: utf-8 -*-
"""通用工具函数"""
import os
import re
import sys
import json
import time
import hashlib
import shutil
import platform
import subprocess
import ctypes

FROZEN = bool(getattr(sys, "frozen", False))

def _writable_dir(path):
    try:
        os.makedirs(path, exist_ok=True)
        probe = os.path.join(path, ".write_test")
        with open(probe, "w") as f:
            f.write("1")
        os.remove(probe)
        return True
    except Exception:
        return False


if FROZEN:
    # PyInstaller 打包后：资源在临时解包目录，数据目录在 exe 旁边
    RES_ROOT = getattr(sys, "_MEIPASS", os.path.dirname(os.path.abspath(sys.executable)))
    APP_ROOT = RES_ROOT
    ANCHOR_DIR = os.path.dirname(os.path.abspath(sys.executable))
    _exe_dir = ANCHOR_DIR
    if _writable_dir(_exe_dir):
        BASE_DIR = _exe_dir
    else:
        # exe 放在 Program Files 等只读位置时，数据改存用户目录
        _user_root = os.environ.get("LOCALAPPDATA") or os.path.expanduser("~")
        # 兼容旧品牌：旧版装在只读位置时用的是「云深兮月明启动器」目录，
        # 若该目录已存在（老用户数据在里面），继续沿用它，避免升级后数据「消失」。
        _legacy = os.path.join(_user_root, "云深兮月明启动器")
        _fresh = os.path.join(_user_root, "Voxel")
        BASE_DIR = _legacy if os.path.isdir(_legacy) else _fresh
        os.makedirs(BASE_DIR, exist_ok=True)
else:
    APP_ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))  # app/
    BASE_DIR = os.path.dirname(APP_ROOT)                                    # 启动器根目录
    RES_ROOT = APP_ROOT
    ANCHOR_DIR = BASE_DIR

DATA_PTR_FILE = os.path.join(ANCHOR_DIR, "dataPath.json")

GAME_ROOT = os.path.join(BASE_DIR, ".minecraft")
INSTANCE_ROOT = os.path.join(BASE_DIR, "实例")
LOG_DIR = os.path.join(BASE_DIR, "日志")
CONFIG_FILE = os.path.join(BASE_DIR, "config.json")

IS_WIN = platform.system() == "Windows"


# ---------------- 数据目录（安装位置）可自选 ----------------

def read_data_ptr():
    """读取自定义数据目录指针（程序所在位置的 dataPath.json）"""
    d = read_json(DATA_PTR_FILE, None) or {}
    p = (d.get("dataDir") or "").strip()
    return p or ""


def write_data_ptr(path):
    write_json(DATA_PTR_FILE, {"dataDir": path, "updatedAt": int(time.time())})


def _recompute(path):
    """重新算出四个核心路径"""
    return (path,
            os.path.join(path, ".minecraft"),
            os.path.join(path, "实例"),
            os.path.join(path, "日志"),
            os.path.join(path, "config.json"))


def rebind_paths():
    """把新目录同步到所有已加载模块（含 from-import 进来的旧常量副本）"""
    global BASE_DIR, GAME_ROOT, INSTANCE_ROOT, LOG_DIR, CONFIG_FILE
    BASE_DIR, GAME_ROOT, INSTANCE_ROOT, LOG_DIR, CONFIG_FILE = _recompute(BASE_DIR)
    vals = {"BASE_DIR": BASE_DIR, "GAME_ROOT": GAME_ROOT, "INSTANCE_ROOT": INSTANCE_ROOT,
            "LOG_DIR": LOG_DIR, "CONFIG_FILE": CONFIG_FILE}
    for name, mod in list(sys.modules.items()):
        if not mod:
            continue
        nm = getattr(mod, "__name__", "") or name
        if not (nm == "server" or nm.startswith("core.") or nm == "core" or nm == "__main__"):
            continue
        for k, v in vals.items():
            try:
                if hasattr(mod, k):
                    setattr(mod, k, v)
            except Exception:
                pass
    # 派生常量（各模块自己拼出来的路径）也要跟着换
    try:
        from . import mojang  # noqa
        mojang.VERSIONS_DIR = os.path.join(GAME_ROOT, "versions")
        mojang.LIBRARIES_DIR = os.path.join(GAME_ROOT, "libraries")
        mojang.ASSETS_DIR = os.path.join(GAME_ROOT, "assets")
        mojang.MANIFEST_CACHE = os.path.join(mojang.VERSIONS_DIR, "version_manifest_v2.json")
        mojang._manifest_mem = {"data": None, "ts": 0}
    except Exception:
        pass
    for modname, pairs in (
        ("java", {"JAVA_DIR": os.path.join(BASE_DIR, "java"),
                  "SCAN_CACHE_FILE": os.path.join(BASE_DIR, "cache", "java_scan.json")}),
        ("loader", {"META_CACHE": os.path.join(GAME_ROOT, "cache", "meta")}),
        ("mcmod", {"CACHE_FILE": os.path.join(GAME_ROOT, "cache", "mcmod.json")}),
        ("modpack", {"CACHE": os.path.join(GAME_ROOT, "cache", "packs")}),
        ("news", {"CACHE_FILE": os.path.join(GAME_ROOT, "cache", "news.json"),
                  "ZH_FILE": os.path.join(GAME_ROOT, "cache", "news_zh.json")}),
        ("sources", {"CAT_CACHE_FILE": os.path.join(GAME_ROOT, "cache", "categories.json"),
                     "CAT_ZH_CACHE": os.path.join(GAME_ROOT, "cache", "cat_zh.json")}),
        ("translate", {"ZH2EN_FILE": os.path.join(GAME_ROOT, "cache", "zh2en.json")}),
        ("trans", {"CACHE_FILE": os.path.join(GAME_ROOT, "cache", "translate.json")}),
    ):
        try:
            m = sys.modules.get("core." + modname)
            if not m:
                continue
            for k, v in pairs.items():
                if hasattr(m, k):
                    setattr(m, k, v)
        except Exception:
            pass
    try:
        jm = sys.modules.get("core.java")
        if jm and hasattr(jm, "_cache"):
            jm._cache = {"list": None, "ts": 0}
    except Exception:
        pass
    # 本地模组信息（图标 / 元数据 / 中文名）的路径实时从 GAME_ROOT 取，
    # 这里只需清掉按旧目录读进来的内存缓存
    try:
        mi = sys.modules.get("core.modinfo")
        if mi:
            mi.reset()
    except Exception:
        pass
    return BASE_DIR


def apply_data_dir(path, write_ptr=True, create=True):
    """切换数据目录（游戏 / 实例 / Java / 配置都放在这里）"""
    global BASE_DIR
    path = os.path.abspath((path or "").strip().strip('"'))
    if not path:
        raise ValueError("目录不能为空")
    if create:
        if not _writable_dir(path):
            raise RuntimeError("这个目录没有写入权限：%s" % path)
    BASE_DIR = path
    rebind_paths()
    if write_ptr:
        try:
            write_data_ptr(path)
        except Exception:
            pass
    return {"baseDir": BASE_DIR, "gameRoot": GAME_ROOT, "instanceRoot": INSTANCE_ROOT,
            "logDir": LOG_DIR, "configFile": CONFIG_FILE}


def default_data_dir():
    """给首次运行推荐一个目录：优先剩余空间大的非系统盘"""
    try:
        import shutil as _sh
        cands = []
        for d in ("D:\\", "E:\\", "F:\\"):
            if not os.path.isdir(d):
                continue
            try:
                u = _sh.disk_usage(d)
                cands.append((u.free, d))
            except Exception:
                pass
        cands.sort(reverse=True)
        if cands and cands[0][0] > 20 * 1024 ** 3:
            return os.path.join(cands[0][1], "Voxel")
    except Exception:
        pass
    return os.path.join(os.path.expanduser("~"), "Voxel")


def migrate_data(src_dir, dst_dir, move=True, on_log=None):
    """把旧数据目录里的内容搬到新目录（逐项搬，单项失败不影响整体）"""
    src = os.path.abspath(src_dir)
    dst = os.path.abspath(dst_dir)
    if os.path.normcase(src) == os.path.normcase(dst):
        return {"moved": [], "failed": []}
    ensure_dir(dst)
    moved, failed = [], []
    for name in (".minecraft", "实例", "java", "日志", "config.json"):
        s = os.path.join(src, name)
        if not os.path.exists(s):
            continue
        d = os.path.join(dst, name)
        try:
            if os.path.isdir(s):
                if os.path.isdir(d):
                    # 目标已存在：把里面没的东西搬过去，已有的保留
                    for sub in os.listdir(s):
                        ss, dd = os.path.join(s, sub), os.path.join(d, sub)
                        if os.path.exists(dd):
                            continue
                        shutil.move(ss, dd)
                else:
                    shutil.move(s, d)
            else:
                if os.path.exists(d):
                    os.remove(d)
                shutil.move(s, d)
            moved.append(name)
            if on_log:
                on_log("已迁移 %s" % name)
        except Exception as e:
            failed.append({"name": name, "error": str(e)})
            if on_log:
                on_log("%s 迁移失败：%s" % (name, e))
    return {"moved": moved, "failed": failed}


def ensure_dir(p):
    if p and not os.path.isdir(p):
        os.makedirs(p, exist_ok=True)
    return p


def read_json(path, default=None):
    try:
        with open(path, "r", encoding="utf-8") as f:
            return json.load(f)
    except Exception:
        return default


def write_json(path, data):
    ensure_dir(os.path.dirname(path))
    tmp = path + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, indent=2)
    os.replace(tmp, path)


def sha1_file(path, limit=None):
    h = hashlib.sha1()
    try:
        with open(path, "rb") as f:
            while True:
                chunk = f.read(1024 * 1024)
                if not chunk:
                    break
                h.update(chunk)
    except Exception:
        return None
    return h.hexdigest()


def human_size(n):
    if n is None:
        return "-"
    n = float(n)
    for unit in ["B", "KB", "MB", "GB", "TB"]:
        if n < 1024 or unit == "TB":
            return ("%.1f %s" % (n, unit)) if unit != "B" else ("%d B" % n)
        n /= 1024.0


def total_memory_mb():
    """获取物理内存总量 MB"""
    try:
        if IS_WIN:
            class MEMORYSTATUSEX(ctypes.Structure):
                _fields_ = [
                    ("dwLength", ctypes.c_ulong),
                    ("dwMemoryLoad", ctypes.c_ulong),
                    ("ullTotalPhys", ctypes.c_ulonglong),
                    ("ullAvailPhys", ctypes.c_ulonglong),
                    ("ullTotalPageFile", ctypes.c_ulonglong),
                    ("ullAvailPageFile", ctypes.c_ulonglong),
                    ("ullTotalVirtual", ctypes.c_ulonglong),
                    ("ullAvailVirtual", ctypes.c_ulonglong),
                    ("ullAvailExtendedVirtual", ctypes.c_ulonglong),
                ]
            stat = MEMORYSTATUSEX()
            stat.dwLength = ctypes.sizeof(MEMORYSTATUSEX)
            ctypes.windll.kernel32.GlobalMemoryStatusEx(ctypes.byref(stat))
            return int(stat.ullTotalPhys // (1024 * 1024)), int(stat.ullAvailPhys // (1024 * 1024))
    except Exception:
        pass
    try:
        import psutil  # 可选
        vm = psutil.virtual_memory()
        return int(vm.total // (1024 * 1024)), int(vm.available // (1024 * 1024))
    except Exception:
        return 8192, 4096


def auto_memory(total_mb=None):
    """自动推荐内存分配（MB）"""
    if total_mb is None:
        total_mb, _ = total_memory_mb()
    # 经验值：物理内存的 30%，限制在 2G~12G，按 512M 对齐
    if total_mb <= 4096:
        m = max(1024, int(total_mb * 0.45))
    elif total_mb <= 8192:
        m = int(total_mb * 0.45)
    elif total_mb <= 16384:
        m = int(total_mb * 0.42)
    else:
        m = int(total_mb * 0.3)
    m = max(2048, min(m, 12288))
    return int(m // 512 * 512)


def open_folder(path):
    # 不自动建目录：这个接口的路径来自前端/URL，本地服务无鉴权，
    # ensure_dir(path) 等于允许在任意位置创建目录（越权写）。
    # 目录不存在时直接返回 False，交给调用方提示。
    if not path or not os.path.isdir(path):
        return False
    try:
        if IS_WIN:
            os.startfile(path)  # noqa
        elif sys.platform == "darwin":
            subprocess.Popen(["open", path])
        else:
            subprocess.Popen(["xdg-open", path])
        return True
    except Exception:
        return False


def reveal_file(path):
    """在资源管理器里打开所在目录并选中该文件（explorer /select）。

    只做「定位」：不启动被选中的文件本身。调用方必须先过路径白名单门禁。
    """
    if not path or not os.path.isfile(path):
        return False
    try:
        if IS_WIN:
            # ShellExecuteW 的返回值 >32 表示成功。用 explorer /select,
            # 只打开文件夹并高亮文件，不会执行文件。
            r = ctypes.windll.shell32.ShellExecuteW(
                None, "open", "explorer.exe", '/select,"%s"' % os.path.abspath(path),
                None, 1)
            return int(r) > 32
        return open_folder(os.path.dirname(path))
    except Exception:
        return False


def open_file(path):
    """用系统默认程序打开一个文本类文件（崩溃报告 / 日志）。

    只放行常见文本后缀；exe / bat / lnk 之类绝不允许通过本地服务启动，
    避免「打开日志」被换成执行任意程序。
    """
    if not path or not os.path.isfile(path):
        return False
    ext = os.path.splitext(path)[1].lower()
    if ext not in (".txt", ".log", ".json", ".cfg", ".toml", ".yml", ".yaml",
                   ".properties", ".md", ".csv", ".ini"):
        return False
    try:
        if IS_WIN:
            os.startfile(path)  # noqa
        elif sys.platform == "darwin":
            subprocess.Popen(["open", path])
        else:
            subprocess.Popen(["xdg-open", path])
        return True
    except Exception:
        return False


def msgbox(title, text, error=False):
    """Windows 弹窗（无控制台场景下报错用）"""
    try:
        if IS_WIN:
            ctypes.windll.user32.MessageBoxW(0, text, title, 0x10 if error else 0x40)
    except Exception:
        pass


def _pcl_indie(version_dir):
    """PCL2 的「版本隔离」开关写在 versions/<id>/PCL/Setup.ini 里"""
    ini = os.path.join(version_dir, "PCL", "Setup.ini")
    if not os.path.isfile(ini):
        return False
    try:
        with open(ini, "r", encoding="utf-8", errors="replace") as f:
            txt = f.read(16384)
    except Exception:
        return False
    for key in ("VersionArgumentIndieV2", "VersionArgumentIndie"):
        m = re.search(r"^\s*%s\s*:\s*(\w+)" % key, txt, re.M)
        if m:
            return m.group(1).lower() in ("true", "1", "yes")
    return False


def isolated_game_dir(game_dir, version_id):
    """如果是「版本隔离」布局，返回该版本自己的游戏目录，否则返回空串。

    PCL2 这类启动器隔离时会把 mods / saves / config / 光影全放在
    versions/<版本名>/ 下，启动时 --gameDir 必须指到这里；否则游戏读的是
    .minecraft 根目录，玩家的存档和模组会「凭空消失」。
    """
    if not game_dir or not version_id:
        return ""
    v = os.path.join(game_dir, "versions", version_id)
    if not os.path.isdir(v):
        return ""
    if _pcl_indie(v):
        return v
    # 没有 PCL 配置时看痕迹：游戏在那个目录里跑过就会留 options.txt
    if os.path.isfile(os.path.join(v, "options.txt")) and (
            os.path.isdir(os.path.join(v, "saves")) or os.path.isdir(os.path.join(v, "mods"))):
        return v
    return ""


def effective_game_dir(game_dir, version_id):
    """游戏实际的工作目录（隔离版就用版本目录）"""
    return isolated_game_dir(game_dir, version_id) or game_dir


# ---------------- 启动前设置游戏语言（默认开启，只写一次） ----------------

LANG_STATE_DIR = ".launcher"


def game_lang_code(mc_version):
    """按 MC 版本返回该写进 options.txt 的 lang 值。

    PCL2 官方 issue #7732 记录的大小写坑：老版本语言资源大小写敏感，
    1.1~1.5 写 zh_cn 会 NPE 崩溃、1.6~1.10 会退回英文；1.13+ 反过来。
    1.0 及更早没有语言选项，返回空串表示跳过。
    """
    nums = [int(x) for x in re.findall(r"\d+", str(mc_version or ""))[:3]]
    while len(nums) < 3:
        nums.append(0)
    major, minor = nums[0], nums[1]
    if major != 1:                 # 快照（23w14a 之类）按新版处理
        return "zh_cn"
    if minor == 0:
        return ""
    if minor <= 10:                # 1.1 ~ 1.10 必须大写 CN
        return "zh_CN"
    return "zh_cn"                 # 1.11+ 必须小写


def _lang_state_path(game_dir):
    return os.path.join(game_dir, LANG_STATE_DIR, "lang_state.json")


def _write_lang_line(opts, code, backup_dir):
    """只替换 / 追加 options.txt 的 lang: 行，其余行连换行符一起原样保留。"""
    if os.path.isfile(opts):
        with open(opts, "r", encoding="utf-8", errors="replace", newline="") as f:
            lines = f.readlines()
        # 第一次改动前留一份备份，放在启动器私有目录，不污染游戏目录
        try:
            ensure_dir(backup_dir)
            bak = os.path.join(backup_dir, "options.txt.bak")
            if not os.path.isfile(bak):
                shutil.copy2(opts, bak)
        except Exception:
            pass
    else:
        lines = []
    out, found = [], False
    for ln in lines:
        key = ln.split(":", 1)[0].strip() if ":" in ln else ""
        if key == "lang":
            nl = "\r\n" if ln.endswith("\r\n") else ("\n" if ln.endswith("\n") else "")
            out.append("lang:%s%s" % (code, nl))
            found = True
        else:
            out.append(ln)
    if not found:
        nl = "\r\n" if any(x.endswith("\r\n") for x in lines) else "\n"
        if out and not out[-1].endswith(("\n", "\r")):
            out[-1] += nl
        out.append("lang:%s%s" % (code, nl))
    tmp = opts + ".tmp"
    with open(tmp, "w", encoding="utf-8", newline="") as f:
        f.writelines(out)
    os.replace(tmp, opts)
    return True


def ensure_game_lang(game_dir, mc_version, enabled=True):
    """启动前把游戏语言设为简体中文；默认开启，但每个游戏目录**只写一次**。

    - 成功后在 <gameDir>/.launcher/lang_state.json 记一笔；之后玩家在游戏里
      改成任何语言都不再被覆盖，这是「只写一次」的含义。
    - options.txt 被删掉、或 MC 版本跨过 1.10/1.11 边界（语言码变了）才重写。
    - 任何异常只返回原因，由调用方记日志，绝不阻断启动。
    """
    if not enabled:
        return {"changed": False, "reason": "已在设置中关闭"}
    code = game_lang_code(mc_version)
    if not code:
        return {"changed": False, "reason": "这个 Minecraft 版本没有语言选项（1.0 及更早）"}
    if not game_dir:
        return {"changed": False, "reason": "游戏目录为空"}
    try:
        ensure_dir(game_dir)
        opts = os.path.join(game_dir, "options.txt")
        state_file = _lang_state_path(game_dir)
        state = read_json(state_file, {}) or {}
        if os.path.isfile(opts) and state.get("lang") == code:
            return {"changed": False, "lang": code,
                    "reason": "已应用过一次，保留玩家当前的语言选择"}
        backup_dir = os.path.join(game_dir, LANG_STATE_DIR)
        _write_lang_line(opts, code, backup_dir)
        ensure_dir(backup_dir)
        write_json(state_file, {"lang": code, "mc": str(mc_version or ""),
                                "ts": int(time.time())})
        return {"changed": True, "lang": code, "reason": ""}
    except Exception as e:
        return {"changed": False, "reason": "写入失败：%s" % e}


def now_str():
    return time.strftime("%Y-%m-%d %H:%M:%S")


def safe_name(name, fallback="未命名", maxlen=None):
    bad = '\\/:*?"<>|\r\n\t'
    out = "".join(c for c in (name or "") if c not in bad).strip().strip(".")
    out = out or fallback
    # Windows MAX_PATH：超长文件名会让 open() 直接失败，拖入长名文件时先截断
    if maxlen and len(out) > maxlen:
        base, ext = os.path.splitext(out)
        keep = maxlen - (len(ext) if len(ext) < maxlen // 2 else 0)
        out = base[:keep] + (ext if len(ext) < maxlen // 2 else "")
    return out


def sanitize_path_part(s):
    return safe_name(s, "resource")
