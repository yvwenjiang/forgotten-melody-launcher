package com.forgottenmelody.ui;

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

/** 运行日志窗：只读等宽文本，支持自动滚动。 */
public final class LogDialog extends JDialog {

    public LogDialog(Window owner, String content) {
        super(owner, "运行日志", Dialog.ModalityType.MODELESS);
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
        javax.swing.JButton close = Skin.button("关闭", false);
        close.addActionListener(e -> dispose());
        buttons.add(analyze);
        buttons.add(close);
        root.add(buttons, BorderLayout.SOUTH);

        setContentPane(root);
        GlassDialog.wrap(this);
        pack();
        UiScale.fitToScreen(this, 520, 360);
        SwingUtilities.invokeLater(() -> area.setCaretPosition(area.getDocument().getLength()));
    }

    /**
     * 分析日志并在新窗口展示结论。
     *
     * <p>先给规则结论（立刻可用、离线、可解释）；如果配置了本地 AI，
     * 再在后台补一段「本地 AI 分析」——AI 不可用就当没这回事，绝不影响规则结论。
     */
    static void showAnalysis(Window owner, String log) {
        java.util.List<LogAnalyzer.Finding> findings = LogAnalyzer.analyze(log);
        String text = LogAnalyzer.report(findings, LogAnalyzer.rootCauseLine(log));
        final MessageDialog dialog = new MessageDialog(owner, "报错分析", text, false);
        if (LogAnalyzer.aiAvailable()) {
            dialog.setMessage(text + "\n\n正在请求本地 AI 分析…");
            final String rawLog = log;
            final java.util.List<LogAnalyzer.Finding> found = findings;
            Thread worker = new Thread(new Runnable() {
                @Override
                public void run() {
                    final LogAnalyzer.Context context = LogAnalyzer.aiContext(
                            rawLog, found, "", "", "");
                    final LogAnalyzer.AiAnswer answer = LogAnalyzer.analyzeWithAi(context);
                    final String merged = answer == null ? text
                            : text + "\n\n" + LogAnalyzer.formatAi(answer);
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            dialog.setMessage(merged);
                        }
                    });
                }
            }, "ai-analyze");
            worker.setDaemon(true);
            worker.start();
        }
        dialog.setVisible(true);
    }

    private void showAnalysis(String log) {
        showAnalysis(this, log);
    }
}
