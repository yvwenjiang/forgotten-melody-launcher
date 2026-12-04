# SPDX-License-Identifier: LGPL-3.0-or-later
# Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
# 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。

"""Minecraft 服务器列表 ping（1.7+ 协议），只用标准库。

原版启动器有「服务器列表 / 服务器主页」，重制版内核里没有——
这是那种典型的「知道了更好、不知道也不影响进游戏」的功能，
正好适合做成插件：不进 1 MB 的发行包，玩家需要时再装。

协议（无压缩，握手 → 状态请求 → ping）：
    0x00 握手 : varint(协议号) string(host) ushort(port) varint(1 = status)
    0x00 请求 : 空体
    0x01 ping : long(随机)  → 0x01 pong : long(原样)
"""

import json
import socket
import struct
import time

DEFAULT_PORT = 25565
# 握手里的协议号：服务器只看「是不是 1.7+」，随便给个合理值即可（-1 也行）
PROTOCOL = 767


def _varint(value):
    value &= 0xFFFFFFFF
    out = bytearray()
    while True:
        chunk = value & 0x7F
        value >>= 7
        if value:
            out.append(chunk | 0x80)
        else:
            out.append(chunk)
            return bytes(out)


def _read_varint(sock):
    num = 0
    shift = 0
    while True:
        chunk = sock.recv(1)
        if not chunk:
            raise EOFError("连接被对方关闭")
        byte = chunk[0]
        num |= (byte & 0x7F) << shift
        if not byte & 0x80:
            return num
        shift += 7
        if shift > 35:
            raise ValueError("VarInt 超过 5 字节，不像 Minecraft 协议")


def _packet(payload):
    return _varint(len(payload)) + payload


def _read_string(sock):
    length = _read_varint(sock)
    if length < 0 or length > 4 * 1024 * 1024:
        raise ValueError("字符串长度异常：%d" % length)
    data = b""
    while len(data) < length:
        chunk = sock.recv(length - len(data))
        if not chunk:
            raise EOFError("连接中断")
        data += chunk
    return data.decode("utf-8", "replace")


def split_host(target):
    """把 "mc.example.com" / "mc.example.com:25566" / "[::1]:25565" 拆成 (host, port)。"""
    text = (target or "").strip()
    if not text:
        raise ValueError("地址是空的")
    if text.startswith("["):
        end = text.find("]")
        if end < 0:
            raise ValueError("IPv6 地址缺少 ]")
        host = text[1:end]
        rest = text[end + 1:]
        port = int(rest[1:]) if rest.startswith(":") else DEFAULT_PORT
        return host, port
    if text.count(":") == 1:
        host, _, port_text = text.partition(":")
        return host, int(port_text or DEFAULT_PORT)
    return text, DEFAULT_PORT


def clean_motd(text):
    """去掉 §颜色/格式代码，并把 Minecraft 的换行写法压成真实换行。"""
    out = []
    i = 0
    while i < len(text):
        char = text[i]
        if char == "§" and i + 1 < len(text):
            i += 2
            continue
        out.append(char)
        i += 1
    return "".join(out).replace("\n", "\n").strip()


def ping(target, timeout=5.0):
    """查询一个服务器。

    返回 dict：ok / host / port / motd / players / version / latency / icon / protocol。
    失败时 ok=False 且带 error（不抛异常——列表里一个服务器挂了不该让整页报错）。
    """
    started = time.time()
    try:
        host, port = split_host(target)
    except (ValueError, TypeError) as exc:
        return {"ok": False, "target": target, "error": str(exc)}

    result = {"ok": False, "target": target, "host": host, "port": port}
    sock = None
    try:
        sock = socket.create_connection((host, port), timeout=timeout)
        sock.settimeout(timeout)
        handshake = (_varint(0x00) + _varint(PROTOCOL)
                     + _varint(len(host.encode("utf-8"))) + host.encode("utf-8")
                     + struct.pack(">H", port) + _varint(1))
        sock.sendall(_packet(handshake) + _packet(_varint(0x00)))
        _read_varint(sock)                    # 包长度
        packet_id = _read_varint(sock)
        if packet_id != 0x00:
            raise ValueError("状态响应包 id 异常：%d" % packet_id)
        status = json.loads(_read_string(sock))

        result["ok"] = True
        result["version"] = (status.get("version") or {}).get("name", "")
        result["protocol"] = (status.get("version") or {}).get("protocol", 0)
        description = status.get("description")
        if isinstance(description, dict):
            result["motd"] = clean_motd(_flatten_chat(description))
        else:
            result["motd"] = clean_motd(str(description or ""))
        players = status.get("players") or {}
        result["players"] = {
            "online": players.get("online", 0),
            "max": players.get("max", 0),
            "sample": [p.get("name", "") for p in (players.get("sample") or [])][:12],
        }
        icon = status.get("favicon")
        result["icon"] = icon if isinstance(icon, str) and icon.startswith("data:image") else ""

        # 延迟：发一个 ping 包，量 pong 回来的时间
        payload = struct.pack(">q", int(time.time() * 1000) & 0x7FFFFFFFFFFFFFFF)
        sent = time.time()
        sock.sendall(_packet(_varint(0x01) + payload))
        _read_varint(sock)
        _read_varint(sock)
        result["latency"] = int((time.time() - sent) * 1000)
    except Exception as exc:                  # noqa: BLE001 —— 网络错误种类太多，统一报告
        result["error"] = "%s: %s" % (type(exc).__name__, exc)
        result.setdefault("players", {"online": 0, "max": 0, "sample": []})
    finally:
        if sock is not None:
            try:
                sock.close()
            except Exception:
                pass
    result["costMs"] = int((time.time() - started) * 1000)
    return result


def _flatten_chat(node):
    """description 可能是字符串或聊天组件树，压平成一串文本。"""
    if isinstance(node, str):
        return node
    if isinstance(node, list):
        return "".join(_flatten_chat(item) for item in node)
    if isinstance(node, dict):
        text = node.get("text", "") or ""
        text += "".join(_flatten_chat(item) for item in (node.get("extra") or []))
        return text
    return ""
