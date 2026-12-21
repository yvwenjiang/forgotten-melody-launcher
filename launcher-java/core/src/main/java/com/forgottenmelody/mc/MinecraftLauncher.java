/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.mc;

import com.forgottenmelody.auth.AuthResult;
import com.forgottenmelody.download.FileDownloader;
import com.forgottenmelody.download.HttpUtil;
import com.forgottenmelody.download.NativeCore;
import com.forgottenmelody.util.Json;
import com.forgottenmelody.util.Digest;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Minecraft 启动编排：版本解析 → 客户端/运行库/原生库/资源下载 → 命令构建 → 进程启动。
 *
 * <p>大文件（客户端 jar、运行库 jar、资源索引）走 Rust 分段核心
 * （{@link FileDownloader}），小文件（资源对象）走 {@link HttpUtil}。
 */
public final class MinecraftLauncher {

    public static final String LAUNCHER_NAME = "MClauncher";
    public static final String LAUNCHER_VERSION = "1.0.0";
    /** 界面/日志里展示的启动器版本（与发行标签一致）。 */
    public static final String LAUNCHER_UI_VERSION = LAUNCHER_VERSION;
    /** 当前发布通道：1.0 正式版。 */
    public static final String LAUNCHER_CHANNEL = "正式版";
    public static final String LIBRARIES_BASE = "https://libraries.minecraft.net/";
    public static final String RESOURCES_BASE = "https://resources.download.minecraft.net/";

    public interface Listener {
        void onLog(String line);

        void onStatus(String status);

        void onProgress(long downloaded, long total);
    }

    public static final class Config {
        public File gameDir;
        /** 实例目录（整合包使用独立 mods/config）；为空表示直接使用 gameDir。 */
        public File instanceDir;
        public String javaPath;      // 为空则使用当前 JVM 的 java
        public String versionId;
        public String versionType = "release";
        public int memoryMB = 1024;
        public int segments = 4;
        public AuthResult auth;
        public DownloadSource source = DownloadSources.OFFICIAL;
        /** 运行游戏的 Java 是否为 64 位（老版本 natives 的 ${arch} 占位符需要）。 */
        public boolean java64 = true;
        /** 启动前把游戏语言设为简体中文。 */
        public boolean autoChinese = true;
        /** 外置登录服务器（authlib-injector）；为空表示不使用。 */
        public String authlibServer = "";
        /** authlib-injector.jar 的本地路径（外置登录时自动下载）。 */
        public String authlibInjector = "";
        /** 复用目录：下载前先在这些目录里找同名文件（已有的 .minecraft）。 */
        public java.util.List<File> reuseDirs = new java.util.ArrayList<File>();
        /** 严格校验：已存在的文件也重新算 SHA-1。 */
        public boolean strictVerify = true;
        /** 额外的 JVM 参数（空格分隔），用于 GTNH 这类需要特定 GC / 堆参数的整合包。 */
        public String extraJvmArgs = "";
        /** 每实例额外游戏参数（例如 -Dfml.ignoreInvalidMinecraftCertificates=true）。 */
        public String extraGameArgs = "";
        /** 版本的 Minecraft 版本号（1.7.10 / 1.20.1），用于判断 JVM 参数是否适用于该 Java。 */
        public String mcVersion = "";
        /** 启动前的提示（参数被自动纠正等），由调用方打到界面上。 */
        public java.util.List<String> launchLog = new java.util.ArrayList<String>();
    }

    private MinecraftLauncher() {
    }

    /** 平台探测（还原原版对 natives 分类器的选择逻辑）。 */
    public static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().contains("win");
    }

    public static String osName() {
        String os = System.getProperty("os.name", "").toLowerCase();
        if (os.contains("win")) {
            return "windows";
        }
        if (os.contains("mac") || os.contains("darwin")) {
            return "osx";
        }
        return "linux";
    }

    /** 默认游戏目录：Windows 使用 %APPDATA%\.minecraft，其余平台 ~/.minecraft。 */
    public static File defaultGameDir() {
        if (isWindows()) {
            String appData = System.getenv("APPDATA");
            if (appData != null && !appData.isEmpty()) {
                return new File(appData, ".minecraft");
            }
        }
        return new File(System.getProperty("user.home"), ".minecraft");
    }

    /** 扫描本地已安装版本（含 Forge 安装器生成的版本），按发布时间从新到旧排序。 */
    /**
     * 扫描「目录存在但缺少 {@code <id>.json}」的版本（下载中断、手动复制 jar 的常见结果）。
     *
     * <p>这类目录不能启动，但也不该被静默忽略：版本管理会把它们标成「未完成安装」，
     * 用户可以用「校验/修复」补齐版本 JSON 与缺失文件。
     */
    /** 一个本地版本的摘要（Rust 扫描结果或 Java 回退结果）。 */
    public static final class VersionEntry {
        public String id = "";
        public String kind = "release";
        public String releaseTime = "";
        public String inheritsFrom = "";
        public String base = "";
        public String loader = "vanilla";
        public int javaMajor;
        public long size;
        public boolean intermediate;

        public String label() {
            StringBuilder sb = new StringBuilder(id);
            if (!"vanilla".equals(loader)) {
                sb.append(" · ").append(loader);
            }
            if (javaMajor > 0) {
                sb.append(" · Java ").append(javaMajor);
            }
            return sb.toString();
        }
    }

    /** 一次扫描的结果：已安装 + 未完成安装。 */
    public static final class VersionScan {
        public final List<VersionEntry> installed = new ArrayList<VersionEntry>();
        public final List<VersionEntry> incomplete = new ArrayList<VersionEntry>();
        public long elapsedMs;
        /** 数据来源：{@code rust} 或 {@code java}。 */
        public String source = "java";

        public List<String> installedIds() {
            List<String> out = new ArrayList<String>(installed.size());
            for (VersionEntry entry : installed) {
                out.add(entry.id);
            }
            return out;
        }

        public List<String> incompleteIds() {
            List<String> out = new ArrayList<String>(incomplete.size());
            for (VersionEntry entry : incomplete) {
                out.add(entry.id);
            }
            return out;
        }
    }

    /**
     * 扫描本地版本列表（已安装 + 未完成安装）。
     *
     * <p>优先走 Rust 核心：并行读目录、只取需要字段、进程内按
     * {@code (文件, 大小, mtime)} 缓存，一次返回两个列表；
     * 原生库不可用时回退到 Java 实现（同样是单次目录遍历 + 免完整 JSON 解析）。
     */
    public static VersionScan scanVersionIndex(File gameDir) {
        VersionScan scan = scanNative(gameDir);
        if (scan != null) {
            return scan;
        }
        return scanJava(gameDir);
    }

    private static VersionScan scanNative(File gameDir) {
        if (gameDir == null) {
            return null;
        }
        String json;
        try {
            json = com.forgottenmelody.download.NativeCore.scanVersions(gameDir.getAbsolutePath());
        } catch (Throwable t) {
            return null;
        }
        if (json == null || json.isEmpty()) {
            return null;
        }
        try {
            Map<String, Object> root = Json.obj(Json.parse(json));
            if (root == null || !Boolean.TRUE.equals(root.get("ok"))) {
                return null;
            }
            VersionScan scan = new VersionScan();
            scan.source = "rust";
            scan.elapsedMs = Json.lng(root.get("elapsedMs"), 0);
            fillEntries(scan.installed, Json.list(root.get("installed")));
            fillEntries(scan.incomplete, Json.list(root.get("incomplete")));
            return scan;
        } catch (Exception e) {
            return null;
        }
    }

    private static void fillEntries(List<VersionEntry> target, List<Object> list) {
        if (list == null) {
            return;
        }
        for (Object o : list) {
            Map<String, Object> m = Json.obj(o);
            if (m == null) {
                continue;
            }
            VersionEntry entry = new VersionEntry();
            entry.id = Json.str(m.get("id"), "");
            entry.kind = Json.str(m.get("type"), "release");
            entry.releaseTime = Json.str(m.get("releaseTime"), "");
            entry.inheritsFrom = Json.str(m.get("inheritsFrom"), "");
            entry.base = Json.str(m.get("base"), "");
            entry.loader = Json.str(m.get("loader"), "vanilla");
            entry.javaMajor = (int) Json.lng(m.get("javaMajor"), 0);
            entry.size = Json.lng(m.get("size"), 0);
            entry.intermediate = Boolean.TRUE.equals(m.get("intermediate"));
            if (!entry.id.isEmpty() && !entry.intermediate) {
                target.add(entry);
            }
        }
    }

    /** 纯 Java 回退：一次遍历目录，只从 JSON 里取需要的少数字段。 */
    public static VersionScan scanJava(File gameDir) {
        long start = System.nanoTime();
        VersionScan scan = new VersionScan();
        File versionsDir = new File(gameDir, "versions");
        File[] dirs = versionsDir.listFiles();
        if (dirs == null) {
            scan.elapsedMs = (System.nanoTime() - start) / 1000000L;
            return scan;
        }
        for (File dir : dirs) {
            if (!dir.isDirectory()) {
                continue;
            }
            String id = dir.getName();
            if (id.startsWith(".")) {
                continue;
            }
            File json = new File(dir, id + ".json");
            if (Paths.isIntermediate(dir)) {
                continue;
            }
            if (!json.isFile()) {
                File[] files = dir.listFiles();
                if (files != null && files.length > 0) {
                    VersionEntry broken = new VersionEntry();
                    broken.id = id;
                    scan.incomplete.add(broken);
                }
                continue;
            }
            VersionEntry entry = new VersionEntry();
            entry.id = id;
            entry.size = json.length();
            entry.base = baseVersionGuess(id);
            entry.loader = loaderGuess(id);
            try {
                byte[] bytes = readBytes(json);
                entry.releaseTime = fastString(bytes, "releaseTime");
                if (entry.releaseTime.isEmpty()) {
                    entry.releaseTime = fastString(bytes, "time");
                }
                String kind = fastString(bytes, "type");
                if (!kind.isEmpty()) {
                    entry.kind = kind;
                }
                entry.inheritsFrom = fastString(bytes, "inheritsFrom");
                if (!entry.inheritsFrom.isEmpty()) {
                    entry.base = baseVersionGuess(entry.inheritsFrom);
                }
                String java = fastNumber(bytes, "majorVersion");
                if (!java.isEmpty()) {
                    try {
                        entry.javaMajor = Integer.parseInt(java);
                    } catch (NumberFormatException ignored) {
                        entry.javaMajor = 0;
                    }
                }
            } catch (Exception ignored) {
                // 损坏的 JSON 仍然列出，只是没有排序信息
            }
            scan.installed.add(entry);
        }
        java.util.Collections.sort(scan.installed, new java.util.Comparator<VersionEntry>() {
            @Override
            public int compare(VersionEntry a, VersionEntry b) {
                int byTime = b.releaseTime.compareTo(a.releaseTime);
                return byTime != 0 ? byTime : b.id.compareToIgnoreCase(a.id);
            }
        });
        java.util.Collections.sort(scan.incomplete, new java.util.Comparator<VersionEntry>() {
            @Override
            public int compare(VersionEntry a, VersionEntry b) {
                return a.id.compareToIgnoreCase(b.id);
            }
        });
        scan.elapsedMs = (System.nanoTime() - start) / 1000000L;
        return scan;
    }

    /** 已安装版本 ID（新→旧）。 */
    public static List<String> scanLocalVersions(File gameDir) {
        return scanVersionIndex(gameDir).installedIds();
    }

    /** 目录存在但没有版本 JSON 的版本（未完成安装）。 */
    public static List<String> scanIncompleteVersions(File gameDir) {
        return scanVersionIndex(gameDir).incompleteIds();
    }

    /** 从 JSON 字节里取字符串字段（只取少数字段，避免完整解析）。 */
    static String fastString(byte[] bytes, String key) {
        int at = indexOfKey(bytes, key);
        if (at < 0) {
            return "";
        }
        int i = at;
        int n = bytes.length;
        while (i < n && bytes[i] != ':') {
            i++;
        }
        i++;
        while (i < n && (bytes[i] == ' ' || bytes[i] == '\t' || bytes[i] == '\r' || bytes[i] == '\n')) {
            i++;
        }
        if (i >= n || bytes[i] != '"') {
            return "";
        }
        i++;
        StringBuilder sb = new StringBuilder(32);
        while (i < n && bytes[i] != '"') {
            char c = (char) (bytes[i] & 0xFF);
            if (c == '\\' && i + 1 < n) {
                char esc = (char) (bytes[i + 1] & 0xFF);
                if (esc == 'u' && i + 5 < n) {
                    try {
                        sb.append((char) Integer.parseInt(
                                new String(bytes, i + 2, 4, java.nio.charset.StandardCharsets.US_ASCII), 16));
                        i += 6;
                        continue;
                    } catch (Exception ignored) {
                        // 落到普通字符
                    }
                }
                sb.append(esc);
                i += 2;
                continue;
            }
            sb.append(c);
            i++;
        }
        return sb.toString();
    }

    /** 取数字字段（用于 {@code javaVersion.majorVersion}）。 */
    static String fastNumber(byte[] bytes, String key) {
        int at = indexOfKey(bytes, key);
        if (at < 0) {
            return "";
        }
        int i = at;
        int n = bytes.length;
        while (i < n && bytes[i] != ':') {
            i++;
        }
        i++;
        while (i < n && (bytes[i] == ' ' || bytes[i] == '\t')) {
            i++;
        }
        int start = i;
        while (i < n && (bytes[i] == '-' || (bytes[i] >= '0' && bytes[i] <= '9'))) {
            i++;
        }
        return i > start
                ? new String(bytes, start, i - start, java.nio.charset.StandardCharsets.US_ASCII) : "";
    }

    /** 找到 {@code "key"} 之后的位置。 */
    private static int indexOfKey(byte[] bytes, String key) {
        if (bytes == null || bytes.length == 0) {
            return -1;
        }
        byte[] needle = ("\"" + key + "\"").getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        outer:
        for (int i = 0; i + needle.length <= bytes.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (bytes[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return i + needle.length;
        }
        return -1;
    }

    private static byte[] readBytes(File file) throws IOException {
        java.io.InputStream in = new java.io.FileInputStream(file);
        try {
            byte[] out = new byte[(int) Math.min(Integer.MAX_VALUE, file.length())];
            int read = 0;
            while (read < out.length) {
                int n = in.read(out, read, out.length - read);
                if (n < 0) {
                    break;
                }
                read += n;
            }
            return read == out.length ? out : java.util.Arrays.copyOf(out, read);
        } finally {
            in.close();
        }
    }

    static String loaderGuess(String id) {
        String lower = id.toLowerCase(java.util.Locale.ROOT);
        if (lower.contains("neoforge")) {
            return "neoforge";
        }
        if (lower.contains("forge")) {
            return "forge";
        }
        if (lower.contains("quilt")) {
            return "quilt";
        }
        if (lower.contains("fabric")) {
            return "fabric";
        }
        if (lower.contains("optifine")) {
            return "optifine";
        }
        return "vanilla";
    }

    static String baseVersionGuess(String id) {
        String base = Compatibility.baseVersion(id);
        return base == null ? "" : base;
    }

    /** 下载/安装结果：已就绪的版本信息与可直接执行的启动命令。 */
    public static final class Prepared {
        public final String versionId;
        public final List<String> command;
        public final File nativesDir;
        public final File assetsRoot;

        Prepared(String versionId, List<String> command, File nativesDir, File assetsRoot) {
            this.versionId = versionId;
            this.command = command;
            this.nativesDir = nativesDir;
            this.assetsRoot = assetsRoot;
        }
    }

    /** 下载/安装完成后启动游戏，返回可监控、可结束的进程句柄。 */
    public static LaunchHandle launch(Config cfg, Listener listener, HttpUtil.CancelCheck cancel)
            throws Exception {
        Prepared p = prepare(cfg, listener, cancel);
        if (cfg.autoChinese) {
            File dir = gameDirectory(cfg);
            if (GameOptions.applyChinese(dir, cfg.versionId)) {
                listener.onLog("已设置游戏语言：简体中文（" + dir.getAbsolutePath()
                        + "/options.txt）");
            }
        }
        return launchProcess(cfg, p.command, listener);
    }

    /**
     * 只下载/安装所选版本（客户端、运行库、原生库、资源），不启动游戏。
     *
     * <p>「下载游戏版本」功能即调用此方法；与 {@link #launch} 共用同一条下载链路，
     * 下载完成后可直接启动。
     */
    /** 实验开关：下载失败/限速时自动替换下载源（官方 ↔ BMCLAPI）并重试一次。 */
    private static volatile boolean autoReplaceSource;

    public static void setAutoReplaceSource(boolean value) {
        autoReplaceSource = value;
    }

    public static boolean isAutoReplaceSource() {
        return autoReplaceSource;
    }

    /**
     * 自测用的「离线快通路」开关：{@code -Dmclauncher.selftest.offline=true}。
     *
     * <p>打开后 {@link #prepare} 只写一个版本桩文件就返回，不下载客户端 / 运行库 / 资源。
     * 自动化测试关心的是「整合包装完之后文件布局对不对、存档有没有被碰」，
     * 而不是真的把 300 MB 游戏拖下来；省掉这一步，整套安全测试从 15 分钟降到 1 分钟。
     * 正常启动（玩家双击 exe）永远不开这个开关。
     */
    public static boolean offlinePrepare() {
        return Boolean.getBoolean("mclauncher.selftest.offline");
    }

    public static Prepared prepare(Config cfg, Listener listener, HttpUtil.CancelCheck cancel) throws Exception {
        if (offlinePrepare() && cfg != null && cfg.gameDir != null) {
            return prepareStub(cfg, listener);
        }
        try {
            return prepareOnce(cfg, listener, cancel);
        } catch (Exception failure) {
            if (!autoReplaceSource || cfg == null || cfg.source == null
                    || (cancel != null && cancel.isCancelled())) {
                throw failure;
            }
            DownloadSource alternate = DownloadSources.alternate(cfg.source);
            if (alternate == null || alternate.id.equals(cfg.source.id)) {
                throw failure;
            }
            listener.onLog("下载未完成（" + briefFailure(failure) + "），"
                    + "实验功能：自动替换下载源 " + cfg.source.name + " → " + alternate.name);
            DownloadSource original = cfg.source;
            cfg.source = alternate;
            try {
                Prepared prepared = prepareOnce(cfg, listener, cancel);
                listener.onLog("已用替换后的下载源完成：" + alternate.name);
                return prepared;
            } catch (Exception second) {
                listener.onLog("替换下载源后仍未完成：" + briefFailure(second));
                throw failure;
            } finally {
                cfg.source = original;
            }
        }
    }

    /** 离线快通路：写最小版本桩，不联网。 */
    private static Prepared prepareStub(Config cfg, Listener listener) throws Exception {
        File versionDir = new File(cfg.gameDir, "versions/" + cfg.versionId);
        versionDir.mkdirs();
        File json = new File(versionDir, cfg.versionId + ".json");
        if (!json.isFile()) {
            listener.onLog("自测离线模式：写入版本桩 " + json.getName() + "（不下载游戏本体）");
            com.forgottenmelody.util.Text.write(json,
                    "{\"id\":\"" + cfg.versionId + "\",\"type\":\"release\","
                            + "\"mainClass\":\"net.minecraft.client.main.Main\"}");
        }
        File assets = new File(cfg.gameDir, "assets");
        assets.mkdirs();
        return new Prepared(cfg.versionId, new ArrayList<String>(), null, assets);
    }

    private static String briefFailure(Exception e) {
        String text = e.getMessage() == null ? e.toString() : e.getMessage();
        return text.length() > 100 ? text.substring(0, 100) + "…" : text;
    }

    private static Prepared prepareOnce(Config cfg, Listener listener, HttpUtil.CancelCheck cancel)
            throws Exception {
        if (NativeCore.isAvailable()) {
            try {
                return prepareNative(cfg, listener, cancel);
            } catch (Exception e) {
                String message = e.getMessage() == null ? e.toString() : e.getMessage();
                if (message.contains("已取消") || (cancel != null && cancel.isCancelled())) {
                    throw e;
                }
                listener.onLog("Rust 核心未完成（" + message + "），回退 Java 下载链路");
            }
        } else {
            listener.onLog("未加载 mc_download 原生库，使用 Java 下载链路");
        }
        return prepareJava(cfg, listener, cancel);
    }

    /**
     * Rust 核心链路：版本解析、依赖/资源规划与并发下载全部在 Rust 内完成，
     * Java 仅解压原生库并拼接命令。
     */
    private static Prepared prepareNative(Config cfg, Listener listener, final HttpUtil.CancelCheck cancel)
            throws Exception {
        File gameDir = cfg.gameDir;
        mkdir(gameDir);
        mkdir(new File(gameDir, "versions"));
        mkdir(new File(gameDir, "libraries"));
        mkdir(new File(gameDir, "assets"));
        listener.onStatus("正在获取版本信息...");

        String resultJson = NativeCore.install(coreConfigJson(cfg), new NativeCore.Callback() {
            @Override
            public boolean onProgress(long done, long total, long filesDone, long filesTotal, String current) {
                listener.onProgress(done, total);
                return cancel != null && cancel.isCancelled();
            }

            @Override
            public void onLog(String line) {
                listener.onLog(line);
            }
        });
        Map<String, Object> result = Json.obj(Json.parse(resultJson));
        if (result == null) {
            throw new Exception("Rust 核心返回格式错误");
        }
        if (!Json.bool(result.get("ok"), false)) {
            throw new Exception(Json.str(result.get("error"), "Rust 核心执行失败"));
        }

        String id = Json.str(result.get("id"), cfg.versionId);
        File nativesDir = new File(Json.str(result.get("nativesDir"),
                new File(new File(gameDir, "versions"), id + File.separator + id + "-natives").getAbsolutePath()));
        List<Object> nativeJars = Json.list(result.get("nativeJars"));
        if (nativeJars != null) {
            for (Object o : nativeJars) {
                if (o instanceof String && !((String) o).isEmpty()) {
                    extractNatives(new File((String) o), nativesDir, listener);
                }
            }
        }

        File assetsRoot = new File(Json.str(result.get("assetsRoot"), new File(gameDir, "assets").getAbsolutePath()));
        List<File> classpath = new ArrayList<File>();
        List<Object> cp = Json.list(result.get("classpath"));
        if (cp != null) {
            for (Object o : cp) {
                if (o instanceof String) {
                    classpath.add(new File((String) o));
                }
            }
        }
        mirrorNatives(nativesDir);
        long reused = Json.lng(result.get("reused"), 0);
        long verified = Json.lng(result.get("verified"), 0);
        if (verified > 0 || reused > 0) {
            listener.onLog("严格校验通过 " + verified + " 个文件"
                    + (reused > 0 ? "（其中复用本地已有文件 " + reused + " 个，未联网下载）" : ""));
        }
        List<String> cmd = buildCommandFromCore(cfg, result, classpath, nativesDir, assetsRoot);
        verifyClasspath(classpath, listener);
        listener.onLog("版本已就绪：" + id);
        return new Prepared(id, cmd, nativesDir, assetsRoot);
    }

    /**
     * 启动前校验类路径确实存在。
     *
     * <p>运行库下载不完整（镜像 404、磁盘中断、并发写坏）时，Fabric 只会抛
     * {@code NoClassDefFoundError: org/spongepowered/asm/launch/MixinBootstrap}，
     * 用户根本看不出是缺文件。这里提前拦住，引导走向下载/修复。
     */
    private static void verifyClasspath(List<File> classpath, Listener listener) throws Exception {
        StringBuilder missing = new StringBuilder();
        int count = 0;
        for (File file : classpath) {
            if (file.isFile() && file.length() > 0) {
                continue;
            }
            if (count++ < 3) {
                if (missing.length() > 0) {
                    missing.append("、");
                }
                missing.append(file.getName());
            }
        }
        if (count == 0) {
            return;
        }
        listener.onLog("类路径缺失 " + count + " 个文件：" + missing
                + (count > 3 ? " 等" : ""));
        throw new Exception("运行库下载不完整（缺 " + count + " 个），已重新补齐：" + missing);
    }

    /** Rust 结果 JSON → 可执行命令行（令牌替换仍复用 Java 侧逻辑）。 */
    private static List<String> buildCommandFromCore(Config cfg, Map<String, Object> result,
                                                     List<File> classpath, File nativesDir, File assetsRoot) {
        List<String> cmd = new ArrayList<String>();
        cmd.add(javaExecutable(cfg.javaPath));
        cmd.add("-Xmx" + cfg.memoryMB + "M");
        addExtraJvmArgs(cfg, cmd);
        addAuthlibAgent(cfg, cmd);

        String id = Json.str(result.get("id"), cfg.versionId);
        String mainClass = Json.str(result.get("mainClass"), "");
        Map<String, String> tokens = buildTokens(cfg, id, Json.str(result.get("assetIndexId")), assetsRoot);
        Map<String, Boolean> features = defaultFeatures();
        List<Object> jvm = Json.list(result.get("jvmArguments"));
        List<Object> game = Json.list(result.get("gameArguments"));
        String legacy = Json.str(result.get("minecraftArguments"));

        if ((jvm != null && !jvm.isEmpty()) || (game != null && !game.isEmpty())) {
            String cp = joinClasspath(classpath);
            for (String a : resolveArguments(jvm, tokens, features)) {
                cmd.add(a.replace("${classpath}", cp)
                        .replace("${natives_directory}", nativesDir.getAbsolutePath()));
            }
            cmd.add(mainClass);
            for (String a : resolveArguments(game, tokens, features)) {
                cmd.add(a);
            }
        } else {
            cmd.add("-Djava.library.path=" + nativesDir.getAbsolutePath());
            cmd.add("-cp");
            cmd.add(joinClasspath(classpath));
            cmd.add(mainClass);
            for (String a : splitArguments(substitute(legacy, tokens))) {
                cmd.add(a);
            }
        }
        addExtraGameArgs(cfg, cmd);
        return repairLegacyAuthArgs(cmd, cfg);
    }

    /** 外置登录：把 authlib-injector 作为 Java agent 挂在最前面。 */
    private static void addAuthlibAgent(Config cfg, List<String> cmd) {
        if (cfg.authlibServer != null && !cfg.authlibServer.isEmpty()
                && cfg.authlibInjector != null && !cfg.authlibInjector.isEmpty()) {
            cmd.add("-javaagent:" + cfg.authlibInjector + "=" + cfg.authlibServer);
        }
    }

    private static String coreConfigJson(Config cfg) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("gameDir", cfg.gameDir.getAbsolutePath());
        m.put("versionId", cfg.versionId);
        m.put("concurrency", Integer.valueOf(Math.max(1, cfg.segments)));
        m.put("verifySha1", Boolean.TRUE);
        m.put("platformOs", osName());
        m.put("arch", cfg.java64 ? "x86_64" : "x86");
        m.put("source", cfg.source.toJson());
        m.put("verifyExisting", Boolean.valueOf(cfg.strictVerify));
        if (cfg.reuseDirs != null && !cfg.reuseDirs.isEmpty()) {
            java.util.List<Object> dirs = new java.util.ArrayList<Object>();
            for (File dir : cfg.reuseDirs) {
                if (dir != null) {
                    dirs.add(dir.getAbsolutePath());
                }
            }
            m.put("reuseDirs", dirs);
        }
        return Json.stringify(m);
    }

    /** 下载/启动共用的 Java 链路（原生库缺失时使用）。 */
    private static Prepared prepareJava(Config cfg, Listener listener, HttpUtil.CancelCheck cancel) throws Exception {
        File gameDir = cfg.gameDir;
        mkdir(gameDir);
        mkdir(new File(gameDir, "versions"));
        mkdir(new File(gameDir, "libraries"));
        mkdir(new File(gameDir, "assets"));

        // 1. 解析版本
        listener.onStatus("正在获取版本信息...");
        VersionInfo vi = resolveVersion(gameDir, cfg.versionId, cfg.source);
        listener.onLog("版本：" + vi.id + "（" + (vi.inheritsFrom == null ? vi.type : "继承 " + vi.inheritsFrom) + "）");

        // 2. 客户端 jar
        downloadClientJar(gameDir, vi, listener, cancel, cfg.source, cfg.segments);

        // 3. 运行库 + 原生库（客户端 jar 必须位于类路径首位，否则找不到主类）
        File nativesDir = new File(new File(gameDir, "versions"), vi.id + File.separator + vi.id + "-natives");
        List<File> classpath = new ArrayList<File>();
        File clientJar = findClientJar(new File(gameDir, "versions"), vi.id, 0);
        if (clientJar != null) {
            classpath.add(clientJar);
        }
        classpath.addAll(downloadLibraries(gameDir, vi, nativesDir, listener, cancel, cfg.source,
                cfg.segments, cfg.java64));
        mirrorNatives(nativesDir);

        // 4. 资源文件
        File assetsRoot = downloadAssets(gameDir, vi, listener, cancel, cfg.source, cfg.segments);

        // 5. 构建命令
        List<String> cmd = buildCommand(cfg, vi, classpath, nativesDir, assetsRoot);
        verifyClasspath(classpath, listener);
        listener.onLog("版本已就绪：" + vi.id);
        return new Prepared(vi.id, cmd, nativesDir, assetsRoot);
    }

    // ---- 版本解析 ----

    /**
     * 解析版本 JSON：优先读取本地 {@code versions/<id>/<id>.json}（Forge 安装器产物），
     * 否则从 Mojang 版本清单获取。父版本（inheritsFrom）同样本地优先。
     */
    private static VersionInfo resolveVersion(File gameDir, String id, DownloadSource source) throws Exception {
        File versionsDir = new File(gameDir, "versions");
        VersionInfo vi = loadVersion(versionsDir, id, source);
        // 逐级合并父版本：整合包 → 加载器 → 原版这种两层以上的继承链也要走完，
        // 否则加载器版本会缺少原版运行库（典型症状：缺 Mixin / LWJGL 类）。
        // 注意 inheritsFrom 必须保留「直接父版本」，客户端 jar 复用与令牌替换都依赖它。
        String directParent = vi.inheritsFrom;
        String next = directParent;
        java.util.Set<String> seen = new java.util.HashSet<String>();
        seen.add(vi.id);
        while (next != null && !next.isEmpty()) {
            if (!seen.add(next) || seen.size() > 4) {
                throw new Exception("版本继承链异常（循环或过深）：" + next);
            }
            VersionInfo parentInfo = loadVersion(versionsDir, next, source);
            vi.merge(parentInfo);
            next = parentInfo.inheritsFrom;
        }
        vi.inheritsFrom = directParent;
        return vi;
    }

    /** 读取单个版本 JSON（本地优先，缺失时按需联网下载并落盘）。 */
    private static VersionInfo loadVersion(File versionsDir, String id, DownloadSource source)
            throws Exception {
        String json = readLocalVersion(versionsDir, id);
        if (json == null) {
            String jsonUrl = source.versionJsonUrl(id);
            if (jsonUrl != null) {
                json = HttpUtil.getString(jsonUrl);
            } else {
                VersionManifest.Entry entry = VersionManifest.find(
                        VersionManifest.fetch(true, source), id);
                if (entry == null) {
                    throw new Exception("找不到版本：" + id);
                }
                json = HttpUtil.getString(entry.url);
            }
            persistVersion(versionsDir, id, json);
        }
        return VersionInfo.parse(json);
    }

    /** 下载到的版本 JSON 落盘，使其成为「已安装版本」。 */
    private static void persistVersion(File versionsDir, String id, String json) {
        try {
            File dir = new File(versionsDir, id);
            dir.mkdirs();
            com.forgottenmelody.util.Text.write(new File(dir, id + ".json"), json);
        } catch (Exception ignored) {
            // 保存失败不影响本次启动；下次会重新下载。
        }
    }

    private static String readLocalVersion(File versionsDir, String id) {
        File f = new File(versionsDir, id + File.separator + id + ".json");
        if (f.isFile()) {
            try {
                return new String(readFile(f), "UTF-8");
            } catch (IOException ignored) {
                return null;
            }
        }
        return null;
    }

    // ---- 客户端 jar ----

    private static void downloadClientJar(File gameDir, VersionInfo vi, Listener l, HttpUtil.CancelCheck cancel,
                                          DownloadSource source, int segments)
            throws Exception {
        File versionsDir = new File(gameDir, "versions");
        File ownJar = new File(new File(versionsDir, vi.id), vi.jarName);
        if (ownJar.isFile() && (vi.clientSize <= 0 || ownJar.length() == vi.clientSize)
                && (vi.clientSha1 == null || vi.clientSha1.isEmpty()
                    || Digest.sha1Matches(ownJar, vi.clientSha1))
                && (vi.clientSha256 == null || vi.clientSha256.isEmpty()
                    || Digest.sha256Matches(ownJar, vi.clientSha256))) {
            l.onLog("客户端已存在：" + vi.jarName);
            return;
        }
        // 本版本自己的 JSON 未声明 downloads.client（别名版本/整合包/组合版本）时，
        // 直接复用父版本已经下载好的客户端 jar，避免重复下载 10–40 MB。
        if (!declaresOwnClient(versionsDir, vi.id)) {
            File inherited = vi.inheritsFrom == null || vi.inheritsFrom.isEmpty()
                    ? null : findClientJar(versionsDir, vi.inheritsFrom, 0);
            if (inherited != null && inherited.isFile()) {
                l.onLog("使用继承的客户端：" + inherited.getParentFile().getName()
                        + "/" + inherited.getName());
                return;
            }
        }
        if (vi.clientUrl == null || vi.clientUrl.isEmpty()) {
            File inherited = findClientJar(versionsDir, vi.id, 0);
            if (inherited != null && inherited.isFile()) {
                l.onLog("使用继承的客户端：" + inherited.getParentFile().getName()
                        + "/" + inherited.getName());
                return;
            }
            throw new Exception("该版本没有可用的客户端下载地址，请手动放置 " + vi.jarName);
        }
        // 客户端 jar 属于继承链上的哪个版本，就恢复到哪个版本目录里：
        // 整合包/Forge 自己没有 jar，删坏后应该修好「原版」的 jar，而不是在整合包目录里
        // 凭空造一个，否则原版版本自己又会变成"损坏"。
        String ownerId = clientOwnerId(versionsDir, vi.id);
        File dest = ownJar;
        if (ownerId != null && !ownerId.equals(vi.id)) {
            File ownerDir = new File(versionsDir, ownerId);
            if (ownerDir.isDirectory()) {
                File ownerJar = findClientJar(versionsDir, ownerId, 0);
                String name = ownerJar != null ? ownerJar.getName() : vi.jarName;
                dest = new File(ownerDir, name);
            }
        }
        downloadIfNeeded(source.rewrite(vi.clientUrl), vi.clientUrl, dest, vi.clientSize,
                segments, l, cancel, vi.clientSha1, vi.clientSha256);
    }

    /** 沿继承链找到「真正声明 downloads.client」的那个版本 ID；找不到返回 null。 */
    static String clientOwnerId(File versionsDir, String versionId) {
        String id = versionId;
        java.util.Set<String> seen = new java.util.HashSet<String>();
        for (int depth = 0; depth < 8 && id != null && !id.isEmpty(); depth++) {
            if (!seen.add(id)) {
                return null;
            }
            File json = new File(new File(versionsDir, id), id + ".json");
            if (!json.isFile()) {
                return null;
            }
            try {
                Map<String, Object> m = Json.obj(Json.parse(
                        new String(java.nio.file.Files.readAllBytes(json.toPath()), "UTF-8")));
                if (m == null) {
                    return null;
                }
                Map<String, Object> downloads = Json.obj(m.get("downloads"));
                Map<String, Object> client = downloads == null ? null
                        : Json.obj(downloads.get("client"));
                if (client != null && Json.str(client.get("url"), "") != null
                        && !Json.str(client.get("url"), "").isEmpty()) {
                    return id;
                }
                id = Json.str(m.get("inheritsFrom"), "");
            } catch (Exception e) {
                return null;
            }
        }
        return null;
    }

    /** 该版本的 JSON 是否自己声明了 {@code downloads.client}。 */
    static boolean declaresOwnClient(File versionsDir, String id) {
        File json = new File(new File(versionsDir, id), id + ".json");
        if (!json.isFile()) {
            return false;
        }
        try {
            Map<String, Object> m = Json.obj(Json.parse(
                    new String(readFile(json), "UTF-8")));
            Map<String, Object> downloads = m == null ? null : Json.obj(m.get("downloads"));
            Map<String, Object> client = downloads == null ? null : Json.obj(downloads.get("client"));
            return client != null && Json.str(client.get("url")) != null;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 找到某个版本实际使用的客户端 jar：先看自己目录，再沿 {@code inheritsFrom} 向上找。
     *
     * <p>Forge/整合包/组合版本没有自己的 {@code downloads.client}，官方启动器会直接复用
     * 父版本的 jar；这里做同样的解析，避免为每个派生版本重复下载 20 MB 客户端。
     */
    static File findClientJar(File versionsDir, String id, int depth) {
        if (id == null || depth > 8) {
            return null;
        }
        File dir = new File(versionsDir, id);
        String jarName = id + ".jar";
        String parent = null;
        File json = new File(dir, id + ".json");
        if (json.isFile()) {
            try {
                VersionInfo vi = VersionInfo.parse(new String(readFile(json), "UTF-8"));
                if (vi.jarName != null && !vi.jarName.isEmpty()) {
                    jarName = vi.jarName;
                }
                parent = vi.inheritsFrom;
            } catch (Exception ignored) {
                // 使用默认命名。
            }
        }
        File declared = new File(dir, jarName);
        if (declared.isFile()) {
            return declared;
        }
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                String n = f.getName().toLowerCase();
                if (f.isFile() && n.endsWith(".jar") && !n.contains("natives")) {
                    return f;
                }
            }
        }
        if (parent != null && !parent.isEmpty()) {
            return findClientJar(versionsDir, parent, depth + 1);
        }
        return null;
    }

    // ---- 运行库 / 原生库 ----

    private static List<File> downloadLibraries(File gameDir, VersionInfo vi, File nativesDir,
                                                Listener l, HttpUtil.CancelCheck cancel, DownloadSource source,
                                                int segments, boolean x64)
            throws Exception {
        File libDir = new File(gameDir, "libraries");
        String os = osName();
        int threads = Math.max(4, Math.min(16, segments > 1 ? segments : 8));

        // 第一遍：规划所有需要下载的文件（旧版本每个 jar 都要串行下载，慢网络上非常耗时）。
        java.util.List<BulkDownload.Item> items = new java.util.ArrayList<BulkDownload.Item>();
        if (findClientJar(new File(gameDir, "versions"), vi.id, 0) == null
                && vi.clientUrl != null && !vi.clientUrl.isEmpty()) {
            // 客户端 jar 已在 prepareJava 里单独处理，这里不重复。
        }
        for (VersionInfo.Library lib : vi.libraries) {
            if (!libraryApplies(lib, os)) {
                continue;
            }
            String nameClassifier = classifierFromName(lib.name);
            boolean modernNatives = nameClassifier != null && nameClassifier.startsWith("natives-");
            if (!lib.natives.isEmpty()) {
                String classifierKey = nativeClassifierName(lib.natives.get(os), x64);
                if (classifierKey == null || classifierKey.contains("${")) {
                    continue;
                }
                VersionInfo.Download d = lib.classifiers.get(classifierKey);
                String path = (d != null && d.path != null) ? d.path : mavenPath(lib, classifierKey);
                String official = (d != null && d.url != null) ? d.url
                        : mavenUrl(lib, classifierKey, DownloadSources.OFFICIAL);
                String url = (d != null && d.url != null) ? source.rewrite(d.url)
                        : mavenUrl(lib, classifierKey, source);
                if (path == null) {
                    continue;
                }
                BulkDownload.Item item = new BulkDownload.Item(url, new File(libDir, path),
                        d != null ? d.size : 0, d != null ? d.sha1 : null,
                        d != null ? d.sha256 : null);
                item.fallbackUrl = official;
                item.label = path;
                items.add(item);
                // 旧版库的占位主构件（如 lwjgl-platform 22 字节 jar）
                if (lib.artifactPath != null || lib.artifactUrl != null) {
                    String mainPath = lib.artifactPath != null ? lib.artifactPath : mavenPath(lib, null);
                    if (mainPath != null) {
                        String mainOfficial = lib.artifactUrl != null ? lib.artifactUrl
                                : mavenUrl(lib, null, DownloadSources.OFFICIAL);
                        String mainUrl = lib.artifactUrl != null ? source.rewrite(lib.artifactUrl)
                                : mavenUrl(lib, null, source);
                        BulkDownload.Item main = new BulkDownload.Item(mainUrl,
                                new File(libDir, mainPath), lib.artifactSize, lib.artifactSha1,
                                lib.artifactSha256);
                        main.fallbackUrl = mainOfficial;
                        main.label = mainPath;
                        items.add(main);
                    }
                }
            } else if (modernNatives) {
                String path = lib.artifactPath != null ? lib.artifactPath : mavenPath(lib, nameClassifier);
                String official = lib.artifactUrl != null ? lib.artifactUrl
                        : mavenUrl(lib, nameClassifier, DownloadSources.OFFICIAL);
                String url = lib.artifactUrl != null ? source.rewrite(lib.artifactUrl)
                        : mavenUrl(lib, nameClassifier, source);
                if (path == null) {
                    continue;
                }
                BulkDownload.Item item = new BulkDownload.Item(url, new File(libDir, path),
                        lib.artifactSize, lib.artifactSha1, lib.artifactSha256);
                item.fallbackUrl = official;
                item.label = path;
                items.add(item);
            } else {
                String path = lib.artifactPath != null ? lib.artifactPath : mavenPath(lib, null);
                String official = lib.artifactUrl != null ? lib.artifactUrl
                        : mavenUrl(lib, null, DownloadSources.OFFICIAL);
                String url = lib.artifactUrl != null ? source.rewrite(lib.artifactUrl)
                        : mavenUrl(lib, null, source);
                if (path == null) {
                    continue;
                }
                BulkDownload.Item item = new BulkDownload.Item(url, new File(libDir, path),
                        lib.artifactSize, lib.artifactSha1);
                item.fallbackUrl = official;
                item.label = path;
                items.add(item);
            }
        }
        if (!items.isEmpty()) {
            BulkDownload.fetch(items, threads, new HttpUtil.ProgressCallback() {
                @Override
                public void onProgress(long done, long total) {
                    l.onProgress(done, total);
                }
            }, cancel);
        }

        // 第二遍：组装 classpath 并解压原生库（不再联网）。
        List<File> classpath = new ArrayList<File>();
        for (VersionInfo.Library lib : vi.libraries) {
            if (!libraryApplies(lib, os)) {
                continue;
            }
            String nameClassifier = classifierFromName(lib.name);
            boolean modernNatives = nameClassifier != null && nameClassifier.startsWith("natives-");
            if (!lib.natives.isEmpty()) {
                String classifierKey = nativeClassifierName(lib.natives.get(os), x64);
                if (classifierKey == null || classifierKey.contains("${")) {
                    continue;
                }
                VersionInfo.Download d = lib.classifiers.get(classifierKey);
                String path = (d != null && d.path != null) ? d.path : mavenPath(lib, classifierKey);
                if (path == null) {
                    continue;
                }
                File jar = new File(libDir, path);
                if (jar.isFile()) {
                    extractNatives(jar, nativesDir, l);
                }
            } else if (modernNatives) {
                String path = lib.artifactPath != null ? lib.artifactPath : mavenPath(lib, nameClassifier);
                if (path == null) {
                    continue;
                }
                File jar = new File(libDir, path);
                if (jar.isFile()) {
                    extractNatives(jar, nativesDir, l);
                }
            } else {
                String path = lib.artifactPath != null ? lib.artifactPath : mavenPath(lib, null);
                if (path == null) {
                    continue;
                }
                File jar = new File(libDir, path);
                if (jar.isFile()) {
                    classpath.add(jar);
                }
            }
        }
        return classpath;
    }

    /** 资源对象下载：镜像失败时退回官方资源站并重试一次。 */
    private static void downloadAssetObject(String rel, File dest, long size, DownloadSource source,
                                            HttpUtil.CancelCheck cancel) throws IOException {
        String officialUrl = RESOURCES_BASE + rel;
        String[] candidates = {source.rewrite(officialUrl), officialUrl};
        IOException last = null;
        for (String url : candidates) {
            try {
                if (dest.isFile()) {
                    dest.delete();
                }
                HttpUtil.downloadToFile(url, dest, null, cancel);
                if (size > 0 && dest.length() != size) {
                    throw new IOException("资源大小不符：" + rel);
                }
                return;
            } catch (IOException e) {
                if (cancel != null && cancel.isCancelled()) {
                    throw e;
                }
                last = e;
            }
        }
        throw last;
    }

    /** 把 natives 分类器里的 {@code ${arch}} / {@code ${arch32}} 换成实际位数。 */
    static String nativeClassifierName(String raw, boolean x64) {
        if (raw == null) {
            return null;
        }
        return raw.replace("${arch}", x64 ? "64" : "32").replace("${arch32}", "32");
    }

    private static String classifierFromName(String name) {
        if (name == null) {
            return null;
        }
        String[] parts = name.split(":");
        return parts.length >= 4 ? parts[3] : null;
    }

    /**
     * 下载单个文件：镜像/官方双地址 + 失败重试。
     *
     * @param url         首选地址（当前下载源）
     * @param fallbackUrl 备用地址（官方源）；为 null 或与首选相同时只重试同一地址
     * @param size        期望大小（>0 时校验，避免镜像返回截断文件）
     */
    private static void downloadIfNeeded(String url, String fallbackUrl, File dest, long size, int segments,
                                         Listener l, HttpUtil.CancelCheck cancel) throws Exception {
        downloadIfNeeded(url, fallbackUrl, dest, size, segments, l, cancel, null, null);
    }

    private static void downloadIfNeeded(String url, String fallbackUrl, File dest, long size, int segments,
                                         Listener l, HttpUtil.CancelCheck cancel, String sha1,
                                         String sha256) throws Exception {
        if (dest.isFile() && (size <= 0 || dest.length() == size)
                && (sha1 == null || sha1.isEmpty() || Digest.sha1Matches(dest, sha1))
                && (sha256 == null || sha256.isEmpty() || Digest.sha256Matches(dest, sha256))) {
            return;
        }
        if (dest.isFile() && !dest.delete()) {
            throw new IOException("无法移除校验失败的文件：" + dest.getName());
        }
        l.onStatus("下载 " + dest.getName());
        final Listener fl = l;
        HttpUtil.ProgressCallback pc = new HttpUtil.ProgressCallback() {
            @Override
            public void onProgress(long downloaded, long total) {
                fl.onProgress(downloaded, total);
            }
        };
        boolean hasFallback = fallbackUrl != null && !fallbackUrl.isEmpty() && !fallbackUrl.equals(url);
        String[] candidates = hasFallback ? new String[]{url, fallbackUrl} : new String[]{url, url};
        // 大文件按大小提高分段数：CDN 往往按连接限速，多连接能成倍提速。
        int effectiveSegments = segments;
        if (size >= 32L * 1024 * 1024) {
            effectiveSegments = Math.max(segments, 8);
        } else if (size >= 8L * 1024 * 1024) {
            effectiveSegments = Math.max(segments, 6);
        } else if (size >= 2L * 1024 * 1024) {
            effectiveSegments = Math.max(segments, 4);
        }
        IOException last = null;
        for (int i = 0; i < candidates.length; i++) {
            try {
                FileDownloader.download(candidates[i], dest, effectiveSegments, pc, cancel);
                if (size > 0 && dest.length() != size) {
                    throw new IOException("文件大小不符（" + dest.length() + " ≠ " + size + "）");
                }
                if (sha1 != null && !sha1.isEmpty() && !Digest.sha1Matches(dest, sha1)) {
                    throw new IOException("SHA-1 校验失败：" + dest.getName());
                }
                if (sha256 != null && !sha256.isEmpty() && !Digest.sha256Matches(dest, sha256)) {
                    throw new IOException("SHA-256 校验失败：" + dest.getName());
                }
                return;
            } catch (IOException e) {
                if (cancel != null && cancel.isCancelled()) {
                    throw e;
                }
                last = e;
                dest.delete();
                if (i + 1 < candidates.length) {
                    l.onLog("下载失败：" + dest.getName() + "（" + e.getMessage() + "）"
                            + (hasFallback && i == 0 ? "，改用官方地址重试" : "，正在重试"));
                }
            }
        }
        throw last;
    }


    private static boolean libraryApplies(VersionInfo.Library lib, String os) {
        if (lib.rules.isEmpty()) {
            return true;
        }
        // 与官方启动器一致：最后一个匹配的规则决定 allow/disallow；
        // 例如 {allow} + {disallow osx} 在 osx 上被禁用、其余平台启用。
        boolean allowed = false;
        String arch = osArch();
        for (VersionInfo.Rule r : lib.rules) {
            boolean osMatches = (r.osName == null || r.osName.equals(os))
                    && (r.arch == null || r.arch.equals(arch));
            if (osMatches) {
                allowed = r.allow;
            }
        }
        return allowed;
    }

    private static String mavenPath(VersionInfo.Library lib, String classifier) {
        String[] parts = lib.name.split(":");
        if (parts.length < 3) {
            return null;
        }
        String group = parts[0].replace('.', '/');
        String artifact = parts[1];
        String version = parts[2];
        StringBuilder sb = new StringBuilder(group).append('/').append(artifact).append('/').append(version)
                .append('/').append(artifact).append('-').append(version);
        if (classifier != null) {
            sb.append('-').append(classifier);
        }
        return sb.append(".jar").toString();
    }

    private static String mavenUrl(VersionInfo.Library lib, String classifier, DownloadSource source) {
        String base = lib.customBaseUrl != null ? lib.customBaseUrl : LIBRARIES_BASE;
        if (!base.endsWith("/")) {
            base += "/";
        }
        return source.rewrite(base + mavenPath(lib, classifier));
    }

    /** natives 单个条目上限：LWJGL/OpenAL 这类库正常几 MB，512 MB 足够宽松。 */
    private static final long MAX_NATIVE_BYTES = 512L * 1024 * 1024;

    private static void extractNatives(File jar, File nativesDir, Listener l) throws IOException {
        mkdir(nativesDir);
        ZipFile zip = new ZipFile(jar);
        try {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                if (e.isDirectory()) {
                    continue;
                }
                String name = e.getName();
                if (name.startsWith("META-INF/") || !isNativeFile(name)) {
                    continue;
                }
                if (e.getSize() > MAX_NATIVE_BYTES) {
                    throw new IOException("原生库条目过大：" + name + "（" + e.getSize() + " B）");
                }
                // 取 basename：条目名里的 ../ 或绝对路径不能决定落点
                File out = new File(nativesDir, new File(name).getName());
                if (out.isFile() && out.length() == e.getSize()) {
                    continue;
                }
                InputStream in = zip.getInputStream(e);
                OutputStream os = new FileOutputStream(out);
                try {
                    copy(in, os);
                } finally {
                    os.close();
                    in.close();
                }
            }
        } finally {
            zip.close();
        }
        l.onLog("解压原生库：" + jar.getName());
    }

    /**
     * 把原生库再镜像到 {@code natives/java/}。
     *
     * <p>1.20.5+（含 26.x）的版本 JSON 把 library path 写成
     * {@code -Djava.library.path=${natives_directory}/java}，官方启动器也把 JNI 库解到
     * 这个子目录；只解到 natives 根目录会导致 {@code Failed to locate library: liblwjgl.so}
     * （java.library.path 指向不存在的目录）。这里用硬链接（同盘零拷贝）镜像一份，
     * 老版本多出这个子目录没有任何影响。
     */
    static void mirrorNatives(File nativesDir) {
        File javaDir = new File(nativesDir, "java");
        File[] files = nativesDir.listFiles();
        if (files == null) {
            return;
        }
        if (!javaDir.isDirectory() && !javaDir.mkdirs() && !javaDir.isDirectory()) {
            return;
        }
        for (File file : files) {
            if (!file.isFile() || !isNativeFile(file.getName())) {
                continue;
            }
            File target = new File(javaDir, file.getName());
            if (target.isFile() && target.length() == file.length()) {
                continue;
            }
            try {
                if (target.isFile()) {
                    target.delete();
                }
                if (!FileOps.copyFile(file, target)) {
                    // 镜像失败不阻断启动
                }
            } catch (Throwable ignored) {
                // 镜像失败不阻断启动
            }
        }
    }

    private static boolean isNativeFile(String name) {
        String n = name.toLowerCase();
        return n.endsWith(".dll") || n.endsWith(".so") || n.endsWith(".dylib") || n.endsWith(".jnilib");
    }

    // ---- 资源文件 ----

    private static File downloadAssets(File gameDir, VersionInfo vi, Listener l, HttpUtil.CancelCheck cancel,
                                       DownloadSource source, int segments)
            throws Exception {
        if (vi.assetIndexId == null) {
            return new File(gameDir, "assets");
        }
        File indexesDir = new File(gameDir, "assets" + File.separator + "indexes");
        File indexFile = new File(indexesDir, vi.assetIndexId + ".json");
        if (!indexFile.isFile() || indexFile.length() == 0) {
            if (vi.assetIndexUrl == null || vi.assetIndexUrl.isEmpty()) {
                throw new Exception("缺少资源索引下载地址");
            }
            downloadIfNeeded(source.rewrite(vi.assetIndexUrl), vi.assetIndexUrl, indexFile,
                    vi.assetIndexSize, segments, l, cancel, vi.assetIndexSha1, vi.assetIndexSha256);
        }

        Object root = Json.parse(new String(readFile(indexFile), "UTF-8"));
        Map<String, Object> m = Json.obj(root);
        if (m == null) {
            throw new Exception("资源索引格式错误");
        }
        Map<String, Object> objects = Json.obj(m.get("objects"));
        boolean legacy = "legacy".equals(vi.assetIndexId) || Json.bool(m.get("virtual"), false);

        File assetsRoot = legacy ? new File(gameDir, "assets" + File.separator + "virtual" + File.separator + "legacy")
                : new File(gameDir, "assets");
        File objectsDir = new File(gameDir, "assets" + File.separator + "objects");

        if (objects == null || objects.isEmpty()) {
            return assetsRoot;
        }
        long total = objects.size();
        if (legacy) {
            // 旧版（1.6–1.12 的 legacy 索引）对象数量与新版相当，但之前是逐个串行下载，
            // 在慢网络上会拖到好几分钟。这里同样并发下载对象，再串行做本地虚拟目录复制。
            final Map<String, Long> legacyRels = new java.util.LinkedHashMap<String, Long>();
            final Map<String, String> hashByKey = new java.util.LinkedHashMap<String, String>();
            for (Map.Entry<String, Object> e : objects.entrySet()) {
                Map<String, Object> o = Json.obj(e.getValue());
                String hash = o == null ? null : Json.str(o.get("hash"));
                if (hash == null || hash.length() < 2) {
                    continue;
                }
                long size = o == null ? 0 : Json.lng(o.get("size"), 0);
                String rel = hash.substring(0, 2) + "/" + hash;
                if (!legacyRels.containsKey(rel)) {
                    legacyRels.put(rel, size);
                }
                hashByKey.put(e.getKey(), hash);
            }
            java.util.List<BulkDownload.Item> items = new java.util.ArrayList<BulkDownload.Item>();
            for (Map.Entry<String, Long> e : legacyRels.entrySet()) {
                String rel = e.getKey();
                String official = RESOURCES_BASE + rel;
                BulkDownload.Item item = new BulkDownload.Item(source.rewrite(official),
                        new File(objectsDir, rel), e.getValue(),
                        rel.substring(rel.indexOf('/') + 1));
                item.fallbackUrl = official;
                item.label = rel;
                items.add(item);
            }
            BulkDownload.fetch(items, Math.max(4, Math.min(16, segments > 1 ? segments : 8)),
                    new HttpUtil.ProgressCallback() {
                        @Override
                        public void onProgress(long done, long total) {
                            l.onProgress(done, total);
                        }
                    }, cancel);
            long done = 0;
            for (Map.Entry<String, String> e : hashByKey.entrySet()) {
                if (cancel != null && cancel.isCancelled()) {
                    throw new IOException("已取消");
                }
                String key = e.getKey();
                String hash = e.getValue();
                File objFile = new File(objectsDir, hash.substring(0, 2) + "/" + hash);
                File virtualFile = new File(assetsRoot, key);
                if (!virtualFile.isFile() && objFile.isFile()) {
                    mkdir(virtualFile.getParentFile());
                    copyFile(objFile, virtualFile);
                }
                done++;
                l.onProgress(done, total);
            }
            l.onLog("已生成 legacy 虚拟资源目录：" + hashByKey.size() + " 个文件");
            return assetsRoot;
        }

        // 现代资源对象按 hash 去重后并发下载；单文件很小，逐文件分段反而更慢。
        final Map<String, Long> rels = new java.util.LinkedHashMap<String, Long>();
        for (Map.Entry<String, Object> e : objects.entrySet()) {
            Map<String, Object> o = Json.obj(e.getValue());
            String hash = o == null ? null : Json.str(o.get("hash"));
            if (hash == null || hash.length() < 2) {
                continue;
            }
            long size = o == null ? 0 : Json.lng(o.get("size"), 0);
            String rel = hash.substring(0, 2) + "/" + hash;
            if (!rels.containsKey(rel)) {
                rels.put(rel, size);
            }
        }
        final java.util.concurrent.atomic.AtomicLong done = new java.util.concurrent.atomic.AtomicLong();
        final java.util.concurrent.atomic.AtomicReference<IOException> failure =
                new java.util.concurrent.atomic.AtomicReference<IOException>();
        final java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors
                .newFixedThreadPool(Math.max(4, Math.min(16, segments > 1 ? segments : 8)));
        try {
            for (Map.Entry<String, Long> e : rels.entrySet()) {
                final String rel = e.getKey();
                final long size = e.getValue();
                pool.submit(new Runnable() {
                    @Override
                    public void run() {
                        if (failure.get() != null || (cancel != null && cancel.isCancelled())) {
                            return;
                        }
                        File objFile = new File(objectsDir, rel);
                        try {
                            if (!objFile.isFile() || (size > 0 && objFile.length() != size)) {
                                downloadAssetObject(rel, objFile, size, source, cancel);
                            }
                            l.onProgress(done.incrementAndGet(), rels.size());
                        } catch (IOException ex) {
                            failure.compareAndSet(null, ex);
                        }
                    }
                });
            }
            pool.shutdown();
            while (!pool.awaitTermination(200, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                if (cancel != null && cancel.isCancelled()) {
                    pool.shutdownNow();
                    throw new IOException("已取消");
                }
            }
        } catch (InterruptedException ex) {
            pool.shutdownNow();
            Thread.currentThread().interrupt();
            throw new IOException("资源下载被中断", ex);
        }
        IOException error = failure.get();
        if (error != null) {
            throw error;
        }
        return assetsRoot;
    }

    // ---- 命令构建 ----

    /**
     * 追加每实例的自定义 JVM 参数（例如 GTNH 的 -XX:+UseG1GC -Xmx4G）。
     *
     * <p>走 {@link JvmArgs#sanitize}：指向不存在文件的 -javaagent、Java 9+ 才有的 GC 参数、
     * 以及本该放在游戏参数里的 {@code -Dxxx} 都会被处理掉——这正是
     * {@code Missing required option(s) ['userProperties']} 的根因。
     */
    private static void addExtraJvmArgs(Config cfg, List<String> cmd) {
        if (cfg == null || cfg.extraJvmArgs == null || cfg.extraJvmArgs.trim().isEmpty()) {
            return;
        }
        JvmArgs.Result cleaned = JvmArgs.sanitize(cfg.extraJvmArgs, cfg.mcVersion);
        for (String part : JvmArgs.split(cleaned.jvm)) {
            cmd.add(part);
        }
    }

    /**
     * 只做「清理 + 挪位」，不产出命令行：让调用方在 buildCommand 之前就知道
     * 哪些参数被纠正了（写进日志/界面），并把被挪出来的 -D 项并入游戏参数。
     */
    public static JvmArgs.Result prependExtraJvmArgs(Config cfg) {
        JvmArgs.Result cleaned = new JvmArgs.Result();
        if (cfg == null) {
            return cleaned;
        }
        cleaned = JvmArgs.sanitize(cfg.extraJvmArgs, cfg.mcVersion);
        cfg.extraJvmArgs = cleaned.jvm;
        if (!cleaned.game.isEmpty()) {
            String merged = cfg.extraGameArgs == null ? "" : cfg.extraGameArgs.trim();
            cfg.extraGameArgs = (merged + " " + cleaned.game).trim();
        }
        return cleaned;
    }

    /** 追加每实例自定义游戏参数（在游戏参数末尾，放在 -- 之后 Minecraft 才认）。 */
    private static void addExtraGameArgs(Config cfg, List<String> cmd) {
        if (cfg == null || cfg.extraGameArgs == null || cfg.extraGameArgs.trim().isEmpty()) {
            return;
        }
        for (String part : JvmArgs.split(cfg.extraGameArgs)) {
            cmd.add(part);
        }
    }

    private static List<String> buildCommand(Config cfg, VersionInfo vi, List<File> classpath,
                                             File nativesDir, File assetsRoot) {
        List<String> cmd = new ArrayList<String>();
        cmd.add(javaExecutable(cfg.javaPath));
        cmd.add("-Xmx" + cfg.memoryMB + "M");
        addExtraJvmArgs(cfg, cmd);
        addAuthlibAgent(cfg, cmd);

        Map<String, String> tokens = buildTokens(cfg, vi.id, vi.assetIndexId, assetsRoot);
        Map<String, Boolean> features = defaultFeatures();

        if (vi.jvmArguments != null || vi.gameArguments != null) {
            // 1.13+ 参数对象：-cp / -Djava.library.path 已内联于 jvm 参数。
            String cp = joinClasspath(classpath);
            for (String a : resolveArguments(vi.jvmArguments, tokens, features)) {
                cmd.add(a.replace("${classpath}", cp)
                        .replace("${natives_directory}", nativesDir.getAbsolutePath()));
            }
            cmd.add(vi.mainClass);
            for (String a : resolveArguments(vi.gameArguments, tokens, features)) {
                cmd.add(a);
            }
        } else {
            // 旧版 minecraftArguments 字符串参数。
            cmd.add("-Djava.library.path=" + nativesDir.getAbsolutePath());
            cmd.add("-cp");
            cmd.add(joinClasspath(classpath));
            cmd.add(vi.mainClass);
            for (String a : splitArguments(substitute(vi.minecraftArguments, tokens))) {
                cmd.add(a);
            }
        }
        addExtraGameArgs(cfg, cmd);
        return repairLegacyAuthArgs(cmd, cfg);
    }

    /**
     * 保证游戏参数里一定带 {@code --userProperties}。
     *
     * <p>1.7.10 / 1.12.2 这类老版本一旦缺这个参数，客户端会抛
     * {@code MissingRequiredOptionException: Missing required option(s) ['userProperties']}，
     * 看起来像「莫名其妙启动失败」。补全动作写进启动日志，玩家能在日志里看到原因。
     */
    private static List<String> repairLegacyAuthArgs(List<String> cmd, Config cfg) {
        if (cmd == null || cmd.isEmpty()) {
            return cmd;
        }
        int mainAt = -1;
        for (int i = 1; i < cmd.size(); i++) {
            String arg = cmd.get(i);
            String prev = cmd.get(i - 1);
            boolean afterClasspath = "-cp".equals(prev) || "-classpath".equals(prev)
                    || (prev != null && prev.indexOf(File.pathSeparatorChar) >= 0
                    && prev.contains(".jar"));
            if (afterClasspath && arg.indexOf('.') > 0 && !arg.startsWith("-")
                    && !arg.endsWith(".jar")) {
                mainAt = i;
                break;
            }
        }
        if (mainAt < 0) {
            return cmd;
        }
        for (int i = mainAt; i < cmd.size(); i++) {
            if ("--userProperties".equals(cmd.get(i))) {
                return cmd;
            }
        }
        cmd.add("--userProperties");
        cmd.add("{}");
        if (cfg.launchLog != null) {
            cfg.launchLog.add("启动参数缺少 --userProperties，已自动补全"
                    + "（常见于老版本 / 第三方整合包的参数表）");
        }
        return cmd;
    }

    private static Map<String, String> buildTokens(Config cfg, String versionId, String assetIndexId,
                                                   File assetsRoot) {
        Map<String, String> t = new LinkedHashMap<String, String>();
        AuthResult a = cfg.auth;
        t.put("auth_player_name", a == null ? "" : a.playerName);
        t.put("auth_uuid", a == null ? "" : a.uuid);
        t.put("auth_access_token", a == null ? "" : a.accessToken);
        t.put("auth_session", a == null ? "" : a.legacySession());
        t.put("user_properties", a == null ? "[]" : a.userPropertiesJson());
        t.put("user_type", a == null ? "mojang" : a.userType);
        t.put("version_name", versionId == null ? "" : versionId);
        t.put("version_type", cfg.versionType);
        t.put("game_directory", gameDirectory(cfg).getAbsolutePath());
        t.put("assets_root", assetsRoot.getAbsolutePath());
        t.put("assets_index_name", assetIndexId == null ? "" : assetIndexId);
        // 1.6 及更早的版本用 ${game_assets}：官方启动器指向 legacy 虚拟资源目录
        File legacyAssets = new File(assetsRoot, "virtual" + File.separator + "legacy");
        t.put("game_assets", legacyAssets.isDirectory()
                ? legacyAssets.getAbsolutePath() : assetsRoot.getAbsolutePath());
        t.put("launcher_name", LAUNCHER_NAME);
        t.put("launcher_version", LAUNCHER_VERSION);
        t.put("classpath_separator", File.pathSeparator);
        // Forge/NeoForge 1.17+ 的 jvm 参数使用 ${library_directory}
        t.put("library_directory", new File(cfg.gameDir, "libraries").getAbsolutePath());
        t.put("resolution_width", "854");
        t.put("resolution_height", "480");
        // 1.20.5+ / 26.x 新增的启动参数占位符，缺失会导致游戏拿到字面量 ${...}。
        t.put("clientid", a == null || a.clientId == null ? "" : a.clientId);
        t.put("auth_xuid", a == null || a.xuid == null ? "" : a.xuid);
        t.put("quickPlayPath", "");
        t.put("quickPlaySingleplayer", "");
        t.put("quickPlayMultiplayer", "");
        t.put("quickPlayRealms", "");
        return t;
    }

    private static Map<String, Boolean> defaultFeatures() {
        Map<String, Boolean> f = new LinkedHashMap<String, Boolean>();
        f.put("is_demo_user", Boolean.FALSE);
        f.put("has_custom_resolution", Boolean.FALSE);
        f.put("is_quick_play_singleplayer", Boolean.FALSE);
        f.put("is_quick_play_multiplayer", Boolean.FALSE);
        f.put("is_quick_play_realms", Boolean.FALSE);
        return f;
    }

    /** 解析 1.13+ 参数列表：字符串直接代入，条件对象按 rules 判定后取值。 */
    private static List<String> resolveArguments(List<Object> args, Map<String, String> tokens,
                                                 Map<String, Boolean> features) {
        List<String> out = new ArrayList<String>();
        if (args == null) {
            return out;
        }
        for (Object o : args) {
            if (o instanceof String) {
                out.add(substitute((String) o, tokens));
                continue;
            }
            Map<String, Object> m = Json.obj(o);
            if (m == null) {
                continue;
            }
            List<Object> rules = Json.list(m.get("rules"));
            if (rules != null && !rulesPass(rules, features)) {
                continue;
            }
            Object value = m.get("value");
            if (value instanceof String) {
                out.add(substitute((String) value, tokens));
            } else {
                List<Object> values = Json.list(value);
                if (values != null) {
                    for (Object v : values) {
                        if (v instanceof String) {
                            out.add(substitute((String) v, tokens));
                        }
                    }
                }
            }
        }
        return out;
    }

    private static boolean rulesPass(List<Object> rules, Map<String, Boolean> features) {
        if (rules == null || rules.isEmpty()) {
            return true;
        }
        // 最后一个匹配的规则决定 allow/disallow（与官方启动器一致）。
        boolean allowed = false;
        for (Object o : rules) {
            Map<String, Object> rule = Json.obj(o);
            if (rule == null) {
                continue;
            }
            if (ruleMatches(rule, features)) {
                allowed = "allow".equals(Json.str(rule.get("action"), "allow"));
            }
        }
        return allowed;
    }

    private static boolean ruleMatches(Map<String, Object> rule, Map<String, Boolean> features) {
        Map<String, Object> osC = Json.obj(rule.get("os"));
        if (osC != null) {
            String name = Json.str(osC.get("name"));
            if (name != null && !name.equals(osName())) {
                return false;
            }
            // 26.x 起大量参数带 arch 规则（如 x86 才加 -Xss1M），必须按位数判定。
            String arch = Json.str(osC.get("arch"));
            if (arch != null && !arch.equals(osArch())) {
                return false;
            }
        }
        Map<String, Object> feat = Json.obj(rule.get("features"));
        if (feat != null) {
            for (Map.Entry<String, Object> e : feat.entrySet()) {
                Boolean expected = e.getValue() instanceof Boolean ? (Boolean) e.getValue() : null;
                Boolean actual = features.get(e.getKey());
                if (expected == null || actual == null || !expected.equals(actual)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static String substitute(String template, Map<String, String> tokens) {
        if (template == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(template.length() + 16);
        int i = 0;
        while (i < template.length()) {
            int idx = template.indexOf("${", i);
            if (idx < 0) {
                sb.append(template.substring(i));
                break;
            }
            sb.append(template, i, idx);
            int end = template.indexOf('}', idx + 2);
            if (end < 0) {
                sb.append(template.substring(idx));
                break;
            }
            String key = template.substring(idx + 2, end);
            String val = tokens.get(key);
            sb.append(val != null ? val : template.substring(idx, end + 1));
            i = end + 1;
        }
        return sb.toString();
    }

    private static List<String> splitArguments(String args) {
        List<String> out = new ArrayList<String>();
        if (args == null) {
            return out;
        }
        StringBuilder cur = new StringBuilder();
        boolean inQuote = false;
        for (int i = 0; i < args.length(); i++) {
            char c = args.charAt(i);
            if (c == '"') {
                inQuote = !inQuote;
            } else if (c == ' ' && !inQuote) {
                if (cur.length() > 0) {
                    out.add(cur.toString());
                    cur.setLength(0);
                }
            } else {
                cur.append(c);
            }
        }
        if (cur.length() > 0) {
            out.add(cur.toString());
        }
        return out;
    }

    private static String joinClasspath(List<File> classpath) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < classpath.size(); i++) {
            if (i > 0) {
                sb.append(File.pathSeparatorChar);
            }
            sb.append(classpath.get(i).getAbsolutePath());
        }
        return sb.toString();
    }

    /** 启动器捕获的游戏运行日志位置（在启动器数据目录，不在 .minecraft 内）。 */
    public static File gameLogFile() {
        return new File(Paths.logs(), "mclauncher-game.log");
    }

    /**
     * 最近一次启动的游戏日志文本（末尾最多 {@code maxBytes}），供报错分析使用。
     *
     * <p>启动器自己写的 {@code mclauncher-game.log} 会附带本次命令行，任何新文件都能读到；
     * 若玩家是手动运行旧日志包，则回退读游戏目录的 {@code logs/latest.log}。
     */
    public static String recentGameLog(Config cfg, int maxBytes) {
        StringBuilder sb = new StringBuilder();
        File own = gameLogFile();
        if (own.isFile()) {
            sb.append(readTail(own, maxBytes));
        }
        File dir = cfg == null ? new File(".") : gameDirectory(cfg);
        File latest = new File(new File(dir, "logs"), "latest.log");
        if (sb.length() == 0 && latest.isFile()) {
            sb.append(readTail(latest, maxBytes));
        }
        return sb.toString();
    }

    /** 读取文件末尾若干字节（按 UTF-8 解码）。 */
    public static String readTail(File file, int maxBytes) {
        if (file == null || !file.isFile()) {
            return "";
        }
        java.io.RandomAccessFile raf = null;
        try {
            raf = new java.io.RandomAccessFile(file, "r");
            long length = raf.length();
            long skip = Math.max(0, length - Math.max(1024, maxBytes));
            raf.seek(skip);
            byte[] bytes = new byte[(int) (length - skip)];
            raf.readFully(bytes);
            return new String(bytes, java.nio.charset.Charset.forName("UTF-8"));
        } catch (IOException e) {
            return "";
        } finally {
            if (raf != null) {
                try {
                    raf.close();
                } catch (IOException ignored) {
                    // 关闭失败不影响分析
                }
            }
        }
    }

    /** 实际当作游戏目录的路径：整合包实例目录优先。 */
    public static File gameDirectory(Config cfg) {
        if (cfg == null) {
            return new File(".");
        }
        if (cfg.instanceDir != null) {
            if (!cfg.instanceDir.isDirectory()) {
                cfg.instanceDir.mkdirs();
            }
            return cfg.instanceDir;
        }
        return cfg.gameDir;
    }

    /** 规则里的 arch 取值：x86 / x86_64 / arm64。 */
    static String osArch() {
        String arch = System.getProperty("os.arch", "").toLowerCase();
        if (arch.contains("aarch64") || arch.contains("arm64")) {
            return "arm64";
        }
        if (arch.equals("x86") || arch.equals("i386") || arch.equals("i486")
                || arch.equals("i586") || arch.equals("i686") || arch.equals("x86_32")) {
            return "x86";
        }
        if (arch.contains("arm")) {
            return "arm32";
        }
        return "x86_64";
    }

    private static String javaExecutable(String configured) {
        String path;
        if (configured != null && !configured.trim().isEmpty()) {
            path = configured.trim();
        } else {
            String home = System.getProperty("java.home");
            String name = isWindows() ? "java.exe" : "java";
            path = new File(new File(home, "bin"), name).getAbsolutePath();
        }
        // Windows 上启动游戏用 javaw，避免额外控制台窗口；探测/安装器仍使用 java.exe。
        if (isWindows() && path.toLowerCase().endsWith("java.exe")) {
            File javaw = new File(new File(path).getParentFile(), "javaw.exe");
            if (javaw.isFile()) {
                return javaw.getAbsolutePath();
            }
        }
        return path;
    }

    // ---- 进程启动 ----

    private static LaunchHandle launchProcess(Config cfg, List<String> cmd, Listener l) throws IOException {
        StringBuilder sb = new StringBuilder();
        for (String a : cmd) {
            sb.append(a).append(' ');
        }
        for (String arg : cmd) {
            if (arg.contains("${")) {
                l.onLog("注意：启动参数存在未解析占位符：" + arg);
            }
        }
        l.onLog("启动命令：");
        l.onLog(sb.toString());

        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(gameDirectory(cfg));
        pb.redirectErrorStream(true);
        final Process p = pb.start();
        final LaunchHandle handle = new LaunchHandle(p, sb.toString(), gameDirectory(cfg));
        l.onStatus("游戏已启动");

        final InputStream gameOut = p.getInputStream();
        Thread reader = new Thread(new Runnable() {
            @Override
            public void run() {
                // 逐行解码：UTF-8 与系统代码页（GBK）混用的机器上都不会乱码。
                java.io.ByteArrayOutputStream line = new java.io.ByteArrayOutputStream();
                try {
                    int b;
                    while ((b = gameOut.read()) >= 0) {
                        if (b == '\n') {
                            emit(line.toByteArray());
                            line.reset();
                        } else if (b != '\r') {
                            line.write(b);
                        }
                    }
                    if (line.size() > 0) {
                        emit(line.toByteArray());
                    }
                } catch (IOException e) {
                    handle.append("（游戏输出流已关闭）");
                } finally {
                    try {
                        gameOut.close();
                    } catch (IOException ignored) {
                        // 忽略。
                    }
                }
            }

            private void emit(byte[] bytes) {
                String text = com.forgottenmelody.util.Text.decodeLine(bytes, 0, bytes.length);
                handle.append(text);
                l.onLog(text);
            }
        }, "game-log-reader");
        reader.setDaemon(true);
        reader.start();

        Thread waiter = new Thread(new Runnable() {
            @Override
            public void run() {
                int code;
                try {
                    code = p.waitFor();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    code = -1;
                }
                handle.finish(code);
                l.onStatus(code == 0 ? "游戏已退出" : "游戏已退出（代码 " + code + "）");
            }
        }, "game-exit-waiter");
        waiter.setDaemon(true);
        waiter.start();
        return handle;
    }

    /** 游戏进程句柄：保留最后若干行日志，可随时结束进程。 */
    public static final class LaunchHandle {
        public interface ExitListener {
            void onExit(int exitCode, LaunchHandle handle);
        }

        private final Process process;
        private final String commandLine;
        private final Writer logWriter;
        private final List<String> tail = Collections.synchronizedList(new ArrayList<String>());
        private final Object lock = new Object();

        private volatile boolean finished;
        private volatile int exitCode = Integer.MIN_VALUE;
        private ExitListener exitListener;

        LaunchHandle(Process process, String commandLine, File gameDir) {
            this.process = process;
            this.commandLine = commandLine;
            Writer writer = null;
            try {
                // 写到启动器自己的日志目录：.minecraft/logs 只应包含游戏本身的日志。
                File logs = Paths.logs();
                writer = new BufferedWriter(new OutputStreamWriter(
                        new FileOutputStream(gameLogFile(), true), StandardCharsets.UTF_8));
                writer.write("\n===== 启动 " + new java.util.Date() + " =====\n");
                writer.write(commandLine);
                writer.write("\n");
                writer.flush();
            } catch (IOException e) {
                writer = null;
            }
            this.logWriter = writer;
        }

        public boolean isRunning() {
            return !finished && process.isAlive();
        }

        public int exitCode() {
            return exitCode;
        }

        public String commandLine() {
            return commandLine;
        }

        /** 结束游戏进程（先正常结束，3 秒后强制结束）。 */
        public void stop() {
            if (!isRunning()) {
                return;
            }
            try {
                process.destroy();
                if (!process.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)) {
                    process.destroyForcibly();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                process.destroyForcibly();
            }
        }

        /** 最近 n 行输出，用于异常退出时定位问题。 */
        public List<String> tail(int n) {
            synchronized (tail) {
                int from = Math.max(0, tail.size() - Math.max(1, n));
                return new ArrayList<String>(tail.subList(from, tail.size()));
            }
        }

        public void setExitListener(ExitListener listener) {
            boolean notifyNow;
            int code;
            synchronized (lock) {
                this.exitListener = listener;
                notifyNow = finished;
                code = exitCode;
            }
            if (notifyNow && listener != null) {
                listener.onExit(code, this);
            }
        }

        void append(String line) {
            String text = line == null ? "" : line;
            synchronized (tail) {
                tail.add(text);
                while (tail.size() > 500) {
                    tail.remove(0);
                }
            }
            if (logWriter != null) {
                try {
                    logWriter.write(text);
                    logWriter.write("\n");
                } catch (IOException ignored) {
                    // 日志写失败不影响游戏。
                }
            }
        }

        void finish(int code) {
            exitCode = code;
            finished = true;
            if (logWriter != null) {
                try {
                    logWriter.write("===== 退出码 " + code + " =====\n");
                    logWriter.flush();
                    logWriter.close();
                } catch (IOException ignored) {
                    // 忽略。
                }
            }
            ExitListener listener;
            synchronized (lock) {
                listener = exitListener;
            }
            if (listener != null) {
                listener.onExit(code, this);
            }
        }
    }

    // ---- 工具 ----

    private static void mkdir(File dir) {
        if (dir != null && !dir.isDirectory()) {
            dir.mkdirs();
        }
    }

    private static byte[] readFile(File f) throws IOException {
        InputStream in = new FileInputStream(f);
        try {
            byte[] buf = new byte[8192];
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } finally {
            in.close();
        }
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
        }
    }

    private static void copyFile(File from, File to) throws IOException {
        InputStream in = new FileInputStream(from);
        OutputStream out = new FileOutputStream(to);
        try {
            copy(in, out);
        } finally {
            out.close();
            in.close();
        }
    }
}
