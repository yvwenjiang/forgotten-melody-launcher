/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.ui;

import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.core.Bootstrap;
import com.forgottenmelody.download.HttpUtil;
import com.forgottenmelody.plugin.PythonRuntime;

import javax.swing.JLabel;
import javax.swing.JButton;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Window;

/**
 * 「安装 Python」这一套动作的公共实现。
 *
 * <p>插件管理页和设置页各有一个入口，逻辑完全一样：确认 → 后台下载 →
 * 回填路径 → 拉起插件。放在这里避免两处各写一份（也避免只改了一处）。
 */
final class PythonInstaller {

    private PythonInstaller() {
    }

    /** MessageDialog 只收 Window，这里从任意组件反查所属窗口。 */
    private static Window windowOf(Component parent) {
        if (parent instanceof Window) {
            return (Window) parent;
        }
        return parent == null ? null : javax.swing.SwingUtilities.getWindowAncestor(parent);
    }

    /**
     * 询问并开始安装。
     *
     * @param parent  对话框（用于确认框与错误提示）
     * @param config  配置（成功后写 {@code plugin_system_python} 并保存）
     * @param label   状态标签（显示进度）
     * @param button  触发按钮（安装期间禁用）
     * @param after   安装结束后在 EDT 上的回调，可为 null
     */
    static void install(Component parent, final ConfigStore config,
                        final JLabel label, final JButton button, final Runnable after) {
        if (!PythonRuntime.canAutoInstall()) {
            new MessageDialog(windowOf(parent), "安装 Python",
                    "当前系统请用包管理器安装：\n\n" + PythonRuntime.installHint(), false)
                    .setVisible(true);
            return;
        }
        int choice = JOptionPane.showConfirmDialog(parent,
                "将下载便携版 Python（约 36 MB）到：\n"
                        + PythonRuntime.installRoot().getAbsolutePath()
                        + "\n\n不写注册表、不改 PATH，只在插件运行时使用。继续？",
                "安装 Python", JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.QUESTION_MESSAGE);
        if (choice != JOptionPane.OK_OPTION) {
            return;
        }
        if (button != null) {
            button.setEnabled(false);
            button.setText("正在下载…");
        }
        if (label != null) {
            label.setForeground(Skin.MUTED);
            label.setText("准备下载…");
        }
        Thread worker = new Thread(new Runnable() {
            @Override
            public void run() {
                final PythonRuntime.Result result = PythonRuntime.install(
                        new HttpUtil.ProgressCallback() {
                            @Override
                            public void onProgress(long downloaded, long total) {
                                final String text = total > 0
                                        ? "下载中 " + (downloaded * 100 / total) + "%（"
                                                + downloaded / 1024 / 1024 + " / "
                                                + total / 1024 / 1024 + " MB）"
                                        : "下载中 " + downloaded / 1024 + " KB";
                                SwingUtilities.invokeLater(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (label != null) {
                                            label.setForeground(Skin.MUTED);
                                            label.setText(text);
                                        }
                                    }
                                });
                            }
                        });
                SwingUtilities.invokeLater(new Runnable() {
                    @Override
                    public void run() {
                        if (button != null && button.isShowing()) {
                            button.setEnabled(true);
                        }
                        if (!result.ok) {
                            if (label != null) {
                                label.setForeground(Theme.STATUS_ERROR);
                                label.setText("安装失败");
                            }
                            new MessageDialog(windowOf(parent), "安装 Python", result.message, true)
                                    .setVisible(true);
                            return;
                        }
                        config.setPythonPath(result.python);
                        config.save();
                        if (label != null) {
                            label.setForeground(Skin.MUTED);
                            label.setText("Python：" + result.message);
                        }
                        if (after != null) {
                            after.run();
                        }
                    }
                });
            }
        }, "python-install");
        worker.setDaemon(true);
        worker.start();
    }

    /** Python 状态一句话（两个对话框共用，保证口径一致）。 */
    static String statusText(String configured) {
        String python = PythonRuntime.resolve(configured);
        if (python.isEmpty()) {
            return "Python：未找到 —— 插件需要它才能运行";
        }
        String version = PythonRuntime.version(python);
        boolean bundled = python.startsWith(PythonRuntime.installRoot().getAbsolutePath());
        return "Python：" + (version.isEmpty() ? python : version)
                + (bundled ? "（启动器自带）" : "");
    }

    /** 是否已经有可用的 Python（决定状态文字颜色）。 */
    static boolean available(String configured) {
        return !PythonRuntime.resolve(configured).isEmpty();
    }
}
