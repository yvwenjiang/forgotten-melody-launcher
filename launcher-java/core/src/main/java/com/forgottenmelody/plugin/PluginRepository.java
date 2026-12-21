/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.plugin;

import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.util.Json;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * 插件库自动扫描：下载插件仓库归档，读取 {@code plugins/<id>/plugin.json} 生成商店列表，
 * 并把目录内文件重新打成可安装 ZIP。
 *
 * <p>默认仓库是 {@code https://github.com/yvwenjiang/forgotten-melody-plugins}，
 * 探测顺序为官方地址加镜像站前缀；镜像可用 {@code plugin_store_mirrors} 配置覆盖。
 * 扫描结果按仓库配置短时缓存，网络不可用时回退到调用方提供的本地目录。
 */
public final class PluginRepository {

    public static final String DEFAULT_REPO =
            "https://github.com/yvwenjiang/forgotten-melody-plugins";
    public static final String DEFAULT_BRANCH = "main";
    private static final String[] DEFAULT_MIRRORS = {
            "https://ghproxy.net/",
            "https://gh-proxy.com/",
            "https://mirror.ghproxy.com/"
    };
    private static final int MAX_FILES = 4096;
    private static final int MAX_FILE_BYTES = 16 * 1024 * 1024;
    private static final long MAX_ARCHIVE_BYTES = 32L * 1024 * 1024;
    private static final long CACHE_TTL_MS = 2L * 60L * 1000L;

    private PluginRepository() {
    }

    /** 扫描得到的一个插件及其源文件。 */
    public static final class ScannedPlugin {
        public String id = "";
        public String version = "";
        public final Map<String, Object> meta = new LinkedHashMap<String, Object>();
        public final Map<String, byte[]> files = new LinkedHashMap<String, byte[]>();
    }

    private static final class Cache {
        String key = "";
        long at;
        String source = "";
        final Map<String, ScannedPlugin> plugins = new LinkedHashMap<String, ScannedPlugin>();
    }

    private static volatile Cache cache;

    public static synchronized void invalidate() {
        cache = null;
    }

    /** 自动扫描插件库；同配置 2 分钟内复用缓存。 */
    public static synchronized Map<String, ScannedPlugin> scan(ConfigStore config, boolean refresh)
            throws IOException {
        List<String> urls = archiveUrls(config);
        String key = join(urls, "\n");
        long now = System.currentTimeMillis();
        if (!refresh && cache != null && cache.key.equals(key)
                && now - cache.at < CACHE_TTL_MS && !cache.plugins.isEmpty()) {
            return copyCache(cache);
        }
        IOException last = null;
        for (String url : urls) {
            try {
                byte[] archive = download(url);
                Cache next = parseArchive(archive, url);
                next.key = key;
                next.at = System.currentTimeMillis();
                next.source = url;
                cache = next;
                return copyCache(next);
            } catch (IOException e) {
                last = e;
            }
        }
        if (cache != null && cache.key.equals(key) && !cache.plugins.isEmpty()) {
            return copyCache(cache);
        }
        throw new IOException("无法扫描插件库（已尝试 " + urls.size() + " 个源）"
                + (last == null ? "" : "：" + last.getMessage()), last);
    }

    /** 在自动扫描结果中找一个插件；找不到返回 null，网络失败抛异常。 */
    public static ScannedPlugin find(ConfigStore config, String id, boolean refresh)
            throws IOException {
        Map<String, ScannedPlugin> all = scan(config, refresh);
        return all.get(id);
    }

    private static Map<String, ScannedPlugin> copyCache(Cache source) {
        Map<String, ScannedPlugin> out = new LinkedHashMap<String, ScannedPlugin>();
        for (Map.Entry<String, ScannedPlugin> entry : source.plugins.entrySet()) {
            ScannedPlugin p = entry.getValue();
            ScannedPlugin copy = new ScannedPlugin();
            copy.id = p.id;
            copy.version = p.version;
            copy.meta.putAll(p.meta);
            copy.meta.put("source", "repository");
            copy.meta.put("repoSource", source.source);
            for (Map.Entry<String, byte[]> f : p.files.entrySet()) {
                copy.files.put(f.getKey(), f.getValue());
            }
            out.put(entry.getKey(), copy);
        }
        return out;
    }

    /** 把扫描到的插件文件写成一个可交给 PluginSystem.installDisabled 的 ZIP。 */
    public static File writeZip(ScannedPlugin plugin, File target) throws IOException {
        if (plugin == null || plugin.files.isEmpty()) {
            throw new IOException("插件包内容为空");
        }
        File parent = target.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs() && !parent.isDirectory()) {
            throw new IOException("无法创建临时目录：" + parent);
        }
        List<String> names = new ArrayList<String>(plugin.files.keySet());
        Collections.sort(names);
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(target),
                StandardCharsets.UTF_8)) {
            for (String name : names) {
                ZipEntry entry = new ZipEntry(name);
                entry.setTime(0L);
                zip.putNextEntry(entry);
                zip.write(plugin.files.get(name));
                zip.closeEntry();
            }
        }
        return target;
    }

    /** 当前配置下的仓库归档候选地址：官方地址加镜像站。 */
    public static List<String> archiveUrls(ConfigStore config) throws IOException {
        String repo = config == null ? "" : config.getPluginStoreRepo();
        if (repo == null || repo.trim().isEmpty()) {
            repo = DEFAULT_REPO;
        }
        repo = repo.trim();
        String branch = config == null ? "" : config.getPluginStoreBranch();
        if (branch == null || branch.trim().isEmpty()) {
            branch = DEFAULT_BRANCH;
        }
        String base;
        if (repo.toLowerCase(Locale.ROOT).endsWith(".zip")) {
            base = repo;
        } else {
            String root = repo.replaceAll("/+$", "");
            if (root.endsWith(".git")) {
                root = root.substring(0, root.length() - 4);
            }
            if (!root.startsWith("http://") && !root.startsWith("https://")) {
                root = "https://github.com/" + root;
            }
            base = root + "/archive/refs/heads/" + branch.trim() + ".zip";
        }
        Set<String> out = new LinkedHashSet<String>();
        addIfAllowed(out, base);
        for (String mirror : mirrors(config)) {
            String prefix = mirror.trim();
            if (prefix.isEmpty() || "none".equalsIgnoreCase(prefix)) {
                continue;
            }
            if (prefix.contains("{url}")) {
                addIfAllowed(out, prefix.replace("{url}", base));
            } else if (!prefix.endsWith("/")) {
                addIfAllowed(out, prefix + "/" + base);
            } else {
                addIfAllowed(out, prefix + base);
            }
        }
        if (out.isEmpty()) {
            throw new IOException("插件库地址必须是 HTTPS 或本机回环地址：" + base);
        }
        return new ArrayList<String>(out);
    }

    /** 对任意下载地址追加镜像候选（用于静态目录里的 GitHub 发布资产）。 */
    public static List<String> expandMirrors(ConfigStore config, String original)
            throws IOException {
        Set<String> out = new LinkedHashSet<String>();
        addIfAllowed(out, original);
        for (String mirror : mirrors(config)) {
            String prefix = mirror.trim();
            if (prefix.isEmpty() || "none".equalsIgnoreCase(prefix)) continue;
            if (prefix.contains("{url}")) addIfAllowed(out, prefix.replace("{url}", original));
            else if (prefix.endsWith("/")) addIfAllowed(out, prefix + original);
            else addIfAllowed(out, prefix + "/" + original);
        }
        if (out.isEmpty()) {
            throw new IOException("下载地址必须是 HTTPS 或本机回环地址：" + original);
        }
        return new ArrayList<String>(out);
    }

    private static List<String> mirrors(ConfigStore config) {
        List<String> out = new ArrayList<String>();
        String raw = config == null ? "" : config.getPluginStoreMirrors();
        if (raw == null || raw.trim().isEmpty()) {
            Collections.addAll(out, DEFAULT_MIRRORS);
            return out;
        }
        if ("none".equalsIgnoreCase(raw.trim()) || "off".equalsIgnoreCase(raw.trim())) {
            return out;
        }
        for (String item : raw.split("[,\\n]")) {
            String trimmed = item.trim();
            if (!trimmed.isEmpty()) {
                out.add(trimmed);
            }
        }
        return out;
    }

    private static void addIfAllowed(Set<String> out, String raw) {
        if (raw == null || raw.trim().isEmpty()) return;
        try {
            URI uri = URI.create(raw.trim());
            if (!allowed(uri)) return;
            out.add(uri.toString());
        } catch (IllegalArgumentException ignored) {
            // 丢弃畸形镜像配置
        }
    }

    public static boolean isAllowedUrl(String raw) {
        try {
            return allowed(URI.create(raw == null ? "" : raw.trim()));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static boolean allowed(URI uri) {
        if (uri == null || uri.getHost() == null || uri.getUserInfo() != null) return false;
        if ("https".equalsIgnoreCase(uri.getScheme())) return true;
        if (!"http".equalsIgnoreCase(uri.getScheme())) return false;
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        return "127.0.0.1".equals(host) || "localhost".equals(host)
                || "::1".equals(host) || "[::1]".equals(host);
    }

    private static byte[] download(String url) throws IOException {
        URI current = URI.create(url);
        for (int hop = 0; hop < 4; hop++) {
            if (!allowed(current)) {
                throw new IOException("插件库地址不允许：" + current);
            }
            HttpURLConnection conn = (HttpURLConnection) current.toURL().openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(3500);
            conn.setReadTimeout(8000);
            conn.setRequestProperty("Accept", "application/zip, application/octet-stream, */*");
            try {
                int status = conn.getResponseCode();
                if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                    String location = conn.getHeaderField("Location");
                    conn.disconnect();
                    if (location == null || location.trim().isEmpty()) {
                        throw new IOException("插件库重定向缺少 Location");
                    }
                    current = current.resolve(location.trim());
                    continue;
                }
                if (status != 200) {
                    throw new IOException("HTTP " + status);
                }
                long deadline = System.nanoTime()
                        + java.util.concurrent.TimeUnit.SECONDS.toNanos(35);
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                try (InputStream in = conn.getInputStream()) {
                    byte[] buffer = new byte[16384];
                    int n;
                    while ((n = in.read(buffer)) > 0) {
                        if (out.size() + n > MAX_ARCHIVE_BYTES) {
                            throw new IOException("插件库归档超过 32 MiB 限制");
                        }
                        if (System.nanoTime() > deadline) {
                            throw new IOException("插件库下载超时");
                        }
                        out.write(buffer, 0, n);
                    }
                }
                byte[] data = out.toByteArray();
                if (data.length < 4 || data[0] != 'P' || data[1] != 'K') {
                    throw new IOException("插件库返回的不是 ZIP");
                }
                return data;
            } finally {
                conn.disconnect();
            }
        }
        throw new IOException("插件库重定向次数过多");
    }

    private static Cache parseArchive(byte[] archive, String source) throws IOException {
        Map<String, byte[]> all = new LinkedHashMap<String, byte[]>();
        long total = 0;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(archive),
                StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;
                String name = entry.getName().replace('\\', '/');
                if (name.isEmpty() || name.startsWith("/") || name.contains(":") || hasDotDot(name)) {
                    throw new IOException("插件库归档包含无效路径：" + name);
                }
                if (all.size() >= MAX_FILES) {
                    throw new IOException("插件库文件数量超过限制");
                }
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int n;
                while ((n = zip.read(buffer)) > 0) {
                    if (out.size() + n > MAX_FILE_BYTES) {
                        throw new IOException("插件库单文件过大：" + name);
                    }
                    total += n;
                    if (total > MAX_ARCHIVE_BYTES) {
                        throw new IOException("插件库解压后超过限制");
                    }
                    out.write(buffer, 0, n);
                }
                all.put(name, out.toByteArray());
            }
        }
        Cache result = new Cache();
        result.source = source;
        for (Map.Entry<String, byte[]> entry : all.entrySet()) {
            String path = entry.getKey();
            if (!path.endsWith("/plugin.json")) continue;
            String dir = path.substring(0, path.length() - "/plugin.json".length());
            String folder = pluginFolder(dir);
            if (folder == null) continue;
            Map<String, Object> manifest;
            try {
                manifest = Json.obj(Json.parse(new String(entry.getValue(), StandardCharsets.UTF_8)));
            } catch (Exception e) {
                continue;
            }
            if (manifest == null) continue;
            ScannedPlugin plugin = buildPlugin(folder, dir, manifest, all, source);
            if (plugin != null && !result.plugins.containsKey(plugin.id)) {
                result.plugins.put(plugin.id, plugin);
            }
        }
        if (result.plugins.isEmpty()) {
            throw new IOException("插件库中没有找到有效的 plugins/*/plugin.json");
        }
        return result;
    }

    private static ScannedPlugin buildPlugin(String folder, String dir, Map<String, Object> manifest,
                                             Map<String, byte[]> all, String source) {
        String id = Json.str(manifest.get("id"), folder).trim();
        if (!id.matches("[a-z0-9][a-z0-9._-]{1,63}")) return null;
        String version = Json.str(manifest.get("version"), "0.0.0").trim();
        if (version.isEmpty()) return null;
        String language = Json.str(manifest.get("language"), "python").trim().toLowerCase(Locale.ROOT);
        if (!"python".equals(language) && !"java".equals(language)) return null;
        String entry = Json.str(manifest.get("entry"),
                "java".equals(language) ? "plugin.jar" : "main.py").trim();
        if (entry.isEmpty() || entry.contains("..") || entry.startsWith("/")
                || entry.contains("\\")) return null;
        String mainClass = Json.str(manifest.get("main_class"), "").trim();
        if ("java".equals(language)) {
            if (!entry.toLowerCase(Locale.ROOT).endsWith(".jar") || mainClass.isEmpty()
                    || !mainClass.matches("[A-Za-z_$][A-Za-z0-9_$.]*")) {
                return null;
            }
        }
        ScannedPlugin plugin = new ScannedPlugin();
        plugin.id = id;
        plugin.version = version;
        String prefix = dir + "/";
        long size = 0;
        for (Map.Entry<String, byte[]> file : all.entrySet()) {
            if (!file.getKey().startsWith(prefix)) continue;
            String rel = file.getKey().substring(prefix.length());
            if (rel.isEmpty() || rel.startsWith("__pycache__/") || rel.contains("/__pycache__/")) {
                continue;
            }
            plugin.files.put(rel, file.getValue());
            size += file.getValue().length;
        }
        if (!plugin.files.containsKey(entry)) return null;
        plugin.meta.put("id", id);
        plugin.meta.put("name", Json.str(manifest.get("name"), id));
        plugin.meta.put("version", version);
        plugin.meta.put("description", Json.str(manifest.get("description"), ""));
        plugin.meta.put("language", language);
        plugin.meta.put("entry", entry);
        plugin.meta.put("mainClass", mainClass);
        plugin.meta.put("capabilities", manifest.get("capabilities") instanceof List
                ? manifest.get("capabilities") : new ArrayList<Object>());
        Map<String, Object> ui = Json.obj(manifest.get("ui"));
        plugin.meta.put("uiType", ui == null ? "none" : Json.str(ui.get("type"), "none"));
        plugin.meta.put("size", Long.valueOf(size));
        plugin.meta.put("files", Integer.valueOf(plugin.files.size()));
        plugin.meta.put("source", "repository");
        plugin.meta.put("repoSource", source);
        plugin.meta.put("url", repoDisplay(source));
        return plugin;
    }

    private static String repoDisplay(String source) {
        int marker = source.indexOf("/archive/");
        if (marker > 0) return source.substring(0, marker);
        return source;
    }

    private static String pluginFolder(String dir) {
        String marker = "/plugins/";
        int index = dir.indexOf(marker);
        String tail;
        if (index >= 0) {
            tail = dir.substring(index + marker.length());
        } else if (dir.startsWith("plugins/")) {
            tail = dir.substring("plugins/".length());
        } else {
            return null;
        }
        if (tail.isEmpty() || tail.contains("/")) return null;
        return tail;
    }

    private static boolean hasDotDot(String path) {
        for (String part : path.split("/")) {
            if ("..".equals(part)) return true;
        }
        return false;
    }

    private static String join(List<String> items, String sep) {
        StringBuilder sb = new StringBuilder();
        for (String item : items) {
            if (sb.length() > 0) sb.append(sep);
            sb.append(item);
        }
        return sb.toString();
    }
}
