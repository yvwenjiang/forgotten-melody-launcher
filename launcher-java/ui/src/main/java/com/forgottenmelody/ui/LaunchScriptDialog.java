/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.ui;

import com.forgottenmelody.auth.Account;
import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.mc.AuthlibInjector;
import com.forgottenmelody.mc.DownloadSources;
import com.forgottenmelody.mc.Isolation;
import com.forgottenmelody.mc.JavaPlan;
import com.forgottenmelody.mc.JavaRuntime;
import com.forgottenmelody.mc.LaunchScript;
import com.forgottenmelody.mc.MinecraftLauncher;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Window;
import java.io.File;
import java.io.IOException;
import java.util.List;

/**
 * 「生成启动脚本」面板：把当前实例的真实启动命令导出成 {@code .bat} / {@code .sh}。
 *
 * <p>命令由 {@link MinecraftLauncher#prepare} 现场算出来（继承链、natives、
 * authlib-injector、新旧参数都包含），因此脚本内容和启动器实际启动完全一致；
 * 参数过长时 {@link LaunchScript} 会自动生成 pathing jar。
 */
public final class LaunchScriptDialog extends JDialog {

    private final ConfigStore config;
    private final File gameDir;
    private final String versionId;
    private final Account account;

    private final JLabel statusLabel = Theme.label("正在准备启动参数…", 11f, Skin.MUTED);
    private final JProgressBar progress = new JProgressBar();
    private final JComboBox<LaunchScript.Kind> kindCombo =
            new JComboBox<LaunchScript.Kind>(LaunchScript.Kind.values());
    private final javax.swing.JTextArea preview = Skin.textArea("", false);
    private final JButton saveButton = Skin.button("保存脚本…", true);
    private final JButton copyButton = Skin.button("复制内容", false);

    private MinecraftLauncher.Config cfg;
    private MinecraftLauncher.Prepared prepared;
    private LaunchScript.Result windowsScript;
    private LaunchScript.Result unixScript;

    public LaunchScriptDialog(Window owner, ConfigStore config, File gameDir, String versionId,
                              Account account) {
        super(owner, "生成启动脚本", Dialog.ModalityType.APPLICATION_MODAL);
        this.config = config;
        this.gameDir = gameDir;
        this.versionId = versionId;
        this.account = account;

        JPanel root = new JPanel(new BorderLayout(0, 10));
        root.setBackground(Skin.CARD);
        root.setBorder(BorderFactory.createEmptyBorder(14, 18, 12, 18));

        JPanel head = new JPanel(new BorderLayout());
        head.setOpaque(false);
        head.add(Skin.strong("生成启动脚本", 16f), BorderLayout.WEST);
        head.add(Theme.label(versionId == null ? "" : versionId, 11f, Skin.MUTED),
                BorderLayout.EAST);
        root.add(head, BorderLayout.NORTH);

        preview.setRows(16);
        preview.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
        preview.setText("正在计算启动命令（缺少的版本文件会自动下载）…");
        JScrollPane scroll = Skin.scroll(preview);
        scroll.setBorder(BorderFactory.createLineBorder(Skin.LINE));
        scroll.setPreferredSize(new Dimension(860, 380));
        root.add(scroll, BorderLayout.CENTER);

        JPanel south = new JPanel(new BorderLayout(0, 6));
        south.setOpaque(false);

        JPanel row = new JPanel(new BorderLayout(8, 0));
        row.setOpaque(false);
        Skin.styleCombo(kindCombo);
        kindCombo.setPreferredSize(new Dimension(190, 30));
        kindCombo.setToolTipText("生成哪种平台的脚本；路径来自本机的游戏目录，"
                + "所以一般只在本机使用（默认已选当前系统）");
        kindCombo.setSelectedItem(MinecraftLauncher.isWindows()
                ? LaunchScript.Kind.WINDOWS : LaunchScript.Kind.UNIX);
        row.add(kindCombo, BorderLayout.WEST);
        row.add(statusLabel, BorderLayout.CENTER);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        saveButton.setEnabled(false);
        copyButton.setEnabled(false);
        JButton close = Skin.button("关闭", false);
        close.addActionListener(e -> dispose());
        buttons.add(copyButton);
        buttons.add(saveButton);
        buttons.add(close);
        row.add(buttons, BorderLayout.EAST);
        south.add(row, BorderLayout.NORTH);

        progress.setIndeterminate(true);
        progress.setPreferredSize(new Dimension(10, 6));
        progress.setBorderPainted(false);
        progress.setForeground(Theme.ACCENT);
        progress.setBackground(new java.awt.Color(0xE4, 0xDF, 0xD6));
        south.add(progress, BorderLayout.SOUTH);
        root.add(south, BorderLayout.SOUTH);

        setContentPane(root);
        GlassDialog.wrap(this);
        pack();
        UiScale.fitToScreen(this, 900, 560);

        kindCombo.addActionListener(e -> showPreview());
        saveButton.addActionListener(e -> save());
        copyButton.addActionListener(e -> copy());

        prepare();
    }

    // ---------------------------------------------------------------- 准备命令

    private void prepare() {
        final JavaPlan plan = JavaPlan.forInstance(gameDir, versionId);
        final String configured = config.getJavaForVersion(versionId).isEmpty()
                ? config.getJavaPath() : config.getJavaForVersion(versionId);
        new Thread(new Runnable() {
            @Override
            public void run() {
                String error = null;
                try {
                    JavaRuntime java = plan.pick(configured);
                    MinecraftLauncher.Config c = new MinecraftLauncher.Config();
                    c.gameDir = gameDir;
                    c.versionId = versionId;
                    c.javaPath = java == null ? configured : java.path;
                    c.java64 = java == null || java.x64;
                    c.autoChinese = config.getAutoChinese();
                    c.memoryMB = config.getMemoryMb();
                    c.segments = config.getSegmentCount();
                    c.versionType = config.getVersionType();
                    c.source = config.source();
                    c.reuseDirs = config.getReuseDirs();
                    c.strictVerify = config.getStrictVerify();
                    c.instanceDir = Isolation.resolve(gameDir, versionId,
                            config.getInstanceDir(versionId), config.getIsolation());
                    if (account != null) {
                        c.auth = account.toAuthResult();
                        c.authlibServer = c.auth.authlibServer == null ? "" : c.auth.authlibServer;
                        if (!c.authlibServer.isEmpty()) {
                            c.authlibInjector = AuthlibInjector.ensure().getAbsolutePath();
                        }
                    }
                    final MinecraftLauncher.Prepared p = MinecraftLauncher.prepare(c,
                            new MinecraftLauncher.Listener() {
                                @Override
                                public void onLog(String line) {
                                    // 只保留最后的状态
                                }

                                @Override
                                public void onStatus(final String status) {
                                    SwingUtilities.invokeLater(new Runnable() {
                                        @Override
                                        public void run() {
                                            statusLabel.setText(status);
                                        }
                                    });
                                }

                                @Override
                                public void onProgress(final long done, final long total) {
                                    SwingUtilities.invokeLater(new Runnable() {
                                        @Override
                                        public void run() {
                                            if (total > 0) {
                                                progress.setIndeterminate(false);
                                                progress.setMaximum(100);
                                                progress.setValue((int) (done * 100 / total));
                                            }
                                        }
                                    });
                                }
                            }, null);
                    final MinecraftLauncher.Config finalCfg = c;
                    final LaunchScript.Result win = LaunchScript.compose(p, c,
                            LaunchScript.Kind.WINDOWS);
                    final LaunchScript.Result unix = LaunchScript.compose(p, c,
                            LaunchScript.Kind.UNIX);
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            cfg = finalCfg;
                            prepared = p;
                            windowsScript = win;
                            unixScript = unix;
                            progress.setIndeterminate(false);
                            progress.setValue(100);
                            saveButton.setEnabled(true);
                            copyButton.setEnabled(true);
                            statusLabel.setText("Java：" + (finalCfg.javaPath == null
                                    ? "自动" : finalCfg.javaPath)
                                    + "　·　共 " + (p.command.size() - 1) + " 个启动参数"
                                    + (win.pathingJar != null ? "　·　已生成 pathing jar" : ""));
                            showPreview();
                        }
                    });
                } catch (final Exception ex) {
                    error = ex.getMessage();
                }
                if (error != null) {
                    final String message = error;
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            progress.setIndeterminate(false);
                            statusLabel.setText("生成失败：" + message);
                            preview.setText("生成启动脚本失败：\n\n" + message
                                    + "\n\n请先在「版本管理」里完成该版本的下载/校验，或检查网络后重试。");
                        }
                    });
                }
            }
        }, "launch-script").start();
    }

    private void showPreview() {
        LaunchScript.Kind kind = (LaunchScript.Kind) kindCombo.getSelectedItem();
        LaunchScript.Result result = kind == LaunchScript.Kind.UNIX ? unixScript : windowsScript;
        if (result == null) {
            return;
        }
        preview.setText(result.text);
        preview.setCaretPosition(0);
    }

    private void save() {
        LaunchScript.Kind kind = (LaunchScript.Kind) kindCombo.getSelectedItem();
        LaunchScript.Result result = kind == LaunchScript.Kind.UNIX ? unixScript : windowsScript;
        if (result == null) {
            return;
        }
        File defaultFile = LaunchScript.defaultTarget(gameDir, versionId, kind);
        JFileChooser chooser = new JFileChooser();
        chooser.setSelectedFile(defaultFile);
        chooser.setDialogTitle("保存启动脚本");
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION
                || chooser.getSelectedFile() == null) {
            return;
        }
        File target = chooser.getSelectedFile();
        if (!target.getName().toLowerCase(java.util.Locale.ROOT).endsWith(kind.suffix)) {
            target = new File(target.getParentFile(), target.getName() + kind.suffix);
        }
        try {
            File written = LaunchScript.save(result.text, kind, target);
            statusLabel.setText("已保存：" + written.getAbsolutePath()
                    + (kind == LaunchScript.Kind.WINDOWS ? "（双击即可启动）" : "（已加可执行权限）"));
        } catch (IOException e) {
            new MessageDialog(this, "保存失败", e.getMessage(), true).setVisible(true);
        }
    }

    private void copy() {
        LaunchScript.Kind kind = (LaunchScript.Kind) kindCombo.getSelectedItem();
        LaunchScript.Result result = kind == LaunchScript.Kind.UNIX ? unixScript : windowsScript;
        if (result == null) {
            return;
        }
        try {
            java.awt.Toolkit.getDefaultToolkit().getSystemClipboard().setContents(
                    new java.awt.datatransfer.StringSelection(result.text), null);
            statusLabel.setText("已复制到剪贴板（共 " + result.text.length() + " 字符）");
        } catch (Throwable e) {
            statusLabel.setText("复制失败：" + e.getMessage());
        }
    }

    /** 供外部（如 2014 界面）检查是否成功生成。 */
    public boolean isReady() {
        return prepared != null;
    }

    /** 生成的命令（调试用）。 */
    public List<String> command() {
        return prepared == null ? null : prepared.command;
    }
}
