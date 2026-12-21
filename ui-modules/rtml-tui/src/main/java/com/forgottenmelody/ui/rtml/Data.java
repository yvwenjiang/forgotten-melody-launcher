/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 * Copyright (C) MEKCCK 及 RTML 贡献者
 *
 * 本文件属于「终端界面」部分，以GNU 通用公共许可证第 3 版或更新版本（GPL-3.0-or-later）发布，全文见 LICENSES/GPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

/*
 * rtml-tui —— 忘却的旋律启动器的 RTML 风格终端界面（附加模块）。
 * 界面布局与主题参考 RTML（https://github.com/MEKCCK/RTML，GPL-3.0）。
 * 本文件按 GPL-3.0 分发，完整许可证见模块目录 COPYING。
 */
package com.forgottenmelody.ui.rtml;

import com.forgottenmelody.api.Facade;
import com.forgottenmelody.api.Task;
import com.forgottenmelody.auth.Account;
import com.forgottenmelody.auth.AccountStore;
import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.mc.InstanceScanner;
import com.forgottenmelody.mc.Isolation;
import com.forgottenmelody.mc.MinecraftLauncher;
import com.forgottenmelody.mc.Mods;
import com.forgottenmelody.mc.Paths;
import com.forgottenmelody.util.Platform;
import com.forgottenmelody.util.Text;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * RTML 界面与 launcher-core 之间的适配层。
 *
 * <p>上游 RTML 有自己的 {@code InstanceManager} / {@code config::Settings}；
 * 这里全部换成 {@code launcher-core} 的公开 API：版本列表用
 * {@link MinecraftLauncher#scanVersionIndex(File)}，实例目录用
 * {@link Isolation#resolve}，模组用 {@link Mods}，账号用 {@link AccountStore}。
 * 业务侧一行不改——这正是「两个 JAR」拆分的目的。
 */
final class Data {

    final ConfigStore config;
    final AccountStore accounts;
    final Facade facade = Facade.get();
    File gameDir;
    final List<Entry> instances = new ArrayList<Entry>();
    String scanSource = "java";
    long scanMs;

    private volatile MinecraftLauncher.LaunchHandle handle;
    private volatile String status = "就绪";
    private volatile long progressDone;
    private volatile long progressTotal;
    private volatile String runningId = "";

    Data(ConfigStore config) {
        this.config = config;
        this.accounts = facade.accounts;
        String configured = config.getGameDir();
        this.gameDir = configured == null || configured.trim().isEmpty()
                ? MinecraftLauncher.defaultGameDir() : new File(configured);
    }

    /** 本地版本（RTML 的「实例」在重制版里对应一个版本）。 */
    static final class Entry {
        String id = "";
        String kind = "release";
        String loader = "vanilla";
        String mcVersion = "";
        int javaMajor;
        String releaseTime = "";
        boolean incomplete;
        int mods;

        String label() {
            StringBuilder sb = new StringBuilder(id);
            if (loader != null && !loader.isEmpty() && !"vanilla".equals(loader)) {
                sb.append(" · ").append(loader);
            }
            return sb.toString();
        }
    }

    synchronized void reload() {
        facade.refresh();
        gameDir = facade.gameDir();
        scanSource = facade.scanSource();
        scanMs = facade.scanMs();
        instances.clear();
        for (Facade.Entry e : facade.entries()) {
            Entry entry = new Entry();
            entry.id = e.id;
            entry.kind = e.kind;
            entry.loader = e.loader;
            entry.javaMajor = e.javaMajor;
            entry.releaseTime = e.releaseTime;
            entry.mcVersion = e.mcVersion;
            entry.incomplete = e.incomplete;
            entry.mods = e.mods;
            instances.add(entry);
        }
        status = instances.isEmpty()
                ? "没有找到已安装版本；按 i 安装一个，或把已有 .minecraft 指到设置里的游戏目录"
                : "就绪 · " + instances.size() + " 个版本";
    }

    Task task() {
        return facade.task;
    }

    /** Facade 快捷操作：全部交回 core，TUI 只读结果。 */
    void verify(String id, boolean deep) {
        facade.install.verify(id, deep);
        status = "正在校验 " + id;
    }

    void repair(String id, boolean deep) {
        facade.install.repair(id, deep);
        status = "正在修复 " + id;
    }

    void install(String mc, String loader, String loaderVersion, String optifineVersion) {
        java.util.Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("mc", mc);
        body.put("loader", loader == null || loader.isEmpty() ? "vanilla" : loader);
        body.put("loaderVersion", loaderVersion == null ? "" : loaderVersion);
        if (optifineVersion != null && !optifineVersion.trim().isEmpty()) {
            body.put("optifine", Boolean.TRUE);
            body.put("optifineVersion", optifineVersion.trim());
        }
        facade.install.install(body);
        status = "正在安装 " + mc;
    }

    String archiveVersion(String id) {
        try {
            File archive = facade.install.archiveVersion(id);
            if (archive == null) return "找不到这个版本";
            reload();
            return "已归档：" + archive.getAbsolutePath();
        } catch (RuntimeException e) {
            return e.getMessage();
        }
    }

    void renameVersion(String id, String name) {
        facade.install.renameInstance(id, name);
        status = "正在重命名 " + id;
    }

    void script(String id, String kind) {
        facade.install.generateScript(id, kind);
        status = "正在生成启动脚本";
    }

    void importForeign(String dir) {
        facade.install.importForeign("", dir);
        status = "正在导入 " + dir;
    }

    void searchInstall(String query, int tab) {
        final Entry entry = selected(facade.selectedId());
        if (entry == null) {
            status = "请先选择版本";
            return;
        }
        if (tab > 2) {
            status = "存档和截图不能在线安装";
            return;
        }
        java.util.Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("id", entry.id);
        body.put("source", "modrinth");
        body.put("type", contentType(tab));
        body.put("query", query);
        body.put("title", query);
        facade.content.installContent(body);
        status = "正在搜索并安装 " + query;
    }

    void installLocal(String path, int tab) {
        Entry entry = selected(facade.selectedId());
        if (entry == null) {
            status = "请先选择版本";
            return;
        }
        if (tab > 2) {
            status = "存档和截图不支持这样导入";
            return;
        }
        facade.content.installLocal(entry.id, path, contentType(tab));
        status = "正在安装本地文件 " + path;
    }

    /** TUI 的 5 个内容页 -> Facade 的内容类型。 */
    static String contentType(int tab) {
        switch (tab) {
            case 1:
                return "resourcepack";
            case 2:
                return "shader";
            case 3:
                return "world";
            case 4:
                return "screenshot";
            default:
                return "mod";
        }
    }

    private static String contentDir(int tab) {
        switch (tab) {
            case 1:
                return "resourcepacks";
            case 2:
                return "shaderpacks";
            case 3:
                return "saves";
            case 4:
                return "screenshots";
            default:
                return "mods";
        }
    }

    List<Map<String, Object>> files(Entry entry, int tab) {
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        if (entry == null) {
            return out;
        }
        for (Object o : facade.content.files(entry.id, contentType(tab))) {
            if (o instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> m = (Map<String, Object>) o;
                out.add(m);
            }
        }
        return out;
    }

    void openContentDir(Entry entry, int tab) {
        if (entry == null) {
            return;
        }
        Platform.openPath(new File(instanceDir(entry), contentDir(tab)));
    }

    boolean deleteContent(Entry entry, int tab, String name) {
        if (entry == null) {
            return false;
        }
        boolean ok = tab == 0
                ? facade.content.deleteMod(entry.id, name)
                : facade.content.deleteFile(entry.id, contentType(tab), name);
        if (ok) {
            status = "已删除 " + name;
            reload();
        } else {
            status = "删除失败：" + name;
        }
        return ok;
    }

    void installModpack(String path) {
        java.util.Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("path", path);
        body.put("title", new File(path).getName());
        facade.content.installModpack(body);
        status = "正在安装整合包 " + path;
    }

    void completeDependencies() {
        Entry entry = selected(facade.selectedId());
        if (entry == null) {
            status = "请先选择版本";
            return;
        }
        facade.content.completeDependencies(entry.id);
        status = "正在补全模组依赖";
    }

    void startMicrosoft() {
        facade.startMicrosoftLogin();
        status = "已开始微软登录，等待浏览器授权";
    }

    void authlib(String server, String username, String password) {
        try {
            Account account = facade.loginAuthlib(server, username, password);
            status = "外置登录成功：" + account.name;
        } catch (Exception e) {
            status = "外置登录失败：" + shortMessage(e);
        }
    }

    void downloadJava(int major) {
        facade.downloadJava(major);
        status = "正在下载 Java " + major;
    }

    java.util.Map<String, Object> diagnose(String id) {
        return facade.diagnose(id);
    }

    java.util.Map<String, Object> exportDiagnostics(String id) {
        try {
            return facade.exportDiagnostics(id);
        } catch (Exception e) {
            java.util.Map<String, Object> out = new java.util.LinkedHashMap<String, Object>();
            out.put("ok", Boolean.FALSE);
            out.put("message", e.getMessage() == null ? e.toString() : e.getMessage());
            return out;
        }
    }

    String microsoftHint() {
        java.util.Map<String, Object> ms = facade.microsoftStatus();
        if (Boolean.TRUE.equals(ms.get("running"))) {
            return "微软登录：浏览器打开 " + ms.get("uri") + "，代码 " + ms.get("code");
        }
        Object error = ms.get("error");
        return error == null || String.valueOf(error).isEmpty() ? "" : "微软登录失败：" + error;
    }

    String taskSummary() {
        Task t = facade.task;
        if (t.isRunning()) {
            if (t.total() > 0) {
                return t.title() + " " + (t.done() * 100 / Math.max(1, t.total())) + "%";
            }
            return t.title() + " · " + t.status();
        }
        if (!t.error().isEmpty()) {
            return "任务失败：" + t.error();
        }
        if (!t.result().isEmpty()) {
            return t.result();
        }
        return status;
    }

    private String versionMeta(String id) {
        String[] meta = Paths.readVersionMeta(gameDir, id);
        return meta == null ? "" : meta[1];
    }

    synchronized Entry selected(String id) {
        for (Entry e : instances) {
            if (e.id.equals(id)) {
                return e;
            }
        }
        return instances.isEmpty() ? null : instances.get(0);
    }

    File instanceDir(Entry entry) {
        if (entry == null) {
            return gameDir;
        }
        return Isolation.resolve(gameDir, entry.id, config.getInstanceDir(entry.id),
                config.getIsolation());
    }

    int countMods(File dir, boolean create) {
        return Mods.listFast(Mods.modsDir(dir, create)).size();
    }

    List<Mods.ModFile> mods(Entry entry) {
        if (entry == null) {
            return new ArrayList<Mods.ModFile>();
        }
        return Mods.listFast(Mods.modsDir(instanceDir(entry), false));
    }

    boolean toggleMod(Entry entry, Mods.ModFile mod) {
        if (entry == null || mod == null) {
            return false;
        }
        return Mods.setEnabled(mod, !mod.enabled);
    }

    /** 内容面板里各类文件的计数。 */
    Map<String, Integer> counts(Entry entry) {
        Map<String, Integer> out = new LinkedHashMap<String, Integer>();
        File dir = instanceDir(entry);
        out.put("mod", Integer.valueOf(countMods(dir, false)));
        out.put("resourcepack", Integer.valueOf(countFiles(new File(dir, "resourcepacks"), ".zip")));
        out.put("shader", Integer.valueOf(countFiles(new File(dir, "shaderpacks"), ".zip")));
        out.put("world", Integer.valueOf(countDirs(new File(dir, "saves"))));
        out.put("screenshot", Integer.valueOf(countFiles(new File(dir, "screenshots"), ".png")));
        return out;
    }

    private static int countFiles(File dir, String suffix) {
        File[] files = dir.listFiles();
        if (files == null) {
            return 0;
        }
        int count = 0;
        for (File file : files) {
            if (file.isFile() && file.getName().toLowerCase(java.util.Locale.ROOT).endsWith(suffix)) {
                count++;
            }
        }
        return count;
    }

    private static int countDirs(File dir) {
        File[] files = dir.listFiles();
        if (files == null) {
            return 0;
        }
        int count = 0;
        for (File file : files) {
            if (file.isDirectory()) {
                count++;
            }
        }
        return count;
    }

    // ------------------------------------------------------------------ 账号

    Account account() {
        Account selected = accounts.selected();
        if (selected != null) {
            return selected;
        }
        return Account.offline(config.getUsername());
    }

    synchronized void addOffline(String name) {
        String trimmed = name == null ? "" : name.trim();
        if (trimmed.isEmpty()) {
            return;
        }
        accounts.add(Account.offline(trimmed));
        config.setUsername(trimmed);
        config.save();
        status = "已创建离线账号 " + trimmed;
    }

    synchronized void deleteAccount(Account account) {
        if (account == null) {
            return;
        }
        accounts.remove(account);
        status = "已删除账号 " + account.name;
    }

    synchronized void selectAccount(Account account) {
        accounts.select(account);
        if (account != null && account.type == Account.Type.OFFLINE) {
            config.setUsername(account.name);
            config.save();
        }
    }

    // ------------------------------------------------------------------ 设置

    int totalMemoryMb() {
        try {
            Object bean = Class.forName("java.lang.management.ManagementFactory")
                    .getMethod("getOperatingSystemMXBean").invoke(null);
            long total = ((Number) Class.forName("com.sun.management.OperatingSystemMXBean")
                    .getMethod("getTotalMemorySize").invoke(bean)).longValue();
            return (int) Math.max(512L, total / (1024L * 1024L));
        } catch (Throwable ignored) {
            return (int) Math.max(512L, Runtime.getRuntime().maxMemory() / (1024L * 1024L));
        }
    }

    void setMemory(int mb) {
        config.setMemoryMb(mb);
        config.save();
    }

    void setJava(String path) {
        config.setJavaPath(path == null ? "" : path.trim());
        config.save();
    }

    void setGameDir(String path) {
        String trimmed = path == null ? "" : path.trim();
        if (trimmed.isEmpty()) {
            return;
        }
        gameDir = new File(trimmed);
        config.setGameDir(trimmed);
        config.save();
        reload();
    }

    void setIsolation(String mode) {
        config.setIsolation(mode);
        config.save();
        reload();
    }

    void setSource(String id) {
        config.setDownloadSource(id);
        config.save();
    }

    void setUsername(String name) {
        config.setUsername(name);
        config.save();
    }

    // ------------------------------------------------------------------ 启动

    boolean launching() {
        return facade.task.isRunning() || facade.launchBusy();
    }

    String runningId() {
        return runningId;
    }

    boolean running() {
        return facade.running();
    }

    String status() {
        return taskSummary();
    }

    long progressDone() {
        return facade.task.isRunning() ? facade.task.done() : progressDone;
    }

    long progressTotal() {
        return facade.task.isRunning() ? facade.task.total() : progressTotal;
    }

    void setStatus(String text) {
        status = text;
    }

    /** 通过 core 门面启动游戏（与网页界面共用同一套校验/兼容性检查）。 */
    void launch(final Entry entry) {
        if (entry == null || entry.incomplete) {
            status = entry == null ? "没有选中版本" : "这个版本没有装完，按 p 自动修复";
            return;
        }
        if (facade.running()) {
            status = "游戏已经在运行";
            return;
        }
        facade.launch(entry.id, false);
        runningId = entry.id;
        status = "正在启动 " + entry.id + " …";
    }

    void stop() {
        facade.stop();
        status = "正在结束游戏 …";
    }

    static String shortMessage(Throwable t) {
        String message = t.getMessage();
        if (message == null || message.trim().isEmpty()) {
            message = t.getClass().getSimpleName();
        }
        return message.length() > 120 ? message.substring(0, 119) + "…" : message;
    }

    // -------------------------------------------------------- 内容浏览（面板）

    /** 在线搜索内容。返回项目列表（字段见 FacadeContent.projectJson）。 */
    List<Map<String, Object>> searchContent(String type, String query, String source) {
        return searchContent(type, query, source, 0, 0, 30);
    }

    /**
     * 带排序与分页的搜索。
     *
     * @param sortIndex 0 相关度 1 下载量 2 收藏数 3 最新发布 4 最近更新
     * @param offset    从第几条开始（「加载更多」用）
     * @param limit     一页多少条
     */
    List<Map<String, Object>> searchContent(String type, String query, String source,
                                            int sortIndex, int offset, int limit) {
        java.util.Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("type", Browse.facadeType(type));
        body.put("query", query);
        body.put("source", source);
        body.put("id", facade.selectedId());
        body.put("sort", Browse.sortId(sortIndex));
        body.put("offset", Integer.valueOf(Math.max(0, offset)));
        body.put("limit", Integer.valueOf(Math.max(1, Math.min(50, limit))));
        status = "正在搜索 " + query + "（" + Browse.sortLabel(sortIndex) + "）";
        return asMapList(facade.content.search(body));
    }

    /** 某个项目下匹配当前实例（游戏版本 + 加载器）的文件列表。 */
    List<Map<String, Object>> contentFiles(String type, String source,
                                           Map<String, Object> project) {
        Entry entry = selected(facade.selectedId());
        java.util.Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("source", source);
        body.put("projectId", String.valueOf(project.get("id")));
        body.put("cfId", project.get("cfId"));
        body.put("loader", entry == null ? "" : entry.loader);
        body.put("mc", entry == null ? "" : entry.mcVersion);
        body.put("instance", entry == null ? "" : entry.id);
        return asMapList(facade.content.versions(body));
    }

    /** 从项目 + 文件安装内容（模组/资源包/光影）。 */
    void installContent(String type, String source, Map<String, Object> project,
                        Map<String, Object> file) {
        java.util.Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("id", facade.selectedId());
        body.put("source", source);
        body.put("type", Browse.facadeType(type));
        body.put("projectId", String.valueOf(project.get("id")));
        body.put("versionId", String.valueOf(file.get("id")));
        body.put("cfId", project.get("cfId"));
        body.put("cfModId", file.get("cfId"));
        body.put("cfFileId", file.get("cfFileId"));
        body.put("title", String.valueOf(project.get("title")));
        facade.content.installContent(body);
        status = "正在安装 " + project.get("title");
    }

    /** 在线安装整合包（Modrinth / CurseForge）。 */
    void installModpackOnline(String source, String projectId, String versionId,
                              long cfFileId, long cfModId, String title) {
        java.util.Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("source", source);
        body.put("projectId", projectId == null ? "" : projectId);
        body.put("versionId", versionId == null ? "" : versionId);
        body.put("cfFileId", Long.valueOf(cfFileId));
        body.put("cfModId", Long.valueOf(cfModId));
        body.put("title", title == null || title.isEmpty() ? projectId : title);
        facade.content.installModpack(body);
        status = "正在安装整合包 " + body.get("title");
    }

    /** 远程可安装的 Minecraft 版本。 */
    List<Map<String, Object>> remoteVersionList(boolean snapshots) {
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        for (Object o : facade.install.remoteVersions(snapshots)) {
            if (o instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> m = (Map<String, Object>) o;
                out.add(m);
            }
        }
        return out;
    }

    /** 某个加载器在指定 MC 版本下的可用版本。 */
    List<Map<String, Object>> loaderVersionList(String loader, String mc) {
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        for (Object o : facade.install.loaderVersions(loader, mc)) {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            if (o instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> raw = (Map<String, Object>) o;
                m.putAll(raw);
                Object version = raw.get("version") == null ? raw.get("id") : raw.get("version");
                m.put("id", version);
                m.put("label", raw.get("label") == null ? version : raw.get("label"));
            } else {
                m.put("id", o);
                m.put("label", o);
            }
            out.add(m);
        }
        return out;
    }

    private static List<Map<String, Object>> asMapList(List<Object> raw) {
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        if (raw == null) {
            return out;
        }
        for (Object o : raw) {
            if (o instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> m = (Map<String, Object>) o;
                out.add(m);
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ 杂项

    void openInstanceDir(Entry entry) {
        Platform.openPath(instanceDir(entry));
    }

    void openGameDir() {
        Platform.openPath(gameDir);
    }

    String logTail(int maxLines) {
        File file = MinecraftLauncher.gameLogFile();
        String text = MinecraftLauncher.readTail(file, 64 * 1024);
        if (text == null || text.isEmpty()) {
            return "（还没有游戏日志）";
        }
        String[] lines = text.split("\r?\n");
        int start = Math.max(0, lines.length - maxLines);
        StringBuilder out = new StringBuilder();
        for (int i = start; i < lines.length; i++) {
            if (out.length() > 0) {
                out.append('\n');
            }
            out.append(lines[i]);
        }
        return out.toString();
    }

    /** 扫描常见启动器目录（RTML 的「导入实例」入口；这里只做提示，不搬文件）。 */
    List<InstanceScanner.Found> scanForeignInstances(long budgetMs) {
        return InstanceScanner.scan(budgetMs, null);
    }

    static String readText(File file) {
        return Text.readOrNull(file);
    }
}
