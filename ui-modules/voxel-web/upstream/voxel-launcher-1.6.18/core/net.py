# -*- coding: utf-8 -*-
"""网络层：多源下载、断点续传、并发、镜像切换"""
import os
import ssl
import json
import time
import shutil
import threading
import urllib.request
import urllib.error
import urllib.parse
import http.client
from concurrent.futures import ThreadPoolExecutor, as_completed, wait

from .util import ensure_dir, sha1_file, human_size

UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) YunShenXiYueMing/1.0"

_ssl_ctx = ssl.create_default_context()
_ssl_ctx.check_hostname = False
_ssl_ctx.verify_mode = ssl.CERT_NONE

_print_lock = threading.Lock()


def _check_url(url):
    """只允许 http(s)。urllib 默认还能打开 file:// / ftp://，
    而下载 URL 可能来自第三方 API 响应或请求参数 —— 不限制的话，
    一个 file:// 地址就能把本机任意文件复制成「模组」放进实例目录。"""
    if not isinstance(url, str) or not url.strip():
        raise ValueError("下载地址不能为空")
    scheme = urllib.parse.urlsplit(url.strip()).scheme.lower()
    if scheme not in ("http", "https"):
        raise ValueError("不支持的下载地址协议：%s" % (scheme or "空"))
    return url

# 主机健康度：失败多的源自动靠后（自适应镜像/官方切换）
_health = {}
_health_lock = threading.Lock()

# 主机实测速度（字节/秒，滑动平均）：快的源自动排前面
_speed = {}


class Cancelled(Exception):
    """用户取消任务"""
    pass


def _mark_speed(url, nbytes, seconds):
    if not nbytes or not seconds or seconds <= 0:
        return
    try:
        host = urllib.parse.urlsplit(url).netloc
    except Exception:
        return
    bps = nbytes / seconds
    with _health_lock:
        old = _speed.get(host)
        _speed[host] = bps if old is None else old * 0.6 + bps * 0.4


def _speed_of(url):
    try:
        host = urllib.parse.urlsplit(url).netloc
    except Exception:
        return 0.0
    return _speed.get(host, 0.0)


def _mark(url, ok):
    try:
        host = urllib.parse.urlsplit(url).netloc
    except Exception:
        return
    with _health_lock:
        f, o = _health.get(host, (0, 0))
        _health[host] = (max(0, f - 1), o + 1) if ok else (f + 1, o)


def _ordered(candidates):
    """先按失败次数、再按实测速度排序；都没数据时保持原顺序"""
    def key(u):
        try:
            host = urllib.parse.urlsplit(u).netloc
        except Exception:
            return (0, 0.0)
        f, o = _health.get(host, (0, 0))
        return (f, -_speed.get(host, 0.0))
    return sorted(candidates, key=key)


def source_report():
    """给界面/日志用的源状态"""
    with _health_lock:
        hosts = set(_health) | set(_speed)
        return [{"host": h, "fail": _health.get(h, (0, 0))[0],
                 "ok": _health.get(h, (0, 0))[1],
                 "speed": round(_speed.get(h, 0.0) / 1024.0, 1)} for h in sorted(hosts)]


class NetError(Exception):
    pass


def is_network_error(e):
    """判断异常是不是"没网/连不上"，用于给用户更准确的中文提示"""
    if isinstance(e, Cancelled):
        return False
    if isinstance(e, NetError):
        return True
    if isinstance(e, (urllib.error.URLError, TimeoutError, ConnectionError, OSError)):
        txt = str(e).lower()
        if any(k in txt for k in ("timed out", "getaddrinfo", "connection", "network",
                                  "unreachable", "refused", "reset", "name or service",
                                  "temporary failure", "ssl", "certificate")):
            return True
    txt = str(e).lower()
    return any(k in txt for k in ("urlopen error", "max retries", "no address", "getaddrinfo"))


def _sources_map():
    """官方地址 -> BMCLAPI 镜像地址"""
    return [
        ("https://launchermeta.mojang.com", "https://bmclapi2.bangbang93.com"),
        ("https://piston-meta.mojang.com", "https://bmclapi2.bangbang93.com"),
        ("https://piston-data.mojang.com", "https://bmclapi2.bangbang93.com"),
        ("https://libraries.minecraft.net", "https://bmclapi2.bangbang93.com/maven"),
        ("https://resources.download.minecraft.net", "https://bmclapi2.bangbang93.com/assets"),
        ("https://maven.minecraftforge.net", "https://bmclapi2.bangbang93.com/maven"),
        ("https://maven.neoforged.net/releases", "https://bmclapi2.bangbang93.com/maven"),
        ("https://maven.fabricmc.net", "https://bmclapi2.bangbang93.com/maven"),
        ("https://meta.fabricmc.net", "https://bmclapi2.bangbang93.com/fabric-meta"),
        ("https://files.minecraftforge.net", "https://bmclapi2.bangbang93.com/forge/download"),
        # Modrinth：官方 CDN 单连接在国内只有约 60 KB/s，但支持多连接。
        # mcimirror 能代理同一路径，实测 8 连接 620 KB/s（官方 488 KB/s），略快。
        # _ordered() 会按实测速度自动选先试哪个，sha1 校验保证下错就回退。
        ("https://cdn.modrinth.com", "https://mod.mcimirror.top"),
        # CurseForge 文件 CDN -> mcimirror 国内镜像（实测单连接 2.0 -> 2.7 MB/s）
        ("https://media.forgecdn.net", "https://mod.mcimirror.top"),
        ("https://edge.forgecdn.net", "https://mod.mcimirror.top"),
        ("https://mediafilez.forgecdn.net", "https://mod.mcimirror.top"),
    ]


def mirror_of(url):
    for official, mirror in _sources_map():
        if url.startswith(official):
            return mirror + url[len(official):]
    return None


def _request(url, method="GET", data=None, headers=None, timeout=30, follow=True):
    _check_url(url)
    h = {
        "User-Agent": UA,
        "Accept": "*/*",
    }
    if headers:
        h.update(headers)
    req = urllib.request.Request(url, data=data, headers=h, method=method)
    return urllib.request.urlopen(req, timeout=timeout, context=_ssl_ctx)


def http_get(url, timeout=30, retries=3, headers=None, use_mirror="auto", raw=False):
    """GET 文本/JSON。use_mirror: auto|official|mirror
    auto = 国内镜像优先、官方兜底（对国内网络更快）"""
    candidates = [url]
    m = mirror_of(url)
    if use_mirror == "mirror":
        candidates = [m, url] if m else [url]
    elif use_mirror == "auto" and m:
        candidates = [url, m]

    candidates = _ordered(candidates)
    last = None
    for attempt in range(retries + 1):
        for u in candidates:
            try:
                with _request(u, timeout=timeout, headers=headers) as r:
                    body = r.read()
                    _mark(u, True)
                    if raw:
                        return body
                    return body.decode("utf-8", "replace")
            except Exception as e:
                _mark(u, False)
                last = e
                continue
        if attempt < retries:
            time.sleep(0.8 * (attempt + 1))
    raise NetError("请求失败: %s (%s)" % (url, last))


def http_get_json(url, timeout=30, retries=3, use_mirror="auto", headers=None):
    txt = http_get(url, timeout=timeout, retries=retries, headers=headers, use_mirror=use_mirror)
    try:
        return json.loads(txt)
    except Exception as e:
        raise NetError("解析 JSON 失败: %s (%s)" % (url, e))


def http_post_json(url, payload, timeout=30, headers=None, use_mirror="official"):
    _check_url(url)
    data = json.dumps(payload).encode("utf-8")
    h = {"Content-Type": "application/json", "Accept": "application/json"}
    if headers:
        h.update(headers)
    body = http_get(url, timeout=timeout, headers=h, use_mirror=use_mirror, raw=True) if False else None
    last = None
    for attempt in range(3):
        try:
            req = urllib.request.Request(url, data=data, headers={**h, "User-Agent": UA}, method="POST")
            with urllib.request.urlopen(req, timeout=timeout, context=_ssl_ctx) as r:
                return json.loads(r.read().decode("utf-8", "replace"))
        except urllib.error.HTTPError as e:
            try:
                detail = e.read().decode("utf-8", "replace")
            except Exception:
                detail = ""
            last = "%s %s" % (e.code, detail[:400])
            if e.code in (400, 401, 403):
                break
        except Exception as e:
            last = str(e)
        time.sleep(0.6)
    raise NetError("POST 失败: %s (%s)" % (url, last))


def http_post_form(url, fields, timeout=30, headers=None):
    _check_url(url)
    data = urllib.parse.urlencode(fields).encode("utf-8")
    h = {"Content-Type": "application/x-www-form-urlencoded", "Accept": "application/json",
         "User-Agent": UA}
    if headers:
        h.update(headers)
    last = None
    for attempt in range(3):
        try:
            req = urllib.request.Request(url, data=data, headers=h, method="POST")
            with urllib.request.urlopen(req, timeout=timeout, context=_ssl_ctx) as r:
                return json.loads(r.read().decode("utf-8", "replace"))
        except urllib.error.HTTPError as e:
            body = ""
            try:
                body = e.read().decode("utf-8", "replace")
            except Exception:
                pass
            try:
                j = json.loads(body)
            except Exception:
                j = {"error": "http_%d" % e.code, "error_description": body[:400]}
            j["_status"] = e.code
            return j
        except Exception as e:
            last = str(e)
            time.sleep(0.8)
    raise NetError("表单请求失败: %s (%s)" % (url, last))


def url_exists(url, timeout=12):
    try:
        req = urllib.request.Request(url, method="HEAD", headers={"User-Agent": UA})
        with urllib.request.urlopen(req, timeout=timeout, context=_ssl_ctx) as r:
            return r.status < 400
    except Exception:
        return False


def download(url, dest, sha1=None, size=None, progress=None, use_mirror="auto",
             retries=3, timeout=45, chunk_cb=None, cancel=None):
    """下载单文件（支持断点续传/校验/镜像回退/大文件分块）
    progress(delta_bytes, total_bytes|None)
    返回本地路径
    """
    _check_url(url)
    ensure_dir(os.path.dirname(dest))

    # 已有且校验通过 -> 跳过
    if os.path.isfile(dest) and os.path.getsize(dest) > 0:
        if sha1:
            if sha1_file(dest) == sha1:
                return dest
        elif size and os.path.getsize(dest) == size:
            return dest

    candidates = [url]
    m = mirror_of(url)
    if use_mirror == "mirror":
        candidates = [m, url] if m else [url]
    elif use_mirror == "auto" and m:
        candidates = [url, m]

    candidates = _ordered(candidates)
    last_err = None
    for attempt in range(retries):
        for u in candidates:
            _check_url(u)          # 镜像候选同样要过协议白名单
            if cancel is not None and cancel.is_set():
                raise Cancelled()
            try:
                # 大文件且没有断点残留时，用多连接分段下载
                got = None
                nparts = supports_chunk(u)
                if (size and size >= CHUNK_MIN_SIZE and nparts >= 2
                        and not os.path.isfile(dest + ".part")):
                    try:
                        got = _download_chunked(u, dest, size, progress, timeout=timeout,
                                                parts=nparts, cancel=cancel)
                    except Cancelled:
                        raise
                    except Exception:
                        got = None      # 不支持分段 -> 回退普通下载
                if got is None:
                    got = _download_one(u, dest, progress, timeout, chunk_cb, cancel=cancel)
                if size and got != size:
                    _mark(u, False)
                    last_err = "文件大小不符(%s/%s)" % (got, size)
                    try:
                        os.remove(dest)
                    except Exception:
                        pass
                    continue
                if sha1 and sha1_file(dest) != sha1:
                    _mark(u, False)
                    last_err = "校验失败(sha1)"
                    try:
                        os.remove(dest)
                    except Exception:
                        pass
                    continue
                _mark(u, True)
                return dest
            except Cancelled:
                raise
            except Exception as e:
                _mark(u, False)
                last_err = e
                continue
        time.sleep(0.5 * (attempt + 1))
    raise NetError("下载失败 %s -> %s (%s)" % (url, dest, last_err))


def _safe_replace(src, dst, tries=6):
    """Windows 上杀毒/索引偶尔会短暂占用文件，替换失败时重试"""
    last = None
    for i in range(tries):
        try:
            if os.path.isfile(dst):
                os.remove(dst)
            os.replace(src, dst)
            return True
        except OSError as e:
            last = e
            time.sleep(0.25 * (i + 1))
    if last:
        raise last
    return False


# ---------------- 连接复用（keep-alive） ----------------
# 上千个小文件时，每次新建 HTTPS 连接都要重新握手，开销比传输本身还大。
# 这里按「线程 + 主机」缓存连接，由线程池复用，可省掉绝大部分握手。
_pool = {}
_pool_lock = threading.Lock()


class _PooledConn:
    def __init__(self, host, timeout):
        self.host = host
        self.conn = http.client.HTTPSConnection(host, timeout=timeout, context=_ssl_ctx)
        self.conn.connect()

    def fetch(self, path, headers):
        c = self.conn
        c.putrequest("GET", path, skip_accept_encoding=True)
        for k, v in headers.items():
            c.putheader(k, v)
        c.putheader("Accept-Encoding", "identity")
        c.endheaders()
        return c.getresponse()

    def close(self):
        try:
            self.conn.close()
        except Exception:
            pass


def _pool_get(url, timeout):
    host = urllib.parse.urlsplit(url).netloc
    key = (threading.get_ident(), host)
    conn = _pool.get(key)
    if conn is None:
        conn = _PooledConn(host, timeout)
        with _pool_lock:
            if len(_pool) > 300:        # 兜底，正常不会到
                for k, c in list(_pool.items()):
                    c.close()
                _pool.clear()
            _pool[key] = conn
    return key, conn


def _pool_drop(key):
    with _pool_lock:
        conn = _pool.pop(key, None)
    if conn:
        conn.close()


def _pool_cleanup():
    """线程池结束时，把已死线程占着的连接关掉，避免句柄泄漏"""
    alive = {t.ident for t in threading.enumerate()}
    dead = []
    with _pool_lock:
        for k in list(_pool.keys()):
            if k[0] not in alive:
                dead.append(_pool.pop(k))
    for c in dead:
        c.close()


def _download_one_urllib(url, dest, progress, timeout, chunk_cb=None, cancel=None):
    _check_url(url)
    tmp = dest + ".part"
    start = 0
    if os.path.isfile(tmp):
        start = os.path.getsize(tmp)
    headers = {"User-Agent": UA}
    if start > 0:
        headers["Range"] = "bytes=%d-" % start
    req = urllib.request.Request(url, headers=headers)
    try:
        resp = urllib.request.urlopen(req, timeout=timeout, context=_ssl_ctx)
    except urllib.error.HTTPError as e:
        # 416：请求的起点已到/超过文件末尾 —— 说明 .part 其实已经下载完整
        if e.code == 416 and start > 0:
            _safe_replace(tmp, dest)
            return os.path.getsize(dest)
        raise
    t0 = time.time()
    got = 0
    with resp as r:
        code = getattr(r, "status", 200)
        total = None
        try:
            total = int(r.headers.get("Content-Length", 0)) + (start if code == 206 else 0)
        except Exception:
            total = None
        mode = "ab" if (code == 206 and start > 0) else "wb"
        if mode == "wb":
            start = 0
        done = start
        with open(tmp, mode) as f:
            while True:
                if cancel is not None and cancel.is_set():
                    raise Cancelled()
                chunk = r.read(256 * 1024)
                if not chunk:
                    break
                f.write(chunk)
                done += len(chunk)
                got += len(chunk)
                if progress:
                    progress(len(chunk), total)
                if chunk_cb:
                    chunk_cb(done, total)
    _mark_speed(url, got, time.time() - t0)
    size_got = os.path.getsize(tmp)
    _safe_replace(tmp, dest)
    return size_got


def _download_one(url, dest, progress, timeout, chunk_cb=None, cancel=None, redirects=0):
    """复用连接的下载。连接失效时自动重建重试；建连失败则退回 urllib"""
    _check_url(url)
    tmp = dest + ".part"
    start = 0
    if os.path.isfile(tmp):
        start = os.path.getsize(tmp)

    sp = urllib.parse.urlsplit(url)
    path = sp.path + (("?" + sp.query) if sp.query else "")
    # Host 由 http.client 自动补，重复添加会导致 HTTP 400
    headers = {"User-Agent": UA}
    if start > 0:
        headers["Range"] = "bytes=%d-" % start

    t0 = time.time()
    got = 0
    for attempt in (0, 1):
        key, conn = None, None
        try:
            key, conn = _pool_get(url, timeout)
        except Exception:
            # 建连本身失败（代理、DNS、证书等）—— 交给原来的 urllib 实现再试一次
            return _download_one_urllib(url, dest, progress, timeout, chunk_cb, cancel)
        try:
            resp = conn.fetch(path, headers)
        except Exception:
            _pool_drop(key)
            if attempt == 0:
                continue            # 复用到的连接可能已被服务器关掉，重建一次
            return _download_one_urllib(url, dest, progress, timeout, chunk_cb, cancel)

        code = resp.status
        # BMCLAPI 等镜像会用 302 跳到实际文件地址，必须跟随（http.client 不会自动跳）
        if code in (301, 302, 303, 307, 308):
            loc = resp.getheader("Location")
            try:
                resp.read()
            except Exception:
                pass
            if loc and redirects < 4:
                t_red = time.time()
                size = _download_one(urllib.parse.urljoin(url, loc), dest, progress, timeout,
                                     chunk_cb, cancel, redirects + 1)
                # 用「含跳转的总耗时」给原始地址记速，否则镜像会被误判成 0 速度
                _mark_speed(url, size, time.time() - t_red)
                return size
            _pool_drop(key)
            raise NetError("重定向地址无效(%s)" % code)
        if code == 416 and start > 0:
            try:
                resp.read()
            except Exception:
                pass
            _safe_replace(tmp, dest)
            return os.path.getsize(dest)
        if code not in (200, 206):
            _pool_drop(key)         # 复用的连接状态不明，直接弃用
            raise NetError("HTTP %d" % code)

        total = None
        try:
            total = int(resp.getheader("Content-Length") or 0) + (start if code == 206 else 0)
        except Exception:
            total = None
        mode = "ab" if (code == 206 and start > 0) else "wb"
        if mode == "wb":
            start = 0
        done = start
        try:
            with open(tmp, mode) as f:
                while True:
                    if cancel is not None and cancel.is_set():
                        raise Cancelled()
                    chunk = resp.read(256 * 1024)
                    if not chunk:
                        break
                    f.write(chunk)
                    done += len(chunk)
                    got += len(chunk)
                    if progress:
                        progress(len(chunk), total)
                    if chunk_cb:
                        chunk_cb(done, total)
        except Cancelled:
            _pool_drop(key)         # 没读完，连接不能复用
            raise
        except Exception:
            _pool_drop(key)
            if attempt == 0:
                continue
            raise
        _mark_speed(url, got, time.time() - t0)
        size_got = os.path.getsize(tmp)
        _safe_replace(tmp, dest)
        return size_got
    raise NetError("下载失败 %s" % url)


# ---------------- 多连接分段下载 ----------------
# 实测（2026-10-25，sodium 1.8MB 直连）：
#   Modrinth CDN  1 连接 59 KB/s → 4 连接 242 KB/s → 8 连接 637 KB/s（10.8 倍）
#   BMCLAPI 镜像  多连接反而更慢（0.98 → 0.36 MB/s）
# 所以「能不能多连接」必须按主机分别决定，不能一刀切。
CHUNK_MIN_SIZE = 512 * 1024        # 原来 5MB，导致绝大多数模组（1~2MB）永远够不着
CHUNK_PARTS = 4

# 主机 -> 建议分片数（0 / 不在表里 = 不走多连接）
_CHUNK_HOSTS = {
    "cdn.modrinth.com": 16,
    "mod.mcimirror.top": 16,
    "media.forgecdn.net": 12,
    "edge.forgecdn.net": 12,
    "mediafilez.forgecdn.net": 12,
    "resources.download.minecraft.net": 4,
    "piston-data.mojang.com": 4,
    "libraries.minecraft.net": 4,
    "piston-meta.mojang.com": 4,
    "launchermeta.mojang.com": 4,
}
# 明确不走多连接的主机（实测会更慢，或被限流）
_NO_CHUNK_HOSTS = {
    "bmclapi2.bangbang93.com",
}

# 全局并发上限：下载整合包时本来就有若干个文件并行，
# 每个再开 8 条连接就是几十条，容易把带宽和对方限流一起打满。
_CHUNK_MAX_CONN = 48
_chunk_sem = threading.Semaphore(_CHUNK_MAX_CONN)

# 「并发下载数」设置项同时决定两件事：文件级并发、分段连接总数
_CONF = {"workers": 8, "chunk_conn": 24}


def set_concurrency(n):
    """由设置里的「并发下载数」统一驱动并发，别再各处写死"""
    global _chunk_sem
    try:
        n = int(n)
    except Exception:
        n = 24
    n = max(4, min(128, n))
    _CONF["workers"] = max(2, min(24, n // 2))       # 同时下几个文件
    _CONF["chunk_conn"] = max(8, min(96, n))          # 分段连接总数上限
    _chunk_sem = threading.Semaphore(_CONF["chunk_conn"])


def parallel_workers(items_len=None):
    """给 download_parallel 用的 workers，会跟着设置走，也不会超过文件总数"""
    w = _CONF["workers"]
    if items_len:
        w = max(1, min(w, items_len))
    return w


def supports_chunk(url):
    """返回该主机建议的分片数，0 表示不要走多连接"""
    try:
        host = urllib.parse.urlsplit(url).netloc
    except Exception:
        return 0
    if host in _NO_CHUNK_HOSTS:
        return 0
    return int(_CHUNK_HOSTS.get(host) or 0)


def _download_chunked(url, dest, size, progress, timeout=45, parts=CHUNK_PARTS, cancel=None):
    """多线程 Range 分段下载。服务器不支持 Range 时抛异常，由调用方回退普通下载"""
    tmp = dest + ".part"
    parts = max(2, min(16, parts))
    step = size // parts
    ranges = []
    for i in range(parts):
        a = i * step
        b = size - 1 if i == parts - 1 else (a + step - 1)
        ranges.append((a, b, dest + ".part%d" % i))

    got = [0]
    lock = threading.Lock()
    err = []

    def fetch(a, b, path):
        if cancel is not None and cancel.is_set():
            raise Cancelled()
        with _chunk_sem:                      # 全局并发闸门，别把连接数打爆
            req = urllib.request.Request(url, headers={"User-Agent": UA,
                                                       "Range": "bytes=%d-%d" % (a, b)})
            with urllib.request.urlopen(req, timeout=timeout, context=_ssl_ctx) as r:
                if getattr(r, "status", 200) != 206:
                    raise NetError("服务器不支持多连接下载")
                with open(path, "wb") as f:
                    while True:
                        if cancel is not None and cancel.is_set():
                            raise Cancelled()
                        ch = r.read(256 * 1024)
                        if not ch:
                            break
                        f.write(ch)
                        with lock:
                            got[0] += len(ch)
                            if progress:
                                progress(len(ch), size)

    threads = [threading.Thread(target=lambda a=a, b=b, p=p: _fetch_guard(fetch, err, a, b, p))
               for a, b, p in ranges]
    t0 = time.time()
    for t in threads:
        t.start()
    try:
        for t in threads:
            while t.is_alive():
                t.join(0.3)
                if cancel is not None and cancel.is_set():
                    raise Cancelled()
    except Cancelled:
        for _, _, p in ranges:
            try:
                os.remove(p)
            except Exception:
                pass
        raise
    if err:
        for _, _, p in ranges:
            try:
                os.remove(p)
            except Exception:
                pass
        raise err[0]
    if cancel is not None and cancel.is_set():
        for _, _, p in ranges:
            try:
                os.remove(p)
            except Exception:
                pass
        raise Cancelled()

    _mark_speed(url, got[0], time.time() - t0)
    # 合并分段
    try:
        with open(tmp, "wb") as out:
            for _, _, p in ranges:
                with open(p, "rb") as f:
                    shutil.copyfileobj(f, out, 1024 * 1024)
                os.remove(p)
        if os.path.getsize(tmp) != size:
            raise NetError("分段下载大小不符")
        _safe_replace(tmp, dest)
    except Exception:
        try:
            os.remove(tmp)
        except Exception:
            pass
        raise
    return os.path.getsize(dest)


def _fetch_guard(fn, err, a, b, p):
    try:
        fn(a, b, p)
    except Exception as e:
        err.append(e)


def download_parallel(items, workers=8, progress=None, use_mirror="auto", cancel=None,
                      stall_timeout=120):
    """并发下载 [{'url','dest','sha1','size','name'}...]
    progress(delta_bytes, total_bytes) —— 每次回调传「本次新增字节」，便于调用方自行累加
    stall_timeout: 全部任务无任何字节增长超过该秒数则判定停滞，取消剩余任务（避免卡死）
    """
    total = sum((it.get("size") or 0) for it in items) or None
    lock = threading.Lock()
    stats = {"bytes": 0, "ts": time.time(), "errors": []}

    def _p(delta, _t=None):
        if progress:
            with lock:
                stats["bytes"] += delta
                stats["ts"] = time.time()
                progress(delta, total)
        else:
            with lock:
                stats["bytes"] += delta
                stats["ts"] = time.time()

    errors = []

    def _one(it):
        if cancel and cancel.is_set():
            return
        try:
            download(it["url"], it["dest"], sha1=it.get("sha1"), size=it.get("size"),
                     progress=_p, use_mirror=use_mirror, retries=2, timeout=25, cancel=cancel)
        except Cancelled:
            return
        except Exception as e:
            if cancel and cancel.is_set():
                return
            errors.append((it.get("name") or it["url"], str(e)))

    if not items:
        return []

    ex = ThreadPoolExecutor(max_workers=max(1, workers))
    futs = []
    stalled = False
    try:
        for it in items:
            futs.append(ex.submit(_one, it))
        last_bytes = -1
        last_change = time.time()
        while True:
            done, pending = wait(futs, timeout=3)
            with lock:
                cur = stats["bytes"]
            if cur != last_bytes:
                last_bytes = cur
                last_change = time.time()
            if not pending:
                break
            if time.time() - last_change > stall_timeout:
                stalled = True
                for f in pending:
                    f.cancel()
                break
            if cancel and cancel.is_set():
                for f in pending:
                    f.cancel()
                break
    finally:
        ex.shutdown(wait=False)
        _pool_cleanup()
    if stalled:
        errors.append(("下载停滞", "超过 %d 秒没有任何下载进度，已中止剩余任务" % stall_timeout))
    return errors


def quote(s):
    return urllib.parse.quote(str(s), safe="")
