/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import com.forgottenmelody.mc.ContentIndex;
import com.forgottenmelody.mc.DownloadSources;
import com.forgottenmelody.mc.InstanceSnapshot;
import com.forgottenmelody.mc.InstallRecord;
import com.forgottenmelody.mc.Modpack;
import com.forgottenmelody.mc.ModpackTransfer;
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
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/** 实例快照/回滚，以及整合包导出、升级预览、原地升级与回滚。 */
public final class TransferSnapshotTest {

    private static int pass;
    private static int fail;

    public static void main(String[] args) throws Exception {
        System.out.println("== 实例快照与整合包流转 ==");
        Path home = Files.createTempDirectory("fm-transfer");
        String oldHome = System.getProperty("user.home");
        String oldMelody = System.getProperty("melody.home");
        try {
            System.setProperty("user.home", home.toString());
            System.setProperty("melody.home", home.resolve(".forgotten-melody").toString());
            snapshotLifecycle(home);
            modpackExportAndUpgrade(home);
        } finally {
            System.setProperty("user.home", oldHome == null ? "" : oldHome);
            if (oldMelody == null) System.clearProperty("melody.home");
            else System.setProperty("melody.home", oldMelody);
            deleteTree(home);
        }
        System.out.println("通过 " + pass + " 项，失败 " + fail + " 项");
        System.exit(fail == 0 ? 0 : 1);
    }

    private static void snapshotLifecycle(Path home) throws Exception {
        Path instances = home.resolve(".forgotten-melody/instances/demo");
        write(instances.resolve("mods/a.jar"), "a1");
        write(instances.resolve("config/c.toml"), "c1");
        write(instances.resolve("options.txt"), "opt");
        write(instances.resolve("saves/w/level.dat"), "save1");
        write(instances.resolve("logs/latest.log"), "log1");

        InstanceSnapshot.Info base = InstanceSnapshot.create(instances.toFile(), "demo",
                "base", false);
        check(base.files == 3, "快照只包含模组/配置/选项，共 3 个文件（实际 " + base.files + "）");
        check(!hasZipEntry(new File(InstanceSnapshot.rootDir(), "demo/" + base.id + ".zip"),
                "payload/saves/w/level.dat"), "快照默认不包含存档");
        check(InstanceSnapshot.list("demo").size() == 1, "快照列表包含 1 份");
        check(InstanceSnapshot.get("demo", "../bad") == null
                        && !InstanceSnapshot.delete("demo", "../bad"),
                "非法快照 ID 被拒绝");

        write(instances.resolve("mods/a.jar"), "a2");
        Files.delete(instances.resolve("config/c.toml"));
        write(instances.resolve("mods/b.jar"), "b1");
        write(instances.resolve("options.txt"), "opt2");
        write(instances.resolve("saves/w/level.dat"), "save2");
        write(instances.resolve("logs/latest.log"), "log2");

        InstanceSnapshot.RestoreResult restored = InstanceSnapshot.restore(
                instances.toFile(), "demo", base.id);
        check(read(instances.resolve("mods/a.jar")).equals("a1"), "回滚恢复模组内容");
        check(read(instances.resolve("config/c.toml")).equals("c1"), "回滚恢复被删除配置");
        check(read(instances.resolve("options.txt")).equals("opt"), "回滚恢复 options.txt");
        check(!Files.exists(instances.resolve("mods/b.jar")), "回滚移除快照后新增的文件");
        check(read(instances.resolve("saves/w/level.dat")).equals("save2"), "回滚不覆盖玩家存档");
        check(read(instances.resolve("logs/latest.log")).equals("log2"), "回滚不覆盖日志");
        check(restored.preRollback != null && restored.preRollback.id != null
                && InstanceSnapshot.list("demo").size() == 2, "恢复前自动创建回滚前快照");

        InstanceSnapshot.restore(instances.toFile(), "demo", restored.preRollback.id);
        check(read(instances.resolve("mods/a.jar")).equals("a2"), "回滚前快照可恢复升级前修改");
        check(read(instances.resolve("mods/b.jar")).equals("b1"), "回滚前快照可恢复新增文件");
        check(InstanceSnapshot.delete("demo", base.id), "快照可按 ID 删除");
    }

    private static void modpackExportAndUpgrade(Path home) throws Exception {
        Path game = home.resolve("game");
        Path instance = home.resolve(".forgotten-melody/instances/demo-pack");
        write(instance.resolve("mods/keep.jar"), "oldkeep");
        write(instance.resolve("mods/old.jar"), "old");
        write(instance.resolve("config/a.toml"), "config1");
        write(instance.resolve("saves/w/level.dat"), "save");
        write(instance.resolve("logs/latest.log"), "log");

        InstallRecord record = InstallRecord.create("demo-pack", "pack", "1.20.1");
        record.packId = "demo-pack";
        record.packName = "Demo Pack";
        record.packVersion = "1.0";
        record.packFormat = "MODRINTH";
        record.loaderType = "fabric";
        record.loaderVersion = "0.15.11";
        record.loaderId = "fabric-loader-0.15.11-1.20.1";
        record.save(game.toFile());
        record.addFile(instance.toFile(), instance.resolve("mods/keep.jar").toFile(), "mods/keep.jar");
        record.addFile(instance.toFile(), instance.resolve("mods/old.jar").toFile(), "mods/old.jar");
        record.addFile(instance.toFile(), instance.resolve("config/a.toml").toFile(), "config/a.toml");
        record.save(game.toFile());
        ContentIndex.record("demo-pack", "modrinth", "PROJ", "mod", "Sodium",
                "keep.jar", "ver-1", "1.0");

        File exported = home.resolve("out/demo.mrpack").toFile();
        ModpackTransfer.ExportResult export = ModpackTransfer.export(
                game.toFile(), "demo-pack", instance.toFile(), exported);
        check(exported.isFile() && export.files == 3, "导出生成 .mrpack 且包含 3 个受管文件");
        check(hasZipEntry(exported, "modrinth.index.json")
                        && hasZipEntry(exported, "melody-pack.json")
                        && hasZipEntry(exported, "overrides/mods/keep.jar"),
                "导出包含整合包索引、元数据与覆盖文件");
        check(!hasZipEntry(exported, "overrides/saves/w/level.dat"),
                "导出不包含玩家存档");
        Modpack.Result described = Modpack.describe(exported);
        check(described.format == Modpack.Format.MODRINTH
                        && "Demo Pack".equals(described.packName)
                        && "1.20.1".equals(described.mcVersion),
                "导出包可被 Modpack.describe 识别");
        try (ZipFile zip = new ZipFile(exported)) {
            Map<String, Object> index = Json.obj(Json.parse(
                    readZipText(zip, "modrinth.index.json")));
            Map<String, Object> deps = Json.obj(index.get("dependencies"));
            check("1.20.1".equals(Json.str(deps.get("minecraft")))
                            && "0.15.11".equals(Json.str(deps.get("fabric-loader"))),
                    "导出索引声明 Minecraft 与加载器依赖");
        }

        Path update = home.resolve("out/update.mrpack");
        Map<String, Object> index = new LinkedHashMap<String, Object>();
        index.put("formatVersion", Integer.valueOf(1));
        index.put("game", "minecraft");
        index.put("versionId", "1.1");
        index.put("name", "Demo Pack");
        Map<String, Object> deps = new LinkedHashMap<String, Object>();
        deps.put("minecraft", "1.20.1");
        deps.put("fabric-loader", "0.15.11");
        index.put("dependencies", deps);
        index.put("files", new ArrayList<Object>());
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(update),
                StandardCharsets.UTF_8)) {
            zipText(zip, "modrinth.index.json", Json.stringify(index));
            zipText(zip, "overrides/mods/keep.jar", "newkeep");
            zipText(zip, "overrides/mods/new.jar", "new");
            zipText(zip, "overrides/config/a.toml", "config2");
            zipText(zip, "overrides/saves/w/level.dat", "EVIL");
        }

        ModpackTransfer.Preview preview = ModpackTransfer.preview(
                update.toFile(), game.toFile(), "demo-pack", instance.toFile());
        check(preview.added.size() == 1 && "mods/new.jar".equals(preview.added.get(0).path),
                "升级预览列出新增文件");
        check(preview.changed.size() == 2, "升级预览列出 2 个修改文件（实际 "
                + preview.changed.size() + "）");
        check(preview.removed.size() == 1 && "mods/old.jar".equals(preview.removed.get(0).path),
                "升级预览列出将被移除的旧文件");
        check(preview.canApply(), "同版本整合包可原地升级");

        ModpackTransfer.UpgradeResult upgraded = ModpackTransfer.applyUpgrade(
                update.toFile(), game.toFile(), "demo-pack", instance.toFile(), 1,
                DownloadSources.OFFICIAL, null, QUIET, null);
        check(upgraded.snapshotId != null && !upgraded.snapshotId.isEmpty(),
                "原地升级创建升级前快照");
        check(read(instance.resolve("mods/keep.jar")).equals("newkeep")
                        && read(instance.resolve("mods/new.jar")).equals("new")
                        && read(instance.resolve("config/a.toml")).equals("config2"),
                "原地升级应用修改与新增文件");
        check(!Files.exists(instance.resolve("mods/old.jar")), "原地升级移除旧安装记录中的文件");
        check(read(instance.resolve("saves/w/level.dat")).equals("save"),
                "原地升级不会覆盖玩家存档");
        InstallRecord after = InstallRecord.read(game.toFile(), "demo-pack");
        check(after != null && "1.1".equals(after.packVersion)
                        && after.files.size() >= 3,
                "原地升级更新安装记录版本与文件清单");

        InstanceSnapshot.restore(instance.toFile(), "demo-pack", upgraded.snapshotId);
        check(read(instance.resolve("mods/keep.jar")).equals("oldkeep")
                        && read(instance.resolve("mods/old.jar")).equals("old")
                        && read(instance.resolve("config/a.toml")).equals("config1")
                        && !Files.exists(instance.resolve("mods/new.jar")),
                "升级快照回滚恢复升级前文件");
        check(read(instance.resolve("saves/w/level.dat")).equals("save"),
                "升级回滚仍不触碰存档");
    }

    private static final Modpack.Listener QUIET = new Modpack.Listener() {
        @Override public void onLog(String line) { }
        @Override public void onStatus(String status) { }
        @Override public void onProgress(long done, long total) { }
    };

    private static boolean hasZipEntry(File file, String name) throws Exception {
        if (!file.isFile()) return false;
        try (ZipFile zip = new ZipFile(file)) {
            return zip.getEntry(name) != null;
        }
    }

    private static String readZipText(ZipFile zip, String name) throws Exception {
        ZipEntry entry = zip.getEntry(name);
        if (entry == null) return null;
        java.io.InputStream in = zip.getInputStream(entry);
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void zipText(ZipOutputStream zip, String name, String text) throws Exception {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(text.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static void write(Path path, String text) throws Exception {
        Files.createDirectories(path.getParent());
        Files.write(path, text.getBytes(StandardCharsets.UTF_8));
    }

    private static String read(Path path) throws Exception {
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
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

    private static void deleteTree(Path root) {
        try {
            Files.walk(root)
                    .sorted(java.util.Comparator.reverseOrder())
                    .forEach(p -> {
                        try {
                            Files.deleteIfExists(p);
                        } catch (Exception ignored) {
                            // 忽略
                        }
                    });
        } catch (Exception ignored) {
            // 忽略
        }
    }
}
