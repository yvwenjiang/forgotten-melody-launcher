/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.mc;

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
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * 实例快照与回滚。
 *
 * <p>默认快照实例的模组、配置、资源包、光影和核心配置文本，**不包含**存档、
 * 日志、崩溃报告、截图与运行期缓存；因此回滚不会覆盖玩家存档。
 * 快照写入 {@code ~/.forgotten-melody/snapshots/<实例 ID>/<快照 ID>.zip}，
 * 每份包含 {@code manifest.json} 与 {@code payload/} 下的受管文件。
 *
 * <p>恢复前会自动创建一份“回滚前”快照，所以一次误操作仍可再回滚回去。
 */
public final class InstanceSnapshot {

    public static final String DIR_NAME = "snapshots";
    private static final int MAX_FILES = 100_000;
    private static final long MAX_TOTAL_BYTES = 2L * 1024 * 1024 * 1024;

    private static final String[] SKIP_DIRS = {
            "logs", "crash-reports", "screenshots", ".cache", "debug", "temp", "tmp",
            "natives", "versions", "libraries", "assets"
    };

    private InstanceSnapshot() {
    }

    /** 快照摘要。 */
    public static final class Info {
        public String id = "";
        public String instanceId = "";
        public String label = "";
        public String createdAt = "";
        public long createdAtMillis;
        public int files;
        public long bytes;
        public boolean includeSaves;

        public Map<String, Object> toMap() {
            Map<String, Object> out = new LinkedHashMap<String, Object>();
            out.put("id", id);
            out.put("instanceId", instanceId);
            out.put("label", label == null ? "" : label);
            out.put("createdAt", createdAt == null ? "" : createdAt);
            out.put("createdAtMillis", Long.valueOf(createdAtMillis));
            out.put("files", Integer.valueOf(files));
            out.put("bytes", Long.valueOf(bytes));
            out.put("includeSaves", Boolean.valueOf(includeSaves));
            return out;
        }
    }

    /** 回滚结果。 */
    public static final class RestoreResult {
        public Info snapshot;
        public Info preRollback;
        public int restored;
        public int removed;

        public Map<String, Object> toMap() {
            Map<String, Object> out = new LinkedHashMap<String, Object>();
            out.put("snapshot", snapshot == null ? null : snapshot.toMap());
            out.put("preRollback", preRollback == null ? null : preRollback.toMap());
            out.put("restored", Integer.valueOf(restored));
            out.put("removed", Integer.valueOf(removed));
            return out;
        }
    }

    /** 快照文件条目。 */
    public static final class Entry {
        public String path = "";
        public long size;
        public String sha1 = "";
        public boolean includeSaves;

        public Map<String, Object> toMap() {
            Map<String, Object> out = new LinkedHashMap<String, Object>();
            out.put("path", path);
            out.put("size", Long.valueOf(size));
            out.put("sha1", sha1 == null ? "" : sha1);
            out.put("includeSaves", Boolean.valueOf(includeSaves));
            return out;
        }
    }

    /** 快照根目录。 */
    public static File rootDir() {
        return new File(Paths.root(), DIR_NAME);
    }

    /**
     * 收集受管文件。返回相对路径（用 / 分隔）到文件的映射，按路径排序。
     * 跳过符号链接和运行期目录；{@code includeSaves} 为 false 时跳过 saves。
     */
    public static Map<String, File> collectFiles(File instanceDir, boolean includeSaves)
            throws IOException {
        Map<String, File> out = new LinkedHashMap<String, File>();
        if (instanceDir == null || !instanceDir.isDirectory()) {
            return out;
        }
        PathsSafe root = new PathsSafe(instanceDir);
        collect(root, instanceDir, "", includeSaves, out, 0);
        List<String> keys = new ArrayList<String>(out.keySet());
        Collections.sort(keys);
        Map<String, File> sorted = new LinkedHashMap<String, File>();
        for (String key : keys) {
            sorted.put(key, out.get(key));
        }
        return sorted;
    }

    private static void collect(PathsSafe root, File dir, String prefix, boolean includeSaves,
                                Map<String, File> out, int depth) throws IOException {
        if (depth > 32 || out.size() >= MAX_FILES) {
            return;
        }
        File[] children = dir.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            if (Files.isSymbolicLink(child.toPath())) {
                continue;
            }
            String name = child.getName();
            String lower = name.toLowerCase(Locale.ROOT);
            String rel = prefix.isEmpty() ? name : prefix + "/" + name;
            if (child.isDirectory()) {
                if (shouldSkipDir(lower, includeSaves)) {
                    continue;
                }
                if (Files.isSymbolicLink(child.toPath())) {
                    continue;
                }
                collect(root, child, rel, includeSaves, out, depth + 1);
            } else if (child.isFile()) {
                if (isTransientFile(lower) || (!includeSaves && inSaves(rel))) {
                    continue;
                }
                if (!root.contains(child)) {
                    continue;
                }
                out.put(rel, child);
            }
        }
    }

    private static boolean shouldSkipDir(String name, boolean includeSaves) {
        if ("saves".equals(name)) {
            return !includeSaves;
        }
        for (String skip : SKIP_DIRS) {
            if (skip.equals(name)) {
                return true;
            }
        }
        return false;
    }

    private static boolean inSaves(String rel) {
        String lower = rel.toLowerCase(Locale.ROOT);
        return lower.equals("saves") || lower.startsWith("saves/");
    }

    private static boolean isTransientFile(String lower) {
        return lower.endsWith(".part") || lower.endsWith(".tmp")
                || lower.endsWith(".restore.tmp");
    }

    /** 创建一个实例快照。 */
    public static Info create(File instanceDir, String instanceId, String label,
                              boolean includeSaves) throws IOException {
        if (instanceDir == null || !instanceDir.isDirectory()) {
            throw new IOException("实例目录不存在：" + instanceDir);
        }
        String safeInstance = safeName(instanceId);
        if (safeInstance.isEmpty()) {
            throw new IOException("实例 ID 无效");
        }
        Map<String, File> files = collectFiles(instanceDir, includeSaves);
        List<Entry> entries = new ArrayList<Entry>();
        long total = 0;
        for (Map.Entry<String, File> item : files.entrySet()) {
            File file = item.getValue();
            long size = file.length();
            total += size;
            if (total > MAX_TOTAL_BYTES) {
                throw new IOException("实例文件超过快照上限（2 GB），请清理日志/资源后再试");
            }
            Entry entry = new Entry();
            entry.path = item.getKey();
            entry.size = size;
            entry.sha1 = Digest.sha1(file);
            if (entry.sha1 == null) {
                entry.sha1 = "";
            }
            entry.includeSaves = includeSaves;
            entries.add(entry);
        }
        String now = Instant.now().toString();
        String id = uniqueId(safeInstance, now);
        File dir = snapshotDir(instanceId);
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
            throw new IOException("无法创建快照目录：" + dir);
        }
        File target = new File(dir, id + ".zip");
        File temp = new File(target.getAbsolutePath() + ".tmp");
        Map<String, Object> manifest = new LinkedHashMap<String, Object>();
        manifest.put("schema", "melody-instance-snapshot/1");
        manifest.put("id", id);
        manifest.put("instanceId", instanceId == null ? "" : instanceId);
        manifest.put("label", label == null ? "" : label);
        manifest.put("createdAt", now);
        manifest.put("createdAtMillis", Long.valueOf(System.currentTimeMillis()));
        manifest.put("includeSaves", Boolean.valueOf(includeSaves));
        manifest.put("files", entriesToJson(entries));
        manifest.put("totalBytes", Long.valueOf(total));
        try {
            ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(temp),
                    StandardCharsets.UTF_8);
            try {
                writeEntry(zip, "manifest.json",
                        Json.stringify(manifest).getBytes(StandardCharsets.UTF_8));
                for (Entry entry : entries) {
                    File file = files.get(entry.path);
                    writeFileEntry(zip, "payload/" + entry.path, file);
                }
            } finally {
                zip.close();
            }
            replaceAtomically(temp, target);
        } catch (IOException e) {
            temp.delete();
            throw e;
        }
        Info info = new Info();
        info.id = id;
        info.instanceId = instanceId == null ? "" : instanceId;
        info.label = label == null ? "" : label;
        info.createdAt = now;
        info.createdAtMillis = System.currentTimeMillis();
        info.files = entries.size();
        info.bytes = total;
        info.includeSaves = includeSaves;
        return info;
    }

    private static List<Object> entriesToJson(List<Entry> entries) {
        List<Object> list = new ArrayList<Object>();
        for (Entry entry : entries) {
            list.add(entry.toMap());
        }
        return list;
    }

    private static void writeEntry(ZipOutputStream zip, String name, byte[] bytes)
            throws IOException {
        ZipEntry entry = new ZipEntry(name);
        entry.setTime(0L);
        zip.putNextEntry(entry);
        zip.write(bytes);
        zip.closeEntry();
    }

    private static void writeFileEntry(ZipOutputStream zip, String name, File file)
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

    /** 列出某实例的全部快照，新的在前。 */
    public static List<Info> list(String instanceId) {
        List<Info> out = new ArrayList<Info>();
        File dir = snapshotDir(instanceId);
        File[] files = dir.listFiles();
        if (files == null) {
            return out;
        }
        for (File file : files) {
            if (!file.isFile() || !file.getName().endsWith(".zip")) {
                continue;
            }
            Info info = readInfo(file);
            if (info != null) {
                out.add(info);
            }
        }
        Collections.sort(out, new Comparator<Info>() {
            @Override
            public int compare(Info a, Info b) {
                return Long.compare(b.createdAtMillis, a.createdAtMillis);
            }
        });
        return out;
    }

    public static Info get(String instanceId, String snapshotId) {
        File file = snapshotFile(instanceId, snapshotId);
        return file == null ? null : readInfo(file);
    }

    private static Info readInfo(File zipFile) {
        ZipFile zip = null;
        try {
            zip = new ZipFile(zipFile);
            ZipEntry entry = zip.getEntry("manifest.json");
            if (entry == null) {
                return null;
            }
            InputStream in = zip.getInputStream(entry);
            java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bytes.write(buf, 0, n);
                if (bytes.size() > 16 * 1024 * 1024) {
                    in.close();
                    return null;
                }
            }
            in.close();
            Map<String, Object> m = Json.obj(Json.parse(
                    new String(bytes.toByteArray(), StandardCharsets.UTF_8)));
            if (m == null) {
                return null;
            }
            Info info = new Info();
            info.id = Json.str(m.get("id"), "");
            info.instanceId = Json.str(m.get("instanceId"), "");
            info.label = Json.str(m.get("label"), "");
            info.createdAt = Json.str(m.get("createdAt"), "");
            info.createdAtMillis = Json.lng(m.get("createdAtMillis"), 0);
            info.files = Json.list(m.get("files")) == null ? 0 : Json.list(m.get("files")).size();
            info.bytes = Json.lng(m.get("totalBytes"), 0);
            info.includeSaves = Json.bool(m.get("includeSaves"), false);
            if (info.id.isEmpty()) {
                info.id = zipFile.getName().replaceFirst("\\.zip$", "");
            }
            return info;
        } catch (Exception e) {
            return null;
        } finally {
            if (zip != null) {
                try {
                    zip.close();
                } catch (IOException ignored) {
                    // 忽略
                }
            }
        }
    }

    /** 恢复快照，并在恢复前自动保存当前状态。 */
    public static RestoreResult restore(File instanceDir, String instanceId, String snapshotId)
            throws IOException {
        SnapshotData data = readSnapshot(instanceId, snapshotId);
        if (data == null) {
            throw new IOException("快照不存在：" + snapshotId);
        }
        Info pre = create(instanceDir, instanceId,
                "rollback-before:" + snapshotId, data.info.includeSaves);
        RestoreResult result = new RestoreResult();
        result.snapshot = data.info;
        result.preRollback = pre;
        try {
            int[] counts = apply(instanceDir, data);
            result.restored = counts[0];
            result.removed = counts[1];
            return result;
        } catch (IOException e) {
            // 恢复中途失败：尽量自动回到恢复前状态。
            try {
                SnapshotData preData = readSnapshot(instanceId, pre.id);
                if (preData != null) {
                    apply(instanceDir, preData);
                }
            } catch (IOException ignored) {
                // 保留原异常
            }
            throw e;
        }
    }

    /** 供升级失败时自动回滚；不会额外再创建“回滚前”快照。 */
    static void rollbackNow(File instanceDir, String instanceId, String snapshotId)
            throws IOException {
        SnapshotData data = readSnapshot(instanceId, snapshotId);
        if (data == null) {
            throw new IOException("快照不存在：" + snapshotId);
        }
        apply(instanceDir, data);
    }

    private static final class SnapshotData {
        Info info;
        List<Entry> entries = new ArrayList<Entry>();
        File zip;
    }

    private static SnapshotData readSnapshot(String instanceId, String snapshotId)
            throws IOException {
        File file = snapshotFile(instanceId, snapshotId);
        if (file == null || !file.isFile()) {
            return null;
        }
        ZipFile zip = null;
        try {
            zip = new ZipFile(file);
            ZipEntry entry = zip.getEntry("manifest.json");
            if (entry == null) {
                throw new IOException("快照缺少清单：" + snapshotId);
            }
            InputStream in = zip.getInputStream(entry);
            java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bytes.write(buf, 0, n);
                if (bytes.size() > 16 * 1024 * 1024) {
                    throw new IOException("快照清单过大");
                }
            }
            in.close();
            Map<String, Object> m = Json.obj(Json.parse(
                    new String(bytes.toByteArray(), StandardCharsets.UTF_8)));
            if (m == null || !"melody-instance-snapshot/1".equals(Json.str(m.get("schema"), ""))) {
                throw new IOException("快照清单格式无效");
            }
            SnapshotData data = new SnapshotData();
            data.zip = file;
            data.info = new Info();
            data.info.id = Json.str(m.get("id"), snapshotId);
            data.info.instanceId = Json.str(m.get("instanceId"), instanceId);
            data.info.label = Json.str(m.get("label"), "");
            data.info.createdAt = Json.str(m.get("createdAt"), "");
            data.info.createdAtMillis = Json.lng(m.get("createdAtMillis"), 0);
            data.info.includeSaves = Json.bool(m.get("includeSaves"), false);
            List<Object> list = Json.list(m.get("files"));
            if (list != null) {
                for (Object o : list) {
                    Map<String, Object> fm = Json.obj(o);
                    if (fm == null) {
                        continue;
                    }
                    String path = Json.str(fm.get("path"), "");
                    if (!safeRelative(path) || (!data.info.includeSaves && inSaves(path))) {
                        continue;
                    }
                    Entry e = new Entry();
                    e.path = path;
                    e.size = Json.lng(fm.get("size"), 0);
                    e.sha1 = Json.str(fm.get("sha1"), "");
                    e.includeSaves = data.info.includeSaves;
                    data.entries.add(e);
                }
            }
            data.info.files = data.entries.size();
            data.info.bytes = Json.lng(m.get("totalBytes"), 0);
            return data;
        } catch (Exception e) {
            if (e instanceof IOException) {
                throw (IOException) e;
            }
            throw new IOException("读取快照失败：" + e.getMessage(), e);
        } finally {
            if (zip != null) {
                try {
                    zip.close();
                } catch (IOException ignored) {
                    // 忽略
                }
            }
        }
    }

    /** 将快照内容应用到实例；返回 {restored, removed}。 */
    private static int[] apply(File instanceDir, SnapshotData data) throws IOException {
        if (instanceDir == null || !instanceDir.isDirectory()) {
            throw new IOException("实例目录不存在：" + instanceDir);
        }
        PathsSafe root = new PathsSafe(instanceDir);
        Map<String, Entry> wanted = new LinkedHashMap<String, Entry>();
        for (Entry e : data.entries) {
            if (safeRelative(e.path)) {
                wanted.put(e.path, e);
            }
        }
        Map<String, File> current = collectFiles(instanceDir, data.info.includeSaves);
        int removed = 0;
        for (Map.Entry<String, File> item : current.entrySet()) {
            if (wanted.containsKey(item.getKey())) {
                continue;
            }
            if (Files.isSymbolicLink(item.getValue().toPath())) {
                continue;
            }
            if (!root.contains(item.getValue())) {
                continue;
            }
            if (Files.deleteIfExists(item.getValue().toPath())) {
                removed++;
            }
        }
        int restored = 0;
        ZipFile zip = new ZipFile(data.zip);
        try {
            for (Entry e : data.entries) {
                File dest = new File(instanceDir, e.path.replace('/', File.separatorChar));
                if (!root.contains(dest)) {
                    throw new IOException("快照条目路径不安全：" + e.path);
                }
                ZipEntry ze = zip.getEntry("payload/" + e.path);
                if (ze == null) {
                    throw new IOException("快照缺少文件：" + e.path);
                }
                File parent = dest.getParentFile();
                if (parent != null && !parent.isDirectory() && !parent.mkdirs()
                        && !parent.isDirectory()) {
                    throw new IOException("无法创建目录：" + parent);
                }
                if (Files.isSymbolicLink(dest.toPath())) {
                    throw new IOException("目标路径是链接：" + e.path);
                }
                File temp = new File(dest.getAbsolutePath() + ".restore.tmp");
                InputStream in = zip.getInputStream(ze);
                OutputStream out = new FileOutputStream(temp);
                try {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                    }
                } finally {
                    out.close();
                    in.close();
                }
                if (e.size > 0 && temp.length() != e.size) {
                    temp.delete();
                    throw new IOException("快照文件大小不符：" + e.path);
                }
                if (e.sha1 != null && !e.sha1.isEmpty()
                        && !com.forgottenmelody.util.Digest.sha1Matches(temp, e.sha1)) {
                    temp.delete();
                    throw new IOException("快照文件校验失败：" + e.path);
                }
                replaceAtomically(temp, dest);
                restored++;
            }
        } finally {
            try {
                zip.close();
            } catch (IOException ignored) {
                // 忽略
            }
        }
        cleanupEmptyDirs(instanceDir, data.info.includeSaves);
        return new int[]{restored, removed};
    }

    private static void cleanupEmptyDirs(File dir, boolean includeSaves) {
        File[] children = dir.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            if (!child.isDirectory() || Files.isSymbolicLink(child.toPath())) {
                continue;
            }
            if (shouldSkipDir(child.getName().toLowerCase(Locale.ROOT), includeSaves)) {
                continue;
            }
            cleanupEmptyDirs(child, includeSaves);
            String[] left = child.list();
            if (left != null && left.length == 0) {
                child.delete();
            }
        }
    }

    public static boolean delete(String instanceId, String snapshotId) {
        File file = snapshotFile(instanceId, snapshotId);
        if (file == null || !file.isFile()) {
            return false;
        }
        return file.delete();
    }

    /** 最近一次快照（按创建时间），没有返回 null。 */
    public static Info latest(String instanceId) {
        List<Info> all = list(instanceId);
        return all.isEmpty() ? null : all.get(0);
    }

    private static File snapshotFile(String instanceId, String snapshotId) {
        if (safeName(snapshotId).isEmpty() || !snapshotId.matches("[A-Za-z0-9._-]+")) {
            return null;
        }
        File dir = snapshotDir(instanceId);
        File file = new File(dir, snapshotId + ".zip");
        if (!file.getParentFile().equals(dir)) {
            return null;
        }
        return file;
    }

    private static File snapshotDir(String instanceId) {
        String safeInstance = safeName(instanceId);
        if (safeInstance.isEmpty()) {
            return new File(rootDir(), "invalid");
        }
        return new File(rootDir(), safeInstance);
    }

    private static String uniqueId(String safeInstance, String now) {
        String base = "snap-" + now.replace("-", "").replace(":", "")
                .replace("T", "-").replace("Z", "");
        int dot = base.indexOf('.');
        if (dot > 0) {
            base = base.substring(0, dot);
        }
        if (base.length() > 40) {
            base = base.substring(0, 40);
        }
        File dir = snapshotDir(safeInstance);
        String candidate = base;
        int index = 2;
        while (new File(dir, candidate + ".zip").exists()) {
            candidate = base + "-" + index++;
        }
        return candidate;
    }

    private static String safeName(String value) {
        if (value == null) {
            return "";
        }
        String safe = value.replaceAll("[^A-Za-z0-9._-]", "_").replaceAll("^\\.+", "");
        return safe.length() > 80 ? safe.substring(0, 80) : safe;
    }

    static boolean safeRelative(String path) {
        if (path == null || path.isEmpty() || path.startsWith("/") || path.endsWith("/")
                || path.contains("\\") || path.contains(":") || path.contains("..")) {
            return false;
        }
        if (path.equals("manifest.json")) {
            return false;
        }
        return true;
    }

    private static void replaceAtomically(File temp, File target) throws IOException {
        try {
            Files.move(temp.toPath(), target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException atomicFailure) {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static final class PathsSafe {
        private final java.nio.file.Path root;

        PathsSafe(File dir) throws IOException {
            this.root = dir.toPath().toAbsolutePath().normalize().toRealPath();
        }

        boolean contains(File file) {
            try {
                java.nio.file.Path path = file.toPath().toAbsolutePath().normalize();
                if (!path.startsWith(root)) {
                    return false;
                }
                for (java.nio.file.Path p = path; p != null; p = p.getParent()) {
                    if (Files.notExists(p)) {
                        continue;
                    }
                    if (Files.isSymbolicLink(p) || !p.equals(p.toRealPath())) {
                        return false;
                    }
                    if (!p.equals(path) && !Files.isDirectory(p)) {
                        return false;
                    }
                }
                return true;
            } catch (IOException e) {
                return false;
            }
        }
    }
}
