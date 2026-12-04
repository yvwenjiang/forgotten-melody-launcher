# -*- coding: utf-8 -*-
"""存档（saves/）列表：读 level.dat 里的世界名、版本、模式

level.dat 是 gzip 压缩的 NBT，这里只实现够用的一小部分 NBT 解析，
不引第三方库；解析失败就退回文件夹名，绝不让列表挂掉。
"""
import gzip
import os
import struct
import threading
import time

from .util import human_size

GAMEMODE_CN = {0: "生存", 1: "创造", 2: "冒险", 3: "旁观"}

# level.dat 解析和世界体积统计都要遍历磁盘；缓存一下，别每次刷新首页都重算。
# 世界目录的 mtime 在区块增长时不一定变，所以体积再加 60 秒 TTL 兜底。
_level_cache = {}
_size_cache = {}
_cache_lock = threading.Lock()
_SIZE_TTL = 60


class _Reader(object):
    """极简 NBT 读取器（大端）"""

    def __init__(self, buf):
        self.b = buf
        self.i = 0

    def take(self, n):
        v = self.b[self.i:self.i + n]
        if len(v) < n:
            raise ValueError("NBT 数据不完整")
        self.i += n
        return v

    def num(self, fmt):
        return struct.unpack(fmt, self.take(struct.calcsize(fmt)))[0]

    def string(self):
        n = self.num(">H")
        raw = self.take(n)
        try:
            return raw.decode("utf-8")
        except Exception:
            return raw.decode("utf-8", "replace")

    def payload(self, t):
        if t == 1:
            return self.num(">b")
        if t == 2:
            return self.num(">h")
        if t == 3:
            return self.num(">i")
        if t == 4:
            return self.num(">q")
        if t == 5:
            return self.num(">f")
        if t == 6:
            return self.num(">d")
        if t == 7:                      # byte array
            n = self.num(">i")
            return self.take(max(0, n))
        if t == 8:
            return self.string()
        if t == 9:                      # list
            et = self.num(">B")
            n = self.num(">i")
            return [self.payload(et) for _ in range(max(0, min(n, 100000)))]
        if t == 10:                     # compound
            d = {}
            while True:
                tt = self.num(">B")
                if tt == 0:
                    break
                name = self.string()
                d[name] = self.payload(tt)
            return d
        if t == 11:                     # int array
            n = self.num(">i")
            return list(struct.unpack(">%di" % n, self.take(4 * n))) if n > 0 else []
        if t == 12:                     # long array
            n = self.num(">i")
            return list(struct.unpack(">%dq" % n, self.take(8 * n))) if n > 0 else []
        raise ValueError("未知 NBT 类型 %s" % t)


def read_level_dat(path):
    """读 level.dat，返回 {levelName, version, gameMode, hardcore, lastPlayed}"""
    key = None
    try:
        st = os.stat(path)
        key = (os.path.normcase(os.path.abspath(path)), int(st.st_mtime_ns), st.st_size)
        with _cache_lock:
            hit = _level_cache.get(key)
        if hit is not None:
            return dict(hit)
    except Exception:
        key = None
    try:
        with gzip.open(path, "rb") as f:
            raw = f.read(8 * 1024 * 1024)
    except Exception:
        return {}
    try:
        r = _Reader(raw)
        t = r.num(">B")
        if t != 10:
            return {}
        r.string()                      # 根节点名字，一般叫空串
        root = r.payload(10)
        if not isinstance(root, dict):
            return {}
        # 标准结构是 { "": { Data: { ... } } }，但也兼容直接摊平的写法
        data = root.get("Data") if isinstance(root.get("Data"), dict) else root
    except Exception:
        return {}
    ver = data.get("Version") or {}
    gt = data.get("GameType")
    if gt is None:
        gt = (data.get("Player") or {}).get("GameType")
    out = {
        "levelName": (data.get("LevelName") or "").strip(),
        "version": (ver.get("Name") or "").strip() if isinstance(ver, dict) else "",
        "gameMode": GAMEMODE_CN.get(gt, "") if isinstance(gt, int) else "",
        "hardcore": bool(data.get("hardcore")),
        # 新版是毫秒时间戳，老版是游戏内 tick，判断一下量级
        "lastPlayed": data.get("LastPlayed") or 0,
    }
    if key:
        with _cache_lock:
            if len(_level_cache) > 400:
                _level_cache.clear()
            _level_cache[key] = dict(out)
    return out


def _dir_size(path, max_files=60000):
    """算目录大小；文件太多就提前收手，返回 (字节, 是否估算)"""
    st = None
    key = os.path.normcase(os.path.abspath(path))
    now = time.time()
    try:
        st = os.stat(path)
        with _cache_lock:
            hit = _size_cache.get(key)
        if hit and hit[0] == int(st.st_mtime) and now - hit[1] < _SIZE_TTL:
            return hit[2], hit[3]
    except Exception:
        key = None
    total = 0
    n = 0
    try:
        for root, _dirs, files in os.walk(path):
            for f in files:
                try:
                    total += os.path.getsize(os.path.join(root, f))
                except Exception:
                    pass
                n += 1
                if n >= max_files:
                    return total, True
    except Exception:
        pass
    if st is not None and key:
        with _cache_lock:
            if len(_size_cache) > 300:
                _size_cache.clear()
            _size_cache[key] = (int(st.st_mtime), time.time(), total, False)
    return total, False


def list_saves(dirs, with_size=True, with_meta=True):
    """列存档：saves 下的每个子目录（必须有 level.dat 才算存档）

    with_size=False 跳过体积统计；with_meta=False 连 level.dat 都不读，
    只数「有几个存档」。首页 / 实例卡片不需要世界名和体积，别为了数字去
    碰 300ms 的磁盘（大存档目录在冷启动时读一次 level.dat 很贵）。
    """
    out = []
    seen = set()
    for d in dirs or []:
        if not os.path.isdir(d):
            continue
        try:
            names = os.listdir(d)
        except Exception:
            continue
        for f in names:
            p = os.path.join(d, f)
            if not os.path.isdir(p):
                continue
            low = f.lower()
            if low.startswith(".") or low in ("lost", "lost_and_found"):
                continue
            lv = os.path.join(p, "level.dat")
            if not os.path.isfile(lv):
                continue
            key = low
            if key in seen:
                continue
            seen.add(key)
            info = read_level_dat(lv) if with_meta else {}
            if with_size:
                size, approx = _dir_size(p)
                size_text = ("≈" if approx else "") + human_size(size)
            else:
                size, approx, size_text = 0, False, ""
            try:
                mtime = int(os.path.getmtime(p))
            except Exception:
                mtime = 0
            lp = info.get("lastPlayed") or 0
            if isinstance(lp, int) and lp > 10 ** 12:      # 毫秒
                mtime = int(lp / 1000)
            out.append({
                "name": info.get("levelName") or f,
                "folder": f,
                "path": p,
                "dir": d,
                "size": size,
                "sizeText": size_text,
                "mtime": mtime,
                "enabled": True,
                "kind": "save",
                "isDir": True,
                "mcVersion": info.get("version") or "",
                "gameMode": info.get("gameMode") or "",
                "hardcore": bool(info.get("hardcore")),
            })
    out.sort(key=lambda x: x.get("mtime") or 0, reverse=True)
    return out
