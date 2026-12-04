/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.mc;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 为某个版本实例算出「应该用哪个 Java」，并把理由说清楚。
 *
 * <p>判断依据按可信度排序（取最大值）：
 * <ol>
 *   <li>版本 JSON 的 {@code javaVersion.majorVersion}（官方/加载器自己声明的）；</li>
 *   <li>加载器规则：NeoForge 1.20.5+ 必须 21，Forge 1.18+ 要 17，1.17 要 16，
 *       LaunchWrapper 时代要 8；</li>
 *   <li>整合包/模组声明：{@code fabric.mod.json} / {@code quilt.mod.json} 的
 *       {@code depends.java}（如 {@code ">=17"}）；</li>
 *   <li>经验库：上次 {@code UnsupportedClassVersionError} 反推出的版本。</li>
 * </ol>
 *
 * <p>上限（{@link #maxSuggested}）用来避免「用 Java 21 启动 1.16.5 的 Forge」：
 * 旧版 LaunchWrapper 在 Java 9+ 上会崩，所以选 Java 时优先「满足要求的最低版本」。
 */
public final class JavaPlan {

    /** 必须的主版本（0 表示不限制）。 */
    public final int required;
    /** 旧版本不建议超过的主版本（0 表示不限制）。 */
    public final int maxSuggested;
    /** 该实例上次成功使用的 Java 路径（可能为空）。 */
    public final String lastGood;
    /** 判断依据（中文，可直接写进日志）。 */
    public final List<String> reasons = new ArrayList<String>();

    private JavaPlan(int required, int maxSuggested, String lastGood) {
        this.required = Math.max(0, required);
        this.maxSuggested = Math.max(0, maxSuggested);
        this.lastGood = lastGood == null ? "" : lastGood;
    }

    /** 计算某个实例的 Java 需求。只读本地文件，可以在后台线程调用。 */
    public static JavaPlan forInstance(File gameDir, String versionId) {
        if (versionId == null || versionId.trim().isEmpty()) {
            return new JavaPlan(0, 0, "");
        }
        int required = 0;
        List<String> why = new ArrayList<String>();

        int declared = declaredJava(gameDir, versionId);
        if (declared > 0) {
            required = Math.max(required, declared);
            why.add("版本 JSON 声明 Java " + declared);
        } else {
            int estimated = Compatibility.requiredJava(gameDir, versionId);
            if (estimated > 0) {
                required = Math.max(required, estimated);
                String base = Compatibility.baseVersion(versionId);
                if (base == null) {
                    base = Compatibility.baseFromChain(gameDir, versionId);
                }
                why.add("按 Minecraft 版本" + (base == null ? "" : " " + base)
                        + " 推断需要 Java " + estimated);
            }
        }

        // 整合包（GTNH 等）的 ID 里没有版本号，沿继承链找出真正的 1.7.10 再判断加载器规则
        String chainIds = Compatibility.chainIds(gameDir, versionId);
        String baseChain = Compatibility.baseFromChain(gameDir, versionId);
        int loader = loaderJava(versionId);
        if (loader == 0 && !chainIds.isEmpty()) {
            loader = loaderJava(chainIds.trim().replace(' ', '-'));
        }
        if (loader > 0) {
            required = Math.max(required, loader);
            why.add("加载器要求 Java " + loader);
        }

        int fromMods = modsJava(gameDir, versionId);
        if (fromMods > 0) {
            required = Math.max(required, fromMods);
            why.add("实例中的模组要求 Java " + fromMods);
        }

        int learned = JavaMemory.learnedRequired(versionId);
        if (learned > 0) {
            required = Math.max(required, learned);
            why.add("经验库记录需要 Java " + learned + "（上次按崩溃日志修正）");
        }

        int maxSuggested = Compatibility.strictJava(versionId);
        if (maxSuggested == 0 && baseChain != null) {
            maxSuggested = Compatibility.strictJava(baseChain);
        }
        if (maxSuggested > 0 && maxSuggested < required) {
            maxSuggested = 0;   // 版本自己要求更高时，上限没有意义
        }
        if (maxSuggested > 0) {
            why.add("该版本建议不要超过 Java " + maxSuggested);
        }

        String good = JavaMemory.lastGood(versionId);
        if (!good.isEmpty()) {
            why.add("上次成功使用的 Java：" + good);
        }
        JavaPlan plan = new JavaPlan(required, maxSuggested, good);
        plan.reasons.addAll(why);
        return plan;
    }

    /** 版本 JSON（沿 inheritsFrom 链）里声明的最低 Java；没有声明返回 0。 */
    public static int declaredJava(File gameDir, String versionId) {
        File json = new File(new File(new File(gameDir, "versions"), versionId), versionId + ".json");
        String id = versionId;
        int guard = 0;
        while (guard++ < 8) {
            File f = new File(new File(new File(gameDir, "versions"), id), id + ".json");
            if (!f.isFile()) {
                return 0;
            }
            Map<String, Object> m = read(f);
            if (m != null) {
                Map<String, Object> java = com.forgottenmelody.util.Json.obj(m.get("javaVersion"));
                long major = java == null ? 0
                        : com.forgottenmelody.util.Json.lng(java.get("majorVersion"), 0);
                if (major > 0) {
                    return (int) major;
                }
                String parent = com.forgottenmelody.util.Json.str(m.get("inheritsFrom"), "");
                if (parent.isEmpty()) {
                    return 0;
                }
                id = parent;
                continue;
            }
            return 0;
        }
        return 0;
    }

    /**
     * 加载器自身的 Java 要求（与 Minecraft 版本号无关的部分）。
     *
     * <p>例如 NeoForge 21.x（1.20.5+）只能跑在 Java 21 上；Forge 1.18–1.20.4 要 17；
     * 1.17 要 16；更早的 Forge 走 LaunchWrapper，必须 8。
     */
    public static int loaderJava(String versionId) {
        String base = Compatibility.baseVersion(versionId);
        String lower = versionId == null ? "" : versionId.toLowerCase();
        boolean neo = lower.contains("neoforge");
        boolean forge = lower.contains("forge") && !neo;
        boolean modded = neo || forge || lower.contains("fabric") || lower.contains("quilt");

        if (neo) {
            if (base != null && Compatibility.compareVersion(base, "1.20.5") >= 0) {
                return 21;
            }
            return 17;
        }
        if (forge) {
            if (base == null) {
                return 8;   // 无法判断时按最保守的 LaunchWrapper 处理
            }
            if (Compatibility.compareVersion(base, "1.18") >= 0) {
                return Compatibility.compareVersion(base, "1.20.5") >= 0 ? 21 : 17;
            }
            if (Compatibility.compareVersion(base, "1.17") >= 0) {
                return 16;
            }
            return 8;
        }
        // 自定义加载器：Cleanroom / LiteLoader / Rift / RetroFuturaBootstrap(RFB) 都基于
        // LaunchWrapper（1.7.10 / 1.12.2 时代），必须 Java 8。
        if (lower.contains("cleanroom") || lower.contains("liteloader")
                || lower.contains("rift") || lower.contains("-rfb-") || lower.contains("rfb")) {
            return 8;
        }
        if (modded && base != null) {
            // Fabric/Quilt 跟随 Minecraft 自身的 Java 要求（由版本 JSON 声明），这里不额外加码。
            return 0;
        }
        return 0;
    }

    /**
     * 扫描实例 {@code mods/*.jar} 里 Fabric/Quilt 声明的 {@code depends.java}。
     *
     * <p>只读 zip 里的一两个小 JSON，命中即返回；结果按目录 mtime 缓存在进程内。
     */
    public static int modsJava(File gameDir, String versionId) {
        // 模组可能在三个位置：游戏目录、版本隔离目录（versions/<id>/mods）、
        // 整合包实例目录（~/.forgotten-melody/instances/<id>/mods）。逐个看一遍。
        List<File> modsDirs = new ArrayList<File>();
        modsDirs.add(new File(gameDir, "mods"));
        modsDirs.add(new File(new File(new File(gameDir, "versions"), versionId), "mods"));
        modsDirs.add(new File(new File(Paths.instances(), versionId), "mods"));
        if (Paths.instances().isDirectory()) {
            File[] dirs = Paths.instances().listFiles();
            if (dirs != null) {
                for (File dir : dirs) {
                    if (dir.isDirectory() && dir.getName().equalsIgnoreCase(versionId)) {
                        modsDirs.add(new File(dir, "mods"));
                    }
                }
            }
        }
        int required = 0;
        for (File modsDir : modsDirs) {
            int need = scanModsDir(modsDir);
            if (need > required) {
                required = need;
            }
        }
        return required;
    }

    private static int scanModsDir(File mods) {
        if (mods == null || !mods.isDirectory()) {
            return 0;
        }
        long stamp = mods.lastModified();
        Integer cached = MODS_CACHE.get(mods.getAbsolutePath() + "|" + stamp);
        if (cached != null) {
            return cached;
        }
        int required = 0;
        File[] files = mods.listFiles();
        if (files != null) {
            for (File file : files) {
                boolean isJar = file.isFile()
                        && file.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".jar");
                if (!isJar) {
                    continue;
                }
                int need = javaFromModJar(file);
                if (need > required) {
                    required = need;
                }
            }
        }
        if (MODS_CACHE.size() > 200) {
            MODS_CACHE.clear();
        }
        MODS_CACHE.put(mods.getAbsolutePath() + "|" + stamp, required);
        return required;
    }

    private static final Map<String, Integer> MODS_CACHE =
            Collections.synchronizedMap(new java.util.LinkedHashMap<String, Integer>());

    /** 从一个模组 jar 里读 {@code depends.java}（Fabric / Quilt）。 */
    static int javaFromModJar(File jar) {
        ZipInputStream in = null;
        try {
            in = new ZipInputStream(new BufferedInputStream(new FileInputStream(jar)));
            ZipEntry entry;
            int guard = 0;
            while ((entry = in.getNextEntry()) != null && guard++ < 4000) {
                String name = entry.getName();
                if (!"fabric.mod.json".equals(name) && !"quilt.mod.json".equals(name)) {
                    continue;
                }
                byte[] data = readSmall(in, 256 * 1024);
                return javaFromMetadata(new String(data, StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {
            return 0;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (Exception ignored) {
                    // 忽略
                }
            }
        }
        return 0;
    }

    /** 解析 {@code depends.java} 的形状：{@code ">=17"}、{@code ">=17 <19"}、{@code "17"}。 */
    public static int javaFromMetadata(String json) {
        if (json == null || json.isEmpty()) {
            return 0;
        }
        Map<String, Object> root = com.forgottenmelody.util.Json.obj(
                com.forgottenmelody.util.Json.parse(json));
        if (root == null) {
            return 0;
        }
        Object depends = root.get("depends");
        if (depends == null) {
            Map<String, Object> quilt = com.forgottenmelody.util.Json.obj(root.get("quilt_loader"));
            depends = quilt == null ? null : quilt.get("depends");
        }
        Map<String, Object> map = com.forgottenmelody.util.Json.obj(depends);
        if (map == null) {
            return 0;
        }
        Object raw = map.get("java");
        if (raw == null) {
            return 0;
        }
        String text = raw instanceof String ? (String) raw
                : com.forgottenmelody.util.Json.str(
                        com.forgottenmelody.util.Json.obj(raw) == null ? raw
                                : com.forgottenmelody.util.Json.obj(raw).get("version"), "");
        return majorFromRange(text);
    }

    /**
     * {@code ">=17"} / {@code ">=17 <19"} / {@code "17.*"} → 17。
     *
     * <p>取**第一个**版本号作为要求：Fabric 的依赖写法是「下界 [上界]」，
     * 拿最大值会把上界（如 {@code <19}）误当成要求，导致选出过高的 Java。
     */
    public static int majorFromRange(String range) {
        if (range == null) {
            return 0;
        }
        Matcher m = Pattern.compile("(\\d{1,2})").matcher(range);
        while (m.find()) {
            try {
                int v = Integer.parseInt(m.group(1));
                if (v >= 6 && v <= 40) {
                    return v;
                }
            } catch (NumberFormatException ignored) {
                // 继续找下一个
            }
        }
        return 0;
    }

    private static byte[] readSmall(InputStream in, int limit) throws Exception {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int total = 0;
        int n;
        while ((n = in.read(buf)) > 0 && total < limit) {
            out.write(buf, 0, n);
            total += n;
        }
        return out.toByteArray();
    }

    private static Map<String, Object> read(File file) {
        try {
            java.io.InputStream in = new FileInputStream(file);
            try {
                byte[] buf = new byte[(int) Math.min(Integer.MAX_VALUE, file.length())];
                int read = 0;
                while (read < buf.length) {
                    int n = in.read(buf, read, buf.length - read);
                    if (n < 0) {
                        break;
                    }
                    read += n;
                }
                buf = read == buf.length ? buf : java.util.Arrays.copyOf(buf, read);
                return com.forgottenmelody.util.Json.obj(
                        com.forgottenmelody.util.Json.parse(new String(buf, StandardCharsets.UTF_8)));
            } finally {
                in.close();
            }
        } catch (Exception e) {
            return null;
        }
    }

    // ---------------------------------------------------------------- 选择

    /**
     * 按本计划挑选 Java。
     *
     * <p>优先级：用户显式指定（且满足要求） → 满足要求里「上次成功用过的」 →
     * 满足要求的最低主版本（避免用过新的 JVM 跑旧 Forge） → 机器上最高的版本。
     */
    public JavaRuntime pick(String configured) {
        List<JavaRuntime> all = JavaRuntime.snapshot();
        if (all.isEmpty() && !com.forgottenmelody.util.UiThread.isUiThread()) {
            all = JavaRuntime.detectAllBlocking(20000L);
        }
        if (configured != null && !configured.trim().isEmpty()) {
            JavaRuntime chosen = JavaRuntime.probe(configured);
            if (chosen != null && (required <= 0 || chosen.major >= required)) {
                return chosen;
            }
        }
        List<JavaRuntime> candidates = new ArrayList<JavaRuntime>();
        for (JavaRuntime rt : all) {
            if (rt.major > 0) {
                candidates.add(rt);
            }
        }
        // 64 位优先；只有 32 位机器/安装时再退回全部。
        List<JavaRuntime> x64 = new ArrayList<JavaRuntime>();
        for (JavaRuntime rt : candidates) {
            if (rt.x64) {
                x64.add(rt);
            }
        }
        if (!x64.isEmpty()) {
            candidates = x64;
        }
        if (candidates.isEmpty()) {
            if (configured != null && !configured.trim().isEmpty()) {
                return JavaRuntime.probe(configured);
            }
            return JavaRuntime.current();
        }
        List<JavaRuntime> valid = new ArrayList<JavaRuntime>();
        for (JavaRuntime rt : candidates) {
            if (required <= 0 || rt.major >= required) {
                valid.add(rt);
            }
        }
        if (valid.isEmpty()) {
            // 没有满足要求的：返回机器上最高的，让兼容性检查给出明确报错并可一键下载。
            JavaRuntime best = null;
            for (JavaRuntime rt : candidates) {
                if (best == null || rt.major > best.major) {
                    best = rt;
                }
            }
            return best;
        }
        if (!lastGood.isEmpty()) {
            for (JavaRuntime rt : valid) {
                if (rt.path.equalsIgnoreCase(lastGood)) {
                    return rt;
                }
            }
        }
        JavaRuntime best = null;
        for (JavaRuntime rt : valid) {
            if (best == null) {
                best = rt;
                continue;
            }
            if (rt.major < best.major) {
                best = rt;
            } else if (rt.major == best.major && !best.x64 && rt.x64) {
                best = rt;
            }
        }
        return best;
    }

    /** 一行摘要（写进日志/脚本注释）。 */
    public String summary() {
        StringBuilder sb = new StringBuilder();
        sb.append("需要 Java ").append(required <= 0 ? "8+" : required + "+");
        if (maxSuggested > 0) {
            sb.append("，建议不超过 ").append(maxSuggested);
        }
        if (!reasons.isEmpty()) {
            sb.append("（").append(join(reasons)).append("）");
        }
        return sb.toString();
    }

    private static String join(List<String> list) {
        StringBuilder sb = new StringBuilder();
        Set<String> seen = new LinkedHashSet<String>(list);
        for (String s : seen) {
            if (sb.length() > 0) {
                sb.append("；");
            }
            sb.append(s);
        }
        return sb.toString();
    }
}
