/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.util;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;

/** 轻量校验工具（模组/整合包安装后校验完整性）。 */
public final class Digest {

    private Digest() {
    }

    /** 计算文件 SHA-1；失败返回 null。 */
    public static String sha1(File file) {
        return hash(file, "SHA-1");
    }

    /** 计算文件 SHA-256；用于通用下载清单和发行校验。 */
    public static String sha256(File file) {
        return hash(file, "SHA-256");
    }

    /** Modrinth 清单的 SHA-512，复用同一文件摘要实现。 */
    public static String sha512(File file) {
        return hash(file, "SHA-512");
    }

    /** 计算字符串的 SHA-1（翻译缓存 key 用，避免 hashCode 冲突）。 */
    public static String sha1Text(String text) {
        if (text == null) {
            return null;
        }
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-1");
            byte[] digest = md.digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16))
                        .append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            return null;
        }
    }

    public static boolean sha1Matches(File file, String expected) {
        if (expected == null || expected.isEmpty()) return true;
        String actual = sha1(file);
        return actual != null && actual.equalsIgnoreCase(expected);
    }

    public static boolean sha256Matches(File file, String expected) {
        if (expected == null || expected.isEmpty()) return true;
        String actual = sha256(file);
        return actual != null && actual.equalsIgnoreCase(expected);
    }

    private static String hash(File file, String algorithm) {
        if (file == null || !file.isFile()) {
            return null;
        }
        InputStream in = null;
        try {
            MessageDigest md = MessageDigest.getInstance(algorithm);
            in = new FileInputStream(file);
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) {
                md.update(buf, 0, n);
            }
            byte[] digest = md.digest();
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16))
                        .append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            return null;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) {
                    // 忽略。
                }
            }
        }
    }
}
