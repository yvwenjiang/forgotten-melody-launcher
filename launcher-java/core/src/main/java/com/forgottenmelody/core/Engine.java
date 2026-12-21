/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.core;

import com.forgottenmelody.auth.Account;
import com.forgottenmelody.auth.AccountStore;
import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.download.HttpUtil;
import com.forgottenmelody.mc.CurseForge;
import com.forgottenmelody.mc.DownloadSources;
import com.forgottenmelody.mc.FileOps;
import com.forgottenmelody.mc.InstallRecord;
import com.forgottenmelody.mc.InstanceLayout;
import com.forgottenmelody.mc.InstanceScanner;
import com.forgottenmelody.mc.InstanceSnapshot;
import com.forgottenmelody.mc.Isolation;
import com.forgottenmelody.mc.MinecraftLauncher;
import com.forgottenmelody.mc.Modpack;
import com.forgottenmelody.mc.ModpackTransfer;
import com.forgottenmelody.mc.Modrinth;
import com.forgottenmelody.mc.Mods;
import com.forgottenmelody.mc.Paths;
import com.forgottenmelody.mc.VersionIntegrity;
import com.forgottenmelody.util.Json;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 核心引擎：把现有 {@code mc/} 能力适配成 JSON-RPC 方法（白皮书 3.3 的 CoreEngineAdapter）。
 *
 * <p><b>零侵入</b>：这里只调用现有类的 public 方法，不改它们一行代码；
 * 现有 UI 仍然直接调用 {@code mc/}，插件与第三方客户端走这套适配层。
 *
 * <p>所有方法都是「拿 Map 进、还 Map 出」，参数与返回值都天然是 JSON，
 * 这样 Python / Node 客户端不需要任何序列化约定。
 */
public final class Engine {

    private final ConfigStore config;
    private final AccountStore accounts;
    /** 正在运行的游戏进程（launch.status 用）。 */
    private volatile MinecraftLauncher.LaunchHandle running;
    private volatile String runningVersion;
    /** 事件订阅者（本地服务连接 / 插件进程）。 */
    private final List<Dispatcher> listeners =
            java.util.Collections.synchronizedList(new ArrayList<Dispatcher>());
    /** 同一实例的安装 / 启动串行化。 */
    private final Set<String> locks =
            java.util.Collections.synchronizedSet(new java.util.HashSet<String>());

    public Engine(ConfigStore config) {
        this.config = config;
        this.accounts = new AccountStore();
    }

    public ConfigStore config() {
        return config;
    }

    // ---------------------------------------------------------------- 事件

    public void addListener(Dispatcher dispatcher) {
        if (dispatcher != null && !listeners.contains(dispatcher)) {
            listeners.add(dispatcher);
        }
    }

    public void removeListener(Dispatcher dispatcher) {
        listeners.remove(dispatcher);
    }

    /** 广播事件给所有订阅了该类型的会话。 */
    public void emit(String type, Object data) {
        String frame = Dispatcher.notification(type, data == null ? new LinkedHashMap<String, Object>() : data);
        List<Dispatcher> snapshot;
        synchronized (listeners) {
            snapshot = new ArrayList<Dispatcher>(listeners);
        }
        for (Dispatcher dispatcher : snapshot) {
            java.util.Set<String> subscriptions = dispatcher.subscriptions();
            if (subscriptions.contains(type) || subscriptions.contains("*")) {
                pushTo(dispatcher, frame);
            }
        }
    }

    /** 由具体传输层覆盖：把一帧推给会话。 */
    public interface Pusher {
        void push(Dispatcher dispatcher, String frame);
    }

    /** 多个传输层（本地服务 / 每个插件进程）各自注册一个推送器。 */
    private final List<Pusher> pushers =
            java.util.Collections.synchronizedList(new ArrayList<Pusher>());

    /** 当前注册的会话数（诊断用：插件/服务是否真的挂上来了）。 */
    public int listenerCount() {
        synchronized (listeners) {
            return listeners.size();
        }
    }

    /** 当前会话的订阅类型（诊断用）。 */
    public java.util.List<String> listenerSubscriptions() {
        java.util.List<String> out = new ArrayList<String>();
        List<Dispatcher> snapshot;
        synchronized (listeners) {
            snapshot = new ArrayList<Dispatcher>(listeners);
        }
        for (Dispatcher dispatcher : snapshot) {
            out.add(dispatcher.subscriptions().toString());
        }
        return out;
    }

    public void addPusher(Pusher pusher) {
        if (pusher != null && !pushers.contains(pusher)) {
            pushers.add(pusher);
        }
    }

    public void removePusher(Pusher pusher) {
        pushers.remove(pusher);
    }

    private void pushTo(Dispatcher dispatcher, String frame) {
        pushFrom(dispatcher, frame);
    }

    /**
     * 把一帧交给推送器，并<b>告诉它这一帧属于哪个会话</b>。
     *
     * <p>推送器可能有多个（本地服务的每个连接、每个插件进程各一个），
     * 不传会话就只能「谁都收到」或「谁都收不到」。
     */
    public void pushFrom(Dispatcher dispatcher, String frame) {
        List<Pusher> snapshot;
        synchronized (pushers) {
            snapshot = new ArrayList<Pusher>(pushers);
        }
        for (Pusher pusher : snapshot) {
            try {
                pusher.push(dispatcher, frame);
            } catch (Exception ignored) {
                // 某个连接断了不影响其它订阅者
            }
        }
    }

    // ---------------------------------------------------------------- 方法注册

    /** 把所有方法注册到一个会话上（能力白名单由 {@link Dispatcher} 把关）。 */
    public void registerOn(final Dispatcher dispatcher) {
        registerOn(dispatcher, new PluginStore("_service"));
    }

    public void registerOn(final Dispatcher dispatcher, final PluginStore store) {
        dispatcher.register("core.ping", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) {
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("pong", true);
                out.put("time", System.currentTimeMillis());
                out.put("version", MinecraftLauncher.LAUNCHER_VERSION);
                out.put("uiVersion", MinecraftLauncher.LAUNCHER_UI_VERSION);
                out.put("java", System.getProperty("java.version"));
                out.put("os", System.getProperty("os.name"));
                return out;
            }
        });
        dispatcher.register("core.info", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) {
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("version", MinecraftLauncher.LAUNCHER_VERSION);
                out.put("channel", MinecraftLauncher.LAUNCHER_CHANNEL);
                out.put("gameDir", config.getGameDir());
                out.put("versionId", config.getVersion());
                out.put("isolation", config.getIsolation());
                out.put("accounts", accounts.all().size());
                out.put("running", running != null && running.isRunning());
                out.put("cacheDir", Paths.cache().getAbsolutePath());
                out.put("pluginsDir", pluginDir().getAbsolutePath());
                return out;
            }
        });

        // ---- instance.* ----
        dispatcher.register("instance.scan", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) throws Exception {
                long budget = (long) Json.num(params.get("budgetMs"), 8000);
                List<InstanceScanner.Found> found =
                        InstanceScanner.scan(budget, null);
                List<Object> items = new ArrayList<Object>();
                for (InstanceScanner.Found f : found) {
                    Map<String, Object> item = new LinkedHashMap<String, Object>();
                    item.put("dir", f.dir.getAbsolutePath());
                    item.put("name", f.name);
                    item.put("source", f.source);
                    item.put("mcVersion", f.mcVersion);
                    item.put("loader", f.loader);
                    item.put("loaderVersion", f.loaderVersion);
                    item.put("mods", f.mods);
                    item.put("files", f.files);
                    item.put("incomplete", f.incomplete);
                    item.put("label", f.label());
                    items.add(item);
                }
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("items", items);
                out.put("count", items.size());
                return out;
            }
        });
        dispatcher.register("instance.layout", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) throws Exception {
                File gameDir = new File(Json.str(params.get("gameDir"), config.getGameDir()));
                String versionId = Json.str(params.get("versionId"), config.getVersion());
                String mode = Json.str(params.get("isolation"), config.getIsolation());
                String instancePath = Json.str(params.get("instancePath"), "");
                List<InstanceLayout.Problem> problems =
                        InstanceLayout.analyze(gameDir, versionId, mode, instancePath);
                List<Object> items = new ArrayList<Object>();
                for (InstanceLayout.Problem p : problems) {
                    Map<String, Object> item = new LinkedHashMap<String, Object>();
                    item.put("title", p.title);
                    item.put("detail", p.detail);
                    item.put("from", p.from == null ? "" : p.from.getAbsolutePath());
                    item.put("to", p.to == null ? "" : p.to.getAbsolutePath());
                    items.add(item);
                }
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("activeDir", InstanceLayout.activeDir(gameDir, versionId, mode, instancePath)
                        .getAbsolutePath());
                out.put("problems", items);
                out.put("count", items.size());
                return out;
            }
        });
        dispatcher.register("instance.get", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) throws Exception {
                String versionId = Json.str(params.get("versionId"), config.getVersion());
                File gameDir = new File(config.getGameDir());
                File active = InstanceLayout.activeDir(gameDir, versionId, config.getIsolation(), "");
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("versionId", versionId);
                out.put("gameDir", gameDir.getAbsolutePath());
                out.put("instanceDir", active.getAbsolutePath());
                out.put("exists", active.isDirectory());
                File[] mods = new File(active, "mods").listFiles();
                out.put("mods", mods == null ? 0 : mods.length);
                InstallRecord record = InstallRecord.read(gameDir, versionId);
                out.put("recorded", record != null);
                out.put("damaged", record == null ? -1 : record.damaged(active).size());
                return out;
            }
        });

        // ---- snapshot.* ----
        dispatcher.register("snapshot.list", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) {
                String versionId = Json.str(params.get("versionId"), config.getVersion());
                List<Object> items = new ArrayList<Object>();
                for (InstanceSnapshot.Info info : InstanceSnapshot.list(versionId)) {
                    items.add(info.toMap());
                }
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("versionId", versionId);
                out.put("items", items);
                out.put("count", items.size());
                return out;
            }
        });
        dispatcher.register("snapshot.create", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) throws Exception {
                String versionId = Json.str(params.get("versionId"), config.getVersion());
                String label = Json.str(params.get("label"), "手动快照");
                boolean includeSaves = Json.bool(params.get("includeSaves"), false);
                if (label.length() > 120) label = label.substring(0, 120);
                ensureNotRunning();
                lock(versionId);
                try {
                    InstanceSnapshot.Info info = InstanceSnapshot.create(
                            instanceDir(versionId), versionId, label, includeSaves);
                    emit("snapshot.created", map("versionId", versionId, "snapshotId", info.id));
                    Map<String, Object> out = info.toMap();
                    out.put("ok", Boolean.TRUE);
                    out.put("versionId", versionId);
                    return out;
                } finally {
                    unlock(versionId);
                }
            }
        });
        dispatcher.register("snapshot.restore", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) throws Exception {
                String versionId = Json.str(params.get("versionId"), config.getVersion());
                String snapshotId = Json.str(params.get("snapshotId"), "");
                if (snapshotId.trim().isEmpty()) {
                    throw new Dispatcher.CapabilityException(Dispatcher.FAILED, "请指定 snapshotId");
                }
                ensureNotRunning();
                lock(versionId);
                try {
                    InstanceSnapshot.RestoreResult result = InstanceSnapshot.restore(
                            instanceDir(versionId), versionId, snapshotId.trim());
                    emit("snapshot.restored", map("versionId", versionId, "snapshotId", snapshotId));
                    Map<String, Object> out = result.toMap();
                    out.put("ok", Boolean.TRUE);
                    out.put("versionId", versionId);
                    return out;
                } finally {
                    unlock(versionId);
                }
            }
        });
        dispatcher.register("snapshot.delete", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) throws Exception {
                String versionId = Json.str(params.get("versionId"), config.getVersion());
                String snapshotId = Json.str(params.get("snapshotId"), "");
                ensureNotRunning();
                lock(versionId);
                try {
                    boolean removed = InstanceSnapshot.delete(versionId, snapshotId.trim());
                    Map<String, Object> out = new LinkedHashMap<String, Object>();
                    out.put("ok", Boolean.valueOf(removed));
                    out.put("removed", Boolean.valueOf(removed));
                    out.put("versionId", versionId);
                    return out;
                } finally {
                    unlock(versionId);
                }
            }
        });

        // ---- version.* ----
        dispatcher.register("version.list", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) {
                File gameDir = new File(config.getGameDir());
                List<Object> items = new ArrayList<Object>();
                for (String id : Paths.versionIds(gameDir)) {
                    Map<String, Object> item = new LinkedHashMap<String, Object>();
                    item.put("id", id);
                    File dir = new File(new File(gameDir, "versions"), id);
                    item.put("hasJson", new File(dir, id + ".json").isFile());
                    item.put("hasJar", new File(dir, id + ".jar").isFile());
                    String[] meta = Paths.readVersionMeta(gameDir, id);
                    if (meta != null) {
                        item.put("kind", meta[0]);
                        item.put("mcVersion", meta[1]);
                    }
                    items.add(item);
                }
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("items", items);
                out.put("count", items.size());
                return out;
            }
        });
        dispatcher.register("version.verify", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) throws Exception {
                String versionId = Json.str(params.get("versionId"), config.getVersion());
                boolean deep = Json.bool(params.get("deep"), false);
                VersionIntegrity.Report report = VersionIntegrity.check(
                        new File(config.getGameDir()), versionId, deep, null);
                List<Object> items = new ArrayList<Object>();
                for (VersionIntegrity.Problem p : report.problems) {
                    Map<String, Object> item = new LinkedHashMap<String, Object>();
                    item.put("kind", p.kind);
                    item.put("file", p.file == null ? "" : p.file.getAbsolutePath());
                    item.put("detail", p.detail);
                    item.put("repairable", p.repairable);
                    items.add(item);
                }
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("versionId", versionId);
                out.put("ok", report.isHealthy());
                out.put("checked", report.checked);
                out.put("problems", items);
                out.put("repairable", report.repairable.size());
                out.put("deep", deep);
                return out;
            }
        });

        // ---- launch.* ----
        dispatcher.register("launch.plan", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) {
                String versionId = Json.str(params.get("versionId"), config.getVersion());
                int memory = (int) Json.num(params.get("memoryMB"), config.getMemoryMb());
                MinecraftLauncher.Config cfg = plan(versionId, memory);
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("versionId", cfg.versionId);
                out.put("gameDir", cfg.gameDir.getAbsolutePath());
                out.put("instanceDir", cfg.instanceDir == null ? cfg.gameDir.getAbsolutePath()
                        : cfg.instanceDir.getAbsolutePath());
                out.put("javaPath", cfg.javaPath);
                out.put("memoryMB", cfg.memoryMB);
                out.put("segments", cfg.segments);
                out.put("username", cfg.auth == null ? "" : cfg.auth.playerName);
                out.put("uuid", cfg.auth == null ? "" : cfg.auth.uuid);
                return out;
            }
        });
        dispatcher.register("launch.status", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) {
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                MinecraftLauncher.LaunchHandle handle = running;
                out.put("running", handle != null && handle.isRunning());
                out.put("versionId", runningVersion == null ? "" : runningVersion);
                if (handle != null && !handle.isRunning()) {
                    out.put("exitCode", handle.exitCode());
                }
                return out;
            }
        });
        dispatcher.register("launch.stop", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) {
                MinecraftLauncher.LaunchHandle handle = running;
                boolean stopped = false;
                if (handle != null && handle.isRunning()) {
                    handle.stop();
                    stopped = true;
                }
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("stopped", stopped);
                return out;
            }
        });

        // ---- diagnose.* ----
        dispatcher.register("diagnose.analyzeLog", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) throws Exception {
                String versionId = Json.str(params.get("versionId"), config.getVersion());
                String text = Json.str(params.get("log"), "");
                int maxBytes = (int) Json.num(params.get("maxBytes"), 200000);
                if (text.trim().isEmpty()) {
                    MinecraftLauncher.Config cfg = plan(versionId, config.getMemoryMb());
                    text = MinecraftLauncher.recentGameLog(cfg, maxBytes);
                }
                List<com.forgottenmelody.mc.LogAnalyzer.Finding> findings =
                        com.forgottenmelody.mc.LogAnalyzer.analyze(text);
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("versionId", versionId);
                out.put("ok", findings.isEmpty());
                out.put("chars", text.length());
                List<Object> items = new ArrayList<Object>();
                for (com.forgottenmelody.mc.LogAnalyzer.Finding finding : findings) {
                    Map<String, Object> item = new LinkedHashMap<String, Object>();
                    item.put("id", finding.id);
                    item.put("title", finding.title);
                    item.put("detail", finding.detail);
                    item.put("suggestion", finding.suggestion);
                    items.add(item);
                }
                out.put("findings", items);
                out.put("rootCause", com.forgottenmelody.mc.LogAnalyzer.rootCauseLine(text));
                out.put("report", com.forgottenmelody.mc.LogAnalyzer.report(findings, out.get("rootCause").toString()));
                return out;
            }
        });
        dispatcher.register("diagnose.digest", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) throws Exception {
                String versionId = Json.str(params.get("versionId"), config.getVersion());
                String text = Json.str(params.get("log"), "");
                if (text.trim().isEmpty()) {
                    text = MinecraftLauncher.recentGameLog(plan(versionId, config.getMemoryMb()), 200000);
                }
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                String digest = com.forgottenmelody.mc.LogAnalyzer.digest(text);
                out.put("digest", digest);
                out.put("chars", digest.length());
                out.put("ruleHits", com.forgottenmelody.mc.LogAnalyzer.hitIds(
                        com.forgottenmelody.mc.LogAnalyzer.analyze(text)));
                out.put("rootCause", com.forgottenmelody.mc.LogAnalyzer.rootCauseLine(text));
                return out;
            }
        });

        dispatcher.register("diagnose.export", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) throws Exception {
                String versionId = Json.str(params.get("versionId"), config.getVersion());
                MinecraftLauncher.Config cfg = plan(versionId, config.getMemoryMb());
                com.forgottenmelody.mc.DiagnosticArchive.Result result =
                        com.forgottenmelody.mc.DiagnosticArchive.export(
                                cfg.gameDir, cfg.instanceDir, versionId, Integer.MIN_VALUE);
                Map<String, Object> out = result.toMap();
                out.put("ok", Boolean.TRUE);
                out.put("versionId", versionId == null ? "" : versionId);
                return out;
            }
        });

        // ---- content.* ----
        dispatcher.register("content.searchMods", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) throws Exception {
                return search(Json.str(params.get("projectType"), "mod"), params);
            }
        });
        dispatcher.register("content.searchModpacks", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) throws Exception {
                return search("modpack", params);
            }
        });
        dispatcher.register("content.search", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) throws Exception {
                return search(Json.str(params.get("projectType"), "mod"), params);
            }
        });
        dispatcher.register("content.installMod", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) throws Exception {
                final String versionId = Json.str(params.get("versionId"), config.getVersion());
                final String source = Json.str(params.get("source"), "modrinth");
                final long projectId = (long) Json.num(params.get("projectId"), 0);
                final long cfFileId = (long) Json.num(params.get("fileId"), 0);
                lock(versionId);
                try {
                    File modsDir = modsDir(versionId);
                    File jar;
                    String label;
                    if ("curseforge".equalsIgnoreCase(source)) {
                        if (projectId <= 0 || cfFileId <= 0) {
                            throw new Dispatcher.CapabilityException(Dispatcher.NOT_FOUND,
                                    "CurseForge 需要 projectId 与 fileId");
                        }
                        CurseForge.FileRef ref = CurseForge.resolve("", projectId, cfFileId);
                        jar = CurseForge.download("", projectId, cfFileId, ref.fileName, ref.size,
                                modsDir, null, null);
                        label = ref.fileName;
                    } else {
                        String projectSlug = Json.str(params.get("projectId"), "");
                        String fileVersion = Json.str(params.get("fileId"), "");
                        List<Modrinth.Version> versions = Modrinth.versions(projectSlug, null, null);
                        Modrinth.Version target = null;
                        for (Modrinth.Version v : versions) {
                            if (fileVersion.isEmpty() || fileVersion.equals(v.id)) {
                                target = v;
                                break;
                            }
                        }
                        if (target == null) {
                            throw new Dispatcher.CapabilityException(Dispatcher.NOT_FOUND,
                                    "找不到该版本：" + fileVersion);
                        }
                        jar = downloadModrinth(target, modsDir);
                        label = target.fileName;
                    }
                    emit("install.completed", map("versionId", versionId, "file", label));
                    Map<String, Object> out = new LinkedHashMap<String, Object>();
                    out.put("file", jar.getAbsolutePath());
                    out.put("size", jar.length());
                    out.put("versionId", versionId);
                    return out;
                } finally {
                    unlock(versionId);
                }
            }
        });
        dispatcher.register("content.installModpack", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) throws Exception {
                String path = Json.str(params.get("path"), "");
                File pack = new File(path);
                if (!pack.isFile()) {
                    throw new Dispatcher.CapabilityException(Dispatcher.NOT_FOUND, "整合包不存在：" + path);
                }
                final String versionId = Json.str(params.get("versionId"), config.getVersion());
                lock(versionId);
                try {
                    Modpack.Result result = Modpack.install(pack, new File(config.getGameDir()),
                            config.getJavaPath(), config.getSegmentCount(),
                            DownloadSources.OFFICIAL, config.getCurseForgeKey(), versionId,
                            new Modpack.Listener() {
                                public void onLog(String line) {
                                    emit("install.progress", map("versionId", versionId, "log", line));
                                }

                                public void onStatus(String status) {
                                    emit("install.progress", map("versionId", versionId, "status", status));
                                }

                                public void onProgress(long done, long total) {
                                    emit("install.progress", map("versionId", versionId,
                                            "done", done, "total", total));
                                }
                            }, null);
                    Map<String, Object> out = new LinkedHashMap<String, Object>();
                    out.put("packId", result.packId);
                    out.put("packName", result.packName);
                    out.put("instanceDir", result.instanceDir.getAbsolutePath());
                    out.put("files", result.files);
                    out.put("bytes", result.bytes);
                    emit("install.completed", map("versionId", result.packId,
                            "instanceDir", result.instanceDir.getAbsolutePath()));
                    return out;
                } finally {
                    unlock(versionId);
                }
            }
        });

        dispatcher.register("content.mods", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) {
                String versionId = Json.str(params.get("versionId"), config.getVersion());
                List<Object> items = new ArrayList<Object>();
                for (Mods.ModFile mod : Mods.listFast(Mods.modsDir(instanceDir(versionId), false))) {
                    Map<String, Object> item = new LinkedHashMap<String, Object>();
                    item.put("file", mod.fileName());
                    item.put("name", mod.name == null || mod.name.isEmpty()
                            ? mod.fileName() : mod.name);
                    item.put("version", mod.version == null ? "" : mod.version);
                    item.put("loader", mod.loader == null ? "" : mod.loader);
                    item.put("enabled", Boolean.valueOf(mod.enabled));
                    item.put("size", Long.valueOf(mod.size));
                    items.add(item);
                }
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("versionId", versionId);
                out.put("items", items);
                out.put("count", items.size());
                return out;
            }
        });
        dispatcher.register("content.files", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) {
                String versionId = Json.str(params.get("versionId"), config.getVersion());
                String kind = normalizeContentKind(Json.str(params.get("kind"), "mod"));
                File base = instanceDir(versionId);
                String folder = "resourcepack".equals(kind) ? "resourcepacks"
                        : "shader".equals(kind) ? "shaderpacks"
                        : "world".equals(kind) ? "saves"
                        : "screenshot".equals(kind) ? "screenshots" : "mods";
                List<Object> items = new ArrayList<Object>();
                File[] files = new File(base, folder).listFiles();
                if (files != null) {
                    for (File file : files) {
                        if (file == null || !file.exists()) continue;
                        String lower = file.getName().toLowerCase(java.util.Locale.ROOT);
                        if (lower.endsWith(".part") || lower.endsWith(".tmp")) continue;
                        if (!("world".equals(kind) ? file.isDirectory() : file.isFile())) continue;
                        Map<String, Object> item = new LinkedHashMap<String, Object>();
                        item.put("name", file.getName());
                        item.put("size", Long.valueOf(file.isDirectory()
                                ? directorySize(file) : file.length()));
                        item.put("enabled", Boolean.valueOf(!lower.endsWith(Mods.DISABLED_SUFFIX)));
                        items.add(item);
                    }
                }
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("versionId", versionId);
                out.put("kind", kind);
                out.put("items", items);
                out.put("count", items.size());
                return out;
            }
        });
        dispatcher.register("content.counts", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) {
                String versionId = Json.str(params.get("versionId"), config.getVersion());
                File base = instanceDir(versionId);
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("versionId", versionId);
                out.put("mod", Integer.valueOf(countFiles(new File(base, "mods"), false)));
                out.put("resourcepack", Integer.valueOf(countFiles(new File(base, "resourcepacks"), false)));
                out.put("shader", Integer.valueOf(countFiles(new File(base, "shaderpacks"), false)));
                out.put("world", Integer.valueOf(countFiles(new File(base, "saves"), true)));
                out.put("screenshot", Integer.valueOf(countFiles(new File(base, "screenshots"), false)));
                return out;
            }
        });
        dispatcher.register("content.toggle", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) throws Exception {
                String versionId = Json.str(params.get("versionId"), config.getVersion());
                String file = Json.str(params.get("file"), "");
                ensureNotRunning();
                lock(versionId);
                try {
                    boolean ok = false;
                    boolean enabled = false;
                    for (Mods.ModFile mod : Mods.listFast(Mods.modsDir(instanceDir(versionId), false))) {
                        if (mod.fileName().equals(file)) {
                            boolean next = !mod.enabled;
                            ok = Mods.setEnabled(mod, next);
                            enabled = next;
                            break;
                        }
                    }
                    Map<String, Object> out = new LinkedHashMap<String, Object>();
                    out.put("ok", Boolean.valueOf(ok));
                    out.put("enabled", Boolean.valueOf(enabled));
                    out.put("versionId", versionId);
                    out.put("file", file);
                    return out;
                } finally {
                    unlock(versionId);
                }
            }
        });
        dispatcher.register("content.delete", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) throws Exception {
                String versionId = Json.str(params.get("versionId"), config.getVersion());
                String kind = normalizeContentKind(Json.str(params.get("kind"), "mod"));
                String name = Json.str(params.get("name"), "");
                if (name.isEmpty() || name.contains("/") || name.contains("\\")
                        || name.contains("..") || name.contains(":")) {
                    throw new Dispatcher.CapabilityException(Dispatcher.FAILED, "文件名无效");
                }
                ensureNotRunning();
                lock(versionId);
                try {
                    boolean ok;
                    if ("mod".equals(kind)) {
                        ok = false;
                        for (Mods.ModFile mod : Mods.listFast(Mods.modsDir(instanceDir(versionId), false))) {
                            if (mod.fileName().equals(name)) {
                                ok = Mods.delete(mod);
                                break;
                            }
                        }
                    } else if ("resourcepack".equals(kind) || "shader".equals(kind)) {
                        File dir = new File(instanceDir(versionId),
                                "resourcepack".equals(kind) ? "resourcepacks" : "shaderpacks");
                        File target = new File(dir, name);
                        ok = dir.isDirectory() && target.isFile() && target.delete();
                    } else if ("world".equals(kind)) {
                        com.forgottenmelody.mc.VersionArchive.removeWorld(
                                instanceDir(versionId), name);
                        ok = true;
                    } else {
                        ok = false;
                    }
                    Map<String, Object> out = new LinkedHashMap<String, Object>();
                    out.put("ok", Boolean.valueOf(ok));
                    out.put("removed", Boolean.valueOf(ok));
                    out.put("versionId", versionId);
                    out.put("kind", kind);
                    out.put("name", name);
                    return out;
                } finally {
                    unlock(versionId);
                }
            }
        });
        dispatcher.register("modpack.describe", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) throws Exception {
                String path = Json.str(params.get("path"), "");
                File pack = new File(path);
                if (!pack.isFile()) {
                    throw new Dispatcher.CapabilityException(Dispatcher.NOT_FOUND,
                            "整合包不存在：" + path);
                }
                Modpack.Result result = Modpack.describe(pack);
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("format", result.format == null ? "" : result.format.name());
                out.put("packId", result.packId == null ? "" : result.packId);
                out.put("packName", result.packName == null ? "" : result.packName);
                out.put("packVersion", result.packVersion == null ? "" : result.packVersion);
                out.put("mcVersion", result.mcVersion == null ? "" : result.mcVersion);
                out.put("loaderName", result.loaderName == null ? "" : result.loaderName);
                return out;
            }
        });
        dispatcher.register("modpack.export", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) throws Exception {
                final String versionId = Json.str(params.get("versionId"), config.getVersion());
                String path = Json.str(params.get("path"), "").trim();
                lock(versionId);
                try {
                    ModpackTransfer.ExportResult result = ModpackTransfer.export(
                            new File(config.getGameDir()), versionId, instanceDir(versionId),
                            path.isEmpty() ? null : new File(path));
                    Map<String, Object> out = result.toMap();
                    out.put("ok", Boolean.TRUE);
                    out.put("versionId", versionId);
                    return out;
                } finally {
                    unlock(versionId);
                }
            }
        });
        dispatcher.register("modpack.previewUpgrade", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) throws Exception {
                String versionId = Json.str(params.get("versionId"), config.getVersion());
                String path = Json.str(params.get("path"), "");
                File pack = new File(path);
                if (!pack.isFile()) {
                    throw new Dispatcher.CapabilityException(Dispatcher.NOT_FOUND,
                            "整合包不存在：" + path);
                }
                ModpackTransfer.Preview preview = ModpackTransfer.preview(
                        pack, new File(config.getGameDir()), versionId, instanceDir(versionId));
                Map<String, Object> out = preview.toMap();
                out.put("versionId", versionId);
                return out;
            }
        });
        dispatcher.register("modpack.upgrade", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) throws Exception {
                final String versionId = Json.str(params.get("versionId"), config.getVersion());
                String path = Json.str(params.get("path"), "");
                File pack = new File(path);
                if (!pack.isFile()) {
                    throw new Dispatcher.CapabilityException(Dispatcher.NOT_FOUND,
                            "整合包不存在：" + path);
                }
                ensureNotRunning();
                lock(versionId);
                try {
                    ModpackTransfer.UpgradeResult result = ModpackTransfer.applyUpgrade(
                            pack, new File(config.getGameDir()), versionId, instanceDir(versionId),
                            config.getSegmentCount(), DownloadSources.OFFICIAL,
                            config.getCurseForgeKey(), new Modpack.Listener() {
                                public void onLog(String line) {
                                    emit("modpack.progress", map("versionId", versionId,
                                            "log", line));
                                }

                                public void onStatus(String status) {
                                    emit("modpack.progress", map("versionId", versionId,
                                            "status", status));
                                }

                                public void onProgress(long done, long total) {
                                    emit("modpack.progress", map("versionId", versionId,
                                            "done", done, "total", total));
                                }
                            }, null);
                    emit("modpack.upgraded", map("versionId", versionId,
                            "snapshotId", result.snapshotId));
                    Map<String, Object> out = result.toMap();
                    out.put("versionId", versionId);
                    return out;
                } finally {
                    unlock(versionId);
                }
            }
        });

        // ---- auth.* ----
        dispatcher.register("auth.listAccounts", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) {
                List<Object> items = new ArrayList<Object>();
                for (Account account : accounts.all()) {
                    items.add(accountInfo(account));
                }
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("items", items);
                out.put("count", items.size());
                return out;
            }
        });
        dispatcher.register("auth.selected", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) {
                Account account = accounts.selected();
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("account", account == null ? null : accountInfo(account));
                return out;
            }
        });

        // ---- event.* ----
        dispatcher.register("event.subscribe", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) {
                Object raw = params.get("type");
                if (raw instanceof List) {
                    for (Object item : Json.list(raw)) {
                        dispatcher.subscribe(String.valueOf(item));
                    }
                } else if (raw == null) {
                    dispatcher.subscribe("*");
                } else {
                    dispatcher.subscribe(String.valueOf(raw));
                }
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("subscribed", new ArrayList<String>(dispatcher.subscriptions()));
                return out;
            }
        });
        dispatcher.register("event.unsubscribe", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) {
                Object raw = params.get("type");
                if (raw instanceof List) {
                    for (Object item : Json.list(raw)) {
                        dispatcher.unsubscribe(String.valueOf(item));
                    }
                } else if (raw != null) {
                    dispatcher.unsubscribe(String.valueOf(raw));
                }
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("subscribed", new ArrayList<String>(dispatcher.subscriptions()));
                return out;
            }
        });

        // ---- plugin.ui.* ----
        //
        // H5 插件自己起一个 127.0.0.1 的 HTTP 服务，然后用 plugin.ui.open 让宿主
        // 打开浏览器（或内嵌窗口）。只允许 http(s) 的本地地址，防止插件借刀打开任意站点。
        dispatcher.register("plugin.ui.open", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) throws Exception {
                String url = Json.str(params.get("url"), "");
                String title = Json.str(params.get("title"), "插件页面");
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                if (!url.startsWith("http://") && !url.startsWith("https://")) {
                    throw new Dispatcher.CapabilityException(Dispatcher.FAILED,
                            "只允许打开 http(s) 地址：" + url);
                }
                boolean opened;
                if (com.forgottenmelody.util.Platform.isHeadless()) {
                    opened = false;
                } else {
                    opened = openInBrowser(url);
                }
                emit("plugin.ui.opened", map("url", url, "title", title, "ok", opened));
                out.put("opened", opened);
                out.put("url", url);
                return out;
            }
        });
        dispatcher.register("plugin.ui.close", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) {
                return map("closed", true);
            }
        });

        // ---- plugin.api.* ----
        //
        // 界面层（网页界面等）遇到内核不会的接口时，先问 PluginApiRegistry。
        // 插件自己起 127.0.0.1 的 HTTP 服务，再登记「我在这个地址、管这些接口」。
        // 只收 loopback：插件不能把界面变成外部站点的转发器。
        dispatcher.register("plugin.api.register", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) throws Exception {
                String base = Json.str(params.get("base"), "").trim();
                String pluginId = Json.str(params.get("plugin"), Json.str(params.get("id"), ""));
                String title = Json.str(params.get("title"), "");
                List<String> routes = new ArrayList<String>();
                for (Object raw : Json.list(params.get("routes"))) {
                    routes.add(String.valueOf(raw));
                }
                if (routes.isEmpty() && params.get("routes") instanceof String) {
                    routes.add(String.valueOf(params.get("routes")));
                }
                com.forgottenmelody.plugin.PluginApiRegistry.Route route =
                        com.forgottenmelody.plugin.PluginApiRegistry.register(
                                pluginId, base, title, routes);
                emit("plugin.api.registered", map("plugin", pluginId, "base", base));
                return route.toJson();
            }
        });
        dispatcher.register("plugin.api.unregister", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) {
                String base = Json.str(params.get("base"), "").trim();
                com.forgottenmelody.plugin.PluginApiRegistry.unregister(base);
                return map("unregistered", base);
            }
        });
        dispatcher.register("plugin.api.list", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) {
                return map("items", com.forgottenmelody.plugin.PluginApiRegistry.list());
            }
        });

        // ---- plugin.data.* ----
        dispatcher.register("plugin.data.read", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) throws Exception {
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("value", store.read(Json.str(params.get("key"), "")));
                return out;
            }
        });
        dispatcher.register("plugin.data.write", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) throws Exception {
                store.write(Json.str(params.get("key"), ""), params.get("value"));
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("ok", true);
                return out;
            }
        });
        dispatcher.register("plugin.data.list", new Dispatcher.Method() {
            public Object call(Map<String, Object> params) {
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("items", store.list());
                return out;
            }
        });
    }

    // ---------------------------------------------------------------- 内部

    private Map<String, Object> search(String projectType, Map<String, Object> params)
            throws Exception {
        String query = Json.str(params.get("query"), "");
        String loader = Json.str(params.get("loader"), "");
        String mcVersion = Json.str(params.get("mcVersion"), "");
        int limit = (int) Json.num(params.get("limit"), 20);
        int offset = (int) Json.num(params.get("offset"), 0);
        String source = Json.str(params.get("source"), "modrinth");
        List<Modrinth.Project> projects;
        if ("curseforge".equalsIgnoreCase(source)) {
            projects = CurseForge.search("", query, loader, mcVersion, "relevance", offset, limit);
            for (Modrinth.Project p : projects) {
                p.projectType = projectType;
            }
        } else {
            projects = Modrinth.searchType(projectType, query, loader, mcVersion,
                    Modrinth.Sort.RELEVANCE, limit, offset);
        }
        List<Object> items = new ArrayList<Object>();
        for (Modrinth.Project p : projects) {
            Map<String, Object> item = new LinkedHashMap<String, Object>();
            item.put("source", p.source);
            item.put("id", p.id);
            item.put("cfId", p.cfId);
            item.put("slug", p.slug);
            item.put("title", p.title);
            item.put("description", p.description);
            item.put("downloads", p.downloads);
            item.put("iconUrl", p.iconUrl);
            item.put("projectType", p.projectType);
            items.add(item);
        }
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("items", items);
        out.put("count", items.size());
        out.put("offset", offset);
        out.put("limit", limit);
        return out;
    }

    /**
     * 用系统默认浏览器打开。
     *
     * <p>实现搬到 {@link com.forgottenmelody.util.Platform#openUrl}：业务层不碰
     * {@code java.awt.Desktop}，这样 core jar 才能在纯 headless JRE 上跑。
     */
    private static boolean openInBrowser(String url) {
        if (Boolean.getBoolean("mclauncher.selftest.noui")) {
            return false;
        }
        return com.forgottenmelody.util.Platform.openUrl(url);
    }

    private void ensureNotRunning() throws Dispatcher.CapabilityException {
        if (running != null && running.isRunning()) {
            throw new Dispatcher.CapabilityException(Dispatcher.FAILED,
                    "游戏正在运行，暂不能修改实例或快照");
        }
    }

    private File instanceDir(String versionId) {
        return InstanceLayout.activeDir(new File(config.getGameDir()), versionId,
                config.getIsolation(), config.getInstanceDir(versionId));
    }

    private static String normalizeContentKind(String kind) {
        String k = kind == null ? "" : kind.trim().toLowerCase(java.util.Locale.ROOT);
        if ("resourcepacks".equals(k) || "resource_pack".equals(k)) return "resourcepack";
        if ("shaders".equals(k) || "shaderpacks".equals(k) || "shaderpack".equals(k)) return "shader";
        if ("worlds".equals(k) || "saves".equals(k)) return "world";
        if ("screenshots".equals(k)) return "screenshot";
        return k.isEmpty() ? "mod" : k;
    }

    private static long directorySize(File dir) {
        if (dir == null) return 0L;
        if (dir.isFile()) return dir.length();
        long total = 0L;
        File[] children = dir.listFiles();
        if (children != null) {
            for (File child : children) {
                total += directorySize(child);
            }
        }
        return total;
    }

    private static int countFiles(File dir, boolean directories) {
        File[] files = dir == null ? null : dir.listFiles();
        if (files == null) return 0;
        int count = 0;
        for (File file : files) {
            if (file == null) continue;
            String lower = file.getName().toLowerCase(java.util.Locale.ROOT);
            if (lower.endsWith(".part") || lower.endsWith(".tmp")) continue;
            if (directories ? file.isDirectory() : file.isFile()) count++;
        }
        return count;
    }

    private File modsDir(String versionId) {
        File active = instanceDir(versionId);
        File mods = new File(active, "mods");
        mods.mkdirs();
        return mods;
    }

    private File downloadModrinth(Modrinth.Version version, File modsDir) throws IOException {
        if (version.fileUrl == null || version.fileUrl.isEmpty()) {
            throw new IOException("该版本没有下载地址");
        }
        File dest = new File(modsDir, Modrinth.sanitize(version.fileName));
        HttpUtil.downloadToFile(version.fileUrl, dest, null, null);
        if (version.sha1 != null && !version.sha1.isEmpty()) {
            String actual = com.forgottenmelody.util.Digest.sha1(dest);
            if (!version.sha1.equalsIgnoreCase(actual)) {
                dest.delete();
                throw new IOException("SHA-1 不一致：" + dest.getName());
            }
        }
        return dest;
    }

    private MinecraftLauncher.Config plan(String versionId, int memory) {
        MinecraftLauncher.Config cfg = new MinecraftLauncher.Config();
        cfg.gameDir = new File(config.getGameDir());
        cfg.versionId = versionId;
        cfg.versionType = config.getVersionType();
        cfg.memoryMB = memory;
        cfg.segments = config.getSegmentCount();
        cfg.javaPath = config.getJavaPath();
        cfg.source = DownloadSources.byId(config.getDownloadSource());
        Account account = accounts.selected();
        if (account != null) {
            cfg.auth = account.toAuthResult();
        }
        cfg.instanceDir = InstanceLayout.activeDir(cfg.gameDir, versionId, config.getIsolation(), "");
        return cfg;
    }

    private static Map<String, Object> accountInfo(Account account) {
        Map<String, Object> item = new LinkedHashMap<String, Object>();
        item.put("name", account.name);
        item.put("uuid", account.uuid);
        item.put("type", account.type == null ? "" : account.type.name().toLowerCase(java.util.Locale.ROOT));
        return item;
    }

    /** 同一实例的写操作排队（第二个请求得到 instance_locked）。 */
    private void lock(String versionId) throws Dispatcher.CapabilityException {
        if (!locks.add(versionId)) {
            throw new Dispatcher.CapabilityException(Dispatcher.INSTANCE_LOCKED,
                    "instance_locked：" + versionId + " 正在被其它会话操作");
        }
    }

    private void unlock(String versionId) {
        locks.remove(versionId);
    }

    /** 插件数据 / 插件目录。 */
    public File pluginDir() {
        File dir = com.forgottenmelody.plugin.PluginSystem.resolveDir(config.getPluginDir());
        dir.mkdirs();
        return dir;
    }

    static Map<String, Object> map(Object... kv) {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            out.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return out;
    }
}
