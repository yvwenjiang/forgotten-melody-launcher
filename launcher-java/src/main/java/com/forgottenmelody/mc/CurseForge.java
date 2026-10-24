package com.forgottenmelody.mc;

import com.forgottenmelody.download.HttpUtil;
import com.forgottenmelody.util.Json;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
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
     * 没有填 Key 时自动走这里，因此「CurseForge 搜索/下载」开箱可用。
     */
    public static final String PROXY = "https://api.curse.tools/v1/cf";

    /** 有 Key 用官方 API，没有则用公共反代。 */
    static String base(String apiKey) {
        return apiKey == null || apiKey.trim().isEmpty() ? PROXY : API;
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
                if (!ref.url.isEmpty()) {
                    RESOLVE_CACHE.put(e.getKey(), ref);
                }
            }
        } catch (Exception ignored) {
            // 缓存损坏按空处理
        }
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
        if (ref != null && ref.url != null && !ref.url.isEmpty()) {
            RESOLVE_CACHE.put(key, ref);
            saveCache();
        }
        return ref;
    }

    /** 搜索模组，结果转成统一的 {@link Modrinth.Project} 结构（source=curseforge）。 */
    public static List<Modrinth.Project> search(String apiKey, String query, String loader,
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

    /** 某个项目适配当前环境的文件（新→旧），转成统一的 Version 结构。 */
    public static List<Modrinth.Version> files(String apiKey, long modId, String loader,
                                               String mcVersion) throws IOException {
        StringBuilder url = new StringBuilder(base(apiKey)).append("/mods/").append(modId).append("/files?")
                .append("pageSize=50");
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
        List<Modrinth.Version> out = new ArrayList<Modrinth.Version>();
        if (data == null) {
            return out;
        }
        for (Object o : data) {
            Map<String, Object> m = Json.obj(o);
            if (m == null) {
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
        return out;
    }

    /** 项目简介（HTML 粗清洗成纯文本）。 */
    public static String description(String apiKey, long modId) throws IOException {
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

    /** 去标签的极简 HTML 转文本。 */
    public static String stripHtml(String html) {
        if (html == null) {
            return "";
        }
        String text = html.replaceAll("(?i)<br\\s*/?>", "\n")
                .replaceAll("(?i)</p>", "\n")
                .replaceAll("(?i)<li>", "· ")
                .replaceAll("<[^>]+>", "")
                .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<")
                .replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'");
        return text.replaceAll("\\n{3,}", "\n\n").trim();
    }


    /** 校验 Key 是否可用（失败抛异常，消息可直接展示）。 */
    public static void verifyKey(String apiKey) throws IOException {
        if (apiKey == null || apiKey.trim().isEmpty()) {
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
        // 未填 Key 时自动走 api.curse.tools 公共反代（无需账号）
        String url = base(apiKey) + "/mods/" + projectId + "/files/" + fileId;
        String body = HttpUtil.getString(url, headers(apiKey));
        Map<String, Object> root = Json.obj(Json.parse(body));
        Map<String, Object> data = root == null ? null : Json.obj(root.get("data"));
        if (data == null) {
            return null;
        }
        FileRef ref = new FileRef();
        ref.url = Json.str(data.get("downloadUrl"));
        ref.fileName = Json.str(data.get("fileName"), String.valueOf(fileId));
        ref.size = Json.lng(data.get("fileLength"), 0);
        return ref.usable() ? ref : null;
    }

    /** 下载一个文件（依赖由调用方处理）。 */
    public static File download(String apiKey, long modId, long fileId, String fileName, long size,
                                File destDir, HttpUtil.ProgressCallback progress,
                                HttpUtil.CancelCheck cancel) throws IOException {
        String url = downloadUrl(apiKey, modId, fileId);
        if (url == null || url.isEmpty()) {
            throw new IOException("CurseForge 没有返回下载地址（作者可能关闭了第三方下载）");
        }
        if (!destDir.isDirectory() && !destDir.mkdirs() && !destDir.isDirectory()) {
            throw new IOException("无法创建目录：" + destDir);
        }
        File dest = new File(destDir, Modrinth.sanitize(fileName == null ? fileId + ".jar" : fileName));
        HttpUtil.downloadToFile(url, dest, progress, cancel);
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
