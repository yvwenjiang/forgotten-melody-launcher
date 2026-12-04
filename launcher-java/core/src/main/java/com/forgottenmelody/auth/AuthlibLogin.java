/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.auth;

import com.forgottenmelody.download.HttpUtil;
import com.forgottenmelody.util.Json;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 第三方（外置 / authlib-injector）登录：任何兼容 Yggdrasil 的服务端。
 *
 * <p>常见服务商：LittleSkin、Blessing Skin 自建站、统一通行证等。
 * 只把服务器地址、角色名和访问令牌写入本地账号文件，<b>不保存密码</b>。
 * 游戏端通过 {@code -javaagent:authlib-injector.jar=<服务器地址>} 接受该令牌。
 */
public final class AuthlibLogin {

    private AuthlibLogin() {
    }

    /** 规整服务器地址（去掉末尾 / 与 /authserver）。 */
    public static String normalize(String server) {
        String s = server == null ? "" : server.trim();
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        if (s.endsWith("/authserver")) {
            s = s.substring(0, s.length() - "/authserver".length());
        }
        return s;
    }

    /**
     * 用用户名 + 密码登录外置服务端，返回可直接启动游戏的会话。
     */
    public static AuthResult login(String server, String username, String password)
            throws IOException {
        String base = normalize(server);
        if (base.isEmpty()) {
            throw new IOException("请填写外置登录服务器地址");
        }
        if (username == null || username.trim().isEmpty()) {
            throw new IOException("请填写邮箱 / 用户名");
        }
        if (password == null || password.isEmpty()) {
            throw new IOException("请填写密码");
        }
        String clientToken = UUID.randomUUID().toString().replace("-", "");
        Map<String, Object> agent = new LinkedHashMap<String, Object>();
        agent.put("name", "Minecraft");
        agent.put("version", 1);
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("agent", agent);
        body.put("username", username.trim());
        body.put("password", password);
        body.put("clientToken", clientToken);
        body.put("requestUser", Boolean.FALSE);

        String response;
        try {
            response = HttpUtil.postJson(base + "/authserver/authenticate", Json.stringify(body));
        } catch (IOException e) {
            String message = e.getMessage() == null ? "" : e.getMessage();
            String friendly = yggdrasilError(message);
            if (friendly != null) {
                throw new IOException("外置登录失败：" + friendly);
            }
            throw new IOException("无法连接外置登录服务器：" + base + "\n" + message);
        }
        Map<String, Object> root = Json.obj(Json.parse(response));
        if (root == null) {
            throw new IOException("外置登录返回了无法解析的内容");
        }
        String error = Json.str(root.get("errorMessage"), "");
        if (error.isEmpty()) {
            error = Json.str(root.get("error"), "");
        }
        String token = Json.str(root.get("accessToken"), "");
        String uuid = "";
        String name = "";
        Map<String, Object> profile = Json.obj(root.get("selectedProfile"));
        if (profile != null) {
            uuid = Json.str(profile.get("id"), "").replace("-", "");
            name = Json.str(profile.get("name"), "");
        }
        if (token.isEmpty() || uuid.isEmpty() || name.isEmpty()) {
            throw new IOException(error.isEmpty()
                    ? "外置登录失败：账号或密码错误，或该账号没有可用角色"
                    : "外置登录失败：" + error);
        }
        AuthResult result = new AuthResult(token, clientToken, uuid, name, "mojang",
                new LinkedHashMap<String, String>());
        result.authlibServer = base;
        return result;
    }

    /** 从 HTTP 错误响应的 JSON 里提取 errorMessage。 */
    private static String yggdrasilError(String message) {
        int brace = message.indexOf('{');
        if (brace < 0) {
            return null;
        }
        try {
            Map<String, Object> root = Json.obj(Json.parse(message.substring(brace)));
            if (root == null) {
                return null;
            }
            String text = Json.str(root.get("errorMessage"), "");
            if (text.isEmpty()) {
                text = Json.str(root.get("error"), "");
            }
            return text.isEmpty() ? null : text;
        } catch (Exception e) {
            return null;
        }
    }

    /** 探测服务端是否像 authlib-injector 兼容站（用于填写地址后即时校验）。 */
    public static boolean probe(String server) {
        String base = normalize(server);
        if (base.isEmpty()) {
            return false;
        }
        try {
            String body = HttpUtil.getString(base + "/authserver/");
            Map<String, Object> root = Json.obj(Json.parse(body));
            return root != null
                    && (root.containsKey("meta") || root.containsKey("skinDomains"));
        } catch (Exception e) {
            return false;
        }
    }
}
