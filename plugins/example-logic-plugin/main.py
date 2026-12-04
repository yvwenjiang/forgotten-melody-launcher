# SPDX-License-Identifier: LGPL-3.0-or-later
# Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
# 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。

"""示例插件：纯逻辑，无界面。

演示三件事：
1. 订阅 launch.status 事件；
2. 调用核心方法（instance.get）；
3. 用自己的数据目录持久化计数（plugin.data.*）。
"""

import os
import sys

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from plugin_ipc import PluginIPC  # noqa: E402


class LaunchCounter:
    def __init__(self, ipc):
        self.ipc = ipc
        self.count = 0

    def on_init(self, params):
        self.count = self.ipc.read_data("count", 0) or 0
        self.ipc.log("启动提醒插件已就绪，历史启动 %d 次" % self.count)

    def on_event(self, event):
        data = event.get("data") or {}
        # launch.status 的状态取值见 docs/插件开发指南.md：launching / exited / crashed / stopped
        status = data.get("status") or data.get("state") or ""
        if status != "launching":
            return
        self.count += 1
        self.ipc.write_data("count", self.count)
        version = data.get("versionId", "")
        self.ipc.log("第 %d 次启动：%s" % (self.count, version))
        try:
            info = self.ipc.call("instance.get", {"versionId": version})
            if info.get("damaged", 0) > 0:
                self.ipc.log("注意：该实例有 %d 个文件缺失，建议在「版本管理」里修复"
                             % info["damaged"])
        except Exception as exc:
            self.ipc.log("读取实例信息失败：%s" % exc)


def main():
    ipc = PluginIPC()
    plugin = LaunchCounter(ipc)
    ipc.on_initialize = plugin.on_init   # 先挂回调，再开读线程
    ipc.start()
    ipc.wait_initialized()               # 等宿主把能力清单发过来
    ipc.subscribe("launch.status", plugin.on_event)
    ipc.log("示例插件启动（能力：%s）" % ", ".join(ipc.capabilities))
    ipc.loop()


if __name__ == "__main__":
    main()
