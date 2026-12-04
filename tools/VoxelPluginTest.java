/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.core.Engine;
import com.forgottenmelody.plugin.PluginApiRegistry;
import com.forgottenmelody.plugin.PluginProcess;
import com.forgottenmelody.plugin.PluginSystem;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

/**
 * 网页补全包（voxel-extras）的端到端测试。
 *
 * <p>要证的事只有三件：
 * <ol>
 *   <li>插件能起来，并把接口登记给宿主（{@link PluginApiRegistry}）；</li>
 *   <li>登记的接口真能应答，且是插件自己的实现；</li>
 *   <li>插件不在时，宿主不会挂——登记表清空后界面回落到内核实现。</li>
 * </ol>
 *
 * <p>用真子进程、真 HTTP，不打桩。
 */
public final class VoxelPluginTest {

    private static int pass = 0;
    private static int fail = 0;

    public static void main(String[] args) throws Exception {
        File home = new File("/tmp/voxel-extras-test");
        deleteTree(home);
        home.mkdirs();
        System.setProperty("melody.home", home.getAbsolutePath());

        File plugins = new File(home, "plugins");
        plugins.mkdirs();
        File repo = new File(System.getProperty("melody.plugins", "plugins"));
        copy(new File(repo, "plugin_ipc.py"), new File(plugins, "plugin_ipc.py"));
        copy(new File(repo, "voxel-extras"), new File(plugins, "voxel-extras"));
        // 插件目录里的 data 目录是它自己的；别把仓库里的测试产物带进去
        deleteTree(new File(plugins, "voxel-extras/data"));

        ConfigStore config = new ConfigStore();
        config.setGameDir(new File(home, "game").getAbsolutePath());

        PluginSystem system = new PluginSystem(new Engine(config), plugins.getAbsolutePath(), "");
        try {
            int started = system.startAll("");
            check(started >= 1, "补全包插件已启动（" + started + " 个）");

            PluginProcess plugin = byId(system, "voxel-extras");
            check(plugin != null, "找到 voxel-extras 进程");
            if (plugin == null) {
                return;
            }

            String base = waitRegistered("net_check", 40000);
            check(base != null, "插件把接口登记给了宿主", base == null ? "超时" : base);
            if (base == null) {
                return;
            }
            check(PluginApiRegistry.isLoopback(base), "登记地址是回环：" + base);
            check(PluginApiRegistry.find("crash") != null, "crash 接口已登记");
            check(PluginApiRegistry.find("pack/export") != null, "pack/export 已登记");
            check(PluginApiRegistry.find("skin/abc") != null, "skin/ 前缀匹配已登记");

            String net = http(base + "/net_check");
            check(net.contains("\"ok\":true") && net.contains("\"items\""),
                    "net_check 由插件应答", cut(net));

            String zh = http(base + "/mcmod_status");
            check(zh.contains("\"limit\":40"), "mcmod_status 报出限额", cut(zh));

            String translate = httpPost(base + "/translate",
                    "{\"text\":\"launch game\",\"to\":\"zh-CN\",\"online\":\"0\"}");
            check(translate.contains("启动游戏"), "translate 命中内置词条", cut(translate));

            String translateMiss = httpPost(base + "/translate",
                    "{\"text\":\"zzzz-nonexistent-phrase\",\"to\":\"zh-CN\",\"online\":\"0\"}");
            check(translateMiss.contains("\"result\":\"\""),
                    "离线且没命中时返回空，不瞎翻", cut(translateMiss));

            byte[] skin = httpBytes(base + "/skin/Steve");
            check(skin.length > 64 && skin[0] == (byte) 0x89 && skin[1] == 'P',
                    "皮肤接口回 PNG（" + skin.length + " 字节）");

            // 需要实例的接口：实例不存在时要老实报错，不能 500
            String crash = httpPost(base + "/crash", "{\"instanceId\":\"no-such-instance\"}");
            // 既可能是「实例目录不存在」的结构化错误，也可能是「目录在、但没崩过」——
            // 两种都是诚实回答，只要不是 500 / 空白
            check((crash.contains("\"ok\":false") && crash.contains("实例"))
                            || crash.contains("\"found\":false"),
                    "实例不存在时 crash 不抛 500", cut(crash));

            // 真造一个实例目录，验证存档与崩溃归纳
            File game = new File(home, "game");
            File instance = new File(game, "versions/1.20.1");
            File saves = new File(instance, "saves/我的世界");
            saves.mkdirs();
            Files.write(new File(saves, "level.dat").toPath(), new byte[]{1, 2, 3, 4});
            Files.write(new File(saves, "region.mca").toPath(), new byte[1024]);
            File crashDir = new File(instance, "crash-reports");
            crashDir.mkdirs();
            Files.write(new File(crashDir, "crash-2025-01-01.txt").toPath(),
                    ("---- Minecraft Crash Report ----\n"
                            + "Description: Ticking entity\n\n"
                            + "java.lang.OutOfMemoryError: Java heap space\n").getBytes(
                            StandardCharsets.UTF_8));

            config.setVersion("1.20.1");
            String savesJson = httpPost(base + "/save/list", "{\"instanceId\":\"1.20.1\"}");
            check(savesJson.contains("我的世界"),
                    "save/list 找到存档（含中文名）", cut(savesJson));

            String backup = httpPost(base + "/save/backup",
                    "{\"instanceId\":\"1.20.1\",\"name\":\"我的世界\"}");
            check(backup.contains("\"backup\"") && backup.contains(".zip"),
                    "save/backup 真的打了 zip", cut(backup));

            String crash2 = httpPost(base + "/crash", "{\"instanceId\":\"1.20.1\"}");
            check(crash2.contains("内存不够了"),
                    "crash 把 OutOfMemoryError 归纳成人话", cut(crash2));

            String escape = httpPost(base + "/save/delete",
                    "{\"instanceId\":\"1.20.1\",\"name\":\"../../etc\"}");
            check(escape.contains("\"ok\":false"),
                    "save/delete 挡住路径穿越", cut(escape));

            // 插件停掉之后：登记清空，界面回落到内核实现
            system.shutdown();
            check(PluginApiRegistry.list().isEmpty(), "插件停掉后登记表清空");
            check(PluginApiRegistry.find("net_check") == null, "停掉后不再找到插件接口");
        } finally {
            try {
                system.shutdown();
            } catch (Exception ignored) {
                // 已经停了
            }
            deleteTree(home);
        }
        System.out.println();
        System.out.println("结果：通过 " + pass + " 项，失败 " + fail + " 项");
        if (fail > 0) {
            System.exit(1);
        }
    }

    // ------------------------------------------------------------------ 小工具

    private static void check(boolean ok, String label) {
        check(ok, label, "");
    }

    private static void check(boolean ok, String label, String detail) {
        if (ok) {
            pass++;
            System.out.println("  OK   " + label);
        } else {
            fail++;
            System.out.println("  FAIL " + label + (detail.isEmpty() ? "" : "  ← " + detail));
        }
    }

    private static String cut(String text) {
        if (text == null) {
            return "";
        }
        String flat = text.replace('\n', ' ');
        return flat.length() > 120 ? flat.substring(0, 120) + "…" : flat;
    }

    private static PluginProcess byId(PluginSystem system, String id) {
        for (PluginProcess plugin : system.plugins()) {
            if (id.equals(plugin.manifest().id)) {
                return plugin;
            }
        }
        return null;
    }

    private static String waitRegistered(String endpoint, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            PluginApiRegistry.Route route = PluginApiRegistry.find(endpoint);
            if (route != null) {
                return route.base;
            }
            Thread.sleep(300);
        }
        return null;
    }

    private static String http(String url) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        try {
            connection.setConnectTimeout(4000);
            connection.setReadTimeout(20000);
            return read(connection);
        } finally {
            connection.disconnect();
        }
    }

    private static String httpPost(String url, String json) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        try {
            connection.setConnectTimeout(4000);
            connection.setReadTimeout(30000);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json");
            byte[] payload = json.getBytes(StandardCharsets.UTF_8);
            connection.setFixedLengthStreamingMode(payload.length);
            OutputStream out = connection.getOutputStream();
            out.write(payload);
            out.close();
            return read(connection);
        } finally {
            connection.disconnect();
        }
    }

    private static byte[] httpBytes(String url) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        try {
            connection.setConnectTimeout(4000);
            connection.setReadTimeout(20000);
            InputStream in = connection.getInputStream();
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int count;
            while ((count = in.read(chunk)) > 0) {
                buffer.write(chunk, 0, count);
            }
            in.close();
            return buffer.toByteArray();
        } finally {
            connection.disconnect();
        }
    }

    private static String read(HttpURLConnection connection) throws Exception {
        InputStream in = connection.getResponseCode() >= 400
                ? connection.getErrorStream() : connection.getInputStream();
        if (in == null) {
            return "";
        }
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int count;
        while ((count = in.read(chunk)) > 0) {
            buffer.write(chunk, 0, count);
        }
        in.close();
        return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void copy(File source, File target) throws Exception {
        if (source.isDirectory()) {
            target.mkdirs();
            File[] children = source.listFiles();
            if (children == null) {
                return;
            }
            for (File child : children) {
                if (child.getName().equals("__pycache__") || child.getName().equals("data")) {
                    continue;
                }
                copy(child, new File(target, child.getName()));
            }
            return;
        }
        target.getParentFile().mkdirs();
        Files.copy(source.toPath(), target.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }

    private static void deleteTree(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        try {
            Path root = file.toPath();
            if (Files.isDirectory(root)) {
                Files.walk(root).sorted(Comparator.reverseOrder()).forEach(path -> {
                    try {
                        Files.deleteIfExists(path);
                    } catch (Exception ignored) {
                        // 删不掉就算了
                    }
                });
            } else {
                Files.deleteIfExists(root);
            }
        } catch (Exception ignored) {
            // 同上
        }
    }
}
