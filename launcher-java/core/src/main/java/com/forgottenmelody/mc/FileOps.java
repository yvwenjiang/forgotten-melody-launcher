/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.mc;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * 文件移动 / 复制的统一出口。
 *
 * <p>默认**一律复制**：硬链接在压缩包工具、备份软件、某些文件系统（FAT32/exFAT、
 * 网络盘、Docker 卷）上会出现「改一个实例，另一个实例也被改」的诡异问题，
 * 所以只在设置里的实验室开关打开时才使用硬链接（{@link #setHardlink(boolean)}）。
 *
 * <p>所有方法都**不覆盖**已存在的目标文件，失败返回 false / 0，由调用方决定怎么报错。
 */
public final class FileOps {

    /**
     * 实验室开关：允许使用链接（硬链接 / 目录联接）。
     *
     * <p>默认关闭 = **一律复制**：每个实例都有自己的文件，改一个不会影响另一个。
     */
    private static volatile boolean links;

    private FileOps() {
    }

    public static void setHardlink(boolean enabled) {
        links = enabled;
    }

    public static boolean isHardlink() {
        return links;
    }

    /** 是否允许使用链接（硬链接 / 目录联接）；false 表示一切复制。 */
    public static boolean isLinkAllowed() {
        return links;
    }

    /**
     * 把文件放到目标位置（目标已存在则跳过）。
     *
     * @return 是否写入成功
     */
    public static boolean place(File source, File target) {
        if (source == null || target == null || !source.isFile()) {
            return false;
        }
        if (target.isFile()) {
            return target.length() == source.length();
        }
        File parent = target.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            return false;
        }
        if (links) {
            try {
                java.nio.file.Files.createLink(target.toPath(), source.toPath());
                return true;
            } catch (Throwable ignored) {
                // 跨盘 / 不支持硬链接 -> 退回复制
            }
        }
        return copyFile(source, target);
    }

    interface FileCheck {
        boolean test(java.nio.file.Path path) throws IOException;
    }

    /** 同目录暂存并校验。没有原子移动时宁可不复用，不暴露半个文件。 */
    static boolean copyVerified(java.nio.file.Path source, java.nio.file.Path target,
                                FileCheck verify) throws IOException {
        java.nio.file.Files.createDirectories(target.getParent());
        java.nio.file.Path part = java.nio.file.Files.createTempFile(target.getParent(), ".melody-", ".part");
        try {
            java.nio.file.Files.copy(source, part, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.LinkOption.NOFOLLOW_LINKS);
            if (!verify.test(part)) return false;
            synchronized (FileOps.class) {
                if (!java.nio.file.Files.notExists(target, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return false;
                java.nio.file.Files.move(part, target, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            }
            return true;
        } finally {
            java.nio.file.Files.deleteIfExists(part);
        }
    }

    /** 复制单个文件（目标已存在则跳过）。 */
    public static boolean copyFile(File source, File target) {
        if (source == null || target == null || !source.isFile()) {
            return false;
        }
        if (target.isFile() && target.length() == source.length()) {
            return true;
        }
        File parent = target.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            return false;
        }
        InputStream in = null;
        OutputStream out = null;
        // 先写 .part 再改名：复制到一半崩溃/被杀，也不会留下「看起来正常但内容残缺」的模组
        File tmp = new File(target.getAbsolutePath() + ".part");
        try {
            in = new FileInputStream(source);
            out = new FileOutputStream(tmp);
            byte[] buffer = new byte[256 * 1024];
            int read;
            while ((read = in.read(buffer)) > 0) {
                out.write(buffer, 0, read);
            }
            out.flush();
        } catch (IOException e) {
            closeQuietly(in);
            closeQuietly(out);
            tmp.delete();
            return false;
        } finally {
            closeQuietly(in);
            closeQuietly(out);
        }
        try {
            java.nio.file.Files.move(tmp.toPath(), target.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (Exception e) {
            tmp.delete();
            return false;
        }
    }

    /**
     * 递归复制目录（已存在的同名文件跳过）。
     *
     * @return 复制的文件数
     */
    public static int copyTree(File from, File to) {
        if (from == null || !from.exists()) {
            return 0;
        }
        if (from.isFile()) {
            return place(from, to) ? 1 : 0;
        }
        File[] children = from.listFiles();
        if (children == null) {
            return 0;
        }
        int count = 0;
        for (File child : children) {
            count += copyTree(child, new File(to, child.getName()));
        }
        return count;
    }

    /**
     * 移动文件/目录（同一分区用 rename，跨分区退化为复制 + 删除）。
     *
     * @return 是否有内容被移动
     */
    public static boolean move(File from, File to) {
        if (from == null || to == null || !from.exists()) {
            return false;
        }
        if (to.exists()) {
            if (from.isFile()) {
                return false;
            }
            // 目录：合并
            File[] children = from.listFiles();
            if (children != null) {
                for (File child : children) {
                    move(child, new File(to, child.getName()));
                }
            }
            deleteEmpty(from);
            return true;
        }
        File parent = to.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            return false;
        }
        if (from.renameTo(to)) {
            return true;
        }
        if (from.isFile()) {
            boolean ok = copyFile(from, to);
            if (ok) {
                from.delete();
            }
            return ok;
        }
        int count = copyTree(from, to);
        if (count > 0) {
            deleteTree(from);
        }
        return count > 0;
    }

    /** 只删除空目录（非空时什么也不做）。 */
    public static void deleteEmpty(File dir) {
        if (dir == null || !dir.isDirectory()) {
            return;
        }
        File[] children = dir.listFiles();
        if (children == null || children.length == 0) {
            dir.delete();
        }
    }

    public static void deleteTree(File file) {
        if (file == null) {
            return;
        }
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteTree(child);
            }
        }
        file.delete();
    }

    private static void closeQuietly(java.io.Closeable closeable) {
        if (closeable != null) {
            try {
                closeable.close();
            } catch (IOException ignored) {
                // 忽略
            }
        }
    }
}
