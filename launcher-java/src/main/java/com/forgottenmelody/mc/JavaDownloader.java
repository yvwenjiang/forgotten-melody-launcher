package com.forgottenmelody.mc;

import com.forgottenmelody.download.HttpUtil;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 自动下载 Java 运行时（Adoptium Temurin JRE）。
 *
 * <p>用官方公开 API：{@code /v3/binary/latest/{feature}/ga/{os}/{arch}/jre/hotspot/normal/eclipse}
 * 会 302 到真正的 zip/tar.gz 包，无需任何 Key。下载后解压到
 * {@code ~/.forgotten-melody/jre/<主版本>/}，下次「自动检测」即可发现。
 *
 * <p>支持 Windows 的 zip 与 Linux/macOS 的 tar.gz；tar 只实现读取常规文件所需的最小子集。
 */
public final class JavaDownloader {

    public interface Listener {
        void onStatus(String text);

        void onProgress(long done, long total);

        void onLog(String line);
    }

    private JavaDownloader() {
    }

    /** 安装目录：~/.forgotten-melody/jre/<major>。 */
    public static File home(int major) {
        return new File(Paths.root(), "jre" + File.separator + major);
    }

    /** 是否已经下载过该主版本。 */
    public static File installed(int major) {
        File dir = home(major);
        File java = findJava(dir);
        return java == null ? null : java;
    }

    /**
     * 下载并解压指定主版本的 JRE。
     *
     * @return 可执行的 java 路径
     */
    public static File download(int major, Listener listener, HttpUtil.CancelCheck cancel)
            throws Exception {
        File existing = installed(major);
        if (existing != null) {
            log(listener, "已存在 Java " + major + "：" + existing.getAbsolutePath());
            return existing;
        }
        String os = osName();
        String arch = archName();
        String url = "https://api.adoptium.net/v3/binary/latest/" + major + "/ga/" + os + "/"
                + arch + "/jre/hotspot/normal/eclipse?project=jdk";
        log(listener, "开始下载 Java " + major + "（" + os + "/" + arch + "）");
        if (listener != null) {
            listener.onStatus("正在下载 Java " + major + "…");
        }
        File base = home(major);
        if (!base.isDirectory() && !base.mkdirs()) {
            throw new IOException("无法创建目录：" + base);
        }
        String suffix = "windows".equals(os) ? ".zip" : ".tar.gz";
        File archive = new File(base, "jre" + suffix);
        if (archive.isFile()) {
            archive.delete();
        }
        HttpUtil.downloadToFile(url, archive, new HttpUtil.ProgressCallback() {
            @Override
            public void onProgress(long downloaded, long total) {
                if (listener != null) {
                    listener.onProgress(downloaded, total);
                }
            }
        }, cancel);

        log(listener, "正在解压 Java…");
        if (listener != null) {
            listener.onStatus("正在解压 Java " + major + "…");
        }
        File extractDir = new File(base, "runtime");
        deleteTree(extractDir);
        if (!extractDir.isDirectory() && !extractDir.mkdirs()) {
            throw new IOException("无法创建目录：" + extractDir);
        }
        if (suffix.endsWith(".zip")) {
            unzip(archive, extractDir);
        } else {
            untarGz(archive, extractDir);
        }
        archive.delete();

        File java = findJava(extractDir);
        if (java == null) {
            throw new IOException("解压后没有找到 java 可执行文件");
        }
        if (!MinecraftLauncher.isWindows()) {
            java.setExecutable(true, false);
        }
        JavaRuntime.clearCache();
        log(listener, "Java " + major + " 就绪：" + java.getAbsolutePath());
        if (listener != null) {
            listener.onStatus("Java " + major + " 已安装：" + java.getAbsolutePath());
        }
        return java;
    }

    /** 在解压目录里找 bin/java(.exe)。 */
    public static File findJava(File dir) {
        if (dir == null || !dir.isDirectory()) {
            return null;
        }
        String name = MinecraftLauncher.isWindows() ? "java.exe" : "java";
        File direct = new File(new File(dir, "bin"), name);
        if (direct.isFile()) {
            return direct;
        }
        File[] children = dir.listFiles();
        if (children == null) {
            return null;
        }
        for (File child : children) {
            if (child.isDirectory()) {
                File found = findJava(child);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- 解压

    private static void unzip(File archive, File dest) throws IOException {
        ZipInputStream in = new ZipInputStream(new BufferedInputStream(new FileInputStream(archive)));
        try {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                File out = safeChild(dest, entry.getName());
                if (entry.isDirectory()) {
                    out.mkdirs();
                    continue;
                }
                File parent = out.getParentFile();
                if (parent != null) {
                    parent.mkdirs();
                }
                OutputStream os = new FileOutputStream(out);
                try {
                    copy(in, os);
                } finally {
                    os.close();
                }
            }
        } finally {
            in.close();
        }
    }

    /** 极简 tar.gz 解压（只处理常规文件与目录）。 */
    private static void untarGz(File archive, File dest) throws IOException {
        InputStream raw = new GZIPInputStream(new BufferedInputStream(new FileInputStream(archive)));
        try {
            byte[] header = new byte[512];
            while (readFully(raw, header) == 512) {
                boolean empty = true;
                for (byte b : header) {
                    if (b != 0) {
                        empty = false;
                        break;
                    }
                }
                if (empty) {
                    break;
                }
                String name = readName(header);
                long size = readOctal(header, 124, 12);
                char type = (char) (header[156] & 0xFF);
                // 处理 ustar 前缀
                String prefix = readName(header, 345, 155);
                if (!prefix.isEmpty()) {
                    name = prefix + "/" + name;
                }
                File out = safeChild(dest, name);
                if (type == '5' || name.endsWith("/")) {
                    out.mkdirs();
                } else if (type == '0' || type == 0 || type == '7') {
                    File parent = out.getParentFile();
                    if (parent != null) {
                        parent.mkdirs();
                    }
                    OutputStream os = new FileOutputStream(out);
                    try {
                        copyN(raw, os, size);
                    } finally {
                        os.close();
                    }
                } else {
                    skipN(raw, size);
                }
                long pad = (512 - (size % 512)) % 512;
                skipN(raw, pad);
            }
        } finally {
            raw.close();
        }
    }

    private static File safeChild(File dest, String name) throws IOException {
        File out = new File(dest, name);
        if (!out.getCanonicalPath().startsWith(dest.getCanonicalPath())) {
            throw new IOException("非法的压缩包路径：" + name);
        }
        return out;
    }

    private static String readName(byte[] header) {
        return readName(header, 0, 100);
    }

    private static String readName(byte[] header, int offset, int length) {
        int end = offset;
        while (end < offset + length && header[end] != 0) {
            end++;
        }
        return new String(header, offset, end - offset, java.nio.charset.StandardCharsets.UTF_8);
    }

    private static long readOctal(byte[] header, int offset, int length) {
        long value = 0;
        for (int i = offset; i < offset + length; i++) {
            int c = header[i] & 0xFF;
            if (c == 0 || c == ' ') {
                continue;
            }
            if (c < '0' || c > '7') {
                break;
            }
            value = value * 8 + (c - '0');
        }
        return value;
    }

    private static int readFully(InputStream in, byte[] buf) throws IOException {
        int off = 0;
        while (off < buf.length) {
            int n = in.read(buf, off, buf.length - off);
            if (n < 0) {
                break;
            }
            off += n;
        }
        return off;
    }

    private static void copyN(InputStream in, OutputStream out, long size) throws IOException {
        byte[] buf = new byte[65536];
        long remaining = size;
        while (remaining > 0) {
            int n = in.read(buf, 0, (int) Math.min(buf.length, remaining));
            if (n < 0) {
                break;
            }
            out.write(buf, 0, n);
            remaining -= n;
        }
    }

    private static void skipN(InputStream in, long size) throws IOException {
        long remaining = size;
        byte[] buf = new byte[8192];
        while (remaining > 0) {
            int n = in.read(buf, 0, (int) Math.min(buf.length, remaining));
            if (n < 0) {
                break;
            }
            remaining -= n;
        }
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
        }
    }

    private static void deleteTree(File file) {
        if (file == null || !file.exists()) {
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

    private static String osName() {
        String os = System.getProperty("os.name", "").toLowerCase();
        if (os.contains("win")) {
            return "windows";
        }
        if (os.contains("mac")) {
            return "mac";
        }
        return "linux";
    }

    private static String archName() {
        String arch = System.getProperty("os.arch", "").toLowerCase();
        if (arch.contains("aarch64") || arch.contains("arm64")) {
            return "aarch64";
        }
        return "x64";
    }

    private static void log(Listener listener, String line) {
        if (listener != null) {
            listener.onLog(line);
        }
    }
}
