/*
 * 忘却的旋律启动器重制版 — Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
 * 全文见项目根目录 LICENSE；第三方组件与原版素材的版权说明见 NOTICE。
 *
 * 本程序不含任何担保，甚至不含适销性或特定用途适用性的默示担保。
 */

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
     * <b>MCIM 镜像</b>（国内可用，无需 API Key）。
     *
     * <p>MCIM（{@code mod.mcimirror.top}）把 CurseForge v1 接口原样反代，
     * 并且<b>服务端就支持</b> {@code gameVersion} / {@code modLoaderType} 过滤，
     * 返回的 {@code downloadUrl} 也是真实地址。
     * 现在它是「CurseForge 模组 / 整合包」的<b>首选下载源</b>：
     * 国内直连 {@code api.curseforge.com} 经常超时，官方 CDN 也可能被墙。
     */
    public static final String MCIM = "https://mod.mcimirror.top/curseforge/v1";

    /**
     * HMCL 内置的 CurseForge 公共 API Key（从 HMCL 3.16.3 的
     * {@code assets/hmcl.properties → hmcl.curseforge.apikey} 提取）。
     *
     * <p>用途：访问官方 {@code api.curseforge.com}（拿完整数据，比如项目简介），
     * 以及给官方 CDN 拼下载地址。它是 HMCL 公开发布的 Key，不属于任何个人账号，
     * 玩家在设置里填自己的 Key 会覆盖它；把设置里的 Key 清空并留「-」可以禁用。
     *
     * <p>注意：这个 Key <b>不会</b>发给 MCIM 等第三方镜像（避免泄露给镜像运营方），
     * 只有 {@code api.curseforge.com} 和玩家自己配置的地址才会带上它。
     */
    public static final String HMCL_KEY =
            "$2a$10$o8pygPrhvKBHuuh5imL2W.LCNFhB15zBYAExXx/TqTx/Zp5px2lxu";

    /** 内置公共 API Key：默认就是 HMCL 的 Key。 */
    public static final String PUBLIC_KEY = HMCL_KEY;

    /** 解析 Key：玩家自己填的优先，其次内置的 HMCL Key。 */
    public static String effectiveKey(String apiKey) {
        if (apiKey != null && !apiKey.trim().isEmpty()) {
            String value = apiKey.trim();
            // 玩家用「-」表示禁用内置 Key（只走镜像，不发任何 Key）
            return "-".equals(value) ? "" : value;
        }
        return PUBLIC_KEY == null ? "" : PUBLIC_KEY.trim();
    }

    /** 加速地址（设置里可改，例如官方地址或自建镜像）。 */
    private static volatile String apiBaseOverride = "";

    public static void setApiBase(String base) {
        String value = base == null ? "" : base.trim();
        if ("-".equals(value)) {
            value = "";
        }
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        apiBaseOverride = value;
    }

    public static String getApiBase() {
        return apiBaseOverride;
    }

    private static String withV1(String base) {
        String value = base == null ? "" : base.trim();
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        if (!value.toLowerCase(Locale.ROOT).contains("/v1")) {
            value = value + "/v1";
        }
        return value;
    }

    /**
     * 按优先级返回要尝试的接口地址。
     *
     * <p>顺序：玩家自定义 → 官方 API → <b>MCIM 镜像</b>。
     *
     * <p>为什么官方在前：官方接口 0.7s / 次，MCIM 约 4.5s / 次，而且官方能返回
     * 项目简介（MCIM 的 {@code /description} 是空的）。国内直连官方超时时，
     * 会自动落到 MCIM 镜像，所以两种网络都能用。
     * 自定义地址如果就是官方/镜像之一，会自动去重。
     */
    public static List<String> bases(String apiKey) {
        List<String> out = new ArrayList<String>();
        if (apiBaseOverride != null && !apiBaseOverride.isEmpty()) {
            out.add(withV1(apiBaseOverride));
        }
        addBase(out, API);
        addBase(out, MCIM);
        return out;
    }

    private static void addBase(List<String> out, String base) {
        for (String existing : out) {
            if (existing.equalsIgnoreCase(base)) {
                return;
            }
        }
        out.add(base);
    }

    /** 旧接口：返回首选地址（兼容老调用点）。 */
    static String base(String apiKey) {
        List<String> all = bases(apiKey);
        return all.isEmpty() ? API : all.get(0);
    }

    /** 一个通道尝试：给定接口地址，返回结果。 */
    public interface Channel<T> {
        T run(String base) throws IOException;
    }

    /** 依次尝试各通道，全部失败时抛出最后一个异常。 */
    static <T> T attempt(String apiKey, Channel<T> channel) throws IOException {
        IOException last = null;
        for (String base : bases(apiKey)) {
            try {
                T value = channel.run(base);
                if (value != null) {
                    return value;
                }
            } catch (IOException e) {
                last = e;
            }
        }
        throw last == null ? new IOException("CurseForge 接口不可用") : last;
    }

    /** 是否把 Key 发给这个地址（只发给官方与玩家自定义地址）。 */
    public static boolean keyAllowed(String baseUrl, String apiKey) {
        if (apiKey == null || apiKey.trim().isEmpty()) {
            return false;
        }
        String url = baseUrl == null ? "" : baseUrl.toLowerCase(Locale.ROOT);
        if (url.contains("curseforge.com")) {
            return true;
        }
        if (apiBaseOverride != null && !apiBaseOverride.isEmpty()) {
            return url.startsWith(withV1(apiBaseOverride).toLowerCase(Locale.ROOT));
        }
        return false;
    }

    /** 401/403：Key 无效或被拦。 */
    public static boolean isAuthError(Throwable t) {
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
    /** classId：12 = 资源包。 */
    public static final int CLASS_RESOURCE_PACKS = 12;
    /** classId：4471 = 整合包。 */
    public static final int CLASS_MODPACKS = 4471;
    /** classId：6552 = 光影。 */
    public static final int CLASS_SHADERS = 6552;

    /** 内容类型 → CurseForge classId。未知类型按模组处理。 */
    public static int classIdOf(String type) {
        if (type == null) {
            return CLASS_MODS;
        }
        String t = type.trim().toLowerCase(java.util.Locale.ROOT);
        if ("resourcepack".equals(t) || "resourcepacks".equals(t)) {
            return CLASS_RESOURCE_PACKS;
        }
        if ("modpack".equals(t) || "modpacks".equals(t)) {
            return CLASS_MODPACKS;
        }
        if ("shader".equals(t) || "shaders".equals(t)) {
            return CLASS_SHADERS;
        }
        return CLASS_MODS;
    }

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
        return search(apiKey, query, loader, mcVersion, sort, offset, limit, CLASS_MODS);
    }

    /** 带内容分类的搜索：整合包 4471、资源包 12、光影 6552。 */
    public static List<Modrinth.Project> search(String apiKey, String query, String loader,
                                                String mcVersion, String sort, int offset,
                                                int limit, int classId) throws IOException {
        try {
            return searchViaProxy(effectiveKey(apiKey), query, loader, mcVersion, sort, offset,
                    limit, classId);
        } catch (IOException e) {
            // 搜不到 / 接口挂了：如果玩家粘的是 ID / 链接 / slug，直接定位项目
            Modrinth.Project single = lookupProject(query);
            if (single != null) {
                List<Modrinth.Project> out = new ArrayList<Modrinth.Project>();
                out.add(single);
                return out;
            }
            throw e;
        }
    }

    /** 走 MCIM 镜像 → 官方 API 的搜索。 */
    private static List<Modrinth.Project> searchViaProxy(final String apiKey, final String query,
                                                         final String loader, final String mcVersion,
                                                         final String sort, final int offset,
                                                         final int limit) throws IOException {
        return searchViaProxy(apiKey, query, loader, mcVersion, sort, offset, limit, CLASS_MODS);
    }

    private static List<Modrinth.Project> searchViaProxy(final String apiKey, final String query,
                                                         final String loader, final String mcVersion,
                                                         final String sort, final int offset,
                                                         final int limit, final int classId)
            throws IOException {
        return attempt(apiKey, new Channel<List<Modrinth.Project>>() {
            @Override
            public List<Modrinth.Project> run(String base) throws IOException {
                StringBuilder url = new StringBuilder(base).append("/mods/search?gameId=")
                        .append(MINECRAFT_GAME_ID).append("&classId=").append(classId)
                        .append("&pageSize=").append(Math.max(1, Math.min(50, limit)))
                        .append("&index=").append(Math.max(0, offset));
                // MCIM 镜像在没有 sortField 时会返回一堆不相关的结果，必须显式带上排序
                url.append("&sortField=").append(sortField(sort)).append("&sortOrder=desc");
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
                String body = HttpUtil.getString(url.toString(), headersFor(base, apiKey));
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
        });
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
    public static List<Modrinth.Version> files(final String apiKey, final long modId,
                                               final String loader, final String mcVersion)
            throws IOException {
        try {
            return attempt(apiKey, new Channel<List<Modrinth.Version>>() {
                @Override
                public List<Modrinth.Version> run(String base) throws IOException {
                    String url = base + "/mods/" + modId + "/files?pageSize=50";
                    if (mcVersion != null && !mcVersion.isEmpty()) {
                        url += "&gameVersion=" + Modrinth.encode(mcVersion);
                    }
                    int loaderType = loaderType(loader);
                    if (loaderType > 0) {
                        url += "&modLoaderType=" + loaderType;
                    }
                    String body = HttpUtil.getString(url, headersFor(base, apiKey));
                    return parseFiles(modId, body, loader, mcVersion);
                }
            });
        } catch (IOException e) {
            // 镜像和官方都失败：退到 cfwidget（只有元数据，没有版本过滤）
            try {
                return filesFromWidget(modId, loader, mcVersion);
            } catch (Exception ignored) {
                throw e;
            }
        }
    }

    /** 把 /mods/{id}/files 的返回解析成版本列表（客户端再过滤一遍，双保险）。 */
    private static List<Modrinth.Version> parseFiles(long modId, String body, String loader,
                                                     String mcVersion) {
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

    /**
     * MCIM 的<b>文件镜像</b>直链：{@code https://mod.mcimirror.top/files/<id/1000>/<id%1000>/<文件名>}。
     *
     * <p>这是真正意义上的「下载源换成 MCIM」：官方 CDN（{@code edge/mediafilez.forgecdn.net}）
     * 在国内经常连不上，MCIM 会把同一个文件反向代理出来。
     * 已实测：6.6 MB 的 jar 2.2s 下完，SHA-1 与 CurseForge 返回的完全一致。
     */
    public static String mcimFileUrl(long fileId, String fileName) {
        long a = fileId / 1000;
        long b = fileId % 1000;
        return "https://mod.mcimirror.top/files/" + a + "/" + b + "/" + encodePath(fileName);
    }

    /**
     * 一个 CurseForge 文件的全部候选下载地址（按稳定性排序）。
     *
     * <p>顺序：<b>MCIM 文件镜像</b> → {@code mediafilez.forgecdn.net} →
     * 接口返回的地址 → {@code edge.forgecdn.net}。
     *
     * @param extraUrl 接口返回的 downloadUrl，可为 null
     */
    public static List<String> downloadCandidates(long fileId, String fileName, String extraUrl) {
        List<String> out = new ArrayList<String>();
        if (fileName == null || fileName.isEmpty()) {
            if (extraUrl != null && !extraUrl.isEmpty()) {
                out.add(extraUrl);
            }
            return out;
        }
        addUrl(out, mcimFileUrl(fileId, fileName));
        addUrl(out, cdnUrl(fileId, fileName));
        addUrl(out, extraUrl);
        addUrl(out, cdnUrlEdge(fileId, fileName));
        return out;
    }

    /**
     * 从「存档里记录的旧下载地址」推出一组候选地址。
     *
     * <p>老版本记账时存的是 {@code edge.forgecdn.net/files/9749/863/jei.jar}，
     * 现在国内多半连不上；这里把 fileId 反解出来（9749×1000+863），
     * 就能补上 MCIM 镜像地址，修补（AutoRepair）时直接走镜像。
     */
    public static List<String> candidatesForStoredUrl(String url) {
        List<String> out = new ArrayList<String>();
        if (url == null || url.isEmpty()) {
            return out;
        }
        addUrl(out, url);
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("forgecdn\\.net/files/(\\d+)/(\\d+)/([^/?#]+)")
                .matcher(url);
        if (m.find()) {
            long fileId = Long.parseLong(m.group(1)) * 1000L + Long.parseLong(m.group(2));
            String name = m.group(3);
            for (String candidate : downloadCandidates(fileId, name, null)) {
                addUrl(out, candidate);
            }
        }
        return out;
    }

    private static void addUrl(List<String> out, String url) {
        if (url == null || url.isEmpty()) {
            return;
        }
        for (String existing : out) {
            if (existing.equalsIgnoreCase(url)) {
                return;
            }
        }
        out.add(url);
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

    /**
     * 项目简介（HTML → 纯文本）。
     *
     * <p>MCIM 镜像不返回简介（{@code data} 是空串），所以这里按通道依次尝试，
     * <b>取第一个非空结果</b>：镜像 → 官方 API（带 HMCL Key）→ cfwidget。
     */
    public static String description(String apiKey, long modId) throws IOException {
        String key = effectiveKey(apiKey);
        IOException last = null;
        for (String base : bases(key)) {
            try {
                String body = HttpUtil.getString(base + "/mods/" + modId + "/description",
                        headersFor(base, key));
                Map<String, Object> root = Json.obj(Json.parse(body));
                String html = root == null ? "" : Json.str(root.get("data"), "");
                String text = stripHtml(html).trim();
                if (!text.isEmpty()) {
                    return text;
                }
            } catch (IOException e) {
                last = e;
            }
        }
        try {
            Map<String, Object> project = widgetProject(modId);
            String text = stripHtml(Json.str(project.get("description"), "")).trim();
            if (!text.isEmpty()) {
                return text;
            }
        } catch (Exception ignored) {
            // 三个通道都拿不到简介：返回空串，界面只显示摘要
        }
        if (last != null && !last.getMessage().contains("404")) {
            throw last;
        }
        return "";
    }

    /** 解析下载地址（downloadUrl 为空时走 /download-url 端点）。 */
    public static String downloadUrl(String apiKey, long modId, long fileId) throws IOException {
        FileRef ref = resolve(apiKey, modId, fileId);
        if (ref != null && ref.url != null && !ref.url.isEmpty()) {
            return ref.url;
        }
        final String key = effectiveKey(apiKey);
        return attempt(key, new Channel<String>() {
            @Override
            public String run(String base) throws IOException {
                String body = HttpUtil.getString(base + "/mods/" + modId + "/files/" + fileId
                        + "/download-url", headersFor(base, key));
                Map<String, Object> root = Json.obj(Json.parse(body));
                return root == null ? null : Json.str(root.get("data"));
            }
        });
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
    public static void verifyKey(final String apiKey) throws IOException {
        final String key = effectiveKey(apiKey);
        attempt(key, new Channel<Boolean>() {
            @Override
            public Boolean run(String base) throws IOException {
                String body = HttpUtil.getString(base + "/games/" + MINECRAFT_GAME_ID,
                        headersFor(base, key));
                Map<String, Object> root = Json.obj(Json.parse(body));
                if (root == null || Json.obj(root.get("data")) == null) {
                    throw new IOException("CurseForge 接口返回异常：" + base);
                }
                return Boolean.TRUE;
            }
        });
    }

    /**
     * 把 manifest 里的 projectID/fileID 换成真实下载地址。
     *
     * @return 无 downloadUrl（作者禁用了第三方下载）时返回 null
     */
    public static FileRef resolve(final String apiKey, final long projectId, final long fileId)
            throws IOException {
        final String key = effectiveKey(apiKey);
        try {
            return attempt(key, new Channel<FileRef>() {
                @Override
                public FileRef run(String base) throws IOException {
                    String body = HttpUtil.getString(base + "/mods/" + projectId
                            + "/files/" + fileId, headersFor(base, key));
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
                    // downloadUrl 为空（作者关闭第三方下载）→ 用 CDN 兜底
                    if (ref.fileName != null && !ref.fileName.isEmpty()) {
                        ref.url = cdnUrl(fileId, ref.fileName);
                        return ref;
                    }
                    return null;
                }
            });
        } catch (IOException e) {
            // 镜像 + 官方都失败：cfwidget 元数据兜底
            FileRef fallback = resolveFromWidget(projectId, fileId);
            if (fallback != null && fallback.usable()) {
                return fallback;
            }
            throw e;
        }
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
        // 下载顺序：MCIM 文件镜像（国内可用）→ forgecdn 直链 → 接口返回的地址 → edge
        java.util.List<String> candidates = downloadCandidates(fileId, dest.getName(), url);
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

    /** 每个通道自己的请求头：Key 只发给官方和玩家自定义地址。 */
    static Map<String, String> headersFor(String baseUrl, String apiKey) {
        Map<String, String> headers = new LinkedHashMap<String, String>();
        if (keyAllowed(baseUrl, apiKey)) {
            headers.put("x-api-key", apiKey.trim());
        }
        headers.put("Accept", "application/json");
        headers.put("User-Agent", "ForgottenMelodyLauncher");
        return headers;
    }

}
