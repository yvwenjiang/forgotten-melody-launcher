/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.mc;

import com.forgottenmelody.util.Json;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 已安装版本的完整性校验与修复。
 *
 * <p>「已安装」只代表 {@code versions/<id>/<id>.json} 存在，磁盘上的文件仍可能因为
 * 磁盘错误、下载中断、手动改动而损坏（典型症状：启动后立即退出、找不到主类、
 * 资源缺失导致黑屏）。这里按版本 JSON 声明的清单逐项核对：
 *
 * <ul>
 *   <li>版本 JSON 本身（含 {@code inheritsFrom} 父版本）；</li>
 *   <li>客户端 jar 的大小 / SHA-1；</li>
 *   <li>运行库 jar（按当前系统与位数筛选）的大小 / SHA-1；</li>
 *   <li>资源索引文件，以及索引中每个资源对象的存在与大小；</li>
 *   <li>旧版需要解压的 natives 目录。</li>
 * </ul>
 *
 * <p>深度校验（{@code deep=true}）额外计算 SHA-1；普通校验只比较文件大小，
 * 几秒内即可完成，适合每次打开版本管理时执行。修复方式为删除损坏文件后
 * 走正常下载链路（{@link MinecraftLauncher#prepare}）重新获取。
 */
public final class VersionIntegrity {

    /** 单个问题。 */
    public static final class Problem {
        /** 归类：版本 JSON / 客户端 jar / 运行库 / 资源索引 / 资源对象 / 原生库。 */
        public final String kind;
        public final File file;
        public final String detail;
        /** 是否可以通过重新下载修复。 */
        public final boolean repairable;

        Problem(String kind, File file, String detail, boolean repairable) {
            this.kind = kind;
            this.file = file;
            this.detail = detail;
            this.repairable = repairable;
        }

        @Override
        public String toString() {
            String name = file == null ? "" : file.getName();
            return "[" + kind + "] " + name + " — " + detail;
        }
    }

    /** 一次校验的完整结果。 */
    public static final class Report {
        public final String versionId;
        public final boolean deep;
        public final List<Problem> problems = new ArrayList<Problem>();
        /** 校验过的文件数量（含正常文件）。 */
        public int checked;
        /** 需要修复的文件（去重后）。 */
        public final List<File> repairable = new ArrayList<File>();
        /** 版本 JSON 缺失或损坏：修复时只需重新拉取清单。 */
        public boolean missingVersionJson;

        Report(String versionId, boolean deep) {
            this.versionId = versionId;
            this.deep = deep;
        }

        public boolean isHealthy() {
            return problems.isEmpty();
        }

        public int errors() {
            return problems.size();
        }

        public String summary() {
            if (problems.isEmpty()) {
                return versionId + "：校验通过（" + checked + " 个文件）";
            }
            int fixable = 0;
            for (Problem p : problems) {
                if (p.repairable) {
                    fixable++;
                }
            }
            return versionId + "：发现 " + problems.size() + " 处问题，其中 "
                    + fixable + " 处可自动修复";
        }

        public String text() {
            if (problems.isEmpty()) {
                return "未发现损坏文件，共校验 " + checked + " 个文件"
                        + (deep ? "（含 SHA-1）" : "（仅大小）") + "。";
            }
            StringBuilder sb = new StringBuilder();
            for (Problem p : problems) {
                sb.append(p.toString());
                if (p.file != null) {
                    sb.append("\n    ").append(p.file.getAbsolutePath());
                }
                sb.append('\n');
            }
            sb.append('\n').append(summary());
            return sb.toString();
        }
    }

    /** 校验回调：日志、进度、取消。 */
    public interface Listener {
        void onLog(String line);

        void onProgress(int done, int total);

        boolean isCancelled();
    }

    private VersionIntegrity() {
    }

    /** 普通校验（只比较文件大小）。 */
    public static Report check(File gameDir, String versionId) throws Exception {
        return check(gameDir, versionId, false, null);
    }

    /**
     * 校验一个已安装版本。
     *
     * @param deep 是否计算 SHA-1（更慢，能发现同大小的位翻转）
     */
    public static Report check(File gameDir, String versionId, boolean deep, Listener listener)
            throws Exception {
        Report report = new Report(versionId, deep);
        File versionsDir = new File(gameDir, "versions");
        File dir = new File(versionsDir, versionId);
        File jsonFile = new File(dir, versionId + ".json");

        log(listener, "校验版本：" + versionId + (deep ? "（深度校验）" : ""));

        // 1. 版本 JSON（缺失时只能重新拉取清单）
        VersionInfo info = null;
        if (!jsonFile.isFile() || jsonFile.length() == 0) {
            report.missingVersionJson = true;
            report.problems.add(new Problem("版本 JSON", jsonFile,
                    "缺失，无法确定该版本的依赖清单", true));
        } else {
            try {
                info = VersionInfo.parse(new String(Files.readAllBytes(jsonFile.toPath()),
                        StandardCharsets.UTF_8));
                report.checked++;
            } catch (Exception e) {
                report.missingVersionJson = true;
                report.problems.add(new Problem("版本 JSON", jsonFile,
                        "无法解析：" + brief(e.getMessage()), true));
            }
        }

        if (info == null) {
            // 没有清单就只能报告到这一步；修复时重新下载 JSON 与其他文件。
            report.repairable.add(jsonFile);
            log(listener, report.summary());
            return report;
        }

        // 2. 父版本 JSON（Forge/Fabric 等继承版本）
        VersionInfo merged = info;
        String parentId = info.inheritsFrom;
        int guard = 0;
        while (parentId != null && !parentId.isEmpty() && guard++ < 8) {
            File parentJson = new File(new File(versionsDir, parentId), parentId + ".json");
            if (!parentJson.isFile()) {
                report.problems.add(new Problem("父版本 JSON", parentJson,
                        "缺失（" + parentId + "），修复会重新下载该版本", true));
                report.repairable.add(parentJson);
                break;
            }
            try {
                VersionInfo parent = VersionInfo.parse(new String(
                        Files.readAllBytes(parentJson.toPath()), StandardCharsets.UTF_8));
                report.checked++;
                merged.merge(parent);
                parentId = parent.inheritsFrom;
            } catch (Exception e) {
                report.problems.add(new Problem("父版本 JSON", parentJson,
                        "无法解析：" + brief(e.getMessage()), true));
                report.repairable.add(parentJson);
                break;
            }
        }

        if (listener != null && listener.isCancelled()) {
            throw new IOException("已取消校验");
        }

        // 3. 客户端 jar
        File clientJar = resolveClientJar(versionsDir, info, merged);
        checkClientJar(report, info, merged, clientJar, deep);

        // 4. 运行库
        List<File> libraries = new ArrayList<File>();
        String os = MinecraftLauncher.osName();
        String arch = MinecraftLauncher.osArch();
        for (VersionInfo.Library lib : merged.libraries) {
            if (!applies(lib, os, arch)) {
                continue;
            }
            // 旧式 natives 库（如 lwjgl-platform）只有分类器、没有主构件，不能按主构件校验。
            boolean hasArtifact = lib.artifactPath != null || lib.artifactUrl != null
                    || (lib.natives.isEmpty() && lib.classifiers.isEmpty());
            if (hasArtifact) {
                String path = lib.artifactPath != null ? lib.artifactPath : mavenPath(lib, null);
                if (path != null) {
                    File file = new File(new File(gameDir, "libraries"), path);
                    libraries.add(file);
                    checkFile(report, "运行库", file, lib.artifactSize, lib.artifactSha1, deep);
                }
            }
            // natives 分类器同样需要存在
            String classifier = nativeClassifier(lib, os);
            if (classifier != null) {
                VersionInfo.Download dl = lib.classifiers.get(classifier);
                if (dl != null) {
                    File nativeJar = new File(new File(gameDir, "libraries"),
                            dl.path != null ? dl.path : mavenPath(lib, classifier));
                    libraries.add(nativeJar);
                    checkFile(report, "原生库", nativeJar, dl.size, dl.sha1, deep);
                }
            }
        }

        // 5. 资源索引与资源对象
        if (merged.assetIndexId != null) {
            File index = new File(new File(new File(gameDir, "assets"), "indexes"),
                    merged.assetIndexId + ".json");
            checkFile(report, "资源索引", index, merged.assetIndexSize, merged.assetIndexSha1, deep);
            if (index.isFile()) {
                checkAssetObjects(report, gameDir, index, listener);
            }
        }

        // 5.5 整合包实例文件（仅深度校验）：按安装记录核对 mods/config 等，
        //     这样「校验/修复」也能发现模组被删/被改坏，而不是只盯着运行库。
        if (deep) {
            InstallRecord record = InstallRecord.read(gameDir, versionId);
            if (record != null && !record.files.isEmpty()) {
                File instanceDir = record.instanceDir(gameDir, versionId);
                int damaged = 0;
                for (InstallRecord.Entry entry : record.files) {
                    if (Modpack.protectedPackPath(entry.path)) continue;
                    File file = new File(instanceDir, entry.path.replace('/', File.separatorChar));
                    if (!file.toPath().toAbsolutePath().normalize().startsWith(instanceDir.toPath().toAbsolutePath().normalize())) continue;
                    report.checked++;
                    boolean bad = !file.isFile() || (entry.size > 0 && file.length() != entry.size);
                    if (!bad && entry.sha1 != null && !entry.sha1.isEmpty()) {
                        String actual = sha1(file);
                        bad = actual != null && !actual.equalsIgnoreCase(entry.sha1);
                    }
                    if (bad) {
                        damaged++;
                        report.problems.add(new Problem("整合包文件", file,
                                "缺失或已损坏（" + entry.path + "）", true));
                        report.repairable.add(file);
                    }
                }
                if (damaged == 0) {
                    log(listener, "整合包环境：" + record.files.size() + " 个文件全部完好");
                } else {
                    log(listener, "整合包环境：" + damaged + " / " + record.files.size()
                            + " 个文件缺失或损坏");
                }
            }
        }

        // 6. 旧版 natives 目录（首次启动会自动解压）
        //    这里只写日志、不计入问题：否则每个刚装好还没启动过的版本都会被判「1 处可修复」，
        //    用户点修复也只是删掉一个不存在的目录，误以为校验坏掉了。
        if (needsNatives(merged)) {
            File natives = new File(new File(versionsDir, merged.id), merged.id + "-natives");
            if (!natives.isDirectory()) {
                log(listener, "原生库尚未解压（首次启动会自动生成）：" + natives.getName());
            }
        }

        log(listener, report.summary());
        return report;
    }

    /**
     * 删除可修复的损坏文件，随后由调用方重新下载。
     *
     * @return 实际删除的文件数量
     */
    public static int deleteBroken(Report report, Listener listener) {
        int removed = 0;
        for (File file : report.repairable) {
            if (file == null || !file.exists()) {
                continue;
            }
            java.nio.file.Path path = file.toPath().toAbsolutePath().normalize();
            try {
                if (!java.nio.file.Files.isRegularFile(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                        || !path.equals(path.toRealPath())) {
                    log(listener, "跳过目录、链接或重定向：" + path);
                    continue;
                }
            } catch (IOException e) {
                log(listener, "无法确认路径，保留原文件：" + path);
                continue;
            }
            if (file.delete()) {
                removed++;
                log(listener, "已删除损坏文件：" + file.getAbsolutePath());
            } else {
                log(listener, "无法删除（可能被占用）：" + file.getAbsolutePath());
            }
        }
        return removed;
    }

    // ---------------------------------------------------------------- 内部实现

    private static void checkClientJar(Report report, VersionInfo info, VersionInfo merged,
                                       File jar, boolean deep) {
        // 继承版本自身没有 client 构件时，检查父版本的 jar。
        VersionInfo owner = info.clientUrl != null ? info
                : (merged.clientUrl != null ? merged : info);
        if (owner.clientUrl == null) {
            // 没有声明 client（例如仅安装库的整合包），只要求 jar 存在。
            if (jar == null || !jar.isFile()) {
                report.problems.add(new Problem("客户端 jar", jar, "缺失", true));
                if (jar != null) {
                    report.repairable.add(jar);
                }
            } else {
                report.checked++;
            }
            return;
        }
        File target = jar == null ? new File(owner.jarName == null ? "client.jar" : owner.jarName) : jar;
        checkFile(report, "客户端 jar", target, owner.clientSize, owner.clientSha1, deep);
    }

    private static void checkFile(Report report, String kind, File file, long size, String sha1,
                                  boolean deep) {
        report.checked++;
        if (file == null) {
            return;
        }
        if (!file.isFile()) {
            report.problems.add(new Problem(kind, file, "缺失", true));
            report.repairable.add(file);
            return;
        }
        if (size > 0 && file.length() != size) {
            report.problems.add(new Problem(kind, file,
                    "大小不符（期望 " + size + "，实际 " + file.length() + "）", true));
            report.repairable.add(file);
            return;
        }
        if (deep && sha1 != null && !sha1.isEmpty()) {
            String actual = sha1(file);
            if (actual != null && !actual.equalsIgnoreCase(sha1)) {
                report.problems.add(new Problem(kind, file,
                        "SHA-1 不符（期望 " + shortSha(sha1) + "，实际 " + shortSha(actual) + "）", true));
                report.repairable.add(file);
            }
        }
    }

    private static void checkAssetObjects(Report report, File gameDir, File index, Listener l)
            throws Exception {
        Map<String, Object> root = Json.obj(Json.parse(new String(
                Files.readAllBytes(index.toPath()), StandardCharsets.UTF_8)));
        if (root == null) {
            return;
        }
        Map<String, Object> objects = Json.obj(root.get("objects"));
        if (objects == null || objects.isEmpty()) {
            return;
        }
        File objectsDir = new File(new File(gameDir, "assets"), "objects");
        int total = objects.size();
        int done = 0;
        int missing = 0;
        for (Map.Entry<String, Object> e : objects.entrySet()) {
            done++;
            Map<String, Object> o = Json.obj(e.getValue());
            String hash = o == null ? null : Json.str(o.get("hash"));
            if (hash == null || hash.length() < 2) {
                continue;
            }
            long size = o == null ? 0 : Json.lng(o.get("size"), 0);
            File file = new File(objectsDir, hash.substring(0, 2) + File.separator + hash);
            report.checked++;
            if (!file.isFile()) {
                missing++;
                report.problems.add(new Problem("资源对象", file, "缺失（" + e.getKey() + "）", true));
                report.repairable.add(file);
            } else if (size > 0 && file.length() != size) {
                missing++;
                report.problems.add(new Problem("资源对象", file,
                        "大小不符（期望 " + size + "，实际 " + file.length() + "）", true));
                report.repairable.add(file);
            }
            if (l != null) {
                if (l.isCancelled()) {
                    throw new IOException("已取消校验");
                }
                if (done % 200 == 0) {
                    l.onProgress(done, total);
                }
            }
        }
        if (l != null) {
            l.onProgress(total, total);
        }
        if (missing > 0) {
            if (l != null) {
                l.onLog("资源对象缺失或损坏 " + missing + " / " + total + " 个");
            }
        }
    }

    /**
     * 客户端 jar：子版本优先，然后沿 {@code inheritsFrom} 链一路往上找。
     *
     * <p>Forge / 整合包通常没有自己的 jar，实际用的是基础版本（如 1.20.1/1.20.1.jar）。
     * 只往上看一层会把 {@code <forge 版本>.jar} 判成缺失，导致「校验/修复」永远修不好。
     * 找不到 jar 时返回「真正声明 downloads.client 的那个版本」的期望路径，
     * 这样报告与修复动作都指向正确的文件。
     */
    private static File resolveClientJar(File versionsDir, VersionInfo info, VersionInfo merged) {
        File found = findJarInChain(versionsDir, info.id, info.jarName, 0);
        if (found != null && found.isFile()) {
            return found;
        }
        String owner = MinecraftLauncher.clientOwnerId(versionsDir, info.id);
        if (owner == null || owner.isEmpty()) {
            owner = merged.inheritsFrom;
        }
        if (owner != null && !owner.isEmpty()) {
            File ownerDir = new File(versionsDir, owner);
            return new File(ownerDir, jarNameOf(versionsDir, owner));
        }
        return new File(new File(versionsDir, info.id),
                info.jarName == null || info.jarName.isEmpty() ? info.id + ".jar" : info.jarName);
    }

    /** 沿继承链找实际存在的客户端 jar；找不到返回 null。 */
    private static File findJarInChain(File versionsDir, String versionId, String jarName, int depth) {
        if (versionId == null || versionId.isEmpty() || depth > 8) {
            return null;
        }
        File dir = new File(versionsDir, versionId);
        if (jarName != null && !jarName.isEmpty()) {
            File candidate = new File(dir, jarName);
            if (candidate.isFile()) {
                return candidate;
            }
        }
        File[] jars = dir.listFiles();
        if (jars != null) {
            for (File f : jars) {
                String n = f.getName().toLowerCase(java.util.Locale.ROOT);
                if (f.isFile() && n.endsWith(".jar") && !n.contains("natives")) {
                    return f;
                }
            }
        }
        File json = new File(dir, versionId + ".json");
        if (json.isFile()) {
            try {
                VersionInfo parent = VersionInfo.parse(new String(
                        Files.readAllBytes(json.toPath()), StandardCharsets.UTF_8));
                if (parent.inheritsFrom != null && !parent.inheritsFrom.isEmpty()) {
                    return findJarInChain(versionsDir, parent.inheritsFrom, parent.jarName,
                            depth + 1);
                }
            } catch (Exception ignored) {
                // 继续返回 null
            }
        }
        return null;
    }

    /** 某个版本声明的 jar 文件名（JSON 的 jar 字段，否则 <id>.jar）。 */
    private static String jarNameOf(File versionsDir, String versionId) {
        File json = new File(new File(versionsDir, versionId), versionId + ".json");
        if (json.isFile()) {
            try {
                VersionInfo info = VersionInfo.parse(new String(
                        Files.readAllBytes(json.toPath()), StandardCharsets.UTF_8));
                if (info.jarName != null && !info.jarName.isEmpty()
                        && !info.jarName.equals(versionId + ".jar")) {
                    return info.jarName;
                }
            } catch (Exception ignored) {
                // 用默认命名
            }
        }
        return versionId + ".jar";
    }

    private static boolean applies(VersionInfo.Library lib, String os, String arch) {
        if (lib.rules.isEmpty()) {
            return true;
        }
        boolean allowed = false;
        for (VersionInfo.Rule r : lib.rules) {
            if ((r.osName == null || r.osName.equals(os))
                    && (r.arch == null || r.arch.equals(arch))) {
                allowed = r.allow;
            }
        }
        return allowed;
    }

    private static String nativeClassifier(VersionInfo.Library lib, String os) {
        return MinecraftLauncher.nativeClassifierName(lib.natives.get(os), true);
    }

    private static String mavenPath(VersionInfo.Library lib, String classifier) {
        if (lib.name == null) {
            return null;
        }
        String[] parts = lib.name.split(":");
        if (parts.length < 3) {
            return null;
        }
        String group = parts[0].replace('.', '/');
        String artifact = parts[1];
        String version = parts[2];
        StringBuilder sb = new StringBuilder(group).append('/').append(artifact).append('/')
                .append(version).append('/').append(artifact).append('-').append(version);
        if (classifier != null) {
            sb.append('-').append(classifier);
        }
        return sb.append(".jar").toString();
    }

    private static boolean needsNatives(VersionInfo vi) {
        for (VersionInfo.Library lib : vi.libraries) {
            if (!lib.natives.isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private static String sha1(File file) {
        InputStream in = null;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            in = new FileInputStream(file);
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) {
                md.update(buf, 0, n);
            }
            byte[] digest = md.digest();
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16))
                        .append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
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


    private static String shortSha(String sha) {
        return sha.length() > 10 ? sha.substring(0, 10) + "…" : sha;
    }

    private static String brief(String msg) {
        if (msg == null) {
            return "";
        }
        String s = msg.replace('\n', ' ').trim();
        return s.length() > 120 ? s.substring(0, 120) + "…" : s;
    }

    private static void log(Listener listener, String line) {
        if (listener != null) {
            listener.onLog(line);
        }
    }

    /** 供 UI 复用的简单取消标志。 */
    public static final class Cancel implements Listener {
        private final AtomicBoolean cancelled = new AtomicBoolean(false);

        public void cancel() {
            cancelled.set(true);
        }

        @Override
        public void onLog(String line) {
            // 默认不输出。
        }

        @Override
        public void onProgress(int done, int total) {
            // 默认不输出。
        }

        @Override
        public boolean isCancelled() {
            return cancelled.get();
        }
    }

    /** 按问题分类统计，便于 UI 摘要。 */
    public static Map<String, Integer> byKind(Report report) {
        Map<String, Integer> map = new LinkedHashMap<String, Integer>();
        for (Problem p : report.problems) {
            Integer old = map.get(p.kind);
            map.put(p.kind, old == null ? 1 : old + 1);
        }
        return map;
    }
}
