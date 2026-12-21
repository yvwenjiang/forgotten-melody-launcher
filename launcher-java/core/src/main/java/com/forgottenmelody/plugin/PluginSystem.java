/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.plugin;

import com.forgottenmelody.core.Engine;
import com.forgottenmelody.mc.Paths;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 插件系统（白皮书第 5 章）。
 *
 * <p>职责三件事：扫描 {@code plugins/}、按清单拉起 Python 子进程或加载进程内 Java 插件、统一关闭。
 * 宿主（启动器）本身不引入任何 Python 依赖；没装 Python 只是插件无法启动，
 * 主程序照常可用（UI 里会显示原因）。
 */
public final class PluginSystem {

    private final Engine engine;
    private final File dir;
    private final List<PluginProcess> plugins = new ArrayList<PluginProcess>();
    /** 被玩家禁用的插件 id（写在 plugins/disabled.json）。 */
    private final java.util.Set<String> disabled = new java.util.LinkedHashSet<String>();
    private volatile String endpoint = "";
    private volatile String python = "";
    private volatile boolean running;

    public PluginSystem(Engine engine, String dirName, String pythonHint) {
        this.engine = engine;
        this.dir = resolveDir(dirName);
        this.python = pythonHint == null ? "" : pythonHint.trim();
    }

    /** 安装、扫描与诊断使用同一个配置路径。 */
    public static File resolveDir(String dirName) {
        String name = dirName == null || dirName.trim().isEmpty() ? "plugins" : dirName.trim();
        File base = new File(name);
        return (base.isAbsolute() ? base : new File(Paths.root(), name)).toPath()
                .toAbsolutePath().normalize().toFile();
    }

    public File dir() {
        dir.mkdirs();
        return dir;
    }

    public synchronized List<PluginProcess> plugins() {
        return new ArrayList<PluginProcess>(plugins);
    }

    public boolean isRunning() {
        return running;
    }

    public String python() {
        return python;
    }

    /** 扫描插件目录：每个含 {@code plugin.json} 的子目录算一个插件。 */
    /** 读取 {@code plugins/disabled.json}。 */
    public void loadDisabled() {
        disabled.clear();
        java.io.File file = new java.io.File(dir(), "disabled.json");
        if (!file.isFile()) {
            return;
        }
        try {
            for (Object item : com.forgottenmelody.util.Json.list(
                    com.forgottenmelody.util.Json.parse(com.forgottenmelody.util.Text.read(file)))) {
                disabled.add(String.valueOf(item));
            }
        } catch (Exception ignored) {
            // 文件坏了就当没有禁用项
        }
    }

    public void saveDisabled() {
        java.io.File file = new java.io.File(dir(), "disabled.json");
        try {
            com.forgottenmelody.util.Text.write(file,
                    com.forgottenmelody.util.Json.stringify(new ArrayList<String>(disabled)));
        } catch (Exception ignored) {
            // 忽略
        }
    }

    public boolean isDisabled(String id) {
        return disabled.contains(id);
    }

    /** 启用/禁用插件（下次「启动全部」生效）。 */
    public void setDisabled(String id, boolean value) {
        if (value) {
            disabled.add(id);
        } else {
            disabled.remove(id);
        }
        saveDisabled();
    }

    public void setDisabledChecked(String id, boolean value) throws java.io.IOException {
        if (value) disabled.add(id);
        else disabled.remove(id);
        com.forgottenmelody.util.Text.write(new File(dir(), "disabled.json"),
                com.forgottenmelody.util.Json.stringify(new ArrayList<String>(disabled)));
    }

    public List<String> disabledIds() {
        return new ArrayList<String>(disabled);
    }

    private static final String REMOVED_DIRECTORY = ".melody-removed-plugins";

    /** 同盘归档插件目录；不遍历其中的文件，也不降级为递归删除。 */
    public boolean delete(PluginProcess plugin) {
        java.nio.file.Path slot = null;
        try {
            java.nio.file.Path base = dir().toPath().toAbsolutePath().normalize();
            java.nio.file.Path target = plugin.dir().toPath().toAbsolutePath().normalize();
            if (!base.equals(target.getParent()) || !plainDirectory(base) || !plainDirectory(target)) return false;
            java.nio.file.Path removed = base.resolve(REMOVED_DIRECTORY);
            if (java.nio.file.Files.notExists(removed, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                java.nio.file.Files.createDirectory(removed);
            }
            if (!plainDirectory(removed)) return false;
            slot = java.nio.file.Files.createTempDirectory(removed, "restore-");
            setDisabledChecked(plugin.manifest().id, true);
            java.nio.file.Files.move(target, slot.resolve(target.getFileName()), java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            return true;
        } catch (java.io.IOException | SecurityException e) {
            if (slot != null) {
                try { java.nio.file.Files.deleteIfExists(slot); } catch (java.io.IOException ignored) { }
            }
            return false;
        }
    }

    private static boolean plainDirectory(java.nio.file.Path path) throws java.io.IOException {
        return java.nio.file.Files.isDirectory(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                && path.equals(path.toRealPath());
    }

    /**
     * 安装插件：支持目录或 {@code .zip}。
     *
     * @return 安装后的插件目录
     */
    public File install(File source) throws Exception {
        return install(source, null, null, false);
    }

    public File installDisabled(File source, String id, String version) throws Exception {
        return install(source, id, version, true);
    }

    private File install(File source, String id, String version, boolean disable) throws Exception {
        if (source == null || !source.exists()) throw new java.io.IOException("找不到插件包");
        java.nio.file.Path temp = java.nio.file.Files.createTempDirectory(dir().toPath(), ".install-");
        try {
            File root = temp.toFile();
            if (source.isDirectory()) {
                java.nio.file.Path from = source.getCanonicalFile().toPath();
                if (temp.toRealPath().startsWith(from)) throw new java.io.IOException("不能安装插件目录自身");
                try (java.util.stream.Stream<java.nio.file.Path> paths = java.nio.file.Files.walk(from)) {
                    java.util.Iterator<java.nio.file.Path> files = paths.iterator();
                    long total = 0;
                    for (int count = 0; files.hasNext(); count++) {
                        java.nio.file.Path path = files.next();
                        if (count >= 2048 || java.nio.file.Files.isSymbolicLink(path)) {
                            throw new java.io.IOException("插件目录过大或含符号链接");
                        }
                        java.nio.file.Path out = temp.resolve(from.relativize(path));
                        if (java.nio.file.Files.isDirectory(path)) java.nio.file.Files.createDirectories(out);
                        else if (java.nio.file.Files.isRegularFile(path)) {
                            try (java.io.InputStream in = java.nio.file.Files.newInputStream(path)) {
                                total = copyLimited(in, out, total);
                            }
                        } else throw new java.io.IOException("插件目录含非普通文件");
                    }
                }
            } else {
                if (!source.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".zip")) {
                    throw new java.io.IOException("只支持插件目录或 ZIP");
                }
                try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(source)) {
                    if (zip.size() > 2048) throw new java.io.IOException("插件文件数量过多");
                    long total = 0;
                    java.util.Enumeration<? extends java.util.zip.ZipEntry> entries = zip.entries();
                    while (entries.hasMoreElements()) {
                        java.util.zip.ZipEntry entry = entries.nextElement();
                        String name = entry.getName().replace('\\', '/');
                        if (name.startsWith("/") || name.contains(":") || java.util.Arrays.asList(name.split("/")).contains("..")) {
                            throw new java.io.IOException("插件包含无效路径");
                        }
                        java.nio.file.Path out = temp.resolve(name).normalize();
                        if (!out.startsWith(temp) || out.equals(temp)) throw new java.io.IOException("插件包含无效路径");
                        if (entry.isDirectory()) java.nio.file.Files.createDirectories(out);
                        else {
                            java.nio.file.Files.createDirectories(out.getParent());
                            try (java.io.InputStream in = zip.getInputStream(entry)) {
                                total = copyLimited(in, out, total);
                            }
                        }
                    }
                }
                File[] children = root.listFiles();
                if (children != null && children.length == 1 && children[0].isDirectory()) root = children[0];
            }
            PluginManifest manifest = PluginManifest.load(new File(root, "plugin.json"));
            if (!manifest.valid()) throw new java.io.IOException("无效插件：" + manifest.problem);
            if ((id != null && !id.equals(manifest.id)) || (version != null && !version.equals(manifest.version))) {
                throw new java.io.IOException("插件清单的 ID 或版本与目录不一致");
            }
            File target = new File(dir(), manifest.id);
            for (PluginProcess installed : scan()) {
                if (manifest.id.equals(installed.manifest().id)) throw new java.io.IOException("同名插件已存在：" + manifest.id);
            }
            if (disable) setDisabledChecked(manifest.id, true);
            java.nio.file.Files.move(root.toPath(), target.toPath());
            return target;
        } finally {
            com.forgottenmelody.mc.FileOps.deleteTree(temp.toFile());
        }
    }

    private static long copyLimited(java.io.InputStream in, java.nio.file.Path out, long total) throws java.io.IOException {
        try (java.io.OutputStream stream = java.nio.file.Files.newOutputStream(out,
                java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE)) {
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) != -1) {
                total += n;
                if (total > 64L * 1024 * 1024) throw new java.io.IOException("插件解包超过 64 MiB");
                stream.write(buffer, 0, n);
            }
        }
        return total;
    }

    public List<PluginProcess> scan() {
        List<PluginProcess> found = new ArrayList<PluginProcess>();
        File[] children = dir().listFiles();
        if (children == null) {
            return found;
        }
        java.util.Arrays.sort(children);
        for (File child : children) {
            File manifestFile = new File(child, "plugin.json");
            if (REMOVED_DIRECTORY.equals(child.getName()) || child.getName().startsWith(".install-")
                    || java.nio.file.Files.isSymbolicLink(child.toPath())
                    || !child.isDirectory() || !manifestFile.isFile()) {
                continue;
            }
            PluginManifest manifest = PluginManifest.load(manifestFile);
            found.add(new PluginProcess(manifest, child));
        }
        return found;
    }

    /**
     * 启动全部插件。
     *
     * @param endpoint 核心服务端点（可为空）
     * @return 成功启动的数量
     */
    public int startAll(String endpoint) {
        this.endpoint = endpoint == null ? "" : endpoint;
        synchronized (this) {
            plugins.clear();
            plugins.addAll(scan());
        }
        loadDisabled();
        boolean hasPython = false;
        for (PluginProcess plugin : plugins) {
            if (plugin.manifest().valid() && !disabled.contains(plugin.manifest().id)
                    && !plugin.manifest().javaPlugin()) {
                hasPython = true;
                break;
            }
        }
        if (hasPython && python.isEmpty()) {
            // 先看启动器自己装的便携版，再看系统里的 Python
            python = PythonRuntime.resolve("");
        }
        int started = 0;
        for (PluginProcess plugin : plugins) {
            if (disabled.contains(plugin.manifest().id)) {
                plugin.log("已被玩家禁用（插件管理页可重新启用）");
                continue;
            }
            if (!plugin.manifest().valid()) {
                plugin.log("清单有问题：" + plugin.manifest().problem);
                continue;
            }
            if (!plugin.manifest().javaPlugin() && python.isEmpty()) {
                plugin.log("找不到 Python：" + PythonRuntime.installHint());
                continue;
            }
            plugin.start(engine, python, this.endpoint);
            if (plugin.running()) {
                started++;
            }
        }
        running = true;
        return started;
    }

    /** 关闭全部插件（优雅 10 秒，超时强杀）。 */
    public void shutdown() {
        // 插件都停了，它们登记的接口地址也就没用了：留着只会让界面转到死端口
        PluginApiRegistry.clear();
        for (PluginProcess plugin : plugins) {
            plugin.stop(10000);
        }
        running = false;
    }

    /** 重新扫描（不启动新进程，UI 刷新用）。 */
    public List<PluginProcess> reload() {
        if (running) {
            shutdown();
        }
        synchronized (this) {
            plugins.clear();
            plugins.addAll(scan());
            return plugins();
        }
    }

    /**
     * 探测 Python：优先 {@code python3}，其次 {@code python}。
     *
     * @return 解释器路径；找不到时返回空串
     */
    public static String detectPython() {
        String[] candidates = {"python3", "python", "py"};
        for (String candidate : candidates) {
            try {
                Process process = new ProcessBuilder(candidate, "--version")
                        .redirectErrorStream(true).start();
                java.io.InputStream in = process.getInputStream();
                byte[] buffer = new byte[256];
                int read = in.read(buffer);
                process.waitFor();
                String text = read > 0 ? new String(buffer, 0, read, "UTF-8") : "";
                if (text.toLowerCase(java.util.Locale.ROOT).contains("python")) {
                    return candidate;
                }
            } catch (Exception ignored) {
                // 试下一个
            }
        }
        return "";
    }
}
