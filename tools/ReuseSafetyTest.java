/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 */
package com.forgottenmelody.mc;

import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.api.Facade;
import com.forgottenmelody.util.Digest;
import com.forgottenmelody.util.Json;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** 只在 build 下面写入，存档保护与整合包 CAS 的离线集成测试。 */
public final class ReuseSafetyTest {
    private static int assertions;

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory(Files.createDirectories(java.nio.file.Paths.get("build")),
                "reuse-safety-").toRealPath();
        System.setProperty("user.home", root.toString());
        System.setProperty("melody.home", root.resolve("data").toString());
        System.setProperty("mclauncher.selftest.offline", "true");
        try {
            archive(root.resolve("game"));
            if (System.getProperty("os.name", "").startsWith("Windows")) {
                archiveWindowsJunction(root.resolve("junction"));
            }
            repair(root.resolve("repair"));
            cache(root.resolve("packs"));
            System.out.println("存档与复用回归通过 " + assertions + " 项");
        } finally {
            // Files.walk 默认不跟随符号链接；root 只可能是上面创建的测试目录。
            try (java.util.stream.Stream<Path> paths = Files.walk(root)) {
                for (Path path : (Iterable<Path>) paths.sorted(java.util.Comparator.reverseOrder())::iterator) {
                    Files.delete(path);
                }
            }
        }
    }

    private static void archive(Path game) throws Exception {
        Path base = version(game, "base", "{}");
        Path clone = version(game, "base-2", "{\"inheritsFrom\":\"base\"}");
        Path local = clone.resolve("saves/Local/level.dat");
        Path shared = game.resolve("saves/Shared/level.dat");
        write(local, "local save");
        write(shared, "shared save");
        rejects(() -> VersionArchive.remove(game.toFile(), "base"));
        rejects(() -> VersionArchive.remove(game.toFile(), ".."));
        check(Files.isDirectory(base), "基础版本保留");
        check(VersionArchive.remove(game.toFile(), "missing") == null, "不存在的版本不归档");
        ConfigStore config = new ConfigStore();
        config.setGameDir(game.toString());
        config.setVersion("base-2");
        config.save();
        Path slot = Facade.get().install.archiveVersion("base-2").toPath();
        check(!Files.exists(clone), "版本从活动目录移除");
        check(read(slot.resolve("base-2/saves/Local/level.dat")).equals("local save"), "本地存档归档原样保留");
        check(read(shared).equals("shared save"), "根目录存档未变化");
        Files.move(slot.resolve("base-2"), clone);
        check(read(local).equals("local save"), "从归档恢复版本");
        Path world = VersionArchive.removeWorld(clone.toFile(), "Local").toPath();
        check(!Files.exists(local) && read(world.resolve("Local/level.dat")).equals("local save"), "直接操作存档也是归档");
        Files.move(world.resolve("Local"), local.getParent());
        check(read(local).equals("local save"), "从归档恢复世界");

        Path linked = version(game, "linked", "{}");
        if (link(linked.resolve("saves"), shared.getParent().getParent())) {
            rejects(() -> VersionArchive.removeWorld(linked.toFile(), "Shared"));
            Path archived = VersionArchive.remove(game.toFile(), "linked").toPath();
            check(Files.isSymbolicLink(archived.resolve("linked/saves")), "只移动链接自身");
            check(read(shared).equals("shared save"), "共享存档未被遍历");
            Path outside = version(game.resolve("outside"), "foreign", "{}");
            link(game.resolve("versions/foreign"), outside);
            rejects(() -> VersionArchive.remove(game.toFile(), "foreign"));
            check(Files.exists(outside.resolve("foreign.json")), "外部版本未移动");
            Files.delete(game.resolve("versions/foreign"));
        }
        Path invalid = version(game, "invalid", "not json");
        rejects(() -> VersionArchive.remove(game.toFile(), "base-2"));
        check(Files.exists(invalid) && read(local).equals("local save"), "不能确认继承关系时保留文件");
        Path blocked = game.resolve("blocked");
        Path kept = version(blocked, "keep", "{}");
        write(blocked.resolve(VersionArchive.DIRECTORY), "not a directory");
        rejects(() -> VersionArchive.remove(blocked.toFile(), "keep"));
        check(Files.exists(kept.resolve("keep.json")), "归档失败保留版本");
    }

    /** 在 Windows 上必须实测启动器使用的 NTFS 联接，不用符号链接代替。 */
    private static void archiveWindowsJunction(Path root) throws Exception {
        Path game = root.resolve("game");
        Path instance = version(game, "linked", "{}");
        Path shared = root.resolve("external/saves");
        Path data = shared.resolve("Shared/level.dat");
        byte[] original = {0, 1, 42, (byte) 255};
        Files.createDirectories(data.getParent());
        Files.write(data, original);
        Path junction = instance.resolve("saves");
        Path slot = null;
        try {
            Process mklink = new ProcessBuilder("cmd.exe", "/d", "/c", "mklink", "/J",
                    junction.toString(), shared.toString()).inheritIO().start();
            if (!mklink.waitFor(15, java.util.concurrent.TimeUnit.SECONDS)) {
                mklink.destroyForcibly();
                throw new IOException("创建 NTFS 测试联接超时");
            }
            check(mklink.exitValue() == 0 && Files.isSameFile(junction, shared), "创建真实 NTFS 共享存档联接");
            rejects(() -> VersionArchive.removeWorld(instance.toFile(), "Shared"));
            check(AutoRepair.repairTarget(instance.toFile(), "saves/Shared/level.dat") == null,
                    "修复拒绝 Windows 联接下的存档");
            slot = VersionArchive.remove(game.toFile(), "linked").toPath();
            Path archivedJunction = slot.resolve("linked/saves");
            check(!Files.exists(instance) && Files.isSameFile(archivedJunction, shared),
                    "归档移动实例目录，不移动 NTFS 联接的目标");
            check(Arrays.equals(original, Files.readAllBytes(data)), "NTFS 联接目标的存档字节不变");
        } finally {
            // NTFS 联接并不一定被 Java 识别为符号链接，清理前只移除联接本身。
            if (slot != null) Files.deleteIfExists(slot.resolve("linked/saves"));
            Files.deleteIfExists(junction);
        }
    }

    private static void repair(Path root) throws IOException {
        Path inside = root.resolve("directory/World/level.dat");
        Path broken = root.resolve("broken.jar");
        write(inside, "player save");
        write(broken, "damaged file");
        VersionIntegrity.Report report = new VersionIntegrity.Report("fixture", true);
        report.repairable.add(root.resolve("directory").toFile());
        report.repairable.add(broken.toFile());
        if (link(root.resolve("redirect"), root.resolve("directory"))) {
            report.repairable.add(root.resolve("redirect/World/level.dat").toFile());
        }
        check(VersionIntegrity.deleteBroken(report, null) == 1 && !Files.exists(broken),
                "修复只删除预期的损坏普通文件");
        check(read(inside).equals("player save"), "修复保留目录和重定向下的存档");
        check(AutoRepair.repairTarget(root.toFile(), "saves/World/level.dat") == null
                        && AutoRepair.repairTarget(root.toFile(), ".melody-removed-worlds/World/level.dat") == null,
                "旧安装记录不能把存档或归档作为修复目标");
        check(AutoRepair.repairTarget(root.toFile(), "../external.jar") == null
                        && AutoRepair.repairTarget(root.toFile(), "directory") == null,
                "自动修复拒绝越界与目录目标");
        if (Files.isSymbolicLink(root.resolve("redirect"))) {
            check(AutoRepair.repairTarget(root.toFile(), "redirect/World/level.dat") == null,
                    "自动修复拒绝重定向目标");
        }
        check(AutoRepair.repairTarget(root.toFile(), "mods/missing.jar") != null,
                "自动修复继续接受普通模组文件");
    }

    private static boolean link(Path path, Path target) throws IOException {
        try {
            Files.createSymbolicLink(path, target);
            return true;
        } catch (UnsupportedOperationException | java.nio.file.FileSystemException e) {
            if (!System.getProperty("os.name").startsWith("Windows")) throw e;
            System.out.println("跳过符号链接：当前 Windows 环境未授权创建链接");
            return false;
        }
    }

    private static void cache(Path folder) throws Exception {
        Files.createDirectories(folder);
        byte[] payload = "test resource archive".getBytes(StandardCharsets.UTF_8);
        Path fixture = folder.resolve("payload");
        Files.write(fixture, payload);
        String hash = Digest.sha512(fixture.toFile());
        AtomicInteger transfers = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/pack.zip", exchange -> {
            if ("HEAD".equals(exchange.getRequestMethod())) {
                exchange.getResponseHeaders().set("Content-Length", Integer.toString(payload.length));
                exchange.sendResponseHeaders(200, -1);
            } else {
                transfers.incrementAndGet();
                exchange.sendResponseHeaders(200, payload.length);
                exchange.getResponseBody().write(payload);
            }
            exchange.close();
        });
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/pack.zip";
            List<Object> files = Arrays.<Object>asList(
                    item("resourcepacks/example.zip", url, fixture, hash),
                    item("saves/World/level.dat", url, fixture, hash));
            Path pack = folder.resolve("test.mrpack");
            try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(pack))) {
                zip(out, "modrinth.index.json", Json.stringify(map("name", "CAStest", "versionId", "v1",
                        "dependencies", Collections.singletonMap("minecraft", "1.20.1"), "files", files)));
                zip(out, "overrides/SiLvEr.txt", "still installed");
                zip(out, "overrides/SAVES/World/level.dat", "not a player save");
            }
            Path game = folder.resolve("game");
            Modpack.Result first = install(pack, game);
            int requests = transfers.get();
            check(requests > 0, "首次安装确实下载");
            check(!Files.exists(first.instanceDir.toPath().resolve("saves"))
                    && !Files.exists(first.instanceDir.toPath().resolve("SAVES")), "下载清单和解包都不写存档目录");
            check(Files.exists(first.instanceDir.toPath().resolve("SiLvEr.txt")), "普通覆盖文件仍解包");
            Modpack.Result second = install(pack, game);
            check(!first.packId.equals(second.packId), "重复安装分配新实例");
            check(transfers.get() == requests, "重复安装未再次发起文件下载");
            Path a = first.instanceDir.toPath().resolve("resourcepacks/example.zip");
            Path b = second.instanceDir.toPath().resolve("resourcepacks/example.zip");
            check(!Files.isSameFile(a, b), "实例副本不是硬链接");
            write(a, "changed by player");
            check(Arrays.equals(Files.readAllBytes(b), payload), "改动一个实例不影响另一个");
            Path object = Paths.root().toPath().resolve("cas/v1/objects/sha512/" + hash.substring(0, 2))
                    .resolve(ContentStore.key(hash, payload.length));
            Files.write(object, new byte[payload.length]);
            Modpack.Result third = install(pack, game);
            check(transfers.get() > requests && Arrays.equals(payload, Files.readAllBytes(
                    third.instanceDir.toPath().resolve("resourcepacks/example.zip"))), "同大小损坏对象回退网络下载");
            Path oldWorld = first.instanceDir.toPath().resolve("saves/Player/level.dat");
            write(oldWorld, "keep my world");
            ConfigStore config = new ConfigStore();
            config.setInstanceDir(first.packId, first.instanceDir.getAbsolutePath());
            config.save();
            Path archived = VersionArchive.remove(game.toFile(), first.packId).toPath();
            Modpack.Result fourth = install(pack, game);
            check(!fourth.packId.equals(first.packId) && !Files.isSameFile(first.instanceDir.toPath(), fourth.instanceDir.toPath()),
                    "归档后同名重装不续用旧实例");
            check(read(oldWorld).equals("keep my world") && Files.exists(archived.resolve(first.packId)),
                    "旧实例存档和恢复目录保持不变");
            check(new ConfigStore().getInstanceDir(first.packId).equals(first.instanceDir.getAbsolutePath()),
                    "外置实例映射保留供恢复");
            Path plain = folder.resolve("plain-saves.zip");
            try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(plain))) {
                zip(out, "saves/Player/level.dat", "must not overwrite");
                zip(out, "mods/example.jar", "ordinary pack file");
            }
            Modpack.Result plainFirst = Modpack.install(plain.toFile(), game.toFile(), "", 1,
                    DownloadSources.OFFICIAL, null, "1.20.1", null, null);
            Path plainWorld = plainFirst.instanceDir.toPath().resolve("saves/Player/level.dat");
            check(!Files.exists(plainWorld), "纯 ZIP 不导入顶层 saves");
            write(plainWorld, "original bytes");
            Files.delete(plainFirst.instanceDir.toPath().resolve("mods/example.jar"));
            Modpack.Result plainResume = Modpack.install(plain.toFile(), game.toFile(), "", 1,
                    DownloadSources.OFFICIAL, null, "1.20.1", null, null);
            check(plainFirst.packId.equals(plainResume.packId) && read(plainWorld).equals("original bytes"),
                    "纯 ZIP 续装保留已有存档");
            Path target = folder.resolve("not-committed");
            check(!FileOps.copyVerified(fixture, target, p -> false) && !Files.exists(target), "校验失败不发布文件");
            try (java.util.stream.Stream<Path> children = Files.list(folder)) {
                check(children.noneMatch(p -> p.toString().endsWith(".part")), "校验失败不残留暂存文件");
            }
        } finally {
            server.stop(0);
        }
    }

    private static Modpack.Result install(Path pack, Path game) throws Exception {
        return Modpack.install(pack.toFile(), game.toFile(), "", 1, DownloadSources.OFFICIAL, null, null);
    }

    private static Map<String, Object> item(String path, String url, Path file, String sha512) throws IOException {
        return map("path", path, "downloads", Collections.singletonList(url), "fileSize", Files.size(file),
                "hashes", map("sha1", Digest.sha1(file.toFile()), "sha512", sha512));
    }

    private static Map<String, Object> map(Object... pairs) {
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) result.put((String) pairs[i], pairs[i + 1]);
        return result;
    }

    private static void zip(ZipOutputStream zip, String path, String text) throws IOException {
        zip.putNextEntry(new ZipEntry(path));
        zip.write(text.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static Path version(Path game, String id, String json) throws IOException {
        Path dir = game.resolve("versions").resolve(id);
        write(dir.resolve(id + ".json"), json);
        return dir;
    }

    private static void write(Path path, String text) throws IOException {
        Files.createDirectories(path.getParent());
        Files.write(path, text.getBytes(StandardCharsets.UTF_8));
    }

    private static String read(Path path) throws IOException {
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
    }

    private interface Operation { void run() throws IOException; }

    private static void rejects(Operation operation) throws IOException {
        try {
            operation.run();
        } catch (IOException expected) {
            assertions++;
            return;
        }
        throw new AssertionError("预期拒绝操作");
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
        assertions++;
        System.out.println("OK " + label);
    }
}
