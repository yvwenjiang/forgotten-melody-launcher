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
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Modrinth 开放 API（无需 API Key）。
 *
 * <p>只使用公开端点：{@code /v2/search} 搜索项目、{@code /v2/project/{slug}/version}
 * 获取与指定 Minecraft 版本 / 加载器兼容的文件、以及项目文件直链下载。
 * 用于「下载模组」与「安装整合包」两个功能。
 *
 * <p>所有请求都带启动器 UA（Modrinth 要求可识别的 User-Agent）。
 */
public final class Modrinth {

    public static final String API = "https://api.modrinth.com/v2";
    public static final String CDN = "https://cdn.modrinth.com";

    /** 可用排序方式（对应 Modrinth index 参数）。 */
    public enum Sort {
        RELEVANCE("relevance", "相关性"),
        DOWNLOADS("downloads", "下载量"),
        UPDATED("updated", "最近更新"),
        NEWEST("newest", "最新发布");

        public final String id;
        public final String label;

        Sort(String id, String label) {
            this.id = id;
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    /** 搜索结果中的项目。 */
    public static final class Project {
        public String id;
        public String slug;
        public String title;
        public String description;
        public String author;
        public long downloads;
        public String iconUrl;
        public String projectType;
        public String body;
        /** 结果来源：{@code modrinth} 或 {@code curseforge}。 */
        public String source = "modrinth";
        /** CurseForge 的数字 mod ID（Modrinth 结果为 0）。 */
        public long cfId;

        @Override
        public String toString() {
            return title == null ? slug : title;
        }
    }

    /** 项目的某个文件版本。 */
    public static final class Version {
        public String id;
        public String projectId;
        public String name;
        public String versionNumber;
        public String gameVersions;
        public String loaders;
        public String fileUrl;
        public String fileName;
        public String sha1;
        public long size;
        /** 依赖项：{project_id, dependency_type}。 */
        public final List<String[]> dependencies = new ArrayList<String[]>();
        public String versionType = "release";
        /** CurseForge 文件信息（仅 source=curseforge 时使用）。 */
        public long cfModId;
        public long cfFileId;

        @Override
        public String toString() {
            return (versionNumber == null || versionNumber.isEmpty() ? name : versionNumber)
                    + (gameVersions == null || gameVersions.isEmpty() ? "" : " · " + gameVersions);
        }
    }

    private Modrinth() {
    }

    /** 搜索模组（project_type=mod），可按加载器与 Minecraft 版本过滤。 */
    public static List<Project> search(String query, String loader, String mcVersion, int limit)
            throws IOException {
        return search(query, loader, mcVersion, Sort.RELEVANCE, limit, 0);
    }

    /** 分页 + 排序的模组搜索。 */
    public static List<Project> search(String query, String loader, String mcVersion, Sort sort,
                                       int limit, int offset) throws IOException {
        return searchType("mod", query, loader, mcVersion, sort, limit, offset);
    }

    /** 按项目类型搜索（mod / resourcepack / shader / modpack）。 */
    public static List<Project> searchType(String projectType, String query, String loader,
                                           String mcVersion, Sort sort, int limit, int offset)
            throws IOException {
        StringBuilder facets = new StringBuilder("[[\"project_type:")
                .append(projectType).append("\"]");
        if (loader != null && !loader.isEmpty()) {
            facets.append(",[\"categories:").append(loader).append("\"]");
        }
        if (mcVersion != null && !mcVersion.isEmpty()) {
            facets.append(",[\"versions:").append(mcVersion).append("\"]");
        }
        facets.append(']');
        String url = API + "/search?limit=" + Math.max(1, Math.min(50, limit))
                + "&index=" + (sort == null ? "relevance" : sort.id)
                + "&offset=" + Math.max(0, offset)
                + "&query=" + encode(query == null ? "" : query)
                + "&facets=" + encode(facets.toString());
        return parseProjects(get(url));
    }

    /** 按文件 SHA-1 反查所属项目与版本（用于「检查更新」）。 */
    public static Version versionByHash(String sha1) throws IOException {
        if (sha1 == null || sha1.isEmpty()) {
            return null;
        }
        String body = get(API + "/version_file/" + sha1 + "?algorithm=sha1");
        List<Version> list = parseVersions("[" + body + "]");
        return list.isEmpty() ? null : list.get(0);
    }

    /** 按版本 ID 取单个版本（依赖里可能指定确切版本）。 */
    public static Version version(String versionId) throws IOException {
        if (versionId == null || versionId.isEmpty()) {
            return null;
        }
        String body = get(API + "/version/" + encode(versionId));
        List<Version> list = parseVersions("[" + body + "]");
        return list.isEmpty() ? null : list.get(0);
    }

    /** 由「模组 ID / slug / 项目 ID」定位项目；找不到返回 null。 */
    public static Project findProject(String idOrSlug) {
        if (idOrSlug == null || idOrSlug.isEmpty()) {
            return null;
        }
        // 模组 ID 与 Modrinth slug 的写法并不统一（mezz_config ↔ mezzconfig），
        // 因此先按原样查 ID/slug，再用几种常见变体试探。
        String[] variants = {
                idOrSlug,
                idOrSlug.replace('_', '-'),
                idOrSlug.replace("-", ""),
                idOrSlug.replace("_", ""),
        };
        for (String variant : variants) {
            try {
                Project direct = project(variant);
                if (direct != null) {
                    return direct;
                }
            } catch (IOException ignored) {
                // 继续尝试下一个变体。
            }
        }
        String normalized = normalize(idOrSlug);
        for (String variant : variants) {
            try {
                for (Project p : search(variant, null, null, Sort.RELEVANCE, 8, 0)) {
                    if (normalize(p.slug).equals(normalized)
                            || normalize(p.title).equals(normalized)) {
                        return p;
                    }
                }
            } catch (IOException ignored) {
                // 网络问题：视为未找到。
            }
        }
        return null;
    }

    private static String normalize(String text) {
        return text == null ? "" : text.toLowerCase().replace("-", "").replace("_", "")
                .replace(" ", "");
    }

    /**
     * 取某个项目对当前环境可用的最新文件；依次放宽条件：
     * 加载器 + 版本 → 仅版本 → 仅加载器 → 不限。
     */
    public static Version newestFor(String projectIdOrSlug, String loader, String mcVersion) {
        String[][] attempts = {
                {loader, mcVersion},
                {null, mcVersion},
                {loader, null},
                {null, null},
        };
        for (String[] attempt : attempts) {
            try {
                Version v = newest(versions(projectIdOrSlug, attempt[0], attempt[1]));
                if (v != null) {
                    return v;
                }
            } catch (IOException ignored) {
                // 继续放宽。
            }
        }
        return null;
    }

    /** 单个项目的全部版本（不限加载器/版本，用于界面展示）。 */
    public static List<Version> allVersions(String slugOrId) throws IOException {
        return parseVersions(get(API + "/project/" + encode(slugOrId) + "/version"));
    }

    /** 搜索整合包。 */
    public static List<Project> searchPacks(String query, String mcVersion, int limit)
            throws IOException {
        return searchType("modpack", query, null, mcVersion, Sort.DOWNLOADS, limit, 0);
    }

    /** 搜索材质包。 */
    public static List<Project> searchResourcePacks(String query, String mcVersion, int limit)
            throws IOException {
        return searchType("resourcepack", query, null, mcVersion, Sort.DOWNLOADS, limit, 0);
    }

    /** 搜索光影包。 */
    public static List<Project> searchShaders(String query, String mcVersion, int limit)
            throws IOException {
        return searchType("shader", query, null, mcVersion, Sort.DOWNLOADS, limit, 0);
    }

    /** 某个项目适配指定 Minecraft 版本与加载器的文件列表（新→旧）。 */
    public static List<Version> versions(String slugOrId, String loader, String mcVersion)
            throws IOException {
        StringBuilder url = new StringBuilder(API).append("/project/").append(encode(slugOrId))
                .append("/version?");
        if (loader != null && !loader.isEmpty()) {
            url.append("loaders=").append(encode("[\"" + loader + "\"]")).append('&');
        }
        if (mcVersion != null && !mcVersion.isEmpty()) {
            url.append("game_versions=").append(encode("[\"" + mcVersion + "\"]")).append('&');
        }
        return parseVersions(get(url.toString()));
    }

    private static final Map<String, Project> PROJECT_CACHE =
            new java.util.LinkedHashMap<String, Project>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Project> eldest) {
                    return size() > 200;
                }
            };

    private static java.util.List<String> gameVersionCache;

    /**
     * 带内存缓存的 {@link #project(String)}：列表页 + 详情页共用一次请求。
     */
    public static Project projectCached(String slugOrId) throws IOException {
        synchronized (PROJECT_CACHE) {
            Project hit = PROJECT_CACHE.get(slugOrId);
            if (hit != null) {
                return hit;
            }
        }
        Project project = project(slugOrId);
        if (project != null) {
            synchronized (PROJECT_CACHE) {
                PROJECT_CACHE.put(slugOrId, project);
            }
        }
        return project;
    }

    /**
     * 可选的 Minecraft 版本列表（新 → 旧，仅正式版）；用于「自由选择版本」下拉框。
     * 网络失败时返回内置的常用版本，保证界面可用。
     */
    public static java.util.List<String> gameVersions() {
        synchronized (Modrinth.class) {
            if (gameVersionCache != null) {
                return gameVersionCache;
            }
        }
        java.util.List<String> versions = new java.util.ArrayList<String>();
        try {
            java.util.List<Object> list = Json.list(Json.parse(get(API + "/tag/game_version")));
            if (list != null) {
                for (Object o : list) {
                    Map<String, Object> m = Json.obj(o);
                    if (m == null) {
                        continue;
                    }
                    if (!"release".equals(Json.str(m.get("version_type"), "release"))) {
                        continue;
                    }
                    String v = Json.str(m.get("version"), "");
                    if (!v.isEmpty()) {
                        versions.add(v);
                    }
                }
            }
        } catch (Exception ignored) {
            // 回退到内置列表
        }
        if (versions.isEmpty()) {
            String[] fallback = {"1.21.4", "1.21.1", "1.20.6", "1.20.4", "1.20.1", "1.19.4",
                    "1.19.2", "1.18.2", "1.17.1", "1.16.5", "1.15.2", "1.12.2", "1.8.9", "1.7.10"};
            java.util.Collections.addAll(versions, fallback);
        }
        synchronized (Modrinth.class) {
            gameVersionCache = versions;
        }
        return versions;
    }

    /** 单个项目详情（含 project_type，用于区分模组与整合包）。 */
    public static Project project(String slugOrId) throws IOException {
        Map<String, Object> m = Json.obj(Json.parse(get(API + "/project/" + encode(slugOrId))));
        if (m == null) {
            return null;
        }
        Project p = new Project();
        p.id = Json.str(m.get("id"), slugOrId);
        p.slug = Json.str(m.get("slug"), slugOrId);
        p.title = Json.str(m.get("title"), p.slug);
        p.description = Json.str(m.get("description"), "");
        p.downloads = Json.lng(m.get("downloads"), 0);
        p.iconUrl = Json.str(m.get("icon_url"));
        p.projectType = Json.str(m.get("project_type"), "mod");
        p.body = Json.str(m.get("body"));
        return p;
    }

    /**
     * 批量获取项目（推荐列表一次拉完，避免几十次请求）。
     *
     * <p>Modrinth 的 {@code /v2/projects?ids=["a","b"]} 只返回存在的项目，未知 slug 自动忽略。
     */
    public static List<Project> projectsByIds(List<String> ids) throws IOException {
        List<Project> out = new ArrayList<Project>();
        if (ids == null || ids.isEmpty()) {
            return out;
        }
        List<String> chunk = new ArrayList<String>();
        for (String id : ids) {
            if (id != null && !id.trim().isEmpty()) {
                chunk.add(id.trim());
            }
        }
        for (int start = 0; start < chunk.size(); start += 50) {
            List<String> slice = chunk.subList(start, Math.min(chunk.size(), start + 50));
            StringBuilder json = new StringBuilder("[");
            for (int i = 0; i < slice.size(); i++) {
                if (i > 0) {
                    json.append(',');
                }
                json.append('"').append(slice.get(i).replace("\"", "")).append('"');
            }
            json.append(']');
            String body = get(API + "/projects?ids=" + encode(json.toString()));
            Map<String, Object> root = null;
            try {
                Object parsed = Json.parse(body);
                if (parsed instanceof List) {
                    // 直接是数组
                    for (Object o : (List<?>) parsed) {
                        Project p = parseProject(Json.obj(o));
                        if (p != null) {
                            out.add(p);
                        }
                    }
                    continue;
                }
                root = Json.obj(parsed);
            } catch (Exception e) {
                continue;
            }
            List<Object> list = root == null ? null : Json.list(root.get("data"));
            if (list == null) {
                continue;
            }
            for (Object o : list) {
                Project p = parseProject(Json.obj(o));
                if (p != null) {
                    out.add(p);
                }
            }
        }
        return out;
    }

    private static Project parseProject(Map<String, Object> m) {
        if (m == null) {
            return null;
        }
        Project p = new Project();
        p.id = Json.str(m.get("id"), "");
        p.slug = Json.str(m.get("slug"), p.id);
        if (p.slug == null || p.slug.isEmpty()) {
            return null;
        }
        p.title = Json.str(m.get("title"), p.slug);
        p.description = Json.str(m.get("description"), "");
        p.downloads = Json.lng(m.get("downloads"), 0);
        p.iconUrl = Json.str(m.get("icon_url"));
        p.projectType = Json.str(m.get("project_type"), "mod");
        p.body = Json.str(m.get("body"));
        return p;
    }

    /**
     * 下载某个版本的主文件到目标目录。
     *
     * @return 下载后的文件
     */
    public static File install(Version version, File destDir, String targetName,
                               HttpUtil.ProgressCallback progress,
                               HttpUtil.CancelCheck cancel) throws IOException {
        if (version == null || version.fileUrl == null || version.fileUrl.isEmpty()) {
            throw new IOException("该版本没有可下载的主文件");
        }
        if (!destDir.isDirectory() && !destDir.mkdirs() && !destDir.isDirectory()) {
            throw new IOException("无法创建目录：" + destDir);
        }
        String name = targetName != null && !targetName.isEmpty() ? targetName
                : (version.fileName == null || version.fileName.isEmpty()
                        ? version.id + ".jar" : version.fileName);
        File dest = new File(destDir, sanitize(name));
        if (dest.isFile() && (version.size <= 0 || dest.length() == version.size)) {
            return dest;
        }
        // 单个模组文件也可能几十上百 MB（光影/整合包）：走原生分段下载器，
        // 多连接 + 断点续传 + SHA-1 校验，比单连接 HTTP 快很多。
        boolean done = false;
        try {
            BulkDownload.Item item = new BulkDownload.Item(version.fileUrl, dest, version.size,
                    version.sha1);
            item.label = name;
            item.checkJar = false;
            BulkDownload.fetch(java.util.Collections.singletonList(item), 8, progress, cancel);
            done = dest.isFile();
        } catch (Exception ignored) {
            done = false;
        }
        if (!done) {
            HttpUtil.downloadToFile(version.fileUrl, dest, progress, cancel);
        }
        if (version.size > 0 && dest.length() != version.size) {
            dest.delete();
            throw new IOException("下载文件大小不符（期望 " + version.size + "）");
        }
        if (!Mods.looksLikeJar(dest)) {
            dest.delete();
            throw new IOException("下载的文件不是有效的 jar");
        }
        return dest;
    }

    /** 安装进度/日志回调（依赖安装时需要）。 */
    public interface Listener {
        void onLog(String line);

        void onStatus(String status);
    }

    /** 一次更新检测结果。 */
    public static final class Update {
        public Mods.ModFile installed;
        public String projectId;
        public String projectTitle;
        public String currentVersion;
        public String latestVersion;
        public Version latest;

        @Override
        public String toString() {
            return projectTitle + "：" + currentVersion + " → " + latestVersion;
        }
    }

    /**
     * 安装一个文件及其**必需**依赖（递归，最多 3 层、20 个文件）。
     *
     * <p>Modrinth 上很多模组依赖 Fabric API 等前置；只装主体会导致游戏启动报错，
     * 因此这里按 {@code dependency_type=required} 自动补齐。
     */
    public static List<File> installWithDependencies(Version version, File destDir,
                                                     String loader, String mcVersion,
                                                     Listener listener,
                                                     HttpUtil.ProgressCallback progress,
                                                     HttpUtil.CancelCheck cancel) throws IOException {
        List<File> installed = new ArrayList<File>();
        java.util.Set<String> visited = new java.util.HashSet<String>();
        installRecursive(version, destDir, loader, mcVersion, listener, progress, cancel,
                installed, visited, 0);
        return installed;
    }

    private static void installRecursive(Version version, File destDir, String loader,
                                         String mcVersion, Listener listener,
                                         HttpUtil.ProgressCallback progress,
                                         HttpUtil.CancelCheck cancel, List<File> installed,
                                         java.util.Set<String> visited, int depth) throws IOException {
        if (version == null || depth > 4 || installed.size() >= 30) {
            return;
        }
        if (cancel != null && cancel.isCancelled()) {
            throw new IOException("已取消安装");
        }
        String key = version.projectId != null && !version.projectId.isEmpty()
                ? version.projectId : version.id;
        if (!visited.add(key)) {
            return;
        }
        File file = install(version, destDir, null, progress, cancel);
        installed.add(file);
        if (listener != null) {
            listener.onLog("已安装：" + file.getName());
        }

        // 1) Modrinth API 声明的项目级依赖（可能带确切 version_id）
        for (String[] dep : version.dependencies) {
            if (!"required".equals(dep[1]) || dep[0].isEmpty()) {
                continue;
            }
            if (cancel != null && cancel.isCancelled()) {
                throw new IOException("已取消安装");
            }
            try {
                Version depVersion = dep.length > 2 && !dep[2].isEmpty()
                        ? version(dep[2]) : null;
                if (depVersion == null) {
                    Project depProject = findProject(dep[0]);
                    String slug = depProject == null ? dep[0] : depProject.slug;
                    depVersion = newestFor(slug, loader, mcVersion);
                }
                if (depVersion == null) {
                    if (listener != null) {
                        listener.onLog("依赖没有匹配当前版本的文件，已跳过：" + dep[0]);
                    }
                    continue;
                }
                if (listener != null) {
                    listener.onStatus("正在安装依赖 " + depVersion.fileName + " …");
                }
                installRecursive(depVersion, destDir, loader, mcVersion, listener, progress,
                        cancel, installed, visited, depth + 1);
            } catch (IOException e) {
                if (listener != null) {
                    listener.onLog("依赖安装失败（" + dep[0] + "）：" + e.getMessage());
                }
            }
        }

        // 2) jar 内声明的加载器级依赖（Fabric API 等 API 不返回的关键前置）
        Dependencies.Declared declared = Dependencies.read(file);
        for (String modId : declared.mods.keySet()) {
            if (cancel != null && cancel.isCancelled()) {
                throw new IOException("已取消安装");
            }
            Project depProject = findProject(modId);
            if (depProject == null) {
                if (listener != null) {
                    listener.onLog("未在 Modrinth 找到依赖项目：" + modId);
                }
                continue;
            }
            String depKey = depProject.id == null || depProject.id.isEmpty()
                    ? depProject.slug : depProject.id;
            if (visited.contains(depKey)) {
                continue;
            }
            visited.add(depKey);
            Version depVersion = newestFor(depProject.slug, loader, mcVersion);
            if (depVersion == null) {
                if (listener != null) {
                    listener.onLog("依赖 " + depProject.title + " 没有匹配当前版本的文件");
                }
                continue;
            }
            if (listener != null) {
                listener.onStatus("正在安装前置 " + depProject.title + " …");
            }
            try {
                installRecursive(depVersion, destDir, loader, mcVersion, listener, progress,
                        cancel, installed, visited, depth + 1);
            } catch (IOException e) {
                if (listener != null) {
                    listener.onLog("前置安装失败（" + depProject.title + "）：" + e.getMessage());
                }
            }
        }
    }

    /** 一次依赖补全的结果。 */
    public static final class Completion {
        public final List<File> installed = new ArrayList<File>();
        public final List<String> unresolved = new ArrayList<String>();
    }

    /**
     * 扫描一个模组目录，补齐缺失的依赖。
     *
     * <p>用于「已经装好的实例」：逐个读取 jar 内声明的依赖，扣掉已安装模组自身提供的 ID
     * （含 Fabric 的 {@code provides} 别名），剩下的按模组 ID 到 Modrinth 定位并安装最新
     * 适配文件。已安装集合会在补装后更新，因此 A→B→C 的链式依赖也能一次补齐。
     */
    public static Completion completeDependencies(File modsDir, String loader, String mcVersion,
                                                 Listener listener, HttpUtil.ProgressCallback progress,
                                                 HttpUtil.CancelCheck cancel) {
        Completion completion = new Completion();
        List<Mods.ModFile> mods = Mods.list(modsDir);
        java.util.Set<String> satisfied = new java.util.HashSet<String>();
        java.util.Map<File, Dependencies.Declared> declared = new java.util.LinkedHashMap<File, Dependencies.Declared>();
        List<Version> pendingVersions = new ArrayList<Version>();
        java.util.Map<Version, String> pendingKeys = new java.util.LinkedHashMap<Version, String>();
        java.util.Map<Version, String> pendingTitles = new java.util.LinkedHashMap<Version, String>();
        for (Mods.ModFile mod : mods) {
            if (!mod.enabled) {
                continue;
            }
            Dependencies.Declared d = Dependencies.read(mod.file);
            declared.put(mod.file, d);
            for (String id : d.provides) {
                satisfied.add(normalize(id));
            }
        }
        if (listener != null) {
            listener.onLog("已扫描 " + declared.size() + " 个模组，已知 ID " + satisfied.size() + " 个");
        }
        int guard = 0;
        boolean changed = true;
        while (changed && guard++ < 6) {
            changed = false;
            for (Dependencies.Declared d : new ArrayList<Dependencies.Declared>(declared.values())) {
                for (String modId : d.mods.keySet()) {
                    if (cancel != null && cancel.isCancelled()) {
                        completion.unresolved.add("已取消");
                        return completion;
                    }
                    String key = normalize(modId);
                    if (satisfied.contains(key)) {
                        continue;
                    }
                    Project project = findProject(modId);
                    if (project == null) {
                        if (!completion.unresolved.contains(modId)) {
                            completion.unresolved.add(modId);
                        }
                        continue;
                    }
                    Version version = newestFor(project.slug, loader, mcVersion);
                    if (version == null) {
                        if (listener != null) {
                            listener.onLog("依赖 " + project.title + " 没有匹配当前版本的文件");
                        }
                        if (!completion.unresolved.contains(project.title)) {
                            completion.unresolved.add(project.title);
                        }
                        satisfied.add(key);
                        continue;
                    }
                    // 先收集，本轮结束统一并行下载（300 个前置时能省大量串行等待）
                    pendingVersions.add(version);
                    pendingKeys.put(version, key);
                    pendingTitles.put(version, project.title);
                    satisfied.add(key);
                }
                // 本轮收集到的依赖一次性并行下载
                if (!pendingVersions.isEmpty()) {
                    if (listener != null) {
                        listener.onStatus("并行补装 " + pendingVersions.size() + " 个依赖…");
                    }
                    try {
                        List<File> files = installAll(pendingVersions, modsDir,
                                Math.max(6, Math.min(16, pendingVersions.size() * 2)),
                                progress, cancel);
                        for (File file : files) {
                            completion.installed.add(file);
                            Dependencies.Declared added = Dependencies.read(file);
                            declared.put(file, added);
                            for (String id : added.provides) {
                                satisfied.add(normalize(id));
                            }
                            if (listener != null) {
                                listener.onLog("已补装：" + file.getName());
                            }
                        }
                        changed = true;
                    } catch (Exception e) {
                        if (listener != null) {
                            listener.onLog("批量补装依赖失败：" + e.getMessage()
                                    + "，改为逐个重试");
                        }
                        for (Version version : pendingVersions) {
                            try {
                                File file = install(version, modsDir, null, progress, cancel);
                                completion.installed.add(file);
                                Dependencies.Declared added = Dependencies.read(file);
                                declared.put(file, added);
                                for (String id : added.provides) {
                                    satisfied.add(normalize(id));
                                }
                                changed = true;
                            } catch (Exception ex) {
                                String title = pendingTitles.get(version);
                                if (!completion.unresolved.contains(title)) {
                                    completion.unresolved.add(title);
                                }
                            }
                        }
                    } finally {
                        pendingVersions.clear();
                        pendingKeys.clear();
                        pendingTitles.clear();
                    }
                }
            }
        }
        return completion;
    }

    /**
     * 检查已安装模组是否有适配当前版本的新文件。
     *
     * <p>用本地 jar 的 SHA-1 反查 Modrinth，再取该项目当前 MC 版本/加载器下的最新文件；
     * 不依赖文件名，因此手动改名的 jar 也能识别。
     */
    public static List<Update> checkUpdates(List<Mods.ModFile> mods, String loader, String mcVersion,
                                            Listener listener) {
        List<Update> updates = new ArrayList<Update>();
        if (mods == null || mods.isEmpty()) {
            return updates;
        }
        java.util.Map<String, String> titles = new java.util.HashMap<String, String>();
        for (Mods.ModFile mod : mods) {
            if (listener != null) {
                listener.onStatus("正在检查 " + mod.name + " …");
            }
            try {
                String sha1 = com.forgottenmelody.util.Digest.sha1(mod.file);
                Version current = versionByHash(sha1);
                if (current == null || current.projectId == null || current.projectId.isEmpty()) {
                    continue;
                }
                Version latest = newest(versions(current.projectId, loader, mcVersion));
                if (latest == null || latest.id.equals(current.id) || latest.fileUrl == null) {
                    continue;
                }
                Update update = new Update();
                update.installed = mod;
                update.projectId = current.projectId;
                update.currentVersion = current.versionNumber == null
                        ? current.name : current.versionNumber;
                update.latestVersion = latest.versionNumber == null ? latest.name : latest.versionNumber;
                update.latest = latest;
                String title = titles.get(current.projectId);
                if (title == null) {
                    Project project = project(current.projectId);
                    title = project == null ? mod.name : project.title;
                    titles.put(current.projectId, title);
                }
                update.projectTitle = title;
                if (update.currentVersion == null || update.currentVersion.equals(update.latestVersion)) {
                    update.currentVersion = "旧版本";
                }
                updates.add(update);
            } catch (Exception e) {
                if (listener != null) {
                    listener.onLog("检查 " + mod.name + " 失败：" + brief(e.getMessage()));
                }
            }
        }
        return updates;
    }

    private static String brief(String msg) {
        if (msg == null) {
            return "";
        }
        String s = msg.replace('\n', ' ').trim();
        return s.length() > 100 ? s.substring(0, 100) + "…" : s;
    }

    /**
     * 并发安装多个文件（批量安装模组用）。
     *
     * @param threads 并发数（1–8）
     * @return 安装后的文件列表
     */
    public static List<File> installAll(List<Version> versions, File destDir, int threads,
                                        HttpUtil.ProgressCallback progress,
                                        HttpUtil.CancelCheck cancel) throws Exception {
        List<BulkDownload.Item> items = new ArrayList<BulkDownload.Item>();
        List<File> files = new ArrayList<File>();
        if (versions == null) {
            return files;
        }
        for (Version version : versions) {
            if (version == null || version.fileUrl == null || version.fileUrl.isEmpty()) {
                continue;
            }
            String name = version.fileName == null || version.fileName.isEmpty()
                    ? version.id + ".jar" : version.fileName;
            File dest = new File(destDir, sanitize(name));
            BulkDownload.Item item = new BulkDownload.Item(version.fileUrl, dest, version.size,
                    version.sha1);
            item.checkJar = true;
            item.label = name;
            items.add(item);
            files.add(dest);
        }
        BulkDownload.fetch(items, threads, progress, cancel);
        return files;
    }

    /** 选择最新版本（列表本身已按时间倒序）。 */
    /** 某个整合包项目最新适配当前 MC 版本的 .mrpack 文件。 */
    public static Version newestPack(String slugOrId, String mcVersion) throws IOException {
        java.util.List<Version> versions = versions(slugOrId, null, mcVersion);
        for (Version v : versions) {
            if (v.fileName != null && v.fileName.toLowerCase().endsWith(".mrpack")) {
                return v;
            }
        }
        // 没有匹配当前版本时，退回该项目全部版本里的最新 .mrpack
        for (Version v : allVersions(slugOrId)) {
            if (v.fileName != null && v.fileName.toLowerCase().endsWith(".mrpack")) {
                return v;
            }
        }
        return null;
    }

    public static Version newest(List<Version> versions) {
        return versions == null || versions.isEmpty() ? null : versions.get(0);
    }

    // ---------------------------------------------------------------- 解析

    private static String get(String url) throws IOException {
        return HttpUtil.getStringWithUa(url, HttpUtil.modernUserAgent());
    }

    private static List<Project> parseProjects(String body) {
        List<Project> out = new ArrayList<Project>();
        Map<String, Object> root = Json.obj(Json.parse(body));
        List<Object> hits = root == null ? null : Json.list(root.get("hits"));
        if (hits == null) {
            return out;
        }
        for (Object o : hits) {
            Map<String, Object> m = Json.obj(o);
            if (m == null) {
                continue;
            }
            Project p = new Project();
            p.id = Json.str(m.get("project_id"), "");
            p.slug = Json.str(m.get("slug"), p.id);
            p.title = Json.str(m.get("title"), p.slug);
            p.description = Json.str(m.get("description"), "");
            p.author = Json.str(m.get("author"), "");
            p.downloads = Json.lng(m.get("downloads"), 0);
            p.iconUrl = Json.str(m.get("icon_url"));
            p.projectType = Json.str(m.get("project_type"), "mod");
            if (p.slug != null && !p.slug.isEmpty()) {
                out.add(p);
            }
        }
        return out;
    }

    private static List<Version> parseVersions(String body) {
        List<Version> out = new ArrayList<Version>();
        List<Object> list = Json.list(Json.parse(body));
        if (list == null) {
            return out;
        }
        for (Object o : list) {
            Map<String, Object> m = Json.obj(o);
            if (m == null) {
                continue;
            }
            Version v = new Version();
            v.id = Json.str(m.get("id"), "");
            v.projectId = Json.str(m.get("project_id"), "");
            v.name = Json.str(m.get("name"), "");
            v.versionNumber = Json.str(m.get("version_number"), "");
            v.versionType = Json.str(m.get("version_type"), "release");
            v.gameVersions = join(Json.list(m.get("game_versions")));
            v.loaders = join(Json.list(m.get("loaders")));
            List<Object> files = Json.list(m.get("files"));
            if (files != null) {
                Map<String, Object> primary = null;
                for (Object f : files) {
                    Map<String, Object> fm = Json.obj(f);
                    if (fm == null) {
                        continue;
                    }
                    if (primary == null || Boolean.TRUE.equals(fm.get("primary"))) {
                        primary = fm;
                        if (Boolean.TRUE.equals(fm.get("primary"))) {
                            break;
                        }
                    }
                }
                if (primary != null) {
                    v.fileUrl = Json.str(primary.get("url"));
                    v.fileName = Json.str(primary.get("filename"));
                    v.size = Json.lng(primary.get("size"), 0);
                    Map<String, Object> hashes = Json.obj(primary.get("hashes"));
                    v.sha1 = hashes == null ? "" : Json.str(hashes.get("sha1"), "");
                }
            }
            List<Object> deps = Json.list(m.get("dependencies"));
            if (deps != null) {
                for (Object d : deps) {
                    Map<String, Object> dm = Json.obj(d);
                    if (dm == null) {
                        continue;
                    }
                    String projectId = Json.str(dm.get("project_id"), "");
                    String type = Json.str(dm.get("dependency_type"), "required");
                    String versionId = Json.str(dm.get("version_id"));
                    if (!projectId.isEmpty()) {
                        v.dependencies.add(new String[]{projectId, type,
                                versionId == null ? "" : versionId});
                    }
                }
            }
            if (v.id != null && !v.id.isEmpty()) {
                out.add(v);
            }
        }
        return out;
    }

    private static String join(List<Object> list) {
        if (list == null || list.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (Object o : list) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(String.valueOf(o));
        }
        return sb.toString();
    }

    static String encode(String text) {
        try {
            return URLEncoder.encode(text, "UTF-8").replace("+", "%20");
        } catch (Exception e) {
            return text;
        }
    }

    /** 文件名安全化：只保留常见字符，避免路径穿越。 */
    public static String sanitize(String name) {
        String base = new File(name).getName();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < base.length(); i++) {
            char c = base.charAt(i);
            if (Character.isLetterOrDigit(c) || c == '.' || c == '-' || c == '_' || c == '+' || c == ' ') {
                sb.append(c);
            } else {
                sb.append('_');
            }
        }
        String out = sb.toString().trim();
        return out.isEmpty() ? "download.bin" : out;
    }

    /** UTF-8 字符串（供调用方复用）。 */
    static String utf8(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }
}
