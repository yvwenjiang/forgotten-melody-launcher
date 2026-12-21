/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

/*
 * 忘却的旋律启动器 —— 附加界面共用的版本安装 / 校验 / 修复实现。
 */
package com.forgottenmelody.api;

import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.download.HttpUtil;
import com.forgottenmelody.mc.AutoRepair;
import com.forgottenmelody.mc.Compatibility;
import com.forgottenmelody.mc.DownloadSource;
import com.forgottenmelody.mc.DownloadSources;
import com.forgottenmelody.mc.FileOps;
import com.forgottenmelody.mc.InstanceLayout;
import com.forgottenmelody.mc.InstanceScanner;
import com.forgottenmelody.mc.InstanceSnapshot;
import com.forgottenmelody.mc.JavaRuntime;
import com.forgottenmelody.mc.LaunchScript;
import com.forgottenmelody.mc.MinecraftLauncher;
import com.forgottenmelody.mc.ModLoaders;
import com.forgottenmelody.mc.OptiFine;
import com.forgottenmelody.mc.Paths;
import com.forgottenmelody.mc.VersionIntegrity;
import com.forgottenmelody.mc.VersionManifest;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 版本安装、修复、实例管理、启动脚本。 */
public final class FacadeInstall {

    private final Facade facade;

    FacadeInstall(Facade facade) {
        this.facade = facade;
    }

    // ------------------------------------------------------------------ 在线清单

    public List<Object> remoteVersions(boolean snapshots) {
        DownloadSource wanted = facade.config.source();
        Exception last = null;
        for (DownloadSource source : new DownloadSource[]{wanted, DownloadSources.alternate(wanted)}) {
            if (source == null) {
                continue;
            }
            try {
                List<VersionManifest.Entry> list = VersionManifest.fetch(snapshots, source);
                List<Object> out = new ArrayList<Object>();
                for (VersionManifest.Entry e : list) {
                    Map<String, Object> m = new LinkedHashMap<String, Object>();
                    m.put("id", e.id);
                    m.put("type", e.type);
                    m.put("kind", VersionManifest.kindLabel(e.id, e.type));
                    m.put("aprilFools", Boolean.valueOf(VersionManifest.isAprilFools(e.id)));
                    out.add(m);
                }
                return out;
            } catch (Exception e) {
                last = e;
            }
        }
        throw new IllegalStateException("无法获取在线版本清单"
                + (last == null ? "" : "：" + last.getMessage()));
    }

    public List<Object> loaderInfo(String type) {
        ModLoaders.Type t = ModLoaders.Type.fromId(type);
        List<Object> out = new ArrayList<Object>();
        try {
            for (String mc : ModLoaders.gameVersions(t, facade.config.source())) {
                out.add(mc);
            }
        } catch (Exception e) {
            throw new IllegalStateException("查询 " + t.displayName + " 游戏版本失败："
                    + e.getMessage());
        }
        return out;
    }

    public List<Object> loaderVersions(String type, String mc) {
        ModLoaders.Type t = ModLoaders.Type.fromId(type);
        List<Object> out = new ArrayList<Object>();
        try {
            for (String v : ModLoaders.loaderVersions(t, mc, facade.config.source())) {
                out.add(v);
            }
        } catch (Exception e) {
            throw new IllegalStateException("查询 " + t.displayName + " 版本失败："
                    + e.getMessage());
        }
        return out;
    }

    public List<Object> optifineVersions(String mc) {
        List<Object> out = new ArrayList<Object>();
        try {
            for (OptiFine.Release r : OptiFine.releases(mc)) {
                Map<String, Object> m = new LinkedHashMap<String, Object>();
                m.put("label", r.label());
                m.put("type", r.type);
                m.put("patch", r.patch);
                m.put("filename", r.filename);
                m.put("preview", Boolean.valueOf(r.preview()));
                out.add(m);
            }
        } catch (Exception e) {
            throw new IllegalStateException("查询 OptiFine 失败：" + e.getMessage());
        }
        return out;
    }

    // ------------------------------------------------------------------ 安装

    /** 开始下载 / 安装一个版本。参数键：mc、loader、loaderVersion、optifine。 */
    public Task install(final Map<String, Object> body) {
        final String mc = Facade.str(body.get("mc"), "").trim();
        final String loader = Facade.str(body.get("loader"), "").trim().toLowerCase();
        final String loaderVersion = Facade.str(body.get("loaderVersion"), "").trim();
        final boolean optifine = Facade.bool(body.get("optifine"), false);
        final String optifineLabel = Facade.str(body.get("optifineVersion"), "").trim();
        if (mc.isEmpty()) {
            throw new IllegalArgumentException("请选择 Minecraft 版本");
        }
        final String title = mc + (loader.isEmpty() || "vanilla".equals(loader) ? "" : " + " + loader)
                + (optifine ? " + OptiFine" : "");
        return facade.runTask("install", "安装 " + title, new Facade.TaskBody() {
            @Override
            public String run(Task task) throws Exception {
                final ConfigStore config = facade.config;
                DownloadSource source = config.source();
                MinecraftLauncher.Config cfg = new MinecraftLauncher.Config();
                cfg.gameDir = facade.gameDir();
                cfg.versionId = mc;
                cfg.versionType = config.getVersionType();
                cfg.memoryMB = config.getMemoryMb();
                cfg.segments = config.getSegmentCount();
                cfg.source = source;
                cfg.reuseDirs = config.getReuseDirs();
                cfg.strictVerify = config.getStrictVerify();
                cfg.extraJvmArgs = config.getInstanceJvmArgs(mc);
                int required = Compatibility.requiredJava(facade.gameDir(), mc);
                JavaRuntime java = JavaRuntime.forVersion(config.getJavaPath(), required);
                cfg.javaPath = java == null ? config.getJavaPath() : java.path;
                cfg.java64 = java == null || java.x64;

                MinecraftLauncher.Listener listener = new MinecraftLauncher.Listener() {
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
                };
                final Set<String> before = new HashSet<String>(Paths.versionIds(facade.gameDir()));
                ModLoaders.Type type = loader.isEmpty() || "vanilla".equals(loader)
                        ? null : ModLoaders.Type.fromId(loader);
                OptiFine.Release release = null;
                if (optifine) {
                    List<OptiFine.Release> releases = OptiFine.releases(mc);
                    release = optifineLabel.isEmpty()
                            ? OptiFine.latestStable(releases) : OptiFine.byLabel(releases, optifineLabel);
                    if (release == null) {
                        throw new Exception("OptiFine 没有适配 " + mc + " 的可用版本");
                    }
                }
                String prepareId = mc;
                if (type == null && !optifine) {
                    File baseJson = new File(new File(new File(facade.gameDir(), "versions"), mc),
                            mc + ".json");
                    if (baseJson.isFile()) {
                        prepareId = Paths.createAlias(facade.gameDir(), mc);
                        task.log("原版 " + mc + " 已存在，已创建独立副本：" + prepareId);
                    }
                }
                cfg.versionId = prepareId;
                task.status("正在准备 " + mc + " 的基础文件…");
                MinecraftLauncher.prepare(cfg, listener, task.cancelCheck());
                String finalId = prepareId;

                OptiFine.Listener optiListener = new OptiFine.Listener() {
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
                };
                if (type != null && optifine) {
                    task.status("正在安装 " + type.displayName + " + OptiFine …");
                    OptiFine.Result result = OptiFine.installWithLoader(facade.gameDir(), mc,
                            release, type, loaderVersion, cfg.javaPath, config.getSegmentCount(),
                            source, optiListener, task.cancelCheck());
                    finalId = result.versionId;
                    if (result.instanceDir != null) {
                        String path = result.instanceDir.getAbsolutePath();
                        String base = facade.gameDir().getAbsolutePath();
                        if (path.startsWith(base + File.separator)) {
                            path = path.substring(base.length() + 1);
                        }
                        config.setInstanceDir(finalId, path);
                    }
                } else if (type != null) {
                    task.status("正在安装 " + type.displayName + " …");
                    ModLoaders.Result result = ModLoaders.install(type, mc, loaderVersion,
                            facade.gameDir(), cfg.javaPath, config.getSegmentCount(),
                            new ModLoaders.Listener() {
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
                            }, task.cancelCheck(), source);
                    finalId = result.versionId;
                } else if (optifine) {
                    task.status("正在安装 OptiFine…");
                    OptiFine.Result result = OptiFine.install(facade.gameDir(), mc, release,
                            cfg.javaPath, optiListener, task.cancelCheck());
                    finalId = result.versionId;
                }

                for (String id : Paths.versionIds(facade.gameDir())) {
                    if (!id.equals(finalId) && !before.contains(id)) {
                        Paths.markIntermediate(facade.gameDir(), id);
                        task.log("已隐藏中间版本（文件保留）：" + id);
                    }
                }
                config.setVersion(finalId);
                config.save();
                task.detail("versionId", finalId);
                task.status("已安装 " + finalId);
                facade.refresh();
                return "已安装：" + finalId;
            }
        });
    }

    // ------------------------------------------------------------------ 校验 / 修复

    public Task verify(final String id, final boolean deep) {
        final String vid = resolveId(id);
        return facade.runTask("verify", "校验 " + vid, new Facade.TaskBody() {
            @Override
            public String run(Task task) throws Exception {
                VersionIntegrity.Report report = VersionIntegrity.check(
                        facade.gameDir(), vid, deep, new VersionIntegrity.Listener() {
                            @Override
                            public void onLog(String line) {
                                task.log(line);
                            }

                            @Override
                            public void onProgress(int done, int total) {
                                task.progress(done, total);
                            }

                            @Override
                            public boolean isCancelled() {
                                return task.isCancelled();
                            }
                        });
                task.detail("healthy", Boolean.valueOf(report.isHealthy()));
                task.detail("problems", Integer.valueOf(report.problems.size()));
                task.detail("checked", Integer.valueOf(report.checked));
                task.detail("text", report.text());
                return report.summary();
            }
        });
    }

    public Task repair(final String id, final boolean deep) {
        final String vid = resolveId(id);
        return facade.runTask("repair", "修复 " + vid, new Facade.TaskBody() {
            @Override
            public String run(Task task) throws Exception {
                MinecraftLauncher.Config cfg = new MinecraftLauncher.Config();
                cfg.gameDir = facade.gameDir();
                cfg.versionId = vid;
                cfg.instanceDir = facade.instanceDir(vid);
                cfg.source = facade.config.source();
                cfg.segments = facade.config.getSegmentCount();
                cfg.strictVerify = deep;
                AutoRepair.Report report = AutoRepair.run(cfg, facade.config, vid,
                        new AutoRepair.Listener() {
                            @Override
                            public void onStatus(String text) {
                                task.status(text);
                            }

                            @Override
                            public void onProgress(long done, long total) {
                                task.progress(done, total);
                            }

                            @Override
                            public void onLog(String line) {
                                task.log(line);
                            }
                        }, task.cancelCheck());
                task.detail("ok", Boolean.valueOf(report.allOk()));
                task.detail("text", report.text());
                facade.refresh();
                return report.summary();
            }
        });
    }

    // ------------------------------------------------------------------ 实例

    public boolean deleteVersion(String id) {
        return archiveVersion(id) != null;
    }

    public File archiveVersion(String id) {
        if (id == null || id.trim().isEmpty()) throw new IllegalArgumentException("必须明确指定要移除的版本");
        if (facade.running() || facade.launchBusy() || facade.task.isRunning()) {
            throw new IllegalStateException("请先结束游戏和正在运行的任务");
        }
        try {
            // 外置目录不移动，保留原映射以便手动恢复。
            return com.forgottenmelody.mc.VersionArchive.remove(facade.gameDir(), id);
        } catch (java.io.IOException e) {
            throw new IllegalStateException("未能归档版本：" + e.getMessage(), e);
        } finally {
            facade.refresh();
        }
    }

    public Task renameInstance(final String id, final String name) {
        final String vid = resolveId(id);
        final String newName = name == null ? "" : name.trim();
        if (newName.isEmpty()) {
            throw new IllegalArgumentException("请填写新的实例文件夹名");
        }
        return facade.runTask("rename", "重命名实例 " + vid, new Facade.TaskBody() {
            @Override
            public String run(Task task) throws Exception {
                final List<String> notes = new ArrayList<String>();
                File result = InstanceLayout.rename(facade.gameDir(), vid, newName,
                        facade.config, new InstanceLayout.Listener() {
                            @Override
                            public void log(String message) {
                                task.log(message);
                            }
                        });
                if (result == null) {
                    throw new Exception("重命名失败（可能目标已存在或目录被占用）");
                }
                task.detail("dir", result.getAbsolutePath());
                facade.refresh();
                return "已重命名为：" + result.getName();
            }
        });
    }

    public Task generateScript(final String id, final String kindName) {
        final String vid = resolveId(id);
        final LaunchScript.Kind kind = "windows".equalsIgnoreCase(kindName)
                || "bat".equalsIgnoreCase(kindName)
                ? LaunchScript.Kind.WINDOWS : LaunchScript.Kind.UNIX;
        return facade.runTask("script", "生成启动脚本 " + vid, new Facade.TaskBody() {
            @Override
            public String run(Task task) throws Exception {
                MinecraftLauncher.Config cfg = new MinecraftLauncher.Config();
                cfg.gameDir = facade.gameDir();
                cfg.instanceDir = facade.instanceDir(vid);
                cfg.versionId = vid;
                cfg.versionType = facade.config.getVersionType();
                cfg.memoryMB = facade.config.getMemoryMb();
                cfg.segments = facade.config.getSegmentCount();
                cfg.source = facade.config.source();
                cfg.reuseDirs = facade.config.getReuseDirs();
                cfg.strictVerify = facade.config.getStrictVerify();
                cfg.extraJvmArgs = facade.config.getInstanceJvmArgs(vid);
                cfg.extraGameArgs = facade.config.getInstanceGameArgs(vid);
                cfg.auth = facade.selectedAccount().toAuthResult();
                cfg.authlibServer = facade.selectedAccount().server == null
                        ? "" : facade.selectedAccount().server;
                if (!cfg.authlibServer.isEmpty()) {
                    cfg.authlibInjector = com.forgottenmelody.mc.AuthlibInjector.ensure()
                            .getAbsolutePath();
                }
                JavaRuntime java = JavaRuntime.forVersion(facade.config.getJavaPath(), 0);
                cfg.javaPath = java == null ? facade.config.getJavaPath() : java.path;
                cfg.java64 = java == null || java.x64;
                cfg.mcVersion = Facade.str(facade.entry(vid) == null ? ""
                        : facade.entry(vid).mcVersion, "");
                MinecraftLauncher.Prepared prepared = MinecraftLauncher.prepare(cfg,
                        new MinecraftLauncher.Listener() {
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
                LaunchScript.Result result = LaunchScript.compose(prepared, cfg, kind);
                File target = LaunchScript.defaultTarget(facade.gameDir(), vid, kind);
                LaunchScript.save(result.text, kind, target);
                task.detail("path", target.getAbsolutePath());
                return "已生成脚本：" + target.getAbsolutePath();
            }
        });
    }

    public List<Object> foreignInstances() {
        List<Object> out = new ArrayList<Object>();
        for (InstanceScanner.Found found : InstanceScanner.scan(1600, null)) {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("dir", found.dir == null ? "" : found.dir.getAbsolutePath());
            m.put("name", found.name);
            m.put("source", found.source);
            m.put("sourceLabel", found.sourceLabel());
            m.put("mcVersion", found.mcVersion);
            m.put("loader", found.loader);
            m.put("mods", Integer.valueOf(found.mods));
            m.put("files", Integer.valueOf(found.files));
            m.put("incomplete", Boolean.valueOf(found.incomplete));
            m.put("label", found.label());
            out.add(m);
        }
        return out;
    }

    public Task importForeign(final String id, final String dir) {
        final String vid = resolveId(id);
        final File source = new File(dir == null ? "" : dir);
        if (!source.isDirectory()) {
            throw new IllegalArgumentException("实例目录不存在：" + source);
        }
        return facade.runTask("import", "导入实例 " + source.getName(), new Facade.TaskBody() {
            @Override
            public String run(Task task) throws Exception {
                File target = facade.instanceDir(vid);
                int copied = 0;
                for (String name : new String[]{"mods", "config", "resourcepacks", "shaderpacks"}) {
                    File from = new File(source, name);
                    if (!from.isDirectory()) {
                        continue;
                    }
                    task.status("正在复制 " + name + " …");
                    File to = new File(target, name);
                    copied += FileOps.copyTree(from, to);
                    task.log("已复制 " + name + "：" + from.getAbsolutePath()
                            + " → " + to.getAbsolutePath());
                }
                facade.refresh();
                return "已导入 " + copied + " 个文件";
            }
        });
    }

    // ------------------------------------------------------------------ 实例快照

    public List<Object> snapshots(String id) {
        String vid = resolveId(id);
        List<Object> out = new ArrayList<Object>();
        for (InstanceSnapshot.Info info : InstanceSnapshot.list(vid)) {
            out.add(info.toMap());
        }
        return out;
    }

    public Map<String, Object> createSnapshot(String id, String label) {
        requireSnapshotIdle("创建快照");
        String vid = resolveId(id);
        String text = label == null ? "" : label.trim();
        if (text.length() > 120) {
            text = text.substring(0, 120);
        }
        if (text.isEmpty()) {
            text = "手动快照";
        }
        try {
            InstanceSnapshot.Info info = InstanceSnapshot.create(
                    facade.instanceDir(vid), vid, text, false);
            Map<String, Object> out = info.toMap();
            out.put("ok", Boolean.TRUE);
            return out;
        } catch (java.io.IOException e) {
            throw new IllegalStateException("创建快照失败：" + e.getMessage(), e);
        }
    }

    public Map<String, Object> restoreSnapshot(String id, String snapshotId) {
        requireSnapshotIdle("恢复快照");
        String vid = resolveId(id);
        if (snapshotId == null || snapshotId.trim().isEmpty()) {
            throw new IllegalArgumentException("请指定快照 ID");
        }
        try {
            InstanceSnapshot.RestoreResult result = InstanceSnapshot.restore(
                    facade.instanceDir(vid), vid, snapshotId.trim());
            facade.refresh();
            Map<String, Object> out = result.toMap();
            out.put("ok", Boolean.TRUE);
            return out;
        } catch (java.io.IOException e) {
            throw new IllegalStateException("恢复快照失败：" + e.getMessage(), e);
        }
    }

    public boolean deleteSnapshot(String id, String snapshotId) {
        requireSnapshotIdle("删除快照");
        String vid = resolveId(id);
        if (snapshotId == null || snapshotId.trim().isEmpty()) {
            return false;
        }
        return InstanceSnapshot.delete(vid, snapshotId.trim());
    }

    private void requireSnapshotIdle(String action) {
        if (facade.running() || facade.launchBusy() || facade.task.isRunning()) {
            throw new IllegalStateException("游戏运行或任务进行中，暂不能" + action);
        }
    }

    private String resolveId(String id) {
        String vid = id == null || id.trim().isEmpty() ? facade.selectedId() : id.trim();
        if (vid.isEmpty()) {
            throw new IllegalArgumentException("请先选择一个版本");
        }
        return vid;
    }
}
