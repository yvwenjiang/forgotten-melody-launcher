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
        if (!plugins.isEmpty() && python.isEmpty()) {
            python = detectPython();
        }
        int started = 0;
        for (PluginProcess plugin : plugins) {
            if (!plugin.manifest().valid()) {
                plugin.log("清单有问题：" + plugin.manifest().problem);
                continue;
            }
            if (python.isEmpty()) {
                plugin.log("找不到 Python（设置里可以指定解释器路径）");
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
