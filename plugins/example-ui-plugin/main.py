# SPDX-License-Identifier: LGPL-3.0-or-later
# Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
# 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。

"""示例插件：带窗口（PySide6），没装依赖时退回命令行输出。"""

import os
import sys

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from plugin_ipc import PluginIPC  # noqa: E402

QUERY = "sodium"


def search(ipc):
    result = ipc.call("content.searchMods", {"query": QUERY, "limit": 10})
    return result.get("items", [])


def run_with_qt(ipc):
    from PySide6.QtWidgets import QApplication, QMainWindow, QTreeWidget, QTreeWidgetItem  # noqa
    app = QApplication.instance() or QApplication([])
    window = QMainWindow()
    window.setWindowTitle("模组浏览（示例）")
    tree = QTreeWidget()
    tree.setHeaderLabels(["名称", "下载量"])
    for mod in search(ipc):
        tree.addTopLevelItem(QTreeWidgetItem([mod.get("title", ""), str(mod.get("downloads", 0))]))
    window.setCentralWidget(tree)
    window.resize(640, 480)
    window.show()
    app.exec()


def run_text(ipc):
    ipc.log("没有 PySide6，改用文本模式输出：")
    for mod in search(ipc):
        ipc.log("  %-40s %s" % (mod.get("title", ""), mod.get("downloads", 0)))


def main():
    ipc = PluginIPC()
    ipc.start()
    ipc.wait_initialized()
    try:
        run_with_qt(ipc)
    except ImportError:
        run_text(ipc)
    ipc.loop()


if __name__ == "__main__":
    main()
