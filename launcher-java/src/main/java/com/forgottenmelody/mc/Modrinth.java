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

    /** 搜索结果中的项目。 */
    public static final class Project {
        public String slug;
        public String title;
        public String description;
        public String author;
        public long downloads;
        public String iconUrl;
        public String projectType;

        @Override
        public String toString() {
            return title == null ? slug : title;
        }
    }

    /** 项目的某个文件版本。 */
    public static final class Version {
        public String id;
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
        StringBuilder facets = new StringBuilder("[[\"project_type:mod\"]");
        if (loader != null && !loader.isEmpty()) {
            facets.append(",[\"categories:").append(loader).append("\"]");
        }
        if (mcVersion != null && !mcVersion.isEmpty()) {
            facets.append(",[\"versions:").append(mcVersion).append("\"]");
        }
        facets.append(']');
        String url = API + "/search?limit=" + Math.max(1, Math.min(50, limit))
                + "&index=relevance"
                + "&query=" + encode(query == null ? "" : query)
                + "&facets=" + encode(facets.toString());
        return parseProjects(get(url));
    }

    /** 搜索整合包。 */
    public static List<Project> searchPacks(String query, String mcVersion, int limit)
            throws IOException {
        StringBuilder facets = new StringBuilder("[[\"project_type:modpack\"]");
        if (mcVersion != null && !mcVersion.isEmpty()) {
            facets.append(",[\"versions:").append(mcVersion).append("\"]");
        }
        facets.append(']');
        String url = API + "/search?limit=" + Math.max(1, Math.min(50, limit))
                + "&index=downloads"
                + "&query=" + encode(query == null ? "" : query)
                + "&facets=" + encode(facets.toString());
        return parseProjects(get(url));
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

    /** 单个项目详情（含 project_type，用于区分模组与整合包）。 */
    public static Project project(String slugOrId) throws IOException {
        Map<String, Object> m = Json.obj(Json.parse(get(API + "/project/" + encode(slugOrId))));
        if (m == null) {
            return null;
        }
        Project p = new Project();
        p.slug = Json.str(m.get("slug"), slugOrId);
        p.title = Json.str(m.get("title"), p.slug);
        p.description = Json.str(m.get("description"), "");
        p.downloads = Json.lng(m.get("downloads"), 0);
        p.iconUrl = Json.str(m.get("icon_url"));
        p.projectType = Json.str(m.get("project_type"), "mod");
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
        if (!destDir.isDirectory() && !destDir.mkdirs()) {
            throw new IOException("无法创建目录：" + destDir);
        }
        String name = targetName != null && !targetName.isEmpty() ? targetName
                : (version.fileName == null || version.fileName.isEmpty()
                        ? version.id + ".jar" : version.fileName);
        File dest = new File(destDir, sanitize(name));
        if (dest.isFile() && (version.size <= 0 || dest.length() == version.size)) {
            return dest;
        }
        HttpUtil.downloadToFile(version.fileUrl, dest, progress, cancel);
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

    /** 选择最新版本（列表本身已按时间倒序）。 */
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
            p.slug = Json.str(m.get("slug"), Json.str(m.get("project_id"), ""));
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
                    if (!projectId.isEmpty()) {
                        v.dependencies.add(new String[]{projectId, type});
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
    static String sanitize(String name) {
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
