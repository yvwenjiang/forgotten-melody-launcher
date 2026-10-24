package com.forgottenmelody.mc;

import com.forgottenmelody.download.FileDownloader;
import com.forgottenmelody.download.HttpUtil;
import com.forgottenmelody.util.Json;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 模组加载器（Fabric / Quilt / Forge / NeoForge）安装。
 *
 * <p>实现方式刻意选择“只使用官方公开接口 + 运行官方安装器”，不复制任何第三方启动器代码，
 * 因此不引入 GPL 等传染性许可义务：
 * <ul>
 *   <li><b>Fabric / Quilt</b>：读取 <a href="https://meta.fabricmc.net">Fabric Meta</a> /
 *       <a href="https://meta.quiltmc.org">Quilt Meta</a> 的公开 JSON，把 profile JSON
 *       写入 {@code versions/&lt;id&gt;/&lt;id&gt;.json}（与官方安装器产物等价）。</li>
 *   <li><b>Forge / NeoForge</b>：从官方 Maven 下载安装器 jar，然后以
 *       {@code java -jar <installer> --installClient <游戏目录>} 运行官方安装器。</li>
 * </ul>
 * 加载器本身的许可证（Fabric/Quilt 为 Apache-2.0，Forge 为 LGPL-2.1）只约束其自身代码，
 * 我们只是调用/分发它们自己产出的 JSON 与安装器，不修改、不链接其源码。
 */
public final class ModLoaders {

    /** 支持的加载器类型。 */
    public enum Type {
        FABRIC("Fabric", "fabric"),
        QUILT("Quilt", "quilt"),
        FORGE("Forge", "forge"),
        NEOFORGE("NeoForge", "neoforge");

        public final String displayName;
        public final String id;

        Type(String displayName, String id) {
            this.displayName = displayName;
            this.id = id;
        }

        @Override
        public String toString() {
            return displayName;
        }

        public static Type fromId(String id) {
            for (Type t : values()) {
                if (t.id.equals(id) || t.name().equalsIgnoreCase(id)) {
                    return t;
                }
            }
            return FABRIC;
        }
    }

    /** 安装进度回调。 */
    public interface Listener {
        void onLog(String line);

        void onStatus(String status);

        void onProgress(long downloaded, long total);
    }

    /** 安装结果。 */
    public static final class Result {
        public final String versionId;
        public final String loaderVersion;
        public final File versionJson;

        Result(String versionId, String loaderVersion, File versionJson) {
            this.versionId = versionId;
            this.loaderVersion = loaderVersion;
            this.versionJson = versionJson;
        }
    }

    /** Fabric Meta v2 / Quilt Meta v3 的版本端点（相对 base）。 */
    private static final String V2 = "/v2";
    private static final String V3 = "/v3";

    private static final Pattern VERSION_TAG = Pattern.compile("<version>([^<]+)</version>");

    private ModLoaders() {
    }

    // ---- 版本列表 ----

    /** 该加载器支持的 Minecraft 版本（新的在前）。 */
    public static List<String> gameVersions(Type type) throws IOException {
        return gameVersions(type, DownloadSources.OFFICIAL);
    }

    /** 该加载器支持的 Minecraft 版本（新的在前），按下载源取元数据。 */
    public static List<String> gameVersions(Type type, DownloadSource source) throws IOException {
        // 「该加载器支持哪些游戏版本」每天变不了几次，缓存 1 天；
        // 否则每次安装都要先等一次元数据 RTT（慢网络下能到几十秒）。
        String cacheKey = "game-" + type.name().toLowerCase(java.util.Locale.ROOT)
                + "-" + source.id;
        List<String> cached = readCachedList(cacheKey);
        if (cached != null) {
            return cached;
        }
        List<String> fresh = fetchGameVersions(type, source);
        if (fresh != null && !fresh.isEmpty()) {
            writeCachedList(cacheKey, fresh);
        }
        return fresh;
    }

    private static List<String> fetchGameVersions(Type type, DownloadSource source)
            throws IOException {
        switch (type) {
            case FABRIC:
                return fabricLikeGameVersions(source.fabricMetaBase() + V2);
            case QUILT:
                return fabricLikeGameVersions(source.quiltMetaBase() + V3);
            case FORGE:
                return forgeGameVersions(source);
            case NEOFORGE:
                return neoforgeGameVersions(source);
            default:
                return new ArrayList<String>();
        }
    }

    private static List<String> fabricLikeGameVersions(String metaBase) throws IOException {
        List<String> out = new ArrayList<String>();
        List<Object> list = Json.list(Json.parse(HttpUtil.getString(metaBase + "/versions/game")));
        if (list == null) {
            return out;
        }
        for (Object o : list) {
            Map<String, Object> m = Json.obj(o);
            String v = m == null ? null : Json.str(m.get("version"));
            if (v != null && !v.isEmpty()) {
                out.add(v);
            }
        }
        return out;
    }

    private static List<String> forgeGameVersions(DownloadSource source) throws IOException {
        Set<String> out = new LinkedHashSet<String>();
        Map<String, Object> promos = forgePromotions(source);
        for (String key : promos.keySet()) {
            int dash = key.indexOf('-');
            if (dash > 0) {
                out.add(key.substring(0, dash));
            }
        }
        List<String> list = new ArrayList<String>(out);
        Collections.reverse(list);
        return list;
    }

    private static List<String> neoforgeGameVersions(DownloadSource source) throws IOException {
        Set<String> out = new LinkedHashSet<String>();
        for (String v : neoforgeVersions(source)) {
            String mc = neoforgeMcVersion(v);
            if (mc != null) {
                out.add(mc);
            }
        }
        List<String> list = new ArrayList<String>(out);
        return list;
    }

    /** 该 MC 版本可用的加载器版本（新的在前）。 */
    public static List<String> loaderVersions(Type type, String mcVersion) throws IOException {
        return loaderVersions(type, mcVersion, DownloadSources.OFFICIAL);
    }

    /** 该 MC 版本可用的加载器版本（新的在前），按下载源取元数据。 */
    public static List<String> loaderVersions(Type type, String mcVersion, DownloadSource source)
            throws IOException {
        // 版本列表每天变不了几次：缓存 1 天，避免每次选加载器都等一个 RTT。
        String key = "versions-" + type.name().toLowerCase(java.util.Locale.ROOT) + "-"
                + (mcVersion == null ? "" : mcVersion) + "-" + source.id;
        List<String> cached = readCachedList(key);
        if (cached != null) {
            return cached;
        }
        List<String> fresh = fetchLoaderVersions(type, mcVersion, source);
        if (fresh != null && !fresh.isEmpty()) {
            writeCachedList(key, fresh);
        }
        return fresh;
    }

    private static List<String> fetchLoaderVersions(Type type, String mcVersion, DownloadSource source)
            throws IOException {
        switch (type) {
            case FABRIC:
                return fabricLikeLoaderVersions(source.fabricMetaBase() + V2, mcVersion, "version");
            case QUILT:
                return fabricLikeLoaderVersions(source.quiltMetaBase() + V3, mcVersion, "version");
            case FORGE:
                return forgeLoaderVersions(mcVersion, source);
            case NEOFORGE:
                return neoforgeLoaderVersions(mcVersion, source);
            default:
                return new ArrayList<String>();
        }
    }

    private static List<String> fabricLikeLoaderVersions(String metaBase, String mcVersion, String key)
            throws IOException {
        List<String> out = new ArrayList<String>();
        List<Object> list = Json.list(Json.parse(
                HttpUtil.getString(metaBase + "/versions/loader/" + urlEncode(mcVersion))));
        if (list == null) {
            return out;
        }
        for (Object o : list) {
            Map<String, Object> m = Json.obj(o);
            String loader = null;
            if (m != null) {
                Map<String, Object> loaderObj = Json.obj(m.get("loader"));
                loader = Json.str(loaderObj == null ? m.get(key) : loaderObj.get("version"));
            }
            if (loader != null && !loader.isEmpty()) {
                out.add(loader);
            }
        }
        return out;
    }

    private static List<String> forgeLoaderVersions(String mcVersion, DownloadSource source)
            throws IOException {
        List<String> out = new ArrayList<String>();
        Map<String, Object> promos = forgePromotions(source);
        String recommended = Json.str(promos.get(mcVersion + "-recommended"));
        String latest = Json.str(promos.get(mcVersion + "-latest"));
        if (recommended != null) {
            out.add(recommended);
        }
        if (latest != null && !out.contains(latest)) {
            out.add(latest);
        }
        return out;
    }

    private static List<String> neoforgeLoaderVersions(String mcVersion, DownloadSource source)
            throws IOException {
        List<String> out = new ArrayList<String>();
        for (String v : neoforgeVersions(source)) {
            if (mcVersion.equals(neoforgeMcVersion(v))) {
                out.add(v);
            }
        }
        return out;
    }

    private static Map<String, Object> forgePromotions(DownloadSource source) throws IOException {
        Map<String, Object> root = Json.obj(Json.parse(HttpUtil.getString(source.forgePromotionsUrl())));
        Map<String, Object> promos = root == null ? null : Json.obj(root.get("promos"));
        return promos == null ? new java.util.LinkedHashMap<String, Object>() : promos;
    }

    private static List<String> neoforgeVersions(DownloadSource source) throws IOException {
        String xml = getWithFallback(source.neoForgeMavenBase()
                + "/net/neoforged/neoforge/maven-metadata.xml", NEOFORGE_METADATA_OFFICIAL);
        List<String> out = new ArrayList<String>();
        Matcher m = VERSION_TAG.matcher(xml);
        while (m.find()) {
            out.add(m.group(1).trim());
        }
        Collections.reverse(out); // 新的在前
        return out;
    }

    /**
     * NeoForge 版本号 → Minecraft 版本号：{@code 20.4.237} → {@code 1.20.4}，
     * {@code 21.1.77} → {@code 1.21.1}，{@code 21.0.x} → {@code 1.21}。
     *
     * <p>只接受 20.2–20.6 与 21.0–21.20（NeoForge 从 1.20.2 开始支持）；
     * 带 {@code -alpha}/{@code -beta}/{@code +snapshot} 的构建以及未来新编号一律忽略。
     */
    static String neoforgeMcVersion(String neoforgeVersion) {
        if (neoforgeVersion == null || neoforgeVersion.indexOf('-') >= 0
                || neoforgeVersion.indexOf('+') >= 0) {
            return null;
        }
        String[] parts = neoforgeVersion.split("\\.");
        if (parts.length < 3) {
            return null;
        }
        int major;
        int minor;
        try {
            major = Integer.parseInt(parts[0]);
            minor = Integer.parseInt(parts[1]);
        } catch (NumberFormatException e) {
            return null;
        }
        if (major == 20 && minor >= 2 && minor <= 6) {
            return "1.20." + minor;
        }
        if (major == 21 && minor >= 0 && minor <= 20) {
            return minor == 0 ? "1.21" : "1.21." + minor;
        }
        return null;
    }

    // ---- 安装 ----

    /**
     * 安装模组加载器。
     *
     * @param type        加载器类型
     * @param mcVersion   Minecraft 版本，如 {@code 1.20.1}
     * @param loaderVersion 加载器版本；为空则取最新
     * @param gameDir     游戏目录
     * @param javaPath    运行 Forge/NeoForge 安装器用的 java（空则用当前 JVM）
     */
    public static Result install(Type type, String mcVersion, String loaderVersion, File gameDir,
                                 String javaPath, int segments, Listener l, HttpUtil.CancelCheck cancel)
            throws Exception {
        return install(type, mcVersion, loaderVersion, gameDir, javaPath, segments, l, cancel,
                DownloadSources.OFFICIAL);
    }

    /** 安装模组加载器（指定下载源；镜像不可用时自动退回官方地址）。 */
    /** 实验开关：加载器安装失败时自动替换下载源重试一次。 */
    private static volatile boolean autoReplaceSource;
    /**
     * 整合包安装时复用已安装的加载器版本（不克隆）。
     *
     * <p>整合包重试安装时，加载器版本通常已经装好了；如果每次都 clone 出
     * {@code fabric-loader-…-2/-3}，版本列表会被一堆半成品塞满，父版本也会飘。
     */
    private static volatile boolean reuseInstalled;

    public static void setReuseInstalled(boolean value) {
        reuseInstalled = value;
    }

    public static void setAutoReplaceSource(boolean value) {
        autoReplaceSource = value;
    }

    public static Result install(Type type, String mcVersion, String loaderVersion, File gameDir,
                                 String javaPath, int segments, Listener l, HttpUtil.CancelCheck cancel,
                                 DownloadSource source) throws Exception {
        try {
            return installOnce(type, mcVersion, loaderVersion, gameDir, javaPath, segments, l,
                    cancel, source);
        } catch (Exception failure) {
            if (!autoReplaceSource || source == null || (cancel != null && cancel.isCancelled())) {
                throw failure;
            }
            DownloadSource alternate = DownloadSources.alternate(source);
            if (alternate == null || alternate.id.equals(source.id)) {
                throw failure;
            }
            l.onLog("加载器安装未完成（" + brief(failure.getMessage()) + "），"
                    + "实验功能：自动替换下载源 " + source.name + " → " + alternate.name);
            return installOnce(type, mcVersion, loaderVersion, gameDir, javaPath, segments, l,
                    cancel, alternate);
        }
    }

    private static Result installOnce(Type type, String mcVersion, String loaderVersion,
                                       File gameDir, String javaPath, int segments, Listener l,
                                       HttpUtil.CancelCheck cancel, DownloadSource source)
            throws Exception {
        final String mc = mcVersion == null ? "" : mcVersion.trim();
        if (mc.isEmpty()) {
            throw new Exception("请填写 Minecraft 版本");
        }
        String loader = loaderVersion == null ? "" : loaderVersion.trim();
        ensureSupported(type, mc, source);
        if (loader.isEmpty()) {
            List<String> versions = loaderVersions(type, mc, source);
            if (versions.isEmpty()) {
                throw new Exception(type.displayName + " 不支持 Minecraft " + mc
                        + "（可在「查询可用版本」里查看支持的版本，或换一个下载源）");
            }
            loader = versions.get(0);
        }
        final String loaderVer = loader;
        l.onLog("准备安装 " + type.displayName + " " + loaderVer + "（Minecraft " + mc + "）");
        Result result = null;
        Exception firstError = null;
        for (int attempt = 1; attempt <= 2 && result == null; attempt++) {
            try {
                result = installByType(type, mc, loaderVer, gameDir, javaPath, segments, l,
                        cancel, source);
            } catch (Exception e) {
                if (cancel != null && cancel.isCancelled()) {
                    throw e;
                }
                if (firstError == null) {
                    firstError = e;
                }
                if (attempt == 1) {
                    // 网络抖动/镜像限流很常见：把失败主机冷却一下，整体再来一次
                    l.onLog("安装未成功（" + brief(e.getMessage()) + "），清理后自动重试一次");
                }
            }
        }
        if (result == null) {
            throw firstError == null ? new Exception("安装失败") : firstError;
        }
        if (result != null) {
            // 记录安装来源，版本 JSON 丢失时自动修复可以据此重建
            Paths.writeVersionMeta(gameDir, result.versionId, type.id, mc, loaderVer);
            InstallRecord record = InstallRecord.create(result.versionId, "loader", mc);
            record.loaderType = type.id;
            record.loaderVersion = loaderVer;
            record.loaderId = result.versionId;
            record.mc = mc;
            record.save(gameDir);
        }
        return result;
    }

    private static Result installByType(Type type, String mc, String loaderVer, File gameDir,
                                        String javaPath, int segments, Listener l,
                                        HttpUtil.CancelCheck cancel, DownloadSource source)
            throws Exception {
        switch (type) {
            case FABRIC: {
                String existing = "fabric-loader-" + loaderVer + "-" + mc;
                if (installed(existing, gameDir)) {
                    if (reuseInstalled) {
                        return new Result(existing, loaderVer,
                                new File(new File(new File(gameDir, "versions"), existing),
                                        existing + ".json"));
                    }
                    return cloneVersion(existing, loaderVer, gameDir, l);
                }
                return installFabricLike(source.fabricMetaBase() + V2,
                        "https://meta.fabricmc.net/v2", "fabric", mc, loaderVer, gameDir, l,
                        source, segments, cancel);
            }
            case QUILT: {
                String existing = "quilt-loader-" + loaderVer + "-" + mc;
                if (installed(existing, gameDir)) {
                    if (reuseInstalled) {
                        return new Result(existing, loaderVer,
                                new File(new File(new File(gameDir, "versions"), existing),
                                        existing + ".json"));
                    }
                    return cloneVersion(existing, loaderVer, gameDir, l);
                }
                return installFabricLike(source.quiltMetaBase() + V3,
                        "https://meta.quiltmc.org/v3", "quilt", mc, loaderVer, gameDir, l,
                        source, segments, cancel);
            }
            case FORGE:
                return installForgeLike(source.forgeMavenBase()
                                + "/net/minecraftforge/forge/" + mc + "-" + loaderVer + "/forge-"
                                + mc + "-" + loaderVer + "-installer.jar",
                        "https://maven.minecraftforge.net/net/minecraftforge/forge/" + mc + "-" + loaderVer
                                + "/forge-" + mc + "-" + loaderVer + "-installer.jar",
                        "forge", mc, loaderVer, gameDir, javaPath, segments, l, cancel, source);
            case NEOFORGE:
                return installForgeLike(source.neoForgeMavenBase()
                                + "/net/neoforged/neoforge/" + loaderVer + "/neoforge-" + loaderVer
                                + "-installer.jar",
                        "https://maven.neoforged.net/releases/net/neoforged/neoforge/" + loaderVer
                                + "/neoforge-" + loaderVer + "-installer.jar",
                        "neoforge", mc, loaderVer, gameDir, javaPath, segments, l, cancel, source);
            default:
                throw new Exception("未知的加载器类型");
        }
    }

    /**
     * Forge/NeoForge 安装器要求目标目录里已有 {@code launcher_profiles.json}，
     * 否则直接报 “you need to run the launcher first”。这里补一个最小可用文件。
     */
    static boolean ensureLauncherProfiles(File gameDir) throws IOException {
        File f = new File(gameDir, "launcher_profiles.json");
        if (f.isFile() && f.length() > 0) {
            return false;
        }
        Writer w = new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8);
        try {
            w.write("{\"profiles\":{},\"settings\":{\"language\":\"zh_CN\"},\"version\":3}");
        } finally {
            w.close();
        }
        return true;
    }

    /** 提前给出「加载器不支持该 MC 版本」的友好提示，而不是把 HTTP 400 抛给用户。 */
    private static void ensureSupported(Type type, String mc, DownloadSource source) throws Exception {
        List<String> supported;
        try {
            supported = gameVersions(type, source);
        } catch (IOException e) {
            return; // 元数据取不到时交给后续步骤报错
        }
        if (!supported.isEmpty() && !supported.contains(mc)) {
            String latest = supported.get(0);
            for (String v : supported) {
                if (v.indexOf('-') < 0) {
                    latest = v;
                    break;
                }
            }
            throw new Exception(type.displayName + " 不支持 Minecraft " + mc
                    + "（最新稳定版：" + latest + "；请先在「版本」中选择受支持的版本）");
        }
    }

    /**
     * 先请求镜像地址，失败再退回官方地址。国内网络往往只能访问其中一个。
     */
    static String getWithFallback(String primary, String official) throws IOException {
        try {
            return HttpUtil.getString(primary);
        } catch (IOException e) {
            if (official == null || official.equals(primary)) {
                throw e;
            }
            return HttpUtil.getString(official);
        }
    }

    private static final String NEOFORGE_METADATA_OFFICIAL =
            "https://maven.neoforged.net/releases/net/neoforged/neoforge/maven-metadata.xml";

    /** Fabric / Quilt：拉取官方 profile JSON 并写入 versions/&lt;id&gt;/&lt;id&gt;.json。 */
    private static Result installFabricLike(String metaBase, String officialBase, String kind,
                                            String mcVersion, String loader,
                                            File gameDir, Listener l, DownloadSource source,
                                            int segments, HttpUtil.CancelCheck cancel)
            throws Exception {
        l.onStatus("正在获取 " + kind + " " + loader + " 安装信息...");
        String suffix = "/versions/loader/" + urlEncode(mcVersion) + "/" + urlEncode(loader) + "/profile/json";
        String profile = cachedProfile(kind, mcVersion, loader);
        if (profile != null) {
            l.onLog("使用缓存的 " + kind + " 安装配置（无需联网）");
        } else {
            profile = getWithFallback(metaBase + suffix, officialBase + suffix);
            storeProfile(kind, mcVersion, loader, profile);
        }
        Map<String, Object> m = Json.obj(Json.parse(profile));
        String id = m == null ? null : Json.str(m.get("id"));
        if (id == null || id.isEmpty()) {
            id = kind + "-loader-" + loader + "-" + mcVersion;
        }
        File dir = new File(new File(gameDir, "versions"), id);
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("无法创建目录：" + dir);
        }
        File json = new File(dir, id + ".json");
        Writer w = new OutputStreamWriter(new FileOutputStream(json), StandardCharsets.UTF_8);
        try {
            w.write(profile);
        } finally {
            w.close();
        }
        l.onLog("已写入版本配置：" + json.getAbsolutePath());
        // Fabric/Quilt 的 loader jar、asm、sponge-mixin 等以前要等首次启动才下载；
        // 装完顺手用并行下载器补齐（含镜像回退与 SHA-1 校验），首次启动即开玩。
        prefetchLibraries(gameDir, m, source, segments, l, cancel);
        l.onStatus("已安装 " + kind + " " + loader + "（" + mcVersion + "）");
        return new Result(id, loader, json);
    }

    /** 加载器 profile JSON 的磁盘缓存目录。 */
    private static File profileCacheDir() {
        File dir = new File(Paths.cache(), "loader-profile");
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
            return null;
        }
        return dir;
    }

    private static File profileCacheFile(String kind, String mc, String loader) {
        File dir = profileCacheDir();
        if (dir == null) {
            return null;
        }
        return new File(dir, (kind + "-" + mc + "-" + loader).replaceAll("[^A-Za-z0-9._-]", "_")
                + ".json");
    }

    /** 读缓存的 profile（7 天内有效）；没有返回 null。 */
    private static String cachedProfile(String kind, String mc, String loader) {
        File file = profileCacheFile(kind, mc, loader);
        if (file == null || !file.isFile() || file.length() == 0) {
            return null;
        }
        long age = System.currentTimeMillis() - file.lastModified();
        if (age < 0 || age > 7L * 24 * 3600 * 1000) {
            return null;
        }
        try {
            return com.forgottenmelody.util.Text.readOrNull(file);
        } catch (Exception e) {
            return null;
        }
    }

    private static void storeProfile(String kind, String mc, String loader, String profile) {
        File file = profileCacheFile(kind, mc, loader);
        if (file == null || profile == null || profile.isEmpty()) {
            return;
        }
        try {
            com.forgottenmelody.util.Text.write(file, profile);
        } catch (Exception ignored) {
            // 缓存失败不影响安装
        }
    }

    /** Forge / NeoForge：下载官方安装器并运行 {@code --installClient}。 */
    /**
     * 旧版 Forge（如 1.7.10 / 1.8.9）的安装器已从 maven.minecraftforge.net 下架（404），
     * 但 BMCLAPI 仍保留了文件索引与下载入口：
     * {@code /forge/minecraft/<mc>} 给出 build 号，{@code /forge/download/<build>} 直接返回安装器。
     */
    private static String legacyForgeInstallerUrl(String mcVersion, String loader) {
        try {
            String json = HttpUtil.getString("https://bmclapi2.bangbang93.com/forge/minecraft/"
                    + mcVersion);
            List<Object> list = Json.list(Json.parse(json));
            if (list == null) {
                return null;
            }
            for (Object o : list) {
                Map<String, Object> m = Json.obj(o);
                if (m == null) {
                    continue;
                }
                if (!loader.equals(Json.str(m.get("version"), ""))) {
                    continue;
                }
                long build = Json.lng(m.get("build"), 0);
                if (build > 0) {
                    return "https://bmclapi2.bangbang93.com/forge/download/" + build;
                }
            }
        } catch (Exception ignored) {
            // 离线或镜像不可用：交给调用方报原始错误。
        }
        return null;
    }

    /** 复制一份已安装的版本（自动改名），用于「重复安装」。 */
    private static Result cloneVersion(String sourceId, String loader, File gameDir, Listener l)
            throws Exception {
        String newId = Paths.copyVersion(gameDir, sourceId);
        File json = new File(new File(new File(gameDir, "versions"), newId), newId + ".json");
        l.onLog("该版本已存在，已复制为新版本：" + sourceId + " → " + newId);
        l.onStatus("已创建重复版本：" + newId);
        return new Result(newId, loader, json);
    }

    /** 缓存文件（加载器版本列表用，1 天有效）。 */
    private static File metaCacheFile(String key) {
        File dir = new File(Paths.cache(), "meta");
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
            return null;
        }
        return new File(dir, key.replaceAll("[^A-Za-z0-9._-]", "_") + ".txt");
    }

    private static List<String> readCachedList(String key) {
        File file = metaCacheFile(key);
        if (file == null || !file.isFile() || file.length() == 0) {
            return null;
        }
        long age = System.currentTimeMillis() - file.lastModified();
        if (age < 0 || age > 24L * 3600 * 1000) {
            return null;
        }
        try {
            String text = com.forgottenmelody.util.Text.readOrNull(file);
            if (text == null) {
                return null;
            }
            List<String> out = new ArrayList<String>();
            for (String line : text.split("\n")) {
                String v = line.trim();
                if (!v.isEmpty()) {
                    out.add(v);
                }
            }
            return out.isEmpty() ? null : out;
        } catch (Exception e) {
            return null;
        }
    }

    private static void writeCachedList(String key, List<String> values) {
        File file = metaCacheFile(key);
        if (file == null) {
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (String v : values) {
            sb.append(v).append('\n');
        }
        try {
            com.forgottenmelody.util.Text.write(file, sb.toString());
        } catch (Exception ignored) {
            // 缓存失败不影响安装
        }
    }

    private static boolean installed(String versionId, File gameDir) {
        File json = new File(new File(new File(gameDir, "versions"), versionId),
                versionId + ".json");
        return json.isFile() && json.length() > 128;
    }

    private static Result installForgeLike(String url, String officialUrl, String kind, String mcVersion,
                                           String loader, File gameDir, String javaPath, int segments,
                                           Listener l, HttpUtil.CancelCheck cancel,
                                           DownloadSource source) throws Exception {
        String fileName = url.substring(url.lastIndexOf('/') + 1);
        // 已安装过同一加载器版本时：复制一份新版本（自动改名），
        // 既能「重复安装」，又不会覆盖已有版本的 JSON / jar。
        String existing = detectInstalledVersion(gameDir, kind, mcVersion, loader);
        if (existing != null && installed(existing, gameDir)) {
            if (reuseInstalled) {
                l.onLog("加载器已安装，直接复用：" + existing);
                return new Result(existing, loader,
                        new File(new File(new File(gameDir, "versions"), existing),
                                existing + ".json"));
            }
            return cloneVersion(existing, loader, gameDir, l);
        }

        File installerDir = Paths.installers();
        if (!installerDir.isDirectory() && !installerDir.mkdirs()) {
            throw new IOException("无法创建目录：" + installerDir);
        }
        File installer = new File(installerDir, fileName);
        // 缓存的安装器也要校验：截断/错误页/上次失败的残骸都当成不存在，重新下载。
        boolean cachedValid = installer.isFile() && installer.length() > 1024
                && (readProfile(installer) != null || readVersionJson(installer) != null);
        if (!cachedValid) {
            if (installer.isFile()) {
                installer.delete();
            }
            l.onStatus("下载安装器 " + fileName);
            final Listener fl = l;
            HttpUtil.ProgressCallback pc = new HttpUtil.ProgressCallback() {
                @Override
                public void onProgress(long downloaded, long total) {
                    fl.onProgress(downloaded, total);
                }
            };
            // 候选来自 Mirrors：下载源 → 官方 maven → BMCLAPI → files.minecraftforge.net
            // → BMCLAPI 旧版 build 入口（老版本官方已下架，只能走这里）。
            // 每次成功/失败都会更新主机健康度，下次自动优先可用镜像。
            List<String> candidates = "forge".equals(kind)
                    ? Mirrors.forgeInstallerCandidates(mcVersion, loader, source)
                    : new ArrayList<String>() {{
                        add(url);
                        if (officialUrl != null && !officialUrl.equals(url)) {
                            add(officialUrl);
                        }
                        addAll(Mirrors.candidates(officialUrl == null ? url : officialUrl));
                    }};
            boolean ok = false;
            IOException last = null;
            for (String candidate : candidates) {
                if (candidate == null || candidate.isEmpty()) {
                    continue;
                }
                long started = System.currentTimeMillis();
                try {
                    downloadInstaller(candidate, installer, segments, pc, cancel);
                    // 镜像可能返回 200 但是错误页/截断文件：必须是能读出
                    // install_profile.json 或 version.json 的 zip 才算成功。
                    if (readProfile(installer) == null && readVersionJson(installer) == null) {
                        throw new IOException("安装器内容无效（不是有效的 Forge 安装器）");
                    }
                    Mirrors.recordSuccess(candidate, installer.length(),
                            System.currentTimeMillis() - started);
                    if (!candidates.get(0).equals(candidate)) {
                        l.onLog("已自动切换到可用镜像下载安装器：" + candidate);
                    }
                    ok = true;
                    break;
                } catch (IOException e) {
                    last = e;
                    Mirrors.recordFailure(candidate, e.getMessage());
                    l.onLog("安装器下载失败（" + e.getMessage() + "），尝试下一个镜像");
                    if (installer.isFile()) {
                        installer.delete();
                    }
                }
            }
            if (!ok) {
                throw last == null ? new IOException("安装器下载失败（已尝试 "
                        + candidates.size() + " 个镜像，请检查网络或在设置里换下载源）") : last;
            }
        } else {
            l.onLog("安装器已存在：" + fileName);
        }

        // 1.12.2 及更早的安装器没有 --installClient 之类的命令行参数（直接抛
        // UnrecognizedOptionException），但它们把完整的 versionInfo 与 universal jar
        // 打包在 install_profile.json / jar 内，可以「不运行安装器」直接安装。
        ProfileInstall profile = readProfile(installer);
        if (profile != null && profile.canInstallWithoutInstaller) {
            l.onLog("检测到旧版安装器：直接按 install_profile.json 安装（无需运行 GUI 安装器）");
            return installFromProfile(profile, installer, gameDir, kind, mcVersion, loader, l,
                    source, segments, cancel);
        }

        // 现代安装器（1.13+，含 NeoForge）自己也会下载库，但用的是"逐个串行"的方式。
        // 先按安装器内嵌的 version.json 用我们的并行下载器把库补齐，安装器随后只需
        // 运行 processors（本地 jar 处理），网络等待几乎消失。
        // 1) version.json 的运行库 + 2) install_profile 的运行库/data 依赖，
        // 合成「一批」并行预取：以前分两批串行，白等一轮网络。
        List<BulkDownload.Item> prefetchItems = new ArrayList<BulkDownload.Item>();
        Map<String, Object> installerVersion = readVersionJson(installer);
        if (installerVersion != null) {
            prefetchItems.addAll(libraryItems(gameDir, installerVersion, source));
        }
        prefetchItems.addAll(installerDataItems(gameDir, installer, mcVersion, source, l));
        if (!prefetchItems.isEmpty()) {
            try {
                runPrefetch(gameDir, prefetchItems, source, segments, l, cancel);
            } catch (Exception e) {
                l.onLog("运行库预取未完成（" + brief(e.getMessage()) + "），交由安装器补齐");
            }
        }

        // 官方安装器要求 launcher_profiles.json 存在；若原本没有，安装结束后删掉，
        // 保持 .minecraft 目录结构与原来一致（不留下启动器生成的文件）。
        boolean createdProfiles = ensureLauncherProfiles(gameDir);
        int code = 1;
        // Java 候选：用户指定 → 版本要求的最低 Java → 当前 JVM。
        // 安装器对 Java 版本敏感（1.17 前要 8、1.18+ 要 17、1.20.5+ 要 21），
        // 用错版本会直接抛 UnsupportedClassVersionError 退出。
        java.util.List<String> javaCandidates = installerJavaCandidates(javaPath, mcVersion);
        try {
            for (int index = 0; index < javaCandidates.size(); index++) {
                String java = javaCandidates.get(index);
                for (int attempt = 1; attempt <= 2; attempt++) {
                    l.onStatus("正在运行 " + kind + " 安装器"
                            + (javaCandidates.size() > 1 ? "（Java " + briefJava(java) + "）" : "")
                            + "（第 " + attempt + " 次，会联网下载依赖，请耐心等待）...");
                    code = runInstaller(installer, gameDir, java, kind, l, cancel);
                    if (code == 0) {
                        break;
                    }
                    if (attempt == 1) {
                        l.onLog(kind + " 安装器第 1 次运行未完成（常见原因：个别库下载超时），自动重试一次");
                    }
                }
                if (code == 0) {
                    break;
                }
                if (index + 1 < javaCandidates.size()) {
                    l.onLog("安装器仍未成功，换一个 Java 重试：" + briefJava(javaCandidates.get(index + 1)));
                }
            }
        } finally {
            if (createdProfiles) {
                new File(gameDir, "launcher_profiles.json").delete();
            }
        }
        if (code != 0) {
            throw new Exception(kind + " 安装器退出码 " + code + "（库下载超时等原因），请重试或查看日志");
        }

        String id = detectInstalledVersion(gameDir, kind, mcVersion, loader);
        if (id == null) {
            throw new Exception(kind + " 安装器已运行，但未找到生成的版本目录，请查看日志");
        }
        l.onStatus("已安装 " + kind + " " + loader + "（" + mcVersion + "）");
        return new Result(id, loader, new File(new File(new File(gameDir, "versions"), id), id + ".json"));
    }

    /**
     * 从安装器 jar 里读 {@code version.json}（Forge 1.13+ / NeoForge 都有）。
     *
     * <p>旧版安装器只有 {@code install_profile.json}，没有这个文件，返回 null。
     */
    private static Map<String, Object> readVersionJson(File installer) {
        java.util.zip.ZipFile zip = null;
        try {
            zip = new java.util.zip.ZipFile(installer);
            java.util.zip.ZipEntry entry = zip.getEntry("version.json");
            if (entry == null) {
                return null;
            }
            java.io.InputStream in = zip.getInputStream(entry);
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            try {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                }
            } finally {
                in.close();
            }
            return Json.obj(Json.parse(new String(out.toByteArray(), "UTF-8")));
        } catch (Exception e) {
            return null;
        } finally {
            if (zip != null) {
                try {
                    zip.close();
                } catch (Exception ignored) {
                    // 忽略
                }
            }
        }
    }

    /**
     * 并行预取版本 JSON 里列出的运行库（镜像优先 + 官方回退 + SHA-1 校验）。
     *
     * <p>这是加载器安装提速的核心：安装器自己下载是串行的，且默认直连官方 maven；
     * 这里用 16 路并发 + BMCLAPI 镜像 + 断点续传，安装器随后只需跑本地 processors。
     */
    private static void prefetchLibraries(File gameDir, Map<String, Object> versionInfo,
                                          DownloadSource source, int segments, Listener l,
                                          HttpUtil.CancelCheck cancel) throws Exception {
        if (versionInfo == null) {
            return;
        }
        List<Object> libraries = Json.list(versionInfo.get("libraries"));
        if (libraries == null || libraries.isEmpty()) {
            return;
        }
        List<BulkDownload.Item> items = libraryItems(gameDir, versionInfo, source);
        if (items.isEmpty()) {
            return;
        }
        runPrefetch(gameDir, items, source, segments, l, cancel);
    }

    /** 把 libraries 数组转成下载任务（镜像候选 + rules 过滤）。 */
    private static List<BulkDownload.Item> libraryItems(File gameDir, Map<String, Object> versionInfo,
                                                        DownloadSource source) {
        List<BulkDownload.Item> items = new ArrayList<BulkDownload.Item>();
        List<Object> libraries = versionInfo == null ? null : Json.list(versionInfo.get("libraries"));
        if (libraries == null || libraries.isEmpty()) {
            return items;
        }
        String osName = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT);
        String os = osName.contains("win") ? "windows"
                : osName.contains("mac") ? "osx" : "linux";
        File libDir = new File(gameDir, "libraries");
        for (Object o : libraries) {
            Map<String, Object> lib = Json.obj(o);
            if (lib == null) {
                continue;
            }
            String name = Json.str(lib.get("name"), "");
            if (name.isEmpty()) {
                continue;
            }
            if (!rulesAllow(Json.list(lib.get("rules")), os)) {
                continue;
            }
            Map<String, Object> downloads = Json.obj(lib.get("downloads"));
            Map<String, Object> artifact = downloads == null ? null
                    : Json.obj(downloads.get("artifact"));
            String path = artifact == null ? null : Json.str(artifact.get("path"), "");
            String url = artifact == null ? null : Json.str(artifact.get("url"), "");
            String sha1 = artifact == null ? "" : Json.str(artifact.get("sha1"), "");
            long size = artifact == null ? 0 : Json.lng(artifact.get("size"), 0);
            if (path == null || path.isEmpty()) {
                path = mavenPathOf(name);
            }
            if (path == null || path.isEmpty()) {
                continue;
            }
            File dest = new File(libDir, path);
            BulkDownload.Item item;
            String base = Json.str(lib.get("url"), "");
            if (url == null || url.isEmpty()) {
                if (!base.isEmpty()) {
                    // Fabric/Quilt 的 profile 用 "url" 给出 maven 基址
                    String full = base.endsWith("/") ? base + path : base + "/" + path;
                    List<String> cands = Mirrors.candidates(full);
                    item = new BulkDownload.Item(cands.get(0), dest, size, sha1);
                    item.fallbackUrl = full;
                    for (int i = 1; i < cands.size(); i++) {
                        if (!cands.get(i).equals(full) && !cands.get(i).equals(item.url)) {
                            item.candidates.add(cands.get(i));
                        }
                    }
                    item.label = name;
                    items.add(item);
                    continue;
                }
                // 只有 maven 坐标：可能位于 Mojang libraries 或 Forge maven，全部列为候选
                String mojang = "https://libraries.minecraft.net/" + path;
                String forge = "https://maven.minecraftforge.net/" + path;
                item = new BulkDownload.Item(source.rewrite(mojang), dest, size, sha1);
                item.fallbackUrl = mojang;
                item.candidates.add(source.rewrite(forge));
                item.candidates.add(forge);
            } else {
                item = new BulkDownload.Item(source.rewrite(url), dest, size, sha1);
                item.fallbackUrl = url;
            }
            item.label = name;
            preferMirror(item);
            items.add(item);
        }
        return items;
    }

    /** 并行预取一批运行库，带文件级进度与耗时日志。 */
    private static void runPrefetch(File gameDir, List<BulkDownload.Item> items,
                                    DownloadSource source, int segments, Listener l,
                                    HttpUtil.CancelCheck cancel) throws Exception {
        int pending = 0;
        long pendingBytes = 0;
        for (BulkDownload.Item item : items) {
            if (!BulkDownload.isComplete(item)) {
                pending++;
                pendingBytes += Math.max(0, item.size);
            }
        }
        if (pending == 0) {
            l.onLog("加载器运行库已就绪（" + items.size() + " 个，无需下载）");
            return;
        }
        l.onStatus("预取加载器运行库 " + pending + "/" + items.size() + " 个（"
                + humanBytes(pendingBytes) + "）…");
        l.onLog("预取加载器运行库：" + pending + " 个待下载（共 " + items.size() + " 个，"
                + humanBytes(pendingBytes) + "）");
        long start = System.currentTimeMillis();
        // 加载器运行库单文件不大，但镜像有速率限制（429）：8–12 路最稳。
        int threads = Math.max(6, Math.min(12, segments * 2));
        java.util.List<String> failures = new java.util.ArrayList<String>();
        int failed = BulkDownload.fetchTolerant(items, threads, new HttpUtil.ProgressCallback() {
            @Override
            public void onProgress(long done, long total) {
                // 字节级进度由上层状态行显示
            }
        }, cancel, new BulkDownload.FileListener() {
            @Override
            public void onFile(String name, long filesDone, long filesTotal) {
                l.onStatus("运行库 " + filesDone + "/" + filesTotal + "：" + shortName(name));
            }
        }, failures);
        l.onLog("运行库预取完成：" + (pending - failed) + "/" + pending + " 个，用时 "
                + (System.currentTimeMillis() - start) / 1000.0 + "s"
                + (failed > 0 ? "（" + failed + " 个未成功，交给安装器补齐）" : ""));
        if (failed > 0 && !failures.isEmpty()) {
            l.onLog("预取未成功示例：" + failures.get(0));
        }
    }

    /**
     * 加载器运行库优先走国内镜像（BMCLAPI `/maven`）。
     *
     * <p>国内实测直连 maven.fabricmc.net 只有 0.2–0.5 MB/s，镜像能到 1.7 MB/s；
     * 下载器本身带 SHA-1 校验，用镜像没有正确性风险，失败会自动回退官方地址。
     */
    private static void preferMirror(BulkDownload.Item item) {
        String primary = item.url;
        if (primary == null || primary.isEmpty()) {
            return;
        }
        String mirror = DownloadSources.mavenMirror(primary);
        if (mirror == null) {
            return;
        }
        String lower = primary.toLowerCase(java.util.Locale.ROOT);
        // Fabric / NeoForge 的 maven 直连在国内经常只有 0.2 MB/s，镜像快 5–8 倍 → 镜像优先；
        // Mojang libraries 本身很快（实测 1.9 MB/s），Forge maven 镜像容易 429 →
        // 这两个只用官方优先，镜像作为后备候选。
        boolean mirrorFirst = lower.startsWith("https://maven.fabricmc.net/")
                || lower.startsWith("https://maven.neoforged.net/releases/");
        if (mirrorFirst) {
            if (item.fallbackUrl == null || item.fallbackUrl.isEmpty()) {
                item.fallbackUrl = primary;
            }
            item.url = mirror;
        } else {
            item.candidates.add(mirror);
        }
    }

    /** 按 rules 判断该库是否适用于当前系统（没有 rules 表示适用）。 */
    private static boolean rulesAllow(List<Object> rules, String os) {
        if (rules == null || rules.isEmpty()) {
            return true;
        }
        boolean allowed = false;
        for (Object o : rules) {
            Map<String, Object> rule = Json.obj(o);
            if (rule == null) {
                continue;
            }
            String action = Json.str(rule.get("action"), "allow");
            Map<String, Object> rOs = Json.obj(rule.get("os"));
            boolean match = true;
            if (rOs != null) {
                String name = Json.str(rOs.get("name"), "");
                if (!name.isEmpty() && !name.equals(os)) {
                    match = false;
                }
            }
            if (match) {
                allowed = "allow".equals(action);
            }
        }
        return allowed;
    }

    /** {@code group:artifact:version[:classifier]} → maven 相对路径。 */
    private static String mavenPathOf(String name) {
        String[] parts = name.split(":");
        if (parts.length < 3) {
            return null;
        }
        String group = parts[0].replace('.', '/');
        String artifact = parts[1];
        String version = parts[2];
        String classifier = parts.length >= 4 ? parts[3] : "";
        String file = artifact + "-" + version
                + (classifier.isEmpty() ? "" : "-" + classifier) + ".jar";
        return group + "/" + artifact + "/" + version + "/" + file;
    }

    /**
     * 下载安装器。
     *
     * <p>优先走 {@link BulkDownload}（Rust 批量下载器：多连接分段 + 请求超时 + 重试），
     * 它比单文件分段下载器更抗「连接被接受但不发数据」的 CDN；失败再回退
     * {@link FileDownloader}（纯 Java / 单文件分段两条链路）。
     */
    private static void downloadInstaller(String url, File dest, int segments,
                                          HttpUtil.ProgressCallback pc,
                                          HttpUtil.CancelCheck cancel) throws Exception {
        BulkDownload.Item item = new BulkDownload.Item(url, dest, 0, "");
        item.label = dest.getName();
        try {
            BulkDownload.fetch(java.util.Collections.singletonList(item),
                    Math.max(6, Math.min(12, segments * 2)), pc, cancel);
            if (dest.isFile() && dest.length() > 1024) {
                return;
            }
        } catch (Exception first) {
            if (cancel != null && cancel.isCancelled()) {
                throw first;
            }
        }
        if (dest.isFile()) {
            dest.delete();
        }
        FileDownloader.download(url, dest, segments, pc, cancel);
    }

    /**
     * 预取安装器运行 processors 所需的「数据依赖」。
     *
     * <p>Forge 安装器的 `data` 段里放的是 maven 坐标（mappings / mcp_config 等，单个几 MB）
     * 以及 `net.minecraft:client:<mc>`（原版客户端 jar，23 MB）。安装器自己会用
     * **串行 + 直连** 的方式去下，在慢网络上就是安装时间的大头。这里提前用并行下载器补齐：
     * <ul>
     *   <li>`[group:artifact:version[:classifier][@ext]]` → 按 maven 路径下载（镜像优先）；</li>
     *   <li>`net.minecraft:client:<mc>` → 直接用本地 `versions/<mc>/<mc>.jar` 硬链接过去，
     *       一个字节都不用下。</li>
     * </ul>
     */
    private static List<BulkDownload.Item> installerDataItems(File gameDir, File installer,
                                                              String mcVersion, DownloadSource source,
                                                              Listener l) {
        List<BulkDownload.Item> items = new ArrayList<BulkDownload.Item>();
        try {
            Map<String, Object> profile = readProfileRaw(installer);
            if (profile == null) {
                return items;
            }
            // 现代安装器（1.13+）没有 versionInfo/install，但同样有 libraries + data
            List<Object> topLibraries = Json.list(profile.get("libraries"));
            Map<String, Object> data = Json.obj(profile.get("data"));
            if ((topLibraries == null || topLibraries.isEmpty())
                    && (data == null || data.isEmpty())) {
                return items;
            }
            if (topLibraries != null && !topLibraries.isEmpty()) {
                Map<String, Object> wrapper = new java.util.LinkedHashMap<String, Object>();
                wrapper.put("libraries", topLibraries);
                items.addAll(libraryItems(gameDir, wrapper, source));
            }
            if (data != null) {
                for (Object value : data.values()) {
                    collectDataRefs(value, gameDir, mcVersion, items);
                }
            }
            // 原版客户端 jar：安装器会以为需要从 piston-data 下 23 MB，其实本地就有
            File clientTarget = new File(new File(gameDir, "libraries"),
                    "net/minecraft/client/" + mcVersion + "/client-" + mcVersion + ".jar");
            if (!clientTarget.isFile()) {
                File localJar = new File(new File(new File(gameDir, "versions"), mcVersion),
                        mcVersion + ".jar");
                if (localJar.isFile()) {
                    File parent = clientTarget.getParentFile();
                    if (parent != null) {
                        parent.mkdirs();
                    }
                    try {
                        java.nio.file.Files.createLink(clientTarget.toPath(), localJar.toPath());
                    } catch (Throwable linkFailed) {
                        try {
                            java.nio.file.Files.copy(localJar.toPath(), clientTarget.toPath(),
                                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                        } catch (Exception ignored) {
                            // 复制失败就让安装器自己下
                        }
                    }
                    if (clientTarget.isFile()) {
                        l.onLog("已复用本地客户端 jar：versions/" + mcVersion + "/" + mcVersion
                                + ".jar → libraries/net/minecraft/client/…（省 20+ MB 下载）");
                    }
                }
            }
        } catch (Exception e) {
            // 数据依赖解析失败不影响安装：安装器会自己下载
            l.onLog("安装器数据依赖解析失败（" + brief(e.getMessage()) + "），交由安装器自行下载");
        }
        return items;
    }

    /** 读取 install_profile.json 的完整内容（现代/旧版都有）。 */
    private static Map<String, Object> readProfileRaw(File installer) {
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(installer)) {
            java.util.zip.ZipEntry entry = zip.getEntry("install_profile.json");
            if (entry == null) {
                return null;
            }
            java.io.InputStream in = zip.getInputStream(entry);
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            try {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                }
            } finally {
                in.close();
            }
            return Json.obj(Json.parse(new String(out.toByteArray(), "UTF-8")));
        } catch (Exception e) {
            return null;
        }
    }

    /** 读取 install_profile.json 的 data 段。 */
    private static Map<String, Object> readProfileData(File installer) {
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(installer)) {
            java.util.zip.ZipEntry entry = zip.getEntry("install_profile.json");
            if (entry == null) {
                return null;
            }
            java.io.InputStream in = zip.getInputStream(entry);
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            try {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                }
            } finally {
                in.close();
            }
            Map<String, Object> profile = Json.obj(Json.parse(
                    new String(out.toByteArray(), "UTF-8")));
            return profile == null ? null : Json.obj(profile.get("data"));
        } catch (Exception e) {
            return null;
        }
    }

    /** 从 data 值里提取 maven 坐标（`[...]`）并转成下载任务。 */
    private static void collectDataRefs(Object value, File gameDir, String mcVersion,
                                        List<BulkDownload.Item> items) {
        if (value == null) {
            return;
        }
        if (value instanceof Map) {
            for (Object nested : ((Map<?, ?>) value).values()) {
                collectDataRefs(nested, gameDir, mcVersion, items);
            }
            return;
        }
        String text = String.valueOf(value).trim();
        int open = text.indexOf('[');
        if (open < 0) {
            return;
        }
        int close = text.indexOf(']', open);
        String coord = close > open ? text.substring(open + 1, close) : text.substring(open + 1);
        coord = coord.replace("'", "").replace("\"", "").trim();
        if (coord.isEmpty()) {
            return;
        }
        // group:artifact:version[:classifier][@ext]
        String ext = "jar";
        int at = coord.indexOf('@');
        if (at > 0) {
            ext = coord.substring(at + 1).trim();
            coord = coord.substring(0, at);
        }
        String[] parts = coord.split(":");
        if (parts.length < 3) {
            return;
        }
        String group = parts[0].replace('.', '/');
        String artifact = parts[1];
        String version = parts[2];
        String classifier = parts.length >= 4 ? parts[3] : "";
        if (classifier.isEmpty() && "net.minecraft".equals(parts[0])
                && "client".equals(artifact)) {
            // 原版客户端 jar 已经在上面用本地文件补过
            return;
        }
        if (("net.minecraftforge".equals(parts[0]) && "forge".equals(artifact))
                || ("net.neoforged".equals(parts[0]) && "neoforge".equals(artifact))) {
            return;   // 加载器自身的 @zip 并不存在，别浪费请求
        }
        if ("net.minecraft".equals(parts[0])
                && ("client".equals(artifact) || "server".equals(artifact))) {
            // 客户端 jar 已经在 prefetchInstallerData 里用本地文件链接好了，
            // server / mappings 这类由安装器自己处理，别为了它们去试一堆 404。
            return;
        }
        String zipName = artifact + "-" + version + ".zip";
        if (!"jar".equals(ext) || !classifier.isEmpty()) {
            // 形如 mcp_config:…:mappings@txt / net.minecraft:client:…:mappings@txt：
            // 真正的可下载原件是 <artifact>-<version>.zip，安装器会自己从里面解出 txt。
            // 预取这个 zip 就能让安装器的「下载」变成纯本地解压。
            String zipPath = group + "/" + artifact + "/" + version + "/" + zipName;
            File zipDest = new File(new File(gameDir, "libraries"), zipPath);
            if (!BulkDownload.isComplete(new BulkDownload.Item("x", zipDest, 0, ""))) {
                List<String> zipCandidates =
                        Mirrors.candidates("https://maven.minecraftforge.net/" + zipPath);
                BulkDownload.Item zipItem = new BulkDownload.Item(zipCandidates.get(0), zipDest, 0, "");
                zipItem.fallbackUrl = "https://maven.minecraftforge.net/" + zipPath;
                for (int i = 1; i < zipCandidates.size(); i++) {
                    if (!zipCandidates.get(i).equals(zipItem.url)) {
                        zipItem.candidates.add(zipCandidates.get(i));
                    }
                }
                zipItem.label = zipName;
                items.add(zipItem);
            }
            return;
        }
        String file = artifact + "-" + version + "." + ext;
        String path = group + "/" + artifact + "/" + version + "/" + file;
        File dest = new File(new File(gameDir, "libraries"), path);
        if (BulkDownload.isComplete(new BulkDownload.Item("x", dest, 0, ""))) {
            return;
        }
        List<String> candidates = Mirrors.candidates("https://maven.minecraftforge.net/" + path);
        BulkDownload.Item item = new BulkDownload.Item(candidates.get(0), dest, 0, "");
        item.fallbackUrl = "https://maven.minecraftforge.net/" + path;
        for (int i = 1; i < candidates.size(); i++) {
            if (!candidates.get(i).equals(item.url)) {
                item.candidates.add(candidates.get(i));
            }
        }
        item.label = file;
        items.add(item);
    }

    private static String shortName(String name) {
        if (name == null) {
            return "";
        }
        String text = name.substring(name.lastIndexOf('/') + 1);
        return text.length() > 48 ? text.substring(0, 48) + "…" : text;
    }

    /** 人类可读的字节数（日志/状态用）。 */
    static String humanBytes(long bytes) {
        if (bytes <= 0) {
            return "大小未知";
        }
        double kb = bytes / 1024.0;
        if (kb < 1024) {
            return String.format("%.0f KB", kb);
        }
        double mb = kb / 1024.0;
        return mb < 1024 ? String.format("%.1f MB", mb) : String.format("%.2f GB", mb / 1024.0);
    }

    /** 安装器可用的 Java 列表（去重）：用户指定 → 版本要求 → 当前 JVM。 */
    private static List<String> installerJavaCandidates(String configured, String mcVersion) {
        List<String> out = new ArrayList<String>();
        if (configured != null && !configured.trim().isEmpty()) {
            out.add(configured.trim());
        }
        int required = 0;
        try {
            required = Compatibility.estimateJava(mcVersion);
        } catch (Throwable ignored) {
            required = 0;
        }
        JavaRuntime best = JavaRuntime.bestFor(required);
        if (best != null && !out.contains(best.path)) {
            out.add(best.path);
        }
        JavaRuntime current = JavaRuntime.current();
        if (current != null && !out.contains(current.path)) {
            out.add(current.path);
        }
        if (out.isEmpty()) {
            out.add("");
        }
        return out;
    }

    /** 日志用的短消息（截断 + 去换行）。 */
    private static String brief(String message) {
        if (message == null) {
            return "";
        }
        String text = message.replace('\n', ' ').trim();
        return text.length() > 120 ? text.substring(0, 120) + "…" : text;
    }

    private static String briefJava(String path) {
        if (path == null || path.isEmpty()) {
            return "当前 JVM";
        }
        try {
            JavaRuntime rt = JavaRuntime.probe(path);
            return rt == null ? new File(path).getName() : "Java " + rt.major;
        } catch (Throwable e) {
            return new File(path).getName();
        }
    }

    /** 运行安装器并转发输出，返回退出码。 */
    private static int runInstaller(File installer, File gameDir, String javaPath, String kind,
                                    Listener l, HttpUtil.CancelCheck cancel) throws Exception {
        List<String> cmd = new ArrayList<String>();
        cmd.add(javaExecutable(javaPath));
        cmd.add("-jar");
        cmd.add(installer.getAbsolutePath());
        cmd.add("--installClient");
        cmd.add(gameDir.getAbsolutePath());

        ProcessBuilder pb = new ProcessBuilder(cmd);
        // 安装器会把 <installer>.log 写到当前工作目录；用安装器缓存目录作为 cwd，
        // 避免在 .minecraft 根目录留下日志文件。目标目录仍由 --installClient 指定。
        File workDir = installer.getParentFile();
        pb.directory(workDir != null && workDir.isDirectory() ? workDir : gameDir);
        pb.redirectErrorStream(true);
        final Process p = pb.start();
        try {
            // 安装器输出在 Windows 上是系统代码页（GBK），Linux 上是 UTF-8：
            // 逐行自适应解码，避免日志乱码。
            java.io.InputStream in = p.getInputStream();
            final java.util.concurrent.atomic.AtomicBoolean aborted =
                    new java.util.concurrent.atomic.AtomicBoolean(false);
            try {
                com.forgottenmelody.util.Text.pumpLines(in,
                        new com.forgottenmelody.util.Text.LineSink() {
                            @Override
                            public void line(String text) {
                                if (cancel != null && cancel.isCancelled()) {
                                    aborted.set(true);
                                    p.destroy();
                                    return;
                                }
                                if (!text.trim().isEmpty()) {
                                    l.onLog("[installer] " + text);
                                }
                            }
                        });
            } finally {
                in.close();
            }
            if (aborted.get()) {
                throw new IOException("已取消安装");
            }
        } finally {
            // 让进程退出后由 waitFor 收尾。
        }
        return p.waitFor();
    }

    /** 安装器内嵌的安装描述（旧版 Forge 用）。 */
    private static final class ProfileInstall {
        String id;
        Map<String, Object> versionInfo;
        /** install_profile.json 顶层的 libraries（安装器自己要用的，含 processors 依赖）。 */
        List<Object> libraries;
        String filePath;
        boolean canInstallWithoutInstaller;
    }

    /** 读取 install_profile.json；不存在或不是旧格式时返回 null。 */
    private static ProfileInstall readProfile(File installer) {
        java.util.zip.ZipFile zip = null;
        try {
            zip = new java.util.zip.ZipFile(installer);
            java.util.zip.ZipEntry entry = zip.getEntry("install_profile.json");
            if (entry == null) {
                return null;
            }
            java.io.InputStream in = zip.getInputStream(entry);
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            try {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                }
            } finally {
                in.close();
            }
            Map<String, Object> profile = Json.obj(Json.parse(
                    new String(out.toByteArray(), "UTF-8")));
            if (profile == null) {
                return null;
            }
            ProfileInstall result = new ProfileInstall();
            Map<String, Object> versionInfo = Json.obj(profile.get("versionInfo"));
            Map<String, Object> install = Json.obj(profile.get("install"));
            if (versionInfo == null || install == null) {
                return null;
            }
            result.versionInfo = versionInfo;
            result.libraries = Json.list(profile.get("libraries"));
            result.id = Json.str(versionInfo.get("id"), "");
            result.filePath = Json.str(install.get("filePath"), "");
            List<Object> processors = Json.list(profile.get("processors"));
            boolean hasProcessors = processors != null && !processors.isEmpty();
            // 1.13+ 的安装器需要运行 processors 才有完整产物；旧版没有，可以直接铺文件。
            result.canInstallWithoutInstaller = !hasProcessors && !result.id.isEmpty();
            return result;
        } catch (Exception e) {
            return null;
        } finally {
            if (zip != null) {
                try {
                    zip.close();
                } catch (IOException ignored) {
                    // 忽略。
                }
            }
        }
    }

    /** 直接按 install_profile.json + 内嵌 universal jar 安装（1.12.2 及更早）。 */
    private static Result installFromProfile(ProfileInstall profile, File installer, File gameDir,
                                             String kind, String mcVersion, String loader,
                                             Listener l, DownloadSource source, int segments,
                                             HttpUtil.CancelCheck cancel) throws Exception {
        // 1. 写版本 JSON
        File versionDir = new File(new File(gameDir, "versions"), profile.id);
        if (!versionDir.isDirectory() && !versionDir.mkdirs()) {
            throw new IOException("无法创建版本目录：" + versionDir);
        }
        File jsonFile = new File(versionDir, profile.id + ".json");
        Writer w = new OutputStreamWriter(new FileOutputStream(jsonFile), StandardCharsets.UTF_8);
        try {
            w.write(Json.stringify(profile.versionInfo));
        } finally {
            w.close();
        }
        l.onLog("已写入版本 JSON：" + jsonFile.getName());

        // 2. 把内嵌的 universal jar 放到版本 JSON 引用的 maven 路径
        String artifactPath = null;
        List<Object> libraries = Json.list(profile.versionInfo.get("libraries"));
        if (libraries != null) {
            for (Object o : libraries) {
                Map<String, Object> lib = Json.obj(o);
                if (lib == null) {
                    continue;
                }
                String name = Json.str(lib.get("name"), "");
                if (!name.startsWith("net.minecraftforge:forge:")
                        && !name.startsWith("net.neoforged:neoforge:")) {
                    continue;
                }
                Map<String, Object> downloads = Json.obj(lib.get("downloads"));
                Map<String, Object> artifact = downloads == null ? null
                        : Json.obj(downloads.get("artifact"));
                if (artifact != null && Json.str(artifact.get("path")) != null) {
                    artifactPath = Json.str(artifact.get("path"));
                } else {
                    String[] parts = name.split(":");
                    if (parts.length >= 3) {
                        artifactPath = parts[0].replace('.', '/') + "/" + parts[1] + "/" + parts[2]
                                + "/" + parts[1] + "-" + parts[2] + ".jar";
                    }
                }
                break;
            }
        }
        if (artifactPath == null || profile.filePath.isEmpty()) {
            throw new Exception("安装器缺少 universal jar 信息，无法离线安装");
        }
        File libraryJar = new File(new File(gameDir, "libraries"), artifactPath);
        if (!libraryJar.isDirectory() && !libraryJar.getParentFile().isDirectory()
                && !libraryJar.getParentFile().mkdirs()) {
            throw new IOException("无法创建目录：" + libraryJar.getParentFile());
        }
        java.util.zip.ZipFile zip = new java.util.zip.ZipFile(installer);
        try {
            java.util.zip.ZipEntry entry = zip.getEntry(profile.filePath);
            if (entry == null) {
                throw new Exception("安装器内没有找到 " + profile.filePath);
            }
            java.io.InputStream in = zip.getInputStream(entry);
            java.io.OutputStream out = new FileOutputStream(libraryJar);
            try {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                }
            } finally {
                out.close();
                in.close();
            }
        } finally {
            zip.close();
        }
        l.onLog("已放置加载器 jar：" + artifactPath + "（" + libraryJar.length() + " B）");
        // 免运行安装器的路径以前只铺 JSON + universal jar，运行库要等首次启动才下载；
        // 这里直接用并行下载器（含镜像回退 + SHA-1 校验）一次补齐，安装完即可开玩。
        prefetchLibraries(gameDir, profile.versionInfo, source, segments, l, cancel);
        l.onStatus("已安装 " + kind + " " + loader + "（" + mcVersion + "，免运行安装器）");
        return new Result(profile.id, loader, jsonFile);
    }

    /**
     * 找到安装器生成的版本目录。
     *
     * <p>命名有三套：现代 Forge {@code <mc>-forge-<loader>}、旧版 Forge
     * {@code <mc>-Forge<loader>-<mc>}（大写 F、带 mc 后缀）、NeoForge {@code neoforge-<loader>}。
     * 以前旧版只试了现代写法，然后「扫描到任意含 forge 的目录就返回」——多版本共存时会挑到
     * 别的 MC/加载器版本，整合包继承到错误的父版本，启动直接崩。
     */
    private static String detectInstalledVersion(File gameDir, String kind, String mcVersion, String loader) {
        String mc = mcVersion == null ? "" : mcVersion.trim();
        String ver = loader == null ? "" : loader.trim();
        boolean neoforge = "neoforge".equals(kind);
        List<String> exact = new ArrayList<String>();
        if (neoforge) {
            exact.add("neoforge-" + ver);
            exact.add(mc + "-neoforge-" + ver);
        } else {
            exact.add(mc + "-forge-" + ver);
            exact.add(mc + "-Forge" + ver + "-" + mc);
            exact.add(mc + "-Forge" + ver);
            exact.add("forge-" + ver);
        }
        for (String name : exact) {
            if (versionJsonExists(gameDir, name)) {
                return name;
            }
        }
        // 扫描兜底：必须同时匹配「类型 + 加载器版本 + MC 版本」，找不到再退到「类型 + 版本」。
        File versionsDir = new File(gameDir, "versions");
        File[] dirs = versionsDir.listFiles();
        if (dirs == null) {
            return null;
        }
        String lowerVer = ver.toLowerCase(java.util.Locale.ROOT);
        String lowerMc = mc.toLowerCase(java.util.Locale.ROOT);
        String looseMatch = null;
        for (File dir : dirs) {
            String name = dir.getName();
            if (!versionJsonExists(gameDir, name)) {
                continue;
            }
            String lower = name.toLowerCase(java.util.Locale.ROOT);
            boolean kindOk = neoforge ? lower.contains("neoforge") : lower.contains("forge");
            if (!kindOk) {
                continue;
            }
            if (!lowerVer.isEmpty() && !lower.contains(lowerVer)) {
                continue;
            }
            if (!lowerMc.isEmpty() && (lower.contains(lowerMc) || inheritsFrom(gameDir, name, mc))) {
                return name;
            }
            if (looseMatch == null) {
                looseMatch = name;
            }
        }
        return looseMatch;
    }

    private static boolean versionJsonExists(File gameDir, String id) {
        return id != null && !id.isEmpty()
                && new File(new File(new File(gameDir, "versions"), id), id + ".json").isFile();
    }

    /** 该版本 JSON 的 inheritsFrom 是否等于指定版本。 */
    private static boolean inheritsFrom(File gameDir, String id, String parent) {
        try {
            File json = new File(new File(new File(gameDir, "versions"), id), id + ".json");
            if (!json.isFile()) {
                return false;
            }
            String text = new String(java.nio.file.Files.readAllBytes(json.toPath()), "UTF-8");
            Map<String, Object> m = Json.obj(Json.parse(text));
            String from = m == null ? null : Json.str(m.get("inheritsFrom"));
            return parent.equalsIgnoreCase(from);
        } catch (Exception e) {
            return false;
        }
    }

    private static String javaExecutable(String configured) {
        if (configured != null && !configured.trim().isEmpty()) {
            return configured;
        }
        String home = System.getProperty("java.home");
        String name = MinecraftLauncher.isWindows() ? "java.exe" : "java";
        File f = new File(new File(home, "bin"), name);
        return f.isFile() ? f.getAbsolutePath() : name;
    }

    private static String urlEncode(String s) {
        try {
            return java.net.URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }
}
