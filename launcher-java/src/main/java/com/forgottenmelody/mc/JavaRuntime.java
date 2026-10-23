package com.forgottenmelody.mc;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 本机 Java 运行时探测。
 *
 * <p>启动器不捆绑 JRE，因此启动前需要知道每个 Minecraft 实例该用哪个 Java。
 * 这里通过 {@code java -version} 读取主版本号、位数与厂商，并扫描常见安装位置；
 * 结果只用于选择可执行文件，不修改系统环境。
 */
public final class JavaRuntime {

    private static final Pattern VERSION = Pattern.compile("version \"([^\"]+)\"");

    public final String path;
    public final int major;
    public final boolean x64;
    public final String vendor;
    public final String raw;

    private JavaRuntime(String path, int major, boolean x64, String vendor, String raw) {
        this.path = path;
        this.major = major;
        this.x64 = x64;
        this.vendor = vendor;
        this.raw = raw;
    }

    /** 更短的下拉框标签：Java 版本 + 厂商 + 安装目录。 */
    public String shortLabel() {
        StringBuilder sb = new StringBuilder();
        sb.append("Java ").append(major > 0 ? String.valueOf(major) : "?");
        sb.append(x64 ? " 64 位" : " 32 位");
        if (vendor != null && !vendor.isEmpty()) {
            sb.append(" · ").append(vendor);
        }
        File home = new File(path).getParentFile();
        if (home != null) {
            String h = home.getParent();
            if (h != null && !h.isEmpty()) {
                sb.append(" — ").append(h);
                return sb.toString();
            }
        }
        return sb.append(" — ").append(path).toString();
    }

    /** 用于下拉框的简短描述。 */
    public String label() {
        StringBuilder sb = new StringBuilder();
        sb.append("Java ").append(major > 0 ? String.valueOf(major) : "?");
        sb.append(x64 ? "（64 位）" : "（32 位）");
        if (vendor != null && !vendor.isEmpty()) {
            sb.append(" · ").append(vendor);
        }
        sb.append(" — ").append(path);
        return sb.toString();
    }

    @Override
    public String toString() {
        return label();
    }

    /** 探测指定路径；路径可以是 java、javaw、Java 安装目录或空。无法运行时返回 null。 */
    public static JavaRuntime probe(String rawPath) {
        String path = normalize(rawPath);
        if (path == null || !new File(path).isFile()) {
            return null;
        }
        Process process = null;
        try {
            ProcessBuilder pb = new ProcessBuilder(path, "-version");
            pb.redirectErrorStream(true);
            process = pb.start();
            StringBuilder out = new StringBuilder();
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
            try {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (out.length() < 8192) {
                        out.append(line).append('\n');
                    }
                }
            } finally {
                reader.close();
            }
            // 某些 javaw 没有 stdout；超时后按失败处理，避免界面卡住。
            if (!process.waitFor(8, TimeUnit.SECONDS)) {
                process.destroy();
                return null;
            }
            String text = out.toString();
            Matcher m = VERSION.matcher(text);
            if (!m.find()) {
                return null;
            }
            String version = m.group(1);
            int major = majorOf(version);
            String lower = text.toLowerCase();
            boolean x64 = lower.contains("64-bit") || lower.contains("x86_64")
                    || lower.contains("amd64") || lower.contains("aarch64");
            String vendor = text.contains("OpenJDK") ? "OpenJDK"
                    : text.contains("Java(TM)") ? "Oracle"
                    : text.contains("Eclipse Adoptium") ? "Adoptium"
                    : text.contains("Microsoft") ? "Microsoft" : "Java";
            return new JavaRuntime(path, major, x64, vendor, text);
        } catch (Exception e) {
            if (process != null) {
                process.destroy();
            }
            return null;
        }
    }

    /** 当前启动器自身的 Java，作为“自动”的兜底。 */
    public static JavaRuntime current() {
        String home = System.getProperty("java.home", "");
        return probe(new File(home, "bin/" + javaName()).getAbsolutePath());
    }

    /**
     * 为某个版本选择 Java：优先用户指定，其次当前 JVM，最后选择满足主版本要求的最低
     * Java（避免用过新的 Java 启动旧 Forge）。
     */
    public static JavaRuntime forVersion(String configured, int requiredMajor) {
        JavaRuntime chosen = probe(configured);
        if (chosen != null) {
            return chosen;
        }
        // 有明确要求时优先挑选“满足要求的最低版本”，避免用过新的 Java 启动旧 Forge。
        if (requiredMajor > 0) {
            JavaRuntime best = bestFor(requiredMajor);
            if (best != null) {
                return best;
            }
        }
        JavaRuntime current = current();
        if (current != null && (requiredMajor <= 0 || current.major >= requiredMajor)) {
            return current;
        }
        JavaRuntime best = bestFor(requiredMajor);
        return best != null ? best : current;
    }

    /** 选择满足要求的最低主版本；没有精确版本时取最低的更高版本。 */
    public static JavaRuntime bestFor(int requiredMajor) {
        List<JavaRuntime> all = detectAll();
        if (all.isEmpty()) {
            return null;
        }
        JavaRuntime best = null;
        for (JavaRuntime rt : all) {
            if (!rt.x64) {
                continue;
            }
            if (best == null) {
                best = rt;
                continue;
            }
            if (requiredMajor > 0 && rt.major >= requiredMajor) {
                if (best.major < requiredMajor || rt.major < best.major) {
                    best = rt;
                }
            } else if (requiredMajor > 0 && best.major < requiredMajor) {
                // 都不满足要求时保留版本最高的，便于给出清晰报错。
                if (rt.major > best.major) {
                    best = rt;
                }
            } else if (requiredMajor <= 0 && rt.major < best.major) {
                best = rt;
            }
        }
        return best;
    }

    private static final Map<String, JavaRuntime> CACHE = new LinkedHashMap<String, JavaRuntime>();

    /** 扫描并缓存常见 Java 安装位置；按主版本从新到旧排序。 */
    public static synchronized List<JavaRuntime> detectAll() {
        if (!CACHE.isEmpty()) {
            return new ArrayList<JavaRuntime>(CACHE.values());
        }
        List<String> candidates = new ArrayList<String>();
        addEnv(candidates, "JAVA_HOME");
        addEnv(candidates, "JDK_HOME");
        addEnv(candidates, "GRAALVM_HOME");
        candidates.add(new File(System.getProperty("java.home", ""), "bin/" + javaName()).getAbsolutePath());
        // 启动器自动下载的 JRE（Adoptium）
        glob(candidates, new File(System.getProperty("user.home", ""), ".forgotten-melody/jre"), 4);

        // PATH
        String pathEnv = System.getenv("PATH");
        if (pathEnv != null) {
            for (String part : pathEnv.split(Pattern.quote(File.pathSeparator))) {
                if (!part.trim().isEmpty()) {
                    candidates.add(new File(part.trim(), javaName()).getAbsolutePath());
                }
            }
        }

        // 常见安装目录
        if (MinecraftLauncher.isWindows()) {
            for (String env : new String[]{"ProgramFiles", "ProgramFiles(x86)", "LOCALAPPDATA"}) {
                String base = System.getenv(env);
                if (base == null || base.isEmpty()) {
                    continue;
                }
                File root = new File(base);
                glob(candidates, new File(root, "Java"), 2);
                glob(candidates, new File(root, "Eclipse Adoptium"), 2);
                glob(candidates, new File(root, "Eclipse Foundation"), 2);
                glob(candidates, new File(root, "Microsoft"), 2);
                glob(candidates, new File(root, "Zulu"), 2);
                glob(candidates, new File(root, "BellSoft"), 3);
                glob(candidates, new File(root, "Amazon Corretto"), 2);
                glob(candidates, new File(root, "Semeru"), 2);
                glob(candidates, new File(root, "Programs"), 4);
            }
        } else if (System.getProperty("os.name", "").toLowerCase().contains("mac")) {
            glob(candidates, new File("/Library/Java/JavaVirtualMachines"), 4);
            glob(candidates, new File(System.getProperty("user.home", ""), "Library/Java/JavaVirtualMachines"), 4);
        } else {
            glob(candidates, new File("/usr/lib/jvm"), 2);
            glob(candidates, new File("/usr/lib64/jvm"), 2);
            glob(candidates, new File("/usr/java"), 2);
            glob(candidates, new File("/opt"), 3);
            File home = new File(System.getProperty("user.home", ""));
            glob(candidates, new File(home, ".sdkman/candidates/java"), 2);
            glob(candidates, new File(home, ".gradle/jdks"), 2);
            glob(candidates, new File(home, ".jdks"), 2);
            glob(candidates, new File(home, ".local/share/JetBrains/Toolbox/apps"), 5);
        }

        for (String candidate : candidates) {
            String normalized = normalize(candidate);
            if (normalized == null || CACHE.containsKey(normalized)) {
                continue;
            }
            JavaRuntime rt = probe(normalized);
            if (rt != null && rt.major > 0) {
                CACHE.put(normalized, rt);
            }
        }
        List<JavaRuntime> all = new ArrayList<JavaRuntime>(CACHE.values());
        Collections.sort(all, new Comparator<JavaRuntime>() {
            @Override
            public int compare(JavaRuntime a, JavaRuntime b) {
                if (a.major != b.major) {
                    return Integer.compare(b.major, a.major);
                }
                return a.path.compareToIgnoreCase(b.path);
            }
        });
        return all;
    }

    /** 深度搜索进度回调。 */
    public interface SearchListener {
        void onProgress(int scanned, String current);
    }

    /**
     * 深度搜索本机 Java：递归扫描常见安装根目录、用户目录与（Windows）各盘符。
     *
     * <p>「自动检测」只覆盖标准位置；某些启动器/IDE 会把 JDK 解压到
     * {@code ~/.gradle/jdks}、{@code ~/AppData/Roaming/PrismLauncher/java}、
     * {@code /opt/xxx/jdk} 之类的地方，普通检测找不到。这里按目录树扫描
     * {@code bin/java} 与 JDK 的 {@code release} 文件，命中后用 {@link #probe} 验证。
     *
     * @return 本次新发现的 Java（已并入缓存）
     */
    public static List<JavaRuntime> deepSearch(SearchListener listener) {
        List<String> roots = new ArrayList<String>();
        String home = System.getProperty("user.home", "");
        if (MinecraftLauncher.isWindows()) {
            for (String env : new String[]{"ProgramFiles", "ProgramFiles(x86)", "ProgramData",
                    "LOCALAPPDATA", "APPDATA"}) {
                String base = System.getenv(env);
                if (base != null && !base.isEmpty()) {
                    roots.add(base);
                }
            }
            roots.add(new File(home, "scoop/apps").getAbsolutePath());
            roots.add(new File(home, ".jdks").getAbsolutePath());
            roots.add(new File(home, "AppData/Roaming").getAbsolutePath());
            for (char c = 'C'; c <= 'Z'; c++) {
                File drive = new File(c + ":\\");
                if (drive.isDirectory()) {
                    roots.add(drive.getAbsolutePath());
                }
            }
        } else if (System.getProperty("os.name", "").toLowerCase().contains("mac")) {
            roots.add("/Library/Java/JavaVirtualMachines");
            roots.add(new File(home, "Library/Java/JavaVirtualMachines").getAbsolutePath());
            roots.add("/Applications");
            roots.add("/opt");
        } else {
            roots.add("/usr/lib/jvm");
            roots.add("/usr/lib64/jvm");
            roots.add("/usr/java");
            roots.add("/opt");
            roots.add("/usr/local");
            roots.add("/snap");
            roots.add(new File(home, ".sdkman/candidates/java").getAbsolutePath());
            roots.add(new File(home, ".gradle/jdks").getAbsolutePath());
            roots.add(new File(home, ".jdks").getAbsolutePath());
            roots.add(new File(home, ".local/share/JetBrains/Toolbox/apps").getAbsolutePath());
            roots.add(new File(home, ".var/app").getAbsolutePath());
        }
        roots.add(home);

        List<JavaRuntime> found = new ArrayList<JavaRuntime>();
        java.util.Set<String> visitedDirs = new java.util.HashSet<String>();
        int[] scanned = {0};
        for (String root : roots) {
            scan(new File(root), 0, 6, visitedDirs, scanned, found, listener);
        }
        // 排序：新版本在前，便于下拉框阅读
        Collections.sort(found, new Comparator<JavaRuntime>() {
            @Override
            public int compare(JavaRuntime a, JavaRuntime b) {
                if (a.major != b.major) {
                    return Integer.compare(b.major, a.major);
                }
                return a.path.compareToIgnoreCase(b.path);
            }
        });
        return found;
    }

    private static void scan(File dir, int depth, int maxDepth, java.util.Set<String> visited,
                            int[] scanned, List<JavaRuntime> found, SearchListener listener) {
        if (dir == null || depth > maxDepth) {
            return;
        }
        String path;
        try {
            path = dir.getCanonicalPath();
        } catch (Exception e) {
            return;
        }
        if (!visited.add(path)) {
            return;
        }
        String name = dir.getName().toLowerCase();
        String plain = name.startsWith(".") ? name.substring(1) : name;
        // 跳过明显无关或巨大的目录，避免扫描整块盘（缓存/包管理器目录尤其费时）
        if (depth > 0 && (name.equals(".git") || name.equals(".cache") || name.equals(".npm")
                || name.equals(".cargo") || name.equals(".rustup") || name.equals(".m2")
                || name.equals(".nuget") || name.equals(".gradle/caches")
                || plain.equals("node_modules") || plain.equals("proc") || plain.equals("sys")
                || plain.equals("dev") || plain.equals("$recycle.bin") || plain.equals("system32")
                || plain.equals("winsxs") || plain.equals("windows") || plain.equals("steamapps")
                || plain.equals("cache") || plain.equals("temp") || plain.equals("tmp")
                || plain.equals("__pycache__") || plain.equals("site-packages")
                || plain.equals("venv") || plain.equals("target") || plain.equals("obj"))) {
            return;
        }
        if (!dir.isDirectory()) {
            return;
        }
        scanned[0]++;
        if (listener != null && scanned[0] % 40 == 0) {
            listener.onProgress(scanned[0], dir.getAbsolutePath());
        }
        File java = new File(new File(dir, "bin"), javaName());
        if (java.isFile()) {
            JavaRuntime rt = probe(java.getAbsolutePath());
            if (rt != null && rt.major > 0 && !containsPath(found, rt.path)) {
                synchronized (CACHE) {
                    CACHE.put(rt.path, rt);
                }
                found.add(rt);
            }
        }
        File release = new File(dir, "release");
        if (release.isFile()) {
            File bin = new File(new File(dir, "bin"), javaName());
            if (bin.isFile()) {
                JavaRuntime rt = probe(bin.getAbsolutePath());
                if (rt != null && rt.major > 0 && !containsPath(found, rt.path)) {
                    synchronized (CACHE) {
                        CACHE.put(rt.path, rt);
                    }
                    found.add(rt);
                }
            }
        }
        File[] children = dir.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            if (child.isDirectory()) {
                scan(child, depth + 1, maxDepth, visited, scanned, found, listener);
            }
        }
    }

    private static boolean containsPath(List<JavaRuntime> list, String path) {
        for (JavaRuntime rt : list) {
            if (rt.path.equalsIgnoreCase(path)) {
                return true;
            }
        }
        return false;
    }

    /** 清空缓存（设置页“重新检测”）。 */
    public static synchronized void clearCache() {
        CACHE.clear();
    }

    private static void addEnv(List<String> out, String name) {
        String value = System.getenv(name);
        if (value != null && !value.trim().isEmpty()) {
            out.add(new File(value.trim(), "bin/" + javaName()).getAbsolutePath());
        }
    }

    private static void glob(List<String> out, File root, int depth) {
        if (root == null || depth < 0 || !root.isDirectory()) {
            return;
        }
        File[] children = root.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            if (child.isDirectory()) {
                out.add(new File(new File(child, "bin"), javaName()).getAbsolutePath());
                out.add(new File(new File(new File(child, "Contents/Home"), "bin"), javaName()).getAbsolutePath());
                if (depth > 0) {
                    glob(out, child, depth - 1);
                }
            }
        }
    }

    private static String javaName() {
        return MinecraftLauncher.isWindows() ? "java.exe" : "java";
    }

    /** 目录 → bin/java；javaw → 同目录 java；其余原样。 */
    static String normalize(String rawPath) {
        if (rawPath == null) {
            return null;
        }
        String p = rawPath.trim();
        if (p.isEmpty()) {
            return null;
        }
        File f = new File(p);
        if (f.isDirectory()) {
            f = new File(new File(f, "bin"), javaName());
        }
        if (MinecraftLauncher.isWindows()
                && f.getName().equalsIgnoreCase("javaw.exe")) {
            File java = new File(f.getParentFile(), "java.exe");
            if (java.isFile()) {
                f = java;
            }
        }
        if (!f.isAbsolute()) {
            f = f.getAbsoluteFile();
        }
        try {
            // 统一符号链接/短路径，避免同一个 Java 在下拉框里出现多次。
            return f.getCanonicalPath();
        } catch (Exception e) {
            return f.getPath();
        }
    }

    static int majorOf(String version) {
        if (version == null) {
            return 0;
        }
        String v = version.trim();
        try {
            if (v.startsWith("1.")) {
                int dot = v.indexOf('.', 2);
                return Integer.parseInt(dot < 0 ? v.substring(2) : v.substring(2, dot));
            }
            int dot = v.indexOf('.');
            return Integer.parseInt(dot < 0 ? v : v.substring(0, dot));
        } catch (Exception e) {
            return 0;
        }
    }
}
