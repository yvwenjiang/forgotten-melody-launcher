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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 启动前兼容性检查。
 *
 * <p>只读取本地版本 JSON 与 Java 探测结果，不联网、不修改任何文件。检查项：
 * <ul>
 *   <li>版本 JSON / 客户端 jar 是否存在；</li>
 *   <li>版本声明的 Java 主版本（{@code javaVersion.majorVersion}）是否满足；</li>
 *   <li>32 位 Java、内存与旧版 Forge 的常见坑；</li>
 *   <li>OptiFine / Forge 组合提示。</li>
 * </ul>
 * 错误项阻止启动，警告项写入运行日志并继续。
 */
public final class Compatibility {

    /** 单条检查结果。 */
    public static final class Issue {
        public final boolean error;
        public final String text;
        /** 允许用户确认后继续启动（如 Java 版本偏差、内存超出 32 位 Java 限制）。 */
        public final boolean override;

        Issue(boolean error, String text) {
            this(error, text, false);
        }

        Issue(boolean error, String text, boolean override) {
            this.error = error;
            this.text = text;
            this.override = override;
        }

        @Override
        public String toString() {
            // 只用 ASCII 记号：✖ / ⚠ 在 Windows 默认中文字体里常常缺字，会显示成方框。
            return (error ? "[X] " : "[!] ") + text;
        }
    }

    /** 一次检查的完整结果。 */
    public static final class Report {
        public final List<Issue> issues = new ArrayList<Issue>();

        public boolean hasError() {
            for (Issue i : issues) {
                if (i.error) {
                    return true;
                }
            }
            return false;
        }

        public boolean hasWarning() {
            for (Issue i : issues) {
                if (!i.error) {
                    return true;
                }
            }
            return false;
        }

        public String text() {
            if (issues.isEmpty()) {
                return "兼容性检查通过。";
            }
            StringBuilder sb = new StringBuilder();
            for (Issue i : issues) {
                sb.append(i.toString()).append('\n');
            }
            return sb.toString().trim();
        }

        public String summary() {
            if (!hasError()) {
                return hasWarning() ? "兼容性检查通过（有 " + warnings() + " 条提示）" : "兼容性检查通过";
            }
            return "兼容性检查未通过：" + errors() + " 个错误";
        }

        /** 所有错误都允许用户确认后继续。 */
        public boolean overrideable() {
            boolean any = false;
            for (Issue i : issues) {
                if (i.error) {
                    any = true;
                    if (!i.override) {
                        return false;
                    }
                }
            }
            return any;
        }

        public int errors() {
            int n = 0;
            for (Issue i : issues) {
                if (i.error) {
                    n++;
                }
            }
            return n;
        }

        public int warnings() {
            int n = 0;
            for (Issue i : issues) {
                if (!i.error) {
                    n++;
                }
            }
            return n;
        }
    }

    private Compatibility() {
    }

    public static Report check(File gameDir, String versionId, JavaRuntime java, int memoryMB) {
        Report r = new Report();
        if (gameDir == null || !gameDir.isDirectory()) {
            r.issues.add(new Issue(true, "游戏目录不存在：" + (gameDir == null ? "" : gameDir.getAbsolutePath())));
            return r;
        }
        if (versionId == null || versionId.trim().isEmpty()) {
            r.issues.add(new Issue(true, "没有选择游戏版本。"));
            return r;
        }
        File versionsDir = new File(gameDir, "versions");
        File dir = new File(versionsDir, versionId);
        File json = new File(dir, versionId + ".json");
        if (!json.isFile()) {
            r.issues.add(new Issue(true, "版本未安装或缺少版本 JSON：" + json.getAbsolutePath()));
            return r;
        }

        int required = requiredJava(gameDir, versionId);
        VersionInfo info = readVersion(json);
        if (info == null) {
            r.issues.add(new Issue(true, "版本 JSON 无法解析：" + json.getAbsolutePath()));
            return r;
        }
        VersionInfo mergedInfo = loadMerged(gameDir, versionId);
        if (mergedInfo == null) {
            mergedInfo = info;
        }

        // 客户端 jar：本版本目录或继承父版本目录至少有一个 jar。
        File clientJar = findClientJar(gameDir, versionId, info, 0);
        long expectedSize = expectedClientSize(gameDir, versionId, info, 0);
        if (clientJar == null) {
            r.issues.add(new Issue(true, "客户端 jar 缺失，请在版本管理中「校验/修复」重新下载"
                    + "（versions/" + versionId + "/）。"));
        } else if (expectedSize > 0 && clientJar.length() != expectedSize) {
            r.issues.add(new Issue(true, "客户端 jar 大小与清单不符（期望 " + expectedSize
                    + "，实际 " + clientJar.length() + "），文件可能不完整或已损坏；"
                    + "请在版本管理中「校验/修复」重新下载。", true));
        }

        if (java == null) {
            r.issues.add(new Issue(true, "没有检测到可用的 Java。请在「启动设置」中指定 Java，"
                    + "或安装 Java " + Math.max(8, required) + "。"));
        } else {
            if (java.major > 0 && required > 0 && java.major < required) {
                r.issues.add(new Issue(true, "该版本需要 Java " + required + " 或更高，当前选择的是 Java "
                        + java.major + "（" + java.path + "）。", true));
            }
            if (!java.x64) {
                if (memoryMB > 1024) {
                    r.issues.add(new Issue(true, "32 位 Java 无法使用超过 1024 MB 内存（当前分配 "
                            + memoryMB + " MB）。请换成 64 位 Java，或把内存降到 1024 MB。", true));
                } else {
                    r.issues.add(new Issue(false, "当前是 32 位 Java，无法安装光影/大型整合包，"
                            + "建议换成 64 位 Java。"));
                }
            }
            int strict = strictJava(versionId);
            if (strict == 8 && java.major > 8) {
                // 1.16.5 及更早的 Forge/LaunchWrapper 在 Java 9+ 上通常会直接崩溃。
                r.issues.add(new Issue(true, "该版本需要 Java 8 运行，当前选择的是 Java " + java.major
                        + "。请安装 Java 8，或在「版本管理 → 实例设置」中为该版本指定 Java 8。", true));
            } else if (strict > 0 && java.major > strict) {
                r.issues.add(new Issue(false, "该版本通常使用 Java " + strict + " 运行，当前为 Java "
                        + java.major + "；若启动崩溃可在「版本管理 → 实例设置」中单独指定 Java。"));
            }
        }

        if (memoryMB < 512) {
            r.issues.add(new Issue(false, "分配内存偏低（" + memoryMB + " MB），大型整合包可能卡顿或崩溃。"));
        } else if (memoryMB > 12288) {
            r.issues.add(new Issue(false, "分配内存较高（" + memoryMB + " MB），请确认物理内存足够。"));
        }

        File natives = new File(dir, versionId + "-natives");
        if (needsNatives(mergedInfo) && !natives.isDirectory()) {
            r.issues.add(new Issue(false, "原生库将在首次启动时自动下载（" + natives.getName() + "）。"));
        }
        checkLibraries(r, gameDir, mergedInfo, java);
        checkLibraryConflicts(r, gameDir, versionId);

        String lower = versionId.toLowerCase();
        if (lower.contains("optifine") && !hasForgeProfile(gameDir)) {
            // 仅提示，不影响启动：OptiFine 独立版本可以正常装光影。
            r.issues.add(new Issue(false, "OptiFine 独立版本不包含 Forge 模组；若同时需要 Forge 模组，"
                    + "请先安装 Forge，再另装 OptiFine。"));
        }
        if (lower.contains("forge") && lower.contains("optifine")) {
            r.issues.add(new Issue(false, "检测到 Forge + OptiFine 组合版本，首次启动前请确认模组与光影版本匹配。"));
        }
        return r;
    }

    /** 版本要求的 Java 主版本；优先读 JSON，其次按 Minecraft 版本推断。 */
    public static int requiredJava(File gameDir, String versionId) {
        File json = new File(new File(new File(gameDir, "versions"), versionId), versionId + ".json");
        int declared = 0;
        VersionInfo vi = readVersion(json);
        String id = versionId;
        int guard = 0;
        while (vi != null && guard++ < 8) {
            if (vi.javaMajor > 0) {
                declared = Math.max(declared, vi.javaMajor);
                break;
            }
            if (vi.inheritsFrom == null || vi.inheritsFrom.isEmpty()) {
                break;
            }
            File parent = new File(new File(gameDir, "versions"), vi.inheritsFrom);
            vi = readVersion(new File(parent, vi.inheritsFrom + ".json"));
            id = vi == null ? id : vi.inheritsFrom;
        }
        if (declared > 0) {
            return declared;
        }
        return estimateJava(baseVersion(id));
    }

    /** 旧版 Forge 不建议用过新的 Java 启动；返回建议上限（0=不限制）。 */
    public static int strictJava(String versionId) {
        String base = baseVersion(versionId);
        if (base == null) {
            return 0;
        }
        if (compareVersion(base, "1.17") < 0) {
            return 8;
        }
        if (compareVersion(base, "1.18") < 0) {
            return 16;
        }
        if (compareVersion(base, "1.20.5") < 0) {
            return 17;
        }
        return 0;
    }

    /** 从版本 ID 反推基础 Minecraft 版本（Fabric/Quilt/Forge/NeoForge/OptiFine）。 */
    public static String baseVersion(String versionId) {
        if (versionId == null) {
            return null;
        }
        String id = versionId.trim();
        int forge = id.toLowerCase().indexOf("-forge-");
        if (forge > 0) {
            return id.substring(0, forge);
        }
        int neo = id.toLowerCase().indexOf("-neoforge-");
        if (neo > 0) {
            return id.substring(0, neo);
        }
        String lower = id.toLowerCase();
        if (lower.startsWith("fabric-loader-") || lower.startsWith("quilt-loader-")) {
            int prefix = lower.indexOf("loader-") + "loader-".length();
            String rest = id.substring(prefix);
            // 兼容「重复安装」产生的副本：fabric-loader-<ver>-<mc>-2
            String[] parts = rest.split("-");
            if (parts.length >= 3 && parts[parts.length - 1].matches("\\d+")) {
                rest = rest.substring(0, rest.length() - parts[parts.length - 1].length() - 1);
            }
            int dash = rest.lastIndexOf('-');
            return dash > 0 ? rest.substring(dash + 1) : null;
        }
        int optifine = id.indexOf("-OptiFine_");
        if (optifine > 0) {
            return id.substring(0, optifine);
        }
        if (id.matches("\\d+\\.\\d+(\\.\\d+)?.*")) {
            int dash = id.indexOf('-');
            String base = dash > 0 ? id.substring(0, dash) : id;
            return base.matches("\\d+\\.\\d+(\\.\\d+)?" ) ? base : null;
        }
        return null;
    }

    /**
     * 沿 {@code inheritsFrom} 链找「能解出基础版本号」的那一层。
     *
     * <p>整合包（如 GTNH）的版本 ID 本身不含 Minecraft 版本号，真正的 1.7.10 在
     * {@code inheritsFrom} 指向的加载器版本里；只看 ID 会把基础版本判断成"未知"，
     * 从而既算不出 Java 需求，也算不出「不建议超过 Java 8」的上限。
     */
    public static String baseFromChain(File gameDir, String versionId) {
        String id = versionId;
        java.util.Set<String> seen = new java.util.HashSet<String>();
        for (int depth = 0; depth < 8 && id != null && !id.isEmpty(); depth++) {
            if (!seen.add(id)) {
                break;
            }
            String base = baseVersion(id);
            if (base != null && !base.isEmpty()) {
                return base;
            }
            File json = new File(new File(new File(gameDir, "versions"), id), id + ".json");
            VersionInfo info = readVersion(json);
            if (info == null) {
                break;
            }
            String parent = info.inheritsFrom;
            if (parent == null || parent.isEmpty()) {
                break;
            }
            id = parent;
        }
        return null;
    }

    /** 整个继承链上所有 ID 拼成的字符串（用于识别加载器类型）。 */
    public static String chainIds(File gameDir, String versionId) {
        StringBuilder sb = new StringBuilder();
        String id = versionId;
        java.util.Set<String> seen = new java.util.HashSet<String>();
        for (int depth = 0; depth < 8 && id != null && !id.isEmpty(); depth++) {
            if (!seen.add(id)) {
                break;
            }
            sb.append(id.toLowerCase(java.util.Locale.ROOT)).append(' ');
            File json = new File(new File(new File(gameDir, "versions"), id), id + ".json");
            VersionInfo info = readVersion(json);
            if (info == null) {
                break;
            }
            String parent = info.inheritsFrom;
            if (parent == null || parent.isEmpty()) {
                break;
            }
            id = parent;
        }
        return sb.toString();
    }

    /** 版本 JSON 声明的 Java 需求；没有声明时按版本号估算。 */
    static int estimateJava(String mcVersion) {
        if (mcVersion == null) {
            return 8;
        }
        if (compareVersion(mcVersion, "1.20.5") >= 0) {
            return 21;
        }
        if (compareVersion(mcVersion, "1.18") >= 0) {
            return 17;
        }
        if (compareVersion(mcVersion, "1.17") >= 0) {
            return 16;
        }
        return 8;
    }

    /** 比较 a.b.c 版本号；缺失段按 0 处理。 */
    static int compareVersion(String a, String b) {
        String[] as = a.split("\\.");
        String[] bs = b.split("\\.");
        int n = Math.max(as.length, bs.length);
        for (int i = 0; i < n; i++) {
            int av = i < as.length ? num(as[i]) : 0;
            int bv = i < bs.length ? num(bs[i]) : 0;
            if (av != bv) {
                return av < bv ? -1 : 1;
            }
        }
        return 0;
    }

    private static int num(String s) {
        int end = 0;
        while (end < s.length() && Character.isDigit(s.charAt(end))) {
            end++;
        }
        if (end == 0) {
            return 0;
        }
        try {
            return Integer.parseInt(s.substring(0, end));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static VersionInfo readVersion(File json) {
        if (json == null || !json.isFile()) {
            return null;
        }
        try {
            byte[] bytes = Files.readAllBytes(json.toPath());
            return VersionInfo.parse(new String(bytes, StandardCharsets.UTF_8));
        } catch (Exception e) {
            return null;
        }
    }

    /** 找到实际使用的客户端 jar（子版本优先，其次沿 inheritsFrom 向上）。 */
    private static File findClientJar(File gameDir, String id, VersionInfo vi, int depth) {
        File dir = new File(new File(gameDir, "versions"), id);
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.isFile() && f.getName().toLowerCase().endsWith(".jar")
                        && !f.getName().toLowerCase().contains("natives")) {
                    return f;
                }
            }
        }
        if (vi != null && vi.inheritsFrom != null && !vi.inheritsFrom.isEmpty() && depth < 8) {
            VersionInfo parent = readVersion(new File(new File(new File(gameDir, "versions"),
                    vi.inheritsFrom), vi.inheritsFrom + ".json"));
            return findClientJar(gameDir, vi.inheritsFrom, parent, depth + 1);
        }
        return null;
    }

    /** 清单声明的客户端 jar 大小；子版本没有 client 构件时取父版本。 */
    private static long expectedClientSize(File gameDir, String id, VersionInfo vi, int depth) {
        if (vi == null) {
            return 0;
        }
        if (vi.clientSize > 0) {
            return vi.clientSize;
        }
        if (vi.inheritsFrom != null && !vi.inheritsFrom.isEmpty() && depth < 8) {
            VersionInfo parent = readVersion(new File(new File(new File(gameDir, "versions"),
                    vi.inheritsFrom), vi.inheritsFrom + ".json"));
            return expectedClientSize(gameDir, vi.inheritsFrom, parent, depth + 1);
        }
        return 0;
    }

    private static boolean needsNatives(VersionInfo vi) {
        if (vi == null) {
            return false;
        }
        for (VersionInfo.Library lib : vi.libraries) {
            if (!lib.natives.isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /** 读取带 inheritsFrom 合并的版本信息；失败时返回 null。 */
    private static VersionInfo loadMerged(File gameDir, String versionId) {
        String id = versionId;
        Set<String> seen = new LinkedHashSet<String>();
        List<VersionInfo> chain = new ArrayList<VersionInfo>();
        for (int depth = 0; depth < 8 && id != null && !id.isEmpty(); depth++) {
            if (!seen.add(id)) {
                break;
            }
            File json = new File(new File(new File(gameDir, "versions"), id), id + ".json");
            VersionInfo info = readVersion(json);
            if (info == null) {
                break;
            }
            chain.add(info);
            id = info.inheritsFrom;
        }
        if (chain.isEmpty()) {
            return null;
        }
        VersionInfo merged = chain.get(0);
        for (int i = 1; i < chain.size(); i++) {
            merged.merge(chain.get(i));
        }
        return merged;
    }

    private static void checkLibraries(Report r, File gameDir, VersionInfo merged,
                                       JavaRuntime java) {
        if (merged == null) {
            return;
        }
        File libRoot = new File(gameDir, "libraries");
        String os = currentOs();
        String arch = currentArch();
        boolean x64 = java == null || java.x64;
        int missing = 0;
        int missingNatives = 0;
        List<String> samples = new ArrayList<String>();
        List<String> nativeSamples = new ArrayList<String>();
        for (VersionInfo.Library lib : merged.libraries) {
            if (!libraryApplies(lib, os, arch)) {
                continue;
            }
            String classifierFromName = classifierFromName(lib.name);
            boolean modernNatives = classifierFromName != null
                    && classifierFromName.startsWith("natives-");
            if (!lib.natives.isEmpty()) {
                String raw = lib.natives.get(os);
                if (raw == null || raw.isEmpty()) {
                    continue;
                }
                String classifier = raw.replace("${arch}", x64 ? "64" : "32")
                        .replace("${arch32}", "32");
                if (classifier.contains("${")) {
                    continue;
                }
                VersionInfo.Download d = lib.classifiers.get(classifier);
                String path = d != null && d.path != null && !d.path.isEmpty()
                        ? d.path : mavenPath(lib, classifier);
                if (path != null && !new File(libRoot, path).isFile()) {
                    missing++;
                    missingNatives++;
                    addSample(nativeSamples, path);
                    addSample(samples, path);
                }
                if (lib.artifactPath != null || lib.artifactUrl != null) {
                    String mainPath = lib.artifactPath != null && !lib.artifactPath.isEmpty()
                            ? lib.artifactPath : mavenPath(lib, null);
                    if (mainPath != null && !new File(libRoot, mainPath).isFile()) {
                        missing++;
                        addSample(samples, mainPath);
                    }
                }
            } else {
                String path = lib.artifactPath != null && !lib.artifactPath.isEmpty()
                        ? lib.artifactPath
                        : mavenPath(lib, modernNatives ? classifierFromName : null);
                if (path == null || new File(libRoot, path).isFile()) {
                    continue;
                }
                missing++;
                addSample(samples, path);
                if (modernNatives || lib.name.toLowerCase(Locale.ROOT).contains("lwjgl")) {
                    missingNatives++;
                    addSample(nativeSamples, path);
                }
            }
        }
        if (missingNatives > 0) {
            r.issues.add(new Issue(false, "LWJGL/原生库文件缺失 " + missingNatives
                    + " 个（如 " + String.join("、", nativeSamples)
                    + "），启动时会尝试自动下载；若失败请在版本管理执行校验/修复。"));
        }
        if (missing > 0) {
            r.issues.add(new Issue(false, "运行库文件缺失 " + missing
                    + " 个（如 " + String.join("、", samples)
                    + "），启动时会尝试自动补齐；若仍失败请执行校验/修复。"));
        }
    }

    private static void addSample(List<String> samples, String path) {
        if (samples.size() < 3 && !samples.contains(path)) {
            samples.add(path);
        }
    }

    /** 继承链里同一核心库（ASM/Mixin/LaunchWrapper/LWJGL 等）出现多个版本时提醒。 */
    private static void checkLibraryConflicts(Report r, File gameDir, String versionId) {
        Map<String, Set<String>> versions = new LinkedHashMap<String, Set<String>>();
        String id = versionId;
        Set<String> seenIds = new LinkedHashSet<String>();
        for (int depth = 0; depth < 8 && id != null && !id.isEmpty(); depth++) {
            if (!seenIds.add(id)) {
                break;
            }
            File json = new File(new File(new File(gameDir, "versions"), id), id + ".json");
            VersionInfo info = readVersion(json);
            if (info == null) {
                break;
            }
            for (VersionInfo.Library lib : info.libraries) {
                if (!isCoreLibrary(lib.name)) {
                    continue;
                }
                String[] parts = lib.name.split(":");
                if (parts.length < 3) {
                    continue;
                }
                String key = parts[0] + ":" + parts[1];
                Set<String> set = versions.get(key);
                if (set == null) {
                    set = new LinkedHashSet<String>();
                    versions.put(key, set);
                }
                set.add(parts[2]);
            }
            id = info.inheritsFrom;
        }
        List<String> conflicts = new ArrayList<String>();
        for (Map.Entry<String, Set<String>> e : versions.entrySet()) {
            if (e.getValue().size() > 1) {
                conflicts.add(e.getKey() + "=" + e.getValue());
            }
        }
        if (!conflicts.isEmpty()) {
            r.issues.add(new Issue(false, "继承链中存在多个版本的核心库："
                    + String.join("、", conflicts)
                    + "；启动器会选取最高版本，若仍报重复 ASM/Mixin 类请清理模组自带旧库。"));
        }
    }

    private static boolean isCoreLibrary(String name) {
        String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
        return lower.startsWith("org.ow2.asm:")
                || lower.startsWith("org.spongepowered:mixin:")
                || lower.startsWith("net.fabricmc:sponge-mixin:")
                || lower.startsWith("net.minecraft:launchwrapper:")
                || lower.startsWith("org.lwjgl:")
                || lower.startsWith("com.google.guava:")
                || lower.startsWith("org.apache.logging.log4j:");
    }

    private static String currentOs() {
        return com.forgottenmelody.util.Platform.isWindows() ? "windows"
                : com.forgottenmelody.util.Platform.isMac() ? "osx" : "linux";
    }

    private static String currentArch() {
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        if (arch.contains("aarch64") || arch.contains("arm64")) {
            return "arm64";
        }
        if (arch.equals("x86") || arch.contains("i386") || arch.contains("i486")
                || arch.contains("i586") || arch.contains("i686")) {
            return "x86";
        }
        return "x86_64";
    }

    private static boolean libraryApplies(VersionInfo.Library lib, String os, String arch) {
        if (lib.rules.isEmpty()) {
            return true;
        }
        boolean allowed = false;
        for (VersionInfo.Rule r : lib.rules) {
            boolean osMatches = (r.osName == null || r.osName.equals(os))
                    && (r.arch == null || r.arch.equals(arch));
            if (osMatches) {
                allowed = r.allow;
            }
        }
        return allowed;
    }

    private static String classifierFromName(String name) {
        if (name == null) {
            return null;
        }
        String[] parts = name.split(":");
        return parts.length >= 4 ? parts[3] : null;
    }

    private static String mavenPath(VersionInfo.Library lib, String classifier) {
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

    private static boolean hasForgeProfile(File gameDir) {
        File[] dirs = new File(gameDir, "versions").listFiles();
        if (dirs == null) {
            return false;
        }
        for (File d : dirs) {
            String n = d.getName().toLowerCase();
            if (n.contains("forge") && new File(d, d.getName() + ".json").isFile()) {
                return true;
            }
        }
        return false;
    }
}
