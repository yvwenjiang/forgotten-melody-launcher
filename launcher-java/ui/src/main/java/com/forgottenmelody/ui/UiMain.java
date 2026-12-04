/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.ui;

import com.forgottenmelody.config.ConfigStore;

import javax.swing.SwingUtilities;
import javax.swing.UIManager;

/**
 * 界面层程序入口：安装界面线程委托、显式设置 Windows Classic 外观，然后在 EDT 上建主窗口。
 *
 * <p>这个类是<b>界面 JAR</b> 的入口。业务流程（{@code com.forgottenmelody.core} 等）
 * 完全不知道 Swing 的存在：它们只通过 {@link com.forgottenmelody.util.UiThread}
 * 请求「切到界面线程」，具体实现由本类在启动时注入。
 */
public final class UiMain {

    private UiMain() {
    }

    /**
     * 后台预热：翻译通道握手 + 版本列表，让第一次打开模组中心不用等。
     */
    private static void warmup(final ConfigStore config) {
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    com.forgottenmelody.mc.Modrinth.gameVersions();
                } catch (Exception ignored) {
                    // 预热失败不影响启动
                }
            }
        }, "warmup");
        thread.setDaemon(true);
        thread.start();
    }

    /**
     * 网页界面内嵌入口：{@code java -jar launcher-ui.jar --web}。
     *
     * <p>这是「官方界面」的一部分，不再是必须额外下载的模块 JAR——网页类与
     * app.js/style.css 都打进 launcher-ui.jar（以及单文件 EXE）。仍然保留
     * {@code --ui-module voxel-web.jar} 的旧路径：已经拿到模块包的玩家不受影响。
     */
    private static boolean runEmbeddedWeb(String[] args) {
        int at = -1;
        for (int i = 0; i < args.length; i++) {
            if ("--web".equals(args[i])) {
                at = i;
                break;
            }
        }
        if (at < 0) {
            return false;
        }
        // 去掉 --web 本身，其余参数（--port / --no-open）原样交给网页界面。
        String[] rest = new String[args.length - 1];
        int n = 0;
        for (int i = 0; i < args.length; i++) {
            if (i != at) {
                rest[n++] = args[i];
            }
        }
        try {
            Class<?> web = Class.forName("com.forgottenmelody.ui.voxel.VoxelMain");
            web.getMethod("main", String[].class).invoke(null, (Object) rest);
        } catch (Throwable t) {
            System.err.println("内置网页界面不可用（这个 JAR 里没打包 web 资源）：" + t);
            System.err.println("  替代方式：java -jar launcher-core.jar --ui-module voxel-web.jar");
            System.exit(2);
        }
        return true;
    }

    /** {@code --ui retro|modern} 的本次运行覆盖值；null 表示听配置文件的。 */
    static String uiModeOverride;   // 包内可见：给 tools/UiModeTest 验参数解析

    /**
     * 解析 {@code --ui <modern|retro>}：只在这一次运行里生效，不动
     * {@code mclauncher.cfg} 里的 {@code ui_mode}——玩家拿它临时看一眼经典界面
     * 时，不应该把下次启动也永久改掉。
     */
    static void readUiMode(String[] args) {
        for (int i = 0; i < args.length - 1; i++) {
            if ("--ui".equals(args[i])) {
                String mode = args[i + 1] == null ? "" : args[i + 1].trim().toLowerCase(java.util.Locale.ROOT);
                if ("retro".equals(mode) || "modern".equals(mode)) {
                    uiModeOverride = mode;
                } else {
                    System.err.println("--ui 只认 modern / retro，忽略：" + args[i + 1]);
                }
                return;
            }
        }
    }

    public static void main(String[] args) {
        if (runEmbeddedWeb(args)) {
            return;
        }
        readUiMode(args);
        // 必须最先执行：Linux 上 Swing 不会自动跟随桌面缩放（HiDPI 屏幕下界面会只有一半大）。
        // 业务层只认 UiThread 抽象；这里注入它的 Swing 实现
        com.forgottenmelody.util.UiThread.setDelegate(new SwingUiThread());
        final ConfigStore config = new ConfigStore();
        UiScale.apply(config);
        // 实验开关：多进程下载（设置里手动开启，默认关闭）
        com.forgottenmelody.mc.BulkDownload.setMultiProcess(config.getMultiProcess());
        com.forgottenmelody.mc.FileOps.setHardlink(config.getHardlinkReuse());
        com.forgottenmelody.mc.MinecraftLauncher.setAutoReplaceSource(config.getAutoReplaceSource());
        com.forgottenmelody.mc.ModLoaders.setAutoReplaceSource(config.getAutoReplaceSource());
        com.forgottenmelody.mc.CurseForge.setApiBase(config.getCurseForgeBase());
        installLookAndFeel();
        Skin.installDefaults();
        // 附加模块（白皮书第 6 章）：本地服务 / Python 插件，两个开关默认都关闭
        com.forgottenmelody.core.Bootstrap.start(config);
        warmup(config);
        SwingUtilities.invokeLater(new Runnable() {
            @Override
            public void run() {
                String mode = uiModeOverride != null ? uiModeOverride : config.getUiMode();
                if ("retro".equals(mode)) {
                    // 上次选择了「留在 2014」：直接打开经典界面，现代主界面只作为控制器。
                    MainFrame modern = new MainFrame();
                    RetroFrame retro = new RetroFrame(modern);
                    retro.setVisible(true);
                } else {
                    MainFrame frame = new MainFrame();
                    frame.setVisible(true);
                }
            }
        });
    }

    /**
     * {@link com.forgottenmelody.util.UiThread.Delegate} 的 Swing 实现。
     *
     * <p>只有界面 JAR 里有这个类，core JAR 里没有——这就是两个 JAR 的分界线。
     */
    static final class SwingUiThread implements com.forgottenmelody.util.UiThread.Delegate {
        @Override
        public void run(Runnable task) {
            if (SwingUtilities.isEventDispatchThread()) {
                task.run();
            } else {
                SwingUtilities.invokeLater(task);
            }
        }

        @Override
        public boolean isUiThread() {
            return SwingUtilities.isEventDispatchThread();
        }
    }

    private static void installLookAndFeel() {
        // 白皮书要求显式使用 Windows Classic 外观，保证跨 JRE 版本一致；
        // 非 Windows 平台或类不存在时逐级回退。
        String[] candidates = {
                "com.sun.java.swing.plaf.windows.WindowsClassicLookAndFeel",
                "com.sun.java.swing.plaf.windows.WindowsLookAndFeel"
        };
        for (String className : candidates) {
            try {
                UIManager.setLookAndFeel(className);
                return;
            } catch (Exception ignored) {
                // 继续尝试下一个。
            }
        }
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception ignored) {
            // 最终回退到默认外观。
        }
    }
}
