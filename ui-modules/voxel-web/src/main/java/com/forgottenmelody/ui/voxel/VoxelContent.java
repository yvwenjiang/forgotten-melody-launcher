/*
 * SPDX-License-Identifier: MIT
 * Copyright (C) 2025 yvwenjiang 及贡献者
 * Copyright (c) 2026 FlashyBow2077（Voxel Launcher 原作者）
 *
 * 本文件属于「网页界面」部分，以MIT发布，全文见 LICENSES/MIT.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

/*
 * voxel-web —— 内容类接口（搜、看、下、装、更新）。
 */
package com.forgottenmelody.ui.voxel;

import com.forgottenmelody.api.Facade;
import com.forgottenmelody.api.Task;
import com.forgottenmelody.mc.CurseForge;
import com.forgottenmelody.mc.Favorites;
import com.forgottenmelody.mc.Mods;
import com.forgottenmelody.mc.Modpack;
import com.forgottenmelody.mc.Modrinth;
import com.forgottenmelody.util.Json;
import com.sun.net.httpserver.HttpExchange;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 上游网页界面的内容类接口：{@code search / project / project_versions / categories /
 * favorites / updates / install / download / download_many / install_pack / update_mods}。
 *
 * <p>字段名按上游（Voxel Launcher v1.6.18 的 {@code core/sources.py}）来，
 * 数据来自我们自己的内容服务（Rust {@code content.rs} + Modrinth/CurseForge）。
 */
final class VoxelContent {

    private VoxelContent() {
    }

    // ------------------------------------------------------------------ GET

    static boolean get(HttpExchange exchange, String ep, Map<String, String> query)
            throws IOException {
        if ("search".equals(ep)) {
            VoxelCompat.ok(exchange, search(query));
            return true;
        }
        if ("project".equals(ep)) {
            VoxelCompat.ok(exchange, project(query));
            return true;
        }
        if ("project_versions".equals(ep)) {
            VoxelCompat.ok(exchange, versions(query));
            return true;
        }
        if ("categories".equals(ep)) {
            VoxelCompat.ok(exchange, categories(query));
            return true;
        }
        if ("favorites".equals(ep)) {
            List<Object> items = new ArrayList<Object>();
            for (Favorites.Item item : Favorites.all()) {
                items.add(VoxelCompat.favoriteJson(item));
            }
            VoxelCompat.ok(exchange, items);
            return true;
        }
        if ("favorite/check".equals(ep)) {
            Favorites.Item probe = new Favorites.Item();
            probe.source = value(query, "source", "modrinth");
            probe.id = value(query, "id", "");
            VoxelCompat.ok(exchange, Boolean.valueOf(Favorites.contains(probe)));
            return true;
        }
        if ("updates".equals(ep)) {
            VoxelCompat.ok(exchange, updates(query));
            return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ POST

    static boolean post(HttpExchange exchange, String ep, Map<String, Object> body)
            throws IOException {
        if ("install".equals(ep)) {
            VoxelCompat.ok(exchange, install(body));
            return true;
        }
        if ("download".equals(ep)) {
            VoxelCompat.ok(exchange, download(body));
            return true;
        }
        if ("download_many".equals(ep)) {
            VoxelCompat.ok(exchange, downloadMany(body));
            return true;
        }
        if ("install_pack".equals(ep)) {
            VoxelCompat.ok(exchange, installPack(body));
            return true;
        }
        if ("update_mods".equals(ep)) {
            // 上游会挑若干项执行更新；我们按「全部可更新的」走一次修复式安装，
            // 具体哪些由 updates 接口先列给玩家看。
            VoxelCompat.ok(exchange, updateMods(body));
            return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ 搜索

    private static Map<String, Object> search(Map<String, String> query) {
        String kind = value(query, "kind", "mod");
        String source = value(query, "source", "modrinth");
        String text = value(query, "q", "");
        int page = intOf(value(query, "page", "0"), 0);
        int limit = Math.min(40, Math.max(1, intOf(value(query, "limit", "20"), 20)));
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("type", kind);
        body.put("query", text);
        body.put("source", source);
        body.put("sort", value(query, "sort", "relevance"));
        body.put("limit", Integer.valueOf(limit));
        body.put("offset", Integer.valueOf(page * limit));
        List<Object> items = new ArrayList<Object>();
        String loader = value(query, "loader", "");
        String mc = value(query, "mc", "");
        List<Object> found;
        try {
            found = Facade.get().content.search(body);
        } catch (RuntimeException e) {
            throw new IllegalStateException("搜索失败：" + e.getMessage());
        }
        for (Object raw : found) {
            Map<String, Object> project = Json.obj(raw);
            if (project == null) {
                continue;
            }
            items.add(itemJson(project, kind, loader, mc));
        }
        Map<String, Object> data = new LinkedHashMap<String, Object>();
        // 上游的 total 是服务端的命中总数；我们的内容层只回当前页，给不出总数，
        // 于是用「本页条数」并让页面按「还有更多」处理，不编一个假数字。
        data.put("total", Integer.valueOf(items.size()));
        data.put("items", items);
        data.put("partial", Boolean.TRUE);
        return data;
    }

    private static Map<String, Object> itemJson(Map<String, Object> project, String kind,
                                               String loader, String mc) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        String source = Json.str(project.get("source"), "modrinth");
        String slug = Json.str(project.get("slug"), "");
        String id = Json.str(project.get("id"), slug);
        m.put("source", source);
        m.put("id", id);
        m.put("slug", slug);
        m.put("name", Json.str(project.get("title"), slug));
        m.put("summary", Json.str(project.get("description"), ""));
        m.put("icon", Json.str(project.get("iconUrl"), ""));
        m.put("downloads", Long.valueOf(Json.lng(project.get("downloads"), 0)));
        m.put("follows", Integer.valueOf(0));
        m.put("author", Json.str(project.get("author"), ""));
        m.put("categories", new ArrayList<Object>());
        m.put("versions", mc.isEmpty() ? new ArrayList<Object>()
                : new ArrayList<Object>(java.util.Collections.singletonList(mc)));
        m.put("loaders", loader.isEmpty() ? new ArrayList<Object>()
                : new ArrayList<Object>(java.util.Collections.singletonList(loader)));
        m.put("projectType", Json.str(project.get("projectType"), kind));
        m.put("updated", "");
        m.put("url", "https://modrinth.com/" + Json.str(project.get("projectType"), kind)
                + "/" + (slug.isEmpty() ? id : slug));
        long cfId = Json.lng(project.get("cfId"), 0);
        if (cfId > 0) {
            m.put("cfId", Long.valueOf(cfId));
        }
        return m;
    }

    // ------------------------------------------------------------------ 详情 / 文件列表

    private static Map<String, Object> project(Map<String, String> query) {
        String source = value(query, "source", "modrinth");
        String id = value(query, "id", "");
        if (id.isEmpty()) {
            throw new IllegalArgumentException("缺少项目 id");
        }
        if (!"modrinth".equals(source)) {
            throw new IllegalArgumentException("CurseForge 的项目详情需要 API Key，暂未接：先用 Modrinth");
        }
        try {
            Modrinth.Project p = Modrinth.project(id);
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("source", "modrinth");
            m.put("id", p.id);
            m.put("slug", p.slug);
            m.put("name", p.title);
            m.put("summary", p.description);
            m.put("body", p.body == null ? "" : p.body);
            m.put("icon", p.iconUrl);
            m.put("downloads", Long.valueOf(p.downloads));
            // 内核的 Project 只保留四个列表用得到的字段；分类/加载器/许可这些
            // 由页面按需另问（上游把它们塞进同一个对象，我们这里留空字段而不是编造）
            m.put("follows", Integer.valueOf(0));
            m.put("categories", new ArrayList<Object>());
            m.put("loaders", new ArrayList<Object>());
            m.put("versions", new ArrayList<Object>());
            m.put("projectType", p.projectType);
            m.put("license", "");
            m.put("source_url", "");
            m.put("issues_url", "");
            m.put("updated", "");
            return m;
        } catch (IOException e) {
            throw new IllegalStateException("读取项目失败：" + e.getMessage());
        }
    }

    private static List<Object> versions(Map<String, String> query) {
        String source = value(query, "source", "modrinth");
        String id = value(query, "id", "");
        String mc = value(query, "mc", "");
        String loader = value(query, "loader", "");
        if ("any".equals(loader)) {
            loader = "";
        }
        List<Object> out = new ArrayList<Object>();
        try {
            List<Modrinth.Version> list = "curseforge".equals(source)
                    ? CurseForge.files(Facade.get().config.getCurseForgeKey(),
                    longOf(id), loader, mc)
                    : Modrinth.versions(id, loader, mc);
            for (Modrinth.Version v : list) {
                out.add(versionJson(v, source));
            }
        } catch (Exception e) {
            throw new IllegalStateException("读取文件列表失败：" + e.getMessage());
        }
        return out;
    }

    private static Map<String, Object> versionJson(Modrinth.Version v, String source) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("id", v.id);
        m.put("name", v.name == null ? "" : v.name);
        m.put("number", v.versionNumber == null ? "" : v.versionNumber);
        m.put("type", v.versionType == null ? "release" : v.versionType);
        m.put("gameVersions", split(v.gameVersions));
        m.put("loaders", split(v.loaders));
        m.put("date", "");
        m.put("downloads", Integer.valueOf(0));
        Map<String, Object> file = new LinkedHashMap<String, Object>();
        file.put("url", v.fileUrl == null ? "" : v.fileUrl);
        file.put("name", v.fileName == null ? "" : v.fileName);
        file.put("size", Long.valueOf(v.size));
        file.put("sha1", v.sha1 == null ? "" : v.sha1);
        m.put("file", file);
        List<Object> deps = new ArrayList<Object>();
        for (String[] dep : v.dependencies) {
            Map<String, Object> d = new LinkedHashMap<String, Object>();
            d.put("project_id", dep.length > 0 ? dep[0] : "");
            d.put("dependency_type", dep.length > 1 ? dep[1] : "required");
            deps.add(d);
        }
        m.put("dependencies", deps);
        m.put("source", source);
        return m;
    }

    // ------------------------------------------------------------------ 分类

    private static List<Object> categories(Map<String, String> query) {
        String source = value(query, "source", "modrinth");
        String kind = value(query, "kind", "mod");
        List<Object> out = new ArrayList<Object>();
        // 分类走「静态表 + 中文标签」：上游是从 Modrinth tag 接口现拉，
        // 但那意味着没网就没分类；分类本身是稳定集合，内置一份更可靠。
        List<String> names = categoriesOf(kind);
        for (String name : names) {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("id", name);
            m.put("name", name);
            m.put("label", VoxelZh.categoryLabel(name));
            m.put("source", source);
            out.add(m);
        }
        return out;
    }

    // ------------------------------------------------------------------ 更新

    private static List<Object> updates(Map<String, String> query) {
        String id = value(query, "instanceId", Facade.get().selectedId());
        Facade.Entry entry = Facade.get().entry(id);
        if (entry == null) {
            throw new IllegalArgumentException("请先选择一个版本");
        }
        File dir = Facade.get().instanceDir(entry.id);
        File modsDir = new File(dir, "mods");
        List<Mods.ModFile> mods = Mods.list(modsDir);
        List<Object> out = new ArrayList<Object>();
        try {
            String loader = Facade.get().content.loader(entry.id);
            String mc = Facade.get().content.mcVersion(entry.id);
            for (Modrinth.Update update : Modrinth.checkUpdates(mods, loader, mc, null)) {
                Map<String, Object> m = VoxelCompat.modJson(update.installed);
                m.put("status", "update");
                m.put("current", update.currentVersion == null ? "" : update.currentVersion);
                m.put("latest", update.latestVersion == null ? "" : update.latestVersion);
                Modrinth.Version latest = update.latest;
                m.put("url", latest == null || latest.fileUrl == null ? "" : latest.fileUrl);
                m.put("project", update.projectId == null ? "" : update.projectId);
                m.put("sizeNew", Long.valueOf(latest == null ? 0 : latest.size));
                out.add(m);
            }
        } catch (Exception e) {
            throw new IllegalStateException("检查更新失败：" + e.getMessage());
        }
        for (Mods.ModFile mod : mods) {
            boolean listed = false;
            for (Object item : out) {
                if (Json.str(Json.obj(item).get("file"), "").equals(mod.fileName())) {
                    listed = true;
                    break;
                }
            }
            if (!listed) {
                Map<String, Object> m = VoxelCompat.modJson(mod);
                m.put("status", "latest");
                m.put("current", mod.version == null ? "" : mod.version);
                m.put("latest", mod.version == null ? "" : mod.version);
                out.add(m);
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ 安装 / 下载

    private static Map<String, Object> install(Map<String, Object> body) {
        Map<String, Object> params = new LinkedHashMap<String, Object>();
        params.put("mc", Json.str(body.get("mcVersion"), ""));
        params.put("loader", Json.str(body.get("loader"), ""));
        params.put("loaderVersion", Json.str(body.get("loaderVersion"), ""));
        return taskJson(Facade.get().install.install(params));
    }

    private static Map<String, Object> download(Map<String, Object> body) {
        Map<String, Object> params = new LinkedHashMap<String, Object>();
        params.put("id", Json.str(body.get("instanceId"), Facade.get().selectedId()));
        params.put("type", Json.str(body.get("kind"), Json.str(body.get("type"), "mod")));
        params.put("source", Json.str(body.get("source"), "modrinth"));
        params.put("projectId", Json.str(body.get("id"), Json.str(body.get("projectId"), "")));
        params.put("versionId", Json.str(body.get("fileId"), Json.str(body.get("versionId"), "")));
        params.put("cfFileId", Long.valueOf(Json.lng(body.get("cfFileId"), 0)));
        params.put("cfModId", Long.valueOf(Json.lng(body.get("cfModId"), 0)));
        params.put("title", Json.str(body.get("fileName"), Json.str(body.get("name"), "资源")));
        return taskJson(Facade.get().content.installContent(params));
    }

    private static Map<String, Object> downloadMany(Map<String, Object> body) {
        List<Object> items = Json.list(body.get("items"));
        if (items == null || items.isEmpty()) {
            throw new IllegalArgumentException("没有要下载的文件");
        }
        final List<Map<String, Object>> queue = new ArrayList<Map<String, Object>>();
        for (Object raw : items) {
            Map<String, Object> item = Json.obj(raw);
            if (item != null) {
                queue.add(item);
            }
        }
        Task task = Facade.get().runTask("download", "下载 " + queue.size() + " 个文件",
                new Facade.TaskBody() {
                    @Override
                    public String run(Task task) throws Exception {
                        int done = 0;
                        for (Map<String, Object> item : queue) {
                            if (task.isCancelled()) {
                                break;
                            }
                            task.status("正在下载 " + Json.str(item.get("fileName"), ""));
                            download(item);
                            done++;
                            task.progress(done, queue.size());
                        }
                        return "已提交 " + done + " 个下载";
                    }
                });
        return taskJson(task);
    }

    private static Map<String, Object> installPack(Map<String, Object> body) {
        Map<String, Object> params = new LinkedHashMap<String, Object>();
        params.put("id", Json.str(body.get("instanceId"), Facade.get().selectedId()));
        params.put("source", Json.str(body.get("source"), "modrinth"));
        params.put("projectId", Json.str(body.get("id"), Json.str(body.get("projectId"), "")));
        params.put("versionId", Json.str(body.get("fileId"), Json.str(body.get("versionId"), "")));
        params.put("cfFileId", Long.valueOf(Json.lng(body.get("cfFileId"), 0)));
        params.put("cfModId", Long.valueOf(Json.lng(body.get("cfModId"), 0)));
        String path = Json.str(body.get("path"), "");
        if (!path.isEmpty()) {
            params.put("path", path);
        }
        params.put("title", Json.str(body.get("name"), "整合包"));
        return taskJson(Facade.get().content.installModpack(params));
    }

    private static Map<String, Object> updateMods(Map<String, Object> body) {
        String id = Json.str(body.get("instanceId"), Facade.get().selectedId());
        Facade.Entry entry = Facade.get().entry(id);
        if (entry == null) {
            throw new IllegalArgumentException("请先选择一个版本");
        }
        Map<String, Object> params = new LinkedHashMap<String, Object>();
        params.put("id", entry.id);
        return taskJson(Facade.get().content.completeDependencies(entry.id));
    }

    private static Map<String, Object> taskJson(Task task) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("id", task.kind() + ":" + System.nanoTime());
        m.put("kind", task.kind());
        m.put("title", task.title());
        m.put("state", task.isRunning() ? "running" : "done");
        m.put("progress", Integer.valueOf(0));
        m.put("done", Long.valueOf(task.done()));
        m.put("total", Long.valueOf(task.total()));
        return m;
    }

    // ------------------------------------------------------------------ 收藏

    static boolean favorite(HttpExchange exchange, String ep, Map<String, Object> body)
            throws IOException {
        Favorites.Item probe = new Favorites.Item();
        probe.source = Json.str(body.get("source"), "modrinth");
        probe.id = Json.str(body.get("id"), "");
        probe.type = Json.str(body.get("kind"), Json.str(body.get("type"), "mod"));
        if ("favorite/add".equals(ep)) {
            Favorites.Item item = new Favorites.Item();
            item.source = probe.source;
            item.id = probe.id;
            item.type = probe.type;
            item.title = Json.str(body.get("name"), Json.str(body.get("title"), probe.id));
            item.description = Json.str(body.get("summary"), Json.str(body.get("description"), ""));
            item.iconUrl = Json.str(body.get("icon"), "");
            item.downloads = Json.lng(body.get("downloads"), 0);
            item.cfId = Json.lng(body.get("cfId"), 0);
            boolean added = addFavorite(item);
            Map<String, Object> data = new LinkedHashMap<String, Object>();
            data.put("added", Boolean.valueOf(added));
            data.put("count", Integer.valueOf(Favorites.all().size()));
            VoxelCompat.ok(exchange, data);
            return true;
        }
        if ("favorite/remove".equals(ep)) {
            boolean removed = false;
            for (Favorites.Item item : Favorites.all()) {
                if (item.source.equals(probe.source) && item.id.equals(probe.id)) {
                    Favorites.remove(item);
                    removed = true;
                    break;
                }
            }
            Map<String, Object> data = new LinkedHashMap<String, Object>();
            data.put("removed", Boolean.valueOf(removed));
            data.put("count", Integer.valueOf(Favorites.all().size()));
            VoxelCompat.ok(exchange, data);
            return true;
        }
        // favorite/update：上游用来刷新图标/简介。
        boolean updated = false;
        for (Favorites.Item item : Favorites.all()) {
            if (item.source.equals(probe.source) && item.id.equals(probe.id)) {
                String summary = Json.str(body.get("summary"), "");
                if (!summary.isEmpty() && !summary.equals(item.description)) {
                    item.description = summary;
                    updated = true;
                }
                String icon = Json.str(body.get("icon"), "");
                if (!icon.isEmpty() && !icon.equals(item.iconUrl)) {
                    item.iconUrl = icon;
                    updated = true;
                }
            }
        }
        Map<String, Object> data = new LinkedHashMap<String, Object>();
        data.put("updated", Boolean.valueOf(updated));
        VoxelCompat.ok(exchange, data);
        return true;
    }

    private static boolean addFavorite(Favorites.Item item) {
        for (Favorites.Item existing : Favorites.all()) {
            if (existing.source.equals(item.source) && existing.id.equals(item.id)) {
                return false;
            }
        }
        Modrinth.Project project = Favorites.toProject(item);
        Favorites.toggle(project, item.type);
        return true;
    }

    // ------------------------------------------------------------------ 整合包比对

    static Map<String, Object> compareInstances(Map<String, Object> body) {
        String a = Json.str(body.get("a"), "");
        String b = Json.str(body.get("b"), "");
        File dirA = VoxelCompat.instanceDir(a);
        File dirB = VoxelCompat.instanceDir(b);
        if (dirA == null || dirB == null) {
            throw new IllegalArgumentException("实例不存在");
        }
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("a", a);
        out.put("b", b);
        out.put("mods", diff(new File(dirA, "mods"), new File(dirB, "mods")));
        out.put("resourcepacks", diff(new File(dirA, "resourcepacks"),
                new File(dirB, "resourcepacks")));
        out.put("shaderpacks", diff(new File(dirA, "shaderpacks"), new File(dirB, "shaderpacks")));
        return out;
    }

    private static Map<String, Object> diff(File left, File right) {
        List<String> onlyLeft = names(left);
        List<String> onlyRight = names(right);
        List<String> both = new ArrayList<String>();
        for (String name : new ArrayList<String>(onlyLeft)) {
            if (onlyRight.remove(name)) {
                onlyLeft.remove(name);
                both.add(name);
            }
        }
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("onlyA", onlyLeft);
        out.put("onlyB", onlyRight);
        out.put("both", both);
        return out;
    }

    private static List<String> names(File dir) {
        List<String> out = new ArrayList<String>();
        File[] files = dir.listFiles();
        if (files == null) {
            return out;
        }
        for (File file : files) {
            if (file.isFile()) {
                out.add(file.getName());
            }
        }
        java.util.Collections.sort(out);
        return out;
    }

    static Map<String, Object> comparePackFile(Map<String, Object> body) {
        String path = Json.str(body.get("path"), "").trim();
        if (path.isEmpty()) {
            throw new IllegalArgumentException("缺少整合包路径");
        }
        String lower = path.toLowerCase(java.util.Locale.ROOT);
        if (!lower.endsWith(".mrpack") && !lower.endsWith(".zip")) {
            throw new IllegalArgumentException("请选择 .mrpack 或 .zip 整合包");
        }
        File pack = new File(path);
        if (!pack.isFile()) {
            throw new IllegalArgumentException("整合包文件不存在");
        }
        File instance = VoxelCompat.instanceDir(Json.str(body.get("instanceId"),
                Facade.get().selectedId()));
        if (instance == null) {
            throw new IllegalArgumentException("缺少实例");
        }
        try {
            Modpack.Result info = Modpack.describe(pack);
            Map<String, Object> out = new LinkedHashMap<String, Object>();
            out.put("name", info.packName);
            out.put("version", info.packVersion);
            out.put("mcVersion", info.mcVersion);
            out.put("loader", info.loaderName);
            out.put("files", Integer.valueOf(info.files));
            out.put("instanceId", instance.getName());
            // 包里声明的文件路径只用于「有哪些内容」，与实例里已装的对一遍
            Map<String, Object> diff = new LinkedHashMap<String, Object>();
            diff.put("packFiles", Integer.valueOf(info.files));
            diff.put("instanceMods", Integer.valueOf(names(new File(instance, "mods")).size()));
            out.put("diff", diff);
            out.put("note", "只做内容规模比对；逐文件哈希比对需要完整索引（下一步）");
            return out;
        } catch (IOException e) {
            throw new IllegalStateException("读取整合包失败：" + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ 小工具

    /** 内容分类（Modrinth 的稳定集合）；中文标签由 {@link VoxelZh#categoryLabel} 给。 */
    private static List<String> categoriesOf(String kind) {
        List<String> out = new ArrayList<String>();
        String[] common = {"adventure", "cursed", "decoration", "economy", "equipment", "food",
                "game-mechanics", "library", "magic", "optimization", "storage", "technology",
                "transportation", "utility", "worldgen"};
        if ("modpack".equals(kind)) {
            String[] packs = {"adventure", "challenging", "combat", "kitchen-sink", "lightweight",
                    "magic", "multiplayer", "optimization", "quests", "technology"};
            java.util.Collections.addAll(out, packs);
        } else if ("shader".equals(kind)) {
            String[] shaders = {"cartoon", "cursed", "fantasy", "realistic", "semi-realistic",
                    "vanilla-like"};
            java.util.Collections.addAll(out, shaders);
        } else if ("resourcepack".equals(kind)) {
            String[] packs = {"16x", "32x", "48x", "64x", "128x", "256x", "512x", "audio",
                    "blocks", "decoration", "fonts", "models", "themed", "tweaks", "utility"};
            java.util.Collections.addAll(out, packs);
        } else {
            java.util.Collections.addAll(out, common);
        }
        return out;
    }

    private static String value(Map<String, String> query, String key, String fallback) {
        String v = query.get(key);
        return v == null || v.trim().isEmpty() ? fallback : v.trim();
    }

    private static int intOf(String text, int fallback) {
        try {
            return Integer.parseInt(text);
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    private static long longOf(String text) {
        try {
            return Long.parseLong(text);
        } catch (RuntimeException e) {
            return 0;
        }
    }

    private static List<Object> split(String text) {
        List<Object> out = new ArrayList<Object>();
        if (text == null || text.trim().isEmpty()) {
            return out;
        }
        for (String part : text.split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                out.add(trimmed);
            }
        }
        return out;
    }
}
