package com.forgottenmelody;

import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.ui.MainFrame;
import com.forgottenmelody.ui.RetroFrame;
import com.forgottenmelody.ui.Skin;
import com.forgottenmelody.ui.UiScale;

import javax.swing.SwingUtilities;
import javax.swing.UIManager;

/**
 * 程序入口：显式设置 Windows Classic 外观后，在 EDT 上创建主窗口。
 */
public final class Main {

    private Main() {
    }

    /**
     * 后台预热：翻译通道握手 + 版本列表，让第一次打开模组中心不用等。
     */
    private static void warmup(final ConfigStore config) {
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                if (config.getAutoTranslate()) {
                    try {
                        com.forgottenmelody.mc.Translator.toChinese("warmup");
                    } catch (Exception ignored) {
                        // 预热失败不影响启动
                    }
                }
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
