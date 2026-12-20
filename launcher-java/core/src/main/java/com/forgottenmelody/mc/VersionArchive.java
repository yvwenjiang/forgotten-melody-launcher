/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件以 LGPL-3.0-or-later 发布，见 LICENSES/LGPL-3.0.txt。
 */
package com.forgottenmelody.mc;

import com.forgottenmelody.util.Json;
import com.forgottenmelody.util.Text;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.io.File;
import java.util.Map;

/** 从版本列表移除目录，但不遍历或删除任何玩家文件。 */
public final class VersionArchive {
    public static final String DIRECTORY = ".melody-removed-versions";
    public static final String WORLDS_DIRECTORY = ".melody-removed-worlds";

    private VersionArchive() { }

    /** 归档中的版本 ID 保留给恢复，不参与新建实例。 */
    static java.util.Set<String> archivedIds(File gameDir) throws IOException {
        java.util.Set<String> ids = new java.util.HashSet<String>();
        Path archive = gameDir.toPath().toAbsolutePath().normalize().resolve(DIRECTORY);
        if (Files.notExists(archive, LinkOption.NOFOLLOW_LINKS)) return ids;
        requireDirectory(archive);
        try (DirectoryStream<Path> slots = Files.newDirectoryStream(archive, "restore-*")) {
            for (Path slot : slots) {
                requireDirectory(slot);
                try (DirectoryStream<Path> versions = Files.newDirectoryStream(slot)) {
                    for (Path version : versions) {
                        ids.add(version.getFileName().toString().toLowerCase(java.util.Locale.ROOT));
                    }
                }
            }
        }
        return ids;
    }

    /** 返回归档容器（其内保留原版本目录名）；不存在时返回 null。 */
    public static synchronized File remove(File gameDir, String id) throws IOException {
        if (!validName(id)) {
            throw new IOException("无效版本 ID");
        }
        Path root = gameDir.toPath().toRealPath();
        Path versions = root.resolve("versions");
        if (Files.notExists(versions, LinkOption.NOFOLLOW_LINKS)) return null;
        requireDirectory(versions);
        Path source = versions.resolve(id);
        if (Files.notExists(source, LinkOption.NOFOLLOW_LINKS)) return null;
        requireDirectory(source);
        if (!Files.isRegularFile(source.resolve(id + ".json"), LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("没有可识别的版本 JSON，未移动目录：" + source);
        }
        try (DirectoryStream<Path> siblings = Files.newDirectoryStream(versions)) {
            for (Path sibling : siblings) {
                if (sibling.equals(source)) continue;
                if (Files.isSymbolicLink(sibling)) {
                    throw new IOException("版本目录包含链接，无法安全确认继承关系：" + sibling);
                }
                if (!Files.isDirectory(sibling, LinkOption.NOFOLLOW_LINKS)) continue;
                requireDirectory(sibling);
                String name = sibling.getFileName().toString();
                Path json = sibling.resolve(name + ".json");
                if (Files.notExists(json, LinkOption.NOFOLLOW_LINKS)) continue;
                if (!Files.isRegularFile(json, LinkOption.NOFOLLOW_LINKS)) {
                    throw new IOException("无法安全读取版本 JSON：" + name);
                }
                Map<String, Object> info;
                try {
                    info = Json.obj(Json.parse(Text.read(json.toFile())));
                } catch (RuntimeException e) {
                    throw new IOException("无法确认版本继承关系：" + name, e);
                }
                if (info == null) throw new IOException("无法确认版本继承关系：" + name);
                if (id.equalsIgnoreCase(Json.str(info.get("inheritsFrom")))) {
                    throw new IOException("版本仍被 " + name + " 继承，未移动任何文件");
                }
            }
        }
        return archive(root, source, DIRECTORY);
    }

    /** 只归档实例自己的存档；共享存档联接必须由玩家到实际目录管理。 */
    public static synchronized File removeWorld(File instance, String name) throws IOException {
        if (!validName(name)) throw new IOException("无效存档名称");
        Path root = instance.toPath().toAbsolutePath().normalize();
        requireDirectory(root);
        Path saves = root.resolve("saves");
        requireDirectory(saves);
        Path source = saves.resolve(name);
        requireDirectory(source);
        if (!Files.isRegularFile(source.resolve("level.dat"), LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("没有可识别的 level.dat，未移动存档");
        }
        return archive(root, source, WORLDS_DIRECTORY);
    }

    private static File archive(Path root, Path source, String directory) throws IOException {
        Path archive = root.resolve(directory);
        if (Files.notExists(archive, LinkOption.NOFOLLOW_LINKS)) Files.createDirectory(archive);
        requireDirectory(archive);
        Path slot = Files.createTempDirectory(archive, "restore-");
        try {
            requireDirectory(source);
            requireDirectory(slot);
            // 不复制、不递归、不降级为删除。跨盘或被占用时由调用者报告失败。
            Files.move(source, slot.resolve(source.getFileName()), StandardCopyOption.ATOMIC_MOVE);
            return slot.toFile();
        } catch (IOException e) {
            try { Files.delete(slot); } catch (IOException cleanup) { e.addSuppressed(cleanup); }
            throw e;
        }
    }

    private static boolean validName(String name) {
        return name != null && !name.isEmpty() && !name.endsWith(".") && !name.endsWith(" ")
                && !name.matches(".*[/\\\\:\\p{Cntrl}].*");
    }

    private static void requireDirectory(Path path) throws IOException {
        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) || !path.equals(path.toRealPath())) {
            throw new IOException("目录含链接或重定向，未移动文件：" + path);
        }
    }
}
