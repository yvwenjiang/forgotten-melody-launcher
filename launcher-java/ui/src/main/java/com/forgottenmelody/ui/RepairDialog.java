/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.ui;

import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.mc.AutoRepair;
import com.forgottenmelody.mc.LogAnalyzer;
import com.forgottenmelody.mc.MinecraftLauncher;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Window;
import java.io.File;
import java.util.List;

/**
 * 启动失败提示：展示错误分析结论，并提供「一键自动修复」与「重试启动」。
 *
 * <p>修复内容见 {@link AutoRepair}：校验并删除损坏文件、重新下载、补全模组依赖、
 * 必要时切换/下载 Java，最后复检。
 */
public final class RepairDialog extends JDialog {

    private final ConfigStore config;
    private final File gameDir;
    private final String versionId;
    private final Runnable retry;

    private final JTextArea output = Skin.textArea("", false);
    private final JLabel statusLabel = Theme.label(" ", 11.5f, Skin.MUTED);
    private final JProgressBar progress = new JProgressBar();
    private final JButton repairButton = Skin.button("一键自动修复", true);
    private final JButton retryButton = Skin.button("重试启动", false);

    private volatile boolean busy;

    public RepairDialog(Window owner, ConfigStore config, File gameDir, String versionId,
                        String title, String message, List<LogAnalyzer.Finding> findings,
                        Runnable retry) {
        super(owner, title, Dialog.ModalityType.APPLICATION_MODAL);
        this.config = config;
        this.gameDir = gameDir;
        this.versionId = versionId;
        this.retry = retry;

        JPanel root = new JPanel(new BorderLayout(0, 10));
        root.setBackground(Skin.CARD);
        root.setBorder(BorderFactory.createEmptyBorder(16, 18, 14, 18));

        JLabel head = Skin.strong(title, 15f);
        root.add(head, BorderLayout.NORTH);

        output.setRows(12);
        output.setEditable(false);
        output.setLineWrap(true);
        output.setWrapStyleWord(true);
        StringBuilder text = new StringBuilder();
        if (findings != null && !findings.isEmpty()) {
            for (LogAnalyzer.Finding finding : findings) {
                text.append(finding).append("\n\n");
            }
        }
        if (message != null && !message.trim().isEmpty()) {
            text.append(message.trim());
        } else {
            text.append("没有可用的错误详情。可以先尝试「一键自动修复」，它会校验文件、"
                    + "补齐缺失内容、补全模组依赖并检查 Java。");
        }
        output.setText(text.toString());
        output.setCaretPosition(0);
        JScrollPane scroll = Skin.scroll(output);
        scroll.setPreferredSize(new Dimension(560, 260));
        scroll.setBorder(BorderFactory.createLineBorder(Skin.LINE));
        root.add(scroll, BorderLayout.CENTER);

        JPanel south = new JPanel(new BorderLayout(0, 8));
        south.setOpaque(false);
        south.add(statusLabel, BorderLayout.NORTH);
        progress.setMaximum(100);
        progress.setValue(0);
        progress.setPreferredSize(new Dimension(10, 6));
        progress.setBorderPainted(false);
        progress.setForeground(Theme.ACCENT);
        progress.setBackground(new Color(0xE4, 0xDF, 0xD6));
        south.add(progress, BorderLayout.CENTER);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        retryButton.setEnabled(false);
        JButton close = Skin.button("关闭", false);
        close.addActionListener(e -> dispose());
        repairButton.addActionListener(e -> runRepair());
        retryButton.addActionListener(e -> {
            dispose();
            if (retry != null) {
                retry.run();
            }
        });
        buttons.add(repairButton);
        buttons.add(retryButton);
        buttons.add(close);
        south.add(buttons, BorderLayout.SOUTH);
        root.add(south, BorderLayout.SOUTH);

        setContentPane(root);
        GlassDialog.wrap(this);
        pack();
        UiScale.fitToScreen(this, 620, 420);
    }

    private void runRepair() {
        if (busy) {
            return;
        }
        busy = true;
        repairButton.setEnabled(false);
        retryButton.setEnabled(false);
        statusLabel.setText("正在自动修复…");
        progress.setValue(0);
        append("\n\n===== 开始自动修复 =====\n");
        new Thread(new Runnable() {
            @Override
            public void run() {
                final MinecraftLauncher.Config cfg = new MinecraftLauncher.Config();
                cfg.gameDir = gameDir;
                cfg.versionId = versionId;
                cfg.versionType = config.getVersionType();
                cfg.memoryMB = config.getMemoryMb();
                cfg.segments = config.getSegmentCount();
                cfg.javaPath = config.getJavaPath();
                cfg.source = com.forgottenmelody.mc.DownloadSources.byId(config.getDownloadSource());
                String instance = config.getInstanceDir(versionId);
                if (instance != null && !instance.trim().isEmpty()) {
                    cfg.instanceDir = new File(instance);
                }
                try {
                    final AutoRepair.Report report = AutoRepair.run(cfg, config, versionId,
                            new AutoRepair.Listener() {
                                @Override
                                public void onStatus(final String text) {
                                    SwingUtilities.invokeLater(new Runnable() {
                                        @Override
                                        public void run() {
                                            statusLabel.setText(text);
                                        }
                                    });
                                }

                                @Override
                                public void onProgress(final long done, final long total) {
                                    if (total <= 0) {
                                        return;
                                    }
                                    SwingUtilities.invokeLater(new Runnable() {
                                        @Override
                                        public void run() {
                                            progress.setValue((int) Math.max(0,
                                                    Math.min(100, done * 100 / total)));
                                        }
                                    });
                                }

                                @Override
                                public void onLog(String line) {
                                    append(line);
                                }
                            }, null);
                    append("\n" + report.text());
                    final boolean canRetry = report.compatibility != null
                            && !report.compatibility.hasError();
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            busy = false;
                            repairButton.setEnabled(true);
                            retryButton.setEnabled(canRetry && retry != null);
                            progress.setValue(100);
                            statusLabel.setText(canRetry
                                    ? "修复完成，可以重试启动"
                                    : report.summary());
                        }
                    });
                } catch (final Exception ex) {
                    append("\n自动修复失败：" + ex.getMessage());
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            busy = false;
                            repairButton.setEnabled(true);
                            statusLabel.setText("自动修复失败：" + ex.getMessage());
                        }
                    });
                }
            }
        }, "auto-repair").start();
    }

    private void append(final String line) {
        if (line == null) {
            return;
        }
        SwingUtilities.invokeLater(new Runnable() {
            @Override
            public void run() {
                String text = output.getText();
                StringBuilder sb = new StringBuilder(text == null ? "" : text);
                if (sb.length() > 60000) {
                    sb.setLength(0);
                }
                sb.append(line).append('\n');
                output.setText(sb.toString());
                output.setCaretPosition(output.getDocument().getLength());
            }
        });
    }

    /** 方便调用的静态入口。 */
    public static void show(Window owner, ConfigStore config, File gameDir, String versionId,
                            String title, String message, List<LogAnalyzer.Finding> findings,
                            Runnable retry) {
        new RepairDialog(owner, config, gameDir, versionId, title, message, findings, retry)
                .setVisible(true);
    }

}
