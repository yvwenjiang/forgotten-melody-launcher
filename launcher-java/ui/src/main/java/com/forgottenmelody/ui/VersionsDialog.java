/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.ui;

import com.forgottenmelody.auth.Account;
import com.forgottenmelody.auth.AccountStore;
import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.download.HttpUtil;
import com.forgottenmelody.mc.DownloadSource;
import com.forgottenmelody.mc.DownloadSources;
import com.forgottenmelody.mc.Compatibility;
import com.forgottenmelody.mc.JavaRuntime;
import com.forgottenmelody.mc.MinecraftLauncher;
import com.forgottenmelody.mc.Paths;
import com.forgottenmelody.mc.ModLoaders;
import com.forgottenmelody.mc.OptiFine;
import com.forgottenmelody.mc.VersionManifest;

import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Window;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 版本管理：
 * <ul>
 *   <li>左侧只列出游戏目录中**已安装**的版本，选中即可切换启动版本，也可删除。</li>
 *   <li>右侧是「下载新版本」：先选 Minecraft 版本，再决定是否附加 Fabric / Quilt /
 *       Forge / NeoForge 加载器，点一次安装即完成「基础版本 + 加载器」。</li>
 * </ul>
 */
public final class VersionsDialog extends JDialog {

    private static final String ALL = "全部已安装";
    private static final String VANILLA = "原版（不安装加载器）";
    private static final String AUTO = "（自动选择最新）";

    private final ConfigStore config;
    private final File gameDir;
    private final AccountStore accounts;

    private final DefaultListModel<String> installedModel = new DefaultListModel<String>();
    private final JList<String> list = new JList<String>(installedModel);
    private final JTextField searchField = Skin.field("");
    private final JComboBox<String> filterCombo = new JComboBox<String>(
            new String[]{ALL, "原版", "Fabric", "Quilt", "Forge", "NeoForge", "OptiFine"});
    private final JLabel countLabel = Theme.label("正在扫描…", 11f, Skin.MUTED);
    private final JLabel statusLabel = Theme.label(" ", 11f, Skin.MUTED);
    private final JProgressBar progressBar = new JProgressBar();
    private final JButton deleteButton = Skin.button("删除所选版本", false);
    private final JButton refreshButton = Skin.button("重新扫描", false);
    private final JButton instanceButton = Skin.button("实例设置", false);
    private final JButton verifyButton = Skin.button("校验/修复", false);
    private final JButton installButton = Skin.button("下载并安装", true);

    private final JComboBox<String> mcCombo = new JComboBox<String>();
    private final JLabel mcHint = Skin.muted(" ", 10.5f);
    private final JComboBox<String> loaderCombo = new JComboBox<String>(
            new String[]{VANILLA, "Fabric", "Quilt", "Forge", "NeoForge"});
    private final javax.swing.JCheckBox optifineCheck =
            new javax.swing.JCheckBox("同时安装 OptiFine（高清修复）");
    private final JComboBox<String> optifineCombo = new JComboBox<String>();
    private final JComboBox<String> loaderVersion = new JComboBox<String>();
    private final JLabel loaderHint = Skin.muted(" ", 10.5f);
    private final List<OptiFine.Release> optiReleases = new ArrayList<OptiFine.Release>();
    /** 目录存在但缺少版本 JSON 的版本（未完成安装）。 */
    private final java.util.Set<String> incomplete = new java.util.HashSet<String>();

    private final List<String> remote = new ArrayList<String>();
    /** 在线清单的完整条目（含快照 / 远古版），切换类型时本地过滤，不再联网。 */
    private final List<VersionManifest.Entry> remoteEntries =
            new ArrayList<VersionManifest.Entry>();
    private final JComboBox<String> versionTypeCombo = new JComboBox<String>(new String[]{
            "正式版", "快照（含愚人节）", "愚人节版", "远古版 (Beta/Alpha)", "全部类型"});

    private final AtomicBoolean cancel = new AtomicBoolean(false);
    private JButton cancelButton;
    private volatile boolean busy;
    private volatile int queryToken;
    private volatile int remoteToken;
    private String selectedVersion;
    private boolean changed;

    public VersionsDialog(Window owner, ConfigStore config, File gameDir, AccountStore accounts) {
        super(owner, "版本管理", Dialog.ModalityType.APPLICATION_MODAL);
        this.config = config;
        this.gameDir = gameDir;
        this.accounts = accounts;

        JPanel root = new JPanel(new BorderLayout(0, 10));
        root.setBackground(Skin.CARD);
        root.setBorder(BorderFactory.createEmptyBorder(16, 18, 14, 18));

        JPanel head = new JPanel(new BorderLayout());
        head.setOpaque(false);
        head.add(Skin.strong("版本管理", 16f), BorderLayout.WEST);
        head.add(countLabel, BorderLayout.EAST);
        root.add(head, BorderLayout.NORTH);

        JPanel center = new JPanel(new BorderLayout(14, 0));
        center.setOpaque(false);
        center.add(buildInstalledPane(), BorderLayout.CENTER);
        center.add(buildDownloadPane(), BorderLayout.EAST);
        root.add(center, BorderLayout.CENTER);
        root.add(buildFooter(), BorderLayout.SOUTH);

        setContentPane(root);
        GlassDialog.wrap(this);
        pack();
        setSize(new Dimension(Math.max(960, getWidth()), Math.max(570, getHeight())));
        // 小屏幕 / Windows 高缩放环境下强制夹进屏幕，否则下半部分（下载按钮）会跑到屏幕外
        UiScale.fitToScreen(this, 900, 540);

        searchField.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            @Override
            public void insertUpdate(javax.swing.event.DocumentEvent e) {
                applyFilter();
            }

            @Override
            public void removeUpdate(javax.swing.event.DocumentEvent e) {
                applyFilter();
            }

            @Override
            public void changedUpdate(javax.swing.event.DocumentEvent e) {
                applyFilter();
            }
        });
        filterCombo.addActionListener(e -> applyFilter());
        list.addListSelectionListener(e -> onSelection());
        deleteButton.addActionListener(e -> deleteSelected());
        refreshButton.addActionListener(e -> scanInstalled(null));
        instanceButton.addActionListener(e -> openInstanceSettings());
        verifyButton.addActionListener(e -> openVerify());
        installButton.addActionListener(e -> install());
        loaderCombo.addActionListener(e -> onLoaderChanged());
        versionTypeCombo.addActionListener(e -> {
            if (!remoteEntries.isEmpty()) {
                applyVersionFilter(plainVersion(config.getVersion()));
            }
        });
        optifineCheck.addActionListener(e -> onLoaderChanged());
        optifineCombo.addActionListener(e -> {
            // 选版本不需要重新查询，但保持安装按钮可用
            installButton.setEnabled(!busy && selectedMc() != null);
        });
        mcCombo.addActionListener(e -> onLoaderChanged());
        java.awt.Component editor = mcCombo.getEditor().getEditorComponent();
        if (editor instanceof JTextField) {
            ((JTextField) editor).getDocument().addDocumentListener(
                    new javax.swing.event.DocumentListener() {
                        @Override
                        public void insertUpdate(javax.swing.event.DocumentEvent e) {
                            installButton.setEnabled(!busy && selectedMc() != null);
                        }

                        @Override
                        public void removeUpdate(javax.swing.event.DocumentEvent e) {
                            installButton.setEnabled(!busy && selectedMc() != null);
                        }

                        @Override
                        public void changedUpdate(javax.swing.event.DocumentEvent e) {
                            installButton.setEnabled(!busy && selectedMc() != null);
                        }
                    });
        }
        loaderVersion.addItem(AUTO);
        installButton.setEnabled(false);

        scanInstalled(null);
        loadRemoteVersions();
    }

    // ---------------------------------------------------------------- 布局

    private JPanel buildInstalledPane() {
        JPanel p = new JPanel(new BorderLayout(0, 8));
        p.setOpaque(false);

        JPanel bar = new JPanel(new BorderLayout(8, 0));
        bar.setOpaque(false);
        searchField.setToolTipText("按版本名搜索");
        bar.add(searchField, BorderLayout.CENTER);
        Skin.styleCombo(filterCombo);
        filterCombo.setPreferredSize(new Dimension(128, 30));
        bar.add(filterCombo, BorderLayout.EAST);
        p.add(bar, BorderLayout.NORTH);

        Skin.styleList(list);
        list.setCellRenderer(new InstalledRenderer());
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        JScrollPane scroll = new JScrollPane(list);
        scroll.setBorder(BorderFactory.createLineBorder(Skin.LINE));
        scroll.setPreferredSize(new Dimension(540, 380));
        p.add(scroll, BorderLayout.CENTER);

        JPanel below = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        below.setOpaque(false);
        deleteButton.setEnabled(false);
        instanceButton.setEnabled(false);
        verifyButton.setEnabled(false);
        below.add(deleteButton);
        below.add(instanceButton);
        below.add(verifyButton);
        below.add(refreshButton);
        p.add(below, BorderLayout.SOUTH);
        return p;
    }

    private JPanel buildDownloadPane() {
        JPanel side = new JPanel(new GridBagLayout());
        side.setOpaque(false);
        side.setPreferredSize(new Dimension(330, 10));
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.insets = new Insets(0, 0, 5, 0);

        c.gridy = 0;
        side.add(Skin.strong("下载新版本", 13f), c);

        c.gridy = 1;
        c.insets = new Insets(8, 0, 2, 0);
        JPanel typeRow = new JPanel(new BorderLayout(6, 0));
        typeRow.setOpaque(false);
        typeRow.add(Skin.muted("Minecraft 版本", 10.5f), BorderLayout.WEST);
        Skin.styleCombo(versionTypeCombo);
        versionTypeCombo.setPreferredSize(new Dimension(150, 24));
        versionTypeCombo.setToolTipText("正式版 / 快照（含愚人节）/ 远古版（Beta、Alpha）");
        typeRow.add(versionTypeCombo, BorderLayout.EAST);
        side.add(typeRow, c);

        c.gridy = 2;
        c.insets = new Insets(0, 0, 2, 0);
        mcCombo.setEditable(true);
        Skin.styleCombo(mcCombo);
        mcCombo.setToolTipText("从在线清单选择，也可直接输入版本号");
        side.add(mcCombo, c);

        c.gridy = 3;
        c.insets = new Insets(0, 0, 6, 0);
        side.add(mcHint, c);

        c.gridy = 4;
        c.insets = new Insets(8, 0, 2, 0);
        side.add(Skin.muted("附加加载器（可选）", 10.5f), c);

        c.gridy = 5;
        c.insets = new Insets(0, 0, 4, 0);
        Skin.styleCombo(loaderCombo);
        side.add(loaderCombo, c);

        c.gridy = 6;
        c.insets = new Insets(0, 0, 2, 0);
        loaderVersion.setEnabled(false);
        Skin.styleCombo(loaderVersion);
        side.add(loaderVersion, c);

        c.gridy = 7;
        c.insets = new Insets(2, 0, 2, 0);
        optifineCheck.setOpaque(false);
        optifineCheck.setFont(Theme.font(Font.PLAIN, 11.5f));
        optifineCheck.setForeground(Skin.TEXT);
        optifineCheck.setToolTipText("与所选加载器同时安装：OptiFine 会作为模组放进独立实例的 mods/");
        side.add(optifineCheck, c);

        c.gridy = 8;
        c.insets = new Insets(0, 0, 2, 0);
        Skin.styleCombo(optifineCombo);
        optifineCombo.setVisible(false);
        side.add(optifineCombo, c);

        c.gridy = 9;
        c.insets = new Insets(0, 0, 6, 0);
        side.add(loaderHint, c);

        c.gridy = 10;
        c.insets = new Insets(8, 0, 0, 0);
        side.add(installButton, c);

        c.gridy = 11;
        c.weighty = 1;
        c.anchor = GridBagConstraints.NORTHWEST;
        c.insets = new Insets(12, 0, 0, 0);
        JLabel hint = Skin.muted("<html>安装时会先下载基础版本，再安装所选加载器。<br>"
                + "勾选 OptiFine 时：Forge/NeoForge 把 OptiFine 作为 coremod，"
                + "Fabric/Quilt 自动补装 OptiFabric，并生成独立实例。</html>", 10.5f);
        side.add(hint, c);
        return side;
    }

    private JPanel buildFooter() {
        JPanel p = new JPanel(new BorderLayout(12, 0));
        p.setOpaque(false);
        p.setPreferredSize(new Dimension(10, 46));

        JPanel left = new JPanel(new BorderLayout(0, 4));
        left.setOpaque(false);
        left.add(statusLabel, BorderLayout.NORTH);
        progressBar.setMaximum(100);
        progressBar.setValue(0);
        progressBar.setPreferredSize(new Dimension(10, 6));
        progressBar.setBorderPainted(false);
        progressBar.setForeground(Theme.ACCENT);
        progressBar.setBackground(new Color(0xE4, 0xDF, 0xD6));
        left.add(progressBar, BorderLayout.CENTER);
        p.add(left, BorderLayout.CENTER);

        cancelButton = Skin.button("取消下载", false);
        cancelButton.setEnabled(false);
        cancelButton.setToolTipText("中断当前下载/安装（已下载的部分会保留，下次续传）");
        cancelButton.addActionListener(e -> {
            cancel.set(true);
            cancelButton.setEnabled(false);
            setStatus("正在取消…");
            log("用户请求取消下载/安装");
        });
        JButton importButton = Skin.button("导入实例…", false);
        importButton.setToolTipText("深层扫描其它启动器（Prism/MultiMC/CurseForge/Modrinth/官方/HMCL）"
                + "的实例，把 mods/config 复用到当前游戏目录的版本里");
        importButton.addActionListener(e -> {
            try {
                String id = selectedVersion == null ? config.getVersion() : selectedVersion;
                new InstanceImportDialog(this, config, gameDir, id).setVisible(true);
            } catch (Throwable t) {
                log("打开导入面板失败：" + t);
            }
        });
        JButton renameButton = Skin.button("重命名实例文件夹…", false);
        renameButton.setToolTipText("只改实例文件夹名（不影响版本 ID / 启动），整合包实例同样适用");
        renameButton.addActionListener(e -> {
            String id = selectedVersion == null ? config.getVersion() : selectedVersion;
            if (id == null || id.isEmpty()) {
                new MessageDialog(this, "重命名失败", "请先选择一个版本", true).setVisible(true);
                return;
            }
            String current = com.forgottenmelody.mc.InstanceLayout.activeDir(gameDir, id,
                    config.getIsolation(), config.getInstanceDir(id)).getName();
            String input = javax.swing.JOptionPane.showInputDialog(this,
                    "新的实例文件夹名（版本 " + id + "）：", current);
            if (input == null || input.trim().isEmpty()) {
                return;
            }
            final String name = input.trim();
            Thread thread = new Thread(new Runnable() {
                @Override
                public void run() {
                    final java.util.List<String> notes = new java.util.ArrayList<String>();
                    final File result = com.forgottenmelody.mc.InstanceLayout.rename(gameDir, id, name,
                            config, new com.forgottenmelody.mc.InstanceLayout.Listener() {
                                @Override
                                public void log(String message) {
                                    notes.add(message);
                                }
                            });
                    final StringBuilder text = new StringBuilder();
                    for (String note : notes) {
                        text.append(note).append('\n');
                    }
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            if (result != null) {
                                text.append("\n新位置：")
                                        .append(com.forgottenmelody.mc.InstanceLayout.relative(gameDir, result));
                                log("实例文件夹已重命名为：" + result.getName());
                            }
                            new MessageDialog(VersionsDialog.this,
                                    result == null ? "重命名失败" : "已重命名实例文件夹",
                                    text.toString(), result == null).setVisible(true);
                        }
                    });
                }
            }, "rename-instance");
            thread.setDaemon(true);
            thread.start();
        });
        JButton script = Skin.button("生成启动脚本…", false);
        script.setToolTipText("把当前版本的启动命令导出成 .bat / .sh，双击即可直接进游戏");
        script.addActionListener(e -> generateLaunchScript());
        JButton close = Skin.button("关闭", false);
        close.addActionListener(e -> dispose());
        JPanel closeRow = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        closeRow.setOpaque(false);
        closeRow.add(cancelButton);
        closeRow.add(importButton);
        closeRow.add(renameButton);
        closeRow.add(script);
        closeRow.add(close);
        p.add(closeRow, BorderLayout.EAST);
        return p;
    }

    /** 生成启动脚本：用当前选中的版本 + 当前账户，命令与启动器实际启动一致。 */
    private void generateLaunchScript() {
        String id = selectedVersion == null || selectedVersion.trim().isEmpty()
                ? (list.getSelectedValue() == null ? config.getVersion() : list.getSelectedValue())
                : selectedVersion;
        if (id == null || id.trim().isEmpty()) {
            new MessageDialog(this, "提示", "请先在左侧选择一个已安装的版本。", false).setVisible(true);
            return;
        }
        File json = new File(new File(new File(gameDir, "versions"), id), id + ".json");
        if (!json.isFile()) {
            new MessageDialog(this, "提示",
                    "该版本尚未完成安装（缺少版本 JSON）：\n" + id
                            + "\n\n请先「校验/修复」或重新下载。", true).setVisible(true);
            return;
        }
        new LaunchScriptDialog(this, config, gameDir, id,
                accounts == null ? null : accounts.selected()).setVisible(true);
    }

    // ---------------------------------------------------------------- 已安装版本

    private void scanInstalled(String select) {
        MinecraftLauncher.VersionScan scan = MinecraftLauncher.scanVersionIndex(gameDir);
        List<String> installed = scan.installedIds();
        List<String> broken = scan.incompleteIds();
        log("版本列表：" + installed.size() + " 个已安装（" + scan.source + " "
                + scan.elapsedMs + " ms）");
        incomplete.clear();
        incomplete.addAll(broken);
        installedModel.clear();
        for (String id : installed) {
            installedModel.addElement(id);
        }
        for (String id : broken) {
            if (!installedModel.contains(id)) {
                installedModel.addElement(id);
            }
        }
        if (broken.isEmpty()) {
            countLabel.setText(installed.size() + " 个已安装版本");
        } else {
            countLabel.setText(installed.size() + " 个已安装 · " + broken.size() + " 个待修复");
        }
        applyFilter();
        if (select != null) {
            for (int i = 0; i < installedModel.size(); i++) {
                if (installedModel.get(i).equals(select)) {
                    list.setSelectedIndex(i);
                    list.ensureIndexIsVisible(i);
                    break;
                }
            }
            selectedVersion = incomplete.contains(select) ? selectedVersion : select;
            statusLabel.setText(incomplete.contains(select)
                    ? select + " · 未完成安装，可点「校验/修复」补齐"
                    : "已安装：" + select);
        } else if (installed.isEmpty() && broken.isEmpty()) {
            statusLabel.setText("还没有安装任何版本，可在右侧下载");
        } else if (installed.isEmpty()) {
            statusLabel.setText("有 " + broken.size() + " 个版本未完成安装，点「校验/修复」补齐");
        } else if (!broken.isEmpty()) {
            statusLabel.setText("已安装 " + installed.size() + " 个 · "
                    + broken.size() + " 个待修复");
        } else if (installedModel.size() > 0 && list.getSelectedIndex() < 0) {
            statusLabel.setText("已安装 " + installed.size() + " 个版本");
        }
        if (busy) {
            list.setEnabled(false);
        }
    }

    private void applyFilter() {
        String text = searchField.getText().trim().toLowerCase();
        String filter = String.valueOf(filterCombo.getSelectedItem());
        String keep = list.getSelectedValue();
        List<String> source = new ArrayList<String>();
        for (int i = 0; i < installedModel.size(); i++) {
            source.add(installedModel.get(i));
        }
        installedModel.clear();
        for (String id : source) {
            if (!text.isEmpty() && !id.toLowerCase().contains(text)) {
                continue;
            }
            if (!ALL.equals(filter) && !filter.equals(tagOf(id))) {
                continue;
            }
            installedModel.addElement(id);
        }
        if (keep != null) {
            for (int i = 0; i < installedModel.size(); i++) {
                if (installedModel.get(i).equals(keep)) {
                    list.setSelectedIndex(i);
                    break;
                }
            }
        }
        if (installedModel.isEmpty() && !source.isEmpty()) {
            statusLabel.setText("没有符合筛选条件的已安装版本");
        }
        onSelection();
    }

    private void onSelection() {
        String id = list.getSelectedValue();
        boolean selected = id != null && !busy;
        boolean broken = id != null && incomplete.contains(id);
        deleteButton.setEnabled(selected);
        instanceButton.setEnabled(selected && !broken);
        verifyButton.setEnabled(selected);
        if (id != null) {
            if (broken) {
                statusLabel.setText(id + " · 未完成安装（缺少版本 JSON），点「校验/修复」补齐");
            } else {
                statusLabel.setText(id + " · 已安装（" + tagOf(id) + "）");
            }
            if (!busy && !broken) {
                selectedVersion = id;
            }
        }
    }

    private String tagOf(String id) {
        if (incomplete.contains(id)) {
            return "未完成安装";
        }
        String lower = id.toLowerCase();
        if (lower.contains("neoforge")) {
            return "NeoForge";
        }
        if (lower.contains("forge")) {
            return "Forge";
        }
        if (lower.contains("quilt")) {
            return "Quilt";
        }
        if (lower.contains("fabric")) {
            return "Fabric";
        }
        if (lower.contains("optifine")) {
            return "OptiFine";
        }
        return "原版";
    }

    private void deleteSelected() {
        String id = list.getSelectedValue();
        if (id == null || busy) {
            return;
        }
        File dir = new File(new File(gameDir, "versions"), id);
        if (!dir.isDirectory()) {
            scanInstalled(null);
            return;
        }
        if (deleteTree(dir)) {
            changed = true;
            selectedVersion = null;
            statusLabel.setText("已删除：" + id);
            scanInstalled(null);
        } else {
            new MessageDialog(this, "删除失败",
                    "无法删除目录（可能仍被游戏占用）：" + dir.getAbsolutePath(), true)
                    .setVisible(true);
        }
    }

    private static boolean deleteTree(File file) {
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                if (!deleteTree(child)) {
                    return false;
                }
            }
        }
        return file.delete();
    }

    // ---------------------------------------------------------------- 在线版本 / 加载器

    private void loadRemoteVersions() {
        final int token = ++remoteToken;
        mcCombo.removeAllItems();
        mcCombo.addItem("正在获取在线版本…");
        mcCombo.setEnabled(false);
        mcHint.setText("从下载源读取正式版清单…");
        // 网络卡住时不要把用户永久锁在“正在获取”状态。
        javax.swing.Timer watchdog = new javax.swing.Timer(12000, e -> {
            if (token != remoteToken || mcCombo.isEnabled()) {
                return;
            }
            remoteToken++;
            mcCombo.removeAllItems();
            mcCombo.getEditor().setItem("");
            mcCombo.setEnabled(true);
            mcHint.setText("在线清单读取超时，可直接输入版本号");
            onLoaderChanged();
        });
        watchdog.setRepeats(false);
        watchdog.start();
        final DownloadSource wanted = config.source();
        new Thread(new Runnable() {
            @Override
            public void run() {
                DownloadSource used = wanted;
                List<VersionManifest.Entry> entries = null;
                String error = null;
                for (DownloadSource s : new DownloadSource[]{wanted, otherSource(wanted)}) {
                    if (s == null) {
                        continue;
                    }
                    try {
                        entries = VersionManifest.fetch(true, s);
                        used = s;
                        break;
                    } catch (Exception ex) {
                        error = s.name + "：" + brief(ex.getMessage());
                    }
                }
                final List<VersionManifest.Entry> fetched = entries;
                final DownloadSource usedSource = used;
                final String fail = error;
                SwingUtilities.invokeLater(() -> {
                    if (token != remoteToken) {
                        return;
                    }
                    remoteEntries.clear();
                    if (fetched != null) {
                        remoteEntries.addAll(fetched);
                    }
                    remoteSource = usedSource;
                    remoteFail = fail;
                    applyVersionFilter(config.getVersion());
                    mcCombo.setEnabled(true);
                    remoteToken++;
                    onLoaderChanged();
                });
            }
        }, "versions-remote").start();
    }

    /** 当前生效的在线来源（用于提示文案）。 */
    private DownloadSource remoteSource = DownloadSources.OFFICIAL;
    private String remoteFail;

    /** 按「版本类型」下拉过滤在线清单（纯本地操作，切类型不用重新联网）。 */
    private void applyVersionFilter(String prefer) {
        if (remoteEntries.isEmpty()) {
            remote.clear();
            mcCombo.removeAllItems();
            mcHint.setText(remoteFail == null ? "无法获取在线版本，可手动输入版本号"
                    : "在线清单获取失败，可手动输入版本号");
            return;
        }
        String type = String.valueOf(versionTypeCombo.getSelectedItem());
        remote.clear();
        mcCombo.removeAllItems();
        int releases = 0;
        int snapshots = 0;
        int ancient = 0;
        int fools = 0;
        for (VersionManifest.Entry e : remoteEntries) {
            boolean isAncient = "old_beta".equals(e.type) || "old_alpha".equals(e.type);
            boolean isFools = VersionManifest.isAprilFools(e.id);
            if ("release".equals(e.type)) {
                releases++;
            } else if (isAncient) {
                ancient++;
            } else {
                snapshots++;
            }
            if (isFools) {
                fools++;
            }
            boolean keep;
            if ("正式版".equals(type)) {
                keep = "release".equals(e.type);
            } else if ("快照（含愚人节）".equals(type)) {
                keep = "snapshot".equals(e.type);
            } else if ("愚人节版".equals(type)) {
                keep = isFools;
            } else if ("远古版 (Beta/Alpha)".equals(type)) {
                keep = isAncient;
            } else {
                keep = true;
            }
            if (keep) {
                remote.add(e.id);
                mcCombo.addItem(e.id);
            }
        }
        String want = plainVersion(prefer);
        int index = want == null ? -1 : remote.indexOf(want);
        if (index >= 0) {
            mcCombo.setSelectedIndex(index);
        }
        mcHint.setText("正式版 " + releases + " · 快照 " + snapshots + "（愚人节 " + fools + "）"
                + " · 远古 " + ancient + " · " + remoteSource.name
                + (remote.isEmpty() ? "（当前筛选为空）" : ""));
    }

    /** 从已安装的加载器版本名中反推出基础 Minecraft 版本。 */
    private static String plainVersion(String id) {
        if (id == null || id.isEmpty()) {
            return null;
        }
        String lower = id.toLowerCase();
        for (String marker : new String[]{"-forge-", "-neoforge-"}) {
            int at = lower.indexOf(marker);
            if (at > 0) {
                return id.substring(0, at);
            }
        }
        for (String marker : new String[]{"fabric-loader-", "quilt-loader-"}) {
            if (lower.startsWith(marker)) {
                String rest = id.substring(marker.length());
                String[] parts = rest.split("-");
                // 兼容重复安装产生的副本：fabric-loader-<ver>-<mc>-2
                if (parts.length >= 3 && parts[parts.length - 1].matches("\\d+")) {
                    rest = rest.substring(0, rest.length() - parts[parts.length - 1].length() - 1);
                }
                int dash = rest.lastIndexOf('-');
                if (dash > 0) {
                    return rest.substring(dash + 1);
                }
            }
        }
        if (id.matches("\\d+\\.\\d+(\\.\\d+)?.*")) {
            int dash = id.indexOf('-');
            return dash > 0 ? id.substring(0, dash) : id;
        }
        return null;
    }

    private void onLoaderChanged() {
        loaderVersion.removeAllItems();
        loaderVersion.addItem(AUTO);
        final String mc = selectedMc();
        final ModLoaders.Type type = selectedType();
        final boolean optifine = withOptiFine();
        boolean hasLoader = type != null;
        loaderVersion.setVisible(hasLoader);
        optifineCombo.setVisible(optifine);
        installButton.setEnabled((hasLoader || optifine) ? mc != null && !busy
                : mc != null && !busy);
        if (installButton.isEnabled()) {
            installButton.setText((hasLoader || optifine) ? "下载并安装" : "下载并安装");
        }
        if (loaderVersion.getParent() != null) {
            loaderVersion.getParent().revalidate();
        }
        if (!hasLoader && !optifine) {
            loaderVersion.setEnabled(false);
            loaderVersion.setSelectedItem(AUTO);
            loaderHint.setText("不安装加载器，只下载原版。");
            return;
        }
        if (mc == null) {
            loaderVersion.setEnabled(false);
            loaderHint.setText("请先选择 Minecraft 版本。");
            installButton.setEnabled(false);
            return;
        }
        loaderVersion.setEnabled(hasLoader);
        final int token = ++queryToken;

        if (optifine) {
            optifineCombo.removeAllItems();
            optifineCombo.addItem(AUTO);
            loaderHint.setText("正在查询 OptiFine 版本…");
            new Thread(new Runnable() {
                @Override
                public void run() {
                    List<OptiFine.Release> releases;
                    String error = null;
                    try {
                        releases = OptiFine.releases(mc);
                    } catch (Exception ex) {
                        releases = new ArrayList<OptiFine.Release>();
                        error = brief(ex.getMessage());
                    }
                    final List<OptiFine.Release> result = releases;
                    final String fail = error;
                    SwingUtilities.invokeLater(() -> {
                        if (token != queryToken) {
                            return;
                        }
                        optiReleases.clear();
                        optiReleases.addAll(result);
                        optifineCombo.removeAllItems();
                        optifineCombo.addItem(AUTO);
                        for (int i = result.size() - 1; i >= 0; i--) {
                            optifineCombo.addItem(result.get(i).label());
                        }
                        if (!result.isEmpty()) {
                            OptiFine.Release latest = OptiFine.latestStable(result);
                            loaderHint.setText("OptiFine（BMCLAPI 镜像）· " + result.size()
                                    + " 个版本"
                                    + (latest == null ? "" : "，最新稳定版 " + latest.label()));
                        } else {
                            loaderHint.setText(fail == null
                                    ? "OptiFine 没有适配 " + mc + " 的版本"
                                    : "查询失败：" + fail);
                        }
                    });
                }
            }, "optifine-versions").start();
            return;
        }

        if (!hasLoader) {
            return;
        }
        loaderHint.setText("正在查询 " + type.displayName + " 版本…");
        final DownloadSource source = config.source();
        new Thread(new Runnable() {
            @Override
            public void run() {
                List<String> versions;
                String error = null;
                try {
                    versions = ModLoaders.loaderVersions(type, mc, source);
                } catch (Exception ex) {
                    versions = new ArrayList<String>();
                    error = brief(ex.getMessage());
                }
                final List<String> result = versions;
                final String fail = error;
                SwingUtilities.invokeLater(() -> {
                    if (token != queryToken) {
                        return;
                    }
                    loaderVersion.removeAllItems();
                    loaderVersion.addItem(AUTO);
                    if (!result.isEmpty()) {
                        for (String v : result) {
                            loaderVersion.addItem(v);
                        }
                        loaderHint.setText(type.displayName + " · " + result.size()
                                + " 个可用版本，默认取最新");
                    } else {
                        loaderHint.setText(fail == null
                                ? type.displayName + " 没有适配 " + mc + " 的版本"
                                : "查询失败：" + fail);
                    }
                });
            }
        }, "loader-versions").start();
    }

    private String selectedMc() {
        Object item = mcCombo.getSelectedItem();
        if (item == null) {
            return null;
        }
        String s = String.valueOf(item).trim();
        if (s.isEmpty() || s.startsWith("正在") || s.startsWith("（")) {
            return null;
        }
        return s;
    }

    private String selectedLoaderName() {
        Object item = loaderCombo.getSelectedItem();
        return item == null ? VANILLA : String.valueOf(item);
    }

    private boolean withOptiFine() {
        return optifineCheck.isSelected();
    }

    private ModLoaders.Type selectedType() {
        String kind = selectedLoaderName();
        if ("Fabric".equals(kind)) {
            return ModLoaders.Type.FABRIC;
        }
        if ("Quilt".equals(kind)) {
            return ModLoaders.Type.QUILT;
        }
        if ("Forge".equals(kind)) {
            return ModLoaders.Type.FORGE;
        }
        if ("NeoForge".equals(kind)) {
            return ModLoaders.Type.NEOFORGE;
        }
        return null;
    }

    /** 校验已安装版本是否损坏，并提供修复。 */
    private void openVerify() {
        String id = list.getSelectedValue();
        if (id == null) {
            return;
        }
        VerifyDialog dialog = new VerifyDialog(this, config, gameDir, id);
        dialog.setVisible(true);
        if (dialog.isChanged()) {
            // 修复可能补齐了缺失的版本 JSON，重新扫描后才能启动。
            changed = true;
            scanInstalled(id);
        }
    }

    private void openInstanceSettings() {
        String id = list.getSelectedValue();
        if (id == null) {
            return;
        }
        VersionSettingsDialog dialog = new VersionSettingsDialog(this, config, gameDir, id);
        dialog.setVisible(true);
        if (dialog.isChanged()) {
            statusLabel.setText(id + " · 已保存 Java 设置");
        }
    }

    // ---------------------------------------------------------------- 安装

    private void install() {
        if (busy) {
            return;
        }
        final String mc = selectedMc();
        if (mc == null) {
            new MessageDialog(this, "提示", "请先选择 Minecraft 版本。", false).setVisible(true);
            return;
        }
        final ModLoaders.Type type = selectedType();
        final boolean optifine = withOptiFine();
        String chosen = String.valueOf(loaderVersion.getSelectedItem()).trim();
        final String loader = type == null || chosen.startsWith("（") ? "" : chosen;
        String optiChosen = String.valueOf(optifineCombo.getSelectedItem()).trim();
        final OptiFine.Release optifineRelease = optifine && !optiChosen.startsWith("（")
                ? OptiFine.byLabel(optiReleases, optiChosen) : null;

        final MinecraftLauncher.Config cfg = new MinecraftLauncher.Config();
        cfg.gameDir = gameDir;
        cfg.versionId = mc;
        cfg.versionType = config.getVersionType();
        cfg.memoryMB = config.getMemoryMb();
        cfg.segments = config.getSegmentCount();
        cfg.source = config.source();
        cfg.reuseDirs = config.getReuseDirs();
        cfg.strictVerify = config.getStrictVerify();
        cfg.extraJvmArgs = config.getInstanceJvmArgs(mc);
        Account account = accounts.selected();
        cfg.auth = account == null ? null : account.toAuthResult();

        final HttpUtil.CancelCheck cancelCheck = new HttpUtil.CancelCheck() {
            @Override
            public boolean isCancelled() {
                return cancel.get();
            }
        };
        cancel.set(false);
        setBusy(true, "正在准备 " + mc + " …");
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    // Java 探测（可能起子进程）放到工作线程，避免点「安装」时界面卡顿。
                    int required = Compatibility.requiredJava(gameDir, mc);
                    JavaRuntime installerJava = JavaRuntime.forVersion(config.getJavaPath(), required);
                    cfg.javaPath = installerJava == null ? config.getJavaPath() : installerJava.path;
                    cfg.java64 = installerJava == null || installerJava.x64;
                    // 原版重复安装：已存在同名版本时创建一个继承它的别名版本
                    // （只写几行 JSON，不复制客户端 jar），从而实现多份独立实例。
                    java.util.Set<String> beforeIds = Paths.versionIds(gameDir);
                    String prepareId = mc;
                    if (type == null && !optifine) {
                        File baseJson = new File(new File(new File(gameDir, "versions"), mc),
                                mc + ".json");
                        if (baseJson.isFile()) {
                            prepareId = Paths.createAlias(gameDir, mc);
                            log("原版 " + mc + " 已存在，已创建独立副本：" + prepareId);
                        }
                    }
                    cfg.versionId = prepareId;
                    MinecraftLauncher.prepare(cfg, new MinecraftLauncher.Listener() {
                        @Override
                        public void onLog(String line) {
                            log(line);
                        }

                        @Override
                        public void onStatus(String status) {
                            setStatus(status);
                        }

                        @Override
                        public void onProgress(long done, long total) {
                            setProgress(done, total);
                        }
                    }, cancelCheck);

                    String finalId = prepareId;
                    OptiFine.Listener optiListener = new OptiFine.Listener() {
                        @Override
                        public void onLog(String line) {
                            log(line);
                        }

                        @Override
                        public void onStatus(String status) {
                            setStatus(status);
                        }

                        @Override
                        public void onProgress(long done, long total) {
                            setProgress(done, total);
                        }
                    };
                    if (type != null && optifine) {
                        // 加载器 + OptiFine：装成独立实例（OptiFine 作为模组放进 mods/）
                        setStatus("正在安装 " + type.displayName + " + OptiFine …");
                        OptiFine.Result result = OptiFine.installWithLoader(gameDir, mc,
                                optifineRelease, type, loader, cfg.javaPath,
                                config.getSegmentCount(),
                                config.source(),
                                optiListener, cancelCheck);
                        finalId = result.versionId;
                        if (result.instanceDir != null) {
                            String path = result.instanceDir.getAbsolutePath();
                            String base = gameDir.getAbsolutePath();
                            if (path.startsWith(base + File.separator)) {
                                path = path.substring(base.length() + 1);
                            }
                            config.setInstanceDir(finalId, path);
                        }
                    } else if (type != null) {
                        setStatus("正在安装 " + type.displayName + " " + loader + " …");
                        ModLoaders.Result result = ModLoaders.install(type, mc, loader, gameDir,
                                cfg.javaPath, config.getSegmentCount(),
                                new ModLoaders.Listener() {
                                    @Override
                                    public void onLog(String line) {
                                        log(line);
                                    }

                                    @Override
                                    public void onStatus(String status) {
                                        setStatus(status);
                                    }

                                    @Override
                                    public void onProgress(long done, long total) {
                                        setProgress(done, total);
                                    }
                                }, cancelCheck, config.source());
                        finalId = result.versionId;
                    } else if (optifine) {
                        setStatus("正在安装 OptiFine…");
                        OptiFine.Result result = OptiFine.install(gameDir, mc, optifineRelease,
                                cfg.javaPath, optiListener, cancelCheck);
                        finalId = result.versionId;
                    }

                    // 把本次新增的「基版 / 加载器版本」标记为中间版本：
                    // 列表里只保留最终安装的那个版本，避免一次下载冒出多个条目。
                    for (String id : Paths.versionIds(gameDir)) {
                        if (!id.equals(finalId) && !beforeIds.contains(id)) {
                            Paths.markIntermediate(gameDir, id);
                            log("已隐藏中间版本（文件保留）：" + id);
                        }
                    }
                    final String installed = finalId;
                    changed = true;
                    selectedVersion = installed;
                    config.setVersion(installed);
                    config.save();
                    SwingUtilities.invokeLater(() -> {
                        setBusy(false, "已安装：" + installed);
                        progressBar.setValue(100);
                        scanInstalled(installed);
                    });
                } catch (final Exception ex) {
                    final boolean wasCancelled = cancel.get();
                    SwingUtilities.invokeLater(() -> {
                        setBusy(false, wasCancelled ? "已取消安装" : "安装失败：" + brief(ex.getMessage()));
                        if (!wasCancelled) {
                            new MessageDialog(VersionsDialog.this, "安装失败", ex.getMessage(), true)
                                    .setVisible(true);
                        }
                    });
                }
            }
        }, "version-install").start();
    }

    // ---------------------------------------------------------------- 状态

    private final List<String> logs = new ArrayList<String>();

    private void log(String line) {
        synchronized (logs) {
            logs.add(line);
            if (logs.size() > 200) {
                logs.remove(0);
            }
        }
    }

    private void setBusy(final boolean value, final String text) {
        busy = value;
        if (value) {
            // 重置测速窗口，避免把上一次下载的速度算进来
            maxProgressSeen = 0;
            speedLastAt = 0;
            speedLastBytes = 0;
            speedText = "";
            etaText = "";
        }
        SwingUtilities.invokeLater(() -> {
            if (cancelButton != null) {
                cancelButton.setEnabled(value);
                if (!value) {
                    cancelButton.setText("取消下载");
                }
            }
            list.setEnabled(!value);
            deleteButton.setEnabled(!value && list.getSelectedValue() != null);
            refreshButton.setEnabled(!value);
            boolean hasLoader = selectedType() != null;
            boolean optifine = withOptiFine();
            installButton.setEnabled(!value && selectedMc() != null);
            loaderCombo.setEnabled(!value);
            mcCombo.setEnabled(!value);
            optifineCheck.setEnabled(!value);
            instanceButton.setEnabled(!value && list.getSelectedValue() != null);
            verifyButton.setEnabled(!value && list.getSelectedValue() != null);
            loaderVersion.setEnabled(!value && hasLoader);
            loaderVersion.setVisible(hasLoader);
            optifineCombo.setEnabled(!value && optifine);
            optifineCombo.setVisible(optifine);
            if (value) {
                progressBar.setValue(0);
            }
            statusLabel.setText(text);
            statusLabel.setForeground(value ? Skin.MUTED : new Color(0x4E, 0x7B, 0x45));
        });
    }

    private void setStatus(final String text) {
        SwingUtilities.invokeLater(() -> statusLabel.setText(text));
    }

    /** 已展示过的最大进度（防止多进程/回退链路让进度条倒退）。 */
    private long maxProgressSeen;

    private void setProgress(final long done, final long total) {
        if (total <= 0) {
            return;
        }
        if (done < maxProgressSeen && done < total) {
            return;   // 进度只增不减
        }
        maxProgressSeen = Math.max(maxProgressSeen, done);
        final int pct = (int) Math.max(0, Math.min(100, done * 100 / total));
        long now = System.currentTimeMillis();
        long deltaBytes = done - speedLastBytes;
        long deltaMs = now - speedLastAt;
        if (speedLastAt == 0 || deltaMs >= 700) {
            if (deltaMs > 0 && deltaBytes >= 0) {
                double bytesPerSec = deltaBytes * 1000.0 / deltaMs;
                speedText = formatSpeed(bytesPerSec);
                etaText = bytesPerSec > 1024
                        ? formatEta((long) ((total - done) / bytesPerSec)) : "";
            }
            speedLastBytes = done;
            speedLastAt = now;
        }
        final String speed = speedText;
        final String eta = etaText;
        SwingUtilities.invokeLater(() -> {
            progressBar.setValue(pct);
            progressBar.setString(pct + "%");
            if (!busy) {
                return;
            }
            statusLabel.setText("下载中 " + formatBytes(done) + " / " + formatBytes(total)
                    + (speed.isEmpty() ? "" : " · " + speed)
                    + (eta.isEmpty() ? "" : " · 剩余 " + eta));
        });
    }

    private long speedLastBytes;
    private long speedLastAt;
    private String speedText = "";
    private String etaText = "";

    private static String formatBytes(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        double kb = bytes / 1024.0;
        if (kb < 1024) {
            return String.format("%.0f KB", kb);
        }
        double mb = kb / 1024.0;
        if (mb < 1024) {
            return String.format("%.1f MB", mb);
        }
        return String.format("%.2f GB", mb / 1024.0);
    }

    private static String formatSpeed(double bytesPerSec) {
        if (bytesPerSec < 1024) {
            return String.format("%.0f B/s", bytesPerSec);
        }
        if (bytesPerSec < 1024 * 1024) {
            return String.format("%.0f KB/s", bytesPerSec / 1024.0);
        }
        return String.format("%.2f MB/s", bytesPerSec / 1048576.0);
    }

    private static String formatEta(long seconds) {
        if (seconds <= 0 || seconds > 36000) {
            return "";
        }
        if (seconds < 60) {
            return seconds + "s";
        }
        if (seconds < 3600) {
            return (seconds / 60) + "m" + (seconds % 60) + "s";
        }
        return (seconds / 3600) + "h" + ((seconds % 3600) / 60) + "m";
    }

    private static String brief(String msg) {
        if (msg == null) {
            return "";
        }
        String s = msg.replace('\n', ' ').trim();
        return s.length() > 100 ? s.substring(0, 100) + "…" : s;
    }

    private static DownloadSource otherSource(DownloadSource current) {
        for (DownloadSource s : DownloadSources.all()) {
            if (s != current) {
                return s;
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- 结果

    public boolean isChanged() {
        return changed;
    }

    public String getSelectedVersion() {
        return selectedVersion;
    }

    /** 已安装版本行：版本名 + 加载器标签。 */
    private final class InstalledRenderer extends JPanel implements javax.swing.ListCellRenderer<String> {
        private final JLabel name = new JLabel();
        private final JLabel tag = new JLabel();

        InstalledRenderer() {
            super(new BorderLayout());
            setOpaque(true);
            name.setFont(Theme.font(Font.BOLD, 12.5f));
            tag.setFont(Theme.font(Font.PLAIN, 10f));
            tag.setHorizontalAlignment(JLabel.RIGHT);
            tag.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 8));
            add(name, BorderLayout.WEST);
            add(tag, BorderLayout.EAST);
            setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 0));
        }

        @Override
        public Component getListCellRendererComponent(JList<? extends String> list, String value,
                                                      int index, boolean selected,
                                                      boolean cellHasFocus) {
            boolean broken = value != null && incomplete.contains(value);
            String kind = broken ? "未完成安装" : tagOf(value);
            name.setText(broken ? "（未完成）" + value : value);
            name.setForeground(broken ? Theme.STATUS_ERROR : Skin.TEXT);
            tag.setText(kind);
            tag.setForeground(broken ? Theme.STATUS_ERROR
                    : "原版".equals(kind) ? Skin.MUTED : Theme.ACCENT_DARK);
            setBackground(selected ? new Color(0xEF, 0xE2, 0xD8) : Skin.FIELD);
            return this;
        }
    }
}
