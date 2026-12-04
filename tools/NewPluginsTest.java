/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.core.Engine;
import com.forgottenmelody.plugin.PluginProcess;
import com.forgottenmelody.plugin.PluginSystem;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class NewPluginsTest {

    private static int pass = 0;
    private static int fail = 0;

    private static void check(boolean ok, String label, String detail) {
        System.out.println((ok ? "  \u2713 " : "  \u2717 ") + label + (ok ? "" : "  ← " + detail));
        if (ok) {
            pass++;
        } else {
            fail++;
        }
    }

    public static void main(String[] args) throws Exception {
        System.setProperty("user.home", "/tmp/plug-new");
        File plugins = new File("/tmp/plug-new/plugins");
        deleteTree(plugins);
        plugins.mkdirs();
        File repo = new File(System.getProperty("melody.plugins", "plugins"));
        copy(new File(repo, "plugin_ipc.py"), new File(plugins, "plugin_ipc.py"));
        copy(new File(repo, "server-status"), new File(plugins, "server-status"));
        copy(new File(repo, "launcher-update"), new File(plugins, "launcher-update"));

        ConfigStore config = new ConfigStore();
        PluginSystem system = new PluginSystem(new Engine(config), plugins.getAbsolutePath(), "");
        String python = system.python().isEmpty() ? PluginSystem.detectPython() : system.python();
        check(!python.isEmpty(), "找到 Python：" + python, "没有 Python");
        if (python.isEmpty()) {
            finish();
            return;
        }

        int started = system.startAll("");
        check(started == 2, "两个插件都起来了（实际 " + started + "）", String.valueOf(started));

        PluginProcess status = find(system, "server-status");
        PluginProcess update = find(system, "launcher-update");
        check(status != null && update != null, "两个插件都被扫描到", "缺失");
        if (status == null || update == null) {
            system.shutdown();
            finish();
            return;
        }

        String statusUrl = waitUrl(status, 40000);
        String updateUrl = waitUrl(update, 40000);
        check(statusUrl != null, "server-status 报出自己的页面地址", logs(status));
        check(updateUrl != null, "launcher-update 报出自己的页面地址", logs(update));
        check(logs(status).contains("就绪"), "server-status initialize 完成（日志有「就绪」）", logs(status));
        check(logs(update).contains("就绪"), "launcher-update initialize 完成（日志有「就绪」）", logs(update));

        if (statusUrl != null) {
            String page = get(statusUrl, 8000).body;
            check(page.contains("服务器状态"), "server-status 页面能打开且内容正确", page.substring(0, 120));
            // 加一个必然连不上的服务器：接口要给出结果，而不是 500/挂掉
            String added = post(statusUrl + "api/add", "{\"host\":\"127.0.0.1:1\"}", 8000).body;
            check(added.contains("127.0.0.1:1"), "收藏服务器写进插件数据目录", added);
            String pinged = get(statusUrl + "api/ping?host=127.0.0.1:1", 15000).body;
            check(pinged.contains("\"ok\": false") || pinged.contains("\"ok\":false"),
                    "连不上的服务器返回 ok=false（不是异常）", pinged);
            String listed = get(statusUrl + "api/list", 8000).body;
            check(listed.contains("127.0.0.1:1"), "列表接口读回收藏", listed);
            check(post(statusUrl + "api/remove", "{\"host\":\"127.0.0.1:1\"}", 8000)
                    .body.contains("\"servers\": []"), "删除后列表为空", "");
        }

        if (updateUrl != null) {
            String page = get(updateUrl, 8000).body;
            check(page.contains("启动器更新"), "launcher-update 页面能打开且内容正确", page.substring(0, 120));
            String state = get(updateUrl + "api/state", 15000).body;
            check(state.contains("current"), "更新检查返回当前版本", state);
        }

        system.shutdown();
        check(status.state() != PluginProcess.State.RUNNING, "关机后 server-status 停了",
                status.state().name());
        finish();
    }

    private static PluginProcess find(PluginSystem system, String id) {
        for (PluginProcess plugin : system.plugins()) {
            if (id.equals(plugin.manifest().id)) {
                return plugin;
            }
        }
        return null;
    }

    /** 插件日志里那句「…：http://127.0.0.1:PORT/」——等它出现，最多 20 秒。 */
    private static String waitUrl(PluginProcess plugin, long timeoutMs) throws Exception {
        Pattern pattern = Pattern.compile("http://127\\.0\\.0\\.1:\\d+/");
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            Matcher matcher = pattern.matcher(logs(plugin));
            if (matcher.find()) {
                return matcher.group();
            }
            Thread.sleep(200);
        }
        return null;
    }

    private static String logs(PluginProcess plugin) {
        StringBuilder text = new StringBuilder();
        for (String line : plugin.logLines()) {
            text.append(line).append('\n');
        }
        return text.toString();
    }

    private static final class Response {
        int code;
        String body;
    }

    /** 本地面板的第一次请求偶尔会碰上半初始化状态：重试两次，别把偶发当失败。 */
    private static Response get(String url, int timeoutMs) throws Exception {
        Exception last = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                return getOnce(url, timeoutMs);
            } catch (Exception e) {
                last = e;
                Thread.sleep(400);
            }
        }
        throw last == null ? new java.io.IOException("GET 失败：" + url) : last;
    }

    private static Response post(String url, String json, int timeoutMs) throws Exception {
        Exception last = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                return postOnce(url, json, timeoutMs);
            } catch (Exception e) {
                last = e;
                Thread.sleep(400);
            }
        }
        throw last == null ? new java.io.IOException("POST 失败：" + url) : last;
    }

    private static Response getOnce(String url, int timeoutMs) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(timeoutMs);
        conn.setReadTimeout(timeoutMs);
        Response response = new Response();
        response.code = conn.getResponseCode();
        response.body = read(conn);
        return response;
    }

    private static Response postOnce(String url, String json, int timeoutMs) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(timeoutMs);
        conn.setReadTimeout(timeoutMs);
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json");
        OutputStream out = conn.getOutputStream();
        out.write(json.getBytes("UTF-8"));
        out.close();
        Response response = new Response();
        response.code = conn.getResponseCode();
        response.body = read(conn);
        return response;
    }

    private static String read(HttpURLConnection conn) throws Exception {
        java.io.InputStream stream = conn.getResponseCode() >= 400 ? conn.getErrorStream() : conn.getInputStream();
        if (stream == null) {
            return "";
        }
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int n;
        while ((n = stream.read(chunk)) > 0) {
            buffer.write(chunk, 0, n);
        }
        stream.close();
        return new String(buffer.toByteArray(), Charset.forName("UTF-8"));
    }

    private static void copy(File from, File to) throws Exception {
        if (from.isDirectory()) {
            to.mkdirs();
            File[] children = from.listFiles();
            if (children != null) {
                for (File child : children) {
                    copy(child, new File(to, child.getName()));
                }
            }
            return;
        }
        to.getParentFile().mkdirs();
        FileInputStream in = new FileInputStream(from);
        java.io.FileOutputStream out = new java.io.FileOutputStream(to);
        byte[] buffer = new byte[8192];
        int n;
        while ((n = in.read(buffer)) > 0) {
            out.write(buffer, 0, n);
        }
        in.close();
        out.close();
    }

    private static void deleteTree(File file) {
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteTree(child);
            }
        }
        file.delete();
    }

    private static void finish() {
        System.out.println("\n结果：通过 " + pass + " 项，失败 " + fail + " 项");
        System.exit(fail == 0 ? 0 : 1);
    }

    private NewPluginsTest() {
    }

    private static final List<String> UNUSED = new ArrayList<String>();
}
