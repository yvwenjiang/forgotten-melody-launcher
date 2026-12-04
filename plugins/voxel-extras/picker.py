# SPDX-License-Identifier: LGPL-3.0-or-later
# Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
# 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。

"""原生文件选择框（上游的 `pick`）。

内核做不了这件：内嵌网页窗口是 JavaFX WebView，没有文件对话框；而网页模块有测试盯着
「不许引用 Swing/AWT」，连 `FileDialog` 都不能用。

插件就没这个限制：Python 自带 tkinter，开一个系统原生选择框，把玩家选的路径原样返回。

**为什么用子进程而不是在插件进程里开窗**：tkinter 必须在「自己那个进程的主线程」里跑
事件循环，而插件的 HTTP 请求跑在服务线程上——在非主线程里碰 Tk，Linux 上会直接崩或卡死。
所以每次选择框都单起一个 `python -c` 小进程，它在主线程里开窗、选完打印路径就退出。
进程启动约 100 ms，比「偶尔卡死一次」便宜得多。

没有图形环境（纯终端 / WSL 无 X / 服务器）就老实说「这里没有对话框」，
让页面退回 `<input type="file">`——**不假装成功，也不弹一个看不见的窗口**。
"""

import json
import os
import subprocess
import sys

#: 子进程里跑的脚本：开窗 → 打印 JSON → 退出。不依赖插件里的任何东西。
SCRIPT = r"""
import json, sys
try:
    import tkinter
    from tkinter import filedialog
except Exception as exc:
    print(json.dumps({"error": "tkinter 不可用：%s" % exc}, ensure_ascii=False))
    sys.exit(0)
cfg = json.loads(sys.argv[1])
try:
    root = tkinter.Tk()
    root.withdraw()
    root.attributes("-topmost", True)
    kind = cfg.get("kind")
    if kind == "folder":
        value = filedialog.askdirectory(parent=root, title=cfg["title"])
    elif cfg.get("multiple"):
        value = list(filedialog.askopenfilenames(parent=root, title=cfg["title"],
                                                 filetypes=cfg["filetypes"]))
    else:
        value = filedialog.askopenfilename(parent=root, title=cfg["title"],
                                          filetypes=cfg["filetypes"])
    root.destroy()
    print(json.dumps({"value": value}, ensure_ascii=False))
except Exception as exc:
    print(json.dumps({"error": str(exc)}, ensure_ascii=False))
"""


def available():
    """能不能弹对话框：要有图形环境，且 tkinter 能用。"""
    if not (os.environ.get("DISPLAY") or os.name == "nt"
            or os.environ.get("WAYLAND_DISPLAY")):
        return False
    try:
        import tkinter  # noqa: F401
        return True
    except Exception:
        return False


def pick(kind="file", title="选择文件", multiple=False, filetypes=None, timeout=600):
    """弹一个原生选择框，返回选中的路径（列表或字符串）；取消返回 `None`。"""
    if not available():
        raise RuntimeError("没有图形环境，弹不出原生选择框；请用页面上的文件输入按钮")
    config = {
        "kind": kind,
        "title": title,
        "multiple": bool(multiple),
        "filetypes": filetypes or [["所有文件", "*.*"]],
    }
    try:
        result = subprocess.run(
            [sys.executable, "-c", SCRIPT, json.dumps(config, ensure_ascii=False)],
            capture_output=True, timeout=timeout, text=True)
    except subprocess.TimeoutExpired:
        raise RuntimeError("选择框超时（%d 秒没有结果）" % timeout)
    except Exception as exc:                      # noqa: BLE001
        raise RuntimeError("起选择框失败：%s" % exc)
    output = (result.stdout or "").strip().splitlines()
    if not output:
        raise RuntimeError("选择框没有返回结果：" + (result.stderr or "").strip()[:200])
    try:
        data = json.loads(output[-1])
    except Exception:
        raise RuntimeError("选择框返回了看不懂的内容：" + output[-1][:200])
    if data.get("error"):
        raise RuntimeError(data["error"])
    value = data.get("value")
    if isinstance(value, (list, tuple)):
        value = [str(item) for item in value if str(item).strip()]
        return value or None
    text = str(value or "").strip()
    return text or None
