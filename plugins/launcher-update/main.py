# SPDX-License-Identifier: LGPL-3.0-or-later
# Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
# 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。

"""启动器更新检查插件（原版 checkversion 的还原，但不自我替换）。"""

import json
import os
import sys
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.dirname(HERE))
sys.path.insert(0, HERE)
from plugin_ipc import PluginIPC  # noqa: E402
import check as checker  # noqa: E402

WEB_DIR = os.path.join(HERE, "web")
MIME = {".html": "text/html; charset=utf-8", ".css": "text/css; charset=utf-8",
        ".js": "application/javascript; charset=utf-8"}

ipc = PluginIPC()
state = {"current": "", "last": None}
state_lock = threading.Lock()


def current_version():
    try:
        info = ipc.call("core.info") or {}
        return str(info.get("version") or "")
    except Exception:                                  # noqa: BLE001
        return state["current"]


def run_check(repo=None):
    repo = repo or (ipc.read_data("repo", checker.DEFAULT_REPO) or checker.DEFAULT_REPO)
    result = checker.check(current_version(), repo=repo)
    result["flavor"] = checker.local_flavor()
    with state_lock:
        state["last"] = result
    if result.get("ok"):
        ipc.write_data("last", result)
        if result.get("update"):
            ipc.log("有新版本：%s → %s（%s）" % (result["current"], result["latest"], result["url"]))
        else:
            ipc.log("已是最新（%s）" % result["current"])
    else:
        ipc.log("检查更新失败：%s" % result.get("error"))
    return result


def recommended_asset(result):
    """按发行包类型挑一个下载资产；挑不到就返回空串（页面只给发布页链接）。"""
    flavor = result.get("flavor") or "linux"
    want = {"windows": "-windows-x86_64", "linux": "-linux-x86_64",
            "appimage": ".AppImage"}.get(flavor, "-linux-x86_64")
    for asset in result.get("assets") or []:
        if want in asset.get("name", ""):
            return asset.get("url", "")
    return ""


class Handler(BaseHTTPRequestHandler):
    # HTTP/1.0：一问一答就关连接。这些小面板没有并发压力，
    # 换成 keep-alive 后偶尔会出现「客户端等响应、服务端等下一个请求」的挂起。
    protocol_version = "HTTP/1.0"

    def log_message(self, fmt, *args):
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

    def do_GET(self):
        parsed = urlparse(self.path)
        try:
            if parsed.path == "/api/state":
                with state_lock:
                    last = state["last"]
                if last is None:
                    last = ipc.read_data("last", None)
                return self._json({
                    "current": current_version() or (last or {}).get("current", ""),
                    "last": last,
                    "download": recommended_asset(last or {}),
                    "flavor": checker.local_flavor(),
                })
            if parsed.path == "/api/check":
                return self._json(run_check())
            if parsed.path == "/api/shutdown":
                threading.Thread(target=self.server.shutdown, daemon=True).start()
                return self._json({"ok": True})
            return self._static(parsed.path)
        except Exception as exc:                        # noqa: BLE001
            return self._json({"error": "%s: %s" % (type(exc).__name__, exc)}, 500)

    def _static(self, path):
        name = "index.html" if path in ("/", "") else path.lstrip("/")
        full = os.path.normpath(os.path.join(WEB_DIR, name))
        if not full.startswith(WEB_DIR) or not os.path.isfile(full):
            full = os.path.join(WEB_DIR, "index.html")
        with open(full, "rb") as handle:
            self._send(200, handle.read(),
                       MIME.get(os.path.splitext(full)[1].lower(), "application/octet-stream"))


def main():
    def on_init(params):
        state["current"] = str((params.get("core") or {}).get("version") or params.get("version") or "")
        ipc.log("更新检查插件就绪（核心 API %s）" % params.get("coreApi"))

    ipc.on_initialize = on_init
    ipc.start()
    ipc.wait_initialized()

    # 启动时静默查一次（失败不打扰玩家，只在日志里留一行）
    threading.Thread(target=lambda: run_check(), daemon=True).start()

    server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    url = "http://127.0.0.1:%d/" % server.server_address[1]
    threading.Thread(target=server.serve_forever, daemon=True).start()
    ipc.log("更新检查页：%s" % url)
    try:
        if not ipc.call("plugin.ui.open", {"url": url, "title": "启动器更新"}).get("opened"):
            ipc.log("没能自动打开，请手动访问 %s" % url)
    except Exception as exc:                            # noqa: BLE001
        ipc.log("打开面板失败（%s），请手动访问 %s" % (exc, url))

    while ipc.running:
        if ipc._ready.wait(0.5):
            break


if __name__ == "__main__":
    main()
