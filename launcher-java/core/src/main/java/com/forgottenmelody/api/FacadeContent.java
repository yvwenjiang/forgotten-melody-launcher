/*
 * 忘却的旋律启动器重制版 — Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
 * 全文见项目根目录 LICENSE；第三方组件与原版素材的版权说明见 NOTICE。
 *
 * 本程序不含任何担保，甚至不含适销性或特定用途适用性的默示担保。
 */

/*
 * 忘却的旋律启动器 —— 附加界面共用的模组 / 资源包 / 光影 / 整合包能力。
 */
package com.forgottenmelody.api;

import com.forgottenmelody.download.HttpUtil;
import com.forgottenmelody.mc.CurseForge;
import com.forgottenmelody.mc.DownloadSources;
import com.forgottenmelody.mc.FileOps;
import com.forgottenmelody.mc.Modpack;
import com.forgottenmelody.mc.Modrinth;
import com.forgottenmelody.mc.Mods;
import com.forgottenmelody.mc.Paths;
import com.forgottenmelody.util.Json;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 内容管理：模组、资源包、光影、整合包。 */
public final class FacadeContent {

    private final Facade facade;

    FacadeContent(Facade facade) {
        this.facade = facade;
    }

    public String loader(String id) {
        String loader = Mods.loaderOf(facade.gameDir(), id);
        return loader == null ? "" : loader;
    }

    public String mcVersion(String id) {
        String mc = Mods.mcVersionOf(facade.gameDir(), id);
        if (mc == null || mc.isEmpty()) {
            Facade.Entry e = facade.entry(id);
            mc = e == null ? "" : e.mcVersion;
        }
        return mc == null ? "" : mc;
    }

    public List<Object> mods(String id) {
        Facade.Entry e = facade.entry(id);
        if (e == null) {
            return new ArrayList<Object>();
        }
        List<Object> out = new ArrayList<Object>();
        for (Mods.ModFile mod : Mods.listFast(Mods.modsDir(facade.instanceDir(e.id), false))) {
            out.add(modJson(mod));
        }
        return out;
    }

    public List<Object> files(String id, String kind) {
        Facade.Entry e = facade.entry(id);
        List<Object> out = new ArrayList<Object>();
        if (e == null) {
            return out;
        }
        File dir = facade.instanceDir(e.id);
        String folder = "resourcepacks".equals(kind) ? "resourcepacks"
                : "shaderpacks".equals(kind) ? "shaderpacks" : "";
        if (!folder.isEmpty()) {
            File[] files = new File(dir, folder).listFiles();
            if (files != null) {
                for (File f : files) {
                    if (!f.isFile()) {
                        continue;
                    }
                    Map<String, Object> m = new LinkedHashMap<String, Object>();
                    m.put("name", f.getName());
                    m.put("path", f.getAbsolutePath());
                    m.put("size", Long.valueOf(f.length()));
                    m.put("enabled", Boolean.valueOf(!f.getName().toLowerCase(Locale.ROOT)
                            .endsWith(Mods.DISABLED_SUFFIX)));
                    out.add(m);
                }
            }
        } else if ("world".equals(kind) || "saves".equals(kind)) {
            File[] dirs = new File(dir, "saves").listFiles();
            if (dirs != null) {
                for (File f : dirs) {
                    if (!f.isDirectory()) {
                        continue;
                    }
                    Map<String, Object> m = new LinkedHashMap<String, Object>();
                    m.put("name", f.getName());
                    m.put("path", f.getAbsolutePath());
                    m.put("size", Long.valueOf(sizeOf(f)));
                    m.put("enabled", Boolean.TRUE);
                    out.add(m);
                }
            }
        } else if ("screenshot".equals(kind)) {
            File[] files = new File(dir, "screenshots").listFiles();
            if (files != null) {
                for (File f : files) {
                    if (!f.isFile()) {
                        continue;
                    }
                    Map<String, Object> m = new LinkedHashMap<String, Object>();
                    m.put("name", f.getName());
                    m.put("path", f.getAbsolutePath());
                    m.put("size", Long.valueOf(f.length()));
                    m.put("enabled", Boolean.TRUE);
                    out.add(m);
                }
            }
        }
        return out;
    }

    public Map<String, Object> counts(String id) {
        Facade.Entry e = facade.entry(id);
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("mod", Integer.valueOf(e == null ? 0 : e.mods));
        out.put("resourcepack", Integer.valueOf(files(id, "resourcepack").size()));
        out.put("shader", Integer.valueOf(files(id, "shader").size()));
        out.put("world", Integer.valueOf(files(id, "world").size()));
        out.put("screenshot", Integer.valueOf(files(id, "screenshot").size()));
        return out;
    }

    public boolean toggleMod(String id, String file) {
        for (Mods.ModFile mod : Mods.listFast(Mods.modsDir(facade.instanceDir(id), false))) {
            if (mod.fileName().equals(file)) {
                boolean ok = Mods.setEnabled(mod, !mod.enabled);
                if (ok) {
                    facade.refresh();
                }
                return ok;
            }
        }
        return false;
    }

    public boolean deleteMod(String id, String file) {
        for (Mods.ModFile mod : Mods.listFast(Mods.modsDir(facade.instanceDir(id), false))) {
            if (mod.fileName().equals(file)) {
                boolean ok = Mods.delete(mod);
                if (ok) {
                    facade.refresh();
                }
                return ok;
            }
        }
        return false;
    }

    public boolean deleteFile(String id, String kind, String name) {
        Facade.Entry e = facade.entry(id);
        if (e == null) {
            return false;
        }
        File base = facade.instanceDir(e.id);
        String folder = "resourcepack".equals(kind) ? "resourcepacks"
                : "shader".equals(kind) ? "shaderpacks"
                : "world".equals(kind) ? "saves"
                : "screenshot".equals(kind) ? "screenshots" : "";
        if (folder.isEmpty()) {
            return false;
        }
        if (name == null || name.isEmpty() || !new File(name).getName().equals(name)) {
            return false;
        }
        File target = new File(new File(base, folder), name);
        FileOps.deleteTree(target);
        return true;
    }

    // ------------------------------------------------------------------ 搜索

    public List<Object> search(Map<String, Object> body) {
        String type = Facade.str(body.get("type"), "mod");
        String query = Facade.str(body.get("query"), "").trim();
        String source = Facade.str(body.get("source"), "modrinth");
        String id = Facade.str(body.get("id"), "");
        String loader = loader(id);
        String mc = mcVersion(id);
        String sort = Facade.str(body.get("sort"), "relevance");
        int offset = (int) Facade.num(body.get("offset"), 0);
        int limit = (int) Facade.num(body.get("limit"), 24);
        limit = Math.max(1, Math.min(50, limit));
        // 先走 Rust 内容服务（与下载核心同一套 HTTP/JSON，省掉 JVM 侧的解析开销）；
        // 没有原生库、或原生库是旧版没这两个符号时，静默回退到下面的 Java 实现。
        List<Object> rust = rustSearch(source, normalizeType(type), query, loader, mc, sort,
                offset, limit);
        if (rust != null) {
            return rust;
        }
        try {
            List<Modrinth.Project> projects;
            if ("curseforge".equals(source)) {
                projects = CurseForge.search(facade.config.getCurseForgeKey(), query, loader, mc,
                        sort, offset, limit, CurseForge.classIdOf(normalizeType(type)));
            } else {
                Modrinth.Sort s = Modrinth.Sort.RELEVANCE;
                for (Modrinth.Sort candidate : Modrinth.Sort.values()) {
                    if (candidate.id.equals(sort)) {
                        s = candidate;
                    }
                }
                projects = Modrinth.searchType(normalizeType(type), query, loader, mc, s, limit, offset);
            }
            List<Object> out = new ArrayList<Object>();
            for (Modrinth.Project p : projects) {
                out.add(projectJson(p));
            }
            return out;
        } catch (Exception e) {
            throw new IllegalStateException("搜索失败：" + e.getMessage());
        }
    }

    /**
     * 走 Rust 内容服务做搜索。
     *
     * @return 结果列表；原生库不可用/出错时返回 {@code null}（调用方回退 Java 实现）
     */
    private List<Object> rustSearch(String source, String type, String query, String loader,
                                    String mc, String sort, int offset, int limit) {
        Map<String, Object> request = new LinkedHashMap<String, Object>();
        request.put("source", source);
        request.put("kind", type);
        request.put("query", query);
        request.put("loader", loader == null ? "" : loader);
        request.put("mc", mc == null ? "" : mc);
        request.put("sort", sort);
        request.put("offset", Integer.valueOf(offset));
        request.put("limit", Integer.valueOf(limit));
        request.put("curseforgeKey", facade.config.getCurseForgeKey());
        request.put("curseforgeBase", facade.config.getCurseForgeBase());
        return parseRustArray(com.forgottenmelody.download.NativeCore.contentSearch(
                Json.stringify(request)));
    }

    /** 走 Rust 内容服务读文件列表；不可用时返回 null。 */
    private List<Object> rustVersions(String source, String projectId, long cfId,
                                      String loader, String mc) {
        Map<String, Object> request = new LinkedHashMap<String, Object>();
        request.put("source", source);
        request.put("projectId", projectId == null ? "" : projectId);
        request.put("cfId", Long.valueOf(cfId));
        request.put("loader", loader == null ? "" : loader);
        request.put("mc", mc == null ? "" : mc);
        request.put("curseforgeKey", facade.config.getCurseForgeKey());
        request.put("curseforgeBase", facade.config.getCurseForgeBase());
        return parseRustArray(com.forgottenmelody.download.NativeCore.contentVersions(
                Json.stringify(request)));
    }

    /** Rust 返回的是 JSON 数组字符串；解析失败一律当作"没走通"，交给 Java 实现。 */
    private static List<Object> parseRustArray(String json) {
        if (json == null) {
            return null;
        }
        try {
            Object parsed = Json.parse(json);
            if (!(parsed instanceof List)) {
                return null;
            }
            @SuppressWarnings("unchecked")
            List<Object> list = (List<Object>) parsed;
            return integralize(list);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * 把 JSON 解析出来的整数值 Double 换回 Long。
     *
     * <p>JSON 本身不区分整数与浮点，解析器一律给 Double，于是界面会把
     * {@code 259174712} 显示成 {@code 2.59174712E8}。Java 实现里这些字段是
     * {@code Long}，Rust 返回的也是整数，这里统一回 Long 以免两套实现表现不一致。
     */
    private static List<Object> integralize(List<Object> list) {
        for (int i = 0; i < list.size(); i++) {
            list.set(i, integralizeValue(list.get(i)));
        }
        return list;
    }

    private static Object integralizeValue(Object value) {
        if (value instanceof Double) {
            double d = ((Double) value).doubleValue();
            if (d == Math.rint(d) && Math.abs(d) < 9.0e15) {
                return Long.valueOf((long) d);
            }
            return value;
        }
        if (value instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> map = (Map<String, Object>) value;
            for (Map.Entry<String, Object> entry : map.entrySet()) {
                entry.setValue(integralizeValue(entry.getValue()));
            }
            return map;
        }
        if (value instanceof List) {
            @SuppressWarnings("unchecked")
            List<Object> inner = (List<Object>) value;
            for (int i = 0; i < inner.size(); i++) {
                inner.set(i, integralizeValue(inner.get(i)));
            }
            return inner;
        }
        return value;
    }

    private static String normalizeType(String type) {
        if ("resourcepack".equals(type) || "resourcepacks".equals(type)) {
            return "resourcepack";
        }
        if ("shader".equals(type) || "shaders".equals(type)) {
            return "shader";
        }
        if ("modpack".equals(type) || "modpacks".equals(type)) {
            return "modpack";
        }
        return "mod";
    }

    public List<Object> versions(Map<String, Object> body) {
        String source = Facade.str(body.get("source"), "modrinth");
        String id = Facade.str(body.get("id"), "");
        String loader = Facade.str(body.get("loader"), loader(Facade.str(body.get("instance"), "")));
        String mc = Facade.str(body.get("mc"), mcVersion(Facade.str(body.get("instance"), "")));
        String project = Facade.str(body.get("projectId"), "");
        long cfId = Facade.num(body.get("cfId"), 0);
        List<Object> rust = rustVersions(source, project, cfId, loader, mc);
        if (rust != null) {
            return rust;
        }
        try {
            List<Object> out = new ArrayList<Object>();
            if ("curseforge".equals(source)) {
                for (Modrinth.Version v : CurseForge.files(facade.config.getCurseForgeKey(),
                        cfId, loader, mc)) {
                    out.add(versionJson(v, "curseforge"));
                }
            } else {
                String wantLoader = loader == null ? "" : loader.trim().toLowerCase(Locale.ROOT);
                for (Modrinth.Version v : Modrinth.allVersions(project)) {
                    String versions = v.gameVersions == null ? "" : v.gameVersions;
                    String loaders = v.loaders == null ? "" : v.loaders.toLowerCase(Locale.ROOT);
                    if (!mc.isEmpty() && !containsToken(versions, mc)) {
                        continue;
                    }
                    if (!wantLoader.isEmpty() && !"vanilla".equals(wantLoader)
                            && !loaders.isEmpty() && !containsToken(loaders, wantLoader)) {
                        continue;
                    }
                    out.add(versionJson(v, "modrinth"));
                }
            }
            return out;
        } catch (Exception e) {
            throw new IllegalStateException("读取文件列表失败：" + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ 安装

    public Task installContent(final Map<String, Object> body) {
        final String id = Facade.str(body.get("id"), facade.selectedId());
        final String source = Facade.str(body.get("source"), "modrinth");
        final String type = normalizeType(Facade.str(body.get("type"), "mod"));
        final String versionId = Facade.str(body.get("versionId"), "");
        final String projectId = Facade.str(body.get("projectId"), "");
        final String title = Facade.str(body.get("title"), projectId);
        final long cfFileId = Facade.num(body.get("cfFileId"), 0);
        final long cfModId = Facade.num(body.get("cfModId"), 0);
        final Facade.Entry entry = facade.entry(id);
        if (entry == null) {
            throw new IllegalArgumentException("请先选择版本");
        }
        if ("modpack".equals(type)) {
            return installModpack(body);
        }
        return facade.runTask("content", "安装 " + title, new Facade.TaskBody() {
            @Override
            public String run(Task task) throws Exception {
                File instance = facade.instanceDir(entry.id);
                String loader = loader(entry.id);
                String mc = mcVersion(entry.id);
                if ("curseforge".equals(source)) {
                    String folder = "resourcepack".equals(type) ? "resourcepacks"
                            : "shader".equals(type) ? "shaderpacks" : "mods";
                    File dest = new File(instance, folder);
                    File file = CurseForge.download(facade.config.getCurseForgeKey(),
                            cfModId, cfFileId, title + ".jar", 0, dest,
                            task.progressCallback(), task.cancelCheck());
                    facade.refresh();
                    return "已安装：" + file.getName();
                }
                Modrinth.Version version = versionId.isEmpty()
                        ? Modrinth.newestFor(projectId, loader, mc)
                        : Modrinth.version(versionId);
                if (version == null) {
                    throw new Exception("没有找到适配当前版本的文件");
                }
                File dest;
                if ("resourcepack".equals(type) || "shader".equals(type)) {
                    dest = new File(instance, "resourcepack".equals(type)
                            ? "resourcepacks" : "shaderpacks");
                    File file = Modrinth.install(version, dest, "", task.progressCallback(),
                            task.cancelCheck());
                    facade.refresh();
                    return "已安装：" + file.getName();
                }
                dest = Mods.modsDir(instance, true);
                List<File> files = Modrinth.installWithDependencies(version, dest, loader, mc,
                        new Modrinth.Listener() {
                            @Override
                            public void onLog(String line) {
                                task.log(line);
                            }

                            @Override
                            public void onStatus(String text) {
                                task.status(text);
                            }
                        }, task.progressCallback(), task.cancelCheck());
                facade.refresh();
                return "已安装 " + files.size() + " 个文件（含前置）";
            }
        });
    }

    public Task installLocal(final String id, final String path, final String kind) {
        final Facade.Entry entry = facade.entry(id);
        if (entry == null) {
            throw new IllegalArgumentException("请先选择版本");
        }
        final File source = new File(path == null ? "" : path);
        if (!source.isFile()) {
            throw new IllegalArgumentException("文件不存在：" + source);
        }
        if (!"mod".equals(kind) && !"resourcepack".equals(kind)
                && !"shader".equals(kind)) {
            throw new IllegalArgumentException("这个分类不支持安装本地文件：" + kind);
        }
        return facade.runTask("content-local", "安装 " + source.getName(), new Facade.TaskBody() {
            @Override
            public String run(Task task) throws Exception {
                File instance = facade.instanceDir(entry.id);
                String folder = "resourcepack".equals(kind) ? "resourcepacks"
                        : "shader".equals(kind) ? "shaderpacks" : "mods";
                File dest = new File(instance, folder);
                if (!dest.isDirectory() && !dest.mkdirs()) {
                    throw new Exception("无法创建目录：" + dest);
                }
                File target = new File(dest, source.getName());
                if (!FileOps.copyFile(source, target)) {
                    throw new Exception("复制失败：" + source);
                }
                facade.refresh();
                return "已安装：" + target.getName();
            }
        });
    }

    public Task installModpack(final Map<String, Object> body) {
        final String id = Facade.str(body.get("id"), facade.selectedId());
        final String source = Facade.str(body.get("source"), "modrinth");
        final String versionId = Facade.str(body.get("versionId"), "");
        final String projectId = Facade.str(body.get("projectId"), "");
        final String title = Facade.str(body.get("title"), projectId);
        final String localPath = Facade.str(body.get("path"), "");
        final long cfFileId = Facade.num(body.get("cfFileId"), 0);
        final long cfModId = Facade.num(body.get("cfModId"), 0);
        final String fallback = mcVersion(id);
        return facade.runTask("modpack", "安装整合包 " + title, new Facade.TaskBody() {
            @Override
            public String run(Task task) throws Exception {
                File pack;
                if (!localPath.isEmpty()) {
                    pack = new File(localPath);
                    if (!pack.isFile()) {
                        throw new Exception("整合包文件不存在：" + pack);
                    }
                } else {
                    File cache = Paths.cache();
                    if (!cache.isDirectory() && !cache.mkdirs()) {
                        throw new Exception("无法创建缓存目录：" + cache);
                    }
                    if ("curseforge".equals(source)) {
                        pack = CurseForge.download(facade.config.getCurseForgeKey(), cfModId,
                                cfFileId, title + ".zip", 0, cache,
                                task.progressCallback(), task.cancelCheck());
                    } else {
                        Modrinth.Version version = versionId.isEmpty()
                                ? Modrinth.newestFor(projectId, "", "")
                                : Modrinth.version(versionId);
                        if (version == null) {
                            throw new Exception("没有找到整合包文件");
                        }
                        String name = version.fileName == null || version.fileName.isEmpty()
                                ? projectId + ".zip" : version.fileName;
                        pack = new File(cache, Modrinth.sanitize(name));
                        if (!pack.isFile() || (version.size > 0 && pack.length() != version.size)) {
                            HttpUtil.downloadToFile(version.fileUrl, pack,
                                    task.progressCallback(), task.cancelCheck());
                        }
                    }
                }
                task.status("正在安装整合包 " + pack.getName() + " …");
                Modpack.Result result = Modpack.install(pack, facade.gameDir(),
                        facade.config.getJavaPath(), facade.config.getSegmentCount(),
                        facade.config.source(), facade.config.getCurseForgeKey(), fallback,
                        new Modpack.Listener() {
                            @Override
                            public void onLog(String line) {
                                task.log(line);
                            }

                            @Override
                            public void onStatus(String text) {
                                task.status(text);
                            }

                            @Override
                            public void onProgress(long done, long total) {
                                task.progress(done, total);
                            }
                        }, task.cancelCheck());
                String path = result.instanceDir.getAbsolutePath();
                String base = facade.gameDir().getAbsolutePath();
                if (path.startsWith(base + File.separator)) {
                    path = path.substring(base.length() + 1);
                }
                facade.config.setInstanceDir(result.packId, path);
                facade.config.setVersion(result.packId);
                facade.config.save();
                facade.refresh();
                task.detail("versionId", result.packId);
                return "整合包安装完成：" + result.summary();
            }
        });
    }

    public Task completeDependencies(final String id) {
        final Facade.Entry entry = facade.entry(id);
        if (entry == null) {
            throw new IllegalArgumentException("请先选择版本");
        }
        return facade.runTask("dependencies", "补全模组依赖", new Facade.TaskBody() {
            @Override
            public String run(Task task) throws Exception {
                Modrinth.Completion completion = Modrinth.completeDependencies(
                        Mods.modsDir(facade.instanceDir(entry.id), true),
                        loader(entry.id), mcVersion(entry.id),
                        new Modrinth.Listener() {
                            @Override
                            public void onLog(String line) {
                                task.log(line);
                            }

                            @Override
                            public void onStatus(String text) {
                                task.status(text);
                            }
                        }, task.progressCallback(), task.cancelCheck());
                facade.refresh();
                return "已补装 " + completion.installed.size() + " 个依赖"
                        + (completion.unresolved.isEmpty() ? ""
                        : "；仍有 " + completion.unresolved.size() + " 个未解决");
            }
        });
    }

    // ------------------------------------------------------------------ JSON

    private static Map<String, Object> modJson(Mods.ModFile mod) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("file", mod.fileName());
        m.put("name", mod.name == null || mod.name.isEmpty() ? mod.fileName() : mod.name);
        m.put("version", mod.version == null ? "" : mod.version);
        m.put("loader", mod.loader == null ? "" : mod.loader);
        m.put("description", mod.description == null ? "" : mod.description);
        m.put("enabled", Boolean.valueOf(mod.enabled));
        m.put("size", Long.valueOf(mod.size));
        return m;
    }

    private static boolean containsToken(String list, String token) {
        if (list == null || token == null || token.isEmpty()) {
            return false;
        }
        for (String part : list.split("[, ]+")) {
            if (part.trim().equalsIgnoreCase(token)) {
                return true;
            }
        }
        return false;
    }

    private static Map<String, Object> projectJson(Modrinth.Project p) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("id", p.id);
        m.put("slug", p.slug);
        m.put("title", p.title);
        m.put("description", p.description);
        m.put("author", p.author);
        m.put("downloads", Long.valueOf(p.downloads));
        m.put("iconUrl", p.iconUrl);
        m.put("projectType", p.projectType);
        m.put("source", p.source);
        m.put("cfId", Long.valueOf(p.cfId));
        return m;
    }

    private static Map<String, Object> versionJson(Modrinth.Version v, String source) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("id", v.id);
        m.put("name", v.name);
        m.put("versionNumber", v.versionNumber);
        m.put("gameVersions", v.gameVersions);
        m.put("loaders", v.loaders);
        m.put("fileName", v.fileName);
        m.put("size", Long.valueOf(v.size));
        m.put("versionType", v.versionType);
        m.put("source", source);
        m.put("cfId", Long.valueOf(v.cfModId));
        m.put("cfFileId", Long.valueOf(v.cfFileId));
        return m;
    }

    private static long sizeOf(File file) {
        if (file == null) {
            return 0;
        }
        if (file.isFile()) {
            return file.length();
        }
        long total = 0;
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                total += sizeOf(child);
            }
        }
        return total;
    }
}
