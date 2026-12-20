/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 * 本文件以 LGPL-3.0-or-later 发布，见 LICENSES/LGPL-3.0.txt。
 */
package com.forgottenmelody.api;

import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.core.Bootstrap;
import com.forgottenmelody.mc.Paths;
import com.forgottenmelody.plugin.PluginManifest;
import com.forgottenmelody.plugin.PluginProcess;
import com.forgottenmelody.plugin.PluginSystem;
import com.forgottenmelody.util.Json;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 管理员界面入口；不注册到插件 JSON-RPC。 */
public final class FacadePlugins {
    private static final long MAX_ZIP = 16L * 1024 * 1024;
    private static final int MAX_CATALOG = 256 * 1024;
    private final ConfigStore config;

    public FacadePlugins(ConfigStore config) {
        this.config = config;
    }

    /** 测试发行包的显式本地安装入口，不启动插件或服务。 */
    public static void main(String[] args) {
        FacadePlugins plugins = new FacadePlugins(new ConfigStore());
        if (args.length == 0) {
            System.err.println("用法：java -jar launcher-core.jar --install-plugin <目录或 ZIP> …");
            System.exit(2);
            return;
        }
        boolean failed = false;
        for (String arg : args) {
            try {
                System.out.println("已安装（默认禁用）：" + plugins.installLocal(new File(arg)).getAbsolutePath());
            } catch (Exception e) {
                failed = true;
                System.err.println(arg + "：安装失败：" + e.getMessage());
            }
        }
        if (failed) System.exit(1);
    }

    private PluginSystem manager() {
        PluginSystem system = new PluginSystem(Bootstrap.engine(config), config.getPluginDir(),
                config.getPythonPath());
        system.loadDisabled();
        return system;
    }

    public static List<Map<String, Object>> uiItems(String target) {
        List<Map<String, Object>> items = new ArrayList<>();
        PluginSystem active = Bootstrap.plugins();
        if (active != null)
            for (PluginProcess plugin : active.plugins()) items.addAll(plugin.uiItems(target));
        return items;
    }

    /** Only a host adapter can dispatch to another process; never registered on JSON-RPC. */
    public static boolean activateUi(String target, String owner, String id) {
        PluginSystem active = Bootstrap.plugins();
        if (active != null)
            for (PluginProcess plugin : active.plugins())
                if (owner.equals(plugin.manifest().id) && plugin.activateUi(target, id)) return true;
        return false;
    }

    public File catalogFile() {
        return new File(Paths.root(), "plugin-catalog.json");
    }

    public synchronized Map<String, Object> installed() {
        PluginSystem system = manager();
        PluginSystem active = Bootstrap.plugins();
        Map<File, PluginProcess> running = new LinkedHashMap<File, PluginProcess>();
        if (active != null) {
            for (PluginProcess plugin : active.plugins()) running.put(plugin.dir(), plugin);
        }
        List<Object> items = new ArrayList<Object>();
        for (PluginProcess plugin : system.scan()) {
            PluginManifest manifest = plugin.manifest();
            PluginProcess live = running.get(plugin.dir());
            Map<String, Object> item = summary(manifest.id, manifest.name, manifest.version, manifest.description);
            item.put("disabled", system.isDisabled(manifest.id));
            item.put("state", live == null ? "STOPPED" : live.state().name());
            item.put("error", live != null && !live.error().isEmpty() ? live.error() : manifest.problem);
            item.put("capabilities", manifest.capabilityList());
            items.add(item);
        }
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("enabled", config.getPluginSystemEnabled());
        result.put("directory", system.dir().getAbsolutePath());
        result.put("items", items);
        return result;
    }

    public synchronized void setSystemEnabled(boolean enabled) {
        config.setPluginSystemEnabled(enabled);
        config.save();
        if (enabled) Bootstrap.reloadPlugins(config, null);
        else Bootstrap.stopPlugins();
    }

    public synchronized void setEnabled(String id, boolean enabled) throws IOException {
        PluginSystem system = manager();
        for (PluginProcess plugin : system.scan()) {
            if (id.equals(plugin.manifest().id) && plugin.manifest().valid()) {
                system.setDisabledChecked(id, !enabled);
                if (config.getPluginSystemEnabled()) Bootstrap.reloadPlugins(config, null);
                return;
            }
        }
        throw new IOException("未找到有效插件：" + id);
    }

    public synchronized void uninstall(String id) throws IOException {
        PluginSystem system = manager();
        for (PluginProcess plugin : system.scan()) {
            if (!id.isEmpty() && id.equals(plugin.manifest().id)) {
                Bootstrap.stopPlugins();
                try {
                    if (!system.delete(plugin)) throw new IOException("未能删除插件：" + id);
                } finally {
                    if (config.getPluginSystemEnabled()) Bootstrap.reloadPlugins(config, null);
                }
                return;
            }
        }
        throw new IOException("未找到插件：" + id);
    }

    public synchronized File installLocal(File source) throws Exception {
        return manager().installDisabled(source, null, null);
    }

    public List<Object> catalog() throws IOException {
        List<Object> out = new ArrayList<Object>();
        for (Map<String, Object> row : entries().values()) {
            Map<String, Object> item = summary(Json.str(row.get("id")), Json.str(row.get("name")),
                    Json.str(row.get("version")), Json.str(row.get("description")));
            item.put("url", Json.str(row.get("url")));
            out.add(item);
        }
        return out;
    }

    public void installFromCatalog(String id) throws Exception {
        Map<String, Object> row = entries().get(id);
        if (row == null) throw new IOException("目录中没有插件：" + id);
        String url = Json.str(row.get("url"));
        String version = Json.str(row.get("version"));
        String sha = Json.str(row.get("sha256"));
        long size = Json.lng(row.get("size"), -1);
        File zip = File.createTempFile("melody-plugin-", ".zip");
        try {
            download(url, zip, size, sha);
            synchronized (this) {
                manager().installDisabled(zip, id, version);
            }
        } finally {
            Files.deleteIfExists(zip.toPath());
        }
    }

    private Map<String, Map<String, Object>> entries() throws IOException {
        Map<String, Map<String, Object>> out = new LinkedHashMap<String, Map<String, Object>>();
        File file = catalogFile();
        InputStream source = file.isFile() ? Files.newInputStream(file.toPath())
                : FacadePlugins.class.getResourceAsStream("/melody/plugin-catalog.json");
        if (source == null) return out;
        try (InputStream stream = source) {
            byte[] bytes = new byte[MAX_CATALOG + 1];
            int used = 0;
            int n;
            while (used < bytes.length && (n = stream.read(bytes, used, bytes.length - used)) > 0) used += n;
            if (used == bytes.length) throw new IOException("插件目录过大");
            Map<String, Object> root = Json.obj(Json.parse(new String(bytes, 0, used, StandardCharsets.UTF_8)));
            if (root == null || !(root.get("plugins") instanceof List)) throw new IOException("缺少 plugins 数组");
            for (Object raw : Json.list(root.get("plugins"))) {
                Map<String, Object> row = Json.obj(raw);
                if (row == null) throw new IOException("插件目录条目不是对象");
                String id = Json.str(row.get("id"));
                String version = Json.str(row.get("version"));
                String sha = Json.str(row.get("sha256"));
                long size = Json.lng(row.get("size"), -1);
                URI uri = URI.create(Json.str(row.get("url")));
                if (!id.matches("[a-z0-9][a-z0-9._-]{1,63}") || version.isEmpty()
                        || !sha.matches("[a-fA-F0-9]{64}") || size <= 0 || size > MAX_ZIP
                        || !"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                        || uri.getUserInfo() != null || uri.getFragment() != null || out.containsKey(id)) {
                    throw new IOException("无效或重复的插件目录条目：" + id);
                }
                out.put(id, row);
            }
        } catch (IllegalArgumentException e) {
            throw new IOException("插件目录格式有误", e);
        }
        return out;
    }

    private static void download(String url, File target, long size, String sha) throws Exception {
        URI uri = URI.create(url);
        HttpURLConnection conn = connect(uri);
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(45);
        try {
            int status = conn.getResponseCode();
            if (status == 302 && "github.com".equals(uri.getHost()) && uri.getPort() == -1
                    && uri.getPath().startsWith("/yvwenjiang/forgotten-melody-plugins/releases/download/")) {
                String location = conn.getHeaderField("Location");
                URI asset = location == null ? null : URI.create(location);
                if (asset == null || !"https".equals(asset.getScheme()) || asset.getUserInfo() != null
                        || asset.getPort() != -1 || !"release-assets.githubusercontent.com".equals(asset.getHost())) {
                    throw new IOException("无效的插件发布资产地址");
                }
                conn.disconnect();
                conn = connect(asset);
                status = conn.getResponseCode();
            }
            if (status != 200) throw new IOException("插件下载失败：HTTP " + status);
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            long total = 0;
            try (InputStream in = conn.getInputStream(); OutputStream out = Files.newOutputStream(target.toPath())) {
                byte[] buffer = new byte[8192];
                int n;
                while ((n = in.read(buffer)) != -1) {
                    total += n;
                    if (total > size || System.nanoTime() > deadline) throw new IOException("插件下载超出大小或时间限制");
                    digest.update(buffer, 0, n);
                    out.write(buffer, 0, n);
                }
            }
            StringBuilder hex = new StringBuilder();
            for (byte b : digest.digest()) {
                hex.append(Character.forDigit((b >>> 4) & 15, 16));
                hex.append(Character.forDigit(b & 15, 16));
            }
            if (total != size || !sha.equalsIgnoreCase(hex.toString())) throw new IOException("插件压缩包校验失败");
        } finally {
            conn.disconnect();
        }
    }

    private static HttpURLConnection connect(URI uri) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) uri.toURL().openConnection();
        conn.setInstanceFollowRedirects(false);
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(8000);
        return conn;
    }

    private static Map<String, Object> summary(String id, String name, String version, String description) {
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("id", id);
        result.put("name", name.isEmpty() ? id : name);
        result.put("version", version);
        result.put("description", description);
        return result;
    }
}
