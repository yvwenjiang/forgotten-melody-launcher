/*
 * SPDX-License-Identifier: MIT
 * Copyright (C) 2025 yvwenjiang 及贡献者
 * Copyright (c) 2026 FlashyBow2077（Voxel Launcher 原作者）
 *
 * 本文件属于「网页界面」部分，以MIT发布，全文见 LICENSES/MIT.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

/*
 * voxel-web —— 忘却的旋律启动器的 Voxel 风格网页界面（附加模块）。
 * 页面样式参考 Voxel Launcher（MIT）；Java 侧只依赖 launcher-core 公开 API。
 */
package com.forgottenmelody.ui.voxel;

import com.forgottenmelody.api.Facade;
import com.forgottenmelody.api.Task;
import com.forgottenmelody.util.Json;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.Charset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 本地 HTTP 服务：托管 Voxel 风格的网页，并把 {@code /api/*} 映射到 {@link Facade}。
 *
 * <p>只监听回环地址；所有 API 请求都要求 {@code X-Voxel: 1} 头（跨站页面无法在
 * 不触发预检的情况下加自定义头，而本服务不返回任何 CORS 头），避免网页被别的
 * 站点当成「本地启动器接口」调用。
 */
final class WebServer {

    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final String API_HEADER = "X-Voxel";

    private final Facade facade = Facade.get();
    private final com.forgottenmelody.api.FacadePlugins plugins = facade.plugins;
    private final HttpServer server;
    private final CountDownLatch stopped = new CountDownLatch(1);
    private final Map<String, byte[]> assets = new LinkedHashMap<String, byte[]>();
    private final ExecutorService pool;

    WebServer(int port) throws IOException {
        this.server = HttpServer.create(
                new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
        this.pool = Executors.newFixedThreadPool(6, new java.util.concurrent.ThreadFactory() {
            @Override
            public Thread newThread(final Runnable runnable) {
                // JDK 的 httpserver 在 Exchange.run() 里吞掉处理器抛出的 Throwable，
                // 客户端只看到「连接被关闭、零字节」，日志里什么都没有。包一层把
                // 真正的异常打出来——否则这种故障只能靠猜。
                Thread thread = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            runnable.run();
                        } catch (Throwable t) {
                            System.err.println("[web] 处理器异常：" + t);
                            t.printStackTrace(System.err);
                        }
                    }
                }, "voxel-web");
                thread.setDaemon(true);
                return thread;
            }
        });
        server.setExecutor(pool);
        server.createContext("/", new Router());
        loadAsset("index.html");
        loadAsset("style.css");
        loadAsset("app.js");
        loadAsset("logo.png");
        assets.put("favicon.png", assets.get("logo.png"));
    }

    private void loadAsset(String name) {
        // 优先读 .gz：app.js / style.css 是纯文本，未压缩要 140 KB，
        // 而它要跟着 launcher-ui.jar 一起进单文件 EXE。单文件构建里
        // build.sh 会把它们 gzip 掉（模块 JAR 里仍是明文，走下面的兜底）。
        InputStream in = null;
        InputStream gz = WebServer.class.getResourceAsStream("/web/" + name + ".gz");
        if (gz != null) {
            try {
                in = new java.util.zip.GZIPInputStream(gz);
            } catch (IOException broken) {
                in = gz;   // 不是合法 gzip 就按原样发（总比 404 好）
            }
        } else {
            in = WebServer.class.getResourceAsStream("/web/" + name);
        }
        if (in == null) {
            return;
        }
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int read;
            while ((read = in.read(chunk)) > 0) {
                buffer.write(chunk, 0, read);
            }
            assets.put(name, buffer.toByteArray());
        } catch (IOException ignored) {
            // 缺资源时静态请求返回 404，不影响 API。
        } finally {
            try {
                in.close();
            } catch (IOException ignored) {
                // 忽略。
            }
        }
    }

    void start() {
        server.start();
    }

    int port() {
        return server.getAddress().getPort();
    }

    void await() throws InterruptedException {
        stopped.await();
    }

    void stop() {
        server.stop(0);
        pool.shutdownNow();
    }

    // ------------------------------------------------------------------ 路由

    private final class Router implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            String path = exchange.getRequestURI().getPath();
            try {
                if (path.startsWith("/api/")) {
                    handleApi(exchange, path);
                } else {
                    handleStatic(exchange, path);
                }
            } catch (Throwable t) {
                // 这两个地方以前只 printStackTrace + 尝试回包：如果连回包本身也失败，
                // 客户端看到的是「连接被关闭、零字节」，日志里却什么都没有。
                t.printStackTrace(System.err);
                System.err.println("[web] 请求失败 " + path + "（assets=" + assets.size() + "）：" + t);
                try {
                    json(exchange, 500, error("服务端错误：" + t));
                } catch (Throwable ignored) {
                    System.err.println("[web] 连错误响应都没发出去：" + ignored);
                }
            } finally {
                exchange.close();
            }
        }
    }

    private void handleStatic(HttpExchange exchange, String path) throws IOException {
        // 上游 Voxel Launcher 那套网页界面的接口（{ok:true,data:...} 约定）。
        // 和自己界面用的 /api/* 分开：两套界面的字段形状不一样，混一起改一个会弄坏另一个。
        if (path.startsWith("/voxel/api/")) {
            String ep = path.substring("/voxel/api/".length());
            try {
                String raw = "POST".equals(exchange.getRequestMethod())
                        ? readBody(exchange) : null;
                Map<String, Object> body = raw == null || raw.trim().isEmpty()
                        ? new LinkedHashMap<String, Object>() : Json.obj(Json.parse(raw));
                if (body == null) {
                    body = new LinkedHashMap<String, Object>();
                }
                Map<String, String> query = new LinkedHashMap<String, String>();
                for (Map.Entry<String, Object> entry : params(exchange).entrySet()) {
                    query.put(entry.getKey(), entry.getValue() == null
                            ? "" : String.valueOf(entry.getValue()));
                }
                VoxelCompat.handle(exchange, ep, query, body, raw);
            } catch (Throwable t) {
                t.printStackTrace(System.err);
                VoxelCompat.fail(exchange, "服务端错误：" + t);
            }
            return;
        }
        // 中文字体：CSS 是动态生成的，字体文件直接从磁盘流出去（不进 assets，几十 MB）
        if ("/fonts.css".equals(path)) {
            exchange.getResponseHeaders().set("Cache-Control", "no-store");
            send(exchange, 200, "text/css; charset=utf-8", WebFonts.css().getBytes(UTF8));
            return;
        }
        if ("/font/cjk".equals(path)) {
            serveCjkFont(exchange);
            return;
        }
        String name = "/".equals(path) ? "index.html" : path.substring(1);
        if (name.contains("..") || name.contains("/")) {
            send(exchange, 404, "text/plain; charset=utf-8", "not found".getBytes(UTF8));
            return;
        }
        byte[] body = assets.get(name);
        if (body == null) {
            send(exchange, 404, "text/plain; charset=utf-8", "not found".getBytes(UTF8));
            return;
        }
        String type;
        if (name.endsWith(".html")) {
            type = "text/html; charset=utf-8";
        } else if (name.endsWith(".css")) {
            type = "text/css; charset=utf-8";
        } else if (name.endsWith(".js")) {
            type = "application/javascript; charset=utf-8";
        } else if (name.endsWith(".png")) {
            type = "image/png";
        } else {
            type = "application/octet-stream";
        }
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        send(exchange, 200, type, body);
    }

    /**
     * 把系统里那个中文字体文件原样发出去，让 WebKit 自己加载。
     *
     * <p>不 gzip、不改字节：字体已经压缩过，再压一遍纯属浪费 CPU；
     * 内容里带 fonts.css 引用的 /font/cjk，所以每次都会命中这里。
     */
    private void serveCjkFont(HttpExchange exchange) throws IOException {
        java.io.File file = WebFonts.cjk();
        if (file == null || !file.isFile()) {
            send(exchange, 404, "text/plain; charset=utf-8",
                    "本机没有可用的中文字体".getBytes(UTF8));
            return;
        }
        exchange.getResponseHeaders().set("Cache-Control", "max-age=3600");
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        exchange.getResponseHeaders().set("Content-Type", WebFonts.contentType(file));
        exchange.sendResponseHeaders(200, file.length());
        java.io.InputStream in = new java.io.FileInputStream(file);
        try {
            java.io.OutputStream out = exchange.getResponseBody();
            byte[] chunk = new byte[64 * 1024];
            int n;
            while ((n = in.read(chunk)) > 0) {
                out.write(chunk, 0, n);
            }
            out.flush();
        } finally {
            in.close();
        }
    }

    private void handleApi(HttpExchange exchange, String path) throws IOException {
        String method = exchange.getRequestMethod();
        if ("OPTIONS".equals(method)) {
            send(exchange, 204, "text/plain", new byte[0]);
            return;
        }
        if (exchange.getRequestHeaders().getFirst(API_HEADER) == null) {
            json(exchange, 403, error("缺少 " + API_HEADER + " 头"));
            return;
        }
        try {
            if ("GET".equals(method)) {
                get(exchange, path);
            } else if ("POST".equals(method)) {
                post(exchange, path, body(exchange));
            } else {
                json(exchange, 405, error("只支持 GET/POST"));
            }
        } catch (IllegalArgumentException e) {
            json(exchange, 200, error(e.getMessage()));
        } catch (IllegalStateException e) {
            json(exchange, 200, error(e.getMessage()));
        } catch (Throwable t) {
            t.printStackTrace(System.err);
            json(exchange, 200, error(t.getMessage() == null ? t.toString() : t.getMessage()));
        }
    }

    private void get(HttpExchange exchange, String path) throws Exception {
        if ("/api/plugins".equals(path)) {
            json(exchange, 200, plugins.installed());
        } else if ("/api/plugins/ui".equals(path)) {
            Map<String, Object> response = new LinkedHashMap<String, Object>();
            List<Object> items = new java.util.ArrayList<Object>();
            items.addAll(com.forgottenmelody.api.FacadePlugins.uiItems("web"));
            response.put("items", items);
            response.put("count", Integer.valueOf(items.size()));
            json(exchange, 200, response);
        } else if ("/api/plugins/catalog".equals(path)) {
            boolean refresh = "1".equals(query(exchange, "refresh"));
            json(exchange, 200, list("items", plugins.catalog(refresh)));
        } else if ("/api/state".equals(path)) {
            json(exchange, 200, facade.state());
        } else if ("/api/versions/remote".equals(path)) {
            List<Object> list = facade.install.remoteVersions(
                    !"0".equals(query(exchange, "snapshots")));
            json(exchange, 200, list("items", list));
        } else if ("/api/loader/info".equals(path)) {
            json(exchange, 200, list("items",
                    facade.install.loaderInfo(query(exchange, "type"))));
        } else if ("/api/loader/versions".equals(path)) {
            json(exchange, 200, list("items", facade.install.loaderVersions(
                    query(exchange, "type"), query(exchange, "mc"))));
        } else if ("/api/optifine".equals(path)) {
            json(exchange, 200, list("items",
                    facade.install.optifineVersions(query(exchange, "mc"))));
        } else if ("/api/mods".equals(path)) {
            json(exchange, 200, list("items", facade.content.mods(id(exchange))));
        } else if ("/api/content/files".equals(path)) {
            json(exchange, 200, list("items", facade.content.files(
                    id(exchange), query(exchange, "kind"))));
        } else if ("/api/content/counts".equals(path)) {
            json(exchange, 200, facade.content.counts(id(exchange)));
        } else if ("/api/content/search".equals(path)) {
            json(exchange, 200, list("items", facade.content.search(params(exchange))));
        } else if ("/api/content/versions".equals(path)) {
            json(exchange, 200, list("items", facade.content.versions(params(exchange))));
        } else if ("/api/diagnose".equals(path)) {
            json(exchange, 200, facade.diagnose(id(exchange)));
        } else if ("/api/java".equals(path)) {
            json(exchange, 200, list("items",
                    facade.javaList("1".equals(query(exchange, "detect")))));
        } else if ("/api/foreign".equals(path)) {
            json(exchange, 200, list("items", facade.install.foreignInstances()));
        } else if ("/api/settings".equals(path)) {
            json(exchange, 200, facade.settings());
        } else if ("/api/instance".equals(path)) {
            json(exchange, 200, facade.instanceSettings(id(exchange)));
        } else if ("/api/launch/check".equals(path)) {
            json(exchange, 200, facade.checkLaunch(id(exchange)));
        } else if ("/api/task".equals(path)) {
            json(exchange, 200, facade.task.snapshot());
        } else if ("/api/log".equals(path)) {
            int lines = (int) Json.lng(query(exchange, "lines"), 300);
            Map<String, Object> out = new LinkedHashMap<String, Object>();
            out.put("text", facade.logTail(Math.max(1, Math.min(4000, lines))));
            json(exchange, 200, out);
        } else {
            json(exchange, 404, error("未知接口"));
        }
    }

    private void post(HttpExchange exchange, String path, Map<String, Object> body)
            throws Exception {
        if ("/api/plugins/ui".equals(path)) {
            boolean sent = com.forgottenmelody.api.FacadePlugins.activateUi("web",
                    Json.str(body.get("plugin")), Json.str(body.get("id")));
            json(exchange, sent ? 200 : 409, sent ? ok("已发送给插件") : error("插件操作已失效或正在忙"));
        } else if ("/api/plugins/manage".equals(path)) {
            String id = Facade.str(body.get("id"), "");
            switch (Facade.str(body.get("action"), "")) {
                case "install": plugins.installFromCatalog(id); break;
                case "enable": plugins.setEnabled(id, true); break;
                case "disable": plugins.setEnabled(id, false); break;
                case "delete": plugins.uninstall(id); break;
                case "system-on": plugins.setSystemEnabled(true); break;
                case "system-off": plugins.setSystemEnabled(false); break;
                default: throw new IllegalArgumentException("未知插件操作");
            }
            json(exchange, 200, ok("操作完成"));
        } else if ("/api/launch".equals(path)) {
            facade.launch(Facade.str(body.get("id"), facade.selectedId()),
                    Facade.bool(body.get("force"), false));
            json(exchange, 200, ok(facade.launchStatus()));
        } else if ("/api/stop".equals(path)) {
            facade.stop();
            json(exchange, 200, ok(facade.launchStatus()));
        } else if ("/api/refresh".equals(path)) {
            facade.refresh();
            json(exchange, 200, ok("已刷新"));
        } else if ("/api/select".equals(path)) {
            facade.select(Facade.str(body.get("id"), ""));
            json(exchange, 200, ok("已选择 " + facade.selectedId()));
        } else if ("/api/settings".equals(path)) {
            facade.saveSettings(body);
            json(exchange, 200, ok("设置已保存"));
        } else if ("/api/instance".equals(path)) {
            facade.saveInstanceSettings(Facade.str(body.get("id"), ""), body);
            json(exchange, 200, ok("实例设置已保存"));
        } else if ("/api/account/add".equals(path)) {
            facade.addOffline(Facade.str(body.get("name"), ""));
            json(exchange, 200, ok("已创建离线账号"));
        } else if ("/api/account/select".equals(path)) {
            boolean ok = facade.selectAccount(Facade.str(body.get("type"), "offline"),
                    Facade.str(body.get("name"), ""));
            json(exchange, 200, ok ? ok("已切换账号") : error("没有这个账号"));
        } else if ("/api/account/delete".equals(path)) {
            boolean removed = facade.removeAccount(Facade.str(body.get("type"), "offline"),
                    Facade.str(body.get("name"), ""));
            json(exchange, 200, removed ? ok("已删除") : error("没有这个账号"));
        } else if ("/api/account/authlib".equals(path)) {
            com.forgottenmelody.auth.Account account = facade.loginAuthlib(
                    Facade.str(body.get("server"), ""),
                    Facade.str(body.get("username"), ""),
                    Facade.str(body.get("password"), ""));
            json(exchange, 200, ok("外置登录成功：" + account.name));
        } else if ("/api/account/microsoft/start".equals(path)) {
            facade.startMicrosoftLogin();
            json(exchange, 200, ok("已开始微软登录"));
        } else if ("/api/account/microsoft/cancel".equals(path)) {
            facade.cancelMicrosoftLogin();
            json(exchange, 200, ok("正在取消登录"));
        } else if ("/api/diagnose/export".equals(path)) {
            json(exchange, 200, facade.exportDiagnostics(Facade.str(body.get("id"), "")));
        } else if ("/api/task/cancel".equals(path)) {
            facade.task.cancel();
            json(exchange, 200, ok("正在取消任务"));
        } else if ("/api/task/clear".equals(path)) {
            facade.task.clear();
            json(exchange, 200, ok("已关闭任务结果"));
        } else if ("/api/install/version".equals(path)) {
            facade.install.install(body);
            json(exchange, 200, ok("已开始安装"));
        } else if ("/api/install/verify".equals(path)) {
            facade.install.verify(Facade.str(body.get("id"), ""),
                    Facade.bool(body.get("deep"), false));
            json(exchange, 200, ok("已开始校验"));
        } else if ("/api/install/repair".equals(path)) {
            facade.install.repair(Facade.str(body.get("id"), ""),
                    Facade.bool(body.get("deep"), false));
            json(exchange, 200, ok("已开始修复"));
        } else if ("/api/instance/delete".equals(path)) {
            java.io.File archive = facade.install.archiveVersion(Facade.str(body.get("id"), ""));
            json(exchange, 200, archive == null ? error("找不到这个版本")
                    : ok("已归档：" + archive.getAbsolutePath()));
        } else if ("/api/instance/rename".equals(path)) {
            facade.install.renameInstance(Facade.str(body.get("id"), ""),
                    Facade.str(body.get("name"), ""));
            json(exchange, 200, ok("已开始重命名"));
        } else if ("/api/script".equals(path)) {
            facade.install.generateScript(Facade.str(body.get("id"), ""),
                    Facade.str(body.get("kind"), "unix"));
            json(exchange, 200, ok("已开始生成启动脚本"));
        } else if ("/api/import".equals(path)) {
            facade.install.importForeign(Facade.str(body.get("id"), ""),
                    Facade.str(body.get("dir"), ""));
            json(exchange, 200, ok("已开始导入"));
        } else if ("/api/content/install".equals(path)) {
            facade.content.installContent(body);
            json(exchange, 200, ok("已开始安装内容"));
        } else if ("/api/content/install-local".equals(path)) {
            facade.content.installLocal(Facade.str(body.get("id"), ""),
                    Facade.str(body.get("path"), ""), Facade.str(body.get("kind"), "mod"));
            json(exchange, 200, ok("已开始安装本地文件"));
        } else if ("/api/content/modpack".equals(path)) {
            facade.content.installModpack(body);
            json(exchange, 200, ok("已开始安装整合包"));
        } else if ("/api/content/toggle".equals(path)) {
            boolean enabled = facade.content.toggleMod(Facade.str(body.get("id"), ""),
                    Facade.str(body.get("file"), ""));
            json(exchange, 200, enabled ? ok("已切换状态") : error("找不到这个模组"));
        } else if ("/api/content/delete".equals(path)) {
            String kind = Facade.str(body.get("kind"), "mod");
            boolean ok = "mod".equals(kind)
                    ? facade.content.deleteMod(Facade.str(body.get("id"), ""),
                            Facade.str(body.get("file"), ""))
                    : facade.content.deleteFile(Facade.str(body.get("id"), ""), kind,
                            Facade.str(body.get("file"), ""));
            json(exchange, 200, ok ? ok("已删除") : error("找不到这个文件"));
        } else if ("/api/content/dependencies".equals(path)) {
            facade.content.completeDependencies(Facade.str(body.get("id"), ""));
            json(exchange, 200, ok("已开始补全依赖"));
        } else if ("/api/java/download".equals(path)) {
            facade.downloadJava((int) Facade.num(body.get("major"), 21));
            json(exchange, 200, ok("已开始下载 Java"));
        } else if ("/api/java/delete".equals(path)) {
            facade.deleteJava((int) Facade.num(body.get("major"), 21));
            json(exchange, 200, ok("已开始删除 Java"));
        } else if ("/api/open".equals(path)) {
            json(exchange, 200, ok(facade.open(Facade.str(body.get("what"), "instance"),
                    Facade.str(body.get("id"), ""))));
        } else if ("/api/quit".equals(path)) {
            json(exchange, 200, ok("正在退出"));
            stopped.countDown();
        } else {
            json(exchange, 404, error("未知接口"));
        }
    }

    // ------------------------------------------------------------------ 参数

    private String id(HttpExchange exchange) {
        String id = query(exchange, "id");
        return id.isEmpty() ? facade.selectedId() : id;
    }

    private static Map<String, Object> params(HttpExchange exchange) {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        String raw = exchange.getRequestURI().getRawQuery();
        if (raw == null) {
            return out;
        }
        for (String pair : raw.split("&")) {
            int eq = pair.indexOf('=');
            if (eq < 0) {
                continue;
            }
            try {
                String key = URLDecoder.decode(pair.substring(0, eq), "UTF-8");
                String value = URLDecoder.decode(pair.substring(eq + 1), "UTF-8");
                out.put(key, value);
            } catch (Exception ignored) {
                // 忽略坏参数
            }
        }
        return out;
    }

    private static String query(HttpExchange exchange, String key) {
        Object value = params(exchange).get(key);
        return value == null ? "" : String.valueOf(value);
    }

    @SuppressWarnings("unchecked")
    /** 读原始请求体（转发给插件时用，不解析）。 */
    private static String readBody(HttpExchange exchange) throws IOException {
        InputStream in = exchange.getRequestBody();
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int read;
        int total = 0;
        while ((read = in.read(chunk)) > 0) {
            total += read;
            if (total > 1024 * 1024) {
                throw new IOException("请求体太大");
            }
            buffer.write(chunk, 0, read);
        }
        return new String(buffer.toByteArray(), UTF8);
    }

    private static Map<String, Object> body(HttpExchange exchange) throws IOException {
        InputStream in = exchange.getRequestBody();
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int read;
        int total = 0;
        while ((read = in.read(chunk)) > 0) {
            total += read;
            if (total > 1024 * 1024) {
                throw new IOException("请求体太大");
            }
            buffer.write(chunk, 0, read);
        }
        if (buffer.size() == 0) {
            return new LinkedHashMap<String, Object>();
        }
        Map<String, Object> parsed = Json.obj(Json.parse(new String(buffer.toByteArray(), UTF8)));
        return parsed == null ? new LinkedHashMap<String, Object>() : parsed;
    }

    // ------------------------------------------------------------------ 响应

    private static Map<String, Object> list(String key, List<Object> items) {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put(key, items);
        out.put("count", Integer.valueOf(items.size()));
        return out;
    }

    private static Map<String, Object> ok(String message) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("ok", Boolean.TRUE);
        m.put("message", message);
        return m;
    }

    private static Map<String, Object> error(String message) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("ok", Boolean.FALSE);
        m.put("message", message);
        return m;
    }

    private void json(HttpExchange exchange, int code, Object body) throws IOException {
        byte[] bytes = Json.stringify(body).getBytes(UTF8);
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        send(exchange, code, "application/json; charset=utf-8", bytes);
    }

    private void send(HttpExchange exchange, int code, String contentType, byte[] body)
            throws IOException {
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.sendResponseHeaders(code, body.length == 0 ? -1 : body.length);
        if (body.length > 0) {
            OutputStream out = exchange.getResponseBody();
            out.write(body);
            out.flush();
        }
    }
}
