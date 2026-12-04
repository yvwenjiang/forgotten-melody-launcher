# SPDX-License-Identifier: LGPL-3.0-or-later
# Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
# 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。

"""网页补全包：把内核天生补不上的网页接口做成插件。

网页界面（`/voxel/api/*`）遇到自己不会的接口时，会通过 `plugin.api.register` 找到
这个插件；插件不在或连不上时，自动回落到内核实现——所以**装不装都不影响启动器能用**。

这里实现的都是「不该进 1 MB 发行包」的东西：抓 MC百科、在线翻译、皮肤、崩溃归纳、
整合包同步/导出、网络自检、存档管理。
"""

import json
import os
import sys
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.dirname(HERE))
sys.path.insert(0, HERE)
from plugin_ipc import PluginIPC  # noqa: E402

import diagnose  # noqa: E402
import mcmod  # noqa: E402
import packs  # noqa: E402
import picker  # noqa: E402
import skins  # noqa: E402
import translate  # noqa: E402

ROUTES = [
    "pick",
    "mcmod", "names_zh", "mcmod_status", "mod_zh_status",
    "translate", "translate_batch", "skin/", "account/skin",
    "crash", "pack/sync", "pack/export", "pack/compare_file",
    "net_check", "save/list", "save/backup", "save/delete", "delete_preview",
]

ipc = PluginIPC()
data_dir = ipc.data_dir or os.path.join(HERE, "data")
os.makedirs(data_dir, exist_ok=True)

zh_dict = mcmod.ZhDict(os.path.join(data_dir, "zh.json"))
limiter = mcmod.RateLimiter()
translator = translate.Translator(os.path.join(data_dir, "translate.json"))
skin_dir = os.path.join(data_dir, "skins")
backup_dir = os.path.join(data_dir, "backups")
cache_lock = threading.Lock()


# ------------------------------------------------------------------ 工具

def ok(data):
    return 200, {"ok": True, "data": data}


def fail(message):
    return 200, {"ok": False, "error": str(message)}


def instance_dir(payload):
    """实例目录：问宿主要（隔离模式下的路径只有宿主算得对）。"""
    version = str(payload.get("instanceId") or payload.get("id") or "").strip()
    if not version:
        raise ValueError("缺少 instanceId")
    try:
        info = ipc.call("instance.get", {"versionId": version})
    except Exception as exc:                     # noqa: BLE001
        raise ValueError("问宿主实例目录失败：%s" % exc)
    path = str(info.get("instanceDir") or "")
    if not path or not os.path.isdir(path):
        raise ValueError("实例目录不存在：%s" % path)
    return path


def remember():
    with cache_lock:
        zh_dict.save()


# ------------------------------------------------------------------ 各接口

def api_mcmod(payload):
    name = str(payload.get("name") or "").strip()
    if not name:
        raise ValueError("缺少 name")
    hit, how = mcmod.lookup(name, zh_dict, limiter, offline=_offline(payload))
    if hit:
        remember()
    return ok({"found": bool(hit), "name": name, "zh": hit or "",
               "from": how, "url": zh_dict.get("url:" + name.lower()) or "",
               "status": limiter.status()})


def api_names_zh(payload):
    raw = str(payload.get("names") or "")
    names = [piece.strip() for piece in raw.split("|") if piece.strip()][:40]
    offline = _offline(payload)
    data = {}
    pending = []
    hints = {}
    for name in names:
        hit, how = mcmod.lookup(name, zh_dict, limiter, offline=offline)
        if hit:
            data[name] = hit
        else:
            pending.append(name)
            hints[name] = "未命中（MC百科没有查到这个英文名）" if not offline else "离线模式，只查本地词库"
    if data:
        remember()
    return ok({"names": data, "pending": pending, "hints": hints,
               "status": limiter.status(), "offline": offline})


def _offline(payload):
    value = payload.get("offline")
    return str(value).lower() not in ("0", "false", "")


def api_mcmod_status(payload):
    return ok(dict(limiter.status(), online=True, plugin="voxel-extras"))


def api_mod_zh_status(payload):
    return ok({"seed": 0, "learned": len(zh_dict), "index": len(zh_dict),
               "cacheFile": zh_dict.path, "online": True, "plugin": "voxel-extras"})


def api_translate(payload):
    text = str(payload.get("text") or payload.get("q") or "")
    target = str(payload.get("to") or payload.get("target") or "zh-CN")
    online = str(payload.get("online", "1")).lower() not in ("0", "false")
    value, how = translator.translate(text, target, online)
    if how in ("online", "builtin"):
        translator.save()
    return ok({"text": text, "result": value, "to": target, "from": how})


def api_translate_batch(payload):
    texts = payload.get("texts") or payload.get("items") or []
    if isinstance(texts, str):
        texts = [piece for piece in texts.split("|") if piece.strip()]
    texts = [str(item) for item in list(texts)[:80]]
    target = str(payload.get("to") or payload.get("target") or "zh-CN")
    online = str(payload.get("online", "1")).lower() not in ("0", "false")
    result = translator.batch(texts, target, online)
    if result:
        translator.save()
    return ok({"result": result, "missed": [t for t in texts if t not in result]})


def api_skin(name):
    data, how = skins.fetch(name, skin_dir)
    return 200, data, "image/png", how


def api_account_skin(payload):
    name = str(payload.get("name") or payload.get("account") or "steve")
    info = skins.head_preview(name, skin_dir)
    info["name"] = name
    return ok(info)


def api_crash(payload):
    return ok(diagnose.crash_report(instance_dir(payload)))


def api_pack_compare_file(payload):
    path = str(payload.get("path") or "").strip()
    if not path or not os.path.isfile(path):
        raise ValueError("整合包文件不存在")
    if not path.lower().endswith((".mrpack", ".zip")):
        raise ValueError("请选择 .mrpack 或 .zip 整合包")
    return ok(packs.compare(instance_dir(payload), path))


def api_pack_sync(payload):
    path = str(payload.get("path") or "").strip()
    if not path or not os.path.isfile(path):
        raise ValueError("整合包文件不存在")
    dry = str(payload.get("dryRun", "1")).lower() not in ("0", "false")
    return ok(packs.sync(instance_dir(payload), path, dry))


def api_pack_export(payload):
    target = instance_dir(payload)
    out = str(payload.get("out") or "").strip()
    if not out:
        out = os.path.join(os.path.dirname(target), os.path.basename(target) + ".mrpack")
    return ok(packs.export(
        target, out,
        str(payload.get("name") or os.path.basename(target)),
        str(payload.get("version") or "1.0.0"),
        str(payload.get("mcVersion") or ""),
        str(payload.get("loader") or "")))


def api_pick(payload):
    """原生文件选择框：内核做不到（WebView 没对话框、模块不许引 AWT），插件来。"""
    kind = str(payload.get("kind") or payload.get("type") or "file")
    title = str(payload.get("title") or ("选择文件夹" if kind == "folder" else "选择文件"))
    multiple = str(payload.get("multiple", "0")).lower() not in ("0", "false", "")
    types = payload.get("filetypes")
    filetypes = None
    if isinstance(types, list) and types:
        filetypes = [tuple(item) if isinstance(item, (list, tuple)) else ("文件", str(item))
                     for item in types]
    value = picker.pick(kind, title, multiple, filetypes)
    if value is None:
        return ok({"cancelled": True, "path": "", "paths": []})
    paths = value if isinstance(value, list) else [value]
    return ok({"cancelled": False, "path": paths[0] if paths else "", "paths": paths})


def api_net_check(payload):
    return ok(diagnose.net_check())


def api_save_list(payload):
    return ok(diagnose.list_saves(instance_dir(payload)))


def _save_path(payload):
    """只允许动实例 `saves/` 下、带 level.dat 的目录。"""
    base = os.path.join(instance_dir(payload), "saves")
    name = str(payload.get("name") or payload.get("path") or "").strip()
    if not name:
        raise ValueError("缺少存档名")
    target = os.path.abspath(os.path.join(base, name))
    if not target.startswith(os.path.abspath(base) + os.sep):
        raise ValueError("存档路径越界")
    if not os.path.isdir(target) or not os.path.isfile(os.path.join(target, "level.dat")):
        raise ValueError("这不是一个存档目录")
    return target


def api_save_backup(payload):
    target = _save_path(payload)
    archive = diagnose.backup_save(target, backup_dir)
    return ok({"backup": archive, "size": os.path.getsize(archive)})


def api_save_delete(payload):
    target = _save_path(payload)
    keep = str(payload.get("keepBackup", "1")).lower() not in ("0", "false")
    return ok(diagnose.delete_save(target, backup_dir, keep))


def api_delete_preview(payload):
    saves = diagnose.list_saves(instance_dir(payload))
    total = sum(item["size"] for item in saves)
    return ok({"saves": saves, "count": len(saves), "bytes": total, "keepsSaves": False,
               "note": "删除存档会先自动备份到插件目录"})


# ------------------------------------------------------------------ HTTP

#: 一个接口不区分 GET/POST：上游页面有的用 GET 有的用 POST，能答就答，
#: 少一条「方法不对」的坑（参数都从 query 或 JSON body 里取，取不到就是默认值）。
ROUTES_MAP = {
    "pick": api_pick,
    "mcmod": api_mcmod,
    "names_zh": api_names_zh,
    "mcmod_status": api_mcmod_status,
    "mod_zh_status": api_mod_zh_status,
    "translate": api_translate,
    "translate_batch": api_translate_batch,
    "account/skin": api_account_skin,
    "crash": api_crash,
    "pack/compare_file": api_pack_compare_file,
    "pack/sync": api_pack_sync,
    "pack/export": api_pack_export,
    "net_check": api_net_check,
    "save/list": api_save_list,
    "save/backup": api_save_backup,
    "save/delete": api_save_delete,
    "delete_preview": api_delete_preview,
}


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.0"          # keep-alive 会让复用的连接偶发挂住

    def log_message(self, fmt, *args):
        pass

    def _send(self, code, payload, content_type="application/json; charset=utf-8", extra=None):
        body = payload if isinstance(payload, bytes) else json.dumps(
            payload, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        for key, value in (extra or {}).items():
            self.send_header(key, value)
        self.end_headers()
        self.wfile.write(body)

    def _payload(self):
        if self.command == "GET":
            parsed = urlparse(self.path)
            return {key: values[0] for key, values in parse_qs(parsed.query).items()}
        length = int(self.headers.get("Content-Length") or 0)
        raw = self.rfile.read(length) if length else b"{}"
        try:
            data = json.loads(raw.decode("utf-8"))
            return data if isinstance(data, dict) else {}
        except Exception:
            return {}

    def do_HEAD(self):
        self._send(200, b"")

    def do_GET(self):
        self._dispatch()

    def do_POST(self):
        self._dispatch()

    def _dispatch(self):
        parsed = urlparse(self.path)
        endpoint = parsed.path.lstrip("/")
        try:
            if endpoint.startswith("skin/"):
                name = endpoint[len("skin/"):]
                code, body, content_type, how = api_skin(name)
                self._send(code, body, content_type, {"X-Skin-From": how})
                return
            handler = ROUTES_MAP.get(endpoint)
            if handler is None:
                self._send(200, {"ok": False, "error": "插件不处理这个接口：%s" % endpoint})
                return
            status, payload = handler(self._payload())
            self._send(status, payload)
        except ValueError as exc:
            self._send(200, {"ok": False, "error": str(exc)})
        except Exception as exc:                  # noqa: BLE001
            self._send(200, {"ok": False, "error": "插件内部错误：%s" % exc})


# ------------------------------------------------------------------ 启动

def main():
    ipc.start()
    ipc.wait_initialized()

    server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    base = "http://127.0.0.1:%d" % server.server_address[1]
    threading.Thread(target=server.serve_forever, daemon=True).start()
    ipc.log("补全接口服务：%s" % base)

    try:
        registered = ipc.call("plugin.api.register", {
            "plugin": ipc.plugin_id or "voxel-extras",
            "base": base,
            "title": "网页补全包",
            "routes": ROUTES,
        })
        ipc.log("已向宿主登记 %d 个接口：%s"
                % (len(registered.get("routes") or ROUTES), ", ".join(ROUTES[:6]) + " …"))
    except Exception as exc:                      # noqa: BLE001
        ipc.log("登记接口失败（网页界面会回落到内核实现）：%s" % exc)

    ipc.log("词库 %d 条；存档备份目录 %s" % (len(zh_dict), backup_dir))
    ipc.loop()


if __name__ == "__main__":
    main()
