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
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 「按版本分流模组」：把**共享的** {@code .minecraft/mods} 里的模组分到各自版本的实例目录。
 *
 * <p>典型场景：玩家一开始没开版本隔离，所有模组都堆在 {@code .minecraft/mods}；
 * 后来在启动器里打开隔离，如果不分流，1.20.1 的模组会被搬进当前版本，
 * 而 1.19.2 / 1.12.2 的模组也跟着进去 → 游戏直接崩。这里按每个 jar 自己声明的
 * 信息判断它属于哪个 MC 版本：
 *
 * <ol>
 *   <li>{@code fabric.mod.json} / {@code quilt.mod.json} 的 {@code depends.minecraft}；</li>
 *   <li>Forge/NeoForge 的 {@code META-INF/mods.toml} 里 {@code modId="minecraft"} 的版本范围；</li>
 *   <li>远古 Forge 的 {@code mcmod.info} 的 {@code mcversion}；</li>
 *   <li>文件名里的版本号（{@code -1.20.1-}、{@code mc1.20.1}、{@code _1.12.2}）；</li>
 *   <li>{@code mods/1.20.1/xxx.jar} 这种按版本分好子目录的写法。</li>
 * </ol>
 *
 * <p>只有「能唯一对上已安装版本」的模组才会被移动；对不上的留在原地，绝不乱搬。
 * 这是**实验性功能**（设置 → 实验室），默认关闭。
 */
public final class ModSorter {

    /** 一个模组的去向。 */
    public static final class Plan {
        public File jar;
        public String fileName = "";
        public String modId = "";
        public String mcVersion = "";
        /** 只声明到小版本（1.20）时为 true，按前缀匹配。 */
        public boolean prefix;
        public String loader = "";
        /** 目标版本 ID；空表示无法判断（留在原地）。 */
        public String targetId = "";
        /** 判断依据（界面展示）。 */
        public String reason = "";

        public String label() {
            return fileName + "  →  " + (targetId.isEmpty() ? "（无法判断，留在原地）" : targetId)
                    + (reason.isEmpty() ? "" : "  ·  " + reason);
        }
    }

    /** 日志回调。 */
    public interface Listener {
        void log(String message);
    }

    private ModSorter() {
    }

    /**
     * 分析共享 mods 目录，给出每个模组的去向（不修改任何文件）。
     *
     * @param gameDir 游戏根目录（读取 {@code versions/} 下已安装版本）
     * @param modsDir 共享的 mods 目录
     */
    public static List<Plan> plan(File gameDir, File modsDir) {
        List<Plan> plans = new ArrayList<Plan>();
        if (gameDir == null || modsDir == null || !modsDir.isDirectory()) {
            return plans;
        }
        List<String> versions = new ArrayList<String>(Paths.versionIds(gameDir));
        List<String> jarPaths = new ArrayList<String>();
        collect(modsDir, modsDir, jarPaths, 0);
        for (String rel : jarPaths) {
            File jar = new File(modsDir, rel);
            Plan plan = new Plan();
            plan.jar = jar;
            plan.fileName = jar.getName();
            Spec spec = specOf(jar, rel);
            plan.mcVersion = spec.version;
            plan.prefix = spec.prefix;
            plan.modId = modIdOf(jar);
            plan.loader = loaderOf(jar);
            plan.targetId = matchVersion(versions, spec, plan.loader);
            plan.reason = reasonFor(plan);
            plans.add(plan);
        }
        return plans;
    }

    /**
     * 执行分流：把能判断的模组移动到 {@code versions/<id>/mods/}。
     *
     * @return 移动的文件数
     */
    public static int apply(File gameDir, List<Plan> plans, Listener log) {
        if (gameDir == null || plans == null) {
            return 0;
        }
        int moved = 0;
        com.forgottenmelody.config.ConfigStore config =
                new com.forgottenmelody.config.ConfigStore();
        for (Plan plan : plans) {
            if (plan.targetId == null || plan.targetId.isEmpty() || plan.jar == null
                    || !plan.jar.isFile()) {
                continue;
            }
            File targetDir = targetDir(gameDir, plan.targetId, config);
            File dest = new File(new File(targetDir, "mods"), plan.jar.getName());
            if (dest.isFile()) {
                if (log != null) {
                    log.log("跳过（目标已有同名文件）：" + plan.fileName);
                }
                continue;
            }
            if (FileOps.move(plan.jar, dest)) {
                moved++;
                if (log != null) {
                    log.log("已分流：" + plan.fileName + " → " + plan.targetId + "/mods");
                }
                // 子目录里的模组搬走后，空目录也一起清掉
                File parent = plan.jar.getParentFile();
                if (parent != null && !parent.equals(modsDirOf(plans, gameDir))) {
                    FileOps.deleteEmpty(parent);
                }
            } else if (log != null) {
                log.log("分流失败（文件被占用？）：" + plan.fileName);
            }
        }
        return moved;
    }

    private static File modsDirOf(List<Plan> plans, File gameDir) {
        return new File(gameDir, "mods");
    }

    /** 一行汇总，界面用。 */
    public static String summary(List<Plan> plans) {
        Map<String, Integer> byTarget = new LinkedHashMap<String, Integer>();
        int unknown = 0;
        for (Plan plan : plans) {
            if (plan.targetId == null || plan.targetId.isEmpty()) {
                unknown++;
            } else {
                Integer count = byTarget.get(plan.targetId);
                byTarget.put(plan.targetId, count == null ? 1 : count + 1);
            }
        }
        StringBuilder sb = new StringBuilder("共 " + plans.size() + " 个模组");
        for (Map.Entry<String, Integer> e : byTarget.entrySet()) {
            sb.append("，").append(e.getKey()).append(" ").append(e.getValue()).append(" 个");
        }
        if (unknown > 0) {
            sb.append("，无法判断 ").append(unknown).append(" 个（留在原地）");
        }
        return sb.toString();
    }

    // ------------------------------------------------------------ 版本判断

    /** 目标版本目录：优先用配置里的实例目录，否则 versions/&lt;id&gt;。 */
    public static File targetDir(File gameDir, String versionId) {
        return targetDir(gameDir, versionId, new com.forgottenmelody.config.ConfigStore());
    }

    /** 目标版本目录（复用已读好的配置，避免每个模组都重新解析 config）。 */
    public static File targetDir(File gameDir, String versionId,
                                 com.forgottenmelody.config.ConfigStore config) {
        String mapped = config == null ? "" : config.getInstanceDir(versionId);
        if (mapped != null && !mapped.trim().isEmpty()) {
            File dir = new File(mapped.trim());
            return dir.isAbsolute() ? dir : new File(gameDir, mapped.trim());
        }
        return new File(new File(gameDir, "versions"), versionId);
    }

    /** 在已安装版本里找与之匹配的版本 ID（加载器优先，其次原版，最后唯一候选）。 */
    public static String matchVersion(List<String> versions, Spec spec, String loader) {
        if (versions == null || versions.isEmpty() || spec == null || !spec.known()) {
            return "";
        }
        String mc = spec.version;
        List<String> hits = new ArrayList<String>();
        for (String id : versions) {
            String idMc = Compatibility.baseVersion(id);
            if (idMc == null || idMc.isEmpty()) {
                continue;
            }
            if (spec.prefix ? idMc.startsWith(mc) : idMc.equals(mc)) {
                hits.add(id);
            }
        }
        if (hits.isEmpty()) {
            return "";
        }
        // 1) 加载器一致的版本（forge 模组进 forge 版本、fabric 模组进 fabric 版本）
        if (loader != null && !loader.isEmpty()) {
            List<String> sameLoader = new ArrayList<String>();
            for (String id : hits) {
                String idLoader = Mods.loaderOf(id);
                if (idLoader != null && idLoader.equalsIgnoreCase(loader)) {
                    sameLoader.add(id);
                }
            }
            if (!sameLoader.isEmpty()) {
                hits = sameLoader;
            } else {
                // 这一版只装了一个加载器版本（Forge + Sinytra Connector 这类）→ 跟随它
                List<String> loaderVersions = new ArrayList<String>();
                for (String id : hits) {
                    String idLoader = Mods.loaderOf(id);
                    if (idLoader != null && !idLoader.isEmpty()) {
                        loaderVersions.add(id);
                    }
                }
                if (loaderVersions.size() == 1) {
                    return loaderVersions.get(0);
                }
            }
        }
        // 2) 版本 ID 正好等于 MC 版本（原版）
        for (String id : hits) {
            if (id.equals(mc)) {
                return id;
            }
        }
        if (hits.size() == 1) {
            return hits.get(0);
        }
        // 3) 没有加载器信息时优先原版版本
        if (loader == null || loader.isEmpty()) {
            for (String id : hits) {
                String idLoader = Mods.loaderOf(id);
                if (idLoader == null || idLoader.isEmpty()) {
                    return id;
                }
            }
        }
        // 多个候选含义不明（1.20 / 1.20.1 / 1.20.4 都在装）：留在原地最安全
        return "";
    }

    /** 兼容旧调用（精确版本）。 */
    public static String matchVersion(List<String> versions, String mcVersion, String loader,
                                      String fileName) {
        Spec spec = new Spec();
        spec.version = mcVersion == null ? "" : mcVersion;
        spec.prefix = !hasPatch(spec.version);
        return matchVersion(versions, spec, loader);
    }

    /** 版本 ID 是否对应某个 MC 版本（1.20.1 / 1.20.1-forge-… / fabric-loader-…-1.20.1）。 */
    public static boolean matchesMc(String id, String mcVersion) {
        if (id == null || mcVersion == null || mcVersion.isEmpty()) {
            return false;
        }
        return id.equals(mcVersion)
                || id.startsWith(mcVersion + "-")
                || id.endsWith("-" + mcVersion)
                || id.contains("-" + mcVersion + "-");
    }

    /** 版本声明：具体版本号 + 是否只到小版本（1.20 → 前缀匹配）。 */
    public static final class Spec {
        public String version = "";
        public boolean prefix;

        boolean known() {
            return version != null && !version.isEmpty();
        }
    }

    /** 从 jar 元数据读版本声明；读不到再看文件名/所在子目录。 */
    public static Spec specOf(File jar, String relativePath) {
        Spec meta = metaSpec(jar);
        Spec path = pathSpec(relativePath, jar.getName());
        if (meta.known() && !meta.prefix) {
            return meta;
        }
        // 元数据只声明到 1.20，而文件名里有更具体的 1.20.1 → 用更具体的
        if (path.known() && !path.prefix
                && (!meta.known() || path.version.startsWith(meta.version))) {
            return path;
        }
        return meta.known() ? meta : path;
    }

    public static Spec metaSpec(File jar) {
        ZipFile zip = null;
        try {
            zip = new ZipFile(jar);
            String fabric = readEntry(zip, "fabric.mod.json");
            if (fabric != null) {
                Spec spec = jsonSpec(fabric);
                if (spec.known()) {
                    return spec;
                }
            }
            String quilt = readEntry(zip, "quilt.mod.json");
            if (quilt != null) {
                Spec spec = jsonSpec(quilt);
                if (spec.known()) {
                    return spec;
                }
            }
            for (String name : new String[]{"META-INF/neoforge.mods.toml", "META-INF/mods.toml"}) {
                String toml = readEntry(zip, name);
                if (toml != null) {
                    String range = tomlRange(toml);
                    if (!range.isEmpty()) {
                        return specFromRange(range);
                    }
                }
            }
            String mcmod = readEntry(zip, "mcmod.info");
            if (mcmod != null) {
                String version = mcmodVersion(mcmod);
                if (!version.isEmpty()) {
                    return specFromRange(version);
                }
            }
        } catch (Exception ignored) {
            // 坏 jar / 不是 jar：退回文件名判断
        } finally {
            if (zip != null) {
                try {
                    zip.close();
                } catch (Exception ignored) {
                    // 忽略
                }
            }
        }
        return new Spec();
    }

    /** fabric.mod.json / quilt.mod.json 的 depends.minecraft。 */
    static Spec jsonSpec(String text) {
        try {
            Map<String, Object> root = Json.obj(Json.parse(text));
            if (root == null) {
                return new Spec();
            }
            Map<String, Object> depends = Json.obj(root.get("depends"));
            if (depends == null) {
                Map<String, Object> quiltLoader = Json.obj(root.get("quilt_loader"));
                depends = quiltLoader == null ? null : Json.obj(quiltLoader.get("depends"));
            }
            if (depends == null) {
                return new Spec();
            }
            String range = Json.str(depends.get("minecraft"), "");
            return specFromRange(range);
        } catch (Exception e) {
            return new Spec();
        }
    }

    static String jsonMinecraft(String text) {
        Spec spec = jsonSpec(text);
        return spec.version;
    }

    /** mods.toml 里 modId="minecraft" 的 versionRange。 */
    public static String tomlRange(String toml) {
        String[] lines = toml.split("\n");
        boolean inMinecraft = false;
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.startsWith("[[dependencies.")) {
                inMinecraft = false;
            }
            if (trimmed.startsWith("modId") && trimmed.contains("minecraft")) {
                inMinecraft = true;
                continue;
            }
            if (inMinecraft && trimmed.startsWith("versionRange")) {
                int eq = trimmed.indexOf('=');
                if (eq > 0) {
                    return trimmed.substring(eq + 1).trim().replace("\"", "");
                }
            }
            if (inMinecraft && trimmed.startsWith("[") && !trimmed.startsWith("[[")) {
                inMinecraft = false;
            }
        }
        Pattern p = Pattern.compile("(?i)(?:mcversion|minecraftversion)\\s*=\\s*\"([^\"]{1,12})\"");
        Matcher m = p.matcher(toml);
        if (m.find()) {
            return m.group(1);
        }
        return "";
    }

    static String tomlMinecraft(String toml) {
        return specFromRange(tomlRange(toml)).version;
    }

    /** mcmod.info（1.12 及更早）里的 mcversion。 */
    static String mcmodVersion(String text) {
        Pattern p = Pattern.compile("\"mcversion\"\\s*:\\s*\"([^\"]+)\"");
        Matcher m = p.matcher(text);
        return m.find() ? m.group(1) : "";
    }

    /**
     * 版本范围 → 具体版本声明。
     *
     * <ul>
     *   <li>{@code [1.20.1,1.21)}：下界是具体版本 → 用 1.20.1；</li>
     *   <li>{@code 1.20.1}：精确版本；</li>
     *   <li>{@code >=1.20} / {@code 1.20}：只到小版本 → 前缀匹配；</li>
     *   <li>{@code >=1.19.3}（下界是补丁级、上界开放）：**不判断**，
     *       因为这种模组通常同时支持更新的版本，硬塞进 1.19.3 反而错。</li>
     * </ul>
     */
    public static Spec specFromRange(String range) {
        Spec spec = new Spec();
        if (range == null) {
            return spec;
        }
        String text = range.trim();
        if (text.isEmpty() || text.equals("*")) {
            return spec;
        }
        Matcher bracket = Pattern.compile("[\\[(]\\s*([^,)\\]]+)\\s*,").matcher(text);
        if (bracket.find()) {
            String lower = bracket.group(1).trim();
            Matcher version = Pattern.compile("(1\\.\\d{1,2}(?:\\.\\d{1,2})?)").matcher(lower);
            if (version.find()) {
                spec.version = version.group(1);
                spec.prefix = !hasPatch(spec.version);
                return spec;
            }
        }
        // 整个字符串就是一个版本号（1.20.1 / 1.20）→ 直接当精确版本
        if (text.matches("1\\.\\d{1,2}(?:\\.\\d{1,2})?")) {
            spec.version = text;
            spec.prefix = !hasPatch(text);
            return spec;
        }
        boolean openLower = text.startsWith(">=") || text.startsWith(">") || text.startsWith("~");
        Matcher version = Pattern.compile("(1\\.\\d{1,2}(?:\\.\\d{1,2})?)").matcher(text);
        if (!version.find()) {
            return spec;
        }
        String found = version.group(1);
        boolean hasUpper = text.contains(",") || text.contains("<");
        if (openLower && !hasUpper && hasPatch(found)) {
            // >=1.19.3：上界开放，不判断
            return spec;
        }
        spec.version = found;
        spec.prefix = !hasPatch(found);
        return spec;
    }

    /** 版本范围 / 需求字符串 → 一个具体的 MC 版本号（兼容旧调用）。 */
    public static String versionFromRange(String range) {
        return specFromRange(range).version;
    }

    private static boolean hasPatch(String version) {
        return version != null && version.split("\\.").length >= 3;
    }

    /**
     * 文件名 / 子目录里的版本号。
     *
     * <p>规则（越往后越保守）：
     * <ol>
     *   <li>{@code mods/1.20.1/xxx.jar}：子目录就是版本；</li>
     *   <li>文件名里有 {@code +}（{@code fabric-api-0.92+1.20.1}）：看 {@code +} 后面的段；</li>
     *   <li>只有一个「像 MC 版本」的数字：用它；</li>
     *   <li>多个候选 / 明显是区间（{@code 1.17-1.20.4}）：**不判断**，留在原地。</li>
     * </ol>
     */
    public static Spec pathSpec(String relativePath, String fileName) {
        Spec spec = new Spec();
        if (relativePath != null) {
            String normalized = relativePath.replace('\\', '/');
            int slash = normalized.indexOf('/');
            if (slash > 0) {
                String folder = normalized.substring(0, slash);
                if (folder.matches("1\\.\\d{1,2}(?:\\.\\d{1,2})?")) {
                    spec.version = folder;
                    spec.prefix = !hasPatch(folder);
                    return spec;
                }
            }
        }
        String name = fileName == null ? "" : fileName;
        if (name.contains("+")) {
            // 常见写法：<mod>-<mod版本>+<MC版本>
            String[] segments = name.split("\\+");
            for (int i = segments.length - 1; i >= 0; i--) {
                java.util.Set<String> found = mcLikeVersions(segments[i]);
                if (found.isEmpty()) {
                    continue;
                }
                if (found.size() > 1) {
                    return spec;
                }
                spec.version = found.iterator().next();
                spec.prefix = !hasPatch(spec.version);
                return spec;
            }
            return spec;
        }
        java.util.Set<String> found = mcLikeVersions(name);
        if (found.size() != 1) {
            // 多个不同版本（1.19.3-1.20.4 这种区间）当作不确定
            return spec;
        }
        spec.version = found.iterator().next();
        spec.prefix = !hasPatch(spec.version);
        return spec;
    }

    /** 找出字符串里所有「像 MC 版本」的 1.x[.y]（前后不能紧挨数字或点）。 */
    private static java.util.Set<String> mcLikeVersions(String text) {
        java.util.Set<String> found = new LinkedHashSet<String>();
        Matcher m = Pattern.compile("(?<![\\d.])(1\\.\\d{1,2}(?:\\.\\d{1,2})?)(?!\\d)(?!\\.\\d)")
                .matcher(text);
        while (m.find()) {
            String value = m.group(1);
            // MC 目前是 1.0 ~ 1.21.x；1.22+ 不猜（避免把模组版本当 MC 版本）
            if (plausibleMc(value)) {
                found.add(value);
            }
        }
        return found;
    }

    private static boolean plausibleMc(String version) {
        String[] parts = version.split("\\.");
        try {
            int minor = Integer.parseInt(parts[1]);
            if (minor > 25) {
                return false;
            }
            if (parts.length >= 3) {
                int patch = Integer.parseInt(parts[2]);
                return patch <= 30;
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** 文件名 / 子目录里的版本号（兼容旧调用）。 */
    public static String guessFromPath(String relativePath, String fileName) {
        return pathSpec(relativePath, fileName).version;
    }

    
    
    /** 从 jar 里读 MC 版本；读不到再看文件名/所在子目录。 */
    static String mcVersionOf(File jar, String relativePath) {
        String fromMeta = readMeta(jar);
        if (!fromMeta.isEmpty()) {
            return fromMeta;
        }
        String fromPath = guessFromPath(relativePath, jar.getName());
        return fromPath;
    }

    static String readMeta(File jar) {
        ZipFile zip = null;
        try {
            zip = new ZipFile(jar);
            String fabric = readEntry(zip, "fabric.mod.json");
            if (fabric != null) {
                String version = jsonMinecraft(fabric);
                if (!version.isEmpty()) {
                    return version;
                }
            }
            String quilt = readEntry(zip, "quilt.mod.json");
            if (quilt != null) {
                String version = jsonMinecraft(quilt);
                if (!version.isEmpty()) {
                    return version;
                }
            }
            for (String name : new String[]{"META-INF/neoforge.mods.toml", "META-INF/mods.toml"}) {
                String toml = readEntry(zip, name);
                if (toml != null) {
                    String version = tomlMinecraft(toml);
                    if (!version.isEmpty()) {
                        return version;
                    }
                }
            }
            String mcmod = readEntry(zip, "mcmod.info");
            if (mcmod != null) {
                String version = mcmodVersion(mcmod);
                if (!version.isEmpty()) {
                    return version;
                }
            }
        } catch (Exception ignored) {
            // 坏 jar / 不是 jar：退回文件名判断
        } finally {
            if (zip != null) {
                try {
                    zip.close();
                } catch (Exception ignored) {
                    // 忽略
                }
            }
        }
        return "";
    }

    
    
    
    
    
    /** 从 jar 里读 modid（用于展示；读不到就算了）。 */
    static String modIdOf(File jar) {
        ZipFile zip = null;
        try {
            zip = new ZipFile(jar);
            String fabric = readEntry(zip, "fabric.mod.json");
            if (fabric != null) {
                Map<String, Object> root = Json.obj(Json.parse(fabric));
                String id = root == null ? "" : Json.str(root.get("id"), "");
                if (!id.isEmpty()) {
                    return id;
                }
            }
            for (String name : new String[]{"META-INF/neoforge.mods.toml", "META-INF/mods.toml"}) {
                String toml = readEntry(zip, name);
                if (toml != null) {
                    String id = ownModId(toml);
                    if (!id.isEmpty()) {
                        return id;
                    }
                }
            }
        } catch (Exception ignored) {
            // 忽略
        } finally {
            if (zip != null) {
                try {
                    zip.close();
                } catch (Exception ignored) {
                    // 忽略
                }
            }
        }
        return "";
    }

    /** mods.toml 里模组**自己**的 modId（跳过依赖段里的 modId）。 */
    static String ownModId(String toml) {
        String[] lines = toml.split("\n");
        boolean inMods = false;
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.startsWith("[[mods]]") || trimmed.startsWith("[mods.")) {
                inMods = true;
                continue;
            }
            if (trimmed.startsWith("[[") || (trimmed.startsWith("[") && !trimmed.startsWith("[["))) {
                if (inMods && !trimmed.startsWith("[mods")) {
                    inMods = false;
                }
                continue;
            }
            if (inMods && trimmed.startsWith("modId")) {
                int eq = trimmed.indexOf('=');
                if (eq > 0) {
                    String value = trimmed.substring(eq + 1).trim().replace("\"", "").replace("'", "");
                    if (!value.isEmpty()) {
                        return value;
                    }
                }
            }
        }
        return "";
    }

    /** 从 jar 里猜加载器（fabric.mod.json → fabric，mods.toml 里 neoforge → neoforge…）。 */
    static String loaderOf(File jar) {
        ZipFile zip = null;
        try {
            zip = new ZipFile(jar);
            if (zip.getEntry("fabric.mod.json") != null) {
                return "fabric";
            }
            if (zip.getEntry("quilt.mod.json") != null) {
                return "quilt";
            }
            if (zip.getEntry("META-INF/neoforge.mods.toml") != null) {
                return "neoforge";
            }
            String toml = readEntry(zip, "META-INF/mods.toml");
            if (toml != null) {
                String lower = toml.toLowerCase(Locale.ROOT);
                return lower.contains("neoforge") ? "neoforge" : "forge";
            }
            if (zip.getEntry("mcmod.info") != null) {
                return "forge";
            }
        } catch (Exception ignored) {
            // 忽略
        } finally {
            if (zip != null) {
                try {
                    zip.close();
                } catch (Exception ignored) {
                    // 忽略
                }
            }
        }
        return "";
    }

    static String reasonFor(Plan plan) {
        if (plan.mcVersion.isEmpty()) {
            return "读不到 MC 版本";
        }
        if (plan.targetId.isEmpty()) {
            return "已装版本里没有 " + plan.mcVersion;
        }
        return "Minecraft " + plan.mcVersion + (plan.prefix ? ".x" : "")
                + (plan.loader.isEmpty() ? "" : " / " + plan.loader)
                + (plan.modId.isEmpty() ? "" : " · " + plan.modId);
    }

    private static String readEntry(ZipFile zip, String name) {
        try {
            ZipEntry entry = zip.getEntry(name);
            if (entry == null || entry.isDirectory() || entry.getSize() > 4 * 1024 * 1024) {
                return null;
            }
            InputStream in = zip.getInputStream(entry);
            try {
                java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    buffer.write(buf, 0, n);
                }
                return new String(buffer.toByteArray(), "UTF-8");
            } finally {
                in.close();
            }
        } catch (Exception e) {
            return null;
        }
    }

    private static void collect(File base, File dir, List<String> out, int depth) {
        if (depth > 3) {
            return;
        }
        File[] children = dir.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            if (child.isDirectory()) {
                collect(base, child, out, depth + 1);
            } else if (child.getName().toLowerCase(Locale.ROOT).matches(".*\\.jar(\\.disabled)?")) {
                String rel = child.getAbsolutePath()
                        .substring(base.getAbsolutePath().length() + 1)
                        .replace(File.separatorChar, '/');
                out.add(rel);
            }
        }
    }
}
