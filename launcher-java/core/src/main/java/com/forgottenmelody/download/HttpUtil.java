/*
 * 忘却的旋律启动器重制版 — Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
 * 全文见项目根目录 LICENSE；第三方组件与原版素材的版权说明见 NOTICE。
 *
 * 本程序不含任何担保，甚至不含适销性或特定用途适用性的默示担保。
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
                    return getStringWithUa(resolveRedirect(url, loc), userAgent);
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
                return get(resolveRedirect(url, loc));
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
                return getString(resolveRedirect(url, loc), headers);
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
                downloadToFile(resolveRedirect(url, loc), dest, progress, cancel);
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

    /** 解析重定向 Location：支持相对路径（如 BMCLAPI 的 302 相对跳转）。 */
    private static String resolveRedirect(String base, String location) {
        if (location == null) {
            return null;
        }
        if (location.startsWith("http://") || location.startsWith("https://")) {
            return location;
        }
        try {
            return new URL(new URL(base), location).toString();
        } catch (IOException e) {
            return location;
        }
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
