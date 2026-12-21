/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.ui;

import com.forgottenmelody.mc.DiagnosticArchive;
import com.forgottenmelody.mc.LogAnalyzer;

import javax.swing.BorderFactory;
import javax.swing.JDialog;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Window;
import java.io.File;

/** 运行日志窗：只读等宽文本，支持自动滚动。 */
public final class LogDialog extends JDialog {

    private final File gameDir;
    private final File instanceDir;
    private final String versionId;

    public LogDialog(Window owner, String content) {
        this(owner, content, null, null, null);
    }

    public LogDialog(Window owner, String content, File gameDir, File instanceDir, String versionId) {
        super(owner, "运行日志", Dialog.ModalityType.MODELESS);
        this.gameDir = gameDir;
        this.instanceDir = instanceDir;
        this.versionId = versionId;
        JPanel root = new JPanel(new BorderLayout(0, 10));
        root.setBackground(Skin.CARD);
        root.setBorder(BorderFactory.createEmptyBorder(14, 16, 12, 16));

        final JTextArea area = new JTextArea(content == null ? "" : content);
        area.setEditable(false);
        area.setFont(Theme.mono(12f));
        area.setForeground(new java.awt.Color(0xD8, 0xD2, 0xC8));
        area.setBackground(new java.awt.Color(0x1F, 0x1C, 0x1A));
        area.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));
        JScrollPane scroll = new JScrollPane(area);
        scroll.setPreferredSize(new Dimension(620, 340));
        scroll.setBorder(BorderFactory.createLineBorder(Skin.LINE));
        root.add(scroll, BorderLayout.CENTER);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        javax.swing.JButton analyze = Skin.button("分析报错", true);
        analyze.setToolTipText("识别常见崩溃/启动失败原因并给出处理建议");
        analyze.addActionListener(e -> showAnalysis(area.getText()));
        javax.swing.JButton export = Skin.button("导出诊断包", false);
        export.setToolTipText("导出已脱敏的日志、退出信息与环境摘要 ZIP");
        export.addActionListener(e -> {
            export.setEnabled(false);
            export.setText("正在导出…");
            Thread worker = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        final DiagnosticArchive.Result result = DiagnosticArchive.export(
                                gameDir, instanceDir, versionId, Integer.MIN_VALUE);
                        SwingUtilities.invokeLater(new Runnable() {
                            @Override
                            public void run() {
                                export.setEnabled(true);
                                export.setText("导出诊断包");
                                new MessageDialog(LogDialog.this, "诊断包已导出",
                                        "已导出：\n" + result.file.getAbsolutePath()
                                                + "\n\n文件数：" + result.files
                                                + "\n大小：" + result.bytes + " 字节\n\n"
                                                + "已自动脱敏令牌、密码与用户主目录；"
                                                + "可直接发给排障者。", false).setVisible(true);
                                com.forgottenmelody.util.Platform.openPath(result.file.getParentFile());
                            }
                        });
                    } catch (final Exception ex) {
                        SwingUtilities.invokeLater(new Runnable() {
                            @Override
                            public void run() {
                                export.setEnabled(true);
                                export.setText("导出诊断包");
                                new MessageDialog(LogDialog.this, "导出失败",
                                        ex.getMessage() == null ? ex.toString() : ex.getMessage(),
                                        false).setVisible(true);
                            }
                        });
                    }
                }
            }, "diagnostic-export");
            worker.setDaemon(true);
            worker.start();
        });
        javax.swing.JButton close = Skin.button("关闭", false);
        close.addActionListener(e -> dispose());
        buttons.add(export);
        buttons.add(analyze);
        buttons.add(close);
        root.add(buttons, BorderLayout.SOUTH);

        setContentPane(root);
        GlassDialog.wrap(this);
        pack();
        UiScale.fitToScreen(this, 560, 360);
        SwingUtilities.invokeLater(() -> area.setCaretPosition(area.getDocument().getLength()));
    }

    /** 分析日志并在新窗口展示结论（单参数版本：从当前窗口弹出结果）。 */
    static void showAnalysis(String log) {
        showAnalysis((Window) null, log);
    }

    /** 分析日志并在新窗口展示结论。 */
    static void showAnalysis(Window owner, String log) {
        java.util.List<LogAnalyzer.Finding> findings = LogAnalyzer.analyze(log);
        String text = LogAnalyzer.report(findings, LogAnalyzer.rootCauseLine(log));
        if (!findings.isEmpty()) {
            // 启动器只做规则分析；更进一步的判断（本地/云端模型）由插件自己做，
            // 插件通过 diagnose.read 能力能拿到同一份规则结论与瘦身日志。
            text = text + "\n\n（可选）安装「本地 AI 报错分析」插件后，"
                    + "可在插件面板里把这份结论交给本地模型继续分析。";
        }
        new MessageDialog(owner, "报错分析", text, false).setVisible(true);
    }
}
