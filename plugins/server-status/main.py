# SPDX-License-Identifier: LGPL-3.0-or-later
# Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
# 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。

"""服务器状态插件：还原原版「服务器列表 / 服务器主页」。

原版把服务器主页开在系统浏览器里（www.mcsky.net）；重制版内核不内置服务器列表，
这里做成插件：本地一个小页面 + 后端真去 ping，收藏列表存在插件自己的数据目录。

页面 ──HTTP──▶ 本插件 ──TCP（Minecraft 协议）──▶ 目标服务器
"""

import json
import os
import sys
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.dirname(HERE))
sys.path.insert(0, HERE)
from plugin_ipc import PluginIPC  # noqa: E402
import ping  # noqa: E402

WEB_DIR = os.path.join(HERE, "web")
MIME = {
    ".html": "text/html; charset=utf-8",
    ".js": "application/javascript; charset=utf-8",
    ".css": "text/css; charset=utf-8",
}

ipc = PluginIPC()
servers_lock = threading.Lock()
# 内存里的一份收藏列表：HTTP 请求路径上不能碰 IPC。
# 早先每个请求都 ipc.read_data，宿主一忙就把整个面板卡住（客户端等到超时）。
servers_cache = []


def load_servers():
    return list(servers_cache)


def reload_servers():
    value = ipc.read_data("servers", []) or []
    if not isinstance(value, list):
        value = []
    global servers_cache
    servers_cache = [str(item) for item in value if str(item).strip()]
    return list(servers_cache)


def save_servers(items):
    # 去重但保序：玩家反复点「加」不该出现两条一样的
    seen = set()
    clean = []
    for item in items:
        text = str(item).strip()
        if text and text not in seen:
            seen.add(text)
            clean.append(text)
    ipc.write_data("servers", clean)
    global servers_cache
    servers_cache = clean
    return clean


def ping_all(targets, timeout=4.0):
    results = []
    for target in targets:
        results.append(ping.ping(target, timeout=timeout))
    return results


class Handler(BaseHTTPRequestHandler):
    # HTTP/1.0：一问一答就关连接。这些小面板没有并发压力，
    # 换成 keep-alive 后偶尔会出现「客户端等响应、服务端等下一个请求」的挂起。
    protocol_version = "HTTP/1.0"

    def log_message(self, fmt, *args):     # 不刷宿主日志
        pass

    def _send(self, code, body, content_type):
        self.send_response(code)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def _json(self, payload, code=200):
        self._send(code, json.dumps(payload, ensure_ascii=False).encode("utf-8"),
                   "application/json; charset=utf-8")

    def _body(self):
        try:
            length = int(self.headers.get("Content-Length") or 0)
        except ValueError:
            return {}
        if length <= 0 or length > 64 * 1024:
            return {}
        try:
            return json.loads(self.rfile.read(length).decode("utf-8") or "{}")
        except Exception:
            return {}

    def do_GET(self):
        parsed = urlparse(self.path)
        query = {k: v[0] for k, v in parse_qs(parsed.query).items()}
        try:
            if parsed.path == "/api/list":
                return self._json({"servers": load_servers()})
            if parsed.path == "/api/ping":
                targets = [query["host"]] if query.get("host") else load_servers()
                box = {}
                worker = threading.Thread(target=lambda: box.update(
                    results=ping_all(targets, timeout=4.0)), daemon=True)
                worker.start()
                worker.join(timeout=6.0 * max(1, len(targets)))
                if worker.is_alive():
                    return self._json({"error": "查询超时，稍后再试"}, 504)
                return self._json({"results": box.get("results", [])})
            if parsed.path == "/api/shutdown":
                threading.Thread(target=self.server.shutdown, daemon=True).start()
                return self._json({"ok": True})
            return self._static(parsed.path)
        except Exception as exc:                       # noqa: BLE001
            return self._json({"error": "%s: %s" % (type(exc).__name__, exc)}, 500)

    def do_POST(self):
        parsed = urlparse(self.path)
        payload = self._body()
        try:
            if parsed.path == "/api/add":
                target = str(payload.get("host") or "").strip()
                if not target:
                    return self._json({"error": "地址不能为空"}, 400)
                ping.split_host(target)                # 格式不对就在这里失败
                return self._json({"servers": save_servers(load_servers() + [target])})
            if parsed.path == "/api/remove":
                target = str(payload.get("host") or "").strip()
                return self._json({"servers": save_servers(
                    [item for item in load_servers() if item != target])})
            return self._json({"error": "unknown endpoint"}, 404)
        except Exception as exc:                       # noqa: BLE001
            return self._json({"error": str(exc)}, 400)

    def _static(self, path):
        name = "index.html" if path in ("/", "") else path.lstrip("/")
        full = os.path.normpath(os.path.join(WEB_DIR, name))
        if not full.startswith(WEB_DIR) or not os.path.isfile(full):
            full = os.path.join(WEB_DIR, "index.html")
        with open(full, "rb") as handle:
            self._send(200, handle.read(),
                       MIME.get(os.path.splitext(full)[1].lower(), "application/octet-stream"))


def main():
    ipc.on_initialize = lambda params: ipc.log(
        "服务器状态插件就绪（核心 API %s）" % params.get("coreApi"))
    ipc.start()
    ipc.wait_initialized()

    # 先把服务起起来、把地址打到日志，再去读收藏列表。
    # 反过来的话，宿主一忙（IPC 慢）页面就会一直不可用，测试里也表现为「地址迟迟不出现」。
    server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    url = "http://127.0.0.1:%d/" % server.server_address[1]
    threading.Thread(target=server.serve_forever, daemon=True).start()
    ipc.log("服务器状态页：%s" % url)

    def load_in_background():
        with servers_lock:
            try:
                reload_servers()
                ipc.log("已有 %d 个收藏服务器" % len(servers_cache))
            except Exception as exc:            # noqa: BLE001
                ipc.log("读取收藏列表失败：%s" % exc)

    threading.Thread(target=load_in_background, daemon=True).start()
    try:
        if not ipc.call("plugin.ui.open", {"url": url, "title": "服务器状态"}).get("opened"):
            ipc.log("没能自动打开，请手动访问 %s" % url)
    except Exception as exc:                            # noqa: BLE001
        ipc.log("打开面板失败（%s），请手动访问 %s" % (exc, url))

    while ipc.running:
        if ipc._ready.wait(0.5):
            break


if __name__ == "__main__":
    main()
