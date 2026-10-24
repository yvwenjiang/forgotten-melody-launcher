package com.forgottenmelody.mc;

import com.forgottenmelody.download.HttpUtil;
import com.forgottenmelody.util.Json;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * CurseForge 整合包支持（可选，需要用户自备 API Key）。
 *
 * <p>CurseForge 的 {@code manifest.json} 只给出 {@code projectID}/{@code fileID}，
 * 真实下载地址必须通过其官方 API 换取；API 需要免费申请的个人 Key
 * （{@code https://console.curseforge.com/} → API Keys）。没有 Key 时启动器不会
 * 尝试“猜”下载地址，而是明确提示，避免装出一堆损坏文件。
 *
 * <p>只使用两个端点：文件详情 {@code /v1/mods/{modId}/files/{fileId}}（拿 downloadUrl）
 * 和 Key 校验 {@code /v1/games/432}（Minecraft）。Key 以 {@code x-api-key} 头发送。
 */
public final class CurseForge {

    public static final String API = "https://api.curseforge.com/v1";
    /**
     * 无需 API Key 的公共反代（curse.tools 提供的 CurseForge v1 兼容接口）。
     *
     * <p>注意：该反代自 2026 年起被 Cloudflare 拦截（返回 403），因此不再作为唯一来源。
     * 没有 Key 时会自动退到 <b>cfwidget</b>（项目/文件元数据）+ CurseForge CDN
     * （{@code mediafilez.forgecdn.net} / {@code edge.forgecdn.net}），
     * 这样「按 ID/链接安装模组」和「整合包安装」仍然可用。
     */
    public static final String PROXY = "https://api.curse.tools/v1/cf";

    /**
     * 内置公共 API Key（发版时把可用的公共 Key 填进来即可全量走官方接口）。
     *
     * <p>没有可用公共 Key 时留空：此时无 Key 走 cfwidget + CDN（功能完整），
     * 玩家也可以在设置里填自己的 Key 或加速地址。
     */
    public static final String PUBLIC_KEY = "";

    /** 玩家/内置的 Key 解析：自己的优先，其次内置公共 Key。 */
    public static String effectiveKey(String apiKey) {
        if (apiKey != null && !apiKey.trim().isEmpty()) {
            return apiKey.trim();
        }
        return PUBLIC_KEY == null ? "" : PUBLIC_KEY.trim();
    }

    /** 加速地址（设置里可改，例如国内镜像的 /v1 前缀）。 */
    private static volatile String apiBaseOverride = "";

    public static void setApiBase(String base) {
        String value = base == null ? "" : base.trim();
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        apiBaseOverride = value;
    }

    public static String getApiBase() {
        return apiBaseOverride;
    }

    /** 有 Key 用官方 API（可被加速地址覆盖），没有则用 cfwidget / 反代。 */
    static String base(String apiKey) {
        if (apiBaseOverride != null && !apiBaseOverride.isEmpty()) {
            String value = apiBaseOverride;
            if (!value.toLowerCase(Locale.ROOT).contains("/v1")) {
                value = value + "/v1";
            }
            return value;
        }
        return effectiveKey(apiKey).isEmpty() ? PROXY : API;
    }

    /** 401/403：Key 无效或反代被拦。 */
    static boolean isAuthError(Throwable t) {
        String message = t == null ? "" : String.valueOf(t.getMessage()).toLowerCase(Locale.ROOT);
        return message.contains("http 401") || message.contains("http 403")
                || message.contains("unauthorized") || message.contains("forbidden");
    }
    /** CurseForge 的 Minecraft 游戏 ID。 */
    public static final int MINECRAFT_GAME_ID = 432;

    /** 一个可下载文件。 */
    public static final class FileRef {
        public String url;
        public String fileName;
        public long size;

        public boolean usable() {
            return url != null && !url.isEmpty();
        }
    }

    /** 加载器对应的 CurseForge modLoaderType。 */
    public static int loaderType(String loader) {
        if (loader == null) {
            return 0;
        }
        if ("forge".equalsIgnoreCase(loader)) {
            return 1;
        }
        if ("fabric".equalsIgnoreCase(loader)) {
            return 4;
        }
        if ("quilt".equalsIgnoreCase(loader)) {
            return 5;
        }
        if ("neoforge".equalsIgnoreCase(loader)) {
            return 6;
        }
        return 0;
    }

    /** classId：6 = 模组。 */
    public static final int CLASS_MODS = 6;

    private CurseForge() {
    }

    // ---------------------------------------------------------------- 解析结果缓存
    //
    // CurseForge 整合包的每个文件都要「projectID + fileID → 下载地址」解析一次，
    // 300 个模组就是 300 次请求（重装/修补时还会再来一遍）。
    // 这里把结果落盘缓存（key = projectID/fileID），过期或失效时才重新请求。

    private static final Map<String, FileRef> RESOLVE_CACHE =
            java.util.Collections.synchronizedMap(new java.util.LinkedHashMap<String, FileRef>());
    private static boolean cacheLoaded;

    private static File cacheFile() {
        return new File(Paths.cache(), "cf-files.json");
    }

    private static synchronized void loadCache() {
        if (cacheLoaded) {
            return;
        }
        cacheLoaded = true;
        File file = cacheFile();
        if (!file.isFile()) {
            return;
        }
        try {
            String text = com.forgottenmelody.util.Text.readOrNull(file);
            Map<String, Object> root = text == null ? null
                    : com.forgottenmelody.util.Json.obj(com.forgottenmelody.util.Json.parse(text));
            if (root == null) {
                return;
            }
            for (Map.Entry<String, Object> e : root.entrySet()) {
                Map<String, Object> m = com.forgottenmelody.util.Json.obj(e.getValue());
                if (m == null) {
                    continue;
                }
                FileRef ref = new FileRef();
                ref.url = com.forgottenmelody.util.Json.str(m.get("url"), "");
                ref.fileName = com.forgottenmelody.util.Json.str(m.get("name"), "");
                ref.size = com.forgottenmelody.util.Json.lng(m.get("size"), 0);
                if (ref.url.isEmpty() || !looksLikeFileUrl(ref.url)) {
                    // 旧缓存里可能存了反代失效时的 HTML/接口地址，直接丢弃
                    continue;
                }
                RESOLVE_CACHE.put(e.getKey(), ref);
            }
        } catch (Exception ignored) {
            // 缓存损坏按空处理
        }
    }

    /** 下载地址看起来像不像一个真实文件。 */
    public static boolean looksLikeFileUrl(String url) {
        if (url == null) {
            return false;
        }
        String lower = url.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            return lower.contains(".jar") || lower.contains(".zip") || lower.contains(".mrpack")
                    || lower.contains(".7z") || lower.contains(".litemod");
        }
        return false;
    }

    private static void saveCache() {
        Map<String, Object> root = new java.util.LinkedHashMap<String, Object>();
        synchronized (RESOLVE_CACHE) {
            int guard = 0;
            for (Map.Entry<String, FileRef> e : RESOLVE_CACHE.entrySet()) {
                if (guard++ >= 5000) {
                    break;
                }
                Map<String, Object> m = new java.util.LinkedHashMap<String, Object>();
                m.put("url", e.getValue().url);
                m.put("name", e.getValue().fileName);
                m.put("size", e.getValue().size);
                root.put(e.getKey(), m);
            }
        }
        try {
            com.forgottenmelody.util.Text.write(cacheFile(),
                    com.forgottenmelody.util.Json.stringify(root));
        } catch (Exception ignored) {
            // 缓存写失败不影响使用
        }
    }

    /** 带缓存的文件解析（重装/修补整合包时省掉几百次请求）。 */
    public static FileRef resolveCached(String apiKey, long projectId, long fileId)
            throws Exception {
        loadCache();
        String key = projectId + "/" + fileId;
        FileRef cached = RESOLVE_CACHE.get(key);
        if (cached != null && !cached.url.isEmpty()) {
            return cached;
        }
        FileRef ref = resolve(apiKey, projectId, fileId);
        if (ref != null && ref.url != null && looksLikeFileUrl(ref.url)) {
            RESOLVE_CACHE.put(key, ref);
            saveCache();
        }
        return ref;
    }

    /** 搜索模组，结果转成统一的 {@link Modrinth.Project} 结构（source=curseforge）。 */
    public static List<Modrinth.Project> search(String apiKey, String query, String loader,
                                                String mcVersion, String sort, int offset,
                                                int limit) throws IOException {
        boolean hasKey = !effectiveKey(apiKey).isEmpty();
        if (!hasKey) {
            // 没有 Key：公共反代已被 Cloudflare 拦截。支持「粘 ID / 粘链接 / 粘 slug」
            // 直接定位项目，其余搜索给出可操作的提示。
            Modrinth.Project single = lookupProject(query);
            if (single != null) {
                List<Modrinth.Project> out = new ArrayList<Modrinth.Project>();
                out.add(single);
                return out;
            }
            try {
                return searchViaProxy(effectiveKey(apiKey), query, loader, mcVersion, sort, offset, limit);
            } catch (Exception e) {
                throw new IOException("CurseForge 搜索接口需要 API Key（免费申请）："
                        + "可在设置里填 CurseForge Key，或直接粘贴模组 ID / 项目链接来安装。"
                        + "当前反代不可用：" + briefMessage(e));
            }
        }
        try {
            return searchViaProxy(effectiveKey(apiKey), query, loader, mcVersion, sort, offset, limit);
        } catch (IOException e) {
            if (isAuthError(e)) {
                Modrinth.Project single = lookupProject(query);
                if (single != null) {
                    List<Modrinth.Project> out = new ArrayList<Modrinth.Project>();
                    out.add(single);
                    return out;
                }
            }
            throw e;
        }
    }

    /** 官方 API / 反代的搜索。 */
    private static List<Modrinth.Project> searchViaProxy(String apiKey, String query, String loader,
                                                         String mcVersion, String sort, int offset,
                                                         int limit) throws IOException {
        StringBuilder url = new StringBuilder(base(apiKey)).append("/mods/search?gameId=")
                .append(MINECRAFT_GAME_ID).append("&classId=").append(CLASS_MODS)
                .append("&pageSize=").append(Math.max(1, Math.min(50, limit)))
                .append("&index=").append(Math.max(0, offset))
                .append("&sortField=").append(sortField(sort))
                .append("&sortOrder=desc");
        if (query != null && !query.trim().isEmpty()) {
            url.append("&searchFilter=").append(Modrinth.encode(query.trim()));
        }
        if (mcVersion != null && !mcVersion.isEmpty()) {
            url.append("&gameVersion=").append(Modrinth.encode(mcVersion));
        }
        int loaderType = loaderType(loader);
        if (loaderType > 0) {
            url.append("&modLoaderType=").append(loaderType);
        }
        String body = HttpUtil.getString(url.toString(), headers(apiKey));
        Map<String, Object> root = Json.obj(Json.parse(body));
        List<Object> data = root == null ? null : Json.list(root.get("data"));
        List<Modrinth.Project> out = new ArrayList<Modrinth.Project>();
        if (data == null) {
            return out;
        }
        for (Object o : data) {
            Map<String, Object> m = Json.obj(o);
            if (m == null) {
                continue;
            }
            Modrinth.Project p = new Modrinth.Project();
            p.source = "curseforge";
            p.cfId = Json.lng(m.get("id"), 0);
            p.id = String.valueOf(p.cfId);
            p.slug = p.id;
            p.title = Json.str(m.get("name"), p.id);
            p.description = Json.str(m.get("summary"), "");
            p.downloads = Json.lng(m.get("downloadCount"), 0);
            p.projectType = "mod";
            Map<String, Object> logo = Json.obj(m.get("logo"));
            p.iconUrl = logo == null ? null : Json.str(logo.get("thumbnailUrl"));
            out.add(p);
        }
        return out;
    }

    /**
     * 无 Key 时按「项目 ID / CurseForge 链接 / slug」定位单个项目。
     *
     * @return 定位不到时返回 null
     */
    public static Modrinth.Project lookupProject(String text) {
        if (text == null) {
            return null;
        }
        String query = text.trim();
        if (query.isEmpty()) {
            return null;
        }
        String id = null;
        String slug = null;
        if (query.matches("\\d{3,9}")) {
            id = query;
        } else {
            java.util.regex.Matcher url = java.util.regex.Pattern
                    .compile("curseforge\\.com/minecraft/(?:mc-mods|modpacks|texture-packs|worlds)/"
                            + "([a-z0-9\\-_]+)")
                    .matcher(query.toLowerCase(Locale.ROOT));
            if (url.find()) {
                slug = url.group(1);
            } else if (query.matches("[a-z0-9][a-z0-9\\-_]{2,60}")
                    && !query.contains(" ")) {
                slug = query.toLowerCase(Locale.ROOT);
            }
        }
        if (id == null && slug == null) {
            return null;
        }
        try {
            String url = id != null ? "https://api.cfwidget.com/" + id
                    : "https://api.cfwidget.com/minecraft/mc-mods/" + slug;
            String body = widgetGet(url);
            Map<String, Object> project = Json.obj(Json.parse(body));
            if (project == null) {
                return null;
            }
            long projectId = Json.lng(project.get("id"), 0);
            if (projectId <= 0) {
                return null;
            }
            WIDGET_CACHE.put(projectId, project);
            Modrinth.Project p = new Modrinth.Project();
            p.source = "curseforge";
            p.cfId = projectId;
            p.id = String.valueOf(projectId);
            p.slug = Json.str(project.get("slug"), p.id);
            p.title = Json.str(project.get("title"), p.id);
            p.description = stripHtml(Json.str(project.get("summary"), ""));
            p.downloads = Json.lng(project.get("downloads"), 0);
            p.projectType = "mod";
            Map<String, Object> thumb = Json.obj(project.get("thumbnail"));
            p.iconUrl = thumb == null ? null : Json.str(thumb.get("url"));
            return p;
        } catch (Exception e) {
            return null;
        }
    }

    private static String briefMessage(Throwable t) {
        String message = t == null ? "" : t.getMessage();
        if (message == null || message.isEmpty()) {
            return t == null ? "未知错误" : t.getClass().getSimpleName();
        }
        return message.length() > 120 ? message.substring(0, 120) + "…" : message;
    }

    /** 某个项目适配当前环境的文件（新→旧），转成统一的 Version 结构。 */
    public static List<Modrinth.Version> files(String apiKey, long modId, String loader,
                                               String mcVersion) throws IOException {
        if (effectiveKey(apiKey).isEmpty()) {
            try {
                return filesFromWidget(modId, loader, mcVersion);
            } catch (Exception e) {
                // cfwidget 也失败时再试反代
            }
        }
        StringBuilder url = new StringBuilder(base(apiKey)).append("/mods/").append(modId).append("/files?")
                .append("pageSize=50");
        String body;
        try {
            body = HttpUtil.getString(url.toString(), headers(effectiveKey(apiKey)));
        } catch (IOException e) {
            if (isAuthError(e)) {
                // Key 失效 / 被限流：退回 cfwidget，别让玩家装不了
                return filesFromWidget(modId, loader, mcVersion);
            }
            throw e;
        }
        Map<String, Object> root = Json.obj(Json.parse(body));
        List<Object> data = root == null ? null : Json.list(root.get("data"));
        List<Modrinth.Version> out = new ArrayList<Modrinth.Version>();
        if (data == null) {
            return out;
        }
        for (Object o : data) {
            Map<String, Object> m = Json.obj(o);
            if (m == null) {
                continue;
            }
            List<Object> gameVersions = Json.list(m.get("gameVersions"));
            if (!matchesGameVersions(gameVersions, loader, mcVersion)) {
                continue;
            }
            Modrinth.Version v = new Modrinth.Version();
            v.cfModId = modId;
            v.cfFileId = Json.lng(m.get("id"), 0);
            v.id = String.valueOf(v.cfFileId);
            v.name = Json.str(m.get("displayName"), "");
            v.versionNumber = v.name;
            v.fileName = Json.str(m.get("fileName"), v.id + ".jar");
            v.size = Json.lng(m.get("fileLength"), 0);
            v.fileUrl = Json.str(m.get("downloadUrl"), "");
            v.gameVersions = join(gameVersions);
            List<Object> deps = Json.list(m.get("dependencies"));
            if (deps != null) {
                for (Object d : deps) {
                    Map<String, Object> dm = Json.obj(d);
                    if (dm == null) {
                        continue;
                    }
                    long depMod = Json.lng(dm.get("modId"), 0);
                    long relation = Json.lng(dm.get("relationType"), 0);
                    if (depMod > 0 && relation == 3) {
                        v.dependencies.add(new String[]{String.valueOf(depMod), "required", ""});
                    }
                }
            }
            out.add(v);
        }
        // CurseForge 不保证顺序：按文件 ID 倒序（越大越新）
        sortNewestFirst(out);
        return out;
    }

    /** CurseForge 的 gameVersions 里同时含 MC 版本与加载器名（Forge/Fabric/NeoForge/Quilt）。 */
    public static boolean matchesGameVersions(List<Object> gameVersions, String loader, String mcVersion) {
        if (gameVersions == null || gameVersions.isEmpty()) {
            return true;
        }
        boolean mcOk = mcVersion == null || mcVersion.isEmpty();
        boolean loaderOk = loader == null || loader.isEmpty();
        for (Object o : gameVersions) {
            String value = String.valueOf(o);
            if (!mcOk && value.equalsIgnoreCase(mcVersion)) {
                mcOk = true;
            }
            if (!loaderOk && value.equalsIgnoreCase(loaderLabel(loader))) {
                loaderOk = true;
            }
        }
        return mcOk && loaderOk;
    }

    /** loader → CurseForge 的 gameVersions 标签。 */
    public static String loaderLabel(String loader) {
        if (loader == null) {
            return "";
        }
        if ("forge".equalsIgnoreCase(loader)) {
            return "Forge";
        }
        if ("fabric".equalsIgnoreCase(loader)) {
            return "Fabric";
        }
        if ("quilt".equalsIgnoreCase(loader)) {
            return "Quilt";
        }
        if ("neoforge".equalsIgnoreCase(loader)) {
            return "NeoForge";
        }
        return loader;
    }

    private static String join(List<Object> values) {
        StringBuilder sb = new StringBuilder();
        for (Object value : values) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(value);
        }
        return sb.toString();
    }

    private static void sortNewestFirst(List<Modrinth.Version> versions) {
        java.util.Collections.sort(versions, new java.util.Comparator<Modrinth.Version>() {
            @Override
            public int compare(Modrinth.Version a, Modrinth.Version b) {
                return Long.compare(b.cfFileId, a.cfFileId);
            }
        });
    }

    // ---------------------------------------------------------------- cfwidget 回退
    //
    // 没有 API Key 且公共反代被 Cloudflare 拦掉时，用 cfwidget 的公开 JSON：
    //   https://api.cfwidget.com/<projectId>           项目信息 + 全部文件（含文件名/大小）
    // 下载地址用 CurseForge CDN 的固定规则拼出来：
    //   https://mediafilez.forgecdn.net/files/<id/1000>/<id%1000>/<fileName>

    private static final Map<Long, Map<String, Object>> WIDGET_CACHE =
            java.util.Collections.synchronizedMap(new java.util.HashMap<Long, Map<String, Object>>());

    static Map<String, Object> widgetProject(long projectId) throws IOException {
        Map<String, Object> cached = WIDGET_CACHE.get(projectId);
        if (cached != null) {
            return cached;
        }
        File cacheDir = Paths.cache();
        File file = new File(cacheDir, "cf-project-" + projectId + ".json");
        if (file.isFile() && file.length() > 0
                && System.currentTimeMillis() - file.lastModified() < 24L * 3600 * 1000) {
            try {
                Map<String, Object> map = Json.obj(Json.parse(
                        com.forgottenmelody.util.Text.readOrNull(file)));
                if (map != null) {
                    WIDGET_CACHE.put(projectId, map);
                    return map;
                }
            } catch (Exception ignored) {
                // 缓存坏了就重新拉
            }
        }
        String body = widgetGet("https://api.cfwidget.com/" + projectId);
        Map<String, Object> map = Json.obj(Json.parse(body));
        if (map == null) {
            throw new IOException("cfwidget 没有返回项目信息：" + projectId);
        }
        WIDGET_CACHE.put(projectId, map);
        try {
            if (!cacheDir.isDirectory()) {
                cacheDir.mkdirs();
            }
            com.forgottenmelody.util.Text.write(file, body);
        } catch (Exception ignored) {
            // 缓存失败不影响使用
        }
        return map;
    }

    /**
     * cfwidget 请求（带一次重试）。
     *
     * <p>大项目（JEI 这类有几千个文件）的 JSON 有 2–9 秒延迟，偶尔还会被限速；
     * 失败时等一下重试一次，比直接报「搜索失败」友好得多。
     */
    static String widgetGet(String url) throws IOException {
        IOException last = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                return HttpUtil.getStringWithUa(url, "ForgottenMelodyLauncher/10.0");
            } catch (IOException e) {
                last = e;
                try {
                    Thread.sleep(attempt == 0 ? 700L : 1500L);
                } catch (InterruptedException interrupt) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        throw last == null ? new IOException("cfwidget 请求失败") : last;
    }

    /** 文件列表：来自 cfwidget 的 files[]。 */
    static List<Modrinth.Version> filesFromWidget(long projectId, String loader, String mcVersion)
            throws IOException {
        Map<String, Object> project = widgetProject(projectId);
        List<Object> files = Json.list(project.get("files"));
        List<Modrinth.Version> out = new ArrayList<Modrinth.Version>();
        if (files == null) {
            return out;
        }
        for (Object o : files) {
            Map<String, Object> m = Json.obj(o);
            if (m == null) {
                continue;
            }
            List<Object> versions = Json.list(m.get("versions"));
            if (!matchesGameVersions(versions, loader, mcVersion)) {
                continue;
            }
            Modrinth.Version v = new Modrinth.Version();
            v.cfModId = projectId;
            v.cfFileId = Json.lng(m.get("id"), 0);
            v.id = String.valueOf(v.cfFileId);
            v.name = Json.str(m.get("display"), v.id);
            v.versionNumber = v.name;
            v.fileName = Json.str(m.get("name"), v.id + ".jar");
            v.size = Json.lng(m.get("filesize"), 0);
            v.fileUrl = cdnUrl(v.cfFileId, v.fileName);
            v.gameVersions = join(versions);
            v.versionType = Json.str(m.get("type"), "release");
            out.add(v);
            if (out.size() >= 60) {
                break;
            }
        }
        sortNewestFirst(out);
        return out;
    }

    /** CurseForge CDN 的固定规则地址。 */
    public static String cdnUrl(long fileId, String fileName) {
        long a = fileId / 1000;
        long b = fileId % 1000;
        return "https://mediafilez.forgecdn.net/files/" + a + "/" + b + "/"
                + encodePath(Modrinth.sanitize(fileName == null ? fileId + ".jar" : fileName));
    }

    /** 备用 CDN 主机（mediafilez 不通时用）。 */
    public static String cdnUrlEdge(long fileId, String fileName) {
        long a = fileId / 1000;
        long b = fileId % 1000;
        return "https://edge.forgecdn.net/files/" + a + "/" + b + "/"
                + encodePath(Modrinth.sanitize(fileName == null ? fileId + ".jar" : fileName));
    }

    /** 路径里的空格 / 非 ASCII 字符做百分号编码。 */
    public static String encodePath(String name) {
        try {
            return java.net.URLEncoder.encode(name, "UTF-8").replace("+", "%20")
                    .replace("%2B", "+");
        } catch (Exception e) {
            return name.replace(" ", "%20");
        }
    }

    /** 用 cfwidget 把 projectId/fileId 解析成下载地址。 */
    static FileRef resolveFromWidget(long projectId, long fileId) throws IOException {
        Map<String, Object> project = widgetProject(projectId);
        List<Object> files = Json.list(project.get("files"));
        if (files != null) {
            for (Object o : files) {
                Map<String, Object> m = Json.obj(o);
                if (m == null || Json.lng(m.get("id"), 0) != fileId) {
                    continue;
                }
                FileRef ref = new FileRef();
                ref.fileName = Json.str(m.get("name"), fileId + ".jar");
                ref.size = Json.lng(m.get("filesize"), 0);
                ref.url = cdnUrl(fileId, ref.fileName);
                return ref;
            }
        }
        throw new IOException("cfwidget 里没有这个文件：" + projectId + "/" + fileId);
    }

    /** 项目简介（HTML 粗清洗成纯文本）。 */
    public static String description(String apiKey, long modId) throws IOException {
        if (effectiveKey(apiKey).isEmpty()) {
            try {
                Map<String, Object> project = widgetProject(modId);
                return stripHtml(Json.str(project.get("description"), ""));
            } catch (Exception ignored) {
                // 退到反代
            }
        }
        String body = HttpUtil.getString(base(apiKey) + "/mods/" + modId + "/description",
                headers(apiKey));
        Map<String, Object> root = Json.obj(Json.parse(body));
        String html = root == null ? "" : Json.str(root.get("data"), "");
        return stripHtml(html);
    }

    /** 解析下载地址（downloadUrl 为空时走 /download-url 端点）。 */
    public static String downloadUrl(String apiKey, long modId, long fileId) throws IOException {
        FileRef ref = resolve(apiKey, modId, fileId);
        if (ref != null && ref.url != null && !ref.url.isEmpty()) {
            return ref.url;
        }
        String body = HttpUtil.getString(base(apiKey) + "/mods/" + modId + "/files/" + fileId
                + "/download-url", headers(apiKey));
        Map<String, Object> root = Json.obj(Json.parse(body));
        return root == null ? null : Json.str(root.get("data"));
    }

    private static int sortField(String sort) {
        if (sort == null) {
            return 2;
        }
        if ("downloads".equalsIgnoreCase(sort)) {
            return 6;
        }
        if ("updated".equalsIgnoreCase(sort)) {
            return 3;
        }
        if ("newest".equalsIgnoreCase(sort)) {
            return 11;
        }
        return 2;
    }

    /** HTML → 纯文本（实体、列表、标题、代码块都处理干净）。 */
    public static String stripHtml(String html) {
        return TextFormat.html(html);
    }

    /** 校验 Key 是否可用（失败抛异常，消息可直接展示）。 */
    public static void verifyKey(String apiKey) throws IOException {
        if (effectiveKey(apiKey).isEmpty()) {
            throw new IOException("未填写 CurseForge API Key");
        }
        String body = HttpUtil.getString(base(apiKey) + "/games/" + MINECRAFT_GAME_ID,
                headers(apiKey));
        Map<String, Object> root = Json.obj(Json.parse(body));
        if (root == null || Json.obj(root.get("data")) == null) {
            throw new IOException("CurseForge API Key 无效");
        }
    }

    /**
     * 把 manifest 里的 projectID/fileID 换成真实下载地址。
     *
     * @return 无 downloadUrl（作者禁用了第三方下载）时返回 null
     */
    public static FileRef resolve(String apiKey, long projectId, long fileId) throws IOException {
        if (effectiveKey(apiKey).isEmpty()) {
            // 没有 Key：公共反代大概率被封，直接走 cfwidget + CDN
            try {
                FileRef ref = resolveFromWidget(projectId, fileId);
                if (ref != null && ref.usable()) {
                    return ref;
                }
            } catch (Exception ignored) {
                // 再试一次反代
            }
        }
        String url = base(apiKey) + "/mods/" + projectId + "/files/" + fileId;
        String body;
        try {
            body = HttpUtil.getString(url, headers(effectiveKey(apiKey)));
        } catch (IOException e) {
            if (isAuthError(e)) {
                FileRef fallback = resolveFromWidget(projectId, fileId);
                if (fallback != null && fallback.usable()) {
                    return fallback;
                }
            }
            throw e;
        }
        Map<String, Object> root = Json.obj(Json.parse(body));
        Map<String, Object> data = root == null ? null : Json.obj(root.get("data"));
        if (data == null) {
            return null;
        }
        FileRef ref = new FileRef();
        ref.url = Json.str(data.get("downloadUrl"));
        ref.fileName = Json.str(data.get("fileName"), String.valueOf(fileId));
        ref.size = Json.lng(data.get("fileLength"), 0);
        if (ref.usable()) {
            return ref;
        }
        // 官方 API 也会把 downloadUrl 置空（作者关闭第三方下载）→ CDN 兜底
        if (ref.fileName != null && !ref.fileName.isEmpty()) {
            ref.url = cdnUrl(fileId, ref.fileName);
            return ref;
        }
        return null;
    }

    /** 下载一个文件（依赖由调用方处理）。 */
    public static File download(String apiKey, long modId, long fileId, String fileName, long size,
                                File destDir, HttpUtil.ProgressCallback progress,
                                HttpUtil.CancelCheck cancel) throws IOException {
        String url = downloadUrl(effectiveKey(apiKey), modId, fileId);
        if (url == null || url.isEmpty()) {
            throw new IOException("CurseForge 没有返回下载地址（作者可能关闭了第三方下载）");
        }
        if (!destDir.isDirectory() && !destDir.mkdirs() && !destDir.isDirectory()) {
            throw new IOException("无法创建目录：" + destDir);
        }
        File dest = new File(destDir, Modrinth.sanitize(fileName == null ? fileId + ".jar" : fileName));
        java.util.List<String> candidates = new java.util.ArrayList<String>();
        candidates.add(url);
        String cdn = cdnUrl(fileId, dest.getName());
        String edge = cdnUrlEdge(fileId, dest.getName());
        if (!candidates.contains(cdn)) {
            candidates.add(cdn);
        }
        if (!candidates.contains(edge)) {
            candidates.add(edge);
        }
        IOException lastError = null;
        boolean ok = false;
        for (String candidate : candidates) {
            try {
                HttpUtil.downloadToFile(candidate, dest, progress, cancel);
                ok = true;
                break;
            } catch (IOException e) {
                lastError = e;
                dest.delete();
            }
        }
        if (!ok) {
            throw lastError == null ? new IOException("下载失败") : lastError;
        }
        if (size > 0 && dest.length() != size) {
            dest.delete();
            throw new IOException("文件大小不符：" + dest.getName());
        }
        if (!Mods.looksLikeJar(dest)) {
            dest.delete();
            throw new IOException("下载的文件不是有效的 jar");
        }
        return dest;
    }

    private static Map<String, String> headers(String apiKey) {
        Map<String, String> headers = new LinkedHashMap<String, String>();
        if (apiKey != null && !apiKey.trim().isEmpty()) {
            headers.put("x-api-key", apiKey.trim());
        }
        headers.put("Accept", "application/json");
        return headers;
    }
}
