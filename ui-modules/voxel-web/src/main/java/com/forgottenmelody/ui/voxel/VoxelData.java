/*
 * SPDX-License-Identifier: MIT
 * Copyright (C) 2025 yvwenjiang 及贡献者
 * Copyright (c) 2026 FlashyBow2077（Voxel Launcher 原作者）
 *
 * 本文件属于「网页界面」部分，以MIT发布，全文见 LICENSES/MIT.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

/*
 * voxel-web —— 忘却的旋律启动器的 Voxel 风格网页界面（附加模块）。
 * 页面样式参考 Voxel Launcher（MIT）；Java 侧只依赖 launcher-core 公开 API。
 */
package com.forgottenmelody.ui.voxel;

import com.forgottenmelody.auth.Account;
import com.forgottenmelody.auth.AccountStore;
import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.mc.InstanceScanner;
import com.forgottenmelody.mc.Isolation;
import com.forgottenmelody.mc.MinecraftLauncher;
import com.forgottenmelody.mc.Mods;
import com.forgottenmelody.mc.Paths;
import com.forgottenmelody.util.Platform;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Web 界面与 launcher-core 之间的适配层。
 *
 * <p>对应 Voxel Launcher 的 {@code app/core/*}：版本扫描、账号、启动、模组都在这里
 * 落到 launcher-core 的公开 API 上，网页只看到 JSON。
 */
final class VoxelData {

    final ConfigStore config;
    final AccountStore accounts;
    File gameDir;
    final List<Entry> instances = new ArrayList<Entry>();
    String scanSource = "java";

    private volatile MinecraftLauncher.LaunchHandle handle;
    private volatile String status = "就绪";
    private volatile long progressDone;
    private volatile long progressTotal;
    private volatile String runningId = "";

    VoxelData(ConfigStore config) {
        this.config = config;
        this.accounts = new AccountStore();
        String configured = config.getGameDir();
        this.gameDir = configured == null || configured.trim().isEmpty()
                ? MinecraftLauncher.defaultGameDir() : new File(configured);
    }

    static final class Entry {
        String id = "";
        String kind = "release";
        String loader = "vanilla";
        String mcVersion = "";
        int javaMajor;
        boolean incomplete;
        int mods;
        File dir;
    }

    synchronized void reload() {
        MinecraftLauncher.VersionScan scan = MinecraftLauncher.scanVersionIndex(gameDir);
        scanSource = scan.source;
        instances.clear();
        for (MinecraftLauncher.VersionEntry e : scan.installed) {
            Entry entry = new Entry();
            entry.id = e.id;
            entry.kind = e.kind;
            entry.loader = e.loader;
            entry.javaMajor = e.javaMajor;
            String[] meta = Paths.readVersionMeta(gameDir, e.id);
            entry.mcVersion = meta == null ? e.id : meta[1];
            entry.dir = instanceDir(entry);
            entry.mods = Mods.listFast(Mods.modsDir(entry.dir, false)).size();
            instances.add(entry);
        }
        for (MinecraftLauncher.VersionEntry e : scan.incomplete) {
            Entry entry = new Entry();
            entry.id = e.id;
            entry.kind = e.kind;
            entry.loader = e.loader;
            entry.incomplete = true;
            entry.mcVersion = "-";
            entry.dir = instanceDir(entry);
            instances.add(entry);
        }
        if (instances.isEmpty()) {
            status = "没有找到已安装版本";
        } else {
            status = "就绪 · " + instances.size() + " 个版本";
        }
    }

    synchronized Entry entry(String id) {
        if (id == null || id.isEmpty()) {
            return instances.isEmpty() ? null : instances.get(0);
        }
        for (Entry e : instances) {
            if (e.id.equals(id)) {
                return e;
            }
        }
        return null;
    }

    File instanceDir(Entry entry) {
        if (entry == null) {
            return gameDir;
        }
        return Isolation.resolve(gameDir, entry.id, config.getInstanceDir(entry.id),
                config.getIsolation());
    }

    Account account() {
        Account selected = accounts.selected();
        return selected != null ? selected : Account.offline(config.getUsername());
    }

    synchronized void addOffline(String name) {
        String trimmed = name == null ? "" : name.trim();
        if (trimmed.isEmpty()) {
            return;
        }
        accounts.add(Account.offline(trimmed));
        config.setUsername(trimmed);
        config.save();
    }

    synchronized boolean deleteAccount(String type, String name) {
        for (Account a : accounts.all()) {
            if (typeOf(a).equals(type) && a.name.equals(name)) {
                accounts.remove(a);
                return true;
            }
        }
        return false;
    }

    synchronized void selectAccount(String type, String name) {
        for (Account a : accounts.all()) {
            if (typeOf(a).equals(type) && a.name.equals(name)) {
                accounts.select(a);
                if (a.type == Account.Type.OFFLINE) {
                    config.setUsername(a.name);
                    config.save();
                }
                return;
            }
        }
    }

    boolean launching() {
        return progressTotal > 0;
    }

    boolean running() {
        MinecraftLauncher.LaunchHandle h = handle;
        return h != null && h.isRunning();
    }

    String runningId() {
        return runningId;
    }

    String status() {
        return status;
    }

    long progressDone() {
        return progressDone;
    }

    long progressTotal() {
        return progressTotal;
    }

    void launch(Entry entry) {
        if (entry == null || entry.incomplete) {
            status = entry == null ? "没有选中版本" : "这个版本没有装完";
            return;
        }
        if (running()) {
            status = "游戏已经在运行";
            return;
        }
        status = "正在启动 " + entry.id + " …";
        progressDone = 0;
        progressTotal = 0;
        runningId = entry.id;
        final Account account = account();
        final File dir = instanceDir(entry);
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    MinecraftLauncher.Config cfg = new MinecraftLauncher.Config();
                    cfg.gameDir = gameDir;
                    cfg.instanceDir = dir;
                    cfg.javaPath = config.getJavaPath();
                    cfg.java64 = true;
                    cfg.autoChinese = config.getAutoChinese();
                    cfg.versionId = entry.id;
                    cfg.versionType = config.getVersionType();
                    cfg.memoryMB = config.getMemoryMb();
                    cfg.segments = config.getSegmentCount();
                    cfg.auth = account.toAuthResult();
                    cfg.authlibServer = account.server == null ? "" : account.server;
                    if (!cfg.authlibServer.isEmpty()) {
                        try {
                            cfg.authlibInjector =
                                    com.forgottenmelody.mc.AuthlibInjector.ensure().getAbsolutePath();
                        } catch (Exception ignored) {
                            cfg.authlibServer = "";
                        }
                    }
                    cfg.source = config.source();
                    cfg.reuseDirs = config.getReuseDirs();
                    cfg.strictVerify = config.getStrictVerify() && config.getVerifyOnLaunch();
                    cfg.extraJvmArgs = config.getInstanceJvmArgs(entry.id);
                    cfg.extraGameArgs = config.getInstanceGameArgs(entry.id);
                    String[] meta = Paths.readVersionMeta(gameDir, entry.id);
                    cfg.mcVersion = meta == null ? "" : meta[1];
                    MinecraftLauncher.prependExtraJvmArgs(cfg);
                    MinecraftLauncher.LaunchHandle started = MinecraftLauncher.launch(cfg,
                            new MinecraftLauncher.Listener() {
                                @Override
                                public void onLog(String line) {
                                    // 日志从文件读取，避免在内存里堆整份启动日志
                                }

                                @Override
                                public void onStatus(String text) {
                                    status = text;
                                }

                                @Override
                                public void onProgress(long downloaded, long total) {
                                    progressDone = downloaded;
                                    progressTotal = total;
                                }
                            }, new com.forgottenmelody.download.HttpUtil.CancelCheck() {
                                @Override
                                public boolean isCancelled() {
                                    return false;
                                }
                            });
                    handle = started;
                    status = "游戏已启动 · " + entry.id;
                    progressDone = 0;
                    progressTotal = 0;
                    started.setExitListener(new MinecraftLauncher.LaunchHandle.ExitListener() {
                        @Override
                        public void onExit(int code, MinecraftLauncher.LaunchHandle which) {
                            status = code == 0 ? "游戏已退出" : "游戏已退出（代码 " + code + "）";
                            runningId = "";
                            handle = null;
                        }
                    });
                } catch (Throwable t) {
                    String message = t.getMessage();
                    status = "启动失败：" + (message == null ? t.getClass().getSimpleName() : message);
                    runningId = "";
                    progressTotal = 0;
                }
            }
        }, "voxel-launch");
        thread.setDaemon(true);
        thread.start();
    }

    void stop() {
        MinecraftLauncher.LaunchHandle h = handle;
        if (h != null) {
            h.stop();
            status = "正在结束游戏 …";
        }
    }

    List<Mods.ModFile> mods(Entry entry) {
        if (entry == null) {
            return new ArrayList<Mods.ModFile>();
        }
        return Mods.listFast(Mods.modsDir(instanceDir(entry), false));
    }

    boolean toggleMod(Entry entry, String fileName) {
        for (Mods.ModFile mod : mods(entry)) {
            if (mod.fileName().equals(fileName)) {
                boolean enable = !mod.enabled;
                if (!Mods.setEnabled(mod, enable)) {
                    return false;
                }
                entry.mods = mods(entry).size();
                return enable;
            }
        }
        return false;
    }

    String logTail(int maxLines) {
        String text = MinecraftLauncher.readTail(MinecraftLauncher.gameLogFile(), 128 * 1024);
        if (text == null || text.isEmpty()) {
            return "";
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

    void openInstance(Entry entry) {
        Platform.openPath(instanceDir(entry));
    }

    void openGameDir() {
        Platform.openPath(gameDir);
    }

    List<InstanceScanner.Found> foreign(long budgetMs) {
        return InstanceScanner.scan(budgetMs, null);
    }

    static String typeOf(Account account) {
        return account == null ? "offline" : account.type.name().toLowerCase(java.util.Locale.ROOT);
    }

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
}
