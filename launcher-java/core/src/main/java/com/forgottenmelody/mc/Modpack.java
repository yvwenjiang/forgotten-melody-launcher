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
import com.forgottenmelody.util.Digest;
import com.forgottenmelody.util.Json;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 整合包安装：支持多种公开格式，统一装成「独立实例 + 独立版本」。
 *
 * <table>
 *   <caption>支持的格式</caption>
 *   <tr><th>格式</th><th>识别文件</th><th>说明</th></tr>
 *   <tr><td>Modrinth</td><td>{@code modrinth.index.json}</td><td>按清单下载文件</td></tr>
 *   <tr><td>MultiMC / Prism</td><td>{@code mmc-pack.json}</td>
 *       <td>组件表给出 MC 与加载器，模组等文件已打包在 zip 内</td></tr>
 *   <tr><td>CurseForge</td><td>{@code manifest.json}</td>
 *       <td>需要用户自备 API Key 才能把 fileID 换成下载地址</td></tr>
 *   <tr><td>纯压缩包</td><td>含 {@code mods/} / {@code .minecraft/}</td>
 *       <td>直接解压到实例目录，基础版本沿用当前选中版本</td></tr>
 * </table>
 *
 * <p>所有格式都会：补齐基础 Minecraft 版本 →（可选）安装加载器 → 生成
 * {@code versions/<包名>-<版本>/}（{@code inheritsFrom} 指向加载器版本）→
 * 把文件放进 {@code instances/<包名>-<版本>/}，启动时 {@code --gameDir} 指向该目录，
 * 因此不同整合包的 mods/config/存档互不干扰。
 */
public final class Modpack {

    /** 整合包格式。 */
    public enum Format {
        MODRINTH("Modrinth"),
        MULTIMC("MultiMC / Prism"),
        CURSEFORGE("CurseForge"),
        PLAIN("压缩包");

        public final String label;

        Format(String label) {
            this.label = label;
        }
    }

    /** 安装结果。 */
    public static final class Result {
        public Format format = Format.PLAIN;
        public String packId;
        public String packName;
        public String packVersion;
        public String mcVersion;
        public String loaderName;
        public String loaderVersionId;
        public File instanceDir;
        public int files;
        public long bytes;
        /** 索引文件路径 -> 下载地址（修补时据此重新下载缺失文件）。 */
        public final java.util.Map<String, String> fileUrls =
                new java.util.LinkedHashMap<String, String>();

        public String summary() {
            return packName + " " + packVersion + "（" + format.label + " · " + mcVersion + " + "
                    + loaderName + "，共 " + files + " 个文件）";
        }
    }

    /** 进度回调。 */
    public interface Listener {
        void onLog(String line);

        void onStatus(String status);

        void onProgress(long done, long total);
    }

    private Modpack() {
    }

    /** 兼容旧调用：不提供 CurseForge Key、没有回退版本。 */
    public static Result install(File packFile, File gameDir, String javaPath, int segments,
                                 DownloadSource source, Listener l, HttpUtil.CancelCheck cancel)
            throws Exception {
        return install(packFile, gameDir, javaPath, segments, source, null, null, l, cancel);
    }

    /**
     * 安装整合包（自动识别格式）。
     *
     * @param curseForgeKey  CurseForge API Key（仅 CurseForge 包需要）
     * @param fallbackVersion 纯压缩包无法推断 MC 版本时使用的版本；null 表示用最新已安装版本
     */
    public static Result install(File packFile, File gameDir, String javaPath, int segments,
                                 DownloadSource source, String curseForgeKey, String fallbackVersion,
                                 Listener l, HttpUtil.CancelCheck cancel) throws Exception {
        if (packFile == null || !packFile.isFile()) {
            throw new IOException("整合包文件不存在");
        }
        ZipFile zip = new ZipFile(packFile);
        try {
            Format format = detect(zip);
            java.util.Set<String> beforeIds = Paths.versionIds(gameDir);
            Result result = new Result();
            result.format = format;
            switch (format) {
                case MODRINTH:
                    installModrinth(zip, packFile, gameDir, javaPath, segments, source, result, l, cancel);
                    break;
                case MULTIMC:
                    installMultiMc(zip, packFile, gameDir, javaPath, segments, source, result, l, cancel);
                    break;
                case CURSEFORGE:
                    installCurseForge(zip, packFile, gameDir, javaPath, segments, source,
                            curseForgeKey, result, l, cancel);
                    break;
                default:
                    installPlain(zip, packFile, gameDir, javaPath, segments, source,
                            fallbackVersion, result, l, cancel);
                    break;
            }
            // 记录整合包的基版/加载器，供版本 JSON 丢失时自动重建
            Paths.writeVersionMeta(gameDir, result.packId, "pack", result.mcVersion,
                    result.loaderVersionId);
            writeInstallRecord(gameDir, packFile, result, l);
            // 整合包安装时会先补基版、再装加载器；这些中间版本不在列表里显示，
            // 只保留整合包自己的版本（文件保留供 inheritsFrom 使用）。
            for (String id : Paths.versionIds(gameDir)) {
                if (!id.equals(result.packId) && !beforeIds.contains(id)) {
                    Paths.markIntermediate(gameDir, id);
                    log(l, "已隐藏中间版本（文件保留）：" + id);
                }
            }
            log(l, "完成：" + result.summary() + "，版本 ID " + result.packId);
            return result;
        } finally {
            try {
                zip.close();
            } catch (IOException ignored) {
                // 忽略。
            }
        }
    }

    /**
     * 写「安装记录」：这份记录是修补整合包/加载器环境的依据。
     *
     * <p>包含：格式、加载器类型与版本、整合包名/版本、原始整合包文件的 SHA-1 与缓存副本，
     * 以及实例里每个文件的相对路径 + 大小 + SHA-1。修补时据此只补缺失/损坏的文件，
     * 不会把用户自己加的模组或改过的配置覆盖掉。
     */
    private static void writeInstallRecord(File gameDir, File packFile, Result result, Listener l) {
        try {
            InstallRecord record = InstallRecord.create(result.packId, "pack", result.mcVersion);
            record.packId = result.packId;
            record.packName = result.packName;
            record.packVersion = result.packVersion;
            record.packFormat = result.format == null ? "" : result.format.name();
            record.loaderId = result.loaderVersionId == null ? "" : result.loaderVersionId;
            String[] loaderMeta = Paths.readVersionMeta(gameDir, record.loaderId);
            // 加载器类型/版本从加载器版本 ID 推断（1.20.1-forge-47.2.0 / fabric-loader-…）
            record.loaderType = Mods.loaderOf(record.loaderId) == null
                    ? "" : Mods.loaderOf(record.loaderId);
            record.loaderVersion = loaderVersionOf(record.loaderId, record.loaderType,
                    record.mc);
            if (result.loaderName != null && record.loaderType.isEmpty()) {
                record.kind = "pack";
            }
            record.packSha1 = com.forgottenmelody.util.Digest.sha1(packFile);
            record.packCache = InstallRecord.cachePack(packFile, result.packId);
            // 实例文件清单（只记 mods/config 等用户可见的东西，跳过日志与存档）
            if (result.instanceDir != null && result.instanceDir.isDirectory()) {
                collectInstanceFiles(result.instanceDir, result.instanceDir, record, 0, l);
            }
            // 索引里下载来的文件：记下地址，修补时可以重新下载（缓存里只有 overrides）
            for (java.util.Map.Entry<String, String> e : result.fileUrls.entrySet()) {
                record.setFileUrl(e.getKey(), e.getValue());
            }
            record.save(gameDir);
            log(l, "已写入安装记录：" + record.summary());
        } catch (Exception e) {
            log(l, "安装记录写入失败（不影响安装）：" + e.getMessage());
        }
    }

    /** 相对路径（用 / 分隔），不在实例目录内返回 null。 */
    private static String relativePath(File base, File file) {
        if (base == null || file == null) {
            return null;
        }
        String basePath = base.getAbsolutePath();
        String filePath = file.getAbsolutePath();
        if (!filePath.startsWith(basePath + File.separator)) {
            return null;
        }
        return filePath.substring(basePath.length() + 1).replace(File.separatorChar, '/');
    }

    /** 递归收集实例文件（跳过 logs/saves/crash-reports 等运行期目录）。 */
    private static void collectInstanceFiles(File root, File dir, InstallRecord record,
                                             int depth, Listener l) {
        if (dir == null || depth > 6 || record.files.size() > 4000) {
            return;
        }
        File[] children = dir.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            String name = child.getName().toLowerCase(java.util.Locale.ROOT);
            if (child.isDirectory()) {
                if (name.equals("logs") || name.equals("saves") || name.equals("crash-reports")
                        || name.equals("screenshots") || name.equals("debug")
                        || name.equals(".cache")) {
                    continue;
                }
                collectInstanceFiles(root, child, record, depth + 1, l);
            } else if (child.isFile() && child.length() > 0
                    && (name.endsWith(".jar") || name.endsWith(".json")
                    || name.endsWith(".toml") || name.endsWith(".cfg")
                    || name.endsWith(".properties") || name.endsWith(".zip")
                    || name.endsWith(".mrpack") || name.endsWith(".txt"))) {
                record.addFile(root, child, null);
            }
        }
    }

    /**
     * 从加载器版本 ID 里取出加载器版本号。
     *
     * <p>覆盖三种写法：{@code fabric-loader-0.15.11-1.20.1[-2]}、
     * {@code 1.20.1-forge-47.2.0}、{@code 1.20.1-Forge10.13.4.1614-1.7.10}（旧版）、
     * {@code neoforge-21.1.80}。
     */
    static String loaderVersionOf(String loaderId, String loaderType, String mc) {
        if (loaderId == null || loaderId.isEmpty() || loaderType == null || loaderType.isEmpty()) {
            return "";
        }
        String lower = loaderId.toLowerCase(java.util.Locale.ROOT);
        String rest = "";
        if ("fabric".equals(loaderType) || "quilt".equals(loaderType)) {
            int at = lower.indexOf("loader-");
            if (at < 0) {
                return "";
            }
            rest = loaderId.substring(at + "loader-".length());
        } else {
            int at = lower.indexOf(loaderType);
            if (at < 0) {
                return "";
            }
            rest = loaderId.substring(at + loaderType.length());
            while (rest.startsWith("-")) {
                rest = rest.substring(1);
            }
        }
        // 去掉重复安装的 -2 / -3 后缀
        rest = rest.replaceAll("-\\d{1,3}$", "");
        // 去掉 Minecraft 版本后缀（旧版 Forge 是 <loader>-<mc>）
        if (mc != null && !mc.isEmpty() && rest.endsWith("-" + mc)) {
            rest = rest.substring(0, rest.length() - mc.length() - 1);
        }
        // fabric: 0.15.11-1.20.1 → 0.15.11（去掉尾部 mc）
        if (("fabric".equals(loaderType) || "quilt".equals(loaderType)) && mc != null
                && !mc.isEmpty() && rest.endsWith(mc)) {
            rest = rest.substring(0, rest.length() - mc.length());
            while (rest.endsWith("-")) {
                rest = rest.substring(0, rest.length() - 1);
            }
        }
        return rest;
    }

    /**
     * 找出「可以继续安装」的同名实例：{@code baseId} 或 {@code baseId-N} 中，
     * 没有安装记录（上次装到一半就断了），或者记录里的文件有缺失/损坏的那个。
     *
     * @return 可续装的实例 ID；没有返回 null
     */
    private static String resumableInstance(File gameDir, File versionsDir, File instancesRoot,
                                            String baseId, java.util.Set<String> archived) {
        java.util.List<String> candidates = new java.util.ArrayList<String>();
        if (new File(versionsDir, baseId).isDirectory()
                || new File(instancesRoot, baseId).isDirectory()) {
            candidates.add(baseId);
        }
        File[] dirs = instancesRoot.listFiles();
        if (dirs != null) {
            String prefix = baseId + "-";
            for (File dir : dirs) {
                String name = dir.getName();
                if (name.startsWith(prefix) && name.length() > prefix.length()
                        && name.substring(prefix.length()).matches("\\d+")) {
                    candidates.add(name);
                }
            }
        }
        String best = null;
        int bestFiles = -1;
        for (String id : candidates) {
            if (archived.contains(id.toLowerCase(java.util.Locale.ROOT))) continue;
            File instanceDir = new File(instancesRoot, id);
            InstallRecord record = InstallRecord.read(gameDir, id);
            // 只有「没装完」才续装：没有安装记录（装到一半崩了），或记录里有文件缺失/损坏。
            // 已经装完整的实例再次安装 → 新建一份（文件从旧实例**复制**，不共享、不链接）。
            boolean resumable = record == null
                    || (!record.files.isEmpty() && !record.damaged(instanceDir).isEmpty());
            if (!resumable) {
                continue;
            }
            // 多个半成品时选「文件最多」的那个，尽量接着进度最靠前的继续
            int files = countFiles(instanceDir);
            if (files > bestFiles) {
                best = id;
                bestFiles = files;
            }
        }
        return best;
    }

    /** 实例 ID 去掉重复安装的 -2/-3 后缀（用于找同一整合包的其它实例）。 */
    /** 用户在安装面板填写的实例名（可空）：同时作为版本 ID 与实例文件夹名。 */
    private static volatile String instanceNameOverride;

    /** 设置本次安装的实例名（空/null 表示用整合包自带名字）。 */
    public static void setInstanceNameOverride(String name) {
        instanceNameOverride = name == null || name.trim().isEmpty() ? null : name.trim();
    }

    public static String baseIdOf(String packId) {
        if (packId == null) {
            return "";
        }
        String base = packId;
        while (base.matches(".*-\\d{1,3}")) {
            base = base.substring(0, base.lastIndexOf('-'));
        }
        return base;
    }

    private static int countFiles(File dir) {
        File[] files = dir == null ? null : dir.listFiles();
        if (files == null) {
            return 0;
        }
        int count = 0;
        for (File file : files) {
            count += file.isDirectory() ? countFiles(file) : 1;
        }
        return count;
    }

    /**
     * 从「同一整合包的其它实例」里复用已下载的文件（硬链接，跨盘退回复制）。
     *
     * <p>典型场景：上次安装断在 116/129，用户重试时不必再下这 116 个文件——
     * 它们就在旁边的同名实例里。用 SHA-1/大小校验后才复用，不会把坏文件带进来。
     *
     * @return 复用的文件数
     */
    static int reuseFromSiblingInstances(List<BulkDownload.Item> items, File instanceDir,
                                         String baseId, Listener l) {
        if (items == null || items.isEmpty() || instanceDir == null) {
            return 0;
        }
        File root = Paths.instances();
        File[] dirs = root.listFiles();
        if (dirs == null) {
            return 0;
        }
        List<File> siblings = new ArrayList<File>();
        for (File dir : dirs) {
            if (!dir.isDirectory() || dir.equals(instanceDir)) {
                continue;
            }
            String name = dir.getName();
            if (name.equals(baseId) || name.startsWith(baseId + "-")) {
                siblings.add(dir);
            }
        }
        if (siblings.isEmpty()) {
            return 0;
        }
        int reused = 0;
        for (BulkDownload.Item item : items) {
            if (BulkDownload.isComplete(item)) {
                continue;
            }
            String relative;
            try {
                relative = instanceDir.toPath().relativize(item.dest.toPath()).toString();
            } catch (Exception e) {
                continue;
            }
            for (File sibling : siblings) {
                File candidate = new File(sibling, relative);
                if (!candidate.isFile() || candidate.length() == 0) {
                    continue;
                }
                if (item.size > 0 && candidate.length() != item.size) {
                    continue;
                }
                if (item.sha1 != null && !item.sha1.isEmpty()) {
                    String sha1 = com.forgottenmelody.util.Digest.sha1(candidate);
                    if (sha1 == null || !sha1.equalsIgnoreCase(item.sha1)) {
                        continue;
                    }
                }
                if (!FileOps.place(candidate, item.dest)) {
                    continue;
                }
                reused++;
                break;
            }
        }
        if (reused > 0) {
            log(l, "从同一整合包的其它实例复用 " + reused + " 个已下载文件（未联网）");
        }
        return reused;
    }

    /**
     * 带重试的批量下载：先容错并行下载，再对失败/缺失的文件补两轮。
     *
     * <p>整合包动辄一两百个文件，任何单个文件 404/超时都会让整包失败（用户只能重装，
     * 生成一堆 -2/-3 半成品）。这里改成「失败不中断、收尾补齐」，尽量一次装完。
     */
    static void fetchWithRetry(List<BulkDownload.Item> items, int threads,
                               HttpUtil.ProgressCallback progress, HttpUtil.CancelCheck cancel,
                               BulkDownload.FileListener fileListener, Listener l) throws Exception {
        if (items == null || items.isEmpty()) {
            return;
        }
        java.util.List<String> failures = new java.util.ArrayList<String>();
        BulkDownload.fetchTolerant(items, threads, progress, cancel, fileListener, failures);
        for (int round = 1; round <= 2; round++) {
            java.util.List<BulkDownload.Item> retry = new java.util.ArrayList<BulkDownload.Item>();
            for (BulkDownload.Item item : items) {
                if (!BulkDownload.isComplete(item)) {
                    retry.add(item);
                }
            }
            if (retry.isEmpty()) {
                return;
            }
            if (cancel != null && cancel.isCancelled()) {
                throw new IOException("已取消安装");
            }
            log(l, "有 " + retry.size() + " 个文件未完成，第 " + round + " 轮重试…");
            status(l, "补下 " + retry.size() + " 个文件（第 " + round + " 轮）…");
            Thread.sleep(600L * round);
            BulkDownload.fetchTolerant(retry, Math.max(4, threads / 2), progress, cancel,
                    fileListener, failures);
        }
        java.util.List<String> missing = new java.util.ArrayList<String>();
        for (BulkDownload.Item item : items) {
            if (!BulkDownload.isComplete(item)) {
                missing.add(item.label == null ? item.dest.getName() : item.label);
                if (missing.size() >= 5) {
                    break;
                }
            }
        }
        if (!missing.isEmpty()) {
            throw new IOException("仍有 " + missing.size() + " 个以上文件下载失败（"
                    + String.join("、", missing) + "）。已下载的部分会保留，"
                    + "重新点「安装」会从上次未完成的地方继续，不会新建实例。");
        }
    }

    /** 识别格式（按优先级：Modrinth → MultiMC → CurseForge → 纯压缩包）。 */
    static Format detect(ZipFile zip) {
        if (zip.getEntry("modrinth.index.json") != null) {
            return Format.MODRINTH;
        }
        if (zip.getEntry("mmc-pack.json") != null) {
            return Format.MULTIMC;
        }
        if (zip.getEntry("manifest.json") != null) {
            return Format.CURSEFORGE;
        }
        return Format.PLAIN;
    }

    // ---------------------------------------------------------------- Modrinth

    private static void installModrinth(ZipFile zip, File packFile, File gameDir, String javaPath,
                                        int segments, DownloadSource source, Result result,
                                        Listener l, HttpUtil.CancelCheck cancel) throws Exception {
        Map<String, Object> index = Json.obj(Json.parse(readText(zip, "modrinth.index.json")));
        if (index == null) {
            throw new IOException("modrinth.index.json 解析失败");
        }
        result.packName = Json.str(index.get("name"), "整合包");
        result.packVersion = Json.str(index.get("versionId"), "1.0");
        Map<String, Object> deps = Json.obj(index.get("dependencies"));
        result.mcVersion = deps == null ? null : Json.str(deps.get("minecraft"));
        if (result.mcVersion == null || result.mcVersion.isEmpty()) {
            throw new IOException("整合包没有声明 Minecraft 版本");
        }
        String loaderKey = null;
        String loaderVersion = null;
        if (deps != null) {
            for (String key : new String[]{"fabric-loader", "quilt-loader", "forge", "neoforge"}) {
                String v = Json.str(deps.get(key));
                if (v != null && !v.isEmpty()) {
                    loaderKey = key;
                    loaderVersion = v;
                    break;
                }
            }
        }
        ModLoaders.Type type = loaderType(loaderKey);
        result.loaderName = type == null ? "原版" : type.displayName;
        prepareInstance(gameDir, result, null, l);
        log(l, "整合包：" + result.summary());

        prepareBase(gameDir, javaPath, segments, source, result, l, cancel);
        result.loaderVersionId = ensureLoader(type, loaderVersion, gameDir, javaPath, segments,
                source, result, l, cancel);
        writeVersionJson(gameDir, result.packId, result.loaderVersionId);

        List<Object> files = Json.list(index.get("files"));
        if (files != null) {
            List<BulkDownload.Item> items = new ArrayList<BulkDownload.Item>();
            Map<BulkDownload.Item, String> cacheCandidates = new LinkedHashMap<BulkDownload.Item, String>();
            int cacheHits = 0;
            for (Object o : files) {
                Map<String, Object> fm = Json.obj(o);
                if (fm == null) {
                    continue;
                }
                String path = Json.str(fm.get("path"), "");
                if (path.isEmpty() || path.startsWith("/") || path.contains("..") || path.contains("\\")
                        || path.contains(":") || protectedPackPath(path)) continue;
                Map<String, Object> env = Json.obj(fm.get("env"));
                if (env != null && "unsupported".equals(Json.str(env.get("client")))) {
                    continue;
                }
                List<Object> downloads = Json.list(fm.get("downloads"));
                if (downloads == null || downloads.isEmpty()) {
                    continue;
                }
                Map<String, Object> hashes = Json.obj(fm.get("hashes"));
                String sha1 = hashes == null ? "" : Json.str(hashes.get("sha1"), "");
                long size = Json.lng(fm.get("fileSize"), 0);
                File dest = new File(result.instanceDir, path.replace('/', File.separatorChar));
                BulkDownload.Item item = new BulkDownload.Item(String.valueOf(downloads.get(0)),
                        dest, size, sha1);
                if (!safeDestination(result.instanceDir, dest)) {
                    throw new IOException("整合包目标含联接或重定向：" + path);
                }
                item.label = path;
                String sha512 = hashes == null ? "" : Json.str(hashes.get("sha512"), "");
                if (ContentStore.key(sha512, size) != null && ContentStore.target(result.instanceDir, dest) != null) {
                    if (ContentStore.restore(result.instanceDir, item, sha512)) cacheHits++;
                    else cacheCandidates.put(item, sha512);
                }
                items.add(item);
            }
            if (cacheHits > 0) log(l, "从内容缓存复制 " + cacheHits + " 个已校验文件（未下载）");
            status(l, "正在并行下载 " + items.size() + " 个文件…");
            fetchWithRetry(items, downloadThreads(segments), new HttpUtil.ProgressCallback() {
                @Override
                public void onProgress(long done, long total) {
                    progress(l, done, total);
                }
            }, cancel, new BulkDownload.FileListener() {
                @Override
                public void onFile(String name, long filesDone, long filesTotal) {
                    status(l, "下载整合包文件 " + filesDone + "/" + filesTotal + "：" + name);
                }
            }, l);
            for (BulkDownload.Item item : items) {
                result.files++;
                result.bytes += item.dest.length();
                if (item.url != null && !item.url.isEmpty() && item.dest != null) {
                    String rel = relativePath(result.instanceDir, item.dest);
                    if (rel != null) {
                        result.fileUrls.put(rel, item.url);
                    }
                }
            }
            for (Map.Entry<BulkDownload.Item, String> entry : cacheCandidates.entrySet()) {
                ContentStore.remember(result.instanceDir, entry.getKey(), entry.getValue());
            }
        }
        result.files += extractPrefix(zip, "overrides/", result.instanceDir, l);
        result.files += extractPrefix(zip, "client-overrides/", result.instanceDir, l);
    }

    // ---------------------------------------------------------------- MultiMC / Prism

    private static void installMultiMc(ZipFile zip, File packFile, File gameDir, String javaPath,
                                       int segments, DownloadSource source, Result result,
                                       Listener l, HttpUtil.CancelCheck cancel) throws Exception {
        Map<String, Object> pack = Json.obj(Json.parse(readText(zip, "mmc-pack.json")));
        if (pack == null) {
            throw new IOException("mmc-pack.json 解析失败");
        }
        result.packName = instanceName(zip, packFile);
        result.packVersion = "1.0";
        ModLoaders.Type type = null;
        String loaderVersion = null;
        List<Object> components = Json.list(pack.get("components"));
        if (components != null) {
            for (Object o : components) {
                Map<String, Object> c = Json.obj(o);
                if (c == null) {
                    continue;
                }
                String uid = Json.str(c.get("uid"), "");
                String version = Json.str(c.get("version"), "");
                if ("net.minecraft".equals(uid)) {
                    result.mcVersion = version;
                } else if ("net.fabricmc.fabric-loader".equals(uid)) {
                    type = ModLoaders.Type.FABRIC;
                    loaderVersion = version;
                } else if ("org.quiltmc.quilt-loader".equals(uid)) {
                    type = ModLoaders.Type.QUILT;
                    loaderVersion = version;
                } else if ("net.minecraftforge".equals(uid)) {
                    type = ModLoaders.Type.FORGE;
                    loaderVersion = version;
                } else if ("net.neoforged".equals(uid)) {
                    type = ModLoaders.Type.NEOFORGE;
                    loaderVersion = version;
                }
            }
        }
        if (result.mcVersion == null || result.mcVersion.isEmpty()) {
            throw new IOException("mmc-pack.json 没有 net.minecraft 组件，无法确定版本");
        }
        result.loaderName = type == null ? "原版" : type.displayName;
        prepareInstance(gameDir, result, null, l);
        log(l, "整合包：" + result.summary());

        prepareBase(gameDir, javaPath, segments, source, result, l, cancel);
        result.loaderVersionId = ensureLoader(type, loaderVersion, gameDir, javaPath, segments,
                source, result, l, cancel);
        writeVersionJson(gameDir, result.packId, result.loaderVersionId);

        // Prism 把游戏文件放在 minecraft/；旧版 MultiMC 放在 .minecraft/
        int extracted = extractPrefix(zip, "minecraft/", result.instanceDir, l);
        extracted += extractPrefix(zip, ".minecraft/", result.instanceDir, l);
        extracted += extractPrefix(zip, "overrides/", result.instanceDir, l);
        if (extracted == 0) {
            // 少数导出包直接把 mods/ 放在根目录
            extracted += extractPrefix(zip, "mods/", new File(result.instanceDir, "mods"), l);
            extracted += extractPrefix(zip, "config/", new File(result.instanceDir, "config"), l);
        }
        result.files = extracted;
        log(l, "已解压实例文件：" + extracted + " 个");
    }

    /** 从 {@code instance.cfg} 读取 name=，否则用文件名。 */
    private static String instanceName(ZipFile zip, File packFile) {
        String cfg = readText(zip, "instance.cfg");
        if (cfg != null) {
            for (String line : cfg.split("\\r?\\n")) {
                String trimmed = line.trim();
                if (trimmed.startsWith("name=")) {
                    String name = trimmed.substring(5).trim();
                    if (!name.isEmpty()) {
                        return name;
                    }
                }
            }
        }
        String file = packFile.getName();
        int dot = file.lastIndexOf('.');
        return dot > 0 ? file.substring(0, dot) : file;
    }

    // ---------------------------------------------------------------- CurseForge

    private static void installCurseForge(ZipFile zip, File packFile, File gameDir, String javaPath,
                                          int segments, DownloadSource source, String apiKey,
                                          Result result, Listener l, HttpUtil.CancelCheck cancel)
            throws Exception {
        Map<String, Object> manifest = Json.obj(Json.parse(readText(zip, "manifest.json")));
        if (manifest == null) {
            throw new IOException("manifest.json 解析失败");
        }
        result.packName = Json.str(manifest.get("name"), "CurseForge 整合包");
        result.packVersion = Json.str(manifest.get("version"), "1.0");
        Map<String, Object> mc = Json.obj(manifest.get("minecraft"));
        result.mcVersion = mc == null ? null : Json.str(mc.get("version"));
        if (result.mcVersion == null || result.mcVersion.isEmpty()) {
            throw new IOException("manifest.json 没有 minecraft.version");
        }
        ModLoaders.Type type = null;
        String loaderVersion = null;
        List<Object> loaders = mc == null ? null : Json.list(mc.get("modLoaders"));
        if (loaders != null) {
            for (Object o : loaders) {
                Map<String, Object> lm = Json.obj(o);
                String id = lm == null ? null : Json.str(lm.get("id"));
                if (id == null || id.isEmpty()) {
                    continue;
                }
                if (id.startsWith("forge-")) {
                    type = ModLoaders.Type.FORGE;
                    loaderVersion = id.substring(6);
                } else if (id.startsWith("neoforge-")) {
                    type = ModLoaders.Type.NEOFORGE;
                    loaderVersion = id.substring(9);
                } else if (id.startsWith("fabric-")) {
                    type = ModLoaders.Type.FABRIC;
                    loaderVersion = id.substring(7);
                } else if (id.startsWith("quilt-")) {
                    type = ModLoaders.Type.QUILT;
                    loaderVersion = id.substring(6);
                } else {
                    continue;
                }
                if (Boolean.TRUE.equals(lm.get("primary"))) {
                    break;
                }
            }
        }
        result.loaderName = type == null ? "原版" : type.displayName;
        prepareInstance(gameDir, result, null, l);
        log(l, "整合包：" + result.summary());

        List<Object> files = Json.list(manifest.get("files"));

        prepareBase(gameDir, javaPath, segments, source, result, l, cancel);
        result.loaderVersionId = ensureLoader(type, loaderVersion, gameDir, javaPath, segments,
                source, result, l, cancel);
        writeVersionJson(gameDir, result.packId, result.loaderVersionId);

        if (files != null) {
            // 每个文件都要向 CurseForge 解析一次真实下载地址：串行解析在 200+ 模组的
            // 整合包上会多花几十秒，这里改成并发解析（8 路），再统一并发下载。
            final List<long[]> wanted = new ArrayList<long[]>();
            for (Object o : files) {
                Map<String, Object> fm = Json.obj(o);
                if (fm == null) {
                    continue;
                }
                long projectId = Json.lng(fm.get("projectID"), 0);
                long fileId = Json.lng(fm.get("fileID"), 0);
                if (projectId <= 0 || fileId <= 0) {
                    continue;
                }
                wanted.add(new long[]{projectId, fileId});
            }
            status(l, "正在解析 " + wanted.size() + " 个文件的下载地址…");
            final CurseForge.FileRef[] refs = new CurseForge.FileRef[wanted.size()];
            final java.util.concurrent.atomic.AtomicInteger cursor =
                    new java.util.concurrent.atomic.AtomicInteger(0);
            final java.util.concurrent.atomic.AtomicInteger resolved =
                    new java.util.concurrent.atomic.AtomicInteger(0);
            int resolvers = Math.max(2, Math.min(12, wanted.size()));
            List<Thread> pool = new ArrayList<Thread>();
            for (int i = 0; i < resolvers; i++) {
                Thread thread = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        int index;
                        while ((index = cursor.getAndIncrement()) < wanted.size()) {
                            if (cancelled(cancel)) {
                                return;
                            }
                            long[] ids = wanted.get(index);
                            try {
                                refs[index] = CurseForge.resolveCached(apiKey, ids[0], ids[1]);
                            } catch (Exception ignored) {
                                refs[index] = null;
                            }
                            progress(l, resolved.incrementAndGet(), wanted.size());
                        }
                    }
                }, "cf-resolve");
                thread.setDaemon(true);
                pool.add(thread);
                thread.start();
            }
            for (Thread thread : pool) {
                try {
                    thread.join();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            if (cancelled(cancel)) {
                throw new IOException("已取消安装");
            }
            List<BulkDownload.Item> items = new ArrayList<BulkDownload.Item>();
            for (int i = 0; i < refs.length; i++) {
                CurseForge.FileRef ref = refs[i];
                if (ref == null) {
                    long[] ids = wanted.get(i);
                    log(l, "跳过（作者关闭了第三方下载）：project=" + ids[0] + " file=" + ids[1]);
                    continue;
                }
                File dest = new File(new File(result.instanceDir, "mods"),
                        Modrinth.sanitize(ref.fileName));
                BulkDownload.Item item = new BulkDownload.Item(ref.url, dest, ref.size, null);
                item.label = ref.fileName;
                item.checkJar = true;
                // 候选顺序：MCIM 文件镜像 → mediafilez → 接口地址 → edge
                long ids0 = wanted.get(i)[1];
                for (String candidate : CurseForge.downloadCandidates(ids0, ref.fileName, ref.url)) {
                    if (!candidate.equals(item.url)) {
                        item.candidates.add(candidate);
                    }
                }
                items.add(item);
            }
            reuseFromSiblingInstances(items, result.instanceDir, baseIdOf(result.packId), l);
            // 再从本机其它启动器（Prism / CurseForge / Modrinth / 官方…）的实例里复用同名同大小的模组
            InstanceScanner.reuseInto(items, new java.util.function.Consumer<String>() {
                @Override
                public void accept(String message) {
                    log(l, message);
                }
            });
            status(l, "正在并行下载 " + items.size() + " 个文件…");
            fetchWithRetry(items, downloadThreads(segments), new HttpUtil.ProgressCallback() {
                @Override
                public void onProgress(long done2, long total2) {
                    progress(l, done2, total2);
                }
            }, cancel, new BulkDownload.FileListener() {
                @Override
                public void onFile(String name, long filesDone, long filesTotal) {
                    status(l, "下载整合包文件 " + filesDone + "/" + filesTotal + "：" + name);
                }
            }, l);
            for (BulkDownload.Item item : items) {
                result.files++;
                result.bytes += item.dest.length();
                if (item.url != null && !item.url.isEmpty() && item.dest != null) {
                    String rel = relativePath(result.instanceDir, item.dest);
                    if (rel != null) {
                        result.fileUrls.put(rel, item.url);
                    }
                }
            }
        }
        String overrides = Json.str(manifest.get("overrides"), "overrides");
        result.files += extractPrefix(zip, overrides + "/", result.instanceDir, l);
    }

    // ---------------------------------------------------------------- 纯压缩包

    private static void installPlain(ZipFile zip, File packFile, File gameDir, String javaPath,
                                     int segments, DownloadSource source, String fallbackVersion,
                                     Result result, Listener l, HttpUtil.CancelCheck cancel)
            throws Exception {
        result.packName = instanceName(zip, packFile);
        result.packVersion = "1.0";
        result.mcVersion = fallbackVersion == null ? "" : fallbackVersion;
        result.loaderName = "原版";
        result.format = Format.PLAIN;
        if (result.mcVersion.isEmpty()) {
            throw new IOException("压缩包没有版本信息，请先安装一个 Minecraft 版本再试");
        }
        prepareInstance(gameDir, result, null, l);
        log(l, "压缩包：" + result.summary());
        prepareBase(gameDir, javaPath, segments, source, result, l, cancel);
        writeVersionJson(gameDir, result.packId, result.mcVersion);

        int extracted = 0;
        String[] prefixes = {"mods/", "config/", "resourcepacks/", "shaderpacks/", "saves/",
                "defaultconfigs/", "scripts/", "kubejs/"};
        for (String prefix : prefixes) {
            extracted += extractPrefix(zip, prefix, new File(result.instanceDir, prefix.replace("/", "")), l);
        }
        extracted += extractPrefix(zip, ".minecraft/", result.instanceDir, l);
        extracted += extractPrefix(zip, "minecraft/", result.instanceDir, l);
        extracted += extractPrefix(zip, "overrides/", result.instanceDir, l);
        if (extracted == 0) {
            // 兜底：全部解压（忽略 .jar/.json 之外的东西也没关系）
            extracted += extractPrefix(zip, "", result.instanceDir, l);
        }
        result.files = extracted;
        log(l, "已解压：" + extracted + " 个文件");
    }

    // ---------------------------------------------------------------- 公共步骤

    /**
     * 本次安装是否是「继续上次没装完的实例」（决定加载器复用还是复制一份新的）。
     *
     * <p>用 ThreadLocal：同时装两个整合包时互不影响。
     */
    private static final ThreadLocal<Boolean> RESUMED = new ThreadLocal<Boolean>() {
        @Override
        protected Boolean initialValue() {
            return Boolean.FALSE;
        }
    };

    private static boolean isResumed() {
        Boolean value = RESUMED.get();
        return value != null && value.booleanValue();
    }

    private static void prepareInstance(File gameDir, Result result, String nameOverride, Listener l) throws IOException {
        String chosenName = nameOverride;
        if (chosenName == null && instanceNameOverride != null) {
            chosenName = instanceNameOverride;
        }
        String baseId = packId(chosenName == null ? result.packName : chosenName,
                chosenName == null ? result.packVersion : "");
        File versionsDir = new File(gameDir, "versions");
        File instancesRoot = Paths.instances();
        // 上次安装中断（没有安装记录 / 记录里的文件有缺失）时沿用同一个实例继续装，
        // 而不是每次重试都新建 100-days-2 / -3 / -4 … 一堆半成品。
        java.util.Set<String> archived = VersionArchive.archivedIds(gameDir);
        ConfigStore cfg = new ConfigStore();
        String resume = resumableInstance(gameDir, versionsDir, instancesRoot, baseId, archived);
        RESUMED.set(Boolean.valueOf(resume != null));
        String unique;
        if (resume != null) {
            unique = resume;
            log(l, "发现上次未完成的安装，继续使用：" + unique);
        } else {
            unique = Paths.uniqueId(versionsDir, instancesRoot, baseId);
            for (int suffix = 2; archived.contains(unique.toLowerCase(java.util.Locale.ROOT))
                    || !cfg.getInstanceDir(unique).isEmpty(); suffix++) {
                if (suffix > 10000) throw new IOException("没有可用的整合包实例 ID");
                String candidate = baseId + "-" + suffix;
                if (!new File(versionsDir, candidate).exists() && !new File(instancesRoot, candidate).exists()) {
                    unique = candidate;
                }
            }
            if (!unique.equals(baseId)) {
                log(l, "已存在同名版本，自动改名为：" + unique);
            }
        }
        result.packId = unique;
        // 实例目录放在启动器自己的数据目录，避免污染 .minecraft 结构。
        // 用户可能重命名过实例文件夹，优先用配置里的映射。
        String mapped = cfg.getInstanceDir(unique);
        if (mapped != null && !mapped.isEmpty()) {
            File dir = new File(mapped);
            result.instanceDir = dir.isAbsolute() ? dir : new File(gameDir, mapped);
        } else {
            result.instanceDir = new File(instancesRoot, result.packId);
        }
        if (!result.instanceDir.isDirectory()) {
            result.instanceDir.mkdirs();
        }
    }

    private static void prepareBase(File gameDir, String javaPath, int segments,
                                    DownloadSource source, Result result, Listener l,
                                    HttpUtil.CancelCheck cancel) throws Exception {
        status(l, "正在准备 Minecraft " + result.mcVersion + " …");
        MinecraftLauncher.Config cfg = new MinecraftLauncher.Config();
        cfg.gameDir = gameDir;
        cfg.versionId = result.mcVersion;
        cfg.versionType = "release";
        cfg.memoryMB = 2048;
        cfg.segments = Math.max(1, segments);
        cfg.javaPath = javaPath;
        cfg.source = source;
        MinecraftLauncher.prepare(cfg, new MinecraftLauncher.Listener() {
            @Override
            public void onLog(String line) {
                log(l, line);
            }

            @Override
            public void onStatus(String status) {
                status(l, status);
            }

            @Override
            public void onProgress(long done, long total) {
                progress(l, done, total);
            }
        }, cancel);
    }

    private static String ensureLoader(ModLoaders.Type type, String loaderVersion, File gameDir,
                                       String javaPath, int segments, DownloadSource source,
                                       Result result, Listener l, HttpUtil.CancelCheck cancel)
            throws Exception {
        if (type == null) {
            return result.mcVersion;
        }
        status(l, "正在安装 " + type.displayName + " " + loaderVersion + " …");
        // 重试整合包时不要每次都克隆加载器版本（否则版本列表会被 -2/-3 塞满）
        ModLoaders.setReuseInstalled(isResumed());
        try {
            return installLoaderOnce(type, loaderVersion, gameDir, javaPath, segments, source,
                    result, l, cancel);
        } finally {
            ModLoaders.setReuseInstalled(false);
        }
    }

    private static String installLoaderOnce(ModLoaders.Type type, String loaderVersion,
                                            File gameDir, String javaPath, int segments,
                                            DownloadSource source, Result result, Listener l,
                                            HttpUtil.CancelCheck cancel) throws Exception {
        ModLoaders.Result loaderResult = ModLoaders.install(type, result.mcVersion,
                loaderVersion == null ? "" : loaderVersion, gameDir, javaPath, segments,
                new ModLoaders.Listener() {
                    @Override
                    public void onLog(String line) {
                        log(l, line);
                    }

                    @Override
                    public void onStatus(String status) {
                        status(l, status);
                    }

                    @Override
                    public void onProgress(long done, long total) {
                        progress(l, done, total);
                    }
                }, cancel, source);
        return loaderResult.versionId;
    }

    /** 读取整合包基本信息，用于安装前预览（不下载任何内容）。 */
    public static Result describe(File packFile) throws IOException {
        ZipFile zip = new ZipFile(packFile);
        try {
            Result r = new Result();
            r.format = detect(zip);
            switch (r.format) {
                case MODRINTH: {
                    Map<String, Object> index = Json.obj(Json.parse(readText(zip,
                            "modrinth.index.json")));
                    if (index == null) {
                        throw new IOException("modrinth.index.json 解析失败");
                    }
                    r.packName = Json.str(index.get("name"), "整合包");
                    r.packVersion = Json.str(index.get("versionId"), "1.0");
                    Map<String, Object> deps = Json.obj(index.get("dependencies"));
                    r.mcVersion = deps == null ? "" : Json.str(deps.get("minecraft"), "");
                    r.loaderName = loaderNameFromDeps(deps);
                    List<Object> files = Json.list(index.get("files"));
                    r.files = files == null ? 0 : files.size();
                    break;
                }
                case MULTIMC: {
                    r.packName = instanceName(zip, packFile);
                    r.packVersion = "1.0";
                    Map<String, Object> pack = Json.obj(Json.parse(readText(zip, "mmc-pack.json")));
                    List<Object> components = pack == null ? null : Json.list(pack.get("components"));
                    if (components != null) {
                        for (Object o : components) {
                            Map<String, Object> c = Json.obj(o);
                            if (c == null) {
                                continue;
                            }
                            String uid = Json.str(c.get("uid"), "");
                            if ("net.minecraft".equals(uid)) {
                                r.mcVersion = Json.str(c.get("version"), "");
                            } else {
                                r.loaderName = uidLabel(uid);
                            }
                        }
                    }
                    r.files = countEntries(zip, "minecraft/") + countEntries(zip, ".minecraft/");
                    if (r.loaderName == null) {
                        r.loaderName = "原版";
                    }
                    break;
                }
                case CURSEFORGE: {
                    Map<String, Object> manifest = Json.obj(Json.parse(readText(zip, "manifest.json")));
                    r.packName = Json.str(manifest.get("name"), "CurseForge 整合包");
                    r.packVersion = Json.str(manifest.get("version"), "1.0");
                    Map<String, Object> mc = Json.obj(manifest.get("minecraft"));
                    r.mcVersion = mc == null ? "" : Json.str(mc.get("version"), "");
                    r.loaderName = "原版";
                    List<Object> loaders = mc == null ? null : Json.list(mc.get("modLoaders"));
                    if (loaders != null) {
                        for (Object o : loaders) {
                            Map<String, Object> lm = Json.obj(o);
                            String id = lm == null ? null : Json.str(lm.get("id"));
                            if (id != null && id.contains("-")) {
                                r.loaderName = uidLabel(id.substring(0, id.indexOf('-')));
                                break;
                            }
                        }
                    }
                    List<Object> files = Json.list(manifest.get("files"));
                    r.files = files == null ? 0 : files.size();
                    break;
                }
                default: {
                    r.packName = instanceName(zip, packFile);
                    r.packVersion = "1.0";
                    r.mcVersion = "";
                    r.loaderName = "沿用当前版本";
                    r.files = countEntries(zip, "mods/") + countEntries(zip, ".minecraft/");
                    break;
                }
            }
            r.packId = packId(r.packName, r.packVersion);
            return r;
        } finally {
            try {
                zip.close();
            } catch (IOException ignored) {
                // 忽略。
            }
        }
    }

    private static String loaderNameFromDeps(Map<String, Object> deps) {
        if (deps == null) {
            return "原版";
        }
        if (Json.str(deps.get("fabric-loader")) != null) {
            return "Fabric";
        }
        if (Json.str(deps.get("quilt-loader")) != null) {
            return "Quilt";
        }
        if (Json.str(deps.get("neoforge")) != null) {
            return "NeoForge";
        }
        if (Json.str(deps.get("forge")) != null) {
            return "Forge";
        }
        return "原版";
    }

    private static String uidLabel(String uid) {
        if (uid == null) {
            return "原版";
        }
        if (uid.contains("fabric")) {
            return "Fabric";
        }
        if (uid.contains("quilt")) {
            return "Quilt";
        }
        if (uid.contains("neoforge")) {
            return "NeoForge";
        }
        if (uid.contains("forge")) {
            return "Forge";
        }
        return uid;
    }

    private static int countEntries(ZipFile zip, String prefix) {
        int count = 0;
        Enumeration<? extends ZipEntry> entries = zip.entries();
        while (entries.hasMoreElements()) {
            ZipEntry e = entries.nextElement();
            if (!e.isDirectory() && e.getName().startsWith(prefix)) {
                count++;
            }
        }
        return count;
    }

    // ---------------------------------------------------------------- 内部实现

    /**
     * 整合包版本 ID：{@code <包名>-<版本>}，只保留 ASCII 字母数字与 {@code -}。
     *
     * <p>版本 ID 会出现在版本目录名、命令行 {@code --version} 与日志中，
     * 中文/空格在部分 Windows 代码页下会乱码或导致路径匹配失败，因此做纯 ASCII 化；
     * 中文包名仍保留在 {@code Result.packName} 里用于界面展示。
     */
    static String packId(String name, String version) {
        String base = ascii(name);
        String ver = ascii(version);
        String id = (base.isEmpty() ? "modpack" : base) + "-" + (ver.isEmpty() ? "1.0" : ver);
        if (id.length() > 64) {
            id = id.substring(0, 64);
        }
        return id.replaceAll("-+", "-").replaceAll("^-|-$", "");
    }

    private static String ascii(String text) {
        if (text == null) {
            return "";
        }
        String lower = text.toLowerCase();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) {
                sb.append(c);
            } else if (c == '-' || c == '_' || c == '.' || c == ' ') {
                sb.append('-');
            }
        }
        return sb.toString().replaceAll("-+", "-").replaceAll("^-|-$", "");
    }

    static ModLoaders.Type loaderType(String key) {
        if (key == null) {
            return null;
        }
        if ("fabric-loader".equals(key)) {
            return ModLoaders.Type.FABRIC;
        }
        if ("quilt-loader".equals(key)) {
            return ModLoaders.Type.QUILT;
        }
        if ("forge".equals(key)) {
            return ModLoaders.Type.FORGE;
        }
        if ("neoforge".equals(key)) {
            return ModLoaders.Type.NEOFORGE;
        }
        return null;
    }

    /** 写一个只含 inheritsFrom 的版本 JSON，使整合包可被正常启动。 */
    private static void writeVersionJson(File gameDir, String packId, String parentId)
            throws IOException {
        File dir = new File(new File(gameDir, "versions"), packId);
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("无法创建版本目录：" + dir);
        }
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("id", packId);
        m.put("inheritsFrom", parentId);
        m.put("type", "release");
        m.put("releaseTime", new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX")
                .format(new java.util.Date()));
        FileOutputStream out = new FileOutputStream(new File(dir, packId + ".json"));
        try {
            out.write(Json.stringify(m).getBytes("UTF-8"));
        } finally {
            out.close();
        }
    }

    private static void downloadFile(String url, File dest, long size, String sha1,
                                     Listener l, HttpUtil.CancelCheck cancel) throws IOException {
        if (dest.isFile() && (size <= 0 || dest.length() == size)
                && (sha1 == null || sha1.isEmpty() || Digest.sha1Matches(dest, sha1))) {
            return;
        }
        File parent = dest.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()
                && !parent.isDirectory()) {
            throw new IOException("无法创建目录：" + parent);
        }
        HttpUtil.downloadToFile(url, dest, null, cancel);
        if (size > 0 && dest.length() != size) {
            dest.delete();
            throw new IOException("文件大小不符：" + dest.getName());
        }
        if (sha1 != null && !sha1.isEmpty() && !Digest.sha1Matches(dest, sha1)) {
            dest.delete();
            throw new IOException("SHA-1 校验失败：" + dest.getName());
        }
    }

    /** 解压某个前缀下的全部条目到目标目录，返回文件数。 */
    /** 单个条目上限：超过它的多半是压缩炸弹，而不是整合包里的资源。 */
    private static final long MAX_ENTRY_BYTES = 2L * 1024 * 1024 * 1024;
    /** 整个整合包解压后的上限：正常整合包 300 MB 量级，给足余量。 */
    private static final long MAX_TOTAL_BYTES = 8L * 1024 * 1024 * 1024;
    /** 条目数上限：防「几百万个空文件」把 inode 打满。 */
    private static final int MAX_ENTRIES = 200_000;

    /**
     * 解压某个前缀下的条目。
     *
     * <p>三道防线，都是针对「整合包是别人做的 zip」这件事：
     * <ol>
     *   <li><b>路径穿越</b>：条目名里的 {@code ..}、绝对路径、Windows 盘符都拒绝，
     *       并用 canonical path 复核一次（zip 里的名字可以是 {@code overrides//etc/passwd}）；</li>
     *   <li><b>压缩炸弹</b>：单条目 2 GB、总量 8 GB、条目数 20 万，超了直接报错；</li>
     *   <li><b>符号链接</b>：zip 里的 symlink 条目在解压后会指向别处，一律跳过。</li>
     * </ol>
     */
    private static int extractPrefix(ZipFile zip, String prefix, File destDir, Listener l)
            throws IOException {
        int count = 0;
        long total = 0;
        int seen = 0;
        String destRoot = destDir.getCanonicalPath() + File.separator;
        Enumeration<? extends ZipEntry> entries = zip.entries();
        while (entries.hasMoreElements()) {
            ZipEntry e = entries.nextElement();
            if (e.isDirectory() || !e.getName().startsWith(prefix)) {
                continue;
            }
            if (++seen > MAX_ENTRIES) {
                throw new IOException("整合包条目过多（>" + MAX_ENTRIES + "），已中止解压");
            }
            String rel = e.getName().substring(prefix.length());
            if (rel.isEmpty() || rel.contains("..") || rel.startsWith("/")
                    || rel.startsWith("\\") || rel.contains(":")) {
                continue;
            }
            File out = new File(destDir, rel.replace('/', File.separatorChar));
            String canonical = out.getCanonicalPath();
            if (!canonical.startsWith(destRoot) || !safeDestination(destDir, out)) continue;
            if (protectedPackPath(e.getName()) || protectedPackPath(rel)) continue;
            long declared = e.getSize();
            if (declared > MAX_ENTRY_BYTES) {
                throw new IOException("整合包内单个文件超过 2 GB：" + e.getName());
            }
            File parent = out.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                continue;
            }
            if (out.isFile() && out.length() == e.getSize()) {
                count++;
                continue;
            }
            InputStream in = zip.getInputStream(e);
            OutputStream os = new FileOutputStream(out);
            try {
                // 256 KB 缓冲：整合包 overrides 里常有几百 MB 资源，小缓冲会让解压成为瓶颈
                byte[] buf = new byte[256 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) {
                    os.write(buf, 0, n);
                    total += n;
                    if (total > MAX_TOTAL_BYTES) {
                        throw new IOException("整合包解压后超过 8 GB，已中止（疑似压缩炸弹）");
                    }
                }
            } finally {
                os.close();
                in.close();
            }
            count++;
        }
        return count;
    }

    static boolean protectedPackPath(String path) {
        for (String part : path.replace('\\', '/').split("/")) {
            String name = part.replaceAll("[ .]+$", "");
            if ("saves".equalsIgnoreCase(name) || VersionArchive.DIRECTORY.equalsIgnoreCase(name)
                    || VersionArchive.WORLDS_DIRECTORY.equalsIgnoreCase(name)) return true;
        }
        return false;
    }

    static boolean safeDestination(File root, File dest) throws IOException {
        java.nio.file.Path base = root.toPath().toAbsolutePath().normalize();
        java.nio.file.Path path = dest.toPath().toAbsolutePath().normalize();
        if (path.equals(base) || !path.startsWith(base)) return false;
        for (java.nio.file.Path p = path; p != null; p = p.getParent()) {
            if (java.nio.file.Files.notExists(p, java.nio.file.LinkOption.NOFOLLOW_LINKS)) continue;
            if (java.nio.file.Files.isSymbolicLink(p) || !p.equals(p.toRealPath())) return false;
            if (!p.equals(path)) return java.nio.file.Files.isDirectory(p);
        }
        return false;
    }

    private static String readText(ZipFile zip, String name) {
        ZipEntry entry = zip.getEntry(name);
        if (entry == null) {
            return null;
        }
        InputStream in = null;
        try {
            in = zip.getInputStream(entry);
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), "UTF-8");
        } catch (Exception e) {
            return null;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) {
                    // 忽略。
                }
            }
        }
    }

    /** 多文件并发数：按分段数缩放，限制在 2–8。 */
    /** 整合包内多为小文件，并发开大一些（网络等待占主导，16 路仍很安全）。 */
    static int downloadThreads(int segments) {
        return Math.max(6, Math.min(16, segments * 3));
    }

    private static boolean cancelled(HttpUtil.CancelCheck cancel) {
        return cancel != null && cancel.isCancelled();
    }

    private static void log(Listener l, String line) {
        if (l != null) {
            l.onLog(line);
        }
    }

    private static void status(Listener l, String text) {
        if (l != null) {
            l.onStatus(text);
        }
    }

    private static void progress(Listener l, long done, long total) {
        if (l != null) {
            l.onProgress(done, total);
        }
    }

    /** 供 UI 复用的取消标志。 */
    public static final class Cancel implements HttpUtil.CancelCheck {
        private volatile boolean cancelled;

        public void cancel() {
            cancelled = true;
        }

        @Override
        public boolean isCancelled() {
            return cancelled;
        }
    }
}
