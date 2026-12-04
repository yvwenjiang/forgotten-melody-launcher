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
 * <p>职责三件事：扫描 {@code plugins/}、按清单拉起 Python 子进程、统一关闭。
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
        String name = dirName == null || dirName.trim().isEmpty() ? "plugins" : dirName.trim();
        File base = new File(name);
        this.dir = base.isAbsolute() ? base : new File(Paths.root(), name);
        this.python = pythonHint == null ? "" : pythonHint.trim();
    }

    public File dir() {
        dir.mkdirs();
        return dir;
    }

    public List<PluginProcess> plugins() {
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

    public List<String> disabledIds() {
        return new ArrayList<String>(disabled);
    }

    /** 删除插件目录（只删 plugins/<id>，不碰别处）。 */
    public boolean delete(PluginProcess plugin) {
        File dir = plugin.dir();
        File base = dir();
        try {
            String basePath = base.getCanonicalPath();
            String target = dir.getCanonicalPath();
            if (!target.startsWith(basePath + File.separator) || target.equals(basePath)) {
                return false;
            }
        } catch (Exception e) {
            return false;
        }
        com.forgottenmelody.mc.FileOps.deleteTree(dir);
        disabled.remove(plugin.manifest().id);
        saveDisabled();
        return !dir.exists();
    }

    /**
     * 安装插件：支持目录或 {@code .zip}。
     *
     * @return 安装后的插件目录
     */
    public File install(File source) throws Exception {
        if (source == null || !source.exists()) {
            throw new java.io.FileNotFoundException("找不到：" + source);
        }
        File base = dir();
        File target;
        if (source.isDirectory()) {
            target = new File(base, source.getName());
            if (target.exists()) {
                throw new java.io.IOException("同名插件已存在：" + target.getName());
            }
            com.forgottenmelody.mc.FileOps.copyTree(source, target);
            return target;
        }
        String name = source.getName();
        if (!name.toLowerCase(java.util.Locale.ROOT).endsWith(".zip")) {
            throw new java.io.IOException("只支持文件夹或 .zip：" + name);
        }
        File temp = new java.io.File(base, ".install-" + System.currentTimeMillis());
        temp.mkdirs();
        java.util.zip.ZipFile zip = new java.util.zip.ZipFile(source);
        try {
            byte[] buffer = new byte[8192];
            java.util.Enumeration<? extends java.util.zip.ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                java.util.zip.ZipEntry entry = entries.nextElement();
                String entryName = entry.getName().replace('\\', '/');
                if (entryName.contains("..") || entryName.startsWith("/")) {
                    continue;
                }
                File out = new File(temp, entryName);
                if (entry.isDirectory()) {
                    out.mkdirs();
                    continue;
                }
                out.getParentFile().mkdirs();
                java.io.InputStream in = zip.getInputStream(entry);
                java.io.OutputStream stream = new java.io.FileOutputStream(out);
                int read;
                while ((read = in.read(buffer)) > 0) {
                    stream.write(buffer, 0, read);
                }
                stream.close();
                in.close();
            }
        } finally {
            zip.close();
        }
        // 包内多套了一层目录时压平
        File root = temp;
        File[] children = temp.listFiles();
        if (children != null && children.length == 1 && children[0].isDirectory()
                && !new File(temp, "plugin.json").isFile()) {
            root = children[0];
        }
        File manifest = new File(root, "plugin.json");
        if (!manifest.isFile()) {
            com.forgottenmelody.mc.FileOps.deleteTree(temp);
            throw new java.io.IOException("这个 zip 里没有 plugin.json");
        }
        PluginManifest parsed = PluginManifest.load(manifest);
        if (!parsed.valid()) {
            com.forgottenmelody.mc.FileOps.deleteTree(temp);
            throw new java.io.IOException("插件清单有问题：" + parsed.problem);
        }
        target = new File(base, parsed.id);
        if (target.exists()) {
            com.forgottenmelody.mc.FileOps.deleteTree(temp);
            throw new java.io.IOException("同名插件已存在：" + parsed.id);
        }
        com.forgottenmelody.mc.FileOps.move(root, target);
        if (temp.exists()) {
            com.forgottenmelody.mc.FileOps.deleteTree(temp);
        }
        return target;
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
            if (!child.isDirectory() || !manifestFile.isFile()) {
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
        plugins.clear();
        plugins.addAll(scan());
        loadDisabled();
        if (!plugins.isEmpty() && python.isEmpty()) {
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
            if (python.isEmpty()) {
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
        plugins.clear();
        plugins.addAll(scan());
        return plugins();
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
