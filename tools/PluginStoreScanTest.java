/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import com.forgottenmelody.api.FacadePlugins;
import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.core.Bootstrap;
import com.forgottenmelody.plugin.PluginRepository;
import com.forgottenmelody.util.Json;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** 插件商店自动扫描插件库、镜像回退与 Java 插件安装测试。 */
public final class PluginStoreScanTest {
    private static int pass;
    private static int fail;

    public static void main(String[] args) throws Exception {
        Path base = Files.createTempDirectory(Files.createDirectories(Paths.get("build")),
                "plugin-store-scan-").toAbsolutePath();
        Path home = Files.createDirectories(base.resolve("home"));
        System.setProperty("melody.home", home.toString());
        PluginRepository.invalidate();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", new HttpHandler() {
            @Override
            public void handle(HttpExchange exchange) throws IOException {
                String path = exchange.getRequestURI().getPath();
                if (path == null || (!path.endsWith("/repo.zip") && !path.equals("/repo.zip"))) {
                    send(exchange, 404, new byte[0]);
                    return;
                }
                try {
                    send(exchange, 200, archive(base));
                } catch (Exception e) {
                    send(exchange, 500, String.valueOf(e).getBytes(StandardCharsets.UTF_8));
                }
            }
        });
        server.start();
        int port = server.getAddress().getPort();
        try {
            ConfigStore config = new ConfigStore();
            config.setPluginDir(home.resolve("installed-plugins").toString());
            config.setPluginSystemEnabled(false);
            // 第一个源故意指向不可达地址，镜像前缀把请求带回本机测试服务器
            config.setPluginStoreRepo("http://127.0.0.1:1/repo.zip");
            config.setPluginStoreMirrors("http://127.0.0.1:" + port + "/mirror/");
            FacadePlugins store = new FacadePlugins(config);
            List<Object> catalog = store.catalog(true);
            check(catalog.size() == 2, "自动扫描插件库得到 2 个插件（实际 " + catalog.size() + "）");
            Map<String, Object> python = find(catalog, "example-logic");
            Map<String, Object> java = find(catalog, "example-java");
            check(python != null && "python".equals(python.get("language")),
                    "扫描得到 Python 插件条目");
            check(java != null && "java".equals(java.get("language"))
                            && "example.java.plugin.ExampleJavaPlugin".equals(java.get("mainClass")),
                    "扫描得到 Java 插件条目与 mainClass");
            check(java != null && String.valueOf(java.get("repoSource")).contains("/mirror/"),
                    "自动扫描通过镜像站回退：" + (java == null ? "" : java.get("repoSource")));

            store.installFromCatalog("example-java");
            Map<String, Object> installed = installed(store, "example-java");
            check(installed != null && Boolean.TRUE.equals(installed.get("disabled")),
                    "Java 插件从商店安装后默认禁用");
            check(installed != null && "java".equals(installed.get("language")),
                    "已安装列表保留插件语言信息");
            check(new File(config.getPluginDir(), "example-java/plugin.jar").isFile(),
                    "Java 插件 JAR 已解包到插件目录");

            config.setPluginSystemEnabled(true);
            config.save();
            store.setEnabled("example-java", true);
            Map<String, Object> running = installed(store, "example-java");
            check(running != null && "RUNNING".equals(running.get("state")),
                    "启用后 Java 插件成功启动：" + running);
            store.uninstall("example-java");

            // 网络全部失败时回退到内置静态目录
            PluginRepository.invalidate();
            ConfigStore offline = new ConfigStore();
            offline.setPluginDir(home.resolve("installed-plugins-2").toString());
            offline.setPluginStoreRepo("http://127.0.0.1:1/nope.zip");
            offline.setPluginStoreMirrors("none");
            List<Object> fallback = new FacadePlugins(offline).catalog(true);
            check(find(fallback, "example-logic") != null, "扫描失败时回退到内置插件目录");
        } finally {
            Bootstrap.shutdown();
            server.stop(0);
        }
        System.out.println("通过 " + pass + " 项，失败 " + fail + " 项");
        System.exit(fail == 0 ? 0 : 1);
    }

    private static void send(HttpExchange exchange, int status, byte[] body) throws IOException {
        exchange.sendResponseHeaders(status, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    private static byte[] archive(Path base) throws Exception {
        byte[] jar = buildJavaJar(base);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
            zipText(zip, "repo-main/plugins/example-logic/plugin.json",
                    "{\"id\":\"example-logic\",\"name\":\"示例逻辑\",\"version\":\"1.0.0\","
                            + "\"core_api_version\":\">=1.0.0 <2.0.0\","
                            + "\"capabilities\":[\"plugin.data\"],\"entry\":\"main.py\","
                            + "\"ui\":{\"type\":\"none\"}}");
            zipText(zip, "repo-main/plugins/example-logic/main.py",
                    "from plugin_ipc import PluginIPC\n"
                            + "ipc=PluginIPC()\nipc.start()\nipc.wait_initialized()\nipc.log('ok')\n");
            zipText(zip, "repo-main/plugins/example-java/plugin.json",
                    new String(Files.readAllBytes(Paths.get("examples/java-plugin/plugin.json")),
                            StandardCharsets.UTF_8));
            ZipEntry entry = new ZipEntry("repo-main/plugins/example-java/plugin.jar");
            entry.setTime(0L);
            zip.putNextEntry(entry);
            zip.write(jar);
            zip.closeEntry();
        }
        return out.toByteArray();
    }

    private static byte[] buildJavaJar(Path base) throws Exception {
        Path classes = Files.createDirectories(base.resolve("java-classes"));
        Process javac = new ProcessBuilder("javac", "--release", "8", "-encoding", "UTF-8",
                "-cp", System.getProperty("java.class.path"), "-d", classes.toString(),
                "examples/java-plugin/src/example/java/plugin/ExampleJavaPlugin.java")
                .redirectErrorStream(true).start();
        if (javac.waitFor() != 0) {
            throw new IllegalStateException("编译示例 Java 插件失败");
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (JarOutputStream jar = new JarOutputStream(out)) {
            Path cls = classes.resolve("example/java/plugin/ExampleJavaPlugin.class");
            jar.putNextEntry(new JarEntry("example/java/plugin/ExampleJavaPlugin.class"));
            jar.write(Files.readAllBytes(cls));
            jar.closeEntry();
        }
        return out.toByteArray();
    }

    private static void zipText(ZipOutputStream zip, String name, String text) throws Exception {
        ZipEntry entry = new ZipEntry(name);
        entry.setTime(0L);
        zip.putNextEntry(entry);
        zip.write(text.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static Map<String, Object> find(List<Object> items, String id) {
        for (Object raw : items) {
            Map<String, Object> item = Json.obj(raw);
            if (id.equals(Json.str(item.get("id")))) return item;
        }
        return null;
    }

    private static Map<String, Object> installed(FacadePlugins store, String id) {
        Map<String, Object> installed = store.installed();
        List<Object> items = Json.list(installed.get("items"));
        if (items == null) return null;
        return find(items, id);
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
