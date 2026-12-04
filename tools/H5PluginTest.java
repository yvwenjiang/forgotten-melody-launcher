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

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * H5 示例插件端到端：真实拉起插件 → 插件起本地 HTTP 服务 → 页面/API 可用 → 关闭。
 *
 * <p>验证「用 HTML/JS 写界面」这条路是通的：页面拿到的数据确实来自启动器核心。
 */
public class H5PluginTest {
    static int pass, fail;

    public static void main(String[] a) throws Exception {
        System.setProperty("user.home", "/tmp/h5-plugin-home");
        System.setProperty("mclauncher.selftest.noui", "true");
        File plugins = new File("/tmp/h5-plugin-home/plugins");
        plugins.mkdirs();
        File repo = new File(System.getProperty("melody.plugins", "plugins"));
        copy(new File(repo, "example-h5-plugin"), new File(plugins, "example-h5-plugin"));
        copy(new File(repo, "plugin_ipc.py"), new File(plugins, "plugin_ipc.py"));

        File game = new File("/tmp/h5-plugin-home/.minecraft");
        File version = new File(game, "versions/1.20.1-forge-47.4.10");
        new File(version, "mods").mkdirs();
        new File(version, "1.20.1-forge-47.4.10.json").createNewFile();

        ConfigStore config = new ConfigStore();
        config.setGameDir(game.getAbsolutePath());
        config.setVersion("1.20.1-forge-47.4.10");
        Engine engine = new Engine(config);
        PluginSystem system = new PluginSystem(engine, plugins.getAbsolutePath(), "");
        int started = system.startAll("");
        check(started == 1, "H5 插件启动 1 个（实际 " + started + "）");

        PluginProcess plugin = system.plugins().get(0);
        String url = null;
        for (int i = 0; i < 120 && url == null; i++) {
            Thread.sleep(250);
            for (String line : plugin.logLines()) {
                Matcher m = Pattern.compile("http://127\\.0\\.0\\.1:\\d+/").matcher(line);
                if (m.find()) {
                    url = m.group();
                }
            }
        }
        check(url != null, "插件日志里拿到了本地地址：" + url);
        if (url == null) {
            System.out.println("  状态=" + plugin.state() + " 错误=" + plugin.error());
            for (String line : plugin.logLines()) {
                System.out.println("  | " + line);
            }
        }
        if (url == null) {
            finish(system);
            return;
        }

        String html = http(url, null);
        check(html != null && html.contains("忘却的旋律"), "页面 index.html 可访问");
        check(html != null && html.contains("app.js"), "页面引用了 app.js");
        check(http(url + "style.css", null).contains("--accent"), "style.css 可访问");
        check(http(url + "app.js", null).contains("loadAll"), "app.js 可访问");

        String info = http(url + "api/info", null);
        if (!info.contains("\"version\"")) {
            System.out.println("  info 响应：" + info.substring(0, Math.min(240, info.length())));
        }
        check(info.contains("\"version\""), "GET /api/info 来自启动器核心");
        String versions = http(url + "api/versions", null);
        if (!versions.contains("1.20.1-forge-47.4.10")) {
            System.out.println("  versions 响应：" + versions.substring(0, Math.min(240, versions.length())));
        }
        check(versions.contains("1.20.1-forge-47.4.10"), "GET /api/versions 列出实例版本");
        String instance = http(url + "api/mods?versionId=1.20.1-forge-47.4.10", null);
        check(instance.contains("instanceDir"), "GET /api/mods 返回实例信息");
        String plan = http(url + "api/launch", "{\"versionId\":\"1.20.1-forge-47.4.10\"}");
        check(plan.contains("memoryMB"), "POST /api/launch 生成启动计划");

        String events = http(url + "api/events", null);
        check(events.contains("events"), "GET /api/events 可用");

        finish(system);
    }

    static void finish(PluginSystem system) {
        system.shutdown();
        System.out.println("\n通过 " + pass + " 项，失败 " + fail + " 项");
        System.exit(fail == 0 ? 0 : 1);
    }

    static String http(String url, String postBody) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(4000);
        connection.setReadTimeout(8000);
        if (postBody != null) {
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json");
            connection.getOutputStream().write(postBody.getBytes("UTF-8"));
        }
        int code = connection.getResponseCode();
        InputStream in = code >= 400 ? connection.getErrorStream() : connection.getInputStream();
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int read;
        while ((read = in.read(chunk)) > 0) {
            buffer.write(chunk, 0, read);
        }
        in.close();
        return buffer.toString("UTF-8");
    }

    static void copy(File from, File to) throws Exception {
        if (from.isDirectory()) {
            to.mkdirs();
            File[] children = from.listFiles();
            if (children != null) {
                for (File child : children) {
                    copy(child, new File(to, child.getName()));
                }
            }
        } else {
            to.getParentFile().mkdirs();
            Files.copy(from.toPath(), to.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
    }

    static void check(boolean ok, String what) {
        if (ok) {
            pass++;
            System.out.println("  OK   " + what);
        } else {
            fail++;
            System.out.println("  FAIL " + what);
        }
    }
}
