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
