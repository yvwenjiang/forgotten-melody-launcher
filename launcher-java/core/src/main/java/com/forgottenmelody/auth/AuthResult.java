/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.auth;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Mojang Yggdrasil 认证结果，承载启动游戏所需的全部会话字段。
 */
public final class AuthResult {

    public final String accessToken;
    public final String clientToken;
    public final String uuid;
    public final String playerName;
    public final String userType;
    public final Map<String, String> userProperties;

    /** 微软账号的 XUID（1.20.5+ 的 {@code --xuid} 需要）；离线账号为空。 */
    public String xuid = "";
    /** 登录使用的微软客户端 ID（{@code --clientId}）；离线账号为空。 */
    public String clientId = "";
    /** 外置登录服务器地址（authlib-injector）；其它账号为空。 */
    public String authlibServer = "";
    /** 微软 OAuth refresh token；只用于续期，不进入游戏启动参数或 RPC 展示数据。 */
    public String microsoftRefreshToken = "";

    public AuthResult(String accessToken, String clientToken, String uuid, String playerName,
                      String userType, Map<String, String> userProperties) {
        this.accessToken = accessToken;
        this.clientToken = clientToken;
        this.uuid = uuid;
        this.playerName = playerName;
        this.userType = userType;
        this.userProperties = userProperties;
    }

    /** 序列化为 ${user_properties} 令牌所需 JSON（数组形式）。 */
    public String userPropertiesJson() {
        StringBuilder sb = new StringBuilder("[");
        boolean first = true;
        if (userProperties != null) {
            for (Map.Entry<String, String> e : userProperties.entrySet()) {
                if (!first) {
                    sb.append(',');
                }
                first = false;
                sb.append("{\"name\":\"").append(esc(e.getKey()))
                        .append("\",\"value\":\"").append(esc(e.getValue())).append("\"}");
            }
        }
        return sb.append(']').toString();
    }

    /** 旧版会话格式：token:accessToken:uuid（1.6 系列 ${auth_session}）。 */
    public String legacySession() {
        return "token:" + accessToken + ":" + uuid;
    }

    private static String esc(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    public static AuthResult empty(String playerName) {
        return new AuthResult("", "", "", playerName, "mojang", new LinkedHashMap<String, String>());
    }
}
