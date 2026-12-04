/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.ui;

import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.download.HttpUtil;
import com.forgottenmelody.mc.DownloadSources;
import com.forgottenmelody.mc.MinecraftLauncher;
import com.forgottenmelody.mc.VersionIntegrity;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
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
import java.awt.GridLayout;
import java.awt.Window;
import java.io.File;

/**
 * 已安装版本的校验与修复。
 *
 * <p>打开后先做一次快速校验（只比较文件大小），列出缺失/损坏的文件；
 * 点击「修复」会删除损坏文件并通过正常下载链路重新获取，随后自动复检。
 */
public final class VerifyDialog extends JDialog {

    private final ConfigStore config;
    private final File gameDir;
    private final String versionId;

    private final JTextArea output = Skin.textArea("", false);
    private final JLabel statusLabel = Theme.label("准备校验…", 11.5f, Skin.MUTED);
    private final JProgressBar progress = new JProgressBar();
    private final JCheckBox deepBox = new JCheckBox("深度校验（逐个计算 SHA-1，较慢）");
    private final JButton checkButton = Skin.button("重新校验", false);
    private final JButton repairButton = Skin.button("修复", true);

    private volatile boolean busy;
    private volatile boolean changed;
    private volatile VersionIntegrity.Report lastReport;

    public VerifyDialog(Window owner, ConfigStore config, File gameDir, String versionId) {
        super(owner, "校验与修复", Dialog.ModalityType.APPLICATION_MODAL);
        this.config = config;
        this.gameDir = gameDir;
        this.versionId = versionId;

        JPanel root = new JPanel(new BorderLayout(0, 10));
        root.setBackground(Skin.CARD);
        root.setBorder(BorderFactory.createEmptyBorder(16, 18, 14, 18));

        JPanel head = new JPanel(new BorderLayout(8, 4));
        head.setOpaque(false);
        head.add(Skin.strong(versionId, 15f), BorderLayout.NORTH);
        head.add(Skin.muted("检查版本 JSON、客户端 jar、运行库、资源索引与资源对象是否完整。"
                + "发现损坏时会删除并用当前下载源重新下载。", 10.5f), BorderLayout.CENTER);
        root.add(head, BorderLayout.NORTH);

        output.setRows(11);
        JScrollPane scroll = Skin.scroll(output);
        scroll.setPreferredSize(new Dimension(560, 210));
        scroll.setBorder(BorderFactory.createLineBorder(Skin.LINE));
        root.add(scroll, BorderLayout.CENTER);

        JPanel south = new JPanel(new BorderLayout(0, 8));
        south.setOpaque(false);

        JPanel bar = new JPanel(new BorderLayout(0, 4));
        bar.setOpaque(false);
        bar.add(statusLabel, BorderLayout.NORTH);
        progress.setMaximum(100);
        progress.setValue(0);
        progress.setPreferredSize(new Dimension(10, 6));
        progress.setBorderPainted(false);
        progress.setForeground(Theme.ACCENT);
        progress.setBackground(new Color(0xE4, 0xDF, 0xD6));
        bar.add(progress, BorderLayout.CENTER);
        south.add(bar, BorderLayout.NORTH);

        JPanel actions = new JPanel(new BorderLayout(8, 0));
        actions.setOpaque(false);
        deepBox.setOpaque(false);
        deepBox.setFont(Theme.font(java.awt.Font.PLAIN, 11f));
        deepBox.setForeground(Skin.MUTED);
        actions.add(deepBox, BorderLayout.WEST);

        JPanel buttons = new JPanel(new GridLayout(1, 3, 8, 0));
        buttons.setOpaque(false);
        repairButton.setEnabled(false);
        JButton close = Skin.button("关闭", false);
        close.addActionListener(e -> dispose());
        checkButton.addActionListener(e -> startCheck());
        repairButton.addActionListener(e -> startRepair());
        buttons.add(checkButton);
        buttons.add(repairButton);
        buttons.add(close);
        actions.add(buttons, BorderLayout.EAST);
        south.add(actions, BorderLayout.SOUTH);
        root.add(south, BorderLayout.SOUTH);

        setContentPane(root);
        GlassDialog.wrap(this);
        pack();
        UiScale.fitToScreen(this, 620, 420);

        SwingUtilities.invokeLater(this::startCheck);
    }

    /** 是否修复/改动了文件（供调用方刷新版本列表）。 */
    public boolean isChanged() {
        return changed;
    }

    // ---------------------------------------------------------------- 校验

    private void startCheck() {
        if (busy) {
            return;
        }
        final boolean deep = deepBox.isSelected();
        setBusy(true, "正在校验 " + versionId + " …");
        output.setText("");
        append("开始" + (deep ? "深度" : "快速") + "校验：" + versionId + "\n");
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    VersionIntegrity.Report report = VersionIntegrity.check(gameDir, versionId, deep,
                            new VersionIntegrity.Listener() {
                                @Override
                                public void onLog(String line) {
                                    append(line);
                                }

                                @Override
                                public void onProgress(final int done, final int total) {
                                    setProgress(done, total);
                                }

                                @Override
                                public boolean isCancelled() {
                                    return false;
                                }
                            });
                    lastReport = report;
                    final String text = report.text();
                    append("\n" + text);
                    final int fixable = report.repairable.size();
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            repairButton.setEnabled(fixable > 0);
                            setBusy(false, report.summary());
                            output.setCaretPosition(0);
                        }
                    });
                } catch (final Exception ex) {
                    append("\n校验失败：" + ex.getMessage());
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            setBusy(false, "校验失败：" + brief(ex.getMessage()));
                        }
                    });
                }
            }
        }, "integrity-check").start();
    }

    // ---------------------------------------------------------------- 修复

    private void startRepair() {
        if (busy) {
            return;
        }
        final VersionIntegrity.Report report = lastReport;
        if (report == null || report.repairable.isEmpty()) {
            statusLabel.setText("没有可自动修复的问题");
            return;
        }
        final MinecraftLauncher.Config cfg = new MinecraftLauncher.Config();
        cfg.gameDir = gameDir;
        cfg.versionId = versionId;
        cfg.versionType = config.getVersionType();
        cfg.memoryMB = config.getMemoryMb();
        cfg.segments = config.getSegmentCount();
        cfg.javaPath = config.getJavaPath();
        cfg.source = config.source();
        cfg.reuseDirs = config.getReuseDirs();
        cfg.strictVerify = config.getStrictVerify();

        setBusy(true, "正在修复 " + versionId + " …");
        append("\n开始修复：删除损坏文件并重新下载…\n");
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    int removed = VersionIntegrity.deleteBroken(report, new VersionIntegrity.Listener() {
                        @Override
                        public void onLog(String line) {
                            append(line);
                        }

                        @Override
                        public void onProgress(int done, int total) {
                        }

                        @Override
                        public boolean isCancelled() {
                            return false;
                        }
                    });
                    append("已删除 " + removed + " 个损坏文件\n");
                    MinecraftLauncher.prepare(cfg, new MinecraftLauncher.Listener() {
                        @Override
                        public void onLog(String line) {
                            append(line);
                        }

                        @Override
                        public void onStatus(String status) {
                            statusLabel.setText(status);
                        }

                        @Override
                        public void onProgress(long done, long total) {
                            setProgress(done, total);
                        }
                    }, NEVER_CANCEL);
                    changed = true;
                    append("\n修复完成，重新校验…\n");
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            setBusy(false, "修复完成");
                            startCheck();
                        }
                    });
                } catch (final Exception ex) {
                    append("\n修复失败：" + ex.getMessage());
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            setBusy(false, "修复失败：" + brief(ex.getMessage()));
                            new MessageDialog(VerifyDialog.this, "修复失败",
                                    ex.getMessage(), true).setVisible(true);
                        }
                    });
                }
            }
        }, "integrity-repair").start();
    }

    private static final HttpUtil.CancelCheck NEVER_CANCEL = new HttpUtil.CancelCheck() {
        @Override
        public boolean isCancelled() {
            return false;
        }
    };

    // ---------------------------------------------------------------- 状态

    private void setBusy(final boolean value, final String text) {
        busy = value;
        SwingUtilities.invokeLater(new Runnable() {
            @Override
            public void run() {
                checkButton.setEnabled(!value);
                repairButton.setEnabled(!value && lastReport != null
                        && !lastReport.repairable.isEmpty());
                deepBox.setEnabled(!value);
                statusLabel.setText(text);
                if (value) {
                    progress.setValue(0);
                } else {
                    progress.setValue(100);
                }
            }
        });
    }

    private void setProgress(final long done, final long total) {
        if (total <= 0) {
            return;
        }
        final int pct = (int) Math.max(0, Math.min(100, done * 100 / total));
        SwingUtilities.invokeLater(new Runnable() {
            @Override
            public void run() {
                progress.setValue(pct);
            }
        });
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

    private static String brief(String msg) {
        if (msg == null) {
            return "";
        }
        String s = msg.replace('\n', ' ').trim();
        return s.length() > 120 ? s.substring(0, 120) + "…" : s;
    }
}
