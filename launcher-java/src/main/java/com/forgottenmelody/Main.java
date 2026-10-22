package com.forgottenmelody;

import com.forgottenmelody.ui.MainFrame;
import com.forgottenmelody.ui.Skin;

import javax.swing.SwingUtilities;
import javax.swing.UIManager;

/**
 * 程序入口：显式设置 Windows Classic 外观后，在 EDT 上创建主窗口。
 */
public final class Main {

    private Main() {
    }

    public static void main(String[] args) {
        installLookAndFeel();
        Skin.installDefaults();
        SwingUtilities.invokeLater(new Runnable() {
            @Override
            public void run() {
                MainFrame frame = new MainFrame();
                frame.setVisible(true);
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
