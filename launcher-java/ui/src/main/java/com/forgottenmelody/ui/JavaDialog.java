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
import com.forgottenmelody.mc.JavaDownloader;
import com.forgottenmelody.mc.JavaRuntime;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Desktop;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.awt.Window;
import java.io.File;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Java 运行时管理面板：一个页面列出可下载的多个 Java 主版本 + 本机已检测到的 Java。
 *
 * <p>旧版只有设置页里一个「下载 Java」按钮，弹 {@code JOptionPane} 选 8/17/21，
 * 既看不到进度也不能管理多个版本。这里做成独立面板：
 * <ul>
 *   <li>Adoptium（Temurin）多主版本一键下载，各自独立进度条；</li>
 *   <li>已下载 / 已检测到的 Java 列表，可设为默认、删除、打开所在目录；</li>
 *   <li>下载失败的版本会显示原因，可重试。</li>
 * </ul>
 */
public final class JavaDialog extends JDialog {

    /** 与 Adoptium Temurin 当前提供的 LTS/常用主版本对齐。 */
    static final int[] CATALOG = {8, 11, 16, 17, 21, 25};

    private final ConfigStore config;
    private final JPanel catalogPanel = new JPanel(new GridLayout(0, 1, 0, 6));
    private final JPanel installedPanel = new JPanel(new GridLayout(0, 1, 0, 4));
    private final JLabel hint = Theme.label(" ", 10.5f, Skin.MUTED);
    private final AtomicBoolean busy = new AtomicBoolean(false);

    public JavaDialog(Window owner, ConfigStore config) {
        super(owner, "Java 运行时管理", Dialog.ModalityType.APPLICATION_MODAL);
        this.config = config;

        JPanel root = new JPanel(new BorderLayout(0, 10));
        root.setBackground(Skin.CARD);
        root.setBorder(BorderFactory.createEmptyBorder(16, 20, 14, 20));

        JPanel head = new JPanel(new BorderLayout());
        head.setOpaque(false);
        head.add(Skin.strong("Java 运行时", 16f), BorderLayout.WEST);
        JButton refresh = Skin.button("重新检测", false);
        refresh.addActionListener(e -> reloadInstalled());
        head.add(refresh, BorderLayout.EAST);
        root.add(head, BorderLayout.NORTH);

        JPanel body = new JPanel(new BorderLayout(0, 10));
        body.setOpaque(false);

        JPanel catalogCard = Skin.card();
        catalogCard.setLayout(new BorderLayout(0, 6));
        catalogCard.add(Skin.strong("下载 Java（Adoptium Temurin / Mojang 运行时）", 12.5f),
                BorderLayout.NORTH);
        catalogPanel.setOpaque(false);
        catalogCard.add(catalogPanel, BorderLayout.CENTER);
        catalogCard.add(Theme.label(
                "下载后会自动出现在「启动设置 → Java」下拉框里；启动缺 Java 时也会自动提示下载。",
                10f, Skin.MUTED), BorderLayout.SOUTH);
        body.add(catalogCard, BorderLayout.NORTH);

        JPanel installedCard = Skin.card();
        installedCard.setLayout(new BorderLayout(0, 6));
        installedCard.add(Skin.strong("本机已检测到的 Java", 12.5f), BorderLayout.NORTH);
        JScrollPane scroll = new JScrollPane(installedPanel);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getViewport().setOpaque(false);
        scroll.setOpaque(false);
        scroll.setPreferredSize(new Dimension(560, 168));
        installedPanel.setOpaque(false);
        installedCard.add(scroll, BorderLayout.CENTER);
        body.add(installedCard, BorderLayout.CENTER);
        root.add(body, BorderLayout.CENTER);

        JPanel south = new JPanel(new BorderLayout());
        south.setOpaque(false);
        south.add(hint, BorderLayout.CENTER);
        JButton close = Skin.button("关闭", true);
        close.addActionListener(e -> dispose());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        buttons.setOpaque(false);
        buttons.add(close);
        south.add(buttons, BorderLayout.EAST);
        root.add(south, BorderLayout.SOUTH);

        setContentPane(root);
        setSize(660, 560);
        UiScale.fitToScreen(this, 560, 420);

        buildCatalog();
        reloadInstalled();
    }

    // ---------------------------------------------------------------- 目录

    private void buildCatalog() {
        catalogPanel.removeAll();
        for (int major : CATALOG) {
            catalogPanel.add(row(major));
        }
    }

    /** 一行：Java 主版本 + 状态 + 进度 + 下载/删除。 */
    private JPanel row(final int major) {
        final JPanel row = new JPanel(new BorderLayout(8, 0));
        row.setOpaque(false);

        final JLabel name = Skin.strong("Java " + major, 12f);
        name.setPreferredSize(new Dimension(120, 22));
        row.add(name, BorderLayout.WEST);

        final JProgressBar bar = new JProgressBar(0, 100);
        bar.setStringPainted(true);
        bar.setString("");
        bar.setVisible(false);

        final JLabel state = Theme.label("", 10.5f, Skin.MUTED);
        final JPanel middle = new JPanel(new BorderLayout(6, 0));
        middle.setOpaque(false);
        middle.add(state, BorderLayout.CENTER);
        middle.add(bar, BorderLayout.EAST);
        row.add(middle, BorderLayout.CENTER);

        final JButton action = Skin.button("下载", false);
        action.setPreferredSize(new Dimension(78, 26));
        row.add(action, BorderLayout.EAST);

        updateRow(major, state, action);
        action.addActionListener(e -> {
            File installed = JavaDownloader.installed(major);
            if (installed != null) {
                deleteInstalled(major, state, action);
                return;
            }
            startDownload(major, state, action, bar);
        });
        return row;
    }

    /** 刷新一行的「已安装 / 未安装」状态与按钮文字。 */
    private void updateRow(final int major, JLabel state, JButton action) {
        File java = JavaDownloader.installed(major);
        if (java != null) {
            state.setText("已下载：" + java.getAbsolutePath());
            action.setText("删除");
        } else {
            JavaRuntime found = null;
            for (JavaRuntime rt : JavaRuntime.snapshot()) {
                if (rt.major == major && rt.x64) {
                    found = rt;
                    break;
                }
            }
            if (found != null) {
                state.setText("系统已安装：" + found.path);
                action.setText("下载");
            } else {
                state.setText("未安装（约 40–80 MB）");
                action.setText("下载");
            }
        }
    }

    private void startDownload(final int major, final JLabel state, final JButton action,
                               final JProgressBar bar) {
        if (!busy.compareAndSet(false, true)) {
            hint.setText("已有下载任务在进行，请等待完成");
            return;
        }
        action.setEnabled(false);
        action.setText("下载中");
        bar.setVisible(true);
        bar.setValue(0);
        bar.setString("0%");
        state.setText("正在连接…");
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        new Thread(new Runnable() {
            @Override
            public void run() {
                String error = null;
                try {
                    JavaDownloader.download(major, new JavaDownloader.Listener() {
                        @Override
                        public void onStatus(final String text) {
                            SwingUtilities.invokeLater(() -> state.setText(text));
                        }

                        @Override
                        public void onProgress(final long done, final long total) {
                            SwingUtilities.invokeLater(() -> {
                                if (total <= 0) {
                                    bar.setIndeterminate(true);
                                    bar.setString(ProgressPanel.formatBytes(done));
                                } else {
                                    int percent = (int) (done * 100 / total);
                                    bar.setIndeterminate(false);
                                    bar.setValue(percent);
                                    bar.setString(percent + "%");
                                }
                            });
                        }

                        @Override
                        public void onLog(String line) {
                            // 详情不必逐行展示
                        }
                    }, new HttpUtil.CancelCheck() {
                        @Override
                        public boolean isCancelled() {
                            return cancelled.get();
                        }
                    });
                } catch (Exception e) {
                    error = e.getMessage();
                }
                final String fail = error;
                SwingUtilities.invokeLater(() -> {
                    busy.set(false);
                    bar.setIndeterminate(false);
                    bar.setVisible(false);
                    action.setEnabled(true);
                    if (fail != null) {
                        state.setText("下载失败：" + fail);
                        action.setText("重试");
                        hint.setText("Java " + major + " 下载失败：" + fail);
                    } else {
                        updateRow(major, state, action);
                        hint.setText("Java " + major + " 已就绪，可在「启动设置 → Java」选择");
                        reloadInstalled();
                    }
                });
            }
        }, "java-download-" + major).start();
    }

    private void deleteInstalled(final int major, final JLabel state, final JButton action) {
        if (!ConfirmDialog.ask(this, "删除 Java " + major,
                "确定要删除自动下载的 Java " + major + " 吗？\n目录："
                        + JavaDownloader.home(major).getAbsolutePath(), "删除")) {
            return;
        }
        final boolean ok = JavaDownloader.remove(major);
        hint.setText(ok ? "已删除 Java " + major : "删除失败，请先关闭正在使用它的进程");
        updateRow(major, state, action);
        reloadInstalled();
    }

    // ---------------------------------------------------------------- 已安装列表

    private void reloadInstalled() {
        installedPanel.removeAll();
        installedPanel.add(Theme.label("正在检测本机 Java…", 10.5f, Skin.MUTED));
        installedPanel.revalidate();
        installedPanel.repaint();
        JavaRuntime.scanAsync(new Runnable() {
            @Override
            public void run() {
                installedPanel.removeAll();
                java.util.List<JavaRuntime> all = JavaRuntime.snapshot();
                if (all.isEmpty()) {
                    installedPanel.add(Theme.label("尚未检测到 Java（可直接在上面下载）",
                            10.5f, Skin.MUTED));
                }
                String configured = config.getJavaPath();
                for (JavaRuntime rt : all) {
                    installedPanel.add(installedRow(rt, rt.path.equalsIgnoreCase(configured)));
                }
                for (int major : CATALOG) {
                    File java = JavaDownloader.installed(major);
                    if (java != null && !containsPath(all, java.getAbsolutePath())) {
                        installedPanel.add(downloadedRow(major, java));
                    }
                }
                installedPanel.revalidate();
                installedPanel.repaint();
            }
        });
    }

    private static boolean containsPath(java.util.List<JavaRuntime> all, String path) {
        for (JavaRuntime rt : all) {
            if (rt.path.equalsIgnoreCase(path)) {
                return true;
            }
        }
        return false;
    }

    private JPanel downloadedRow(int major, File java) {
        JPanel row = new JPanel(new BorderLayout(8, 0));
        row.setOpaque(false);
        row.add(Theme.label("Java " + major + "（启动器下载）", 10.5f, Skin.TEXT),
                BorderLayout.WEST);
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        right.setOpaque(false);
        JButton use = Skin.button("设为默认", false);
        use.addActionListener(e -> {
            config.setJavaPath(java.getAbsolutePath());
            config.save();
            hint.setText("默认 Java 已设为 Java " + major);
            reloadInstalled();
        });
        right.add(use);
        right.add(openDirButton(java.getParentFile()));
        row.add(right, BorderLayout.EAST);
        return row;
    }

    private JPanel installedRow(final JavaRuntime rt, boolean isDefault) {
        JPanel row = new JPanel(new BorderLayout(8, 0));
        row.setOpaque(false);
        row.add(Theme.label(rt.shortLabel() + (isDefault ? "  ★ 默认" : ""), 10.5f,
                isDefault ? Skin.TEXT : Skin.MUTED), BorderLayout.WEST);
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        right.setOpaque(false);
        JButton use = Skin.button("设为默认", false);
        use.setEnabled(!isDefault);
        use.addActionListener(e -> {
            config.setJavaPath(rt.path);
            config.save();
            hint.setText("默认 Java 已设为 Java " + rt.major + "：" + rt.path);
            reloadInstalled();
        });
        right.add(use);
        right.add(openDirButton(new File(rt.path).getParentFile()));
        row.add(right, BorderLayout.EAST);
        return row;
    }

    private JButton openDirButton(final File dir) {
        JButton button = Skin.button("打开目录", false);
        button.addActionListener(e -> {
            try {
                if (dir == null) {
                    return;
                }
                if (Desktop.isDesktopSupported()
                        && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                    Desktop.getDesktop().open(dir);
                    return;
                }
            } catch (Exception ignored) {
                // 继续尝试命令行
            }
            for (String cmd : new String[]{"xdg-open", "open", "explorer"}) {
                try {
                    new ProcessBuilder(cmd, dir.getAbsolutePath()).start();
                    return;
                } catch (Exception ignored) {
                    // 下一个
                }
            }
        });
        return button;
    }
}
