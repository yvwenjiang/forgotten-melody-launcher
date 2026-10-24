package com.forgottenmelody.mc;

import com.forgottenmelody.util.Json;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 深层实例扫描：把本机**所有启动器**留下的游戏实例找出来，供「导入 / 复用」使用。
 *
 * <p>覆盖的目录/格式：
 * <ul>
 *   <li>本启动器：{@code ~/.forgotten-melody/instances/<id>/}（含安装失败留下的半成品）；</li>
 *   <li>官方启动器：{@code .minecraft/versions/<id>/}（含完全隔离时版本目录里的 mods/）；</li>
 *   <li>Prism / MultiMC / ATLauncher：{@code instances/<名字>/} 里的
 *       {@code instance.cfg} + {@code mmc-pack.json}；</li>
 *   <li>CurseForge：{@code .../Instances/<名字>/minecraftinstance.json}；</li>
 *   <li>Modrinth App：{@code profiles/<名字>/profile.json}；</li>
 *   <li>HMCL：{@code ~/.hmcl} / 各版本目录；</li>
 *   <li>任何「长得像游戏目录」的文件夹（有 {@code mods/}、{@code config/}、{@code options.txt}）。</li>
 * </ul>
 *
 * <p>扫描有**时间预算**（默认 8 秒）与深度限制，跳过缓存/依赖目录，随时可取消。
 */
public final class InstanceScanner {

    /** 扫描到的一个实例。 */
    public static final class Found {
        /** 含 mods/config 的目录（真正的游戏目录）。 */
        public File dir;
        public String name = "";
        /** our / official / prism / multimc / atlauncher / curseforge / modrinth / hmcl / plain */
        public String source = "plain";
        public String mcVersion = "";
        public String loader = "";
        public String loaderVersion = "";
        public File versionJson;
        public int mods;
        public int files;
        /** 上一次安装没完成（本启动器的记录缺失或文件不全）。 */
        public boolean incomplete;

        public String label() {
            StringBuilder sb = new StringBuilder(name);
            sb.append("  ·  ").append(sourceLabel());
            if (!mcVersion.isEmpty()) {
                sb.append("  ·  ").append(mcVersion);
            }
            if (!loader.isEmpty()) {
                sb.append("  ·  ").append(loader);
            }
            sb.append("  ·  ").append(mods).append(" 个模组");
            if (incomplete) {
                sb.append("  ·  未完成安装");
            }
            return sb.toString();
        }

        public String sourceLabel() {
            switch (source) {
                case "our":
                    return "本启动器";
                case "official":
                    return "官方启动器";
                case "prism":
                    return "Prism";
                case "multimc":
                    return "MultiMC";
                case "atlauncher":
                    return "ATLauncher";
                case "curseforge":
                    return "CurseForge";
                case "modrinth":
                    return "Modrinth";
                case "hmcl":
                    return "HMCL";
                default:
                    return "自定义目录";
            }
        }
    }

    /** 进度回调。 */
    public interface Listener {
        void onProgress(int scanned, String current);

        boolean isCancelled();
    }

    private static final String[] SKIP_NAMES = {
            "node_modules", ".git", ".cache", ".gradle", ".m2", ".cargo", ".rustup", ".npm",
            "temp", "tmp", "cache", "logs", "crash-reports", "screenshots", "libraries",
            "assets", "versions", "runtime", "jre", "java", "steamapps", "windows",
            "system32", "winsxs", "appdata/local/microsoft", "$recycle.bin", "proc", "sys",
            "obj", "target", "site-packages", "venv", "__pycache__"
    };

    private InstanceScanner() {
    }

    /** 进程内缓存：文件名|大小 → 已存在的模组文件（来自任意启动器的实例）。 */
    private static final Map<String, File> MOD_INDEX = new java.util.HashMap<String, File>();
    private static boolean indexed;

    /**
     * 从**所有启动器**的实例里复用已下载的模组文件（按 文件名+大小 匹配）。
     *
     * <p>第一次调用会做一次有界扫描（默认 6 秒），之后走进程内索引。
     * 只对缺失的文件建立硬链接/复制，不覆盖已有文件。
     *
     * @return 复用的文件数
     */
    public static int reuseInto(List<BulkDownload.Item> items, java.util.function.Consumer<String> log) {
        if (items == null || items.isEmpty()) {
            return 0;
        }
        if (!indexed) {
            indexMods();
        }
        int reused = 0;
        for (BulkDownload.Item item : items) {
            if (BulkDownload.isComplete(item)) {
                continue;
            }
            String key = item.dest.getName() + "|" + Math.max(0, item.size);
            File source = MOD_INDEX.get(key);
            if (source == null) {
                File byName = MOD_INDEX.get(item.dest.getName() + "|0");
                if (byName != null && item.size <= 0) {
                    source = byName;
                }
            }
            if (source == null || !source.isFile()) {
                continue;
            }
            if (item.size > 0 && source.length() != item.size) {
                continue;
            }
            if (item.sha1 != null && !item.sha1.isEmpty()) {
                String sha1 = com.forgottenmelody.util.Digest.sha1(source);
                if (sha1 == null || !sha1.equalsIgnoreCase(item.sha1)) {
                    continue;
                }
            }
            File parent = item.dest.getParentFile();
            if (parent != null && !parent.isDirectory()) {
                parent.mkdirs();
            }
            try {
                java.nio.file.Files.createLink(item.dest.toPath(), source.toPath());
            } catch (Throwable linkFailed) {
                try {
                    java.nio.file.Files.copy(source.toPath(), item.dest.toPath(),
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                } catch (Exception copyFailed) {
                    continue;
                }
            }
            reused++;
        }
        if (reused > 0 && log != null) {
            log.accept("从本机其它启动器/实例复用 " + reused + " 个已下载模组（未联网）");
        }
        return reused;
    }

    /** 扫描一次所有实例的 mods 目录，建立「文件名|大小 → 文件」索引。 */
    private static synchronized void indexMods() {
        if (indexed) {
            return;
        }
        indexed = true;
        try {
            for (Found found : scan(6000L, null)) {
                File mods = new File(found.dir, "mods");
                File[] jars = mods.listFiles();
                if (jars == null) {
                    continue;
                }
                for (File jar : jars) {
                    if (!jar.isFile() || !jar.getName().toLowerCase(java.util.Locale.ROOT)
                            .endsWith(".jar")) {
                        continue;
                    }
                    MOD_INDEX.put(jar.getName() + "|" + jar.length(), jar);
                    MOD_INDEX.putIfAbsent(jar.getName() + "|0", jar);
                }
            }
        } catch (Exception ignored) {
            // 索引失败就当没有可复用文件
        }
    }

    /** 供诊断：已索引的模组数量。 */
    public static synchronized int indexedMods() {
        indexMods();
        return MOD_INDEX.size();
    }

    /** 常见启动器根目录（不存在的会被跳过）。 */
    public static List<File> roots() {
        List<File> roots = new ArrayList<File>();
        String home = System.getProperty("user.home", "");
        add(roots, home);
        add(roots, home + "/.minecraft");
        add(roots, home + "/.forgotten-melody/instances");
        add(roots, home + "/Documents");
        add(roots, home + "/Downloads");
        add(roots, home + "/Desktop");
        add(roots, home + "/.local/share/PrismLauncher");
        add(roots, home + "/.local/share/multimc");
        add(roots, home + "/.local/share/ATLauncher");
        add(roots, home + "/.local/share/ModrinthApp");
        add(roots, home + "/com.modrinth.theseus");
        add(roots, home + "/curseforge");
        add(roots, home + "/.hmcl");
        add(roots, home + "/AppData/Roaming/PrismLauncher");
        add(roots, home + "/AppData/Roaming/ModrinthApp");
        add(roots, home + "/AppData/Roaming/.minecraft");
        add(roots, home + "/AppData/Roaming/com.modrinth.theseus");
        add(roots, home + "/AppData/Local/Packages");
        add(roots, home + "/scoop/apps");
        if (MinecraftLauncher.isWindows()) {
            for (char c = 'C'; c <= 'Z'; c++) {
                File drive = new File(c + ":\\");
                if (drive.isDirectory()) {
                    add(roots, drive.getAbsolutePath() + "\\minecraft");
                    add(roots, drive.getAbsolutePath() + "\\MC");
                    add(roots, drive.getAbsolutePath() + "\\Games");
                    add(roots, drive.getAbsolutePath() + "\\CurseForge");
                }
            }
        } else {
            add(roots, "/opt");
            add(roots, "/usr/local/games");
            add(roots, "/media");
            add(roots, "/mnt");
        }
        return roots;
    }

    private static void add(List<File> roots, String path) {
        if (path == null || path.isEmpty()) {
            return;
        }
        File file = new File(path);
        if (file.isDirectory() && !roots.contains(file)) {
            roots.add(file);
        }
    }

    /**
     * 扫描全部实例。
     *
     * @param budgetMs 时间预算（毫秒），到点即返回已找到的结果
     */
    public static List<Found> scan(long budgetMs, Listener listener) {
        long deadline = System.currentTimeMillis() + Math.max(1000L, budgetMs);
        List<Found> found = new ArrayList<Found>();
        Set<String> seen = new LinkedHashSet<String>();
        int[] scanned = {0};
        for (File root : roots()) {
            if (System.currentTimeMillis() > deadline || cancelled(listener)) {
                break;
            }
            walk(root, 0, 6, deadline, seen, found, scanned, listener);
        }
        // 文件多的排前面（大概率是真正在用的实例）
        found.sort((a, b) -> Integer.compare(b.files, a.files));
        return found;
    }

    private static void walk(File dir, int depth, int maxDepth, long deadline, Set<String> seen,
                            List<Found> found, int[] scanned, Listener listener) {
        if (dir == null || depth > maxDepth || System.currentTimeMillis() > deadline
                || cancelled(listener)) {
            return;
        }
        String canonical;
        try {
            canonical = dir.getCanonicalPath();
        } catch (Exception e) {
            return;
        }
        if (!seen.add(canonical)) {
            return;
        }
        String lower = dir.getName().toLowerCase(java.util.Locale.ROOT);
        if (depth > 0 && skipName(lower) && !lower.equals("versions")) {
            return;
        }
        if (lower.equals("versions")) {
            // 官方/其它启动器的版本隔离目录：逐个看版本目录里是否有 mods/config
            File[] versionDirs = dir.listFiles();
            if (versionDirs != null) {
                for (File versionDir : versionDirs) {
                    if (!versionDir.isDirectory()) {
                        continue;
                    }
                    Found isolated = inspect(versionDir);
                    if (isolated != null) {
                        isolated.source = "official";
                        if (isolated.mcVersion.isEmpty()) {
                            File json = new File(versionDir, versionDir.getName() + ".json");
                            if (json.isFile()) {
                                isolated.versionJson = json;
                                readVersionInfo(json, isolated);
                            }
                        }
                        // 没有 JSON 时按目录名推断（1.20.1-forge-47.4.10 / fabric-loader-…）
                        if (isolated.mcVersion.isEmpty()) {
                            String base = Compatibility.baseVersion(versionDir.getName());
                            if (base != null) {
                                isolated.mcVersion = base;
                            }
                        }
                        if (isolated.loader.isEmpty()) {
                            String loader = Mods.loaderOf(versionDir.getName());
                            if (loader != null) {
                                isolated.loader = loader;
                            }
                        }
                        found.add(isolated);
                    }
                }
            }
            return;
        }
        File[] children = dir.listFiles();
        if (children == null) {
            return;
        }
        scanned[0]++;
        if (listener != null && scanned[0] % 60 == 0) {
            listener.onProgress(scanned[0], dir.getAbsolutePath());
        }
        // 先判断自己是不是一个实例；是就不再往下钻（避免把 mods 内部当实例）
        Found instance = inspect(dir);
        if (instance != null) {
            found.add(instance);
            return;
        }
        if (depth >= maxDepth) {
            return;
        }
        for (File child : children) {
            if (child.isDirectory()) {
                walk(child, depth + 1, maxDepth, deadline, seen, found, scanned, listener);
            }
        }
    }

    private static boolean skipName(String name) {
        for (String skip : SKIP_NAMES) {
            if (name.equals(skip)) {
                return true;
            }
        }
        return false;
    }

    private static boolean cancelled(Listener listener) {
        return listener != null && listener.isCancelled();
    }

    /**
     * 判断一个目录是否是「实例」，并尽量读出 MC 版本 / 加载器。
     *
     * @return 不是实例返回 null
     */
    public static Found inspect(File dir) {
        // 有些启动器把游戏文件放在 <实例>/.minecraft 或 <实例>/minecraft 里
        File gameDir = dir;
        for (String sub : new String[]{".minecraft", "minecraft"}) {
            File candidate = new File(dir, sub);
            if (candidate.isDirectory() && new File(candidate, "mods").isDirectory()) {
                gameDir = candidate;
                break;
            }
        }
        boolean hasMods = new File(gameDir, "mods").isDirectory();
        boolean hasConfig = new File(gameDir, "config").isDirectory();
        boolean hasOptions = new File(gameDir, "options.txt").isFile();
        boolean hasSaves = new File(gameDir, "saves").isDirectory();
        File mmcPack = new File(dir, "mmc-pack.json");
        File instanceCfg = new File(dir, "instance.cfg");
        File cfJson = new File(dir, "minecraftinstance.json");
        File profileJson = new File(dir, "profile.json");
        boolean launcherMeta = mmcPack.isFile() || instanceCfg.isFile() || cfJson.isFile()
                || profileJson.isFile();
        int modCount = countJars(new File(gameDir, "mods"));
        // 安装中断的实例常常只有 mods/（还没有 config/options.txt），也必须认出来
        boolean looksInstalled = hasMods && (hasConfig || hasOptions || hasSaves || modCount >= 5);
        if (!launcherMeta && !looksInstalled) {
            return null;
        }
        Found found = new Found();
        found.dir = gameDir;
        found.name = dir.getName();
        found.mods = modCount;
        found.files = countFiles(gameDir, 0);
        found.incomplete = !hasConfig && !hasOptions && hasMods;
        if (mmcPack.isFile() || instanceCfg.isFile()) {
            found.source = new File(dir, ".minecraft").isDirectory() ? "prism" : "multimc";
            if (!found.name.isEmpty() && instanceCfg.isFile()) {
                // 实例名以 instance.cfg 为准
            }
            readMmcPack(mmcPack, found);
            readInstanceCfg(instanceCfg, found);
        } else if (cfJson.isFile()) {
            found.source = "curseforge";
            readCurseForgeInstance(cfJson, found);
        } else if (profileJson.isFile()) {
            found.source = "modrinth";
            readModrinthProfile(profileJson, found);
        }
        if (found.source.equals("plain")) {
            classifyPlain(dir, found);
        }
        if (found.source.equals("our")) {
            readInstallRecord(gameDir, found);
        }
        if (found.mcVersion.isEmpty() || found.loader.isEmpty()) {
            sniffFromMods(new File(gameDir, "mods"), found);
        }
        if (found.mcVersion.isEmpty() && mmcPack.isFile()) {
            readMmcPack(mmcPack, found);
        }
        return found;
    }

    private static void classifyPlain(File dir, Found found) {
        File parent = dir.getParentFile();
        String parentName = parent == null ? "" : parent.getName().toLowerCase(java.util.Locale.ROOT);
        File[] versionJsons = new File(dir, "versions").listFiles();
        if (new File(dir, ".forgotten-melody").isDirectory()
                || (parentName.equals("instances")
                && dir.getAbsolutePath().contains(".forgotten-melody"))) {
            found.source = "our";
            return;
        }
        if (dir.getName().equals(".minecraft") || dir.getName().equals("minecraft")) {
            found.source = "official";
            readOfficialVersion(dir, found);
            return;
        }
        if (versionJsons != null) {
            for (File child : versionJsons) {
                File json = new File(child, child.getName() + ".json");
                if (json.isFile()) {
                    found.source = "official";
                    found.versionJson = json;
                    readVersionInfo(json, found);
                    break;
                }
            }
        }
        if (parentName.equals("instances")) {
            found.source = "hmcl";
        }
    }

    /** 官方启动器：取 launcher_profiles.json 里最近用的版本，或 versions 下第一个。 */
    private static void readOfficialVersion(File dir, Found found) {
        File profiles = new File(dir, "launcher_profiles.json");
        if (profiles.isFile()) {
            try {
                Map<String, Object> root = Json.obj(Json.parse(read(profiles)));
                Map<String, Object> list = root == null ? null : Json.obj(root.get("profiles"));
                if (list != null) {
                    for (Object value : list.values()) {
                        Map<String, Object> profile = Json.obj(value);
                        String id = profile == null ? null : Json.str(profile.get("lastVersionId"), "");
                        if (id == null || id.isEmpty()) {
                            continue;
                        }
                        File json = new File(new File(dir, "versions"), id + File.separator + id + ".json");
                        if (json.isFile()) {
                            found.versionJson = json;
                            readVersionInfo(json, found);
                            return;
                        }
                    }
                }
            } catch (Exception ignored) {
                // 继续尝试 versions 目录
            }
        }
        File versions = new File(dir, "versions");
        File[] children = versions.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            File json = new File(child, child.getName() + ".json");
            if (json.isFile()) {
                found.versionJson = json;
                readVersionInfo(json, found);
                return;
            }
        }
    }

    /** 本启动器的安装记录：能拿到 MC 版本 / 加载器，并判断上次是否真的装完。 */
    private static void readInstallRecord(File dir, Found found) {
        try {
            InstallRecord record = InstallRecord.read(dir.getParentFile(), dir.getName());
            if (record == null) {
                return;
            }
            if (record.mc != null && !record.mc.isEmpty()) {
                found.mcVersion = record.mc;
            }
            if (record.loaderType != null && !record.loaderType.isEmpty()) {
                found.loader = record.loaderType;
            }
            if (record.loaderVersion != null && !record.loaderVersion.isEmpty()) {
                found.loaderVersion = record.loaderVersion;
            }
            List<InstallRecord.Entry> damaged = record.damaged(dir);
            if (damaged != null && !damaged.isEmpty()) {
                found.incomplete = true;
            }
        } catch (Throwable ignored) {
            // 记录损坏就只看文件
        }
    }

    private static void readVersionInfo(File json, Found found) {
        try {
            Map<String, Object> m = Json.obj(Json.parse(read(json)));
            if (m == null) {
                return;
            }
            String id = Json.str(m.get("id"), "");
            String parent = Json.str(m.get("inheritsFrom"), "");
            String base = Compatibility.baseVersion(id);
            if (base == null || base.isEmpty()) {
                base = Compatibility.baseVersion(parent);
            }
            if (base != null && !base.isEmpty()) {
                found.mcVersion = base;
            }
            String loader = Mods.loaderOf(id);
            if (loader == null) {
                loader = Mods.loaderOf(parent);
            }
            if (loader != null) {
                found.loader = loader;
            }
        } catch (Exception ignored) {
            // 忽略
        }
    }

    private static void readMmcPack(File file, Found found) {
        try {
            Map<String, Object> root = Json.obj(Json.parse(read(file)));
            List<Object> components = root == null ? null : Json.list(root.get("components"));
            if (components == null) {
                return;
            }
            for (Object o : components) {
                Map<String, Object> c = Json.obj(o);
                if (c == null) {
                    continue;
                }
                String uid = Json.str(c.get("uid"), "");
                String version = Json.str(c.get("version"), "");
                if ("net.minecraft".equals(uid)) {
                    found.mcVersion = version;
                } else if (uid.contains("fabric-loader") || uid.contains("quilt-loader")
                        || uid.contains("minecraftforge") || uid.contains("neoforged")) {
                    found.loader = Mods.loaderOf(uid) == null ? found.loader : Mods.loaderOf(uid);
                    found.loaderVersion = version;
                }
            }
        } catch (Exception ignored) {
            // 忽略
        }
    }

    private static void readInstanceCfg(File file, Found found) {
        try {
            for (String line : read(file).split("\n")) {
                String trimmed = line.trim();
                if (trimmed.startsWith("IntendedVersion=")) {
                    String value = trimmed.substring("IntendedVersion=".length()).trim();
                    if (found.mcVersion.isEmpty()) {
                        found.mcVersion = value;
                    }
                }
            }
        } catch (Exception ignored) {
            // 忽略
        }
    }

    private static void readCurseForgeInstance(File file, Found found) {
        try {
            Map<String, Object> root = Json.obj(Json.parse(read(file)));
            if (root == null) {
                return;
            }
            found.mcVersion = Json.str(root.get("gameVersion"), found.mcVersion);
            Map<String, Object> loader = Json.obj(root.get("baseModLoader"));
            if (loader != null) {
                String name = Json.str(loader.get("name"), "");
                found.loader = Mods.loaderOf(name) == null ? found.loader : Mods.loaderOf(name);
                found.loaderVersion = Json.str(loader.get("forgeVersion"), "");
            }
        } catch (Exception ignored) {
            // 忽略
        }
    }

    private static void readModrinthProfile(File file, Found found) {
        try {
            Map<String, Object> root = Json.obj(Json.parse(read(file)));
            if (root == null) {
                return;
            }
            found.mcVersion = Json.str(root.get("game_version"), found.mcVersion);
            String loader = Json.str(root.get("loader"), "");
            if (!loader.isEmpty()) {
                found.loader = loader;
            }
            Map<String, Object> lv = Json.obj(root.get("loader_version"));
            if (lv != null) {
                found.loaderVersion = Json.str(lv.get("id"), "");
            }
        } catch (Exception ignored) {
            // 忽略
        }
    }

    /** 从 mods 里的元数据猜 MC 版本与加载器（前 8 个 jar 即可）。 */
    private static void sniffFromMods(File modsDir, Found found) {
        File[] jars = modsDir.listFiles();
        if (jars == null) {
            return;
        }
        int checked = 0;
        for (File jar : jars) {
            if (checked >= 8) {
                break;
            }
            if (!jar.isFile() || !jar.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".jar")) {
                continue;
            }
            checked++;
            Dependencies.Declared declared = Dependencies.read(jar);
            if (found.loader.isEmpty() && declared != null && declared.loader != null) {
                String loader = declared.loader.toLowerCase(java.util.Locale.ROOT);
                found.loader = loader.contains("quilt") ? "quilt"
                        : loader.contains("fabric") ? "fabric"
                        : loader.contains("neo") ? "neoforge"
                        : loader.contains("forge") ? "forge" : found.loader;
            }
            if (found.mcVersion.isEmpty()) {
                found.mcVersion = guessMcFromMods(jar);
            }
            if (!found.loader.isEmpty() && !found.mcVersion.isEmpty()) {
                return;
            }
        }
    }

    private static String guessMcFromMods(File jar) {
        try {
            java.util.zip.ZipFile zip = new java.util.zip.ZipFile(jar);
            try {
                java.util.zip.ZipEntry entry = zip.getEntry("fabric.mod.json");
                if (entry != null) {
                    java.io.InputStream in = zip.getInputStream(entry);
                    java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
                    try {
                        byte[] buf = new byte[8192];
                        int n;
                        while ((n = in.read(buf)) > 0) {
                            buffer.write(buf, 0, n);
                        }
                    } finally {
                        in.close();
                    }
                    String text = new String(buffer.toByteArray(), "UTF-8");
                    Map<String, Object> root = Json.obj(Json.parse(text));
                    Map<String, Object> depends = root == null ? null : Json.obj(root.get("depends"));
                    String mc = depends == null ? "" : Json.str(depends.get("minecraft"), "");
                    java.util.regex.Matcher m = java.util.regex.Pattern
                            .compile("(1\\\\.\\\\d{1,2}(\\\\.\\\\d{1,2})?)").matcher(mc);
                    if (m.find()) {
                        return m.group(1);
                    }
                }
            } finally {
                zip.close();
            }
        } catch (Exception ignored) {
            // 忽略
        }
        return "";
    }

    private static String read(File file) {
        try {
            return com.forgottenmelody.util.Text.readOrNull(file);
        } catch (Exception e) {
            return "";
        }
    }

    private static int countJars(File dir) {
        File[] files = dir == null ? null : dir.listFiles();
        if (files == null) {
            return 0;
        }
        int count = 0;
        for (File file : files) {
            if (file.isFile() && file.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".jar")) {
                count++;
            }
        }
        return count;
    }

    private static int countFiles(File dir, int depth) {
        if (dir == null || depth > 4) {
            return 0;
        }
        File[] files = dir.listFiles();
        if (files == null) {
            return 0;
        }
        int count = 0;
        for (File file : files) {
            if (file.isDirectory()) {
                String name = file.getName().toLowerCase(java.util.Locale.ROOT);
                if (name.equals("logs") || name.equals("crash-reports") || name.equals("screenshots")) {
                    continue;
                }
                count += countFiles(file, depth + 1);
            } else {
                count++;
            }
        }
        return count;
    }
}
