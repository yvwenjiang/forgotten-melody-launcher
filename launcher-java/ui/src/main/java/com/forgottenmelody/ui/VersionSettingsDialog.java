/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.ui;

import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.mc.Compatibility;
import com.forgottenmelody.mc.JavaMemory;
import com.forgottenmelody.mc.JavaPlan;
import com.forgottenmelody.mc.JavaRuntime;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Window;
import java.io.File;

/**
 * 单个游戏实例的设置：为该版本单独指定 Java。
 *
 * <p>优先级：实例设置 → 启动设置 → 当前 JVM → 自动检测。修改后立即写入
 * {@code mclauncher.cfg} 的 {@code [version_java]} 段，不影响其他版本。
 */
public final class VersionSettingsDialog extends JDialog {

    private final ConfigStore config;
    private final File gameDir;
    private final String versionId;
    private final JComboBox<JavaRuntime> javaCombo = new JComboBox<JavaRuntime>();
    private final JTextArea report = Skin.textArea("", false);
    private final javax.swing.JTextField jvmArgsField = Skin.field("");
    private final javax.swing.JTextField gameArgsField = Skin.field("");

    private boolean changed;
    private String initialJava = "";

    public VersionSettingsDialog(Window owner, ConfigStore config, File gameDir, String versionId) {
        super(owner, "实例设置", Dialog.ModalityType.APPLICATION_MODAL);
        this.config = config;
        this.gameDir = gameDir;
        this.versionId = versionId;

        JPanel root = new JPanel(new BorderLayout(0, 12));
        root.setBackground(Skin.CARD);
        root.setBorder(BorderFactory.createEmptyBorder(16, 20, 14, 20));

        JLabel head = Skin.strong(versionId, 16f);
        root.add(head, BorderLayout.NORTH);

        JPanel form = new JPanel(new GridBagLayout());
        form.setOpaque(false);
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(5, 4, 5, 6);
        c.fill = GridBagConstraints.HORIZONTAL;
        c.anchor = GridBagConstraints.WEST;

        int required = Compatibility.requiredJava(gameDir, versionId);
        JLabel requiredLabel = Skin.muted(required > 0
                ? "该版本要求 Java " + required + " 或更高"
                : "该版本未声明 Java 要求", 11f);
        c.gridx = 0;
        c.gridy = 0;
        c.gridwidth = 3;
        c.weightx = 1;
        form.add(requiredLabel, c);
        c.gridwidth = 1;

        c.gridx = 0;
        c.gridy = 1;
        c.weightx = 0;
        form.add(Skin.strong("使用 Java", 12f), c);
        c.gridx = 1;
        c.weightx = 1;
        Skin.styleCombo(javaCombo);
        javaCombo.setRenderer(new javax.swing.DefaultListCellRenderer() {
            @Override
            public java.awt.Component getListCellRendererComponent(javax.swing.JList<?> list,
                                                                  Object value, int index,
                                                                  boolean selected, boolean focus) {
                super.getListCellRendererComponent(list, value, index, selected, focus);
                setToolTipText(null);
                if (value == null) {
                    setText("跟随启动设置（推荐）");
                } else {
                    JavaRuntime rt = (JavaRuntime) value;
                    setText(rt.shortLabel());
                    setToolTipText(rt.label());
                }
                return this;
            }
        });
        reload();
        form.add(javaCombo, c);
        c.gridx = 2;
        c.weightx = 0;
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        buttons.setOpaque(false);
        JButton browse = Skin.button("浏览…", false);
        browse.addActionListener(e -> browseJava());
        JButton check = Skin.button("重新检查", false);
        check.addActionListener(e -> updateReport());
        JButton auto = Skin.button("重新自动选择", false);
        auto.setToolTipText("清除该实例的 Java 经验记录（上次可用/崩溃学到的版本），重新按规则挑选");
        auto.addActionListener(e -> {
            JavaMemory.forget(versionId);
            config.setJavaForVersion(versionId, "");
            initialJava = "";
            reload();
            updateReport();
        });
        buttons.add(browse);
        buttons.add(check);
        buttons.add(auto);
        form.add(buttons, c);

        c.gridx = 0;
        c.gridy = 2;
        c.weightx = 0;
        c.gridwidth = 1;
        form.add(Skin.strong("JVM 参数", 12f), c);
        c.gridx = 1;
        c.gridwidth = 2;
        c.weightx = 1;
        jvmArgsField.setText(config.getInstanceJvmArgs(versionId));
        jvmArgsField.setToolTipText("每实例额外 JVM 参数，空格分隔。GTNH 等 1.7.10 大型整合包建议："
                + "-XX:+UseG1GC -XX:+UnlockExperimentalVMOptions。"
                + "启动器会自动移除指向不存在文件的 -javaagent 和 Java 9+ 才有的 GC 参数，"
                + "并把 -D 开头的游戏选项挪到「游戏参数」。");
        form.add(jvmArgsField, c);

        // gridy=3：紧接 JVM 参数（原来是 4，中间空了一行）
        c.gridx = 0;
        c.gridy = 3;
        c.gridwidth = 1;
        c.weightx = 0;
        c.fill = GridBagConstraints.HORIZONTAL;
        form.add(Skin.strong("游戏参数", 12f), c);
        c.gridx = 1;
        c.gridwidth = 2;
        c.weightx = 1;
        gameArgsField.setText(config.getInstanceGameArgs(versionId));
        gameArgsField.setToolTipText("传给游戏的 -D 选项（不是 JVM 参数）。例如："
                + "-Dfml.ignoreInvalidMinecraftCertificates=true -Dfml.ignorePatchDiscrepancies=true");
        form.add(gameArgsField, c);
        c.gridwidth = 1;

        c.gridx = 0;
        c.gridy = 4;
        c.gridwidth = 3;
        c.weightx = 1;
        c.fill = GridBagConstraints.BOTH;
        c.weighty = 1;
        report.setRows(6);
        JScrollPane scroll = Skin.scroll(report);
        scroll.setPreferredSize(new Dimension(500, 150));
        scroll.setBorder(BorderFactory.createLineBorder(Skin.LINE));
        form.add(scroll, c);
        c.weighty = 0;
        c.fill = GridBagConstraints.HORIZONTAL;

        c.gridx = 0;
        c.gridy = 5;
        c.gridwidth = 3;
        form.add(Skin.muted("实例设置优先于启动设置；每个版本可以不同。", 10.5f), c);

        root.add(form, BorderLayout.CENTER);

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        actions.setOpaque(false);
        JButton cancel = Skin.button("取消", false);
        cancel.addActionListener(e -> dispose());
        JButton save = Skin.button("保存", true);
        save.addActionListener(e -> save());
        actions.add(cancel);
        actions.add(save);
        root.add(actions, BorderLayout.SOUTH);

        setContentPane(root);
        GlassDialog.wrap(this);
        pack();
        UiScale.fitToScreen(this, 560, 430);
        javaCombo.addActionListener(e -> updateReport());
        updateReport();
    }

    private void reload() {
        final String current = config.getJavaForVersion(versionId);
        initialJava = current == null ? "" : current;
        javaCombo.removeAllItems();
        javaCombo.addItem(null);
        javaCombo.setEnabled(false);
        new Thread(new Runnable() {
            @Override
            public void run() {
                final java.util.List<JavaRuntime> all = JavaRuntime.detectAllBlocking(20000L);
                JavaRuntime custom = null;
                if (current != null && !current.isEmpty()) {
                    boolean found = false;
                    for (JavaRuntime rt : all) {
                        if (samePath(rt.path, current)) {
                            found = true;
                            break;
                        }
                    }
                    if (!found) {
                        custom = JavaRuntime.probe(current);
                    }
                }
                final JavaRuntime extra = custom;
                SwingUtilities.invokeLater(new Runnable() {
                    @Override
                    public void run() {
                        javaCombo.removeAllItems();
                        javaCombo.addItem(null);
                        JavaRuntime selected = null;
                        for (JavaRuntime rt : all) {
                            javaCombo.addItem(rt);
                            if (selected == null && current != null && !current.isEmpty()
                                    && samePath(rt.path, current)) {
                                selected = rt;
                            }
                        }
                        if (extra != null) {
                            javaCombo.addItem(extra);
                            if (selected == null) {
                                selected = extra;
                            }
                        }
                        if (selected != null) {
                            javaCombo.setSelectedItem(selected);
                        } else {
                            javaCombo.setSelectedIndex(0);
                        }
                        javaCombo.setEnabled(true);
                        updateReport();
                    }
                });
            }
        }, "java-detect").start();
    }

    private static boolean samePath(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        try {
            return new File(a).getCanonicalPath().equalsIgnoreCase(new File(b).getCanonicalPath());
        } catch (Exception e) {
            return a.equalsIgnoreCase(b);
        }
    }

    private String chosenPath() {
        if (!javaCombo.isEnabled()) {
            return initialJava;
        }
        Object item = javaCombo.getSelectedItem();
        return item instanceof JavaRuntime ? ((JavaRuntime) item).path : "";
    }

    private void updateReport() {
        report.setText("正在检查兼容性…");
        final String chosen = chosenPath();
        new Thread(new Runnable() {
            @Override
            public void run() {
                JavaRuntime java = chosen.isEmpty() ? null : JavaRuntime.probe(chosen);
                if (java == null) {
                    java = JavaRuntime.forVersion(config.getJavaPath(),
                            Compatibility.requiredJava(gameDir, versionId));
                }
                final JavaRuntime rt = java;
                final Compatibility.Report r = Compatibility.check(gameDir, versionId, rt,
                        config.getMemoryMb());
                SwingUtilities.invokeLater(new Runnable() {
                    @Override
                    public void run() {
                        StringBuilder sb = new StringBuilder();
                        sb.append("当前 Java：");
                        sb.append(rt == null ? "未检测到" : rt.label());
                        sb.append("\n\n");
                        sb.append(r.text());
                        report.setText(sb.toString());
                        report.setCaretPosition(0);
                    }
                });
            }
        }, "compat-check").start();
    }

    private void browseJava() {
        JFileChooser chooser = new JFileChooser();
        chooser.setFileSelectionMode(JFileChooser.FILES_AND_DIRECTORIES);
        chooser.setDialogTitle("选择 java / java.exe 或其安装目录");
        String cur = chosenPath();
        if (!cur.isEmpty()) {
            chooser.setCurrentDirectory(new File(cur));
        }
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION
                || chooser.getSelectedFile() == null) {
            return;
        }
        JavaRuntime rt = JavaRuntime.probe(chooser.getSelectedFile().getAbsolutePath());
        if (rt == null) {
            new MessageDialog(this, "无法使用该 Java",
                    "未能运行所选文件，请选择 java（Windows 为 java.exe）或 Java 安装目录。", true)
                    .setVisible(true);
            return;
        }
        for (int i = 0; i < javaCombo.getItemCount(); i++) {
            JavaRuntime item = javaCombo.getItemAt(i);
            if (item != null && item.path.equalsIgnoreCase(rt.path)) {
                javaCombo.setSelectedIndex(i);
                updateReport();
                return;
            }
        }
        javaCombo.addItem(rt);
        javaCombo.setSelectedItem(rt);
        updateReport();
    }

    private void save() {
        config.setJavaForVersion(versionId, chosenPath());
        config.setInstanceJvmArgs(versionId, jvmArgsField.getText().trim());
        config.setInstanceGameArgs(versionId, gameArgsField.getText().trim());
        config.save();
        changed = true;
        dispose();
    }

    public boolean isChanged() {
        return changed;
    }

    /** 供测试/诊断：当前版本所需的 Java 主版本。 */
    public int requiredJava() {
        return Compatibility.requiredJava(gameDir, versionId);
    }


}
