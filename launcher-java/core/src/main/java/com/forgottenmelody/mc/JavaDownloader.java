/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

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

    /** Adoptium 当前提供的主流 LTS / 常用主版本（下载面板按此顺序展示）。 */
    private static final int[] CATALOG = {8, 11, 16, 17, 21, 25};

    /** 正在下载的主版本，避免同一版本被并发下载两次写坏同一个包。 */
    private static final java.util.Set<Integer> ACTIVE = new java.util.HashSet<Integer>();

    private JavaDownloader() {
    }

    /** 可自动下载的 Java 主版本列表。 */
    public static int[] catalog() {
        return CATALOG.clone();
    }

    /** 删除自动下载的 Java（先关掉占用它的进程）。 */
    public static boolean remove(int major) {
        File dir = home(major);
        deleteTree(dir);
        boolean ok = !dir.exists();
        JavaRuntime.clearCache();
        return ok;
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
        synchronized (ACTIVE) {
            if (!ACTIVE.add(major)) {
                throw new IOException("Java " + major + " 正在下载中，请等待完成");
            }
        }
        try {
            return downloadNow(major, listener, cancel);
        } finally {
            synchronized (ACTIVE) {
                ACTIVE.remove(major);
            }
        }
    }

    private static File downloadNow(int major, Listener listener, HttpUtil.CancelCheck cancel)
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
        try {
            HttpUtil.downloadToFile(url, archive, new HttpUtil.ProgressCallback() {
                @Override
                public void onProgress(long downloaded, long total) {
                    if (listener != null) {
                        listener.onProgress(downloaded, total);
                    }
                }
            }, cancel);
        } catch (Exception e) {
            // Adoptium 在部分网络不可达：退回 Mojang 官方 Java 运行时清单
            log(listener, "Adoptium 下载失败（" + e.getMessage() + "），改用 Mojang 官方运行时");
            downloadFromMojang(major, base, listener, cancel);
            File java = findJava(new File(base, "runtime"));
            if (java == null) {
                throw new IOException("Mojang 运行时下载后没有找到 java");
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

    /** Mojang 官方 Java 运行时清单（launchermeta，长期稳定的哈希）。 */
    private static final String RUNTIME_MANIFEST =
            "https://launchermeta.mojang.com/v1/products/java-runtime/"
                    + "2ec0cc96c44e5a76b9c8b7c39df7210883d12871/all.json";
    private static final String RUNTIME_MANIFEST_MIRROR =
            "https://bmclapi2.bangbang93.com/v1/products/java-runtime/"
                    + "2ec0cc96c44e5a76b9c8b7c39df7210883d12871/all.json";

    /**
     * 用 Mojang 官方的 java-runtime 清单下载 JRE（逐文件下载，和官方启动器一致）。
     * 该清单在 piston-data 上，国内一般可直连，BMCLAPI 也可作为备用。
     */
    private static void downloadFromMojang(int major, File base, final Listener listener,
                                           HttpUtil.CancelCheck cancel) throws Exception {
        String text = null;
        IOException last = null;
        for (String url : new String[]{RUNTIME_MANIFEST, RUNTIME_MANIFEST_MIRROR}) {
            try {
                text = HttpUtil.getString(url);
                break;
            } catch (IOException e) {
                last = e;
            }
        }
        if (text == null) {
            throw last == null ? new IOException("无法获取 Java 运行时清单") : last;
        }
        java.util.Map<String, Object> all = com.forgottenmelody.util.Json.obj(
                com.forgottenmelody.util.Json.parse(text));
        String platform = mojangPlatform();
        java.util.Map<String, Object> runtimes = all == null ? null
                : com.forgottenmelody.util.Json.obj(all.get(platform));
        if (runtimes == null) {
            throw new IOException("运行时清单里没有平台 " + platform);
        }
        String runtimeKey = pickRuntime(runtimes, major);
        if (runtimeKey == null) {
            throw new IOException("没有适配平台的 Java " + major + " 运行时");
        }
        java.util.List<Object> entries = com.forgottenmelody.util.Json.list(runtimes.get(runtimeKey));
        java.util.Map<String, Object> entry = entries == null || entries.isEmpty() ? null
                : com.forgottenmelody.util.Json.obj(entries.get(0));
        java.util.Map<String, Object> manifest = entry == null ? null
                : com.forgottenmelody.util.Json.obj(entry.get("manifest"));
        String manifestUrl = manifest == null ? null
                : com.forgottenmelody.util.Json.str(manifest.get("url"));
        if (manifestUrl == null) {
            throw new IOException("运行时缺少文件清单地址");
        }
        java.util.Map<String, Object> body = com.forgottenmelody.util.Json.obj(
                com.forgottenmelody.util.Json.parse(HttpUtil.getString(manifestUrl)));
        java.util.Map<String, Object> files = body == null ? null
                : com.forgottenmelody.util.Json.obj(body.get("files"));
        if (files == null || files.isEmpty()) {
            throw new IOException("运行时文件清单为空");
        }
        File runtimeDir = new File(base, "runtime");
        deleteTree(runtimeDir);
        if (!runtimeDir.isDirectory() && !runtimeDir.mkdirs()) {
            throw new IOException("无法创建目录：" + runtimeDir);
        }
        java.util.List<BulkDownload.Item> items = new java.util.ArrayList<BulkDownload.Item>();
        java.util.List<String> executables = new java.util.ArrayList<String>();
        for (java.util.Map.Entry<String, Object> e : files.entrySet()) {
            java.util.Map<String, Object> fm = com.forgottenmelody.util.Json.obj(e.getValue());
            if (fm == null || !"file".equals(com.forgottenmelody.util.Json.str(fm.get("type"), "file"))) {
                continue;
            }
            java.util.Map<String, Object> downloads = com.forgottenmelody.util.Json.obj(fm.get("downloads"));
            java.util.Map<String, Object> raw = downloads == null ? null
                    : com.forgottenmelody.util.Json.obj(downloads.get("raw"));
            String url = raw == null ? null : com.forgottenmelody.util.Json.str(raw.get("url"));
            if (url == null) {
                continue;
            }
            File dest = safeChild(runtimeDir, e.getKey());
            java.util.Map<String, Object> hashes = com.forgottenmelody.util.Json.obj(raw.get("hashes"));
            String sha1 = hashes == null ? com.forgottenmelody.util.Json.str(raw.get("sha1"))
                    : com.forgottenmelody.util.Json.str(hashes.get("sha1"), "");
            long size = com.forgottenmelody.util.Json.lng(raw.get("size"), 0);
            BulkDownload.Item item = new BulkDownload.Item(url, dest, size, sha1);
            item.label = e.getKey();
            items.add(item);
            if (Boolean.TRUE.equals(fm.get("executable"))) {
                executables.add(e.getKey());
            }
        }
        if (listener != null) {
            listener.onStatus("正在下载 Java " + major + "（" + items.size() + " 个文件）…");
        }
        BulkDownload.fetch(items, 8, new HttpUtil.ProgressCallback() {
            @Override
            public void onProgress(long done, long total) {
                if (listener != null) {
                    listener.onProgress(done, total);
                }
            }
        }, cancel);
        if (!MinecraftLauncher.isWindows()) {
            for (String rel : executables) {
                new File(runtimeDir, rel).setExecutable(true, false);
            }
            // bin 目录统一加执行权限
            File bin = new File(runtimeDir, "bin");
            File[] bins = bin.listFiles();
            if (bins != null) {
                for (File f : bins) {
                    f.setExecutable(true, false);
                }
            }
        }
    }

    /** Mojang 运行时清单使用的平台键。 */
    private static String mojangPlatform() {
        String os = osName();
        boolean arm = "aarch64".equals(archName());
        if ("windows".equals(os)) {
            return arm ? "windows-arm64" : "windows-x64";
        }
        if ("mac".equals(os)) {
            return arm ? "mac-os-arm64" : "mac-os";
        }
        return arm ? "linux" : "linux";
    }

    /** 在清单里挑一个主版本匹配（或最接近且不低于）的运行时。 */
    private static String pickRuntime(java.util.Map<String, Object> runtimes, int major) {
        String best = null;
        int bestMajor = -1;
        for (String key : runtimes.keySet()) {
            java.util.List<Object> entries = com.forgottenmelody.util.Json.list(runtimes.get(key));
            java.util.Map<String, Object> entry = entries == null || entries.isEmpty() ? null
                    : com.forgottenmelody.util.Json.obj(entries.get(0));
            java.util.Map<String, Object> version = entry == null ? null
                    : com.forgottenmelody.util.Json.obj(entry.get("version"));
            String name = version == null ? "" : com.forgottenmelody.util.Json.str(
                    version.get("name"), "");
            int v = majorOf(name);
            if (v == major) {
                return key;
            }
            if (v >= major && (best == null || v < bestMajor)) {
                best = key;
                bestMajor = v;
            }
        }
        return best;
    }

    private static int majorOf(String name) {
        if (name == null) {
            return 0;
        }
        String n = name.trim();
        if (n.startsWith("1.")) {
            int dot = n.indexOf('.', 2);
            try {
                return Integer.parseInt(dot < 0 ? n.substring(2) : n.substring(2, dot));
            } catch (Exception e) {
                return 0;
            }
        }
        int i = 0;
        while (i < n.length() && Character.isDigit(n.charAt(i))) {
            i++;
        }
        try {
            return i == 0 ? 0 : Integer.parseInt(n.substring(0, i));
        } catch (Exception e) {
            return 0;
        }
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
