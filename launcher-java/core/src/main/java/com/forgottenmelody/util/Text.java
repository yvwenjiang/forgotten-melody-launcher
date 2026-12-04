/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.util;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * 文本读写与编码兜底。
 *
 * <p>「个别机器乱码」通常来自两处：
 *
 * <ul>
 *   <li>老配置文件/日志是用系统默认编码（简体中文 Windows 为 GBK）写的，
 *       而我们按 UTF-8 读；</li>
 *   <li>游戏输出流用的是系统代码页，但启动器按 UTF-8 解码（或相反）。</li>
 * </ul>
 *
 * <p>这里统一采用「先严格按 UTF-8 解码，失败再按本地编码」的策略：
 * 合法的 UTF-8 不会被误判，GBK 文本也能正常显示。写入一律用 UTF-8，
 * 并在文件头写入 BOM 之外不添加任何标记，保持与原版启动器兼容。
 */
public final class Text {

    private static final Charset GBK = Charset.forName("GBK");
    private static final byte[] UTF8_BOM = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};

    private Text() {
    }

    /** 读取文本文件：自动处理 BOM 与 UTF-8 / GBK。 */
    public static String read(File file) throws IOException {
        return decode(readBytes(file));
    }

    /** 读取文本；文件不存在时返回 null。 */
    public static String readOrNull(File file) {
        if (file == null || !file.isFile()) {
            return null;
        }
        try {
            return read(file);
        } catch (IOException e) {
            return null;
        }
    }

    /** 以 UTF-8 写入文本（父目录不存在时创建）。 */
    public static void write(File file, String text) throws IOException {
        File dir = file.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("无法创建目录：" + dir);
        }
        // 先写临时文件再改名：写配置/账号/安装记录时断电或崩溃，
        // 也不会留下半截 JSON 把下一次启动弄坏。
        File tmp = new File(file.getAbsolutePath() + ".tmp");
        OutputStream out = new FileOutputStream(tmp);
        try {
            out.write((text == null ? "" : text).getBytes(StandardCharsets.UTF_8));
            out.flush();
        } finally {
            out.close();
        }
        try {
            java.nio.file.Files.move(tmp.toPath(), file.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception atomicFailed) {
            if (!tmp.renameTo(file)) {
                java.nio.file.Files.copy(tmp.toPath(), file.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                tmp.delete();
            }
        }
    }

    public static byte[] readBytes(File file) throws IOException {
        InputStream in = new FileInputStream(file);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream(
                    (int) Math.min(Integer.MAX_VALUE, Math.max(32, file.length())));
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } finally {
            in.close();
        }
    }

    /** 解码字节：BOM → UTF-8 → GBK → 替换字符。 */
    public static String decode(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return "";
        }
        int offset = 0;
        if (bytes.length >= 3 && bytes[0] == UTF8_BOM[0] && bytes[1] == UTF8_BOM[1]
                && bytes[2] == UTF8_BOM[2]) {
            offset = 3;
        }
        String utf8 = strictDecode(bytes, offset, bytes.length - offset, StandardCharsets.UTF_8);
        if (utf8 != null) {
            return utf8;
        }
        String gbk = strictDecode(bytes, offset, bytes.length - offset, GBK);
        if (gbk != null) {
            return gbk;
        }
        return new String(bytes, offset, bytes.length - offset, StandardCharsets.UTF_8);
    }

    /**
     * 解码一行游戏输出：UTF-8 → 本地编码 → GBK。
     *
     * <p>Minecraft 在 Windows 上通常按系统代码页（CP936/GBK）输出，但部分整合包、
     * 启动参数（{@code -Dfile.encoding=UTF-8}）或 Linux 环境是 UTF-8；
     * 逐行尝试可以同时兼容两种来源，避免日志整段乱码。
     */
    public static String decodeLine(byte[] bytes, int offset, int length) {
        if (bytes == null || length <= 0) {
            return "";
        }
        String utf8 = strictDecode(bytes, offset, length, StandardCharsets.UTF_8);
        if (utf8 != null) {
            return utf8;
        }
        Charset local = localCharset();
        if (!StandardCharsets.UTF_8.equals(local) && !GBK.equals(local)) {
            String decoded = strictDecode(bytes, offset, length, local);
            if (decoded != null) {
                return decoded;
            }
        }
        String gbk = strictDecode(bytes, offset, length, GBK);
        if (gbk != null) {
            return gbk;
        }
        return new String(bytes, offset, length, local);
    }

    /** 行回调。 */
    public interface LineSink {
        void line(String text);
    }

    /**
     * 按行读取进程输出并逐行解码（UTF-8 / GBK 自适应）。
     *
     * <p>安装器（Forge/NeoForge/OptiFine）在 Windows 上按系统代码页输出，
     * 在 Linux 上按 UTF-8 输出；逐行尝试可以避免日志整段乱码。
     */
    public static void pumpLines(InputStream in, LineSink sink) throws IOException {
        java.io.ByteArrayOutputStream line = new java.io.ByteArrayOutputStream();
        int b;
        while ((b = in.read()) >= 0) {
            if (b == '\n') {
                byte[] bytes = line.toByteArray();
                line.reset();
                sink.line(decodeLine(bytes, 0, bytes.length));
            } else if (b != '\r') {
                line.write(b);
            }
        }
        if (line.size() > 0) {
            byte[] bytes = line.toByteArray();
            sink.line(decodeLine(bytes, 0, bytes.length));
        }
    }

    /** 本地控制台/系统编码（Windows 中文为 GBK，其余多为 UTF-8）。 */
    public static Charset localCharset() {
        String[] keys = {"sun.stdout.encoding", "native.encoding", "sun.jnu.encoding"};
        for (String key : keys) {
            String value = System.getProperty(key);
            if (value != null && !value.trim().isEmpty()) {
                try {
                    return Charset.forName(value.trim());
                } catch (Exception ignored) {
                    // 继续尝试下一个。
                }
            }
        }
        if (System.getProperty("os.name", "").toLowerCase().contains("win")) {
            return GBK;
        }
        return Charset.defaultCharset();
    }

    private static String strictDecode(byte[] bytes, int offset, int length, Charset charset) {
        try {
            CharsetDecoder decoder = charset.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT);
            return decoder.decode(ByteBuffer.wrap(bytes, offset, length)).toString();
        } catch (CharacterCodingException e) {
            return null;
        } catch (Exception e) {
            return null;
        }
    }
}
