/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

/*
 * 忘却的旋律启动器 —— 附加界面共用的模组 / 资源包 / 光影 / 整合包能力。
 */
package com.forgottenmelody.api;

import com.forgottenmelody.download.HttpUtil;
import com.forgottenmelody.mc.ContentIndex;
import com.forgottenmelody.mc.CurseForge;
import com.forgottenmelody.mc.DownloadSources;
import com.forgottenmelody.mc.FileOps;
import com.forgottenmelody.mc.Modpack;
import com.forgottenmelody.mc.ModpackTransfer;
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
        // 版本列表里暂时没有这个 id（刚建好还没扫描到）也要能列：否则「刚装完的材质包
        // 列表是空的」——界面上看就是装失败了。
        String useId = e == null ? id : e.id;
        if (useId == null || useId.trim().isEmpty()) {
            return out;
        }
        File dir = facade.instanceDir(useId);
        String k = normalizeKind(kind);
        String folder = "resourcepack".equals(k) ? "resourcepacks"
                : "shader".equals(k) ? "shaderpacks" : "";
        if (!folder.isEmpty()) {
            File[] files = new File(dir, folder).listFiles();
            if (files != null) {
                for (File f : files) {
                    if (!f.isFile() || isPartial(f.getName())) {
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
        } else if ("world".equals(k)) {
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
                    // 目录在、但还没有 level.dat 的，通常是正在复制/刚建的世界：
                    // 列表里照样列出来（别让玩家以为存档丢了），但标成「未完成」。
                    m.put("valid", Boolean.valueOf(new File(f, "level.dat").isFile()));
                    out.add(m);
                }
            }
        } else if ("screenshot".equals(k)) {
            File[] files = new File(dir, "screenshots").listFiles();
            if (files != null) {
                for (File f : files) {
                    if (!f.isFile() || isPartial(f.getName())) {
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
                    // 删了模组，「已安装」标记也得跟着消失（否则搜索结果会一直挂着绿标）
                    ContentIndex.forgetFile(id, mod.fileName());
                    facade.refresh();
                }
                return ok;
            }
        }
        return false;
    }

    public boolean deleteFile(String id, String kind, String name) {
        Facade.Entry e = facade.entry(id);
        String useId = e == null ? id : e.id;
        if (useId == null || useId.trim().isEmpty()) {
            return false;
        }
        File base = facade.instanceDir(useId);
        String k = normalizeKind(kind);
        String folder = "resourcepack".equals(k) ? "resourcepacks"
                : "shader".equals(k) ? "shaderpacks"
                : "world".equals(k) ? "saves"
                : "screenshot".equals(k) ? "screenshots" : "";
        if (folder.isEmpty()) {
            return false;
        }
        if (name == null || name.isEmpty() || name.endsWith(".") || name.endsWith(" ")
                || name.matches(".*[/\\\\:\\p{Cntrl}].*")) return false;
        if ("world".equals(k)) {
            if (facade.running() || facade.launchBusy() || facade.task.isRunning()) return false;
            try {
                com.forgottenmelody.mc.VersionArchive.removeWorld(base, name);
                return true;
            } catch (java.io.IOException e2) {
                throw new IllegalStateException("未能归档存档：" + e2.getMessage(), e2);
            }
        }
        java.nio.file.Path parent = new File(base, folder).toPath().toAbsolutePath().normalize();
        java.nio.file.Path target = parent.resolve(name);
        try {
            // 内容入口只删除普通文件，不递归进入目录或联接。
            if (!parent.equals(parent.toRealPath()) || !java.nio.file.Files.isRegularFile(
                    target, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return false;
            java.nio.file.Files.delete(target);
        } catch (java.io.IOException e2) {
            return false;
        }
        ContentIndex.forgetFile(useId, name);
        return true;
    }

    // ------------------------------------------------------------------ 搜索

    public List<Object> search(Map<String, Object> body) {
        String type = normalizeType(Facade.str(body.get("type"), "mod"));
        String query = Facade.str(body.get("query"), "").trim();
        String source = Facade.str(body.get("source"), "modrinth");
        String id = Facade.str(body.get("id"), "");
        String loader = loader(id);
        String mc = mcVersion(id);
        String sort = Facade.str(body.get("sort"), "relevance");
        int offset = (int) Facade.num(body.get("offset"), 0);
        int limit = (int) Facade.num(body.get("limit"), 24);
        limit = Math.max(1, Math.min(50, limit));
        // 内容服务实现统一在 `mc/Modrinth` 与 `mc/CurseForge`：它们内部调用 Rust
        // 服务层（`native-rust/src/content.rs`），不在原生库时才报错。
        // 这里不再单独走一条 Rust 路径——同一次请求打两遍没有意义。
        try {
            List<Modrinth.Project> projects;
            if ("curseforge".equals(source)) {
                projects = CurseForge.search(facade.config.getCurseForgeKey(), query, loader, mc,
                        sort, offset, limit, CurseForge.classIdOf(type));
            } else {
                Modrinth.Sort s = Modrinth.Sort.RELEVANCE;
                for (Modrinth.Sort candidate : Modrinth.Sort.values()) {
                    if (candidate.id.equals(sort)) {
                        s = candidate;
                    }
                }
                projects = Modrinth.searchType(type, query, loader, mc, s, limit, offset);
            }
            List<Object> out = new ArrayList<Object>();
            for (Modrinth.Project p : projects) {
                out.add(projectJson(p));
            }
            // 搜索结果带上「已安装」：没有结果时无需枚举本地文件。
            return out.isEmpty() ? out : ContentIndex.annotate(id, source, type, out,
                    installedNames(id, type));
        } catch (Exception e) {
            throw new IllegalStateException("搜索失败：" + e.getMessage());
        }
    }

    /** 这台实例里某类内容已经有哪些文件（用于核对安装记录和匹配文件名）。 */
    private java.util.Set<String> installedNames(String id, String kind) {
        java.util.Set<String> out = new java.util.LinkedHashSet<String>();
        if ("modpack".equals(kind)) {
            // 整合包装进来就是一个实例：实例 id 通常就是整合包自己的 id/名字
            for (Facade.Entry entry : facade.entries()) {
                out.add(entry.id);
            }
            return out;
        }
        if ("mod".equals(kind)) {
            for (Object raw : mods(id)) {
                Map<String, Object> mod = Json.obj(raw);
                if (mod != null) {
                    out.add(Json.str(mod.get("file"), ""));
                }
            }
            return out;
        }
        for (Object raw : files(id, kind)) {
            Map<String, Object> file = Json.obj(raw);
            if (file != null) {
                out.add(Json.str(file.get("name"), ""));
            }
        }
        return out;
    }

    /**
     * 内容种类归一：单数/复数/常见别名都收。
     *
     * <p>早先 {@code files()} 只认 `resourcepacks`/`shaderpacks`（复数），而网页和 TUI 传的是
     * `resourcepack`/`shader`（单数）——结果是**已安装的光影/材质包永远是空列表、计数永远是 0**。
     * 归一放在一处，别再让两边各猜一种写法。
     */
    static String normalizeKind(String kind) {
        String k = kind == null ? "" : kind.trim().toLowerCase(Locale.ROOT);
        if ("resourcepacks".equals(k) || "resource_pack".equals(k) || "texturepack".equals(k)
                || "texturepacks".equals(k) || "texture_pack".equals(k)) {
            return "resourcepack";
        }
        if ("shaders".equals(k) || "shaderpack".equals(k) || "shaderpacks".equals(k)) {
            return "shader";
        }
        if ("worlds".equals(k) || "saves".equals(k) || "save".equals(k)) {
            return "world";
        }
        if ("screenshots".equals(k)) {
            return "screenshot";
        }
        if ("mods".equals(k) || "datapack".equals(k) || "datapacks".equals(k)) {
            // 数据包目前和模组共用「模组」页：放进 mods/ 会被游戏忽略，所以只在读取时按模组处理
            return "mod".equals(k) ? "mod" : k;
        }
        return k.isEmpty() ? "mod" : k;
    }

    /**
     * 下载中间文件不算「已安装内容」。
     *
     * <p>下载器先写 `.part` 再改名，网断了会留下半截文件——早先它会被列进「已安装资源包」，
     * 玩家看到的是一个装了但游戏不认的文件。
     */
    private static boolean isPartial(String name) {
        String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".part") || lower.endsWith(".tmp") || lower.endsWith(".download")
                || lower.endsWith(".crdownload");
    }

    /** 项目标题 → 能当文件名的样子（标题里可能有 / : | 之类）。 */
    private static String safeFileName(String title) {
        String text = title == null ? "" : title.trim();
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < text.length() && out.length() < 80; i++) {
            char ch = text.charAt(i);
            if ("\\/:*?\"<>|".indexOf(ch) >= 0 || ch < 0x20) {
                out.append('_');
            } else {
                out.append(ch);
            }
        }
        String name = out.toString().trim();
        return name.isEmpty() ? "content" : name;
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
        try {
            List<Object> out = new ArrayList<Object>();
            if ("curseforge".equals(source)) {
                for (Modrinth.Version v : CurseForge.files(facade.config.getCurseForgeKey(),
                        cfId, loader, mc)) {
                    out.add(versionJson(v, "curseforge"));
                }
            } else {
                // Modrinth 侧把「加载器 + 游戏版本」的过滤下推给了服务层，这里不再二次筛选。
                for (Modrinth.Version v : Modrinth.versions(project, loader, mc)) {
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
                    // 材质包/光影是 .zip：写成 .jar 游戏根本不会认
                    String ext = "resourcepack".equals(type) || "shader".equals(type)
                            ? ".zip" : ".jar";
                    File dest = new File(instance, folder);
                    File file = CurseForge.download(facade.config.getCurseForgeKey(),
                            cfModId, cfFileId, safeFileName(title) + ext, 0, dest,
                            task.progressCallback(), task.cancelCheck());
                    ContentIndex.record(entry.id, "curseforge", projectId, type, title,
                            file.getName(), String.valueOf(cfFileId), "");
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
                    ContentIndex.record(entry.id, "modrinth", projectId, type, title,
                            file.getName(), version.id, version.versionNumber);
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
                ContentIndex.record(entry.id, "modrinth", projectId, type, title,
                        files.isEmpty() ? "" : files.get(0).getName(), version.id,
                        version.versionNumber);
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
                ContentIndex.record(entry.id, "local", source.getName(), kind,
                        source.getName(), target.getName(), "", "");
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

    // ------------------------------------------------------------------ 整合包导出 / 升级 / 回滚

    public Map<String, Object> describeModpack(String path) {
        File pack = new File(path == null ? "" : path);
        if (!pack.isFile()) {
            throw new IllegalArgumentException("整合包文件不存在：" + pack);
        }
        try {
            Modpack.Result result = Modpack.describe(pack);
            Map<String, Object> out = new LinkedHashMap<String, Object>();
            out.put("ok", Boolean.TRUE);
            out.put("format", result.format == null ? "" : result.format.name());
            out.put("packId", result.packId == null ? "" : result.packId);
            out.put("packName", result.packName == null ? "" : result.packName);
            out.put("packVersion", result.packVersion == null ? "" : result.packVersion);
            out.put("mcVersion", result.mcVersion == null ? "" : result.mcVersion);
            out.put("loaderName", result.loaderName == null ? "" : result.loaderName);
            return out;
        } catch (Exception e) {
            throw new IllegalStateException("读取整合包失败：" + e.getMessage(), e);
        }
    }

    public Map<String, Object> previewUpgrade(final Map<String, Object> body) {
        final String id = Facade.str(body.get("id"), facade.selectedId());
        final String path = Facade.str(body.get("path"), "").trim();
        final Facade.Entry entry = facade.entry(id);
        if (entry == null) {
            throw new IllegalArgumentException("请先选择版本");
        }
        if (path.isEmpty()) {
            throw new IllegalArgumentException("请选择整合包文件");
        }
        File pack = new File(path);
        if (!pack.isFile()) {
            throw new IllegalArgumentException("整合包文件不存在：" + pack);
        }
        try {
            ModpackTransfer.Preview preview = ModpackTransfer.preview(pack,
                    facade.gameDir(), entry.id, facade.instanceDir(entry.id));
            return preview.toMap();
        } catch (Exception e) {
            throw new IllegalStateException("预览整合包升级失败：" + e.getMessage(), e);
        }
    }

    public Task exportModpack(final Map<String, Object> body) {
        final String id = Facade.str(body.get("id"), facade.selectedId());
        final String path = Facade.str(body.get("path"), "").trim();
        final Facade.Entry entry = facade.entry(id);
        if (entry == null) {
            throw new IllegalArgumentException("请先选择版本");
        }
        return facade.runTask("modpack-export", "导出整合包 " + entry.id,
                new Facade.TaskBody() {
                    @Override
                    public String run(Task task) throws Exception {
                        File out = path.isEmpty() ? null : new File(path);
                        ModpackTransfer.ExportResult result = ModpackTransfer.export(
                                facade.gameDir(), entry.id, facade.instanceDir(entry.id), out);
                        task.detail("path", result.file.getAbsolutePath());
                        task.detail("files", Integer.valueOf(result.files));
                        task.detail("bytes", Long.valueOf(result.bytes));
                        return "已导出整合包：" + result.file.getAbsolutePath();
                    }
                });
    }

    public Task upgradeModpack(final Map<String, Object> body) {
        final String id = Facade.str(body.get("id"), facade.selectedId());
        final String path = Facade.str(body.get("path"), "").trim();
        final Facade.Entry entry = facade.entry(id);
        if (entry == null) {
            throw new IllegalArgumentException("请先选择版本");
        }
        if (path.isEmpty()) {
            throw new IllegalArgumentException("请选择整合包文件");
        }
        final File pack = new File(path);
        if (!pack.isFile()) {
            throw new IllegalArgumentException("整合包文件不存在：" + pack);
        }
        return facade.runTask("modpack-upgrade", "升级整合包 " + entry.id,
                new Facade.TaskBody() {
                    @Override
                    public String run(Task task) throws Exception {
                        ModpackTransfer.UpgradeResult result = ModpackTransfer.applyUpgrade(
                                pack, facade.gameDir(), entry.id, facade.instanceDir(entry.id),
                                facade.config.getSegmentCount(), facade.config.source(),
                                facade.config.getCurseForgeKey(), new Modpack.Listener() {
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
                        task.detail("snapshotId", result.snapshotId);
                        facade.refresh();
                        return result.summary;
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
