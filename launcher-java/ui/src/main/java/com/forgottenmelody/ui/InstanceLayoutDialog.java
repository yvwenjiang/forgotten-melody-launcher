/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.ui;

import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.mc.InstanceLayout;
import com.forgottenmelody.mc.Paths;

import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Window;
import java.io.File;

/**
 * 「实例文件夹整理 / 修复」：列出布局问题（根目录与实例各有一份 mods、
 * 实例里套了一层 .minecraft、关掉隔离后模组还在 versions/&lt;id&gt;……），
 * 每条都可以单独勾选修复，也可以一键整理。
 *
 * <p>修复 = 移动文件（跨分区自动复制 + 删除），**不覆盖已存在文件**。
 */
public final class InstanceLayoutDialog extends JDialog {

    private final ConfigStore config;
    private final File gameDir;
    private final String versionId;

    private final DefaultListModel<Row> model = new DefaultListModel<Row>();
    private final JList<Row> list = new JList<Row>(model);
    private final JLabel status = Theme.label("正在检查…", 11f, Skin.MUTED);
    private final JCheckBox selectAll = new JCheckBox("全选");
    private final JButton fixButton = Skin.button("修复所选", true);
    private final JButton organizeButton = Skin.button("一键整理", false);
    private final JButton renameButton = Skin.button("重命名实例…", false);
    private final JButton sortButton = Skin.button("按版本分流模组（实验）", false);

    /** 列表行：问题 + 勾选状态。 */
    private static final class Row {
        final InstanceLayout.Problem problem;
        final boolean selected;

        Row(InstanceLayout.Problem problem) {
            this.problem = problem;
            this.selected = problem.selected;
        }

        @Override
        public String toString() {
            return (selected ? "[x] " : "[ ] ") + problem.title;
        }
    }

    public InstanceLayoutDialog(Window owner, ConfigStore config, File gameDir, String versionId) {
        super(owner, "实例文件夹整理", Dialog.ModalityType.APPLICATION_MODAL);
        this.config = config;
        this.gameDir = gameDir;
        this.versionId = versionId;

        JPanel root = new JPanel(new BorderLayout(0, 8));
        root.setBackground(Skin.CARD);
        root.setBorder(BorderFactory.createEmptyBorder(14, 16, 12, 16));

        JPanel head = new JPanel(new BorderLayout(0, 2));
        head.setOpaque(false);
        head.add(Skin.strong("实例文件夹整理 / 修复", 16f), BorderLayout.NORTH);
        head.add(Theme.label("当前版本：" + (versionId == null || versionId.isEmpty() ? "（未选择）" : versionId)
                + "　隔离模式：" + com.forgottenmelody.mc.Isolation.label(config.getIsolation()),
                10.5f, Skin.MUTED), BorderLayout.SOUTH);
        root.add(head, BorderLayout.NORTH);

        Skin.styleList(list);
        list.setFixedCellHeight(40);
        list.setCellRenderer(new Renderer());
        JScrollPane scrollBox = new JScrollPane(list);
        scrollBox.setBorder(BorderFactory.createLineBorder(Skin.LINE));
        scrollBox.setPreferredSize(new Dimension(720, 300));
        root.add(scrollBox, BorderLayout.CENTER);

        JPanel south = new JPanel(new BorderLayout(8, 6));
        south.setOpaque(false);
        south.add(status, BorderLayout.NORTH);

        JPanel row = new JPanel(new BorderLayout(8, 0));
        row.setOpaque(false);
        selectAll.setOpaque(false);
        selectAll.setFont(Theme.font(Font.PLAIN, 10.5f));
        selectAll.setForeground(Skin.MUTED);
        selectAll.addActionListener(e -> {
            for (int i = 0; i < model.size(); i++) {
                model.get(i).problem.selected = selectAll.isSelected();
            }
            list.repaint();
        });
        row.add(selectAll, BorderLayout.WEST);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        directoryShortcut(buttons);
        buttons.add(sortButton);
        buttons.add(renameButton);
        buttons.add(organizeButton);
        buttons.add(fixButton);
        JButton close = Skin.button("关闭", false);
        close.addActionListener(e -> dispose());
        buttons.add(close);
        row.add(buttons, BorderLayout.EAST);
        south.add(row, BorderLayout.SOUTH);
        root.add(south, BorderLayout.SOUTH);

        setContentPane(root);
        GlassDialog.wrap(this);
        pack();
        UiScale.fitToScreen(this, 780, 520);
        setLocationRelativeTo(owner);

        fixButton.addActionListener(e -> apply(false));
        organizeButton.addActionListener(e -> apply(true));
        renameButton.addActionListener(e -> renameInstance());
        sortButton.addActionListener(e -> sortMods());
        refresh();
    }

    /** 「打开实例文件夹」按钮。 */
    private void directoryShortcut(JPanel buttons) {
        JButton open = Skin.button("打开实例文件夹", false);
        open.addActionListener(e -> {
            File dir = InstanceLayout.activeDir(gameDir, versionId, config.getIsolation(),
                    config.getInstanceDir(versionId));
            if (!dir.isDirectory() && !dir.mkdirs()) {
                new MessageDialog(this, "打开失败", "实例文件夹不存在：" + dir, true).setVisible(true);
                return;
            }
            try {
                java.awt.Desktop.getDesktop().open(dir);
            } catch (Throwable t) {
                new MessageDialog(this, "打开失败", dir.getAbsolutePath() + "\n" + t, true)
                        .setVisible(true);
            }
        });
        buttons.add(open);
    }

    private void refresh() {
        model.clear();
        status.setText("正在检查…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                final java.util.List<InstanceLayout.Problem> problems = InstanceLayout.analyze(
                        gameDir, versionId, config.getIsolation(), config.getInstanceDir(versionId));
                SwingUtilities.invokeLater(new Runnable() {
                    @Override
                    public void run() {
                        for (InstanceLayout.Problem problem : problems) {
                            model.addElement(new Row(problem));
                        }
                        boolean empty = problems.isEmpty();
                        fixButton.setEnabled(!empty);
                        organizeButton.setEnabled(!empty);
                        selectAll.setEnabled(!empty);
                        status.setText(empty
                                ? "布局正常，没有需要整理的内容 ✓"
                                : "发现 " + problems.size() + " 项可整理内容，勾选后点「修复所选」");
                    }
                });
            }
        }, "layout-analyze").start();
    }

    private void apply(final boolean all) {
        final java.util.List<InstanceLayout.Problem> selected =
                new java.util.ArrayList<InstanceLayout.Problem>();
        for (int i = 0; i < model.size(); i++) {
            InstanceLayout.Problem problem = model.get(i).problem;
            if (all) {
                problem.selected = true;
            }
            if (problem.selected) {
                selected.add(problem);
            }
        }
        if (selected.isEmpty()) {
            return;
        }
        fixButton.setEnabled(false);
        organizeButton.setEnabled(false);
        status.setText("正在整理…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                int done = InstanceLayout.fix(selected, new InstanceLayout.Listener() {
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
                        status.setText("整理完成：处理 " + done + " 项");
                        refresh();
                    }
                });
            }
        }, "layout-fix").start();
    }

    /** 按模组声明的 MC 版本分流（实验室功能，先预览再动手）。 */
    private void sortMods() {
        if (!config.getModSort()) {
            new MessageDialog(this, "实验功能未开启",
                    "请先在「启动设置 → 实验室」里打开「按 MC 版本自动分流模组」。\n"
                            + "分流会把共享 mods 里的模组按各自声明的 Minecraft 版本放进对应版本目录，"
                            + "无法判断的留在原地。", true).setVisible(true);
            return;
        }
        sortButton.setEnabled(false);
        status.setText("正在读取模组声明的版本信息…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                final java.util.List<com.forgottenmelody.mc.ModSorter.Plan> plans;
                try {
                    plans = com.forgottenmelody.mc.ModSorter.plan(gameDir, new File(gameDir, "mods"));
                } catch (Throwable t) {
                    javax.swing.SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            sortButton.setEnabled(true);
                            status.setText("读取失败：" + t);
                        }
                    });
                    return;
                }
                javax.swing.SwingUtilities.invokeLater(new Runnable() {
                    @Override
                    public void run() {
                        previewSort(plans);
                    }
                });
            }
        }, "mod-sort-plan").start();
    }

    /** 在 EDT 上展示分流预览并执行。 */
    private void previewSort(final java.util.List<com.forgottenmelody.mc.ModSorter.Plan> plans) {
        sortButton.setEnabled(true);
        if (plans.isEmpty()) {
            status.setText("共享 mods 目录里没有可分流的模组");
            return;
        }
        StringBuilder text = new StringBuilder(com.forgottenmelody.mc.ModSorter.summary(plans));
        text.append("\n\n");
        int shown = 0;
        for (com.forgottenmelody.mc.ModSorter.Plan plan : plans) {
            if (plan.targetId.isEmpty() || shown >= 15) {
                continue;
            }
            text.append("· ").append(plan.label()).append('\n');
            shown++;
        }
        if (!ConfirmDialog.ask(this, "按版本分流模组", text.toString(), "开始分流")) {
            return;
        }
        sortButton.setEnabled(false);
        status.setText("正在分流…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                final int moved;
                try {
                    moved = com.forgottenmelody.mc.ModSorter.apply(gameDir, plans,
                            new com.forgottenmelody.mc.ModSorter.Listener() {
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
                } catch (Throwable t) {
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            sortButton.setEnabled(true);
                            status.setText("分流失败：" + t);
                        }
                    });
                    return;
                }
                SwingUtilities.invokeLater(new Runnable() {
                    @Override
                    public void run() {
                        status.setText("分流完成：移动 " + moved + " 个模组（无法判断的仍留在原地）");
                        sortButton.setEnabled(true);
                        refresh();
                    }
                });
            }
        }, "mod-sort-apply").start();
    }

    private void renameInstance() {
        String current = InstanceLayout.activeDir(gameDir, versionId, config.getIsolation(),
                config.getInstanceDir(versionId)).getName();
        String input = javax.swing.JOptionPane.showInputDialog(this,
                "新的实例文件夹名（只改文件夹，版本 ID 不变）：", current);
        if (input == null || input.trim().isEmpty()) {
            return;
        }
        final String name = input.trim();
        status.setText("正在重命名实例文件夹…");
        renameButton.setEnabled(false);
        new Thread(new Runnable() {
            @Override
            public void run() {
                final File result = InstanceLayout.rename(gameDir, versionId, name, config,
                        new InstanceLayout.Listener() {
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
                        renameButton.setEnabled(true);
                        status.setText(result == null ? "重命名失败：" + name
                                : "已重命名为 " + result.getName() + "（"
                                + InstanceLayout.relative(gameDir, result) + "）");
                    }
                });
            }
        }, "instance-rename").start();
    }

    /** 返回实例根目录（供外部提示用）。 */
    public static File instancesRoot() {
        return Paths.instances();
    }

    private final class Renderer extends JPanel
            implements javax.swing.ListCellRenderer<Row> {
        private final JLabel title = new JLabel();
        private final JLabel detail = new JLabel();

        Renderer() {
            super(new java.awt.GridLayout(2, 1, 0, 2));
            setBorder(BorderFactory.createEmptyBorder(3, 8, 3, 8));
            title.setFont(Theme.font(Font.BOLD, 11f));
            detail.setFont(Theme.font(Font.PLAIN, 9.5f));
            add(title);
            add(detail);
        }

        @Override
        public java.awt.Component getListCellRendererComponent(JList<? extends Row> source,
                                                               Row value, int index,
                                                               boolean selected, boolean focus) {
            setBackground(selected ? new java.awt.Color(0xEF, 0xE2, 0xD8) : Skin.CARD);
            title.setForeground(value != null && value.problem.selected ? Skin.TEXT : Skin.MUTED);
            detail.setForeground(Skin.MUTED);
            if (value != null) {
                title.setText((value.problem.selected ? "[x] " : "[ ] ") + value.problem.title);
                detail.setText(value.problem.detail);
            }
            return this;
        }
    }
}
