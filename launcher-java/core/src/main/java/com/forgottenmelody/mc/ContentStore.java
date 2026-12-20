/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 */
package com.forgottenmelody.mc;

import com.forgottenmelody.util.Digest;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Locale;

/** M1 下载缓存：只保存清单可验证的普通文件，不跟踪实例引用，也不执行 GC。 */
final class ContentStore {
    private ContentStore() { }

    static String key(String sha512, long size) {
        return size > 0 && sha512 != null && sha512.matches("[0-9a-fA-F]{128}")
                ? sha512.toLowerCase(Locale.ROOT) + "-" + size : null;
    }

    static Path target(File instance, File dest) throws IOException {
        Path root = instance.toPath().toAbsolutePath().normalize();
        Path file = dest.toPath().toAbsolutePath().normalize();
        if (!file.startsWith(root)) return null;
        Path relative = root.relativize(file);
        if (relative.getNameCount() < 2) return null;
        String folder = relative.getName(0).toString();
        if (!"mods".equals(folder) && !"resourcepacks".equals(folder) && !"shaderpacks".equals(folder)) {
            return null;
        }
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        if ("mods".equals(folder) ? !name.endsWith(".jar") : !name.endsWith(".zip")) return null;
        // 对已存在的祖先拒绝联接或符号链接；不从它们读取，也不向它们写入。
        Path existing = file.getParent();
        while (Files.notExists(existing, LinkOption.NOFOLLOW_LINKS)) existing = existing.getParent();
        if (!Files.isDirectory(existing, LinkOption.NOFOLLOW_LINKS) || !existing.equals(existing.toRealPath())
                || Files.isSymbolicLink(file)) return null;
        return file;
    }

    static boolean restore(File instance, BulkDownload.Item item, String sha512) {
        try {
            String key = key(sha512, item.size);
            if (key == null) return false;
            Path dest = target(instance, item.dest);
            if (dest == null || !Files.notExists(dest, LinkOption.NOFOLLOW_LINKS)) return false;
            Path object = object(key);
            return matches(object, key, item.size, item.sha1)
                    && FileOps.copyVerified(object, dest, tmp -> matches(tmp, key, item.size, item.sha1));
        } catch (IOException | SecurityException e) {
            return false;
        }
    }

    static void remember(File instance, BulkDownload.Item item, String sha512) {
        try {
            String key = key(sha512, item.size);
            if (key == null) return;
            Path file = target(instance, item.dest);
            if (file == null || !matches(file, key, item.size, item.sha1)) return;
            Path object = object(key);
            if (Files.notExists(object, LinkOption.NOFOLLOW_LINKS)) {
                FileOps.copyVerified(file, object, tmp -> matches(tmp, key, item.size, item.sha1));
            }
        } catch (IOException | SecurityException ignored) {
            // 缓存不可写不能让已完成的安装失败。
        }
    }

    private static Path object(String key) throws IOException {
        Path dir = Paths.root().toPath().toRealPath();
        for (String segment : new String[]{"cas", "v1", "objects", "sha512", key.substring(0, 2)}) {
            dir = dir.resolve(segment);
            try { Files.createDirectory(dir); } catch (java.nio.file.FileAlreadyExistsException ignored) { }
            if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS) || !dir.equals(dir.toRealPath())) {
                throw new IOException("缓存目录含重定向");
            }
        }
        return dir.resolve(key);
    }

    private static boolean matches(Path file, String key, long size, String sha1) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) != size) return false;
        File source = file.toFile();
        return key.substring(0, 128).equals(Digest.sha512(source)) && Digest.sha1Matches(source, sha1);
    }
}
