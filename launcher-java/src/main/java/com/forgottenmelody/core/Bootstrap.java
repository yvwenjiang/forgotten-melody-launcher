package com.forgottenmelody.core;

import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.mc.Paths;
import com.forgottenmelody.plugin.PluginSystem;

import java.io.File;

/**
 * 附加模块启动器（白皮书 6.1）。
 *
 * <p>{@link com.forgottenmelody.Main} 只加了一行 {@code Bootstrap.start(config)}，
 * 其余逻辑都在这里：
 * <ol>
 *   <li>勾了「本地服务」→ 起 {@link CoreService}，把端点写进 {@code core-service.json}；</li>
 *   <li>勾了「插件系统」→ 起 {@link PluginSystem}，把端点交给插件进程；</li>
 *   <li>关窗口时统一关掉（顺序：插件 → 服务）。</li>
 * </ol>
 *
 * <p>两个开关都默认关闭：不打开时启动器行为与之前完全一致，不多一个线程、不多一次 IO。
 */
public final class Bootstrap {

    private static Engine engine;
    private static CoreService service;
    private static PluginSystem plugins;
    private static Thread hook;
    private static String lastError = "";

    private Bootstrap() {
    }

    /** 是否已经初始化过（重复调用是空操作）。 */
    public static synchronized boolean started() {
        return engine != null;
    }

    public static synchronized Engine engine(ConfigStore config) {
        if (engine == null) {
            engine = new Engine(config);
        }
        return engine;
    }

    public static synchronized CoreService service() {
        return service;
    }

    public static synchronized PluginSystem plugins() {
        return plugins;
    }

    public static synchronized String lastError() {
        return lastError;
    }

    /** 按配置启动附加模块；任何失败都只记日志，不影响主界面。 */
    public static synchronized void start(final ConfigStore config) {
        if (engine != null) {
            return;
        }
        engine = new Engine(config);
        lastError = "";
        applyAi(config);
        seedExamples(config);
        if (config.getCoreServiceEnabled()) {
            try {
                service = CoreService.startConfigured(engine, config);
                service.writeEndpointFile();
            } catch (Exception e) {
                lastError = "本地服务启动失败：" + e.getMessage();
                service = null;
            }
        }
        if (config.getPluginSystemEnabled()) {
            try {
                plugins = new PluginSystem(engine, config.getPluginDir(), config.getPythonPath());
                plugins.startAll(service == null ? "" : service.endpoint());
            } catch (Exception e) {
                lastError = (lastError.isEmpty() ? "" : lastError + "；")
                        + "插件系统启动失败：" + e.getMessage();
            }
        }
        hook = new Thread(new Runnable() {
            public void run() {
                shutdown();
            }
        }, "bootstrap-shutdown");
        Runtime.getRuntime().addShutdownHook(hook);
    }

    /**
     * 按配置装上（或卸下）本地 AI 分析后端。
     *
     * <p>只注册接口实现，不主动探测——探测放在后台线程里由 UI 触发，
     * 避免设置页打开时卡住。
     */
    public static synchronized void applyAi(ConfigStore config) {
        String endpoint = config == null ? "" : config.getAiEndpoint();
        if (endpoint == null || endpoint.trim().isEmpty()) {
            com.forgottenmelody.mc.LogAnalyzer.setAiBackend(null);
            return;
        }
        String model = config.getAiModel();
        com.forgottenmelody.mc.LogAnalyzer.setAiBackend(
                new com.forgottenmelody.mc.LogAnalyzer.LocalAi(endpoint, model, 20000));
    }

    /** 运行中重载插件（设置页 / 插件管理页的「重新加载」按钮）。 */
    public static synchronized int reloadPlugins(ConfigStore config, String endpoint) {
        if (engine == null) {
            engine = new Engine(config);
        }
        if (plugins == null) {
            plugins = new PluginSystem(engine, config.getPluginDir(), config.getPythonPath());
        }
        plugins.shutdown();
        String target = endpoint != null ? endpoint : (service == null ? "" : service.endpoint());
        return plugins.startAll(target);
    }

    /** 启动 / 停止本地服务（设置页即时生效）。 */
    public static synchronized String toggleService(ConfigStore config, boolean enable) {
        if (enable) {
            if (service != null && service.isRunning()) {
                return "已在运行：" + service.endpoint();
            }
            try {
                service = CoreService.startConfigured(engine(config), config);
                File file = service.writeEndpointFile();
                return "已启动：" + service.endpoint() + "（" + file.getName() + "）";
            } catch (Exception e) {
                return "启动失败：" + e.getMessage();
            }
        }
        if (service != null) {
            service.stop();
            service = null;
            return "已停止本地服务";
        }
        return "本地服务未运行";
    }

    /**
     * 首次运行时把内置示例插件释放到 {@code plugins/}。
     *
     * <p>单文件 EXE 里没有可写的 plugins 目录，所以示例（含 Python SDK）
     * 以资源形式打包，这里按「不存在才写」释放；
     * 已经存在的文件一律不覆盖（玩家改过就保留玩家的）。
     */
    public static void seedExamples(ConfigStore config) {
        String[] files = {
                "plugin_ipc.py",
                "example-logic-plugin/plugin.json",
                "example-logic-plugin/main.py",
                "example-ui-plugin/plugin.json",
                "example-ui-plugin/main.py",
                "example-h5-plugin/plugin.json",
                "example-h5-plugin/main.py",
                "example-h5-plugin/web/index.html",
                "example-h5-plugin/web/style.css",
                "example-h5-plugin/web/app.js"
        };
        File base = new File(config.getPluginDir());
        if (!base.isAbsolute()) {
            base = new File(Paths.root(), base.getPath());
        }
        base.mkdirs();
        for (String relative : files) {
            File target = new File(base, relative);
            if (target.isFile()) {
                continue;
            }
            java.io.InputStream in = Bootstrap.class
                    .getResourceAsStream("/plugins/" + relative);
            if (in == null) {
                return;
            }
            try {
                target.getParentFile().mkdirs();
                java.io.OutputStream out = new java.io.FileOutputStream(target);
                byte[] buffer = new byte[8192];
                int read;
                while ((read = in.read(buffer)) > 0) {
                    out.write(buffer, 0, read);
                }
                out.close();
            } catch (Exception ignored) {
                // 释放失败不影响运行
            } finally {
                try {
                    in.close();
                } catch (Exception ignored) {
                    // 忽略
                }
            }
        }
    }

    /** 只停插件，不动本地服务。 */
    public static synchronized void stopPlugins() {
        if (plugins != null) {
            try {
                plugins.shutdown();
            } catch (Exception ignored) {
                // 忽略
            }
            plugins = null;
        }
    }

    /** 关闭附加模块（幂等）。 */
    public static synchronized void shutdown() {
        if (plugins != null) {
            try {
                plugins.shutdown();
            } catch (Exception ignored) {
                // 忽略
            }
            plugins = null;
        }
        if (service != null) {
            try {
                service.stop();
            } catch (Exception ignored) {
                // 忽略
            }
            service = null;
        }
    }
}
