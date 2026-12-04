/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.ui;

import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.mc.Isolation;
import com.forgottenmelody.mc.ModLogTriage;

import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Window;
import java.io.File;
import java.util.List;

/**
 * 实验功能：**日志辅助的模组归类**。
 *
 * <p>对元数据缺失、看不出是谁的 jar，去实例的 `logs/latest.log`、`logs/debug.log`
 * 和崩溃报告里找线索（mixin 配置、`[modid/]` 标记、点名段落），给出归类建议。
 * 「开始归类」只把未识别 / 崩溃嫌疑的文件挪进 `mods/_未识别`、`mods/_崩溃嫌疑`，
 * 不删除，随时可以拖回来。
 */
public final class ModTriageDialog extends JDialog {

    private final ConfigStore config;
    private final File gameDir;
    private final String versionId;

    private final DefaultListModel<ModLogTriage.Entry> model =
            new DefaultListModel<ModLogTriage.Entry>();
    private final JList<ModLogTriage.Entry> list = new JList<ModLogTriage.Entry>(model);
    private final JLabel status = Theme.label("正在读取日志…", 11f, Skin.MUTED);
    private final JButton organizeButton = Skin.button("开始归类", true);
    private final JButton reloadButton = Skin.button("重新分析", false);
    private List<ModLogTriage.Entry> entries;

    public ModTriageDialog(Window owner, ConfigStore config, File gameDir, String versionId) {
        super(owner, "智能归类模组（实验）", Dialog.ModalityType.APPLICATION_MODAL);
        this.config = config;
        this.gameDir = gameDir;
        this.versionId = versionId;

        JPanel root = new JPanel(new BorderLayout(0, 8));
        root.setBackground(Skin.CARD);
        root.setBorder(BorderFactory.createEmptyBorder(14, 16, 12, 16));

        JPanel head = new JPanel(new BorderLayout(0, 2));
        head.setOpaque(false);
        head.add(Skin.strong("智能归类模组（实验）", 16f), BorderLayout.NORTH);
        head.add(Theme.label("读不出来的模组会去实例日志 / 崩溃报告里找 modid；"
                + "归类只移动文件，不删除", 10.5f, Skin.MUTED), BorderLayout.SOUTH);
        root.add(head, BorderLayout.NORTH);

        Skin.styleList(list);
        list.setFixedCellHeight(30);
        list.setCellRenderer(new Renderer());
        JScrollPane scroll = new JScrollPane(list);
        scroll.setBorder(BorderFactory.createLineBorder(Skin.LINE));
        scroll.setPreferredSize(new Dimension(720, 320));
        root.add(scroll, BorderLayout.CENTER);

        JPanel south = new JPanel(new BorderLayout(8, 6));
        south.setOpaque(false);
        south.add(status, BorderLayout.NORTH);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        JButton open = Skin.button("打开 mods 文件夹", false);
        open.addActionListener(e -> openModsDir());
        buttons.add(open);
        buttons.add(reloadButton);
        buttons.add(organizeButton);
        JButton close = Skin.button("关闭", false);
        close.addActionListener(e -> dispose());
        buttons.add(close);
        south.add(buttons, BorderLayout.SOUTH);
        root.add(south, BorderLayout.SOUTH);

        setContentPane(root);
        GlassDialog.wrap(this);
        pack();
        UiScale.fitToScreen(this, 780, 520);
        setLocationRelativeTo(owner);

        reloadButton.addActionListener(e -> analyze());
        organizeButton.addActionListener(e -> organize());
        analyze();
    }

    private File instanceDir() {
        return Isolation.resolve(gameDir, versionId, config.getInstanceDir(versionId),
                config.getIsolation());
    }

    private void analyze() {
        model.clear();
        status.setText("正在读取日志…");
        reloadButton.setEnabled(false);
        organizeButton.setEnabled(false);
        final File instance = instanceDir();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<ModLogTriage.Entry> result = ModLogTriage.analyze(instance, gameDir, null);
                SwingUtilities.invokeLater(new Runnable() {
                    @Override
                    public void run() {
                        entries = result;
                        for (ModLogTriage.Entry entry : result) {
                            model.addElement(entry);
                        }
                        reloadButton.setEnabled(true);
                        boolean enabledSwitch = config.getModTriage();
                        int movable = 0;
                        for (ModLogTriage.Entry entry : result) {
                            if (entry.category == ModLogTriage.UNKNOWN
                                    || entry.category == ModLogTriage.SUSPECT) {
                                movable++;
                            }
                        }
                        organizeButton.setEnabled(enabledSwitch && movable > 0);
                        String hint = enabledSwitch ? "" : "　（在设置 → 实验室里打开「日志辅助归类」才能移动文件）";
                        status.setText(ModLogTriage.summary(result) + hint);
                    }
                });
            }
        }, "mod-triage").start();
    }

    private void organize() {
        if (entries == null) {
            return;
        }
        if (!ConfirmDialog.ask(this, "开始归类",
                "将把「未识别 / 崩溃嫌疑」的模组移动到 mods/" + ModLogTriage.UNKNOWN_DIR
                        + "、mods/" + ModLogTriage.SUSPECT_DIR + " 子目录。\n"
                        + "文件不会被删除，拖回 mods/ 即可恢复。继续吗？", "开始归类")) {
            return;
        }
        organizeButton.setEnabled(false);
        final File modsDir = new File(instanceDir(), "mods");
        new Thread(new Runnable() {
            @Override
            public void run() {
                final int moved = ModLogTriage.organize(entries, modsDir, new ModLogTriage.Listener() {
                    @Override
                    public void log(final String message) {
                        SwingUtilities.invokeLater(new Runnable() {
                            @Override
                            public void run() {
                                status.setText(message);
                            }
                        });
                    }
                });
                SwingUtilities.invokeLater(new Runnable() {
                    @Override
                    public void run() {
                        status.setText("归类完成：移动 " + moved + " 个文件（可随时拖回 mods/）");
                        organizeButton.setEnabled(false);
                        reloadButton.setEnabled(true);
                    }
                });
            }
        }, "mod-triage-move").start();
    }

    private void openModsDir() {
        File dir = new File(instanceDir(), "mods");
        if (!dir.isDirectory() && !dir.mkdirs()) {
            new MessageDialog(this, "打开失败", "目录不存在：" + dir.getAbsolutePath(), true)
                    .setVisible(true);
            return;
        }
        try {
            java.awt.Desktop.getDesktop().open(dir);
        } catch (Throwable t) {
            new MessageDialog(this, "打开失败", dir.getAbsolutePath() + "\n" + t, true).setVisible(true);
        }
    }

    private final class Renderer extends JPanel
            implements javax.swing.ListCellRenderer<ModLogTriage.Entry> {
        private final JLabel text = new JLabel();

        Renderer() {
            super(new BorderLayout());
            setBorder(BorderFactory.createEmptyBorder(2, 8, 2, 8));
            text.setFont(Theme.font(Font.PLAIN, 10.5f));
            add(text, BorderLayout.CENTER);
        }

        @Override
        public java.awt.Component getListCellRendererComponent(
                JList<? extends ModLogTriage.Entry> source, ModLogTriage.Entry value, int index,
                boolean selected, boolean focus) {
            setBackground(selected ? new java.awt.Color(0xEF, 0xE2, 0xD8) : Skin.CARD);
            if (value == null) {
                text.setText("");
                return this;
            }
            text.setText(value.toString());
            switch (value.category) {
                case ModLogTriage.KNOWN:
                    text.setForeground(Skin.MUTED);
                    break;
                case ModLogTriage.FROM_LOG:
                    text.setForeground(new java.awt.Color(0x2F, 0x6F, 0x5F));
                    break;
                case ModLogTriage.SUSPECT:
                    text.setForeground(new java.awt.Color(0xB4, 0x45, 0x36));
                    break;
                default:
                    text.setForeground(Skin.TEXT);
                    break;
            }
            return this;
        }
    }
}
