package com.forgottenmelody.auth;

import com.forgottenmelody.download.HttpUtil;
import com.forgottenmelody.util.Json;

import java.io.IOException;
import java.net.URLEncoder;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 微软账号（Microsoft Account）现代化登录：OAuth 2.0 设备码流程。
 *
 * <p>流程：设备码 → 用户浏览器授权 → 轮询令牌 → Xbox Live 认证 → XSTS 授权 →
 * Minecraft 服务令牌 → 玩家档案。最终得到可用于启动的 {@link AuthResult}
 * （userType = {@code msa}，accessToken 为 Minecraft 服务令牌）。
 *
 * <p>{@link #CLIENT_ID} 为公开的 Xbox Live 客户端 ID（第三方启动器常用），
 * 如需使用自己的 Azure AD 应用，替换该常量即可。
 */
public final class MicrosoftAuth {

    /** Xbox Live 公开客户端 ID；可替换为自建 Azure AD 应用注册的 client_id。 */
    public static final String CLIENT_ID = "00000000402b5328";
    public static final String SCOPE = "XboxLive.signin offline_access";

    private static final String DEVICE_URL =
            "https://login.microsoftonline.com/consumers/oauth2/v2.0/devicecode";
    private static final String TOKEN_URL =
            "https://login.microsoftonline.com/consumers/oauth2/v2.0/token";
    private static final String GRANT_DEVICE =
            "urn:ietf:params:oauth:grant-type:device_code";
    private static final String XBL_URL = "https://user.auth.xboxlive.com/user/authenticate";
    private static final String XSTS_URL = "https://xsts.auth.xboxlive.com/xsts/authorize";
    private static final String MC_LOGIN_URL =
            "https://api.minecraftservices.com/authentication/login_with_xbox";
    private static final String MC_PROFILE_URL =
            "https://api.minecraftservices.com/minecraft/profile";

    /** 设备码回调：UI 据此展示 userCode 与 verificationUri 供用户浏览器授权。 */
    public interface DeviceCodeListener {
        void onDeviceCode(String userCode, String verificationUri, String message);
    }

    private MicrosoftAuth() {
    }

    /**
     * 执行微软账号登录（阻塞，须在工作线程调用）。
     *
     * @throws AuthException 携带可读中文错误信息。
     */
    public static AuthResult authenticate(DeviceCodeListener listener) throws AuthException {
        // 1. 获取设备码
        String deviceResp;
        try {
            deviceResp = postForm(DEVICE_URL,
                    form("client_id", CLIENT_ID, "scope", SCOPE));
        } catch (IOException e) {
            throw new AuthException("无法连接微软登录服务：" + brief(e.getMessage()));
        }
        Map<String, Object> d = Json.obj(Json.parse(deviceResp));
        String deviceCode = Json.str(d.get("device_code"));
        String userCode = Json.str(d.get("user_code"));
        String verificationUri = Json.str(d.get("verification_uri"));
        String message = Json.str(d.get("message"));
        long interval = Json.lng(d.get("interval"), 5);
        long expiresIn = Json.lng(d.get("expires_in"), 900);
        if (deviceCode == null || userCode == null || verificationUri == null) {
            throw new AuthException("无法获取登录验证码");
        }
        listener.onDeviceCode(userCode, verificationUri, message);

        // 2. 轮询令牌
        long deadline = System.currentTimeMillis() + expiresIn * 1000L;
        long wait = Math.max(2, interval);
        String msaToken = null;
        while (System.currentTimeMillis() < deadline) {
            sleep(wait);
            String tokenResp;
            try {
                tokenResp = postForm(TOKEN_URL, form(
                        "grant_type", GRANT_DEVICE,
                        "client_id", CLIENT_ID,
                        "device_code", deviceCode));
            } catch (IOException e) {
                Map<String, Object> err = parseErrorBody(e.getMessage());
                String errCode = Json.str(err.get("error"));
                if ("authorization_pending".equals(errCode)) {
                    continue;
                }
                if ("slow_down".equals(errCode)) {
                    wait += 5;
                    continue;
                }
                if ("authorization_declined".equals(errCode)) {
                    throw new AuthException("你已拒绝本次授权");
                }
                if ("expired_token".equals(errCode) || "bad_verification_code".equals(errCode)) {
                    throw new AuthException("验证码已过期，请重新登录");
                }
                throw new AuthException("登录失败：" + (errCode == null ? brief(e.getMessage()) : errCode));
            }
            Map<String, Object> t = Json.obj(Json.parse(tokenResp));
            if (t == null) {
                throw new AuthException("登录响应格式错误");
            }
            msaToken = Json.str(t.get("access_token"));
            if (msaToken != null && !msaToken.isEmpty()) {
                break;
            }
            throw new AuthException("登录响应缺少 access_token");
        }
        if (msaToken == null) {
            throw new AuthException("登录超时，请重新登录");
        }

        // 3. Xbox Live 认证（XBL）
        String xblToken = xblAuthenticate(msaToken);

        // 4. XSTS 授权
        String xstsToken;
        String uhs;
        try {
            String xstsBody = "{\"Properties\":{\"SandboxId\":\"RETAIL\",\"UserTokens\":[\""
                    + esc(xblToken) + "\"]},\"RelyingParty\":\"rp://api.minecraftservices.com/\",\"TokenType\":\"JWT\"}";
            Map<String, Object> xsts = Json.obj(Json.parse(HttpUtil.postJson(XSTS_URL, xstsBody)));
            if (xsts == null) {
                throw new AuthException("Xbox Live 授权失败");
            }
            xstsToken = Json.str(xsts.get("Token"));
            uhs = xuiUhs(xsts);
        } catch (IOException e) {
            throw new AuthException(xstsErrorMessage(e.getMessage()));
        }
        if (xstsToken == null || uhs == null) {
            throw new AuthException("Xbox Live 授权失败");
        }

        // 5. Minecraft 服务令牌
        String mcBody = "{\"identityToken\":\"XBL3.0 x=" + uhs + ";" + xstsToken + "\"}";
        String mcToken;
        try {
            Map<String, Object> mc = Json.obj(Json.parse(HttpUtil.postJson(MC_LOGIN_URL, mcBody)));
            mcToken = mc == null ? null : Json.str(mc.get("access_token"));
        } catch (IOException e) {
            throw new AuthException("获取 Minecraft 令牌失败：" + brief(e.getMessage()));
        }
        if (mcToken == null || mcToken.isEmpty()) {
            throw new AuthException("获取 Minecraft 令牌失败");
        }

        // 6. 玩家档案
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("Authorization", "Bearer " + mcToken);
        String profileResp;
        try {
            profileResp = HttpUtil.getString(MC_PROFILE_URL, headers);
        } catch (IOException e) {
            if (e.getMessage() != null && e.getMessage().contains("404")) {
                throw new AuthException("该账号未拥有 Minecraft（Java 版）");
            }
            throw new AuthException("获取玩家档案失败：" + brief(e.getMessage()));
        }
        Map<String, Object> p = Json.obj(Json.parse(profileResp));
        if (p == null) {
            throw new AuthException("玩家档案格式错误");
        }
        String uuid = Json.str(p.get("id"), "");
        String name = Json.str(p.get("name"), "");
        if (uuid.isEmpty() || name.isEmpty()) {
            throw new AuthException("玩家档案格式错误");
        }
        return new AuthResult(mcToken, "", uuid, name, "msa",
                new LinkedHashMap<String, String>());
    }

    private static String xblAuthenticate(String msaToken) throws AuthException {
        String body = "{\"Properties\":{\"AuthMethod\":\"RPS\",\"SiteName\":\"user.auth.xboxlive.com\","
                + "\"RpsTicket\":\"d=" + esc(msaToken) + "\"},"
                + "\"RelyingParty\":\"http://auth.xboxlive.com\",\"TokenType\":\"JWT\"}";
        try {
            Map<String, Object> m = Json.obj(Json.parse(HttpUtil.postJson(XBL_URL, body)));
            String token = Json.str(m.get("Token"));
            if (token == null || token.isEmpty()) {
                throw new AuthException("Xbox Live 认证失败");
            }
            return token;
        } catch (IOException e) {
            throw new AuthException("Xbox Live 认证失败：" + brief(e.getMessage()));
        }
    }

    private static String xuiUhs(Map<String, Object> xsts) {
        Map<String, Object> display = Json.obj(xsts.get("DisplayClaims"));
        if (display == null) {
            return null;
        }
        List<Object> xui = Json.list(display.get("xui"));
        if (xui == null || xui.isEmpty()) {
            return null;
        }
        Map<String, Object> first = Json.obj(xui.get(0));
        return first == null ? null : Json.str(first.get("uhs"));
    }

    /** 提取 XSTS 的 XErr 并转成中文提示。 */
    private static String xstsErrorMessage(String httpMessage) {
        Map<String, Object> body = parseErrorBody(httpMessage);
        String xErr = Json.str(body.get("XErr"));
        long code = parseXErr(xErr);
        switch ((int) code) {
            case 0x8015DC00:
                return "该账号尚未加入 Xbox Live";
            case 0x8015DC01:
                return "Xbox Live 服务不可用";
            case 0x8015DC02:
                return "Xbox Live 账户信息不完整";
            case 0x8015DC03:
                return "该国家/地区无法访问 Xbox Live";
            case 0x8015DC04:
            case 0x8015DC05:
            case 0x8015DC06:
                return "需要成年人的账户才能登录（儿童账户）";
            case 0x8015DC08:
                return "该账号是儿童账户，需由家长添加到家庭";
            default:
                return "Xbox Live 授权失败" + (xErr == null ? "" : "（XErr " + xErr + "）");
        }
    }

    /**
     * 解析 XSTS 的 XErr。API 通常返回十进制数字（如 2148916227），个别实现返回
     * 十六进制字符串（如 0x8015DC03）；两者都兼容。
     */
    private static long parseXErr(String xErr) {
        if (xErr == null) {
            return -1;
        }
        String s = xErr.trim();
        if (s.isEmpty()) {
            return -1;
        }
        try {
            return Long.parseLong(s);   // 十进制
        } catch (NumberFormatException ignored) {
            // 继续尝试十六进制
        }
        String hex = s.startsWith("0x") || s.startsWith("0X") ? s.substring(2) : s;
        try {
            return Long.parseLong(hex, 16);
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    private static Map<String, Object> parseErrorBody(String httpMessage) {
        if (httpMessage == null) {
            return new LinkedHashMap<String, Object>();
        }
        int idx = httpMessage.indexOf('{');
        if (idx < 0) {
            return new LinkedHashMap<String, Object>();
        }
        try {
            Map<String, Object> m = Json.obj(Json.parse(httpMessage.substring(idx)));
            return m == null ? new LinkedHashMap<String, Object>() : m;
        } catch (RuntimeException e) {
            return new LinkedHashMap<String, Object>();
        }
    }

    private static String postForm(String url, String body) throws IOException {
        return HttpUtil.postForm(url, body);
    }

    private static String form(String... kv) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < kv.length; i += 2) {
            if (i > 0) {
                sb.append('&');
            }
            sb.append(kv[i]).append('=').append(urlEncode(kv[i + 1]));
        }
        return sb.toString();
    }

    private static String urlEncode(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    private static void sleep(long seconds) throws AuthException {
        try {
            Thread.sleep(seconds * 1000L);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AuthException("登录已取消");
        }
    }

    private static String esc(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r");
    }

    /** 截断异常消息：合并换行并限制长度，避免弹窗显示超长 HTML/JSON 响应体。 */
    private static String brief(String msg) {
        if (msg == null) {
            return "";
        }
        String s = msg.replace('\n', ' ').replace('\r', ' ').trim();
        if (s.length() > 200) {
            s = s.substring(0, 200) + "...";
        }
        return s;
    }

    /** 认证异常，message 为面向用户的中文提示。 */
    public static final class AuthException extends Exception {
        public AuthException(String message) {
            super(message);
        }
    }
}
