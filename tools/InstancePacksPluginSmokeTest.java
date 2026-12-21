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
import com.forgottenmelody.mc.InstallRecord;
import com.forgottenmelody.mc.Paths;
import com.forgottenmelody.plugin.PluginProcess;
import com.forgottenmelody.plugin.PluginSystem;
import com.forgottenmelody.util.Json;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** 整合包与实例快照插件端到端：快照、导出、升级预览、原地升级与自动回滚点。 */
public final class InstancePacksPluginSmokeTest {
    private static int pass;
    private static int fail;

    public static void main(String[] args) throws Exception {
        Path home = Files.createTempDirectory(Files.createDirectories(java.nio.file.Paths.get("build")),
                "instance-packs-smoke-").toAbsolutePath();
        String oldMelody = System.getProperty("melody.home");
        System.setProperty("melody.home", home.resolve(".forgotten-melody").toString());
        try {
            run(home);
        } finally {
            if (oldMelody == null) System.clearProperty("melody.home");
            else System.setProperty("melody.home", oldMelody);
        }
        System.out.println("通过 " + pass + " 项，失败 " + fail + " 项");
        System.exit(fail == 0 ? 0 : 1);
    }

    private static void run(Path home) throws Exception {
        Path game = home.resolve("game");
        Files.createDirectories(game.resolve("mods"));
        Files.createDirectories(game.resolve("config"));
        Files.createDirectories(game.resolve("saves/w"));
        Files.createDirectories(game.resolve("versions/demo"));
        write(game.resolve("mods/keep.jar"), "oldkeep");
        write(game.resolve("mods/old.jar"), "old");
        write(game.resolve("config/a.toml"), "config1");
        write(game.resolve("saves/w/level.dat"), "save");
        Paths.writeVersionMeta(game.toFile(), "demo", "pack", "1.20.1", "vanilla");

        ConfigStore config = new ConfigStore();
        config.setGameDir(game.toString());
        config.setVersion("demo");
        config.setIsolation("off");
        config.setPluginDir(home.resolve("plugins").toString());
        Engine engine = new Engine(config);
        // 预置安装记录，验证升级时能清理旧记录中不再包含的文件
        InstallRecord record = InstallRecord.create("demo", "pack", "1.20.1");
        record.packName = "Demo";
        record.packVersion = "1.0";
        record.save(game.toFile());
        record.addFile(game.toFile(), game.resolve("mods/old.jar").toFile(), "mods/old.jar");
        record.save(game.toFile());

        File source = new File("plugins/instance-packs");
        File pluginDir = new File(config.getPluginDir(), "instance-packs");
        Files.createDirectories(pluginDir.toPath());
        copy(new File(source, "plugin.json"), new File(pluginDir, "plugin.json"));
        copy(new File(source, "main.py"), new File(pluginDir, "main.py"));

        PluginSystem system = new PluginSystem(engine, config.getPluginDir(), "");
        system.loadDisabled();
        system.setDisabledChecked("instance-packs", false);
        int started = system.startAll("");
        PluginProcess plugin = system.plugins().get(0);
        List<Map<String, Object>> items = new ArrayList<Map<String, Object>>();
        long deadline = System.currentTimeMillis() + 15000;
        while (System.currentTimeMillis() < deadline) {
            if (plugin.running()) {
                items = plugin.uiItems("web");
                if (items.size() >= 7) break;
            }
            Thread.sleep(100);
        }
        check(started == 1 && plugin.running(), "插件启动成功（" + started + "）：" + logs(plugin));
        if (!plugin.running()) {
            system.shutdown();
            return;
        }
        check(items.size() == 7, "插件向 Web 注册页面与按钮（实际 " + items.size() + "）");

        // 1) 通过插件创建快照
        check(plugin.activateUi("web", "snapshot-create"), "触发创建快照按钮");
        waitFor(() -> InstanceSnapshot.list("demo").size() >= 1);
        check(InstanceSnapshot.list("demo").size() == 1, "插件创建实例快照成功");

        // 2) 通过插件导出整合包
        check(plugin.activateUi("web", "pack-export"), "触发导出整合包按钮");
        File exports = new File(Paths.root(), "exports");
        waitFor(() -> hasMrpack(exports));
        check(hasMrpack(exports), "插件导出整合包文件");
        check(!hasZipEntry(firstMrpack(exports), "overrides/saves/w/level.dat"),
                "导出整合包不包含玩家存档");

        // 3) 登记升级包 → 预览 → 原地升级
        File update = home.resolve("update.mrpack").toFile();
        writeUpdatePack(update);
        PluginStore store = new PluginStore("instance-packs");
        store.write("upgrade_path", update.getAbsolutePath());

        check(plugin.activateUi("web", "pack-preview"), "触发升级预览按钮");
        waitFor(() -> pageText(plugin, "overview").contains("可原地升级"));
        check(pageText(plugin, "overview").contains("可原地升级"),
                "插件展示升级预览结果：" + pageText(plugin, "overview").replace('\n', ' '));
        check(plugin.activateUi("web", "pack-upgrade"), "触发原地升级按钮");
        waitFor(() -> {
            try {
                return Files.exists(game.resolve("mods/keep.jar"))
                        && "newkeep".equals(read(game.resolve("mods/keep.jar")));
            } catch (Exception e) {
                return false;
            }
        });
        check("newkeep".equals(read(game.resolve("mods/keep.jar"))),
                "插件原地升级更新 mods/keep.jar");
        check(!Files.exists(game.resolve("mods/old.jar")), "原地升级移除旧安装记录文件");
        check("save".equals(read(game.resolve("saves/w/level.dat"))),
                "原地升级不触碰存档");
        check(InstanceSnapshot.list("demo").size() >= 2, "原地升级创建升级前快照");

        // 4) 通过插件恢复最新快照（升级前），验证回滚
        String latest = InstanceSnapshot.list("demo").get(0).id;
        check(latest != null && !latest.isEmpty(), "升级前快照可列出");
        check(plugin.activateUi("web", "snapshot-restore"), "触发恢复最新快照按钮");
        waitFor(() -> {
            try {
                return "oldkeep".equals(read(game.resolve("mods/keep.jar")));
            } catch (Exception e) {
                return false;
            }
        });
        check("oldkeep".equals(read(game.resolve("mods/keep.jar"))),
                "插件恢复最新快照回滚文件");
        check("save".equals(read(game.resolve("saves/w/level.dat"))),
                "恢复快照不触碰存档");

        system.shutdown();
        check(plugin.state() == PluginProcess.State.STOPPED, "插件系统关闭后插件停止");
    }

    private static void writeUpdatePack(File target) throws Exception {
        Map<String, Object> index = new LinkedHashMap<String, Object>();
        index.put("formatVersion", Integer.valueOf(1));
        index.put("game", "minecraft");
        index.put("versionId", "1.1");
        index.put("name", "Demo");
        Map<String, Object> deps = new LinkedHashMap<String, Object>();
        deps.put("minecraft", "1.20.1");
        index.put("dependencies", deps);
        index.put("files", new ArrayList<Object>());
        Files.createDirectories(target.toPath().getParent());
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(target.toPath()),
                StandardCharsets.UTF_8)) {
            zipText(zip, "modrinth.index.json", Json.stringify(index));
            zipText(zip, "overrides/mods/keep.jar", "newkeep");
            zipText(zip, "overrides/config/a.toml", "config2");
        }
    }

    private static void zipText(ZipOutputStream zip, String name, String text) throws Exception {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(text.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static boolean hasMrpack(File dir) {
        File[] files = dir.listFiles();
        if (files == null) return false;
        for (File file : files) {
            if (file.isFile() && file.getName().endsWith(".mrpack")) return true;
        }
        return false;
    }

    private static File firstMrpack(File dir) {
        File[] files = dir.listFiles();
        if (files != null) {
            for (File file : files) {
                if (file.isFile() && file.getName().endsWith(".mrpack")) return file;
            }
        }
        return null;
    }

    private static boolean hasZipEntry(File file, String name) {
        if (file == null) return false;
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(file)) {
            return zip.getEntry(name) != null;
        } catch (Exception e) {
            return false;
        }
    }

    private static String pageText(PluginProcess plugin, String id) {
        for (Map<String, Object> item : plugin.uiItems("web")) {
            if (id.equals(item.get("id"))) return String.valueOf(item.get("text"));
        }
        return "";
    }

    private interface Condition {
        boolean ok() throws Exception;
    }

    private static void waitFor(Condition condition) throws Exception {
        long deadline = System.currentTimeMillis() + 10000;
        while (System.currentTimeMillis() < deadline) {
            if (condition.ok()) return;
            Thread.sleep(100);
        }
    }

    private static String logs(PluginProcess plugin) {
        StringBuilder sb = new StringBuilder();
        for (String line : plugin.logLines()) sb.append(line).append(" | ");
        return sb.toString();
    }

    private static String read(Path path) throws Exception {
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
    }

    private static void write(Path path, String text) throws Exception {
        Files.createDirectories(path.getParent());
        Files.write(path, text.getBytes(StandardCharsets.UTF_8));
    }

    private static void copy(File from, File to) throws Exception {
        Files.createDirectories(to.toPath().getParent());
        Files.copy(from.toPath(), to.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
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
