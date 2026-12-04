/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.core.Engine;
import com.forgottenmelody.core.PluginStore;
import com.forgottenmelody.plugin.PluginProcess;
import com.forgottenmelody.plugin.PluginSystem;
import com.sun.net.httpserver.HttpServer;
import java.io.File;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * 示例 AI 插件端到端：真实子进程 → diagnose.read → 本地模型（模拟）→ 结论落盘。
 *
 * <p>覆盖两个曾经真实存在的缺陷：
 * <ul>
 *   <li>{@code launch.status} 事件过去从不发出，插件订阅永远收不到；</li>
 *   <li>{@code plugin_ipc} 在读线程里原地跑事件回调，回调里再 {@code call()}
 *       会自己等自己，必死锁（表现为插件什么都不做、也不报错）。</li>
 * </ul>
 */
public class AiPluginTest {
    static int pass, fail;

    /** 真实崩溃日志：{@code -Dmelody.test.log=/path/latest.log} 指定，否则跳过该断言。 */
    static final String LOG = System.getProperty("melody.test.log", "");
    public static void main(String[] a) throws Exception {
        
        File game = new File(System.getProperty("user.home"), ".minecraft");
        new File(game, "logs").mkdirs();
        File crashLog = new File(game, "logs/latest.log");
        if (new File(LOG).isFile()) {
            Files.copy(new File(LOG).toPath(), crashLog.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } else {
            // 没有真实日志时用最小样本，保证测试不依赖外部文件
            Files.write(crashLog.toPath(), ("[12:00:00] [main/ERROR]: Unable to launch\n"
                    + "Caused by: joptsimple.MissingRequiredOptionException: "
                    + "Missing required option(s) ['userProperties']\n").getBytes("UTF-8"));
        }

        final String[] seen = new String[1];
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", ex -> {
            seen[0] = new String(readAll(ex.getRequestBody()), StandardCharsets.UTF_8);
            String reply = "{\"choices\":[{\"message\":{\"content\":"
                    + "\"结论：参数缺 userProperties\\n原因：Forge 需要该参数\\n1. 重新启动即可\"}}]}";
            byte[] out = reply.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, out.length);
            ex.getResponseBody().write(out);
            ex.close();
        });
        server.start();
        int port = server.getAddress().getPort();

        File plugins = new File(System.getProperty("user.home"), "plugins");
        plugins.mkdirs();
        copy(new File("plugins/example-ai-diag"), new File(plugins, "example-ai-diag"));
        copy(new File("plugins/plugin_ipc.py"), new File(plugins, "plugin_ipc.py"));

        ConfigStore config = new ConfigStore();
        config.setGameDir(game.getAbsolutePath());
        Engine engine = new Engine(config);
        PluginSystem system = new PluginSystem(engine, plugins.getAbsolutePath(), "");
        system.startAll("");
        Thread.sleep(2000);

        PluginProcess plugin = system.plugins().get(0);
        PluginStore store = new PluginStore("example-ai-diag");
        store.write("config", map("endpoint", "http://127.0.0.1:" + port, "model", "demo"));
        // 让插件重载配置：直接触发一次分析前先写 config，再发事件
        engine.emit("launch.status", map("status", "crashed", "versionId", ""));
        Thread.sleep(3000);
        long deadline = System.currentTimeMillis() + 15000;
        while (System.currentTimeMillis() < deadline && store.read("last-analysis") == null) {
            engine.emit("launch.status", map("status", "crashed", "versionId", ""));
            Thread.sleep(500);
        }
        Object answer = store.read("last-analysis");

        StringBuilder log = new StringBuilder();
        for (String line : plugin.logLines()) log.append(line).append('\n');
        System.out.println("--- 插件日志 ---\n" + log.toString().trim());

        check(plugin.state() == PluginProcess.State.RUNNING, "插件运行中");
        check(answer != null, "插件拿到了 AI 结论并落盘");
        check(String.valueOf(answer).contains("userProperties"), "结论含根因关键词");
        check(seen[0] != null, "确实请求了本地模型");
        check(seen[0] != null && seen[0].contains("MissingRequiredOptionException"),
                "请求体带启动器给的规则瘦身日志");
        check(seen[0] != null && !seen[0].contains("accessToken"), "请求体不含凭证");
        check(log.toString().contains("规则命中"), "插件日志列出命中的规则 id");

        system.shutdown();
        server.stop(0);
        System.out.println("\n通过 " + pass + " 项，失败 " + fail + " 项");
        System.exit(fail == 0 ? 0 : 1);
    }
    static Map<String, Object> map(String k, Object v) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put(k, v);
        return m;
    }
    static Map<String, Object> map(String k, Object v, String k2, Object v2) {
        Map<String, Object> m = map(k, v);
        m.put(k2, v2);
        return m;
    }
    static byte[] readAll(java.io.InputStream in) throws java.io.IOException {
        java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
        byte[] c = new byte[8192]; int n;
        while ((n = in.read(c)) > 0) b.write(c, 0, n);
        return b.toByteArray();
    }
    static void copy(File s, File d) throws Exception {
        if (s.isDirectory()) {
            d.mkdirs();
            File[] fs = s.listFiles();
            if (fs != null) for (File f : fs) copy(f, new File(d, f.getName()));
        } else {
            d.getParentFile().mkdirs();
            Files.copy(s.toPath(), d.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }
    static void check(boolean ok, String what) {
        if (ok) { pass++; System.out.println("  OK   " + what); }
        else { fail++; System.out.println("  FAIL " + what); }
    }
}
