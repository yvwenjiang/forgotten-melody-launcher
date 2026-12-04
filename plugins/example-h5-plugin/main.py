# SPDX-License-Identifier: LGPL-3.0-or-later
# Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
# 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。

"""H5 插件：现代化启动面板（HTML + CSS + JS）。

工作方式：
  浏览器 ──HTTP──▶ 本插件（127.0.0.1 随机端口）──IPC──▶ 启动器核心
                                              ◀──事件──

页面上的「启动 / 搜索模组 / 读实例」都走本插件的 /api/*，
插件再通过 PluginIPC 调宿主的 instance.* / content.* / launch.* 方法。
好处：页面可以随便用现代前端写法，而启动器本身一行代码都不用改。
"""

import json
import os
import sys
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, parse_qs

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from plugin_ipc import PluginIPC  # noqa: E402

WEB_DIR = os.path.join(os.path.dirname(os.path.abspath(__file__)), "web")
MIME = {
    ".html": "text/html; charset=utf-8",
    ".css": "text/css; charset=utf-8",
    ".js": "application/javascript; charset=utf-8",
    ".svg": "image/svg+xml",
    ".png": "image/png",
    ".json": "application/json; charset=utf-8",
}

ipc = PluginIPC()
events = []           # 最近事件（页面轮询 /api/events 拿）
events_lock = threading.Lock()


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):
        pass                      # 别把访问日志刷进宿主日志

    # ------------------------------------------------------------ 工具

    def _send(self, code, body, mime="application/json; charset=utf-8"):
        data = body if isinstance(body, bytes) else body.encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", mime)
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(data)

    def _json(self, payload, code=200):
        self._send(code, json.dumps(payload, ensure_ascii=False))

    def _params(self):
        parsed = urlparse(self.path)
        query = parse_qs(parsed.query)
        return parsed.path, {k: v[0] for k, v in query.items()}

    # ------------------------------------------------------------ 路由

    def do_GET(self):
        path, query = self._params()
        try:
            if path.startswith("/api/"):
                return self._api_get(path, query)
            return self._static(path)
        except Exception as exc:                       # 任何异常都回到页面，不 500
            return self._json({"error": str(exc)}, 500)

    def do_POST(self):
        path, _query = self._params()
        try:
            length = int(self.headers.get("Content-Length") or 0)
            body = json.loads(self.rfile.read(length).decode("utf-8")) if length else {}
        except Exception:
            body = {}
        try:
            if path == "/api/launch":
                return self._json(ipc.call("launch.plan",
                                           {"versionId": body.get("versionId", "")}))
            if path == "/api/install-mod":
                return self._json(ipc.call("content.installMod", {
                    "versionId": body.get("versionId", ""),
                    "source": body.get("source", "modrinth"),
                    "projectId": body.get("projectId"),
                    "fileId": body.get("fileId", ""),
                }))
            return self._json({"error": "unknown endpoint"}, 404)
        except Exception as exc:
            return self._json({"error": str(exc)}, 500)

    def _api_get(self, path, query):
        if path == "/api/info":
            return self._json(ipc.call("core.info") or {})
        if path == "/api/versions":
            return self._json(ipc.call("version.list") or {})
        if path == "/api/instances":
            return self._json(ipc.call("instance.scan",
                                       {"budgetMs": int(query.get("budgetMs", 2000))}) or {})
        if path == "/api/mods":
            version_id = query.get("versionId", "")
            return self._json(ipc.call("instance.get", {"versionId": version_id}) or {})
        if path == "/api/search":
            return self._json(ipc.call("content.searchMods", {
                "query": query.get("q", ""),
                "limit": int(query.get("limit", 12)),
                "loader": query.get("loader", ""),
                "mcVersion": query.get("mcVersion", ""),
            }) or {})
        if path == "/api/events":
            with events_lock:
                pending = events[:]
                del events[:]
            return self._json({"events": pending})
        if path == "/api/shutdown":
            # 页面上的「关闭面板」：只停这个 HTTP 服务，不影响启动器
            threading.Thread(target=self.server.shutdown, daemon=True).start()
            return self._json({"ok": True})
        return self._json({"error": "unknown endpoint"}, 404)

    def _static(self, path):
        name = "index.html" if path in ("/", "") else path.lstrip("/")
        full = os.path.normpath(os.path.join(WEB_DIR, name))
        if not full.startswith(WEB_DIR) or not os.path.isfile(full):
            full = os.path.join(WEB_DIR, "index.html")
        ext = os.path.splitext(full)[1].lower()
        with open(full, "rb") as handle:
            self._send(200, handle.read(), MIME.get(ext, "application/octet-stream"))


def on_event(event):
    with events_lock:
        events.append(event)
        del events[:-80]


def main():
    ipc.on_initialize = lambda params: ipc.log("H5 面板初始化，核心 API %s" % params.get("coreApi"))
    ipc.start()
    ipc.wait_initialized()
    for event_type in ("install.progress", "launch.status"):
        try:
            ipc.subscribe(event_type, on_event)
        except Exception as exc:                  # 能力没声明时不该整个插件挂掉
            ipc.log("订阅 %s 失败：%s" % (event_type, exc))

    server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    port = server.server_address[1]
    threading.Thread(target=server.serve_forever, daemon=True).start()
    url = "http://127.0.0.1:%d/" % port
    ipc.log("H5 面板已启动：%s" % url)
    try:
        result = ipc.call("plugin.ui.open", {"url": url, "title": "忘却的旋律 · H5 面板"})
        if not result.get("opened"):
            ipc.log("没能自动打开浏览器，请手动访问 %s" % url)
    except Exception as exc:
        ipc.log("打开浏览器失败（%s），请手动访问 %s" % (exc, url))

    while ipc.running:
        # 宿主关闭时 plugin.shutdown 会把 running 置 False
        if ipc._ready.wait(0.5):
            break


if __name__ == "__main__":
    main()
