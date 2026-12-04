/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.download;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * 轻量 HTTP 客户端（HttpURLConnection，零依赖），用于 JSON 元数据与小文件下载。
 *
 * <p>大文件走 {@link FileDownloader}（优先 Rust 分段核心），本类负责：
 * <ul>
 *   <li>GET 返回字节/字符串（自动跟随 3xx 重定向，Mojang 下载源依赖重定向）；</li>
 *   <li>POST JSON（Mojang 认证）；</li>
 *   <li>带进度的落盘下载（小文件、资源对象）。</li>
 * </ul>
 */
public final class HttpUtil {

    /** 还原原版 UA 前缀，附带重制版标识。 */
    /**
     * 默认 UA。Mojang 资源站要求旧式 UA；Modrinth 等新式 API 会拒绝过旧的代理标识，
     * 因此这里保留原版前缀以满足 Mojang，同时带上启动器标识（Modrinth 只要求非空 UA）。
     */
    private static final String USER_AGENT = "Mozilla/4.0 (compatible; MSIE 6.0; Windows NT 5.0; "
            + "MClauncher/5.31; ForgottenMelodyLauncher)";

    /** 浏览器式 UA，供 Modrinth 等现代 API 使用。 */
    static final String MODERN_UA = "ForgottenMelodyLauncher/5.31 (+https://github.com/)";
    private static final int CONNECT_TIMEOUT = 30000;
    private static final int READ_TIMEOUT = 60000;

    public interface ProgressCallback {
        void onProgress(long downloaded, long total);
    }

    public interface CancelCheck {
        boolean isCancelled();
    }

    private HttpUtil() {
    }

    /** GET 原始字节（图标等二进制资源）。 */
    public static byte[] getBytes(String url) throws IOException {
        return get(url);
    }

    public static String getString(String url) throws IOException {
        byte[] body = get(url);
        // 少数镜像会按 Content-Type 声明 GBK；优先用响应头，再用 UTF-8/GBK 兜底。
        return com.forgottenmelody.util.Text.decode(body);
    }

    /** 带自定义 User-Agent 的 GET（Modrinth API 需要非空 UA）。 */
    public static String getStringWithUa(String url, String userAgent) throws IOException {
        HttpURLConnection conn = open(url, "GET");
        try {
            conn.setRequestProperty("User-Agent", userAgent);
            int code = conn.getResponseCode();
            if (code >= 300 && code < 400) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc != null) {
                    return getStringWithUa(follow(url, loc), userAgent);
                }
                throw new IOException("重定向缺少 Location：" + url);
            }
            if (code != 200) {
                conn.disconnect();
                throw new IOException("HTTP " + code + "：" + url);
            }
            return new String(readAll(conn.getInputStream()), StandardCharsets.UTF_8);
        } finally {
            conn.disconnect();
        }
    }

    /** 暴露给模组模块的 UA 常量。 */
    public static String modernUserAgent() {
        return MODERN_UA;
    }

    public static byte[] get(String url) throws IOException {
        HttpURLConnection conn = open(url, "GET");
        int code = conn.getResponseCode();
        if (code >= 300 && code < 400) {
            String loc = conn.getHeaderField("Location");
            conn.disconnect();
            if (loc != null) {
                return get(follow(url, loc));
            }
            throw new IOException("重定向缺少 Location：" + url);
        }
        if (code != 200) {
            conn.disconnect();
            throw new IOException("HTTP " + code + "：" + url);
        }
        try {
            return readAll(conn.getInputStream());
        } finally {
            conn.disconnect();
        }
    }

    /**
     * POST JSON 并返回响应体。
     *
     * @throws IOException 非 2xx 时抛出，消息携带响应体（含 Mojang errorMessage）。
     */
    public static String postJson(String url, String jsonBody) throws IOException {
        HttpURLConnection conn = open(url, "POST");
        conn.setRequestProperty("Content-Type", "application/json");
        conn.setRequestProperty("Accept", "application/json");
        conn.setDoOutput(true);
        try {
            OutputStream out = conn.getOutputStream();
            out.write(jsonBody.getBytes(StandardCharsets.UTF_8));
            out.flush();
            out.close();

            int code = conn.getResponseCode();
            InputStream in = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            String body = in == null ? "" : new String(readAll(in), StandardCharsets.UTF_8);
            if (code >= 200 && code < 300) {
                return body;
            }
            throw new IOException("HTTP " + code + "：" + body);
        } finally {
            conn.disconnect();
        }
    }

    /**
     * POST 表单（application/x-www-form-urlencoded），用于微软 OAuth 设备码流程。
     *
     * @throws IOException 非 2xx 时抛出，消息携带响应体（含 error 字段）。
     */
    public static String postForm(String url, String formBody) throws IOException {
        HttpURLConnection conn = open(url, "POST");
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        conn.setRequestProperty("Accept", "application/json");
        conn.setDoOutput(true);
        try {
            OutputStream out = conn.getOutputStream();
            out.write(formBody.getBytes(StandardCharsets.UTF_8));
            out.flush();
            out.close();

            int code = conn.getResponseCode();
            InputStream in = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            String body = in == null ? "" : new String(readAll(in), StandardCharsets.UTF_8);
            if (code >= 200 && code < 300) {
                return body;
            }
            throw new IOException("HTTP " + code + "：" + body);
        } finally {
            conn.disconnect();
        }
    }

    /** GET 并携带自定义请求头（如 Bearer 令牌）。 */
    public static String getString(String url, Map<String, String> headers) throws IOException {
        HttpURLConnection conn = open(url, "GET");
        if (headers != null) {
            for (Map.Entry<String, String> e : headers.entrySet()) {
                conn.setRequestProperty(e.getKey(), e.getValue());
            }
        }
        int code = conn.getResponseCode();
        if (code >= 300 && code < 400) {
            String loc = conn.getHeaderField("Location");
            conn.disconnect();
            if (loc != null) {
                return getString(follow(url, loc), headers);
            }
            throw new IOException("重定向缺少 Location：" + url);
        }
        if (code != 200) {
            conn.disconnect();
            throw new IOException("HTTP " + code + "：" + url);
        }
        try {
            return new String(readAll(conn.getInputStream()), StandardCharsets.UTF_8);
        } finally {
            conn.disconnect();
        }
    }

    /** 带进度与取消的落盘下载（用于资源对象等小文件）。 */
    public static void downloadToFile(String url, File dest, ProgressCallback progress, CancelCheck cancel)
            throws IOException {
        HttpURLConnection conn = open(url, "GET");
        int code = conn.getResponseCode();
        if (code >= 300 && code < 400) {
            String loc = conn.getHeaderField("Location");
            conn.disconnect();
            if (loc != null) {
                downloadToFile(follow(url, loc), dest, progress, cancel);
                return;
            }
            throw new IOException("重定向缺少 Location：" + url);
        }
        if (code != 200) {
            conn.disconnect();
            throw new IOException("HTTP " + code + "：" + url);
        }
        long total = conn.getContentLengthLong();
        File parent = dest.getParentFile();
        if (parent != null && !parent.isDirectory()) {
            parent.mkdirs();
        }
        File tmp = new File(dest.getAbsolutePath() + ".part");
        try {
            InputStream in = conn.getInputStream();
            OutputStream out = new FileOutputStream(tmp);
            try {
                byte[] buf = new byte[65536];
                long done = 0;
                int n;
                while ((n = in.read(buf)) > 0) {
                    if (cancel != null && cancel.isCancelled()) {
                        throw new IOException("已取消");
                    }
                    out.write(buf, 0, n);
                    done += n;
                    if (progress != null) {
                        progress.onProgress(done, total);
                    }
                }
                // 服务端给了长度就必须对得上：截断的 jar 看起来"下载成功"，
                // 直到启动时才炸（`Invalid or corrupt jarfile`），很难查。
                if (total > 0 && done != total) {
                    throw new IOException("下载不完整：" + done + " / " + total + " 字节");
                }
            } finally {
                out.close();
                in.close();
            }
            if (!tmp.renameTo(dest)) {
                copyFile(tmp, dest);
                tmp.delete();
            }
        } catch (IOException e) {
            // 下载失败 / 取消时清理临时文件，避免残留 .part。
            tmp.delete();
            throw e;
        } finally {
            conn.disconnect();
        }
    }

    /**
     * 解析重定向 Location：支持相对路径（如 BMCLAPI 的 302 相对跳转）。
     *
     * <p>同时做两件安全判断，与 Rust 侧 `http::check_redirect` 规则一致：
     * <ul>
     *   <li>拒绝把 HTTPS 降级成 HTTP——一个 302 就能把加密通道换成明文，
     *       下游要下载的 jar 就会变成任人改写的内容；</li>
     *   <li>只允许 HTTPS（回环地址除外，方便本地调试与自建镜像）。</li>
     * </ul>
     *
     * @return 可跟随的地址；不合规时返回 {@code null}（调用方按「重定向失败」处理）
     */
    private static String resolveRedirect(String base, String location) {
        if (location == null) {
            return null;
        }
        String next;
        if (location.startsWith("http://") || location.startsWith("https://")) {
            next = location;
        } else {
            try {
                next = new URL(new URL(base), location).toString();
            } catch (IOException e) {
                return null;
            }
        }
        if (!schemeAllowed(next)) {
            return null;
        }
        if (base != null && base.toLowerCase(java.util.Locale.ROOT).startsWith("https://")
                && next.toLowerCase(java.util.Locale.ROOT).startsWith("http://")) {
            return null;
        }
        return next;
    }

    /**
     * 跟随重定向；被安全策略拒绝时抛异常（而不是带着 null 继续走）。
     *
     * <p>{@link #resolveRedirect} 返回 {@code null} 表示"这条跳转不该跟"，
     * 调用方必须当成失败处理，否则会拿 null 去建连接。
     */
    private static String follow(String base, String location) throws IOException {
        String next = resolveRedirect(base, location);
        if (next == null) {
            throw new IOException("重定向被拒绝（非 HTTPS 或从 HTTPS 降级）："
                    + base + " → " + location);
        }
        return next;
    }

    /** HTTPS 一律允许；HTTP 只给回环地址（本地调试、自建镜像）。 */
    static boolean schemeAllowed(String url) {
        if (url == null) {
            return false;
        }
        String lower = url.trim().toLowerCase(java.util.Locale.ROOT);
        if (lower.startsWith("https://")) {
            return true;
        }
        if (!lower.startsWith("http://")) {
            return false;
        }
        String rest = lower.substring("http://".length());
        int slash = rest.indexOf('/');
        String host = slash < 0 ? rest : rest.substring(0, slash);
        int colon = host.indexOf(':');
        if (colon >= 0) {
            host = host.substring(0, colon);
        }
        return "127.0.0.1".equals(host) || "localhost".equals(host)
                || "[::1]".equals(host) || "::1".equals(host);
    }

    private static HttpURLConnection open(String url, String method) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod(method);
        conn.setConnectTimeout(CONNECT_TIMEOUT);
        conn.setReadTimeout(READ_TIMEOUT);
        conn.setRequestProperty("User-Agent", USER_AGENT);
        conn.setRequestProperty("Accept", "*/*");
        conn.setInstanceFollowRedirects(false);
        return conn;
    }

    private static byte[] readAll(InputStream in) throws IOException {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } finally {
            in.close();
        }
    }

    private static void copyFile(File from, File to) throws IOException {
        InputStream in = new FileInputStream(from);
        OutputStream out = new FileOutputStream(to);
        try {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
        } finally {
            out.close();
            in.close();
        }
    }
}
