/*
 * SPDX-License-Identifier: MIT
 * Copyright (C) 2025 yvwenjiang 及贡献者
 * Copyright (c) 2026 FlashyBow2077（Voxel Launcher 原作者）
 *
 * 本文件属于「网页界面」部分，以MIT发布，全文见 LICENSES/MIT.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

/*
 * voxel-web —— 把网页接口转给插件（内核补不上的那部分）。
 */
package com.forgottenmelody.ui.voxel;

import com.forgottenmelody.plugin.PluginApiRegistry;
import com.forgottenmelody.util.Json;
import com.sun.net.httpserver.HttpExchange;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 插件接口转发。
 *
 * <p>网页界面要「完整还原」上游的每个接口，但有些能力内核天生没有（抓 MC百科、在线翻译、
 * 皮肤渲染、崩溃报告归纳、整合包同步/导出）。这些不进 1 MB 的发行包，做成插件：插件起一个
 * 本地 HTTP 服务，用 {@code plugin.api.register} 登记「我在哪、管哪些接口」，
 * 这里就把请求原样转过去。
 *
 * <p>三条硬规矩：
 * <ol>
 *   <li>只转回环地址（{@link PluginApiRegistry#isLoopback}，登记时就挡住了）；</li>
 *   <li>插件没起来 / 连不上 → **回落到内核实现**，不让插件故障变成页面白屏；</li>
 *   <li>转发用 20 秒超时，插件卡住也不会拖死界面。</li>
 * </ol>
 */
final class VoxelPluginBridge {

    private static final int CONNECT_TIMEOUT = 3000;
    private static final int READ_TIMEOUT = 20000;

    private VoxelPluginBridge() {
    }

    /**
     * 找一个能处理 {@code endpoint} 的插件并转发。
     *
     * @return {@code true} 表示已经写回响应；{@code false} 表示没有插件管它（或插件不在），
     *         调用方应回落到内核实现
     */
    static boolean forward(HttpExchange exchange, String endpoint, String queryString,
                           String rawBody) throws IOException {
        PluginApiRegistry.Route route = PluginApiRegistry.find(endpoint);
        if (route == null) {
            return false;
        }
        HttpURLConnection connection = null;
        try {
            String url = route.base.endsWith("/") ? route.base.substring(0, route.base.length() - 1)
                    : route.base;
            url = url + "/" + endpoint;
            if (queryString != null && !queryString.isEmpty()) {
                url = url + "?" + queryString;
            }
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(CONNECT_TIMEOUT);
            connection.setReadTimeout(READ_TIMEOUT);
            connection.setRequestMethod("POST".equals(exchange.getRequestMethod()) ? "POST" : "GET");
            connection.setRequestProperty("Accept", "application/json");
            if (rawBody != null && !rawBody.isEmpty()) {
                byte[] payload = rawBody.getBytes(StandardCharsets.UTF_8);
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json");
                connection.setFixedLengthStreamingMode(payload.length);
                OutputStream out = connection.getOutputStream();
                try {
                    out.write(payload);
                } finally {
                    out.close();
                }
            }
            int code = connection.getResponseCode();
            InputStream in = code >= 400 ? connection.getErrorStream() : connection.getInputStream();
            if (in == null) {
                return false;
            }
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int read;
            while ((read = in.read(chunk)) > 0) {
                buffer.write(chunk, 0, read);
            }
            in.close();
            byte[] body = buffer.toByteArray();
            if (body.length == 0) {
                return false;
            }
            String type = connection.getContentType();
            exchange.getResponseHeaders().set("Content-Type",
                    type == null || type.isEmpty() ? "application/json; charset=utf-8" : type);
            // 让页面（和排错的人）知道这个接口是插件给的
            exchange.getResponseHeaders().set("X-Voxel-Plugin",
                    route.pluginId == null ? "" : route.pluginId);
            exchange.sendResponseHeaders(code, body.length);
            OutputStream out = exchange.getResponseBody();
            try {
                out.write(body);
            } finally {
                out.close();
            }
            return true;
        } catch (IOException e) {
            System.err.println("[voxel] 插件接口 " + endpoint + " 不可用，回落到内核实现：" + e);
            return false;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    /** 把 query 表拼回 URL 查询串（转发时保持原样）。 */
    static String queryString(Map<String, String> query) {
        if (query == null || query.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        for (Map.Entry<String, String> entry : query.entrySet()) {
            if (out.length() > 0) {
                out.append('&');
            }
            out.append(encode(entry.getKey())).append('=').append(encode(entry.getValue()));
        }
        return out.toString();
    }

    private static String encode(String text) {
        try {
            return URLEncoder.encode(text == null ? "" : text, "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    /** 哪些接口是插件提供的（给「这个功能来自哪个插件」的界面用）。 */
    static java.util.List<Object> routes() {
        return PluginApiRegistry.list();
    }

    /** 一行说明，用在「没有插件也没有内核实现」的报错里。 */
    static String explain(String endpoint) {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("endpoint", endpoint);
        out.put("hint", "内核没有这个接口的实现；装一个登记了它的插件即可（plugin.api.register）");
        out.put("routes", PluginApiRegistry.list());
        return Json.stringify(out);
    }
}
