# SPDX-License-Identifier: LGPL-3.0-or-later
# Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
# 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。

"""示例插件：把报错诊断交给本地模型继续分析。

设计要点（启动器本身不内嵌模型，也不主动联网）：

1. 启动器只做**规则分析**（27 条规则，稳定 id）。插件通过 ``diagnose.read``
   能力拿到「规则结论 + 瘦身日志」，这两样都是只读的。
2. 模型在哪、用什么，由**插件**决定：这里默认 Ollama（``http://127.0.0.1:11434``），
   也可以改成 llama.cpp / LM Studio 的 OpenAI 兼容口。
3. 只允许回环地址。插件不替启动器做这个判断，而是自己守住这条线——
   因为发出去的是玩家日志，越界就是隐私事故。
4. 任何失败都只是「没有 AI 结论」，规则结论照常可用。

配置方式（插件自己的数据目录，``~/.forgotten-melody/plugins/example-ai-diag/data``）：

    config.json  {"endpoint": "http://127.0.0.1:11434", "model": "qwen2.5:7b"}

用法：

* 启动器里「游戏异常退出」时，插件收到 ``launch.status`` 事件 → 自动诊断；
* 也可以手动在插件面板里调用（见 ``main()`` 末尾的注释）。
"""

import json
import os
import sys
import urllib.error
import urllib.request

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from plugin_ipc import PluginIPC  # noqa: E402

DEFAULT_ENDPOINT = "http://127.0.0.1:11434"
DEFAULT_MODEL = "qwen2.5:7b"
LOOPBACK = ("127.0.0.1", "localhost", "::1", "[::1]")

# 提示词固定在这里：换模型不用改代码。
SYSTEM_PROMPT = (
    "你是 Minecraft 启动失败排查助手。只依据给定日志作答，不要编造日志里没有的类名或模组名。"
    "回答分三段：结论（一句话）、原因（不超过 3 句）、处理步骤（3~5 条，每条一行，"
    "优先使用启动器已有功能：校验修复、补全模组依赖、实例设置换 Java、清理 JVM 参数）。"
    "如果日志信息不足，直接说信息不足并指出还需要哪个文件（latest.log / hs_err_pid / crash-report）。"
)


def is_loopback(endpoint):
    """端点是否是本机回环地址。"""
    host = endpoint.split("://", 1)[-1]
    # 去掉路径、端口
    host = host.split("/", 1)[0]
    if host.startswith("["):                       # [::1]:11434
        host = host.split("]", 1)[0] + "]"
    elif host.count(":") == 1:                     # 127.0.0.1:11434
        host = host.split(":", 1)[0]
    return host.lower() in LOOPBACK


class AiDiagnoser:
    def __init__(self, ipc):
        self.ipc = ipc
        self.endpoint = DEFAULT_ENDPOINT
        self.model = DEFAULT_MODEL

    # ---------------------------------------------------------------- 配置

    def load_config(self):
        raw = self.ipc.read_data("config", None)
        if isinstance(raw, str):
            # plugin.data.write 传字符串时按 JSON 解析（面板里直接贴 JSON 也能用）
            try:
                raw = json.loads(raw)
            except ValueError:
                self.ipc.log("config 不是合法 JSON，使用默认值")
                raw = None
        if isinstance(raw, dict):
            self.endpoint = str(raw.get("endpoint") or DEFAULT_ENDPOINT).rstrip("/")
            self.model = str(raw.get("model") or DEFAULT_MODEL)
        if not is_loopback(self.endpoint):
            self.ipc.log("端点不是回环地址，已改回默认值：" + self.endpoint)
            self.endpoint = DEFAULT_ENDPOINT

    # ---------------------------------------------------------------- 诊断

    def on_init(self, params):
        self.load_config()
        self.ipc.log("本地 AI 报错分析就绪（%s / %s）" % (self.endpoint, self.model))

    def on_event(self, event):
        """游戏异常退出时自动分析。"""
        data = event.get("data") or {}
        status = str(data.get("status") or data.get("state") or "")
        if status not in ("crashed", "failed", "exited-with-error"):
            return
        self.analyze(data.get("versionId") or "")

    def analyze(self, version_id=""):
        """取诊断上下文 → 问本地模型 → 记日志。

        每次分析前重读配置：玩家改了地址/模型不用重启插件。

        返回模型结论文本；任何一步失败都返回 None（规则结论仍然有效）。
        """
        self.load_config()
        try:
            context = self.ipc.call("diagnose.digest", {"versionId": version_id})
        except Exception as exc:  # noqa: BLE001
            self.ipc.log("拿不到诊断上下文：%r" % (exc,))
            return None
        if not isinstance(context, dict):
            self.ipc.log("诊断上下文格式异常：%r" % (context,))
            return None

        digest = context.get("digest") or ""
        hits = context.get("ruleHits") or []
        if not hits:
            self.ipc.log("规则没命中已知模式，跳过模型调用")
            return None

        prompt = "【规则已命中】%s\n【最可疑一行】%s\n【日志】\n%s" % (
            ", ".join(hits), context.get("rootCause") or "", digest)
        answer = self.ask(prompt)
        if answer is None:
            return None

        self.ipc.log("规则命中：%s" % ", ".join(hits))
        for line in answer.splitlines():
            if line.strip():
                self.ipc.log("  " + line.strip())
        # 留给插件面板/下次启动查看
        self.ipc.write_data("last-analysis", {
            "versionId": version_id,
            "ruleHits": hits,
            "answer": answer,
            "model": self.model,
        })
        return answer

    def ask(self, prompt):
        """请求本地模型；失败返回 None（超时、没启动、格式不对都算失败）。"""
        body = json.dumps({
            "model": self.model,
            "stream": False,
            "messages": [
                {"role": "system", "content": SYSTEM_PROMPT},
                {"role": "user", "content": prompt},
            ],
        }).encode("utf-8")
        request = urllib.request.Request(
            self.endpoint + "/v1/chat/completions",
            data=body,
            headers={"Content-Type": "application/json"},
        )
        try:
            with urllib.request.urlopen(request, timeout=60) as response:
                payload = json.loads(response.read().decode("utf-8"))
        except (urllib.error.URLError, OSError) as exc:
            self.ipc.log("连不上本地模型（%s）：%s" % (self.endpoint, exc))
            return None
        except ValueError as exc:
            self.ipc.log("模型返回的不是 JSON：%s" % exc)
            return None

        try:
            return payload["choices"][0]["message"]["content"]
        except (KeyError, IndexError, TypeError):
            # Ollama 原生 /api/generate 返回的是 response 字段
            return payload.get("response")


def main():
    ipc = PluginIPC()
    plugin = AiDiagnoser(ipc)
    ipc.on_initialize = plugin.on_init
    ipc.start()
    ipc.wait_initialized()
    try:
        ipc.subscribe("launch.status", plugin.on_event)
    except Exception as exc:                       # 能力没给全也不该崩
        ipc.log("订阅 launch.status 失败：%s" % exc)
    ipc.log("示例 AI 插件启动（能力：%s）" % ", ".join(ipc.capabilities))

    # 手动触发一次（调试用）：python3 main.py 里没有参数时不上报，只打日志。
    if os.environ.get("MELODY_AI_ANALYZE_NOW") == "1":
        plugin.analyze()
    ipc.loop()


if __name__ == "__main__":
    main()
