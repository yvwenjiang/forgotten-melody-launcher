#!/usr/bin/env python3
# SPDX-License-Identifier: LGPL-3.0-or-later
# Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
# 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。

"""插件自检：清单合法性 + 纯逻辑单元测试（不需要启动器、不需要网络）。

    python3 tools/plugin-selftest.py

覆盖：
  · 每个 plugins/*/plugin.json 的 id / entry / capabilities / 版本区间
  · 每个插件的 .py 能被解析（语法错在发布前发现）
  · server-status 的 MC 协议 ping（对着一个假服务器）
  · launcher-update 的版本比较
"""

import json
import os
import re
import socket
import struct
import sys
import threading
import traceback

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
PLUGINS = os.path.join(ROOT, "plugins")

KNOWN_CAPABILITIES = {
    "instance.read", "instance.write", "version.install", "launch.execute",
    "content.search", "content.install", "auth.read", "auth.write",
    "plugin.data", "event.read", "plugin.ui", "diagnose.read", "diagnose.export",
    "plugin.api", "instance.snapshot", "content.read", "content.manage",
    "content.transfer",
}

PASS = 0
FAIL = 0


def check(ok, label, detail=""):
    global PASS, FAIL
    if ok:
        PASS += 1
        print("  \033[32mOK\033[0m   %s" % label)
    else:
        FAIL += 1
        print("  \033[31mFAIL\033[0m %s%s" % (label, ("  ← " + detail) if detail else ""))


# ------------------------------------------------------------------ 清单

def check_manifest(path):
    name = os.path.basename(os.path.dirname(path))
    try:
        with open(path, encoding="utf-8") as handle:
            data = json.load(handle)
    except Exception as exc:
        check(False, "%s/plugin.json 能解析" % name, str(exc))
        return
    check(True, "%s/plugin.json 能解析" % name)

    plugin_id = data.get("id", "")
    check(bool(re.match(r"^[a-z0-9][a-z0-9._-]{1,63}$", plugin_id)),
          "%s 的 id 合法" % name, plugin_id)

    entry = data.get("entry", "")
    entry_path = os.path.join(os.path.dirname(path), entry)
    check(bool(entry) and ".." not in entry and os.path.isfile(entry_path),
          "%s 的 entry 存在" % name, entry)

    caps = data.get("capabilities")
    unknown = set(caps or []) - KNOWN_CAPABILITIES
    check(isinstance(caps, list) and not unknown,
          "%s 的能力都在白名单里" % name, ",".join(sorted(unknown)))

    version = data.get("core_api_version", ">=1.0.0 <2.0.0")
    check(isinstance(version, str) and version.strip() != "",
          "%s 声明了 core_api_version" % name, str(version))

    ui = data.get("ui") or {}
    check(ui.get("type", "none") in ("none", "native", "h5"),
          "%s 的 ui.type 合法" % name, str(ui.get("type")))


def check_syntax(plugin_dir):
    import ast
    bad = []
    for base, _dirs, files in os.walk(plugin_dir):
        for file in files:
            if not file.endswith(".py"):
                continue
            full = os.path.join(base, file)
            try:
                with open(full, encoding="utf-8") as handle:
                    ast.parse(handle.read(), filename=full)
            except SyntaxError as exc:
                bad.append("%s:%s" % (os.path.relpath(full, ROOT), exc.lineno))
    check(not bad, "%s 的 Python 语法检查" % os.path.basename(plugin_dir), ", ".join(bad))


# ------------------------------------------------------------------ 假 Minecraft 服务器

def _read_varint(conn):
    num = 0
    shift = 0
    while True:
        chunk = conn.recv(1)
        if not chunk:
            raise EOFError
        byte = chunk[0]
        num |= (byte & 0x7F) << shift
        if not byte & 0x80:
            return num
        shift += 7


def _skip_string(conn):
    length = _read_varint(conn)
    conn.recv(length)


class FakeMinecraftServer(threading.Thread):
    """只实现「握手 → 状态 → ping」这三步，够 ping() 用。"""

    daemon = True

    def __init__(self, motd="欢迎来到测试服", online=3, maximum=20):
        super().__init__()
        self.motd = motd
        self.online = online
        self.maximum = maximum
        self.sock = socket.socket()
        self.sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        self.sock.bind(("127.0.0.1", 0))
        self.sock.listen(4)
        self.port = self.sock.getsockname()[1]
        self.error = None

    def run(self):
        try:
            conn, _ = self.sock.accept()
            conn.settimeout(5)
            _read_varint(conn)             # 包长
            _read_varint(conn)             # 包 id 0x00（握手）
            _read_varint(conn)             # 协议号
            _skip_string(conn)             # host
            conn.recv(2)                   # port
            _read_varint(conn)             # next state

            _read_varint(conn)             # 状态请求包长
            _read_varint(conn)             # 包 id

            payload = json.dumps({
                "version": {"name": "1.20.1", "protocol": 763},
                "players": {"online": self.online, "max": self.maximum,
                            "sample": [{"name": "Steve"}, {"name": "Alex"}]},
                "description": {"text": self.motd, "extra": [{"text": " §a[测试] "}]},
                "favicon": "data:image/png;base64,AAAA",
            }, ensure_ascii=False).encode("utf-8")
            body = b"\x00" + self._varint(len(payload)) + payload
            conn.sendall(self._varint(len(body)) + body)

            length = _read_varint(conn)    # ping 包长
            payload_len = length - 1
            conn.recv(payload_len)         # 时间戳
            pong = b"\x01" + b"\x00" * payload_len
            conn.sendall(self._varint(len(pong)) + pong)
            conn.close()
        except Exception as exc:           # noqa: BLE001
            self.error = "%s: %s" % (type(exc).__name__, exc)
        finally:
            try:
                self.sock.close()
            except Exception:
                pass

    @staticmethod
    def _varint(value):
        out = bytearray()
        while True:
            chunk = value & 0x7F
            value >>= 7
            out.append(chunk | (0x80 if value else 0))
            if not value:
                return bytes(out)


def check_server_status_ping():
    sys.path.insert(0, os.path.join(PLUGINS, "server-status"))
    import ping as mc_ping

    check(mc_ping.split_host("example.com") == ("example.com", 25565),
          "地址不带端口 → 25565")
    check(mc_ping.split_host("example.com:25566") == ("example.com", 25566),
          "地址带端口")
    check(mc_ping.split_host("[::1]:25567") == ("::1", 25567), "IPv6 地址")
    check(mc_ping.clean_motd("§6欢迎§r来到 §l服务器") == "欢迎来到 服务器",
          "去掉 § 颜色代码")

    fake = FakeMinecraftServer()
    fake.start()
    result = mc_ping.ping("127.0.0.1:%d" % fake.port, timeout=5)
    fake.join(timeout=5)
    check(result.get("ok") is True, "对着假服务器 ping 成功", str(result.get("error")))
    check(result.get("version") == "1.20.1", "读到版本名", str(result.get("version")))
    check((result.get("players") or {}).get("online") == 3, "读到在线人数")
    check("欢迎来到测试服" in (result.get("motd") or ""), "读到 MOTD", result.get("motd"))
    check("[测试]" in (result.get("motd") or ""), "MOTD 的 extra 也拼进来了")
    check(isinstance(result.get("latency"), int) and result["latency"] >= 0,
          "量到延迟", str(result.get("latency")))
    check(result.get("icon", "").startswith("data:image"), "读到服务器图标")

    dead = mc_ping.ping("127.0.0.1:1", timeout=1)
    check(dead.get("ok") is False and dead.get("error"), "连不上时返回 ok=false 而不是抛异常")


def check_launcher_update():
    sys.path.insert(0, os.path.join(PLUGINS, "launcher-update"))
    import check as updater

    check(updater.compare("10.0.0", "10.0.0") == 0, "同版本 → 0")
    check(updater.compare("10.0.1", "10.0.0") == 1, "补丁号更大 → 1")
    check(updater.compare("9.9.9", "10.0.0") == -1, "主版本更小 → -1")
    check(updater.compare("v10.1.0", "10.0.0") == 1, "带 v 前缀也能比")
    check(updater.compare("10.1.0-beta.1", "10.1.0") == -1, "预发布小于正式版")
    check(updater.compare("10.1.0-beta.2", "10.1.0-beta.1") == 1, "预发布序号比较")
    check(updater.compare("10.0", "10.0.0") == 0, "缺位补零")
    try:
        updater.parse_version("")
        check(False, "空版本号应报错")
    except ValueError:
        check(True, "空版本号报错")
    check(updater.local_flavor() in ("windows", "linux", "appimage"),
          "能判断当前发行包类型", updater.local_flavor())
    # 不联网也必须能给出「检查失败」而不是崩掉
    result = updater.check("10.0.0", repo="example.invalid/none", timeout=1)
    check(result.get("ok") is False and result.get("error"),
          "仓库不存在时返回 ok=false 而不是抛异常")


def check_voxel_extras():
    """网页补全包：把纯函数单独拎出来测（不起子进程、不联网）。"""
    folder = os.path.join(PLUGINS, "voxel-extras")
    if not os.path.isdir(folder):
        check(False, "voxel-extras 目录存在")
        return
    sys.path.insert(0, folder)
    import mcmod
    import packs
    import diagnose
    import skins
    import translate

    # 1) MC百科结果解析：只认标题里带英文名的那条，且要能剥掉括号与站点后缀
    html = (
        '<div class="result-item-title">'
        '<a href="https://www.mcmod.cn/class/1150.html">钠 (Sodium) - MC百科|最大的Minecraft中文MOD百科</a>'
        '</div>'
    )
    name, link = mcmod.parse_search(html, "Sodium")
    check(name == "钠", "mcmod 解析出中文名：钠", str(name))
    check(bool(link) and "1150" in link, "mcmod 给出条目地址", str(link))
    check(mcmod.parse_search('<div class="result-item-title">别的模组</div>', "Sodium") == (None, None),
          "mcmod 不把无关结果当成命中")
    check(mcmod.split_title("钠 (Sodium) - 百科") == "钠", "mcmod 剥掉站点后缀")

    # 2) 限额：用满之后必须拒绝，且冷却期间也不许再问
    limiter = mcmod.RateLimiter(limit=2, gap=0)
    first, second, third = limiter.may(), limiter.may(), limiter.may()
    for _ in range(2):
        limiter.record()
    check(first and second and not limiter.may(),
          "mcmod 每小时限额生效（用满 2 次后拒绝）")
    check(limiter.status()["cool"] > 0, "用满后进入冷却")

    # 3) 翻译：内置词条离线可用；没命中就老实返回空
    t = translate.Translator("/tmp/fm-selftest-translate.json")
    value, how = t.translate("launch game", "zh-CN", online=False)
    check(value == "启动游戏" and how == "builtin", "translate 内置词条", "%s/%s" % (value, how))
    value, how = t.translate("zzzz-nothing", "zh-CN", online=False)
    check(value == "" and how == "", "translate 没命中就返回空", "%s/%s" % (value, how))

    # 4) 皮肤占位图：必须是合法 PNG（magic + IHDR）
    data = skins._write_png("/tmp/fm-selftest-skin.png", 8, 8, skins.placeholder("x", 8))
    check(data[:8] == skins.PNG_MAGIC and b"IHDR" in data[:24],
          "皮肤占位图是合法 PNG（%d 字节）" % len(data))

    # 5) 崩溃归纳：把 OOM 翻成人话
    result = diagnose.analyze_text("Description: Ticking entity\njava.lang.OutOfMemoryError")
    check(any("内存" in hint["title"] for hint in result["hints"]),
          "崩溃报告里的 OOM 被归纳成「内存不够」")
    check(result["title"].startswith("Ticking entity"), "崩溃来源被读出来", result["title"])
    result = diagnose.analyze_text("java.lang.UnsupportedClassVersionError: blah")
    check(any("Java" in hint["advice"] for hint in result["hints"]),
          "UnsupportedClassVersionError 给出换 Java 的建议")

    # 6) 整合包导出/比对：造一个实例，导出 .mrpack 再自己读回来
    import tempfile
    work = tempfile.mkdtemp(prefix="fm-selftest-pack-")
    instance = os.path.join(work, "inst")
    os.makedirs(os.path.join(instance, "mods"))
    os.makedirs(os.path.join(instance, "config"))
    with open(os.path.join(instance, "mods", "sodium.jar"), "wb") as handle:
        handle.write(b"PK\x03\x04 fake jar")
    with open(os.path.join(instance, "config", "sodium.toml"), "w", encoding="utf-8") as handle:
        handle.write("x = 1\n")
    out = os.path.join(work, "out.mrpack")
    result = packs.export(instance, out, "测试包", "1.2.3", "1.20.1", "fabric:0.16.9")
    check(result["files"] == 1 and os.path.isfile(out), "packs.export 导出 .mrpack", str(result))
    fmt, index = packs.read_index(out)
    check(fmt == "mrpack" and index.get("dependencies", {}).get("minecraft") == "1.20.1",
          "导出包里写了 minecraft 依赖", "%s %s" % (fmt, index.get("dependencies")))
    check(len(index.get("files") or []) == 1
          and len(index["files"][0]["hashes"]["sha1"]) == 40,
          "导出包里每个模组都有 sha1")

    diff = packs.compare(instance, out)
    check(diff["counts"]["onlyInInstance"] == 0, "自己导出的包与实例比对无差异",
          str(diff["counts"]))
    check(diff["overrides"]["count"] >= 1, "覆盖文件（config）被算进包里",
          str(diff["overrides"]["count"]))

    # 7) 同步：默认 dryRun，不真写；有同名文件时不覆盖
    missing = os.path.join(instance, "config", "sodium.toml")
    os.remove(missing)
    result = packs.sync(instance, out, dry_run=True)
    check(result["ok"] and result["dryRun"] and result["written"] == 1,
          "packs.sync 默认只报告不写盘", str(result.get("written")))
    check(not os.path.exists(missing), "dryRun 真的没写盘")
    result = packs.sync(instance, out, dry_run=False)
    check(result["written"] == 1 and os.path.isfile(missing),
          "packs.sync 真写时把缺失的覆盖文件补上")
    # 玩家改过的同名文件不能被插件覆盖
    with open(missing, "w", encoding="utf-8") as handle:
        handle.write("玩家改过的内容\n")
    result = packs.sync(instance, out, dry_run=False)
    check(result["written"] == 0 and result["skipped"] >= 1,
          "同名文件不覆盖（不偷偷改玩家的配置）", str(result))

    # 8) 存档：列表 + 备份 + 删除（先备份）
    saves = os.path.join(instance, "saves", "world1")
    os.makedirs(saves)
    with open(os.path.join(saves, "level.dat"), "wb") as handle:
        handle.write(b"level")
    check(len(diagnose.list_saves(instance)) == 1, "存档列表只认带 level.dat 的目录")
    backup = diagnose.backup_save(saves, os.path.join(work, "backups"))
    check(os.path.isfile(backup) and os.path.getsize(backup) > 0, "存档备份成 zip")
    check(os.path.isfile(os.path.join(saves, "level.dat")), "备份保留原始存档")

    # 9) 原生选择框：没有图形环境时必须老实报错（不能弹一个看不见的窗）
    import picker
    if not picker.available():
        try:
            picker.pick("file")
            check(False, "没有图形环境时 pick 应当报错")
        except RuntimeError as exc:
            check("图形环境" in str(exc) or "选择框" in str(exc),
                  "没有图形环境时 pick 老实报错", str(exc))
    else:
        check(True, "有图形环境，pick 可弹原生选择框（此处不真弹，避免卡测试）")

    # 10) 网络自检：结构对（不要求真的通网）
    report = diagnose.net_check(timeout=1)
    check(len(report["items"]) >= 2 and "ok" in report, "net_check 给出逐项结果")

    import shutil
    shutil.rmtree(work, ignore_errors=True)


def main():
    print("== 插件清单")
    plugin_dirs = sorted(
        os.path.join(PLUGINS, name) for name in os.listdir(PLUGINS)
        if os.path.isdir(os.path.join(PLUGINS, name)))
    if not plugin_dirs:
        check(False, "找到任何插件目录")
    for plugin_dir in plugin_dirs:
        manifest = os.path.join(plugin_dir, "plugin.json")
        if os.path.isfile(manifest):
            check_manifest(manifest)
            check_syntax(plugin_dir)
        else:
            check(False, "%s 有 plugin.json" % os.path.basename(plugin_dir))

    print("== voxel-extras：网页补全包（纯函数）")
    check_voxel_extras()
    print("== server-status：MC 协议 ping")
    check_server_status_ping()

    print("== launcher-update：版本比较")
    check_launcher_update()

    print("\n结果：通过 %d 项，失败 %d 项" % (PASS, FAIL))
    return 0 if FAIL == 0 else 1


if __name__ == "__main__":
    try:
        sys.exit(main())
    except Exception:
        traceback.print_exc()
        sys.exit(2)
