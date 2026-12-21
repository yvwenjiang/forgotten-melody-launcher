/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.mc;

import com.forgottenmelody.download.HttpUtil;
import com.forgottenmelody.util.Digest;
import com.forgottenmelody.util.Json;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * 整合包导出、升级预览与原地升级（带自动回滚点）。
 *
 * <p>导出使用 Modrinth 的 {@code .mrpack} 结构：{@code modrinth.index.json} 声明
 * Minecraft / 加载器依赖，实例内容放进 {@code overrides/}，另附一份
 * {@code melody-pack.json} 记录内容索引与导出信息。存档、日志和缓存不会被打包。
 *
 * <p>升级前先比较目标整合包与当前实例，列出新增/修改/删除文件；真正升级前会创建
 * {@link InstanceSnapshot}，任何一步失败自动回滚到该快照。
 */
public final class ModpackTransfer {

    private ModpackTransfer() {
    }

    // ------------------------------------------------------------------ 导出

    public static final class ExportResult {
        public File file;
        public Modpack.Format format = Modpack.Format.MODRINTH;
        public String packName = "";
        public String packVersion = "";
        public int files;
        public long bytes;

        public Map<String, Object> toMap() {
            Map<String, Object> out = new LinkedHashMap<String, Object>();
            out.put("file", file == null ? "" : file.getAbsolutePath());
            out.put("format", format == null ? "" : format.name());
            out.put("packName", packName);
            out.put("packVersion", packVersion);
            out.put("files", Integer.valueOf(files));
            out.put("bytes", Long.valueOf(bytes));
            return out;
        }
    }

    /** 把实例导出为 Modrinth {@code .mrpack}。输出路径为空时写到数据目录 exports/。 */
    public static ExportResult export(File gameDir, String instanceId, File instanceDir,
                                      File outputFile) throws Exception {
        if (instanceDir == null || !instanceDir.isDirectory()) {
            throw new IOException("实例目录不存在：" + instanceDir);
        }
        String safeId = safeName(instanceId == null ? "" : instanceId);
        if (safeId.isEmpty()) {
            throw new IOException("实例 ID 无效");
        }
        InstallRecord record = InstallRecord.read(gameDir, instanceId);
        Meta meta = currentMeta(gameDir, instanceId, record);
        if (meta.mcVersion.isEmpty()) {
            throw new IOException("无法确定实例的 Minecraft 版本，不能导出整合包");
        }
        String packName = record != null && record.packName != null && !record.packName.isEmpty()
                ? record.packName : instanceId;
        String packVersion = record != null && record.packVersion != null && !record.packVersion.isEmpty()
                ? record.packVersion : "1.0";
        if (outputFile == null) {
            File dir = new File(Paths.root(), "exports");
            outputFile = new File(dir, safeId + "-" + timestamp() + ".mrpack");
        } else if (outputFile.isDirectory()) {
            outputFile = new File(outputFile, safeId + "-" + timestamp() + ".mrpack");
        }

        Map<String, Object> deps = new LinkedHashMap<String, Object>();
        deps.put("minecraft", meta.mcVersion);
        String loaderKey = modrinthLoaderKey(meta.loaderType);
        if (loaderKey != null && !meta.loaderVersion.isEmpty()) {
            deps.put(loaderKey, meta.loaderVersion);
        }
        Map<String, Object> index = new LinkedHashMap<String, Object>();
        index.put("formatVersion", Integer.valueOf(1));
        index.put("game", "minecraft");
        index.put("versionId", packVersion);
        index.put("name", packName);
        index.put("files", new ArrayList<Object>());
        index.put("dependencies", deps);

        Map<String, Object> melody = new LinkedHashMap<String, Object>();
        melody.put("schema", "melody-pack/1");
        melody.put("exportedAt", Instant.now().toString());
        melody.put("sourceInstanceId", instanceId);
        melody.put("packName", packName);
        melody.put("packVersion", packVersion);
        melody.put("mcVersion", meta.mcVersion);
        melody.put("loaderType", meta.loaderType);
        melody.put("loaderVersion", meta.loaderVersion);
        melody.put("contentRecords", ContentIndex.list(instanceId));

        Map<String, File> files = InstanceSnapshot.collectFiles(instanceDir, false);
        long total = 0;
        int count = 0;
        File parent = outputFile.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs() && !parent.isDirectory()) {
            throw new IOException("无法创建导出目录：" + parent);
        }
        File temp = new File(outputFile.getAbsolutePath() + ".tmp");
        try {
            ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(temp),
                    StandardCharsets.UTF_8);
            try {
                writeBytes(zip, "modrinth.index.json",
                        Json.stringify(index).getBytes(StandardCharsets.UTF_8));
                for (Map.Entry<String, File> item : files.entrySet()) {
                    File file = item.getValue();
                    if (Modpack.protectedPackPath(item.getKey())) {
                        continue;
                    }
                    writeFile(zip, "overrides/" + item.getKey(), file);
                    count++;
                    total += file.length();
                }
                melody.put("fileCount", Integer.valueOf(count));
                melody.put("bytes", Long.valueOf(total));
                writeBytes(zip, "melody-pack.json",
                        Json.stringify(melody).getBytes(StandardCharsets.UTF_8));
            } finally {
                zip.close();
            }
            replaceAtomically(temp, outputFile);
        } catch (Exception e) {
            temp.delete();
            throw e;
        }
        ExportResult result = new ExportResult();
        result.file = outputFile;
        result.format = Modpack.Format.MODRINTH;
        result.packName = packName;
        result.packVersion = packVersion;
        result.files = count;
        result.bytes = total;
        return result;
    }

    // ------------------------------------------------------------------ 升级预览

    public static final class Change {
        public String path = "";
        public String kind = "";
        public long oldSize;
        public long newSize;
        public String oldSha1 = "";
        public String newSha1 = "";

        public Map<String, Object> toMap() {
            Map<String, Object> out = new LinkedHashMap<String, Object>();
            out.put("path", path);
            out.put("kind", kind);
            out.put("oldSize", Long.valueOf(oldSize));
            out.put("newSize", Long.valueOf(newSize));
            out.put("oldSha1", oldSha1 == null ? "" : oldSha1);
            out.put("newSha1", newSha1 == null ? "" : newSha1);
            return out;
        }
    }

    public static final class Preview {
        public String packName = "";
        public String packVersion = "";
        public String mcVersion = "";
        public String loaderName = "";
        public String loaderType = "";
        public String loaderVersion = "";
        public String format = "";
        public String currentMcVersion = "";
        public String currentLoaderType = "";
        public String currentLoaderVersion = "";
        public final List<Change> added = new ArrayList<Change>();
        public final List<Change> changed = new ArrayList<Change>();
        public final List<Change> removed = new ArrayList<Change>();
        public int unchanged;
        public int remoteUnknown;
        public final List<String> warnings = new ArrayList<String>();

        public int totalChanges() {
            return added.size() + changed.size() + removed.size();
        }

        public boolean canApply() {
            return currentMcVersion.isEmpty() || mcVersion.isEmpty()
                    || currentMcVersion.equals(mcVersion);
        }

        public Map<String, Object> toMap() {
            Map<String, Object> out = new LinkedHashMap<String, Object>();
            out.put("ok", Boolean.TRUE);
            out.put("packName", packName);
            out.put("packVersion", packVersion);
            out.put("mcVersion", mcVersion);
            out.put("loaderName", loaderName);
            out.put("loaderType", loaderType);
            out.put("loaderVersion", loaderVersion);
            out.put("format", format);
            out.put("currentMcVersion", currentMcVersion);
            out.put("currentLoaderType", currentLoaderType);
            out.put("currentLoaderVersion", currentLoaderVersion);
            out.put("added", changesJson(added));
            out.put("changed", changesJson(changed));
            out.put("removed", changesJson(removed));
            out.put("unchanged", Integer.valueOf(unchanged));
            out.put("remoteUnknown", Integer.valueOf(remoteUnknown));
            out.put("totalChanges", Integer.valueOf(totalChanges()));
            out.put("canApply", Boolean.valueOf(canApply()));
            out.put("warnings", new ArrayList<Object>(warnings));
            return out;
        }
    }

    private static List<Object> changesJson(List<Change> changes) {
        List<Object> out = new ArrayList<Object>();
        for (Change change : changes) {
            out.add(change.toMap());
        }
        return out;
    }

    /** 只读比较整合包与当前实例，不下载、不修改文件。 */
    public static Preview preview(File packFile, File gameDir, String instanceId,
                                  File instanceDir) throws Exception {
        if (packFile == null || !packFile.isFile()) {
            throw new IOException("整合包文件不存在：" + packFile);
        }
        Modpack.Result info = Modpack.describe(packFile);
        InstallRecord record = InstallRecord.read(gameDir, instanceId);
        Meta current = currentMeta(gameDir, instanceId, record);
        Preview preview = new Preview();
        preview.packName = info.packName == null ? "" : info.packName;
        preview.packVersion = info.packVersion == null ? "" : info.packVersion;
        preview.mcVersion = info.mcVersion == null ? "" : info.mcVersion;
        preview.loaderName = info.loaderName == null ? "" : info.loaderName;
        preview.format = info.format == null ? "" : info.format.name();
        preview.currentMcVersion = current.mcVersion;
        preview.currentLoaderType = current.loaderType;
        preview.currentLoaderVersion = current.loaderVersion;

        ZipFile zip = new ZipFile(packFile);
        try {
            Modpack.Format format = Modpack.detect(zip);
            Meta packMeta = packMeta(zip, format, info);
            preview.loaderType = packMeta.loaderType;
            preview.loaderVersion = packMeta.loaderVersion;
            Map<String, PackFile> desired = readPackFiles(zip, format, preview);
            Map<String, InstallRecord.Entry> previous = new LinkedHashMap<String, InstallRecord.Entry>();
            if (record != null) {
                for (InstallRecord.Entry e : record.files) {
                    previous.put(e.path, e);
                }
            }
            for (Map.Entry<String, PackFile> item : desired.entrySet()) {
                String path = item.getKey();
                PackFile pf = item.getValue();
                File local = new File(instanceDir, path.replace('/', File.separatorChar));
                Change change = new Change();
                change.path = path;
                change.newSize = pf.size;
                change.newSha1 = pf.sha1 == null ? "" : pf.sha1;
                InstallRecord.Entry old = previous.get(path);
                if (old != null) {
                    change.oldSize = old.size;
                    change.oldSha1 = old.sha1 == null ? "" : old.sha1;
                }
                if (!local.isFile()) {
                    change.kind = "added";
                    preview.added.add(change);
                } else {
                    change.oldSize = local.length();
                    String localSha1 = Digest.sha1(local);
                    change.oldSha1 = localSha1 == null ? "" : localSha1;
                    if (fileMatches(local, pf)) {
                        preview.unchanged++;
                    } else {
                        change.kind = "changed";
                        preview.changed.add(change);
                    }
                }
            }
            boolean remoteUnknown = format == Modpack.Format.CURSEFORGE
                    && preview.remoteUnknown > 0;
            for (InstallRecord.Entry old : previous.values()) {
                if (remoteUnknown || desired.containsKey(old.path)
                        || Modpack.protectedPackPath(old.path)) {
                    continue;
                }
                File local = new File(instanceDir, old.path.replace('/', File.separatorChar));
                if (!local.isFile()) {
                    continue;
                }
                if (old.sha1 != null && !old.sha1.isEmpty()
                        && !Digest.sha1Matches(local, old.sha1)) {
                    preview.warnings.add("已保留玩家修改过的旧文件：" + old.path);
                    continue;
                }
                Change change = new Change();
                change.path = old.path;
                change.kind = "removed";
                change.oldSize = local.length();
                change.oldSha1 = old.sha1 == null ? "" : old.sha1;
                preview.removed.add(change);
            }
        } finally {
            try {
                zip.close();
            } catch (IOException ignored) {
                // 忽略
            }
        }

        if (!preview.currentMcVersion.isEmpty() && !preview.mcVersion.isEmpty()
                && !preview.currentMcVersion.equals(preview.mcVersion)) {
            preview.warnings.add("Minecraft 版本不同（当前 " + preview.currentMcVersion
                    + "，整合包 " + preview.mcVersion + "），不能原地升级，请安装为新实例。");
        }
        if (!preview.currentLoaderType.isEmpty() && !preview.loaderType.isEmpty()
                && !preview.currentLoaderType.equalsIgnoreCase(preview.loaderType)) {
            preview.warnings.add("加载器类型不同（当前 " + preview.currentLoaderType
                    + "，整合包 " + preview.loaderType + "），不能原地升级，请安装为新实例。");
        }
        if (!preview.currentLoaderVersion.isEmpty() && !preview.loaderVersion.isEmpty()
                && !preview.currentLoaderVersion.equalsIgnoreCase(preview.loaderVersion)) {
            preview.warnings.add("加载器版本不同（当前 " + preview.currentLoaderVersion
                    + "，整合包 " + preview.loaderVersion
                    + "），请先安装对应加载器版本或作为新实例安装。");
        }
        return preview;
    }

    // ------------------------------------------------------------------ 原地升级 / 自动回滚

    public static final class UpgradeResult {
        public Preview preview;
        public String snapshotId = "";
        public int applied;
        public int removed;
        public String summary = "";

        public Map<String, Object> toMap() {
            Map<String, Object> out = new LinkedHashMap<String, Object>();
            out.put("ok", Boolean.TRUE);
            out.put("snapshotId", snapshotId);
            out.put("applied", Integer.valueOf(applied));
            out.put("removed", Integer.valueOf(removed));
            out.put("summary", summary);
            out.put("preview", preview == null ? null : preview.toMap());
            return out;
        }
    }

    /** 原地升级当前实例；升级前创建快照，失败时自动回滚。 */
    public static UpgradeResult applyUpgrade(File packFile, File gameDir, String instanceId,
                                             File instanceDir, int segments,
                                             DownloadSource source, String curseForgeKey,
                                             Modpack.Listener l, HttpUtil.CancelCheck cancel)
            throws Exception {
        if (instanceDir == null || !instanceDir.isDirectory()) {
            throw new IOException("实例目录不存在：" + instanceDir);
        }
        Preview preview = preview(packFile, gameDir, instanceId, instanceDir);
        if (!preview.currentMcVersion.isEmpty() && !preview.mcVersion.isEmpty()
                && !preview.currentMcVersion.equals(preview.mcVersion)) {
            throw new IOException("Minecraft 版本不同，不能原地升级：" + preview.currentMcVersion
                    + " → " + preview.mcVersion);
        }
        if (!preview.currentLoaderType.isEmpty() && !preview.loaderType.isEmpty()
                && !preview.currentLoaderType.equalsIgnoreCase(preview.loaderType)) {
            throw new IOException("加载器类型不同，不能原地升级：" + preview.currentLoaderType
                    + " → " + preview.loaderType);
        }
        if (!preview.currentLoaderVersion.isEmpty() && !preview.loaderVersion.isEmpty()
                && !preview.currentLoaderVersion.equalsIgnoreCase(preview.loaderVersion)) {
            throw new IOException("加载器版本不同，请先切换加载器或安装为新实例");
        }
        Modpack.Result info = Modpack.describe(packFile);
        InstanceSnapshot.Info snapshot = InstanceSnapshot.create(instanceDir, instanceId,
                "before-upgrade:" + info.packVersion, false);
        Modpack.log(l, "升级前已创建快照：" + snapshot.id);

        Set<String> desiredPaths = new LinkedHashSet<String>();
        Map<String, String> urls = new LinkedHashMap<String, String>();
        InstallRecord oldRecord = InstallRecord.read(gameDir, instanceId);
        int applied = 0;
        int removed = 0;
        try {
            ZipFile zip = new ZipFile(packFile);
            try {
                Modpack.Format format = Modpack.detect(zip);
                Preview dummy = new Preview();
                Map<String, PackFile> embedded = readPackFiles(zip, format, dummy);
                // 先按预览结果处理内嵌文件：大小相同但内容不同的覆盖文件必须先删掉，
                // 否则 extractPrefix 的“同大小跳过”优化会保留旧内容。
                for (Change change : preview.changed) {
                    File local = new File(instanceDir, change.path.replace('/', File.separatorChar));
                    if (local.isFile() && !com.forgottenmelody.mc.Modpack.protectedPackPath(change.path)) {
                        local.delete();
                    }
                }
                for (Change change : preview.added) {
                    File local = new File(instanceDir, change.path.replace('/', File.separatorChar));
                    if (local.isFile() && !com.forgottenmelody.mc.Modpack.protectedPackPath(change.path)) {
                        local.delete();
                    }
                }

                if (format == Modpack.Format.MODRINTH) {
                    applied += applyModrinth(zip, instanceDir, segments, source, l, cancel,
                            desiredPaths, urls, dummy);
                } else if (format == Modpack.Format.MULTIMC) {
                    applied += extractFormatFiles(zip, format, instanceDir, l, desiredPaths);
                } else if (format == Modpack.Format.CURSEFORGE) {
                    applied += applyCurseForge(zip, instanceDir, segments, source,
                            curseForgeKey, l, cancel, desiredPaths, urls);
                } else {
                    applied += extractFormatFiles(zip, format, instanceDir, l, desiredPaths);
                }
                for (Map.Entry<String, PackFile> item : embedded.entrySet()) {
                    if (Modpack.protectedPackPath(item.getKey())) {
                        continue;
                    }
                    if (new File(instanceDir, item.getKey().replace('/', File.separatorChar)).isFile()) {
                        desiredPaths.add(item.getKey());
                    }
                }
            } finally {
                try {
                    zip.close();
                } catch (IOException ignored) {
                    // 忽略
                }
            }

            // 删除旧安装记录里、新包已不包含且玩家未修改的文件
            if (oldRecord != null) {
                for (InstallRecord.Entry old : oldRecord.files) {
                    if (desiredPaths.contains(old.path) || Modpack.protectedPackPath(old.path)) {
                        continue;
                    }
                    File local = new File(instanceDir, old.path.replace('/', File.separatorChar));
                    if (!local.isFile()) {
                        continue;
                    }
                    if (old.sha1 != null && !old.sha1.isEmpty()
                            && !Digest.sha1Matches(local, old.sha1)) {
                        Modpack.log(l, "保留玩家修改过的文件：" + old.path);
                        continue;
                    }
                    if (local.delete()) {
                        removed++;
                    }
                }
            }

            // 更新安装记录（只有文件操作全部成功后才写，失败时旧记录仍与回滚后的快照一致）
            Meta meta = packMetaFromInfo(info, preview);
            InstallRecord record = InstallRecord.create(instanceId, "pack",
                    meta.mcVersion.isEmpty() && oldRecord != null ? oldRecord.mc : meta.mcVersion);
            record.packId = instanceId;
            record.packName = info.packName;
            record.packVersion = info.packVersion;
            record.packFormat = info.format == null ? "" : info.format.name();
            record.loaderType = meta.loaderType.isEmpty() && oldRecord != null
                    ? oldRecord.loaderType : meta.loaderType;
            record.loaderVersion = meta.loaderVersion.isEmpty() && oldRecord != null
                    ? oldRecord.loaderVersion : meta.loaderVersion;
            record.loaderId = oldRecord == null ? "" : oldRecord.loaderId;
            record.packSha1 = Digest.sha1(packFile);
            record.packCache = InstallRecord.cachePack(packFile, instanceId);
            for (String path : desiredPaths) {
                File file = new File(instanceDir, path.replace('/', File.separatorChar));
                if (file.isFile()) {
                    record.addFile(instanceDir, file, path);
                }
            }
            if (record.files.isEmpty()) {
                Map<String, File> all = InstanceSnapshot.collectFiles(instanceDir, false);
                for (Map.Entry<String, File> e : all.entrySet()) {
                    record.addFile(instanceDir, e.getValue(), e.getKey());
                }
            }
            for (Map.Entry<String, String> e : urls.entrySet()) {
                record.setFileUrl(e.getKey(), e.getValue());
            }
            record.save(gameDir);
            Paths.writeVersionMeta(gameDir, instanceId, "pack",
                    record.mc, record.loaderId);
        } catch (Exception e) {
            try {
                InstanceSnapshot.rollbackNow(instanceDir, instanceId, snapshot.id);
                Modpack.log(l, "升级失败，已自动回滚到快照：" + snapshot.id);
            } catch (Exception rollbackError) {
                e.addSuppressed(rollbackError);
                Modpack.log(l, "升级失败且自动回滚失败：" + rollbackError.getMessage());
            }
            if (e instanceof IOException) {
                throw (IOException) e;
            }
            throw new IOException(e.getMessage() == null ? e.toString() : e.getMessage(), e);
        }

        UpgradeResult result = new UpgradeResult();
        result.preview = preview;
        result.snapshotId = snapshot.id;
        result.applied = applied;
        result.removed = removed;
        result.summary = (info.packName == null ? instanceId : info.packName) + " "
                + (info.packVersion == null ? "" : info.packVersion)
                + " 升级完成：应用 " + applied + " 个文件，移除 " + removed + " 个旧文件";
        return result;
    }

    // ------------------------------------------------------------------ 内部：读取整合包文件

    private static final class PackFile {
        String path = "";
        long size;
        String sha1 = "";
    }

    private static final class Meta {
        String mcVersion = "";
        String loaderType = "";
        String loaderVersion = "";
    }

    private static Map<String, PackFile> readPackFiles(ZipFile zip, Modpack.Format format,
                                                       Preview preview) throws IOException {
        Map<String, PackFile> out = new LinkedHashMap<String, PackFile>();
        if (format == Modpack.Format.MODRINTH) {
            Map<String, Object> index = Json.obj(Json.parse(
                    Modpack.readText(zip, "modrinth.index.json")));
            if (index != null) {
                List<Object> files = Json.list(index.get("files"));
                if (files != null) {
                    for (Object o : files) {
                        Map<String, Object> fm = Json.obj(o);
                        if (fm == null) {
                            continue;
                        }
                        String path = Json.str(fm.get("path"), "");
                        if (!safePath(path)) {
                            continue;
                        }
                        Map<String, Object> env = Json.obj(fm.get("env"));
                        if (env != null && "unsupported".equals(Json.str(env.get("client")))) {
                            continue;
                        }
                        PackFile pf = new PackFile();
                        pf.path = path;
                        pf.size = Json.lng(fm.get("fileSize"), 0);
                        Map<String, Object> hashes = Json.obj(fm.get("hashes"));
                        pf.sha1 = hashes == null ? "" : Json.str(hashes.get("sha1"), "");
                        out.put(path, pf);
                    }
                }
            }
            putEmbedded(zip, "overrides/", out);
            putEmbedded(zip, "client-overrides/", out);
        } else if (format == Modpack.Format.MULTIMC) {
            putEmbedded(zip, "minecraft/", out);
            putEmbedded(zip, ".minecraft/", out);
            putEmbedded(zip, "overrides/", out);
            if (out.isEmpty()) {
                putEmbedded(zip, "mods/", out);
                putEmbedded(zip, "config/", out);
            }
        } else if (format == Modpack.Format.CURSEFORGE) {
            Map<String, Object> manifest = Json.obj(Json.parse(
                    Modpack.readText(zip, "manifest.json")));
            List<Object> files = manifest == null ? null : Json.list(manifest.get("files"));
            if (preview != null) {
                preview.remoteUnknown = files == null ? 0 : files.size();
                if (preview.remoteUnknown > 0) {
                    preview.warnings.add("CurseForge 的文件清单需要联网解析；预览只比较 overrides 内容"
                            + "（远程模组 " + preview.remoteUnknown + " 个）。");
                }
            }
            String overrides = manifest == null ? "overrides"
                    : Json.str(manifest.get("overrides"), "overrides");
            putEmbedded(zip, overrides + "/", out);
        } else {
            String[] prefixes = {"mods/", "config/", "resourcepacks/", "shaderpacks/",
                    "defaultconfigs/", "scripts/", "kubejs/", ".minecraft/", "minecraft/",
                    "overrides/"};
            for (String prefix : prefixes) {
                putEmbedded(zip, prefix, out);
            }
            if (out.isEmpty()) {
                putEmbedded(zip, "", out);
            }
        }
        return out;
    }

    private static void putEmbedded(ZipFile zip, String prefix, Map<String, PackFile> out)
            throws IOException {
        java.util.Enumeration<? extends ZipEntry> entries = zip.entries();
        while (entries.hasMoreElements()) {
            ZipEntry entry = entries.nextElement();
            if (entry.isDirectory() || !entry.getName().startsWith(prefix)) {
                continue;
            }
            String path = entry.getName().substring(prefix.length())
                    .replace('\\', '/');
            if (!safePath(path) || Modpack.protectedPackPath(path)) {
                continue;
            }
            PackFile pf = new PackFile();
            pf.path = path;
            pf.size = Math.max(0, entry.getSize());
            InputStream in = zip.getInputStream(entry);
            try {
                MessageDigest md = MessageDigest.getInstance("SHA-1");
                byte[] buf = new byte[65536];
                long total = 0;
                int n;
                while ((n = in.read(buf)) > 0) {
                    md.update(buf, 0, n);
                    total += n;
                }
                pf.size = total;
                pf.sha1 = hex(md.digest());
            } catch (Exception e) {
                throw new IOException("读取整合包条目失败：" + e.getMessage(), e);
            } finally {
                in.close();
            }
            out.put(path, pf);
        }
    }

    private static boolean fileMatches(File file, PackFile pf) {
        if (pf.size > 0 && file.length() != pf.size) {
            return false;
        }
        if (pf.sha1 != null && !pf.sha1.isEmpty()) {
            return Digest.sha1Matches(file, pf.sha1);
        }
        return true;
    }

    private static boolean safePath(String path) {
        if (path == null || path.isEmpty() || path.startsWith("/") || path.endsWith("/")
                || path.contains("..") || path.contains("\\") || path.contains(":")) {
            return false;
        }
        return !Modpack.protectedPackPath(path);
    }

    // ------------------------------------------------------------------ 内部：应用文件

    private static int applyModrinth(ZipFile zip, File instanceDir, int segments,
                                     DownloadSource source, Modpack.Listener l,
                                     HttpUtil.CancelCheck cancel, Set<String> desired,
                                     Map<String, String> urls, Preview preview) throws Exception {
        Map<String, Object> index = Json.obj(Json.parse(
                Modpack.readText(zip, "modrinth.index.json")));
        int applied = 0;
        if (index != null) {
            List<Object> files = Json.list(index.get("files"));
            List<BulkDownload.Item> items = new ArrayList<BulkDownload.Item>();
            if (files != null) {
                for (Object o : files) {
                    Map<String, Object> fm = Json.obj(o);
                    if (fm == null) {
                        continue;
                    }
                    String path = Json.str(fm.get("path"), "");
                    if (!safePath(path) || Modpack.protectedPackPath(path)) {
                        continue;
                    }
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
                    File dest = new File(instanceDir, path.replace('/', File.separatorChar));
                    if (!Modpack.safeDestination(instanceDir, dest)) {
                        throw new IOException("整合包目标路径不安全：" + path);
                    }
                    BulkDownload.Item item = new BulkDownload.Item(
                            String.valueOf(downloads.get(0)), dest, size, sha1);
                    item.label = path;
                    items.add(item);
                }
            }
            if (!items.isEmpty()) {
                Modpack.status(l, "正在下载 " + items.size() + " 个升级文件…");
                Modpack.fetchWithRetry(items, Modpack.downloadThreads(segments),
                        new HttpUtil.ProgressCallback() {
                            @Override
                            public void onProgress(long done, long total) {
                                Modpack.progress(l, done, total);
                            }
                        }, cancel, null, l);
                for (BulkDownload.Item item : items) {
                    if (item.dest != null && item.dest.isFile()) {
                        String rel = relative(instanceDir, item.dest);
                        if (rel != null) {
                            desired.add(rel);
                            if (item.url != null && !item.url.isEmpty()) {
                                urls.put(rel, item.url);
                            }
                            applied++;
                        }
                    }
                }
            }
        }
        int extracted = Modpack.extractPrefix(zip, "overrides/", instanceDir, l);
        extracted += Modpack.extractPrefix(zip, "client-overrides/", instanceDir, l);
        applied += extracted;
        if (preview != null) {
            // no-op: 保持签名一致，调用方可使用 preview 做日志
        }
        return applied;
    }

    private static int extractFormatFiles(ZipFile zip, Modpack.Format format, File instanceDir,
                                          Modpack.Listener l, Set<String> desired)
            throws IOException {
        int extracted = 0;
        if (format == Modpack.Format.MULTIMC) {
            extracted += Modpack.extractPrefix(zip, "minecraft/", instanceDir, l);
            extracted += Modpack.extractPrefix(zip, ".minecraft/", instanceDir, l);
            extracted += Modpack.extractPrefix(zip, "overrides/", instanceDir, l);
        } else if (format == Modpack.Format.CURSEFORGE) {
            Map<String, Object> manifest = Json.obj(Json.parse(
                    Modpack.readText(zip, "manifest.json")));
            String overrides = manifest == null ? "overrides"
                    : Json.str(manifest.get("overrides"), "overrides");
            extracted += Modpack.extractPrefix(zip, overrides + "/", instanceDir, l);
        } else {
            String[] prefixes = {"mods/", "config/", "resourcepacks/", "shaderpacks/",
                    "defaultconfigs/", "scripts/", "kubejs/", ".minecraft/", "minecraft/",
                    "overrides/"};
            for (String prefix : prefixes) {
                extracted += Modpack.extractPrefix(zip, prefix, instanceDir, l);
            }
            if (extracted == 0) {
                extracted += Modpack.extractPrefix(zip, "", instanceDir, l);
            }
        }
        // 对已解压文件补入 desired 集合由调用方扫描实例文件完成，这里只返回数量。
        return extracted;
    }

    private static int applyCurseForge(ZipFile zip, File instanceDir, int segments,
                                       DownloadSource source, String apiKey,
                                       Modpack.Listener l, HttpUtil.CancelCheck cancel,
                                       Set<String> desired, Map<String, String> urls)
            throws Exception {
        Map<String, Object> manifest = Json.obj(Json.parse(
                Modpack.readText(zip, "manifest.json")));
        if (manifest == null) {
            throw new IOException("manifest.json 解析失败");
        }
        if (apiKey == null || apiKey.trim().isEmpty()) {
            throw new IOException("升级 CurseForge 整合包需要 CurseForge API Key");
        }
        List<Object> files = Json.list(manifest.get("files"));
        List<BulkDownload.Item> items = new ArrayList<BulkDownload.Item>();
        if (files != null) {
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
                CurseForge.FileRef ref = CurseForge.resolveCached(apiKey, projectId, fileId);
                if (ref == null) {
                    Modpack.log(l, "跳过无法解析的 CurseForge 文件：project=" + projectId
                            + " file=" + fileId);
                    continue;
                }
                File dest = new File(new File(instanceDir, "mods"),
                        Modrinth.sanitize(ref.fileName));
                if (!Modpack.safeDestination(instanceDir, dest)) {
                    continue;
                }
                BulkDownload.Item item = new BulkDownload.Item(ref.url, dest, ref.size, null);
                item.label = ref.fileName;
                item.checkJar = true;
                items.add(item);
            }
        }
        if (!items.isEmpty()) {
            Modpack.fetchWithRetry(items, Modpack.downloadThreads(segments),
                    new HttpUtil.ProgressCallback() {
                        @Override
                        public void onProgress(long done, long total) {
                            Modpack.progress(l, done, total);
                        }
                    }, cancel, null, l);
        }
        int applied = 0;
        for (BulkDownload.Item item : items) {
            if (item.dest != null && item.dest.isFile()) {
                String rel = relative(instanceDir, item.dest);
                if (rel != null) {
                    desired.add(rel);
                    if (item.url != null && !item.url.isEmpty()) {
                        urls.put(rel, item.url);
                    }
                    applied++;
                }
            }
        }
        String overrides = Json.str(manifest.get("overrides"), "overrides");
        applied += Modpack.extractPrefix(zip, overrides + "/", instanceDir, l);
        return applied;
    }

    // ------------------------------------------------------------------ 内部：元数据

    private static Meta currentMeta(File gameDir, String instanceId, InstallRecord record) {
        Meta meta = new Meta();
        meta.mcVersion = record != null && record.mc != null ? record.mc : "";
        meta.loaderType = record != null && record.loaderType != null ? record.loaderType : "";
        meta.loaderVersion = record != null && record.loaderVersion != null
                ? record.loaderVersion : "";
        if (meta.mcVersion.isEmpty()) {
            String mc = Mods.mcVersionOf(gameDir, instanceId);
            meta.mcVersion = mc == null ? "" : mc;
        }
        if (meta.loaderType.isEmpty()) {
            String loader = Mods.loaderOf(gameDir, instanceId);
            meta.loaderType = loader == null ? "" : loader.toLowerCase(Locale.ROOT);
        }
        if (meta.loaderVersion.isEmpty() && !meta.loaderType.isEmpty()) {
            String loaderId = record != null && record.loaderId != null ? record.loaderId : "";
            if (loaderId.isEmpty()) {
                loaderId = findLoaderVersionId(gameDir, instanceId);
            }
            String version = Modpack.loaderVersionOf(loaderId, meta.loaderType, meta.mcVersion);
            meta.loaderVersion = version == null ? "" : version;
        }
        return meta;
    }

    private static String findLoaderVersionId(File gameDir, String instanceId) {
        String id = instanceId;
        for (int depth = 0; depth < 8 && id != null && !id.isEmpty(); depth++) {
            File json = new File(new File(new File(gameDir, "versions"), id), id + ".json");
            if (!json.isFile()) {
                return "";
            }
            try {
                Map<String, Object> m = Json.obj(Json.parse(
                        new String(Files.readAllBytes(json.toPath()), StandardCharsets.UTF_8)));
                String parent = m == null ? "" : Json.str(m.get("inheritsFrom"), "");
                if (parent.isEmpty()) {
                    return "";
                }
                if (Mods.loaderOf(parent) != null) {
                    return parent;
                }
                id = parent;
            } catch (Exception e) {
                return "";
            }
        }
        return "";
    }

    private static Meta packMeta(ZipFile zip, Modpack.Format format, Modpack.Result info) {
        Meta meta = new Meta();
        meta.mcVersion = info.mcVersion == null ? "" : info.mcVersion;
        if (format == Modpack.Format.MODRINTH) {
            Map<String, Object> index = Json.obj(Json.parse(
                    Modpack.readText(zip, "modrinth.index.json")));
            Map<String, Object> deps = index == null ? null : Json.obj(index.get("dependencies"));
            if (deps != null) {
                for (String key : new String[]{"fabric-loader", "quilt-loader", "forge", "neoforge"}) {
                    String value = Json.str(deps.get(key), "");
                    if (!value.isEmpty()) {
                        meta.loaderType = key.substring(0, key.indexOf('-') > 0
                                ? key.indexOf('-') : key.length());
                        meta.loaderVersion = value;
                        break;
                    }
                }
            }
        } else if (format == Modpack.Format.MULTIMC) {
            Map<String, Object> pack = Json.obj(Json.parse(
                    Modpack.readText(zip, "mmc-pack.json")));
            List<Object> components = pack == null ? null : Json.list(pack.get("components"));
            if (components != null) {
                for (Object o : components) {
                    Map<String, Object> c = Json.obj(o);
                    if (c == null) {
                        continue;
                    }
                    String uid = Json.str(c.get("uid"), "");
                    String version = Json.str(c.get("version"), "");
                    if ("net.fabricmc.fabric-loader".equals(uid)) {
                        meta.loaderType = "fabric";
                        meta.loaderVersion = version;
                    } else if ("org.quiltmc.quilt-loader".equals(uid)) {
                        meta.loaderType = "quilt";
                        meta.loaderVersion = version;
                    } else if ("net.minecraftforge".equals(uid)) {
                        meta.loaderType = "forge";
                        meta.loaderVersion = version;
                    } else if ("net.neoforged".equals(uid)) {
                        meta.loaderType = "neoforge";
                        meta.loaderVersion = version;
                    }
                }
            }
        } else if (format == Modpack.Format.CURSEFORGE) {
            Map<String, Object> manifest = Json.obj(Json.parse(
                    Modpack.readText(zip, "manifest.json")));
            Map<String, Object> mc = manifest == null ? null : Json.obj(manifest.get("minecraft"));
            List<Object> loaders = mc == null ? null : Json.list(mc.get("modLoaders"));
            if (loaders != null) {
                for (Object o : loaders) {
                    Map<String, Object> lm = Json.obj(o);
                    String id = lm == null ? "" : Json.str(lm.get("id"), "");
                    if (id.isEmpty()) {
                        continue;
                    }
                    int dash = id.indexOf('-');
                    String key = dash > 0 ? id.substring(0, dash) : id;
                    meta.loaderType = "fabric".equals(key) ? "fabric"
                            : "quilt".equals(key) ? "quilt"
                            : "neoforge".equals(key) ? "neoforge"
                            : "forge".equals(key) ? "forge" : key;
                    meta.loaderVersion = dash > 0 ? id.substring(dash + 1) : "";
                    break;
                }
            }
        }
        if (meta.loaderType.isEmpty() && info.loaderName != null) {
            String n = info.loaderName.toLowerCase(Locale.ROOT);
            if (n.contains("fabric")) meta.loaderType = "fabric";
            else if (n.contains("quilt")) meta.loaderType = "quilt";
            else if (n.contains("neoforge")) meta.loaderType = "neoforge";
            else if (n.contains("forge")) meta.loaderType = "forge";
        }
        return meta;
    }

    private static Meta packMetaFromInfo(Modpack.Result info, Preview preview) {
        Meta meta = new Meta();
        meta.mcVersion = info.mcVersion == null ? "" : info.mcVersion;
        meta.loaderType = preview.loaderType == null ? "" : preview.loaderType;
        meta.loaderVersion = preview.loaderVersion == null ? "" : preview.loaderVersion;
        return meta;
    }

    private static String modrinthLoaderKey(String loaderType) {
        if ("fabric".equalsIgnoreCase(loaderType)) return "fabric-loader";
        if ("quilt".equalsIgnoreCase(loaderType)) return "quilt-loader";
        if ("forge".equalsIgnoreCase(loaderType)) return "forge";
        if ("neoforge".equalsIgnoreCase(loaderType)) return "neoforge";
        return null;
    }

    private static String relative(File base, File file) {
        try {
            String root = base.getCanonicalPath();
            String path = file.getCanonicalPath();
            if (path.startsWith(root + File.separator)) {
                return path.substring(root.length() + 1).replace(File.separatorChar, '/');
            }
        } catch (IOException ignored) {
            // 忽略
        }
        return null;
    }

    private static String timestamp() {
        String text = Instant.now().toString().replace("-", "").replace(":", "")
                .replace("T", "-").replace("Z", "");
        int dot = text.indexOf('.');
        if (dot > 0) {
            text = text.substring(0, dot);
        }
        return text;
    }

    private static String safeName(String value) {
        if (value == null) {
            return "";
        }
        String safe = value.replaceAll("[^A-Za-z0-9._-]", "_").replaceAll("^\\.+", "");
        return safe.length() > 80 ? safe.substring(0, 80) : safe;
    }

    private static void writeBytes(ZipOutputStream zip, String name, byte[] bytes)
            throws IOException {
        ZipEntry entry = new ZipEntry(name);
        entry.setTime(0L);
        zip.putNextEntry(entry);
        zip.write(bytes);
        zip.closeEntry();
    }

    private static void writeFile(ZipOutputStream zip, String name, File file)
            throws IOException {
        ZipEntry entry = new ZipEntry(name);
        entry.setTime(0L);
        zip.putNextEntry(entry);
        InputStream in = Files.newInputStream(file.toPath());
        try {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) {
                zip.write(buf, 0, n);
            }
        } finally {
            in.close();
            zip.closeEntry();
        }
    }

    private static void replaceAtomically(File temp, File target) throws IOException {
        try {
            Files.move(temp.toPath(), target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException atomicFailure) {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format("%02x", b & 0xff));
        }
        return sb.toString();
    }
}
