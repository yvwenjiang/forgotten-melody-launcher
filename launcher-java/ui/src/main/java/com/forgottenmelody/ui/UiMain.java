/*
 * 忘却的旋律启动器重制版 — Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
 * 全文见项目根目录 LICENSE；第三方组件与原版素材的版权说明见 NOTICE。
 *
 * 本程序不含任何担保，甚至不含适销性或特定用途适用性的默示担保。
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

    public static void main(String[] args) {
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
                if ("retro".equals(config.getUiMode())) {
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
