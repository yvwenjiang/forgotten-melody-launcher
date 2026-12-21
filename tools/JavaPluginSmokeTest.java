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
import com.forgottenmelody.mc.InstanceSnapshot;
import com.forgottenmelody.plugin.PluginProcess;
import com.forgottenmelody.plugin.PluginSystem;
import com.forgottenmelody.util.Json;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

/** 进程内 Java 插件端到端：加载、能力校验、事件、界面按钮、快照调用、停止。 */
public final class JavaPluginSmokeTest {
    private static int pass;
    private static int fail;

    public static void main(String[] args) throws Exception {
        Path home = Files.createTempDirectory(Files.createDirectories(Paths.get("build")),
                "java-plugin-home-").toAbsolutePath();
        String oldHome = System.getProperty("melody.home");
        System.setProperty("melody.home", home.resolve(".forgotten-melody").toString());
        try {
            run(home);
        } finally {
            if (oldHome == null) System.clearProperty("melody.home");
            else System.setProperty("melody.home", oldHome);
        }
        System.out.println("通过 " + pass + " 项，失败 " + fail + " 项");
        System.exit(fail == 0 ? 0 : 1);
    }

    private static void run(Path home) throws Exception {
        Path game = home.resolve("game");
        Files.createDirectories(game.resolve("mods"));
        Files.write(game.resolve("mods/example.jar"), "mod".getBytes(StandardCharsets.UTF_8));
        Files.write(game.resolve("options.txt"), "lang:zh_cn".getBytes(StandardCharsets.UTF_8));
        Files.createDirectories(game.resolve("versions/demo"));
        com.forgottenmelody.mc.Paths.writeVersionMeta(game.toFile(), "demo", "pack", "1.20.1", "vanilla");

        ConfigStore config = new ConfigStore();
        config.setGameDir(game.toString());
        config.setVersion("demo");
        config.setIsolation("off");
        config.setPluginDir(home.resolve("installed-plugins").toString());
        Engine engine = new Engine(config);

        File pluginDir = new File(config.getPluginDir(), "example-java");
        pluginDir.mkdirs();
        copy(Paths.get("examples/java-plugin/plugin.json"),
                pluginDir.toPath().resolve("plugin.json"));
        File classes = home.resolve("java-classes").toFile();
        classes.mkdirs();
        String cp = System.getProperty("java.class.path");
        Process javac = new ProcessBuilder("javac", "--release", "8", "-encoding", "UTF-8",
                "-cp", cp, "-d", classes.getAbsolutePath(),
                "examples/java-plugin/src/example/java/plugin/ExampleJavaPlugin.java")
                .redirectErrorStream(true).start();
        String out = slurp(javac.getInputStream());
        int code = javac.waitFor();
        if (code != 0) throw new IllegalStateException("编译 Java 示例失败：" + out);
        File jar = new File(pluginDir, "plugin.jar");
        try (JarOutputStream jarOut = new JarOutputStream(new FileOutputStream(jar))) {
            addClass(jarOut, classes.toPath(), "example/java/plugin/ExampleJavaPlugin.class",
                    "example/java/plugin/ExampleJavaPlugin.class");
            File[] nested = new File(classes, "example/java/plugin").listFiles();
            if (nested != null) {
                for (File file : nested) {
                    if (file.isFile() && file.getName().contains("$")) {
                        addClass(jarOut, classes.toPath(),
                                "example/java/plugin/" + file.getName(),
                                "example/java/plugin/" + file.getName());
                    }
                }
            }
        }

        PluginSystem system = new PluginSystem(engine, config.getPluginDir(), "");
        int started = system.startAll("");
        List<PluginProcess> list = system.plugins();
        check(started == 1 && list.size() == 1, "Java 插件无需 Python 即可启动（" + started + "）");
        PluginProcess plugin = list.get(0);
        StringBuilder logs = new StringBuilder();
        for (String line : plugin.logLines()) logs.append(line).append('\n');
        check(plugin.state() == PluginProcess.State.RUNNING, "Java 插件状态 RUNNING：" + logs);
        check(logs.toString().contains("Java 示例已载入") || logs.toString().contains("Java 进程内插件"),
                "Java 插件已载入并写日志");

        PluginStore store = new PluginStore("example-java");
        Map<String, Object> info = Json.obj(store.read("info"));
        check(info != null && "demo".equals(Json.str(info.get("versionId"))),
                "Java 插件通过能力白名单调用 core.info");
        check(String.valueOf(store.read("denied")).contains("capability_denied"),
                "Java 插件未声明能力仍被拒绝：" + store.read("denied"));
        check(system.plugins().get(0).uiItems("web").size() >= 2,
                "Java 插件向 Web 注册页面与按钮");

        check(plugin.activateUi("web", "java-snapshot"), "宿主触发 Java 按钮");
        long deadline = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < deadline && asLong(store.read("buttonCalls")) != 1) {
            Thread.sleep(50);
        }
        check(asLong(store.read("buttonCalls")) == 1,
                "Java 按钮回调执行：" + store.read("lastButton"));
        check(InstanceSnapshot.list("demo").size() == 1,
                "Java 插件调用 snapshot.create 成功");
        engine.emit("launch.status", new LinkedHashMap<String, Object>());
        deadline = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < deadline && asLong(store.read("events")) != 1) {
            Thread.sleep(50);
        }
        check(asLong(store.read("events")) == 1,
                "Java 插件收到宿主事件：" + store.read("lastEvent"));
        boolean pageUpdated = false;
        for (Map<String, Object> item : plugin.uiItems("web")) {
            if ("java-status".equals(item.get("id"))
                    && String.valueOf(item.get("text")).contains("已收到事件：1")) {
                pageUpdated = true;
            }
        }
        check(pageUpdated, "Java 插件事件回调更新界面页面");

        // 同时验证 Engine 的更多插件接口（内容只读与整合包导出）
        Object counts = callEngine(engine, "content.counts",
                new LinkedHashMap<String, Object>());
        check(counts instanceof Map && ((Map<?, ?>) counts).get("mod") instanceof Number
                && ((Number) ((Map<?, ?>) counts).get("mod")).intValue() == 1,
                "content.counts 返回已安装模组数");
        Map<String, Object> exportParams = new LinkedHashMap<String, Object>();
        exportParams.put("versionId", "demo");
        exportParams.put("path", home.resolve("export/demo.mrpack").toString());
        Object exported = callEngine(engine, "modpack.export", exportParams);
        check(exported instanceof Map && Boolean.TRUE.equals(((Map<?, ?>) exported).get("ok")),
                "modpack.export 生成整合包");
        check(Files.isRegularFile(home.resolve("export/demo.mrpack")), "导出文件存在");

        system.shutdown();
        check(plugin.state() == PluginProcess.State.STOPPED, "Java 插件停止后状态 STOPPED");
        check(Boolean.TRUE.equals(store.read("disabled")), "onDisable 被调用并落盘");
    }

    private static long asLong(Object value) {
        if (value instanceof Number) return ((Number) value).longValue();
        try {
            return Long.parseLong(String.valueOf(value).replaceAll("\\..*$", ""));
        } catch (Exception e) {
            return -1;
        }
    }

    private static Object callEngine(Engine engine, String method, Map<String, Object> params)
            throws Exception {
        com.forgottenmelody.core.Dispatcher dispatcher =
                new com.forgottenmelody.core.Dispatcher("test", null);
        engine.registerOn(dispatcher);
        Map<String, Object> req = new LinkedHashMap<String, Object>();
        req.put("jsonrpc", "2.0");
        req.put("id", Integer.valueOf(1));
        req.put("method", method);
        req.put("params", params);
        String response = dispatcher.handle(Json.stringify(req));
        Map<String, Object> parsed = Json.obj(Json.parse(response));
        if (parsed == null) throw new IllegalStateException("无效响应");
        if (parsed.get("error") != null) throw new IllegalStateException(String.valueOf(parsed.get("error")));
        return parsed.get("result");
    }

    private static void addClass(JarOutputStream jar, Path base, String entry, String source)
            throws Exception {
        Path file = base.resolve(source);
        if (!Files.isRegularFile(file)) return;
        jar.putNextEntry(new JarEntry(entry));
        jar.write(Files.readAllBytes(file));
        jar.closeEntry();
    }

    private static void copy(Path from, Path to) throws Exception {
        Files.createDirectories(to.getParent());
        Files.copy(from, to, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }

    private static String slurp(java.io.InputStream in) throws Exception {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void check(boolean ok, String message) {
        if (ok) {
            pass++;
            System.out.println("  OK   " + message);
        } else {
            fail++;
            System.out.println("  FAIL " + message);
        }
    }
}
