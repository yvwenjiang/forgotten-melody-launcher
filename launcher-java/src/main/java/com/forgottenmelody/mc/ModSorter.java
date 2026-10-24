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
            plan.mcVersion = mcVersionOf(jar, rel);
            plan.modId = modIdOf(jar);
            plan.loader = loaderOf(jar);
            plan.targetId = matchVersion(versions, plan.mcVersion, plan.loader, jar.getName());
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
        for (Plan plan : plans) {
            if (plan.targetId == null || plan.targetId.isEmpty() || plan.jar == null
                    || !plan.jar.isFile()) {
                continue;
            }
            File targetDir = targetDir(gameDir, plan.targetId);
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
        String mapped = new com.forgottenmelody.config.ConfigStore().getInstanceDir(versionId);
        if (mapped != null && !mapped.trim().isEmpty()) {
            File dir = new File(mapped.trim());
            return dir.isAbsolute() ? dir : new File(gameDir, mapped.trim());
        }
        return new File(new File(gameDir, "versions"), versionId);
    }

    /** 在已安装版本里找与之匹配的版本 ID（加载器优先，其次原版，最后唯一候选）。 */
    public static String matchVersion(List<String> versions, String mcVersion, String loader,
                               String fileName) {
        if (versions == null || versions.isEmpty() || mcVersion == null || mcVersion.isEmpty()) {
            return "";
        }
        List<String> hits = new ArrayList<String>();
        for (String id : versions) {
            if (matchesMc(id, mcVersion)) {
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
            }
        }
        // 2) 版本 ID 正好等于 MC 版本（原版）
        for (String id : hits) {
            if (id.equals(mcVersion)) {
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
        return hits.get(0);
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

    /** fabric.mod.json / quilt.mod.json 的 depends.minecraft。 */
    static String jsonMinecraft(String text) {
        try {
            Map<String, Object> root = Json.obj(Json.parse(text));
            if (root == null) {
                return "";
            }
            Map<String, Object> depends = Json.obj(root.get("depends"));
            if (depends == null) {
                Map<String, Object> quiltLoader = Json.obj(root.get("quilt_loader"));
                depends = quiltLoader == null ? null : Json.obj(quiltLoader.get("depends"));
            }
            if (depends == null) {
                return "";
            }
            String range = Json.str(depends.get("minecraft"), "");
            return versionFromRange(range);
        } catch (Exception e) {
            return "";
        }
    }

    /** mods.toml 里 modId="minecraft" 的 versionRange。 */
    static String tomlMinecraft(String toml) {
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
                    String value = trimmed.substring(eq + 1).trim().replace("\"", "");
                    String version = versionFromRange(value);
                    if (!version.isEmpty()) {
                        return version;
                    }
                }
            }
            if (inMinecraft && trimmed.startsWith("[") && !trimmed.startsWith("[[")) {
                inMinecraft = false;
            }
        }
        // 有些模组直接写 mcVersion / minecraftVersion
        Pattern p = Pattern.compile("(?i)(?:mcversion|minecraftversion)\\s*=\\s*\"([0-9][^\"]{1,12})\"");
        Matcher m = p.matcher(toml);
        if (m.find()) {
            return versionFromRange(m.group(1));
        }
        return "";
    }

    /** mcmod.info（1.12 及更早）里的 mcversion。 */
    static String mcmodVersion(String text) {
        Pattern p = Pattern.compile("\"mcversion\"\\s*:\\s*\"([^\"]+)\"");
        Matcher m = p.matcher(text);
        if (m.find()) {
            return versionFromRange(m.group(1));
        }
        return "";
    }

    /** 版本范围 / 需求字符串 → 一个具体的 MC 版本号。 */
    public static String versionFromRange(String range) {
        if (range == null) {
            return "";
        }
        Matcher exact = Pattern.compile("(1\\.\\d{1,2}(?:\\.\\d{1,2})?)").matcher(range);
        if (exact.find()) {
            return exact.group(1);
        }
        return "";
    }

    /** 文件名 / 子目录里的版本号。 */
    public static String guessFromPath(String relativePath, String fileName) {
        // mods/1.20.1/xxx.jar
        if (relativePath != null) {
            String normalized = relativePath.replace('\\', '/');
            int slash = normalized.indexOf('/');
            if (slash > 0) {
                String folder = normalized.substring(0, slash);
                Matcher folderMatcher = Pattern.compile("^(1\\.\\d{1,2}(?:\\.\\d{1,2})?)$")
                        .matcher(folder);
                if (folderMatcher.matches()) {
                    return folder;
                }
            }
        }
        String name = fileName == null ? "" : fileName;
        Matcher m = Pattern.compile("(?i)(?:^|[-_+.])(mc)?(1\\.\\d{1,2}(?:\\.\\d{1,2})?)(?=[-_+.]|$)")
                .matcher(name);
        String last = "";
        while (m.find()) {
            last = m.group(2);
        }
        return last;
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
        return "Minecraft " + plan.mcVersion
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
