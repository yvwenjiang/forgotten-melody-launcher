/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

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

    /**
     * 当前核心服务的访问令牌（没起服务时返回空串）。
     *
     * <p>只给进程内需要转发凭据的地方用（插件子进程）。不要写进日志、不要进命令行。
     */
    public static synchronized String coreToken() {
        return service == null ? "" : service.token();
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
