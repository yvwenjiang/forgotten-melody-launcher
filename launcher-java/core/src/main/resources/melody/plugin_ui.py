# SPDX-License-Identifier: LGPL-3.0-or-later
"""宿主原生渲染的插件按钮与纯文本页面；无需第三方 Python 依赖。"""
import queue
import threading

TARGETS = ("desktop", "retro", "web", "tui")


class PluginUI:
    """每个 PluginIPC 创建一个实例；在 on_initialize 中注册界面项目。"""

    def __init__(self, ipc):
        if ipc.on_ui_action is not None:
            raise ValueError("每个 PluginIPC 只能绑定一个 PluginUI")
        self._ipc = ipc
        self._handlers = {}
        self._queue = queue.Queue(maxsize=8)
        ipc.on_ui_action = self._enqueue
        threading.Thread(target=self._dispatch, daemon=True).start()

    def _enqueue(self, event):
        try:
            self._queue.put_nowait(event)
        except queue.Full:
            self._ipc.log("界面操作过多，已跳过")

    def _dispatch(self):
        while self._ipc.running:
            try:
                event = self._queue.get(timeout=0.5)
            except queue.Empty:
                continue
            if not self._ipc.running:
                return
            handler = self._handlers.get(event.get("id"))
            if handler:
                self._ipc._run_handler(handler, event, "plugin.ui.action")

    def button(self, item_id, title, handler, *, targets=TARGETS):
        """回调接收 {'id': ..., 'target': ...}，不向界面返回值。"""
        if not callable(handler):
            raise TypeError("handler 必须可调用")
        previous = self._handlers.get(item_id)
        self._handlers[item_id] = handler
        try:
            return self._ipc.call("plugin.ui.register", {
                "id": item_id, "type": "button", "title": title, "action": item_id,
                "targets": list(targets)
            })
        except Exception:
            if previous is None:
                self._handlers.pop(item_id, None)
            else:
                self._handlers[item_id] = previous
            raise

    def page(self, item_id, title, text, *, targets=TARGETS):
        """注册或更新一张纯文本页面。页面和按钮共用 ID 空间。"""
        result = self._ipc.call("plugin.ui.register", {
            "id": item_id, "type": "page", "title": title, "text": text,
            "targets": list(targets)
        })
        self._handlers.pop(item_id, None)
        return result

    def remove(self, item_id=""):
        """移除单个项目，或者不带参数移除本插件全部项目。"""
        self._ipc.call("plugin.ui.unregister", {"id": item_id})
        if item_id:
            self._handlers.pop(item_id, None)
        else:
            self._handlers.clear()
