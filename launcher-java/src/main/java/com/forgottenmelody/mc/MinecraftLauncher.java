package com.forgottenmelody.mc;

import com.forgottenmelody.auth.AuthResult;
import com.forgottenmelody.download.FileDownloader;
import com.forgottenmelody.download.HttpUtil;
import com.forgottenmelody.download.NativeCore;
import com.forgottenmelody.util.Json;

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
    public static final String LAUNCHER_VERSION = "5.31";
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
    public static List<String> scanIncompleteVersions(File gameDir) {
        List<String> result = new ArrayList<String>();
        File versionsDir = new File(gameDir, "versions");
        File[] dirs = versionsDir.listFiles();
        if (dirs == null) {
            return result;
        }
        for (File d : dirs) {
            if (!d.isDirectory() || new File(d, d.getName() + ".json").isFile()) {
                continue;
            }
            File[] files = d.listFiles();
            if (files == null || files.length == 0) {
                continue;
            }
            result.add(d.getName());
        }
        java.util.Collections.sort(result);
        return result;
    }

    public static List<String> scanLocalVersions(File gameDir) {
        List<String> result = new ArrayList<String>();
        final Map<String, String> released = new LinkedHashMap<String, String>();
        File versionsDir = new File(gameDir, "versions");
        if (!versionsDir.isDirectory()) {
            return result;
        }
        File[] dirs = versionsDir.listFiles();
        if (dirs == null) {
            return result;
        }
        for (File d : dirs) {
            File json = new File(d, d.getName() + ".json");
            if (!d.isDirectory() || !json.isFile()) {
                continue;
            }
            String id = d.getName();
            result.add(id);
            String key = "";
            try {
                byte[] bytes = java.nio.file.Files.readAllBytes(json.toPath());
                Map<String, Object> m = Json.obj(Json.parse(new String(bytes, "UTF-8")));
                if (m != null) {
                    key = Json.str(m.get("releaseTime"), Json.str(m.get("time"), ""));
                }
            } catch (Exception ignored) {
                // 损坏的版本 JSON 仍可列出，只影响排序。
            }
            released.put(id, key == null ? "" : key);
        }
        java.util.Collections.sort(result, new java.util.Comparator<String>() {
            @Override
            public int compare(String a, String b) {
                String ka = released.get(a);
                String kb = released.get(b);
                int byTime = (kb == null ? "" : kb).compareTo(ka == null ? "" : ka);
                return byTime != 0 ? byTime : b.compareToIgnoreCase(a);
            }
        });
        return result;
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
        return launchProcess(cfg, p.command, listener);
    }

    /**
     * 只下载/安装所选版本（客户端、运行库、原生库、资源），不启动游戏。
     *
     * <p>「下载游戏版本」功能即调用此方法；与 {@link #launch} 共用同一条下载链路，
     * 下载完成后可直接启动。
     */
    public static Prepared prepare(Config cfg, Listener listener, HttpUtil.CancelCheck cancel) throws Exception {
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
        List<String> cmd = buildCommandFromCore(cfg, result, classpath, nativesDir, assetsRoot);
        listener.onLog("版本已就绪：" + id);
        return new Prepared(id, cmd, nativesDir, assetsRoot);
    }

    /** Rust 结果 JSON → 可执行命令行（令牌替换仍复用 Java 侧逻辑）。 */
    private static List<String> buildCommandFromCore(Config cfg, Map<String, Object> result,
                                                     List<File> classpath, File nativesDir, File assetsRoot) {
        List<String> cmd = new ArrayList<String>();
        cmd.add(javaExecutable(cfg.javaPath));
        cmd.add("-Xmx" + cfg.memoryMB + "M");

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
        return cmd;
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

        // 4. 资源文件
        File assetsRoot = downloadAssets(gameDir, vi, listener, cancel, cfg.source, cfg.segments);

        // 5. 构建命令
        List<String> cmd = buildCommand(cfg, vi, classpath, nativesDir, assetsRoot);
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
        String json = readLocalVersion(versionsDir, id);
        List<VersionManifest.Entry> entries = null;
        if (json == null) {
            entries = VersionManifest.fetch(true, source);
            VersionManifest.Entry entry = VersionManifest.find(entries, id);
            if (entry == null) {
                throw new Exception("找不到版本：" + id);
            }
            String jsonUrl = source.versionJsonUrl(id);
            json = HttpUtil.getString(jsonUrl != null ? jsonUrl : entry.url);
            persistVersion(versionsDir, id, json);
        }
        VersionInfo vi = VersionInfo.parse(json);
        if (vi.inheritsFrom != null && !vi.inheritsFrom.isEmpty()) {
            String parentJson = readLocalVersion(versionsDir, vi.inheritsFrom);
            if (parentJson == null) {
                if (entries == null) {
                    entries = VersionManifest.fetch(true, source);
                }
                VersionManifest.Entry parentEntry = VersionManifest.find(entries, vi.inheritsFrom);
                if (parentEntry != null) {
                    String jsonUrl = source.versionJsonUrl(vi.inheritsFrom);
                    parentJson = HttpUtil.getString(jsonUrl != null ? jsonUrl : parentEntry.url);
                    persistVersion(versionsDir, vi.inheritsFrom, parentJson);
                }
            }
            if (parentJson != null) {
                vi.merge(VersionInfo.parse(parentJson));
            }
        }
        return vi;
    }

    /** 下载到的版本 JSON 落盘，使其成为「已安装版本」。 */
    private static void persistVersion(File versionsDir, String id, String json) {
        try {
            File dir = new File(versionsDir, id);
            dir.mkdirs();
            java.io.FileOutputStream out = new java.io.FileOutputStream(new File(dir, id + ".json"));
            try {
                out.write(json.getBytes("UTF-8"));
            } finally {
                out.close();
            }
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
        if (ownJar.isFile() && (vi.clientSize <= 0 || ownJar.length() == vi.clientSize)) {
            l.onLog("客户端已存在：" + vi.jarName);
            return;
        }
        if (vi.clientUrl == null || vi.clientUrl.isEmpty()) {
            // 整合包/组合版本（如 Forge + OptiFine）沿用父版本的客户端 jar。
            File inherited = findClientJar(versionsDir, vi.id, 0);
            if (inherited != null && inherited.isFile()) {
                l.onLog("使用继承的客户端：" + inherited.getParentFile().getName()
                        + "/" + inherited.getName());
                return;
            }
            throw new Exception("该版本没有可用的客户端下载地址，请手动放置 " + vi.jarName);
        }
        downloadIfNeeded(source.rewrite(vi.clientUrl), vi.clientUrl, ownJar, vi.clientSize,
                segments, l, cancel);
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
        List<File> classpath = new ArrayList<File>();
        String os = osName();
        for (VersionInfo.Library lib : vi.libraries) {
            if (!libraryApplies(lib, os)) {
                continue;
            }
            // 新版 natives：classifier 直接位于 name 第 4 段（如 lwjgl:...:3.3.1:natives-linux），
            // 构件本身即 natives jar（downloads.artifact），需解压而非加入 classpath。
            String nameClassifier = classifierFromName(lib.name);
            boolean modernNatives = nameClassifier != null && nameClassifier.startsWith("natives-");
            if (!lib.natives.isEmpty()) {
                // 旧版 natives：classifiers 形式（1.6–1.18）。
                // 1.7.10 的 twitch-platform 等用 ${arch} 表示 32/64 位，必须先替换，
                // 否则会去下载一个不存在的 `${arch}` 文件名并无限重试。
                String classifierKey = nativeClassifierName(lib.natives.get(os), x64);
                if (classifierKey == null) {
                    continue;
                }
                if (classifierKey.contains("${")) {
                    // 未知占位符：跳过而不是去下载一个不存在的文件名（会一直重试）。
                    l.onLog("跳过无法解析的原生库分类器：" + classifierKey + "（" + lib.name + "）");
                    continue;
                }
                VersionInfo.Download d = lib.classifiers.get(classifierKey);
                String path = (d != null && d.path != null) ? d.path : mavenPath(lib, classifierKey);
                String official = (d != null && d.url != null) ? d.url : mavenUrl(lib, classifierKey, DownloadSources.OFFICIAL);
                String url = (d != null && d.url != null) ? source.rewrite(d.url) : mavenUrl(lib, classifierKey, source);
                long size = d != null ? d.size : 0;
                File jar = new File(libDir, path);
                downloadIfNeeded(url, official, jar, size, segments, l, cancel);
                extractNatives(jar, nativesDir, l);
                // 部分旧版库（如 lwjgl-platform）同时声明了一个占位主构件，
                // 官方启动器会下载它；补上以免完整性校验误报。
                if (lib.artifactPath != null || lib.artifactUrl != null) {
                    String mainPath = lib.artifactPath != null ? lib.artifactPath : mavenPath(lib, null);
                    String mainOfficial = lib.artifactUrl != null ? lib.artifactUrl
                            : mavenUrl(lib, null, DownloadSources.OFFICIAL);
                    String mainUrl = lib.artifactUrl != null ? source.rewrite(lib.artifactUrl)
                            : mavenUrl(lib, null, source);
                    if (mainPath != null) {
                        downloadIfNeeded(mainUrl, mainOfficial, new File(libDir, mainPath),
                                lib.artifactSize, segments, l, cancel);
                    }
                }
            } else if (modernNatives) {
                String path = lib.artifactPath != null ? lib.artifactPath : mavenPath(lib, nameClassifier);
                String official = lib.artifactUrl != null ? lib.artifactUrl : mavenUrl(lib, nameClassifier, DownloadSources.OFFICIAL);
                String url = lib.artifactUrl != null ? source.rewrite(lib.artifactUrl) : mavenUrl(lib, nameClassifier, source);
                File jar = new File(libDir, path);
                downloadIfNeeded(url, official, jar, lib.artifactSize, segments, l, cancel);
                extractNatives(jar, nativesDir, l);
            } else {
                String path = lib.artifactPath != null ? lib.artifactPath : mavenPath(lib, null);
                String official = lib.artifactUrl != null ? lib.artifactUrl : mavenUrl(lib, null, DownloadSources.OFFICIAL);
                String url = lib.artifactUrl != null ? source.rewrite(lib.artifactUrl) : mavenUrl(lib, null, source);
                File jar = new File(libDir, path);
                downloadIfNeeded(url, official, jar, lib.artifactSize, segments, l, cancel);
                classpath.add(jar);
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
        if (dest.isFile() && (size <= 0 || dest.length() == size)) {
            return;
        }
        if (dest.isFile()) {
            dest.delete();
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
        IOException last = null;
        for (int i = 0; i < candidates.length; i++) {
            try {
                FileDownloader.download(candidates[i], dest, segments, pc, cancel);
                if (size > 0 && dest.length() != size) {
                    throw new IOException("文件大小不符（" + dest.length() + " ≠ " + size + "）");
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
                    vi.assetIndexSize, segments, l, cancel);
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
            // legacy 资源需要按 key 复制到虚拟目录，顺序处理即可（数量很少）。
            long done = 0;
            for (Map.Entry<String, Object> e : objects.entrySet()) {
                if (cancel != null && cancel.isCancelled()) {
                    throw new IOException("已取消");
                }
                String key = e.getKey();
                Map<String, Object> o = Json.obj(e.getValue());
                String hash = o == null ? null : Json.str(o.get("hash"));
                if (hash == null || hash.length() < 2) {
                    done++;
                    continue;
                }
                long size = o == null ? 0 : Json.lng(o.get("size"), 0);
                String rel = hash.substring(0, 2) + "/" + hash;
                File objFile = new File(objectsDir, rel);
                if (!objFile.isFile() || (size > 0 && objFile.length() != size)) {
                    downloadAssetObject(rel, objFile, size, source, cancel);
                }
                File virtualFile = new File(assetsRoot, key);
                if (!virtualFile.isFile()) {
                    mkdir(virtualFile.getParentFile());
                    copyFile(objFile, virtualFile);
                }
                done++;
                l.onProgress(done, total);
            }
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

    private static List<String> buildCommand(Config cfg, VersionInfo vi, List<File> classpath,
                                             File nativesDir, File assetsRoot) {
        List<String> cmd = new ArrayList<String>();
        cmd.add(javaExecutable(cfg.javaPath));
        cmd.add("-Xmx" + cfg.memoryMB + "M");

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

        final BufferedReader br = new BufferedReader(
                new InputStreamReader(p.getInputStream(), outputCharset()));
        Thread reader = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String line;
                    while ((line = br.readLine()) != null) {
                        handle.append(line);
                        l.onLog(line);
                    }
                } catch (IOException e) {
                    handle.append("（游戏输出流已关闭）");
                } finally {
                    try {
                        br.close();
                    } catch (IOException ignored) {
                        // 忽略。
                    }
                }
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

    /**
     * 游戏输出编码：Windows 上 Minecraft 走系统代码页（中文系统为 GBK），
     * 直接按 UTF-8 读会出现乱码，导致日志无法定位启动问题。
     */
    private static Charset outputCharset() {
        if (!isWindows()) {
            return StandardCharsets.UTF_8;
        }
        String name = System.getProperty("sun.stdout.encoding");
        if (name == null || name.trim().isEmpty()) {
            name = System.getProperty("native.encoding");
        }
        if (name == null || name.trim().isEmpty()) {
            name = "GBK";
        }
        try {
            return Charset.forName(name.trim());
        } catch (Exception e) {
            return Charset.defaultCharset();
        }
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
                File logs = new File(gameDir, "logs");
                if (!logs.isDirectory()) {
                    logs.mkdirs();
                }
                writer = new BufferedWriter(new OutputStreamWriter(
                        new FileOutputStream(new File(logs, "mclauncher-game.log"), true),
                        StandardCharsets.UTF_8));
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
