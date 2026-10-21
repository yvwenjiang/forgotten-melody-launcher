package com.forgottenmelody.auth;

import com.forgottenmelody.download.HttpUtil;
import com.forgottenmelody.util.Json;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Mojang 正版认证服务，还原原版启动器的 authenticate 流程：
 * <ul>
 *   <li>固定 clientToken {@code 88888888-8888-8888-8888-888888888888}（逆向所得）；</li>
 *   <li>请求体携带 {@code agent=Minecraft}、用户名、密码与 {@code requestUser=true}；</li>
 *   <li>从 selectedProfile 取玩家名/UUID，从 user.properties 取皮肤等属性。</li>
 * </ul>
 */
public final class AuthService {

    public static final String AUTH_URL = "https://authserver.mojang.com/authenticate";
    public static final String CLIENT_TOKEN = "88888888-8888-8888-8888-888888888888";

    private AuthService() {
    }

    /**
     * 认证并返回会话信息。
     *
     * @throws AuthException 携带可读的中文错误信息（用户名或密码错误等）。
     */
    public static AuthResult authenticate(String username, String password) throws AuthException {
        if (username == null || username.trim().isEmpty()) {
            throw new AuthException("请输入用户名");
        }
        if (password == null || password.isEmpty()) {
            throw new AuthException("请输入密码");
        }
        String body = "{\"agent\":{\"name\":\"Minecraft\",\"version\":1},"
                + "\"username\":\"" + esc(username) + "\","
                + "\"password\":\"" + esc(password) + "\","
                + "\"clientToken\":\"" + CLIENT_TOKEN + "\","
                + "\"requestUser\":true}";
        String resp;
        try {
            resp = HttpUtil.postJson(AUTH_URL, body);
        } catch (java.io.IOException e) {
            throw new AuthException(readErrorMessage(e.getMessage()));
        }

        Object root;
        try {
            root = Json.parse(resp);
        } catch (RuntimeException e) {
            throw new AuthException("认证响应解析失败：" + e.getMessage());
        }
        Map<String, Object> m = Json.obj(root);
        if (m == null) {
            throw new AuthException("认证响应格式错误");
        }
        String accessToken = Json.str(m.get("accessToken"), "");
        Object profileObj = m.get("selectedProfile");
        Map<String, Object> profile = Json.obj(profileObj);
        String uuid = profile == null ? "" : Json.str(profile.get("id"), "");
        String name = profile == null ? username : Json.str(profile.get("name"), username);

        Map<String, String> props = new LinkedHashMap<String, String>();
        Map<String, Object> user = Json.obj(m.get("user"));
        if (user != null) {
            List<Object> list = Json.list(user.get("properties"));
            if (list != null) {
                for (Object o : list) {
                    Map<String, Object> p = Json.obj(o);
                    if (p != null) {
                        String n = Json.str(p.get("name"));
                        String v = Json.str(p.get("value"));
                        if (n != null && v != null) {
                            props.put(n, v);
                        }
                    }
                }
            }
        }
        return new AuthResult(accessToken, CLIENT_TOKEN, uuid, name, "mojang", props);
    }

    /** 从 Mojang 错误体提取 errorMessage，失败时给出通用中文提示。 */
    private static String readErrorMessage(String httpMessage) {
        if (httpMessage == null) {
            return "网络错误：无法连接 Mojang 认证服务器";
        }
        int idx = httpMessage.indexOf('{');
        if (idx >= 0) {
            try {
                Object root = Json.parse(httpMessage.substring(idx));
                Map<String, Object> m = Json.obj(root);
                if (m != null) {
                    String em = Json.str(m.get("errorMessage"));
                    if (em != null && !em.isEmpty()) {
                        if (em.contains("Invalid credentials")) {
                            return "用户名或密码错误";
                        }
                        if (em.contains("rate limit") || em.contains("too many")) {
                            return "登录过于频繁，请稍后再试";
                        }
                        return em;
                    }
                }
            } catch (RuntimeException ignored) {
                // 回退到通用提示
            }
        }
        return "登录失败（" + httpMessage + "）";
    }

    private static String esc(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r");
    }

    /** 认证异常，message 为面向用户的中文提示。 */
    public static final class AuthException extends Exception {
        public AuthException(String message) {
            super(message);
        }
    }
}
