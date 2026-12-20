/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.mc;

import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.download.HttpUtil;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 启动失败后的「一键自动修复」。
 *
 * <p>按顺序做能自动化的事情，任何一步失败都不会中断后续步骤：
 * <ol>
 *   <li><b>文件校验</b>：核对版本 JSON / 客户端 / 运行库 / 资源，删除损坏文件；</li>
 *   <li><b>重新下载</b>：走正常安装链路补齐缺失文件（含版本 JSON 落盘）；</li>
 *   <li><b>补全模组依赖</b>：读取实例 mods 里的 jar 元数据，从 Modrinth 补装前置；</li>
 *   <li><b>修正 Java</b>：版本要求 Java 8/17/21 时自动挑一个合适的已安装 Java；
 *       没有就尝试用 Adoptium 自动下载；</li>
 *   <li><b>复检</b>：重新跑一次兼容性检查，给出结论。</li>
 * </ol>
 */
public final class AutoRepair {

    /** 单步结果。 */
    public static final class Step {
        public final String name;
        public final boolean ok;
        public final String detail;

        Step(String name, boolean ok, String detail) {
            this.name = name;
            this.ok = ok;
            this.detail = detail;
        }

        @Override
        public String toString() {
            return (ok ? "[OK] " : "[X] ") + name + (detail == null || detail.isEmpty()
                    ? "" : "：" + detail);
        }
    }

    /** 修复报告。 */
    public static final class Report {
        public final List<Step> steps = new ArrayList<Step>();
        public boolean configChanged;
        public Compatibility.Report compatibility;

        public boolean allOk() {
            for (Step s : steps) {
                if (!s.ok) {
                    return false;
                }
            }
            return true;
        }

        public String summary() {
            int ok = 0;
            for (Step s : steps) {
                if (s.ok) {
                    ok++;
                }
            }
            return "自动修复完成：" + ok + "/" + steps.size() + " 项成功"
                    + (compatibility == null ? "" : "；" + compatibility.summary());
        }

        public String text() {
            StringBuilder sb = new StringBuilder();
            for (Step s : steps) {
                sb.append(s).append('\n');
            }
            if (compatibility != null) {
                sb.append('\n').append(compatibility.text());
            }
            return sb.toString().trim();
        }
    }

    /** 进度回调。 */
    public interface Listener {
        void onStatus(String text);

        void onProgress(long done, long total);

        void onLog(String line);
    }

    private AutoRepair() {
    }

    /**
     * 执行自动修复。
     *
     * @param cfg       启动配置（只用到 gameDir / versionId / source / segments / instanceDir）
     * @param config    启动器配置（可能需要写回 Java 路径）
     * @param versionId 目标版本
     */
    public static Report run(MinecraftLauncher.Config cfg, ConfigStore config, String versionId,
                             Listener l, HttpUtil.CancelCheck cancel) {
        Report report = new Report();
        File gameDir = cfg.gameDir;
        // 安装记录：这次修的是「整合包」还是「加载器环境」，以及整合包原始文件缓存。
        InstallRecord record = InstallRecord.read(gameDir, versionId);
        if (record != null) {
            log(l, "安装记录：" + record.summary() + "（记录于 "
                    + new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm")
                    .format(new java.util.Date(record.createdAt)) + "）");
        }
        status(l, "正在校验文件完整性…");

        // 1. 完整性校验 + 删除损坏文件
        try {
            VersionIntegrity.Report integrity = VersionIntegrity.check(gameDir, versionId, false, null);
            int removed = VersionIntegrity.deleteBroken(integrity, new VersionIntegrity.Listener() {
                @Override
                public void onLog(String line) {
                    log(l, line);
                }

                @Override
                public void onProgress(int done, int total) {
                }

                @Override
                public boolean isCancelled() {
                    return cancel != null && cancel.isCancelled();
                }
            });
            if (integrity.isHealthy()) {
                report.steps.add(new Step("文件校验", true, integrity.checked + " 个文件正常"));
            } else {
                report.steps.add(new Step("文件校验", true,
                        "发现 " + integrity.problems.size() + " 处问题，已删除 " + removed + " 个损坏文件"));
            }
            log(l, integrity.text());
        } catch (Exception e) {
            report.steps.add(new Step("文件校验", false, brief(e.getMessage())));
        }

        // 2. 版本 JSON 丢失时尝试重建（加载器 / OptiFine / 有安装记录的整合包都能重建）
        File versionJson = new File(new File(new File(gameDir, "versions"), versionId),
                versionId + ".json");
        if (!versionJson.isFile()) {
            status(l, "正在尝试重建版本 JSON…");
            String rebuilt = rebuildVersionJson(cfg, gameDir, versionId, l, cancel);
            if (rebuilt == null && record != null && record.loaderId != null
                    && !record.loaderId.isEmpty()) {
                // 安装记录里写着当初的加载器：按记录重建，不再让用户重装整个整合包
                rebuilt = rebuildFromRecord(gameDir, versionId, record, l);
            }
            if (rebuilt == null) {
                report.steps.add(new Step("重建版本 JSON", false,
                        "缺少版本 JSON 且没有可用的安装记录；请重新安装整合包，"
                                + "或从备份恢复 versions/" + versionId));
            } else {
                report.steps.add(new Step("重建版本 JSON", true, rebuilt));
            }
        }

        // 2.5 整合包环境：按安装记录补齐缺失/损坏的实例文件（模组、配置等）
        if (record != null && "pack".equals(record.kind)) {
            restorePackFiles(gameDir, versionId, record, l, report);
        }

        // 3. 重新下载缺失/损坏文件
        status(l, "正在补齐缺失文件…");
        try {
            MinecraftLauncher.Config downloadCfg = cfg;
            downloadCfg.versionId = versionId;
            MinecraftLauncher.prepare(downloadCfg, new MinecraftLauncher.Listener() {
                @Override
                public void onLog(String line) {
                    log(l, line);
                }

                @Override
                public void onStatus(String text) {
                    status(l, text);
                }

                @Override
                public void onProgress(long done, long total) {
                    if (l != null) {
                        l.onProgress(done, total);
                    }
                }
            }, cancel);
            report.steps.add(new Step("重新下载", true, "版本文件已就绪"));
        } catch (Exception e) {
            log(l, "重新下载失败：" + e.getMessage());
            // 换一个 Java 再试：有些版本对 Java 位数/版本很敏感
            try {
                JavaRuntime fallbackJava = JavaRuntime.current();
                if (fallbackJava != null) {
                    MinecraftLauncher.Config retryCfg = cfg;
                    retryCfg.javaPath = fallbackJava.path;
                    MinecraftLauncher.prepare(retryCfg, new MinecraftLauncher.Listener() {
                        @Override
                        public void onLog(String line) {
                            log(l, line);
                        }

                        @Override
                        public void onStatus(String text) {
                            status(l, text);
                        }

                        @Override
                        public void onProgress(long done, long total) {
                            if (l != null) {
                                l.onProgress(done, total);
                            }
                        }
                    }, cancel);
                    report.steps.add(new Step("重新下载", true,
                            "原 Java 失败，已改用 Java " + fallbackJava.major + " 重试成功"));
                } else {
                    report.steps.add(new Step("重新下载", false, brief(e.getMessage())));
                }
            } catch (Exception retry) {
                log(l, "改用当前 JVM 重试仍失败：" + retry.getMessage());
                report.steps.add(new Step("重新下载", false, brief(retry.getMessage())));
            }
        }

        // 3. 补全模组依赖
        try {
            String instance = config == null ? null : config.getInstanceDir(versionId);
            File instanceDir = Isolation.resolve(gameDir, versionId, instance,
                    config == null ? "full" : config.getIsolation());
            File modsDir = new File(instanceDir, "mods");
            if (modsDir.isDirectory() && Mods.list(modsDir) != null && !Mods.list(modsDir).isEmpty()) {
                status(l, "正在检查模组依赖…");
                String loader = Mods.loaderOf(gameDir, versionId);
                String mc = Mods.mcVersionOf(gameDir, versionId);
                Modrinth.Completion completion = Modrinth.completeDependencies(modsDir, loader, mc,
                        new Modrinth.Listener() {
                            @Override
                            public void onLog(String line) {
                                log(l, line);
                            }

                            @Override
                            public void onStatus(String text) {
                                status(l, text);
                            }
                        }, new HttpUtil.ProgressCallback() {
                            @Override
                            public void onProgress(long done, long total) {
                                if (l != null) {
                                    l.onProgress(done, total);
                                }
                            }
                        }, cancel);
                report.steps.add(new Step("模组依赖", true,
                        completion.installed.isEmpty() ? "依赖已齐全"
                                : "补装 " + completion.installed.size() + " 个前置"));
            } else {
                report.steps.add(new Step("模组依赖", true, "没有模组，跳过"));
            }
        } catch (Exception e) {
            report.steps.add(new Step("模组依赖", false, brief(e.getMessage())));
        }

        // 4. Java 版本修正（必要时自动下载）
        status(l, "正在检查 Java…");
        try {
            int required = Compatibility.requiredJava(gameDir, versionId);
            String configured = config == null ? cfg.javaPath : config.getJavaPath();
            JavaRuntime current = JavaRuntime.forVersion(configured, required);
            boolean bad = current == null
                    || (required > 0 && current.major < required)
                    || (Compatibility.strictJava(versionId) == 8 && current.major > 8);
            if (!bad) {
                report.steps.add(new Step("Java 版本", true,
                        "Java " + current.major + " 满足要求"));
            } else {
                JavaRuntime better = JavaRuntime.bestFor(required);
                if (better != null && better.major >= required
                        && !(Compatibility.strictJava(versionId) == 8 && better.major > 8)) {
                    if (config != null) {
                        config.setJavaPath(better.path);
                        config.save();
                        report.configChanged = true;
                    }
                    report.steps.add(new Step("Java 版本", true,
                            "已切换为 Java " + better.major + "（" + better.path + "）"));
                } else {
                    File downloaded = JavaDownloader.installed(required);
                    if (downloaded == null) {
                        status(l, "没有合适的 Java，正在下载 Java " + Math.max(8, required) + "…");
                        try {
                            downloaded = JavaDownloader.download(Math.max(8, required),
                                    new JavaDownloader.Listener() {
                                        @Override
                                        public void onStatus(String text) {
                                            status(l, text);
                                        }

                                        @Override
                                        public void onProgress(long done, long total) {
                                            if (l != null) {
                                                l.onProgress(done, total);
                                            }
                                        }

                                        @Override
                                        public void onLog(String line) {
                                            log(l, line);
                                        }
                                    }, cancel);
                        } catch (Exception e) {
                            log(l, "下载 Java 失败：" + e.getMessage());
                        }
                    }
                    if (downloaded != null) {
                        if (config != null) {
                            config.setJavaPath(downloaded.getAbsolutePath());
                            config.save();
                            report.configChanged = true;
                        }
                        report.steps.add(new Step("Java 版本", true,
                                "已下载并切换到 " + downloaded.getAbsolutePath()));
                    } else {
                        report.steps.add(new Step("Java 版本", false,
                                "需要 Java " + Math.max(8, required) + "，自动下载失败，请手动安装"));
                    }
                }
            }
        } catch (Exception e) {
            report.steps.add(new Step("Java 版本", false, brief(e.getMessage())));
        }

        // 5. 复检
        try {
            int required = Compatibility.requiredJava(gameDir, versionId);
            String configured = config == null ? cfg.javaPath : config.getJavaPath();
            report.compatibility = Compatibility.check(gameDir, versionId,
                    JavaRuntime.forVersion(configured, required),
                    config == null ? cfg.memoryMB : config.getMemoryMb());
        } catch (Exception ignored) {
            // 复检失败不影响修复结果
        }
        status(l, report.summary());
        return report;
    }

    /**
     * 版本 JSON 丢失时按版本 ID 的形状尝试重建。
     *
     * <ul>
     *   <li>{@code fabric-loader-<v>-<mc>} / {@code quilt-loader-<v>-<mc>} → 重装加载器；</li>
     *   <li>{@code <mc>-forge-<v>} / {@code <mc>-neoforge-<v>} → 重跑加载器安装；</li>
     *   <li>{@code <mc>-OptiFine_<type>_<patch>} → 重装 OptiFine；</li>
     *   <li>其它（整合包 ID、哈希 ID 等）无法推断 → 返回 null。</li>
     * </ul>
     *
     * @return 成功时的说明文字；无法重建时返回 null
     */
    /**
     * 按安装记录重建版本 JSON（整合包 / 组合版本）。
     *
     * <p>记录里写着当初的加载器版本目录（{@code loaderId}）。如果它还在，直接写一层
     * {@code inheritsFrom} 即可；不在就先按记录里的加载器类型/版本重装，再写 JSON。
     * 这样「版本 JSON 丢了」不再等于「整合包必须重装」。
     */
    static String rebuildFromRecord(File gameDir, String versionId, InstallRecord record,
                                    Listener l) {
        if (record == null || record.loaderId == null || record.loaderId.isEmpty()) {
            return null;
        }
        File parentJson = new File(new File(new File(gameDir, "versions"), record.loaderId),
                record.loaderId + ".json");
        if (!parentJson.isFile()) {
            ModLoaders.Type type = modLoaderType(record.loaderType);
            if (type == null) {
                log(l, "安装记录里的加载器类型无法识别：" + record.loaderType);
                return null;
            }
            try {
                status(l, "按安装记录重装 " + type.displayName + " " + record.loaderVersion);
                ModLoaders.Result result = ModLoaders.install(type, record.mc,
                        record.loaderVersion, gameDir, "", 8,
                        new ModLoaders.Listener() {
                            @Override
                            public void onLog(String line) {
                                log(l, line);
                            }

                            @Override
                            public void onStatus(String text) {
                                status(l, text);
                            }

                            @Override
                            public void onProgress(long done, long total) {
                            }
                        }, null, DownloadSources.OFFICIAL);
                record.loaderId = result.versionId;
                record.save(gameDir);
            } catch (Exception e) {
                log(l, "重装加载器失败：" + e.getMessage());
                return null;
            }
        }
        writeInheritedJson(gameDir, versionId, record.loaderId);
        return "已按安装记录重建（继承 " + record.loaderId + "）";
    }

    private static ModLoaders.Type modLoaderType(String id) {
        if (id == null) {
            return null;
        }
        String lower = id.toLowerCase(java.util.Locale.ROOT);
        if (lower.contains("neoforge")) {
            return ModLoaders.Type.NEOFORGE;
        }
        if (lower.contains("forge")) {
            return ModLoaders.Type.FORGE;
        }
        if (lower.contains("quilt")) {
            return ModLoaders.Type.QUILT;
        }
        if (lower.contains("fabric")) {
            return ModLoaders.Type.FABRIC;
        }
        return null;
    }

    /**
     * 按安装记录修补整合包环境：只补缺失/损坏的实例文件。
     *
     * <p>优先从缓存的原始整合包（{@code ~/.forgotten-melody/cache/packs/…}）里按路径取回，
     * 拿不到再交给模组依赖补全。用户自己加进 mods/ 的文件不会被动到。
     */
    private static void restorePackFiles(File gameDir, String versionId, InstallRecord record,
                                         Listener l, Report report) {
        File instanceDir = record.instanceDir(gameDir, versionId);
        if (instanceDir == null || !instanceDir.isDirectory()) {
            report.steps.add(new Step("整合包环境", false, "实例目录不存在：" + instanceDir));
            return;
        }
        List<InstallRecord.Entry> damaged = record.damaged(instanceDir);
        if (damaged.isEmpty()) {
            report.steps.add(new Step("整合包环境", true,
                    "记录里的 " + record.files.size() + " 个文件全部完好"));
            return;
        }
        log(l, "整合包环境有 " + damaged.size() + " 个文件缺失或损坏");
        File packFile = record.cachedPack();
        if (packFile == null) {
            report.steps.add(new Step("整合包环境", false,
                    "缺 " + damaged.size() + " 个文件，但原始整合包缓存已清理；"
                            + "请重新安装整合包以恢复"));
            return;
        }
        int restored = 0;
        int failed = 0;
        List<InstallRecord.Entry> needDownload = new ArrayList<InstallRecord.Entry>();
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(packFile)) {
            for (InstallRecord.Entry entry : damaged) {
                java.io.InputStream in = null;
                try {
                    File target = repairTarget(instanceDir, entry.path);
                    if (target == null) continue;
                    in = openEntry(zip, entry.path);
                    if (in == null) {
                        // 索引里下载来的 mods 不在整合包缓存里，记下来走网络补
                        if (entry.url != null && !entry.url.isEmpty()) {
                            needDownload.add(entry);
                        } else {
                            failed++;
                        }
                        continue;
                    }
                    File parent = target.getParentFile();
                    if (parent != null) {
                        parent.mkdirs();
                    }
                    java.io.OutputStream out = new java.io.FileOutputStream(target);
                    try {
                        byte[] buf = new byte[65536];
                        int n;
                        while ((n = in.read(buf)) > 0) {
                            out.write(buf, 0, n);
                        }
                    } finally {
                        out.close();
                    }
                    restored++;
                } catch (Exception e) {
                    failed++;
                } finally {
                    if (in != null) {
                        try {
                            in.close();
                        } catch (Exception ignored) {
                            // 忽略
                        }
                    }
                }
            }
        } catch (Exception e) {
            report.steps.add(new Step("整合包环境", false, brief(e.getMessage())));
            return;
        }
        int downloaded = downloadMissing(needDownload, instanceDir, l);
        restored += downloaded;
        failed += needDownload.size() - downloaded;
        report.steps.add(new Step("整合包环境", failed == 0,
                "已从缓存恢复 " + (restored - downloaded) + " 个文件"
                        + (downloaded > 0 ? "，重新下载 " + downloaded + " 个" : "")
                        + (failed > 0 ? "，失败 " + failed + " 个" : "")));
    }

    /** 旧安装记录也不能指定存档、归档、目录或重定向作为修复目标。 */
    static File repairTarget(File instanceDir, String relative) {
        if (relative == null || relative.isEmpty() || relative.startsWith("/")
                || relative.contains("\\") || relative.contains(":") || Modpack.protectedPackPath(relative)) return null;
        for (String part : relative.split("/", -1)) {
            if (part.isEmpty() || part.equals(".") || part.equals("..")) return null;
        }
        File target = new File(instanceDir, relative.replace('/', File.separatorChar));
        try {
            java.nio.file.Path path = target.toPath();
            return Modpack.safeDestination(instanceDir, target)
                    && (java.nio.file.Files.notExists(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                    || java.nio.file.Files.isRegularFile(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) ? target : null;
        } catch (java.io.IOException | java.nio.file.InvalidPathException e) {
            return null;
        }
    }

    /** 按安装记录里的地址重新下载缺失的索引文件（带 SHA-1 校验）。 */
    private static int downloadMissing(List<InstallRecord.Entry> entries, File instanceDir,
                                       Listener l) {
        if (entries == null || entries.isEmpty()) {
            return 0;
        }
        List<com.forgottenmelody.mc.BulkDownload.Item> items =
                new ArrayList<com.forgottenmelody.mc.BulkDownload.Item>();
        for (InstallRecord.Entry entry : entries) {
            File dest = repairTarget(instanceDir, entry.path);
            if (dest == null) continue;
            com.forgottenmelody.mc.BulkDownload.Item item =
                    new com.forgottenmelody.mc.BulkDownload.Item(entry.url, dest, entry.size,
                            entry.sha1);
            item.label = entry.path;
            // 老记录里可能是 edge.forgecdn.net（国内连不上）：补上 MCIM 镜像候选
            for (String candidate : com.forgottenmelody.mc.CurseForge
                    .candidatesForStoredUrl(entry.url)) {
                if (!candidate.equals(item.url)) {
                    item.candidates.add(candidate);
                }
            }
            items.add(item);
        }
        log(l, "从这里重新下载 " + items.size() + " 个缺失文件…");
        int ok = 0;
        try {
            com.forgottenmelody.mc.BulkDownload.fetch(items, 8,
                    new com.forgottenmelody.download.HttpUtil.ProgressCallback() {
                        @Override
                        public void onProgress(long done, long total) {
                        }
                    }, null);
            for (com.forgottenmelody.mc.BulkDownload.Item item : items) {
                if (item.dest != null && item.dest.isFile()
                        && (item.size <= 0 || item.dest.length() == item.size)) {
                    ok++;
                }
            }
        } catch (Exception e) {
            log(l, "重新下载失败：" + e.getMessage());
        }
        return ok;
    }

    /** 从整合包里按相对路径找条目（兼容 overrides/ 与 minecraft/ 前缀）。 */
    private static java.io.InputStream openEntry(java.util.zip.ZipFile zip, String path) {
        String[] candidates = {
                path,
                "overrides/" + path,
                "client-overrides/" + path,
                "minecraft/" + path,
                ".minecraft/" + path
        };
        for (String candidate : candidates) {
            java.util.zip.ZipEntry entry = zip.getEntry(candidate);
            if (entry != null && !entry.isDirectory()) {
                try {
                    return zip.getInputStream(entry);
                } catch (Exception ignored) {
                    // 试下一个
                }
            }
        }
        return null;
    }

    static String rebuildVersionJson(MinecraftLauncher.Config cfg, File gameDir, String versionId,
                                     Listener l, HttpUtil.CancelCheck cancel) {
        try {
            String lower = versionId.toLowerCase();
            String mc = null;
            ModLoaders.Type type = null;
            String loader = "";
            // 1) 优先用安装时写入的元数据（最可靠，兼容各种 ID 命名）
            String[] meta = Paths.readVersionMeta(gameDir, versionId);
            if (meta != null && ("pack".equals(meta[0]) || "combo".equals(meta[0]))) {
                // 整合包/组合版本：JSON 只是一层 inheritsFrom，按记录的加载器版本重建即可
                String parent = meta[2];
                File parentJson = new File(new File(new File(gameDir, "versions"), parent),
                        parent + ".json");
                if (!parentJson.isFile()) {
                    String rebuiltParent = rebuildVersionJson(cfg, gameDir, parent, l, cancel);
                    if (rebuiltParent == null && !parentJson.isFile()) {
                        log(l, "加载器父版本也丢失，无法重建：" + parent);
                        return null;
                    }
                }
                writeInheritedJson(gameDir, versionId, parent);
                return "已按 " + parent + " 重建整合包版本 JSON";
            }
            if (meta != null) {
                type = "fabric".equals(meta[0]) ? ModLoaders.Type.FABRIC
                        : "quilt".equals(meta[0]) ? ModLoaders.Type.QUILT
                        : "forge".equals(meta[0]) ? ModLoaders.Type.FORGE
                        : "neoforge".equals(meta[0]) ? ModLoaders.Type.NEOFORGE : null;
                if (type != null) {
                    mc = meta[1];
                    loader = meta[2];
                }
            }
            // 2) 没有元数据时按 ID 形状推断（含 1.7.10/1.8.9 的旧版 Forge 命名）
            if (type == null && (lower.startsWith("fabric-loader-")
                    || lower.startsWith("quilt-loader-"))) {
                type = lower.startsWith("fabric-loader-") ? ModLoaders.Type.FABRIC
                        : ModLoaders.Type.QUILT;
                String prefix = lower.startsWith("fabric-loader-") ? "fabric-loader-"
                        : "quilt-loader-";
                String rest = versionId.substring(prefix.length());
                int dash = rest.indexOf('-');
                if (dash <= 0) {
                    return null;
                }
                loader = rest.substring(0, dash);
                mc = rest.substring(dash + 1);
            } else if (type == null && (lower.contains("-forge") || lower.contains("-neoforge"))) {
                boolean neo = lower.contains("-neoforge");
                type = neo ? ModLoaders.Type.NEOFORGE : ModLoaders.Type.FORGE;
                int at = neo ? lower.indexOf("-neoforge") : lower.indexOf("-forge");
                mc = versionId.substring(0, at);
                String rest = versionId.substring(at + (neo ? "-neoforge".length()
                        : "-forge".length()));
                if (rest.startsWith("-")) {
                    rest = rest.substring(1);
                }
                // 旧版命名会带上前后的 MC 版本：forge1.8.9-11.15.1.2318-1.8.9
                if (rest.startsWith(mc + "-")) {
                    rest = rest.substring(mc.length() + 1);
                }
                if (rest.endsWith("-" + mc)) {
                    rest = rest.substring(0, rest.length() - mc.length() - 1);
                }
                loader = rest;
            } else if (type == null && lower.contains("-optifine_")) {
                int at = lower.indexOf("-optifine_");
                mc = versionId.substring(0, at);
                String label = versionId.substring(at + "-optifine_".length());
                java.util.List<OptiFine.Release> releases = OptiFine.releases(mc);
                OptiFine.Release release = OptiFine.byLabel(releases, label);
                if (release == null) {
                    return null;
                }
                OptiFine.install(gameDir, mc, release, cfg.javaPath, new OptiFine.Listener() {
                    @Override
                    public void onLog(String line) {
                        log(l, line);
                    }

                    @Override
                    public void onStatus(String text) {
                        status(l, text);
                    }

                    @Override
                    public void onProgress(long done, long total) {
                        if (l != null) {
                            l.onProgress(done, total);
                        }
                    }
                }, cancel);
                return "已用 OptiFine 安装器重建 " + versionId;
            }
            if (type == null || mc == null || mc.isEmpty()) {
                return null;
            }
            if (!new File(new File(new File(gameDir, "versions"), mc), mc + ".json").isFile()) {
                // 基版缺失：先补基版，加载器安装也能继续
                MinecraftLauncher.Config baseCfg = cfg;
                baseCfg.versionId = mc;
                MinecraftLauncher.prepare(baseCfg, new MinecraftLauncher.Listener() {
                    @Override
                    public void onLog(String line) {
                        log(l, line);
                    }

                    @Override
                    public void onStatus(String text) {
                        status(l, text);
                    }

                    @Override
                    public void onProgress(long done, long total) {
                        if (l != null) {
                            l.onProgress(done, total);
                        }
                    }
                }, cancel);
            }
            status(l, "正在重装 " + type.displayName + " " + loader + "…");
            ModLoaders.install(type, mc, loader, gameDir, cfg.javaPath, cfg.segments,
                    new ModLoaders.Listener() {
                        @Override
                        public void onLog(String line) {
                            log(l, line);
                        }

                        @Override
                        public void onStatus(String text) {
                            status(l, text);
                        }

                        @Override
                        public void onProgress(long done, long total) {
                            if (l != null) {
                                l.onProgress(done, total);
                            }
                        }
                    }, cancel, cfg.source);
            return "已重装 " + type.displayName + " " + loader + "（" + mc + "）";
        } catch (Exception e) {
            log(l, "重建版本 JSON 失败：" + e.getMessage());
            return null;
        }
    }

    /** 写一个只含 inheritsFrom 的版本 JSON（整合包/组合版本修复用）。 */
    static void writeInheritedJson(File gameDir, String versionId, String parentId) {
        try {
            java.io.File dir = new java.io.File(new java.io.File(gameDir, "versions"), versionId);
            dir.mkdirs();
            java.util.Map<String, Object> m = new java.util.LinkedHashMap<String, Object>();
            m.put("id", versionId);
            m.put("inheritsFrom", parentId);
            m.put("type", "release");
            m.put("releaseTime", new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX")
                    .format(new java.util.Date()));
            com.forgottenmelody.util.Text.write(new java.io.File(dir, versionId + ".json"),
                    com.forgottenmelody.util.Json.stringify(m));
        } catch (Exception ignored) {
            // 写入失败会在后续 prepare 中体现
        }
    }

    private static void status(Listener l, String text) {
        if (l != null) {
            l.onStatus(text);
        }
    }

    private static void log(Listener l, String line) {
        if (l != null && line != null) {
            l.onLog(line);
        }
    }

    private static String brief(String msg) {
        if (msg == null) {
            return "";
        }
        String s = msg.replace('\n', ' ').trim();
        return s.length() > 160 ? s.substring(0, 160) + "…" : s;
    }
}
