/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.auth;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.UUID;

/**
 * 启动器账号模型：支持两种账号类型。
 *
 * <ul>
 *   <li>{@link Type#MICROSOFT}：微软正版账号（设备码登录后的 Minecraft 服务令牌 + 档案）。</li>
 *   <li>{@link Type#OFFLINE}：离线账号（仅玩家名，UUID 由名字按官方离线规则派生）。</li>
 * </ul>
 *
 * <p>账号不存储密码；微软账号保存 Minecraft 服务访问令牌与 OAuth refresh token，
 * refresh token 仅用于续期，并与离线账号严格隔离。
 */
public final class Account {

    public enum Type {
        OFFLINE, MICROSOFT, AUTHLIB;

        static Type from(String s) {
            if ("microsoft".equalsIgnoreCase(s)) {
                return MICROSOFT;
            }
            if ("authlib".equalsIgnoreCase(s)) {
                return AUTHLIB;
            }
            return OFFLINE;
        }

        String id() {
            switch (this) {
                case MICROSOFT:
                    return "microsoft";
                case AUTHLIB:
                    return "authlib";
                default:
                    return "offline";
            }
        }
    }

    public final Type type;
    public final String name;         // 离线：玩家名；正版：Minecraft 档案名
    public final String uuid;         // 离线：派生 UUID；正版：Mojang UUID（无连字符）
    public final String accessToken;  // 离线：空；正版：Minecraft 服务令牌
    public String xuid = "";          // 正版：XUID（1.20.5+ 启动参数使用）
    public String clientId = "";      // 正版：登录用的微软客户端 ID
    public String server = "";        // 外置登录：authlib-injector 服务器地址
    public String microsoftRefreshToken = ""; // 微软 OAuth 刷新令牌

    public Account(Type type, String name, String uuid, String accessToken) {
        this.type = type == null ? Type.OFFLINE : type;
        this.name = name == null ? "" : name.trim();
        this.uuid = uuid == null ? "" : uuid;
        this.accessToken = accessToken == null ? "" : accessToken;
    }

    /** 创建离线账号：按名字派生官方离线 UUID（与官方服务器一致）。 */
    public static Account offline(String name) {
        String n = name == null ? "" : name.trim();
        if (n.isEmpty()) {
            n = "Player";
        }
        return new Account(Type.OFFLINE, n, offlineUuid(n), "");
    }

    /** 由微软登录结果创建正版账号。 */
    public static Account microsoft(AuthResult result) {
        Account account = new Account(Type.MICROSOFT, result.playerName, result.uuid,
                result.accessToken);
        account.xuid = result.xuid == null ? "" : result.xuid;
        account.clientId = result.clientId == null ? "" : result.clientId;
        account.microsoftRefreshToken = result.microsoftRefreshToken == null
                ? "" : result.microsoftRefreshToken;
        return account;
    }

    /** 由外置登录结果创建第三方账号。 */
    public static Account authlib(AuthResult result, String server) {
        Account account = new Account(Type.AUTHLIB, result.playerName, result.uuid,
                result.accessToken);
        account.server = server == null ? "" : server;
        return account;
    }

    /** 转成启动游戏所需的 {@link AuthResult}。 */
    public AuthResult toAuthResult() {
        String userType = type == Type.MICROSOFT ? "msa" : "mojang";
        AuthResult result = new AuthResult(accessToken, "", uuid, name, userType,
                new LinkedHashMap<String, String>());
        result.xuid = xuid == null ? "" : xuid;
        result.clientId = clientId == null ? "" : clientId;
        result.authlibServer = server == null ? "" : server;
        result.microsoftRefreshToken = microsoftRefreshToken == null ? "" : microsoftRefreshToken;
        return result;
    }

    /** 是否代表同一个账号（同类型 + 同名），用于更新而非重复添加。 */
    public boolean sameIdentity(Account other) {
        return other != null && type == other.type && name.equals(other.name);
    }

    public String label() {
        if (type == Type.MICROSOFT) {
            return "正版 " + name;
        }
        if (type == Type.AUTHLIB) {
            return "外置 " + name;
        }
        return "离线 " + name;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof Account)) {
            return false;
        }
        Account other = (Account) o;
        return type == other.type && name.equals(other.name);
    }

    @Override
    public int hashCode() {
        int result = type.hashCode();
        result = 31 * result + name.hashCode();
        return result;
    }

    @Override
    public String toString() {
        return label();
    }

    /** 官方离线 UUID：UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(UTF_8))。 */
    private static String offlineUuid(String name) {
        byte[] bytes = ("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8);
        return UUID.nameUUIDFromBytes(bytes).toString().replace("-", "");
    }
}
