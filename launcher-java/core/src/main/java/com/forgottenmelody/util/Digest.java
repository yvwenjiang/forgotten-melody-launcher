/*
 * 忘却的旋律启动器重制版 — Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
 * 全文见项目根目录 LICENSE；第三方组件与原版素材的版权说明见 NOTICE。
 *
 * 本程序不含任何担保，甚至不含适销性或特定用途适用性的默示担保。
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
        if (expected == null || expected.isEmpty()) {
            return true;
        }
        String actual = sha1(file);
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
