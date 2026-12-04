/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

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

    /** probe 的最长等待：某些 javaw 没有 stdout，超时后按失败处理。 */
    private static final long PROBE_TIMEOUT_MS = 2500L;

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
            if (!process.waitFor(PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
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
     * 为某个版本选择 Java：优先用户指定，其次自动检测里「满足要求的最低版本」，
     * 再次当前 JVM。
     *
     * <p>只用 {@link #snapshot()} 里的扫描结果，不会在这里触发新的探测/扫描，
     * 因此可以安全地在 EDT 调用（早期版本会在这里同步扫描，直接把界面冻住）。
     */
    public static JavaRuntime forVersion(String configured, int requiredMajor) {
        JavaRuntime chosen = null;
        if (configured != null && !configured.trim().isEmpty()) {
            chosen = probe(configured);
            if (chosen != null && (requiredMajor <= 0 || chosen.major >= requiredMajor)) {
                return chosen;
            }
        }
        JavaRuntime best = bestFor(requiredMajor);
        if (best != null) {
            return best;
        }
        if (chosen != null) {
            return chosen;
        }
        return current();
    }

    /**
     * 在已扫描结果里选择满足要求的最低主版本；没有精确版本时取最低的更高版本。
     *
     * <p>快照还没准备好时：后台线程会等一次完整扫描（最长 20 s），EDT 上则直接返回，
     * 避免在 EDT 同步等待。因此安装/修复类逻辑（都在后台线程）拿到的仍是完整列表。
     */
    public static JavaRuntime bestFor(int requiredMajor) {
        List<JavaRuntime> all = SNAPSHOT;
        if (all.isEmpty() && !com.forgottenmelody.util.UiThread.isUiThread()) {
            all = detectAllBlocking(20000L);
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
     * {@code bin/java}，命中后用 {@link #probe} 验证。
     *
     * <p>耗时较长，**必须**在后台线程调用。
     *
     * @return 本次新发现的 Java（已并入缓存与快照）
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
        java.util.Set<String> visited = new java.util.HashSet<String>();
        int[] scanned = {0};
        for (String root : roots) {
            scanTree(new File(root), 0, 6, visited, scanned, found, listener);
        }
        Collections.sort(found, new Comparator<JavaRuntime>() {
            @Override
            public int compare(JavaRuntime a, JavaRuntime b) {
                if (a.major != b.major) {
                    return Integer.compare(b.major, a.major);
                }
                return a.path.compareToIgnoreCase(b.path);
            }
        });
        if (!found.isEmpty()) {
            synchronized (SCAN_LOCK) {
                for (JavaRuntime rt : found) {
                    CACHE.put(rt.path, rt);
                }
                SNAPSHOT = sortedSnapshot();
            }
        }
        return found;
    }

    /** 把缓存整理成按主版本从新到旧排序的只读列表。调用方需持有 SCAN_LOCK。 */
    private static List<JavaRuntime> sortedSnapshot() {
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
        return Collections.unmodifiableList(all);
    }

    private static void scanTree(File dir, int depth, int maxDepth, java.util.Set<String> visited,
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
                found.add(rt);
            }
        }
        File release = new File(dir, "release");
        if (release.isFile()) {
            File bin = new File(new File(dir, "bin"), javaName());
            if (bin.isFile()) {
                JavaRuntime rt = probe(bin.getAbsolutePath());
                if (rt != null && rt.major > 0 && !containsPath(found, rt.path)) {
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
                scanTree(child, depth + 1, maxDepth, visited, scanned, found, listener);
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

    /** 已确认可用的 Java（路径 → 运行时），由扫描线程写入。 */
    private static final Map<String, JavaRuntime> CACHE = new LinkedHashMap<String, JavaRuntime>();
    /** 最近一次扫描结果（只读快照）：EDT 直接读这里，绝不会卡住界面。 */
    private static volatile List<JavaRuntime> SNAPSHOT = Collections.emptyList();

    private static final Object SCAN_LOCK = new Object();
    private static boolean scanDone;
    private static boolean scanRunning;
    private static final List<Runnable> SCAN_CALLBACKS = new ArrayList<Runnable>();

    /** 当前扫描结果（只读）。不碰磁盘、不起子进程，可以安全地在 EDT 调用。 */
    public static List<JavaRuntime> snapshot() {
        return SNAPSHOT;
    }

    /** 触发后台 Java 扫描（幂等，不阻塞）。启动器启动时预先调用。 */
    public static void warmUp() {
        ensureScan();
    }

    /**
     * 返回已扫描到的 Java 列表，并确保后台扫描已经启动。
     *
     * <p>本方法**不等待**扫描完成；需要完整列表请用 {@link #detectAllBlocking(long)}。
     * 早期版本这里是 {@code synchronized} + 逐个 {@code java -version} 探测，
     * 多 JDK 的机器上一次能冻住界面十几秒，是「启动器有概率卡死」的主要来源。
     */
    public static List<JavaRuntime> detectAll() {
        ensureScan();
        return SNAPSHOT;
    }

    /** 等待扫描完成（最多 {@code timeoutMs}）。只应在后台线程调用。 */
    public static List<JavaRuntime> detectAllBlocking(long timeoutMs) {
        ensureScan();
        long deadline = System.currentTimeMillis() + Math.max(500L, timeoutMs);
        synchronized (SCAN_LOCK) {
            while (scanRunning && !scanDone) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) {
                    break;
                }
                try {
                    SCAN_LOCK.wait(Math.min(left, 200L));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        return SNAPSHOT;
    }

    /** 后台扫描完成后在 EDT 执行 {@code onDone}（已完成则立即执行）。 */
    public static void scanAsync(final Runnable onDone) {
        ensureScan();
        if (onDone == null) {
            return;
        }
        synchronized (SCAN_LOCK) {
            if (scanDone) {
                com.forgottenmelody.util.UiThread.run(onDone);
                return;
            }
            SCAN_CALLBACKS.add(onDone);
        }
    }

    private static void ensureScan() {
        synchronized (SCAN_LOCK) {
            if (scanRunning || scanDone) {
                return;
            }
            scanRunning = true;
        }
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                List<JavaRuntime> result = Collections.emptyList();
                try {
                    result = scan();
                } catch (RuntimeException ignored) {
                    // 扫描失败保留旧快照
                } finally {
                    List<Runnable> callbacks;
                    synchronized (SCAN_LOCK) {
                        if (!result.isEmpty()) {
                            SNAPSHOT = result;
                        }
                        scanRunning = false;
                        scanDone = true;
                        callbacks = new ArrayList<Runnable>(SCAN_CALLBACKS);
                        SCAN_CALLBACKS.clear();
                        SCAN_LOCK.notifyAll();
                    }
                    for (Runnable callback : callbacks) {
                        com.forgottenmelody.util.UiThread.run(callback);
                    }
                }
            }
        }, "java-scan");
        thread.setDaemon(true);
        thread.start();
    }

    /** 常见安装位置候选路径。 */
    private static List<String> candidatePaths() {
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
        return candidates;
    }

    /** 真正执行扫描：候选路径去重后**并行**探测（单个 2.5s 超时）。 */
    private static List<JavaRuntime> scan() {
        List<String> pending = new ArrayList<String>();
        for (String candidate : candidatePaths()) {
            String normalized = normalize(candidate);
            if (normalized == null) {
                continue;
            }
            synchronized (SCAN_LOCK) {
                if (CACHE.containsKey(normalized)) {
                    continue;
                }
            }
            if (!pending.contains(normalized)) {
                pending.add(normalized);
            }
        }
        if (!pending.isEmpty()) {
            final java.util.Queue<String> queue =
                    new java.util.concurrent.ConcurrentLinkedQueue<String>(pending);
            final List<JavaRuntime> found =
                    Collections.synchronizedList(new ArrayList<JavaRuntime>());
            int workers = Math.max(2, Math.min(8, pending.size()));
            List<Thread> threads = new ArrayList<Thread>(workers);
            for (int i = 0; i < workers; i++) {
                Thread thread = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        String next;
                        while ((next = queue.poll()) != null) {
                            JavaRuntime rt = probe(next);
                            if (rt != null && rt.major > 0) {
                                found.add(rt);
                            }
                        }
                    }
                }, "java-probe");
                thread.setDaemon(true);
                threads.add(thread);
                thread.start();
            }
            for (Thread thread : threads) {
                try {
                    thread.join(15000L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            synchronized (SCAN_LOCK) {
                for (JavaRuntime rt : found) {
                    CACHE.put(rt.path, rt);
                }
            }
        }
        synchronized (SCAN_LOCK) {
            return sortedSnapshot();
        }
    }

    /** 清空缓存并允许重新扫描（不阻塞，界面上的“重新检测”）。 */
    public static void clearCache() {
        synchronized (SCAN_LOCK) {
            CACHE.clear();
            SNAPSHOT = Collections.emptyList();
            scanDone = false;
            scanRunning = false;
        }
        ensureScan();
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
