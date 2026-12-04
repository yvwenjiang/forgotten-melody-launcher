# -*- coding: utf-8 -*-
"""账号：离线登录 / 微软正版登录（设备码流程）"""
import os
import json
import time
import uuid
import hashlib

from . import net
from .util import write_json

AUTHORITY = "https://login.microsoftonline.com/consumers/oauth2/v2.0"
SCOPE = "XboxLive.signin offline_access"

_pending = {}   # device_code -> info


# ---------------- 离线 ----------------
def offline_uuid(name):
    h = hashlib.md5(("OfflinePlayer:" + name).encode("utf-8")).digest()
    b = bytearray(h)
    b[6] = (b[6] & 0x0F) | 0x30
    b[8] = (b[8] & 0x3F) | 0x80
    return uuid.UUID(bytes=bytes(b)).hex


def make_offline(name):
    name = (name or "").strip()
    if not name:
        raise ValueError("玩家名不能为空")
    if len(name) > 16:
        raise ValueError("玩家名不能超过 16 个字符")
    return {
        "id": "offline-" + offline_uuid(name),
        "type": "offline",
        "name": name,
        "uuid": offline_uuid(name),
        "accessToken": "0" * 32,
        "skin": None,
        "createdAt": int(time.time()),
    }


# ---------------- 微软 ----------------
def ms_start_device(client_id):
    if not client_id:
        raise ValueError("缺少 Microsoft Client ID")
    r = net.http_post_form(AUTHORITY + "/devicecode", {
        "client_id": client_id,
        "scope": SCOPE,
    })
    if r.get("error") or not r.get("device_code"):
        desc = r.get("error_description") or r.get("error") or "未知错误"
        raise RuntimeError("获取设备码失败：%s" % desc)
    info = {
        "device_code": r["device_code"],
        "user_code": r.get("user_code"),
        "verification_uri": r.get("verification_uri") or "https://microsoft.com/link",
        "expires_in": r.get("expires_in", 900),
        "interval": max(2, int(r.get("interval", 5))),
        "created": time.time(),
        "client_id": client_id,
    }
    _pending[info["device_code"]] = info
    return info


def ms_poll(device_code):
    """轮询一次。返回 dict: {status: pending|ok|error, ...}"""
    info = _pending.get(device_code)
    if not info:
        return {"status": "error", "error": "设备码已失效，请重新发起登录"}
    if time.time() - info["created"] > info["expires_in"]:
        _pending.pop(device_code, None)
        return {"status": "error", "error": "设备码已过期，请重新发起登录"}

    r = net.http_post_form(AUTHORITY + "/token", {
        "grant_type": "urn:ietf:params:oauth:grant-type:device_code",
        "client_id": info["client_id"],
        "device_code": device_code,
    })
    err = r.get("error")
    if err == "authorization_pending":
        return {"status": "pending", "message": "等待你在浏览器中完成登录…"}
    if err == "slow_down":
        info["interval"] += 2
        return {"status": "pending", "message": "稍等，正在轮询…"}
    if err == "authorization_declined":
        return {"status": "error", "error": "你取消了授权"}
    if err == "expired_token":
        return {"status": "error", "error": "设备码已过期，请重新发起登录"}
    if err or not r.get("access_token"):
        return {"status": "error", "error": r.get("error_description") or err or "登录失败"}

    _pending.pop(device_code, None)
    try:
        acc = _login_chain(r["access_token"], r.get("refresh_token"), info["client_id"])
        acc["id"] = "ms-" + acc["uuid"]
        return {"status": "ok", "account": acc}
    except Exception as e:
        return {"status": "error", "error": str(e)}


def _login_chain(ms_token, refresh_token=None, client_id=""):
    # 1. Xbox Live
    r = net.http_post_json("https://user.auth.xboxlive.com/user/authenticate", {
        "Properties": {
            "AuthMethod": "RPS",
            "SiteName": "user.auth.xboxlive.com",
            "RpsTicket": "d=" + ms_token,
        },
        "RelyingParty": "http://auth.xboxlive.com",
        "TokenType": "JWT",
    })
    xbl_token = r.get("Token")
    if not xbl_token:
        raise RuntimeError("Xbox Live 认证失败：%s" % json.dumps(r)[:300])
    uhs = (((r.get("DisplayClaims") or {}).get("xui") or [{}])[0]).get("uhs")
    if not uhs:
        raise RuntimeError("Xbox Live 认证缺少 uhs")

    # 2. XSTS
    r2 = net.http_post_json("https://xsts.auth.xboxlive.com/xsts/authorize", {
        "Properties": {"SandboxId": "RETAIL", "UserTokens": [xbl_token]},
        "RelyingParty": "rp://api.minecraftservices.com/",
        "TokenType": "JWT",
    })
    xsts = r2.get("Token")
    if not xsts:
        xerr = r2.get("XErr")
        hint = ""
        if xerr == 2148916233:
            hint = "该微软账号还没有创建 Xbox 档案，请先访问 xbox.com 创建"
        elif xerr == 2148916238:
            hint = "该账号是未成年人账号，需要加入家庭组"
        elif xerr == 2148916227:
            hint = "该账号已被 Xbox 封禁"
        raise RuntimeError("XSTS 授权失败%s" % ("：" + hint if hint else " 错误码 %s" % xerr))

    # 3. Minecraft
    r3 = net.http_post_json("https://api.minecraftservices.com/authentication/login_with_xbox", {
        "identityToken": "XBL3.0 x=%s;%s" % (uhs, xsts),
    })
    mc_token = r3.get("access_token")
    if not mc_token:
        raise RuntimeError("Minecraft 认证失败：%s" % json.dumps(r3)[:300])

    # 4. 档案
    prof = {}
    try:
        prof = net.http_get_json("https://api.minecraftservices.com/minecraft/profile",
                                 headers={"Authorization": "Bearer " + mc_token})
    except Exception:
        prof = {}
    if not prof.get("id"):
        raise RuntimeError("该账号没有购买 Minecraft（Java 版），无法使用正版登录")

    skin = None
    if prof.get("skins"):
        skin = prof["skins"][0].get("url")
    return {
        "type": "microsoft",
        "name": prof.get("name"),
        "uuid": prof.get("id"),
        "accessToken": mc_token,
        "refreshToken": refresh_token,
        "msToken": ms_token,
        "xuid": ((prof.get("capabilities") or {}) and None) or "",
        "clientId": client_id,
        "skin": skin,
        "expiresAt": int(time.time()) + int(r3.get("expires_in", 86400)),
        "createdAt": int(time.time()),
    }


def ms_refresh(acc):
    """用 refresh_token 续期"""
    rt = acc.get("refreshToken")
    cid = acc.get("clientId") or ""
    if not rt:
        raise RuntimeError("没有 refresh_token，请重新登录")
    r = net.http_post_form(AUTHORITY + "/token", {
        "grant_type": "refresh_token",
        "client_id": cid,
        "refresh_token": rt,
        "scope": SCOPE,
    })
    if not r.get("access_token"):
        raise RuntimeError("刷新令牌失败：%s" % (r.get("error_description") or r.get("error")))
    new = _login_chain(r["access_token"], r.get("refresh_token") or rt, cid)
    new["id"] = acc["id"]
    return new
