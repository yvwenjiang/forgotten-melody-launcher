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
    public static Result install(Type type, String mcVersion, String loaderVersion, File gameDir,
                                 String javaPath, int segments, Listener l, HttpUtil.CancelCheck cancel,
                                 DownloadSource source) throws Exception {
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
        switch (type) {
            case FABRIC:
                return installFabricLike(source.fabricMetaBase() + V2,
                        "https://meta.fabricmc.net/v2", "fabric", mc, loaderVer, gameDir, l);
            case QUILT:
                return installFabricLike(source.quiltMetaBase() + V3,
                        "https://meta.quiltmc.org/v3", "quilt", mc, loaderVer, gameDir, l);
            case FORGE:
                return installForgeLike(source.forgeMavenBase()
                                + "/net/minecraftforge/forge/" + mc + "-" + loaderVer + "/forge-"
                                + mc + "-" + loaderVer + "-installer.jar",
                        "https://maven.minecraftforge.net/net/minecraftforge/forge/" + mc + "-" + loaderVer
                                + "/forge-" + mc + "-" + loaderVer + "-installer.jar",
                        "forge", mc, loaderVer, gameDir, javaPath, segments, l, cancel);
            case NEOFORGE:
                return installForgeLike(source.neoForgeMavenBase()
                                + "/net/neoforged/neoforge/" + loaderVer + "/neoforge-" + loaderVer
                                + "-installer.jar",
                        "https://maven.neoforged.net/releases/net/neoforged/neoforge/" + loaderVer
                                + "/neoforge-" + loaderVer + "-installer.jar",
                        "neoforge", mc, loaderVer, gameDir, javaPath, segments, l, cancel);
            default:
                throw new Exception("未知的加载器类型");
        }
    }

    /**
     * Forge/NeoForge 安装器要求目标目录里已有 {@code launcher_profiles.json}，
     * 否则直接报 “you need to run the launcher first”。这里补一个最小可用文件。
     */
    static void ensureLauncherProfiles(File gameDir) throws IOException {
        File f = new File(gameDir, "launcher_profiles.json");
        if (f.isFile() && f.length() > 0) {
            return;
        }
        Writer w = new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8);
        try {
            w.write("{\"profiles\":{},\"settings\":{\"language\":\"zh_CN\"},\"version\":3}");
        } finally {
            w.close();
        }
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
                                            File gameDir, Listener l) throws Exception {
        l.onStatus("正在获取 " + kind + " " + loader + " 安装信息...");
        String suffix = "/versions/loader/" + urlEncode(mcVersion) + "/" + urlEncode(loader) + "/profile/json";
        String profile = getWithFallback(metaBase + suffix, officialBase + suffix);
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
        l.onStatus("已安装 " + kind + " " + loader + "（" + mcVersion + "）");
        return new Result(id, loader, json);
    }

    /** Forge / NeoForge：下载官方安装器并运行 {@code --installClient}。 */
    private static Result installForgeLike(String url, String officialUrl, String kind, String mcVersion,
                                           String loader, File gameDir, String javaPath, int segments,
                                           Listener l, HttpUtil.CancelCheck cancel) throws Exception {
        String fileName = url.substring(url.lastIndexOf('/') + 1);

        ensureLauncherProfiles(gameDir);

        File installerDir = new File(gameDir, "installers");
        if (!installerDir.isDirectory() && !installerDir.mkdirs()) {
            throw new IOException("无法创建目录：" + installerDir);
        }
        File installer = new File(installerDir, fileName);
        if (!installer.isFile() || installer.length() == 0) {
            l.onStatus("下载安装器 " + fileName);
            final Listener fl = l;
            HttpUtil.ProgressCallback pc = new HttpUtil.ProgressCallback() {
                @Override
                public void onProgress(long downloaded, long total) {
                    fl.onProgress(downloaded, total);
                }
            };
            try {
                FileDownloader.download(url, installer, segments, pc, cancel);
            } catch (IOException e) {
                if (officialUrl == null || officialUrl.equals(url)) {
                    throw e;
                }
                l.onLog("镜像下载安装器失败（" + e.getMessage() + "），改用官方地址重试");
                if (installer.isFile()) {
                    installer.delete();
                }
                FileDownloader.download(officialUrl, installer, segments, pc, cancel);
            }
        } else {
            l.onLog("安装器已存在：" + fileName);
        }

        int code = 1;
        for (int attempt = 1; attempt <= 2; attempt++) {
            l.onStatus("正在运行 " + kind + " 安装器（第 " + attempt + " 次，会联网下载依赖，请耐心等待）...");
            code = runInstaller(installer, gameDir, javaPath, kind, l, cancel);
            if (code == 0) {
                break;
            }
            if (attempt == 1) {
                l.onLog(kind + " 安装器第 1 次运行未完成（常见原因：个别库下载超时），自动重试一次");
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
        pb.directory(gameDir);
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

    /** 安装器生成的版本目录名并不统一，这里按内容探测。 */
    private static String detectInstalledVersion(File gameDir, String kind, String mcVersion, String loader) {
        String forgeName = mcVersion + "-forge-" + loader;
        List<String> candidates = new ArrayList<String>();
        if ("forge".equals(kind)) {
            candidates.add(forgeName);
            candidates.add("forge-" + loader);
        } else {
            candidates.add("neoforge-" + loader);
            candidates.add(mcVersion + "-neoforge-" + loader);
        }
        for (String c : candidates) {
            if (new File(new File(new File(gameDir, "versions"), c), c + ".json").isFile()) {
                return c;
            }
        }
        // 兜底：扫描 versions/ 找包含关键字的最新目录。
        File versionsDir = new File(gameDir, "versions");
        File[] dirs = versionsDir.listFiles();
        if (dirs != null) {
            for (File d : dirs) {
                String n = d.getName();
                boolean matches = "forge".equals(kind)
                        ? (n.contains("forge") && !n.startsWith("neoforge"))
                        : n.startsWith("neoforge");
                if (matches && new File(d, n + ".json").isFile()) {
                    return n;
                }
            }
        }
        return null;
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
