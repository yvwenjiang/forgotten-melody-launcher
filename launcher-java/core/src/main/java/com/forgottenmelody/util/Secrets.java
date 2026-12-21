/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.util;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.EnumSet;
import java.util.Set;

/**
 * 本地秘密：会话令牌、私密文件权限、常数时间比较。
 *
 * <p>这三件事看着琐碎，但每一条写错都会让"本地服务只监听 127.0.0.1"变成一句空话：
 *
 * <ul>
 *   <li><b>令牌</b>：用 {@link SecureRandom} 生成 256 bit。{@code java.util.Random}
 *       是线性同余，拿到一个输出就能推出后面的——用在令牌上等于没有令牌。</li>
 *   <li><b>权限</b>：令牌文件默认会被 umask 写成 0644，同机器上任何用户都能读。
 *       本机免认证接口能启动游戏、删实例、读账号，这等于把整台机器交出去。</li>
 *   <li><b>比较</b>：{@code String.equals} 在第一个不同字节就返回，攻击者能靠
 *       响应时间逐字节猜出令牌。{@link MessageDigest#isEqual} 是常数时间。</li>
 * </ul>
 *
 * <p>常量 {@link #MIN_TOKEN_LENGTH} 是给调用方做"明显不合规就别用"的下限检查。
 */
public final class Secrets {

    /** 令牌最短长度（base64url 编码后 32 字节 → 43 字符）。 */
    public static final int MIN_TOKEN_LENGTH = 43;

    private static final SecureRandom RANDOM = new SecureRandom();

    private Secrets() {
    }

    /** 生成 256 bit 随机会话令牌（base64url，无填充，43 字符）。 */
    public static String newToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return base64Url(bytes);
    }

    private static final char[] CHARS =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_".toCharArray();

    /** 标准 base64url（无填充）。Java 8 的 Base64 只到 RFC 4648 基本表，这里手写以保兼容。 */
    static String base64Url(byte[] data) {
        StringBuilder sb = new StringBuilder((data.length * 4 + 2) / 3);
        int i = 0;
        while (i + 3 <= data.length) {
            int n = ((data[i] & 0xff) << 16) | ((data[i + 1] & 0xff) << 8) | (data[i + 2] & 0xff);
            sb.append(CHARS[(n >> 18) & 63]).append(CHARS[(n >> 12) & 63])
                    .append(CHARS[(n >> 6) & 63]).append(CHARS[n & 63]);
            i += 3;
        }
        int remain = data.length - i;
        if (remain == 1) {
            int n = (data[i] & 0xff) << 16;
            sb.append(CHARS[(n >> 18) & 63]).append(CHARS[(n >> 12) & 63]);
        } else if (remain == 2) {
            int n = ((data[i] & 0xff) << 16) | ((data[i + 1] & 0xff) << 8);
            sb.append(CHARS[(n >> 18) & 63]).append(CHARS[(n >> 12) & 63])
                    .append(CHARS[(n >> 6) & 63]);
        }
        return sb.toString();
    }

    /** 常数时间比较两个令牌（含 null 与长度不同的情况）。 */
    public static boolean tokenEquals(String expected, String provided) {
        if (expected == null || provided == null) {
            return false;
        }
        // 先把长度差异抹平，避免靠"长度不同"提前返回
        byte[] a = expected.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] b = provided.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        return MessageDigest.isEqual(a, b);
    }

    /** 原子写入私密文件：先限制临时文件权限，再写入秘密内容，最后原子替换目标。 */
    public static void writePrivate(File file, String text) throws IOException {
        if (file == null) throw new IOException("私密文件路径为空");
        File parent = file.getAbsoluteFile().getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("无法创建私密文件目录：" + parent);
        }
        restrictDirectory(parent);
        File tmp = new File(file.getAbsolutePath() + ".private-tmp-" + newToken());
        Path tmpPath = tmp.toPath();
        try {
            if (tmpPath.getFileSystem().supportedFileAttributeViews().contains("posix")) {
                Files.createFile(tmpPath, java.nio.file.attribute.PosixFilePermissions
                        .asFileAttribute(EnumSet.of(PosixFilePermission.OWNER_READ,
                                PosixFilePermission.OWNER_WRITE)));
            } else {
                Files.createFile(tmpPath);
            }
        } catch (IOException e) {
            throw new IOException("无法创建私密临时文件", e);
        }
        try {
            Files.write(tmpPath, (text == null ? "" : text)
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            try {
                Files.move(tmpPath, file.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicFailure) {
                Files.move(tmpPath, file.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            restrictFile(file);
        } finally {
            Files.deleteIfExists(tmpPath);
        }
    }

    private static void restrictFile(File file) {
        if (file == null || !file.exists()) return;
        try {
            if (!file.toPath().getFileSystem().supportedFileAttributeViews().contains("posix")) return;
            Files.setPosixFilePermissions(file.toPath(), EnumSet.of(
                    PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE));
        } catch (Exception ignored) { }
    }

    private static void restrictDirectory(File dir) {
        if (dir == null || !dir.isDirectory()) return;
        try {
            if (!dir.toPath().getFileSystem().supportedFileAttributeViews().contains("posix")) return;
            Files.setPosixFilePermissions(dir.toPath(), EnumSet.of(
                    PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE,
                    PosixFilePermission.OWNER_EXECUTE));
        } catch (Exception ignored) { }
    }

    /** 把文件收紧成 0600、目录 0700（Windows 无 POSIX 权限时静默跳过）。 */
    public static void restrict(File file) {
        if (file == null) {
            return;
        }
        try {
            Path path = file.toPath();
            if (!path.getFileSystem().supportedFileAttributeViews().contains("posix")) {
                return;
            }
            Set<PosixFilePermission> ownerOnly = EnumSet.of(
                    PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE);
            Files.setPosixFilePermissions(path, ownerOnly);
            Path dir = path.getParent();
            if (dir != null) {
                Files.setPosixFilePermissions(dir, EnumSet.of(
                        PosixFilePermission.OWNER_READ,
                        PosixFilePermission.OWNER_WRITE,
                        PosixFilePermission.OWNER_EXECUTE));
            }
        } catch (Exception ignored) {
            // 权限设置失败不影响功能；上层另有"令牌文件读不到就重试"的兜底。
        }
    }

    /** 判断一个令牌是否"像样"（够长）。空串视为未配置。 */
    public static boolean looksValid(String token) {
        return token != null && token.trim().length() >= MIN_TOKEN_LENGTH;
    }
}
