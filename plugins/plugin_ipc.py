# SPDX-License-Identifier: LGPL-3.0-or-later
# Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
# 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。

"""未尽之弦 · Python 插件 SDK（plugin_ipc.py）

宿主以子进程方式启动插件，双方通过 stdin/stdout 用同一种帧通信：

    4 字节小端长度 + UTF-8 JSON-RPC 2.0

插件可以直接复制这个文件到自己的目录里（没有任何第三方依赖，Python 3.8+），
然后：

    from plugin_ipc import PluginIPC

    ipc = PluginIPC()
    mods = ipc.call("content.searchMods", {"query": "sodium", "limit": 5})
    ipc.subscribe("launch.status", lambda event: print(event["data"]))
    ipc.loop()

能力白名单由宿主把关：plugin.json 里没声明的能力，调用会收到
{"code": -32010, "message": "capability_denied: ..."}。
"""

import json
import os
import struct
import sys
import threading
import time

MAX_FRAME = 16 * 1024 * 1024


class PluginError(RuntimeError):
    """宿主返回的 JSON-RPC 错误。"""

    def __init__(self, code, message):
        super().__init__("[%s] %s" % (code, message))
        self.code = code
        self.message = message


class PluginIPC:
    def __init__(self, stdin=None, stdout=None):
        self._in = stdin or sys.stdin.buffer
        self._out = stdout or sys.stdout.buffer
        self._lock = threading.Lock()
        self._next_id = 1
        self._responses = {}
        self._handlers = {}
        self.plugin_id = os.environ.get("MELODY_PLUGIN_ID", "")
        self.data_dir = os.environ.get("MELODY_DATA_DIR", "")
        self.endpoint = os.environ.get("MELODY_ENDPOINT", "")
        #: 核心服务访问令牌。宿主通过环境变量传入（不进命令行，`ps` 看不到）。
        #: 直连 ``127.0.0.1:port`` 时要先发 ``core.authenticate``，否则只会收到
        #: ``尚未认证`` 的错误——这是 V10 修订六之后的行为（默认必须认证）。
        self.token = os.environ.get("MELODY_TOKEN", "")
        raw = os.environ.get("MELODY_CAPABILITIES", "")
        self.capabilities = [item for item in raw.split(",") if item]
        self.methods = []
        self.running = True
        self._reader = None
        self._ready = threading.Event()
        #: 收到 initialize 后的回调，签名 ``on_initialize(params: dict)``
        self.on_initialize = None
        self.on_ui_action = None

    # ------------------------------------------------------------ 帧

    def _read_frame(self):
        header = self._in.read(4)
        if not header or len(header) < 4:
            return None
        (length,) = struct.unpack("<I", header)
        if length <= 0 or length > MAX_FRAME:
            return None
        data = self._in.read(length)
        if data is None or len(data) < length:
            return None
        return data.decode("utf-8")

    def _write_frame(self, payload):
        data = payload.encode("utf-8")
        with self._lock:
            self._out.write(struct.pack("<I", len(data)))
            self._out.write(data)
            self._out.flush()

    # ------------------------------------------------------------ 调用

    def start(self):
        """启动后台读线程（收到 initialize 后才会真正工作，先启动也没关系）。"""
        if self._reader is not None:
            return
        self._reader = threading.Thread(target=self._reader_loop, daemon=True)
        self._reader.start()

    def call(self, method, params=None, timeout=60):
        """同步调用宿主方法，返回 result（失败抛 PluginError）。"""
        with self._lock:
            request_id = self._next_id
            self._next_id += 1
        event = threading.Event()
        self._responses[request_id] = [event, None]
        try:
            self._write_frame(json.dumps({
                "jsonrpc": "2.0", "id": request_id, "method": method, "params": params or {},
            }, ensure_ascii=False))
        except Exception:
            self._responses.pop(request_id, None)
            raise
        if not event.wait(timeout):
            self._responses.pop(request_id, None)
            raise PluginError(-32000, "调用超时：%s" % method)
        entry = self._responses.pop(request_id, None)
        payload = entry[1] if entry else None
        if payload is None:
            raise PluginError(-32000, "没有收到响应：%s" % method)
        if "error" in payload:
            error = payload["error"] or {}
            raise PluginError(error.get("code", -32000), error.get("message", "未知错误"))
        return payload.get("result")

    def log(self, message):
        """往宿主日志里写一行（在「插件与本地服务」窗口可见）。"""
        self._write_frame(json.dumps({
            "jsonrpc": "2.0", "method": "plugin.log", "params": {"message": str(message)},
        }, ensure_ascii=False))

    def subscribe(self, event_type, handler):
        self._handlers.setdefault(event_type, []).append(handler)
        self.call("event.subscribe", {"type": event_type})

    # ------------------------------------------------------------ 主循环

    def _dispatch(self, payload):
        method = payload.get("method") or ""
        if method == "plugin.ui.action":
            if self.on_ui_action is not None:
                self.on_ui_action(payload.get("params") or {})
            return
        if method == "event.emit":
            params = payload.get("params") or {}
            event_type = params.get("type", "")
            data = params.get("data") or {}
            if event_type == "plugin.ui.action":
                if self.on_ui_action is not None:
                    self.on_ui_action(data)
                return
            # 事件回调必须放到独立线程：handler 里常常还要 call() 宿主
            # （diagnose.digest / instance.get …），而 call() 的响应正是由
            # 当前读线程分发的——原地调用会自己等自己，直接死锁。
            for handler in self._handlers.get(event_type, []) + self._handlers.get("*", []):
                threading.Thread(target=self._run_handler,
                                 args=(handler, params, event_type), daemon=True).start()
            return
        if method == "plugin.initialize":
            params = payload.get("params") or {}
            self.methods = params.get("methods") or []
            self.plugin_id = params.get("pluginId", self.plugin_id)
            self.data_dir = params.get("dataDir", self.data_dir)
            self.endpoint = params.get("endpoint", self.endpoint)
            if payload.get("id") is not None:
                self._write_frame(json.dumps({
                    "jsonrpc": "2.0", "id": payload.get("id"), "result": {"ok": True},
                }))
            if self.on_initialize is not None:
                # 回调放到独立线程：里面可以放心地同步 call()，
                # 不会把读线程自己堵住（读线程要负责收响应）。
                threading.Thread(target=self._run_initialize, args=(params,),
                                 daemon=True).start()
            return
        if method == "plugin.shutdown":
            self.running = False
            if payload.get("id") is not None:
                self._write_frame(json.dumps({
                    "jsonrpc": "2.0", "id": payload.get("id"), "result": {"ok": True},
                }))
            return
        if payload.get("id") is not None and not method:
            entry = self._responses.get(payload.get("id"))
            if entry:
                entry[1] = payload
                entry[0].set()

    def _run_initialize(self, params):
        try:
            self.on_initialize(params)
        except Exception as exc:
            self.log("初始化回调失败：%s" % exc)

    def wait_initialized(self, timeout=30):
        """等宿主发来 initialize（拿到能力与方法清单）。"""
        self.start()
        deadline = time.time() + timeout
        while time.time() < deadline:
            if self.methods:
                return True
            time.sleep(0.05)
        return False

    def _run_handler(self, handler, params, event_type):
        """在独立线程里跑一个事件回调，异常只记日志。"""
        try:
            handler(params)
        except Exception as exc:  # 插件自己的异常不能打断宿主
            self.log("事件 %s 处理失败：%s" % (event_type, exc))

    def _reader_loop(self):
        """唯一的读取方：响应、事件、initialize、shutdown 都在这里分发。

        为什么必须有这个线程：插件里的 ``call()`` 是同步的（例如启动时就 subscribe），
        如果这时候没人读管道，宿主回过来的响应就会被堵住，双方一起卡死。
        """
        while self.running:
            frame = self._read_frame()
            if frame is None:
                break
            try:
                self._dispatch(json.loads(frame))
            except Exception as exc:
                self.log("处理报文失败：%s" % exc)
        self.running = False
        self._ready.set()

    def loop(self):
        """启动读线程并阻塞，直到宿主 shutdown 或管道关闭。"""
        self.start()
        while self.running:
            self._ready.wait(0.2)
        if self._reader is not None:
            self._reader.join(timeout=2)

    # ------------------------------------------------------------ 数据目录

    def data_path(self, name):
        os.makedirs(self.data_dir, exist_ok=True)
        return os.path.join(self.data_dir, name)

    def read_data(self, key, default=None):
        try:
            return self.call("plugin.data.read", {"key": key}).get("value", default)
        except PluginError:
            return default

    def write_data(self, key, value):
        self.call("plugin.data.write", {"key": key, "value": value})
