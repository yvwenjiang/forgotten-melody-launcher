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
 * <p>设备码端点有两套，按 client_id 形态自动选择：
 * <ul>
 *   <li>{@code 00000000402b5328} 这类纯数字 ID 属于 Microsoft 账号（MSA）应用，
 *       必须走 {@code login.live.com}；</li>
 *   <li>GUID 形式（含 {@code -}）属于 Azure AD 应用注册，走
 *       {@code login.microsoftonline.com/consumers}。</li>
 * </ul>
 * 早期版本把 MSA 客户端 ID 发到 consumers 端点，会返回
 * {@code AADSTS700016: Application with identifier '...' was not found}，
 * 这是之前「微软账号无法登录」的根因。
 *
 * <p>可用系统属性 {@code -Dmclauncher.ms.clientid=<your-client-id>} 覆盖默认客户端 ID。
 */
public final class MicrosoftAuth {

    /** 公开的 Xbox Live（MSA）客户端 ID；可用系统属性覆盖为自建 Azure AD 应用。 */
    public static final String CLIENT_ID =
            System.getProperty("mclauncher.ms.clientid", "00000000402b5328");
    public static final String SCOPE = "XboxLive.signin offline_access";

    private static final String MSA_DEVICE_URL = "https://login.live.com/oauth20_connect.srf";
    private static final String MSA_TOKEN_URL = "https://login.live.com/oauth20_token.srf";
    private static final String AAD_DEVICE_URL =
            "https://login.microsoftonline.com/consumers/oauth2/v2.0/devicecode";
    private static final String AAD_TOKEN_URL =
            "https://login.microsoftonline.com/consumers/oauth2/v2.0/token";
    private static final String GRANT_DEVICE =
            "urn:ietf:params:oauth:grant-type:device_code";
    /** 轮询令牌时允许连续网络失败次数（超时等瞬时故障不应直接终止登录）。 */
    private static final int MAX_NETWORK_FAILURES = 5;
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

    /** 流程步骤回调（可选），用于诊断窗口逐步输出。 */
    public interface StepListener {
        void onStep(String step, String detail);
    }

    /** 取消检查回调：用户关闭登录窗口后应尽快停止轮询。 */
    public interface CancelCheck {
        boolean cancelled();
    }

    /** Refresh-token rotation 回调：在后续 XBL/XSTS 交换前先持久化新令牌。 */
    public interface RefreshTokenListener {
        void onRefreshToken(String refreshToken) throws IOException;
    }

    private MicrosoftAuth() {
    }

    /** 是否使用 Azure AD（consumers）设备码端点；GUID 形式客户端 ID 才走这里。 */
    public static boolean usesAzureEndpoint() {
        return CLIENT_ID.indexOf('-') > 0;
    }

    public static AuthResult authenticate(DeviceCodeListener listener) throws AuthException {
        return authenticate(listener, null);
    }

    /**
     * 执行微软账号登录（阻塞，须在工作线程调用）。
     *
     * @param listener 设备码展示回调
     * @param steps    步骤输出回调，可为 null
     * @throws AuthException 携带可读中文错误信息。
     */
    public static AuthResult authenticate(DeviceCodeListener listener, StepListener steps)
            throws AuthException {
        return authenticate(listener, steps, null);
    }

    /**
     * 执行微软账号登录（阻塞，须在工作线程调用），支持取消。
     *
     * @param listener 设备码展示回调
     * @param steps    步骤输出回调，可为 null
     * @param cancel   取消检查，可为 null；返回 true 时抛出“已取消登录”
     * @throws AuthException 携带可读中文错误信息。
     */
    public static AuthResult authenticate(DeviceCodeListener listener, StepListener steps,
                                          CancelCheck cancel) throws AuthException {
        boolean azure = usesAzureEndpoint();

        // 1. 获取设备码
        step(steps, "device-code", (azure ? "Azure AD" : "Microsoft 账号") + " 设备码端点");
        String deviceResp;
        try {
            deviceResp = azure
                    ? HttpUtil.postForm(AAD_DEVICE_URL, form(
                            "client_id", CLIENT_ID,
                            "scope", SCOPE))
                    : HttpUtil.postForm(MSA_DEVICE_URL, form(
                            "client_id", CLIENT_ID,
                            "scope", SCOPE,
                            "response_type", "device_code"));
        } catch (IOException e) {
            throw new AuthException("无法获取登录验证码：" + briefHttpError(e.getMessage()));
        }
        Map<String, Object> d = obj(deviceResp);
        String deviceCode = Json.str(d.get("device_code"));
        String userCode = Json.str(d.get("user_code"));
        String verificationUri = Json.str(d.get("verification_uri"));
        String message = Json.str(d.get("message"));
        long interval = Json.lng(d.get("interval"), 5);
        long expiresIn = Json.lng(d.get("expires_in"), 900);
        if (deviceCode == null || userCode == null || verificationUri == null) {
            throw new AuthException("无法获取登录验证码：" + brief(deviceResp));
        }
        step(steps, "device-code-ok", "userCode=" + userCode + " uri=" + verificationUri);
        listener.onDeviceCode(userCode, verificationUri, message);

        // 2. 轮询令牌
        long deadline = System.currentTimeMillis() + expiresIn * 1000L;
        long wait = Math.max(2, interval);
        String msaToken = null;
        String refreshToken = "";
        int networkFailures = 0;
        while (System.currentTimeMillis() < deadline) {
            if (cancel != null && cancel.cancelled()) {
                throw new AuthException("已取消登录");
            }
            sleep(wait);
            if (cancel != null && cancel.cancelled()) {
                throw new AuthException("已取消登录");
            }
            String tokenResp;
            try {
                tokenResp = azure
                        ? HttpUtil.postForm(AAD_TOKEN_URL, form(
                                "grant_type", GRANT_DEVICE,
                                "client_id", CLIENT_ID,
                                "device_code", deviceCode))
                        : HttpUtil.postForm(MSA_TOKEN_URL, form(
                                "grant_type", GRANT_DEVICE,
                                "client_id", CLIENT_ID,
                                "device_code", deviceCode));
            } catch (IOException e) {
                Map<String, Object> err = parseErrorBody(e.getMessage());
                String errCode = Json.str(err.get("error"));
                step(steps, "poll", errCode == null ? brief(e.getMessage()) : errCode);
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
                if (errCode == null) {
                    // 网络超时/瞬时故障：重试几次再放弃，不能因一次超时就判定登录失败。
                    if (++networkFailures <= MAX_NETWORK_FAILURES) {
                        step(steps, "poll-retry", "网络异常，第 " + networkFailures + " 次重试");
                        continue;
                    }
                    throw new AuthException("登录服务连接不稳定：" + briefHttpError(e.getMessage()));
                }
                throw new AuthException("登录失败：" + errCode);
            }
            Map<String, Object> t = obj(tokenResp);
            msaToken = Json.str(t.get("access_token"));
            refreshToken = Json.str(t.get("refresh_token"), "");
            if (msaToken != null && !msaToken.isEmpty()) {
                step(steps, "msa-token-ok", "已取得 OAuth 访问令牌");
                break;
            }
            throw new AuthException("登录响应缺少 access_token");
        }
        if (msaToken == null) {
            throw new AuthException("登录超时，请重新登录");
        }

        return authenticateWithMsaToken(msaToken, refreshToken, CLIENT_ID, steps);
    }

    /** 使用微软 OAuth refresh token 续期并重新获取 Minecraft 会话令牌。 */
    public static AuthResult refresh(String refreshToken, String clientId, StepListener steps)
            throws AuthException {
        return refresh(refreshToken, clientId, steps, null);
    }

    public static AuthResult refresh(String refreshToken, String clientId, StepListener steps,
                                     RefreshTokenListener listener) throws AuthException {
        if (refreshToken == null || refreshToken.trim().isEmpty()) {
            throw new AuthException("该账号没有可用的微软刷新令牌，请重新登录");
        }
        String id = clientId == null || clientId.trim().isEmpty() ? CLIENT_ID : clientId.trim();
        boolean azure = id.indexOf('-') > 0;
        try {
            String tokenForm = azure
                    ? form("client_id", id, "grant_type", "refresh_token",
                            "refresh_token", refreshToken, "scope", SCOPE)
                    : form("client_id", id, "grant_type", "refresh_token",
                            "refresh_token", refreshToken);
            String response = HttpUtil.postForm(azure ? AAD_TOKEN_URL : MSA_TOKEN_URL, tokenForm);
            Map<String, Object> tokens = obj(response);
            String access = Json.str(tokens.get("access_token"));
            String rotated = Json.str(tokens.get("refresh_token"), refreshToken);
            if (access == null || access.isEmpty()) throw new AuthException("刷新响应缺少 access_token");
            if (listener != null && rotated != null && !rotated.isEmpty()) {
                listener.onRefreshToken(rotated);
            }
            step(steps, "oauth-refresh-ok", "微软令牌已刷新");
            return authenticateWithMsaToken(access, rotated, id, steps);
        } catch (IOException e) {
            String code = Json.str(parseErrorBody(e.getMessage()).get("error"));
            if ("invalid_grant".equals(code) || "interaction_required".equals(code)) {
                throw new AuthException("微软登录已过期或已撤销，请重新登录");
            }
            throw new AuthException("刷新微软令牌失败：" + briefHttpError(e.getMessage()));
        }
    }

    private static AuthResult authenticateWithMsaToken(String msaToken, String refreshToken,
                                                       String clientId, StepListener steps) throws AuthException {
        // Xbox Live 认证（XBL）。MSA 令牌用裸值；Azure AD 令牌用 "d=" 前缀。
        String xblToken = xblAuthenticate(msaToken, steps);

        // 4. XSTS 授权
        String xstsToken;
        String uhs;
        String xuid = "";
        step(steps, "xsts", "请求 XSTS 授权");
        try {
            String xstsBody = "{\"Properties\":{\"SandboxId\":\"RETAIL\",\"UserTokens\":[\""
                    + esc(xblToken) + "\"]},\"RelyingParty\":\"rp://api.minecraftservices.com/\","
                    + "\"TokenType\":\"JWT\"}";
            String xstsResp = HttpUtil.postJson(XSTS_URL, xstsBody);
            Map<String, Object> xsts = obj(xstsResp);
            xstsToken = Json.str(xsts.get("Token"));
            uhs = xuiUhs(xsts);
            xuid = xuiXid(xsts);
        } catch (IOException e) {
            throw new AuthException(xstsErrorMessage(e.getMessage()));
        }
        if (xstsToken == null || uhs == null) {
            throw new AuthException("Xbox Live 授权失败");
        }
        step(steps, "xsts-ok", "uhs=" + uhs);

        // 5. Minecraft 服务令牌
        step(steps, "mc-login", "用 XSTS 令牌换取 Minecraft 令牌");
        String mcBody = "{\"identityToken\":\"XBL3.0 x=" + uhs + ";" + xstsToken + "\"}";
        String mcToken;
        try {
            Map<String, Object> mc = obj(HttpUtil.postJson(MC_LOGIN_URL, mcBody));
            mcToken = Json.str(mc.get("access_token"));
        } catch (IOException e) {
            throw new AuthException("获取 Minecraft 令牌失败：" + briefHttpError(e.getMessage()));
        }
        if (mcToken == null || mcToken.isEmpty()) {
            throw new AuthException("获取 Minecraft 令牌失败");
        }
        step(steps, "mc-token-ok", "长度 " + mcToken.length());

        // 6. 玩家档案
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("Authorization", "Bearer " + mcToken);
        String profileResp;
        try {
            profileResp = HttpUtil.getString(MC_PROFILE_URL, headers);
        } catch (IOException e) {
            String msg = e.getMessage();
            if (msg != null && msg.contains("404")) {
                throw new AuthException("该微软账号未拥有 Minecraft（Java 版）");
            }
            throw new AuthException("获取玩家档案失败：" + briefHttpError(msg));
        }
        Map<String, Object> p = obj(profileResp);
        String uuid = Json.str(p.get("id"), "");
        String name = Json.str(p.get("name"), "");
        if (uuid.isEmpty() || name.isEmpty()) {
            throw new AuthException("玩家档案格式错误");
        }
        step(steps, "profile-ok", name + " / " + uuid);
        AuthResult result = new AuthResult(mcToken, "", uuid, name, "msa",
                new LinkedHashMap<String, String>());
        result.xuid = xuid == null ? "" : xuid;
        result.clientId = clientId == null ? CLIENT_ID : clientId;
        result.microsoftRefreshToken = refreshToken == null ? "" : refreshToken;
        return result;
    }

    /**
     * Xbox Live 用户认证。实测两套令牌都需要 {@code d=} 前缀（login.live.com 的 MSA
     * 令牌若用裸值会返回 HTTP 401），因此先试带前缀；仅当失败时再试裸值兼容旧端点。
     */
    private static String xblAuthenticate(String msaToken, StepListener steps)
            throws AuthException {
        String prefixed = "d=" + msaToken;
        String[] tickets = {prefixed, msaToken};
        String lastError = null;
        for (String ticket : tickets) {
            boolean isPrefixed = ticket.startsWith("d=");
            step(steps, "xbl", "Xbox Live 认证（RpsTicket "
                    + (isPrefixed ? "带 d= 前缀" : "裸值") + "）");
            String body = "{\"Properties\":{\"AuthMethod\":\"RPS\","
                    + "\"SiteName\":\"user.auth.xboxlive.com\","
                    + "\"RpsTicket\":\"" + esc(ticket) + "\"},"
                    + "\"RelyingParty\":\"http://auth.xboxlive.com\",\"TokenType\":\"JWT\"}";
            try {
                Map<String, Object> m = obj(HttpUtil.postJson(XBL_URL, body));
                String token = Json.str(m.get("Token"));
                if (token != null && !token.isEmpty()) {
                    step(steps, "xbl-ok", "长度 " + token.length());
                    return token;
                }
                lastError = "响应缺少 Token";
            } catch (IOException e) {
                lastError = briefHttpError(e.getMessage());
                step(steps, "xbl-fail", lastError);
            }
        }
        throw new AuthException("Xbox Live 认证失败：" + (lastError == null ? "" : lastError));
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

    /** 提取 XSTS 的 XUID（{@code DisplayClaims.xui[0].xid}）。 */
    private static String xuiXid(Map<String, Object> xsts) {
        Map<String, Object> display = Json.obj(xsts.get("DisplayClaims"));
        if (display == null) {
            return "";
        }
        List<Object> xui = Json.list(display.get("xui"));
        if (xui == null || xui.isEmpty()) {
            return "";
        }
        Map<String, Object> first = Json.obj(xui.get(0));
        String xid = first == null ? null : Json.str(first.get("xid"));
        return xid == null ? "" : xid;
    }

    /** 提取 XSTS 的 XErr 并转成中文提示。 */
    private static String xstsErrorMessage(String httpMessage) {
        Map<String, Object> body = parseErrorBody(httpMessage);
        String xErr = Json.str(body.get("XErr"));
        long code = parseXErr(xErr);
        switch ((int) code) {
            case 0x8015DC03:
                return "该账号所在国家/地区无法访问 Xbox Live";
            case 0x8015DC09:
                return "该账号尚未创建 Xbox 档案，请先在 xbox.com 登录一次";
            case 0x8015DC0B:
                return "该账号所在国家/地区禁止使用 Xbox Live";
            case 0x8015DC0C:
            case 0x8015DC0D:
            case 0x8015DC0E:
                return "该账号为儿童账号，需要由家长加入 Microsoft 家庭";
            case 0x8015DC26:
                return "Xbox Live 需要接受新的服务条款";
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

    /** 安全地把 JSON 文本转成对象，解析失败返回空 map（绝不返回 null）。 */
    private static Map<String, Object> obj(String json) {
        Map<String, Object> m = Json.obj(Json.parse(json));
        return m == null ? new LinkedHashMap<String, Object>() : m;
    }

    private static void step(StepListener steps, String name, String detail) {
        if (steps != null) {
            try {
                steps.onStep(name, detail);
            } catch (RuntimeException ignored) {
                // 诊断回调异常不能影响登录流程。
            }
        }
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

    /** 从 HTTP 异常消息里提取可读部分（优先 JSON 的 error_description / error）。 */
    private static String briefHttpError(String msg) {
        Map<String, Object> body = parseErrorBody(msg);
        String desc = Json.str(body.get("error_description"));
        if (desc != null && !desc.isEmpty()) {
            // AADSTS 描述带 Trace ID 等噪声，只保留第一句。
            int dot = desc.indexOf(" Trace ID:");
            if (dot > 0) {
                desc = desc.substring(0, dot);
            }
            return brief(desc);
        }
        String err = Json.str(body.get("error"));
        if (err != null && !err.isEmpty()) {
            return brief(err);
        }
        return brief(msg);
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
