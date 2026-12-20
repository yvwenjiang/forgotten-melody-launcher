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
import com.forgottenmelody.mc.DownloadSource;
import com.forgottenmelody.mc.DownloadSources;
import com.forgottenmelody.mc.Isolation;
import com.forgottenmelody.mc.JavaRuntime;
import com.forgottenmelody.mc.MinecraftLauncher;

import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTextField;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.io.File;

/**
 * 2014 界面里的「设置」卡片：原启动设置 + 账号管理 + 换新启动器。
 *
 * <p>所有字段直接读写 {@link ConfigStore}，保存后让隐藏的现代主界面重新加载，
 * 因此两套界面共享同一份配置。
 */
final class RetroSettingsPanel extends JPanel {

    private static final Color CARD_BG = new Color(0xF7, 0xF5, 0xF0);
    private static final Color TEXT = new Color(0x33, 0x30, 0x2C);
    private static final Color MUTED = new Color(0x74, 0x6E, 0x66);

    private final MainFrame modern;
    private final RetroFrame frame;
    private final ConfigStore config;

    private final JTextField dirField;
    private final JComboBox<JavaRuntime> javaCombo = new JComboBox<JavaRuntime>();
    private final JSpinner memorySpinner;
    private final JComboBox<DownloadSource> sourceCombo = new JComboBox<DownloadSource>();
    private final JSpinner segmentSpinner;
    private final JComboBox<String> isolationCombo = new JComboBox<String>(new String[]{
            Isolation.label(Isolation.FULL), Isolation.label(Isolation.VERSION),
            Isolation.label(Isolation.OFF)});
    private final JComboBox<String> scaleCombo = new JComboBox<String>(
            new String[]{"自动", "100%", "125%", "150%", "175%", "200%"});
    private final JTextField cfKeyField;
    private JTextField cfBaseField;
    private final javax.swing.JCheckBox serviceBox =
            new javax.swing.JCheckBox("启用本地服务（JSON-RPC）");
    private final javax.swing.JCheckBox pluginBox =
            new javax.swing.JCheckBox("启用 Python 插件系统");
    private final DefaultListModel<Account> accountModel = new DefaultListModel<Account>();
    private final JList<Account> accountList = new JList<Account>(accountModel);

    RetroSettingsPanel(MainFrame modern, RetroFrame frame) {
        super(new BorderLayout(0, 10));
        this.modern = modern;
        this.frame = frame;
        this.config = modern.configStore();

        setOpaque(true);
        setBackground(CARD_BG);
        setBorder(BorderFactory.createEmptyBorder(16, 20, 14, 20));
        setPreferredSize(new Dimension(720, 560));

        JLabel title = Theme.label("启动设置", Theme.font(Font.BOLD, 18f), TEXT);
        JLabel subtitle = Theme.label("2014 界面 · 与新版共用同一份配置", Theme.font(Font.PLAIN, 11f), MUTED);
        JPanel head = new JPanel(new BorderLayout(0, 2));
        head.setOpaque(false);
        head.add(title, BorderLayout.NORTH);
        head.add(subtitle, BorderLayout.CENTER);
        add(head, BorderLayout.NORTH);

        dirField = Skin.field(config.getGameDir());
        memorySpinner = new JSpinner(new SpinnerNumberModel(config.getMemoryMb(), 512, 32768, 512));
        segmentSpinner = new JSpinner(new SpinnerNumberModel(config.getSegmentCount(), 1, 32, 1));
        cfKeyField = Skin.field(config.getCurseForgeKey());
        cfKeyField.setToolTipText("留空 = 用内置公共 Key；填「-」= 不发 Key");
        cfBaseField = Skin.field(config.getCurseForgeBase());
        cfBaseField.setToolTipText("留空 = MCIM 镜像（默认），失败自动回退官方 API");
        for (DownloadSource s : DownloadSources.all()) {
            sourceCombo.addItem(s);
            if (s.id.equals(config.getDownloadSource())) {
                sourceCombo.setSelectedItem(s);
            }
        }
        sourceCombo.setRenderer(new javax.swing.DefaultListCellRenderer() {
            @Override
            public java.awt.Component getListCellRendererComponent(JList<?> list, Object value,
                                                                   int index, boolean sel, boolean focus) {
                super.getListCellRendererComponent(list, value, index, sel, focus);
                setText(value instanceof DownloadSource ? ((DownloadSource) value).name : "");
                return this;
            }
        });
        isolationCombo.setSelectedItem(Isolation.label(config.getIsolation()));
        scaleCombo.setSelectedItem(scaleLabel(config.getUiScale()));
        reloadJava();

        JPanel form = new JPanel(new GridBagLayout());
        form.setOpaque(false);
        int row = 0;
        row = addRow(form, row, "游戏目录", dirField, browse(dirField, true));
        JPanel javaActions = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 4, 0));
        javaActions.setOpaque(false);
        javaActions.add(reloadJavaButton());
        JButton javaManage = Skin.button("Java 管理…", false);
        javaManage.setToolTipText("多版本 Java 下载面板（Adoptium / Mojang 运行时）");
        javaManage.addActionListener(e -> {
            new JavaDialog(javax.swing.SwingUtilities.getWindowAncestor(this), config)
                    .setVisible(true);
            reloadJava();
        });
        javaActions.add(javaManage);
        row = addRow(form, row, "Java 运行时", javaCombo, javaActions);
        row = addRow(form, row, "分配内存 (MB)", memorySpinner, null);
        row = addRow(form, row, "下载源", sourceCombo, null);
        row = addRow(form, row, "分段并发", segmentSpinner, null);
        row = addRow(form, row, "版本隔离", isolationCombo, null);
        row = addRow(form, row, "界面缩放", scaleCombo, null);
        row = addRow(form, row, "CurseForge Key", cfKeyField, null);
        row = addRow(form, row, "CF 加速地址", cfBaseField, null);

        // 附加模块（白皮书第 6 章）：默认关闭，勾选后即时生效
        serviceBox.setOpaque(false);
        serviceBox.setFont(com.forgottenmelody.ui.Theme.font(java.awt.Font.PLAIN, 10.5f));
        serviceBox.setSelected(config.getCoreServiceEnabled());
        serviceBox.setToolTipText("127.0.0.1 上的 JSON-RPC 服务，供 Python/Node 调用核心");
        pluginBox.setOpaque(false);
        pluginBox.setFont(com.forgottenmelody.ui.Theme.font(java.awt.Font.PLAIN, 10.5f));
        pluginBox.setSelected(config.getPluginSystemEnabled());
        pluginBox.setToolTipText("plugins/ 目录下的 Python 插件（独立进程运行）");
        JPanel modules = new JPanel(new java.awt.GridLayout(0, 1, 0, 2));
        modules.setOpaque(false);
        modules.add(serviceBox);
        modules.add(pluginBox);
        JButton plugins = Skin.button("插件管理与商店…", false);
        plugins.addActionListener(e -> new PluginsDialog(javax.swing.SwingUtilities.getWindowAncestor(this), config).setVisible(true));
        modules.add(plugins);
        row = addRow(form, row, "附加模块", modules, null);

        JPanel accounts = buildAccounts();
        JPanel center = new JPanel(new BorderLayout(0, 10));
        center.setOpaque(false);
        center.add(form, BorderLayout.NORTH);
        center.add(accounts, BorderLayout.CENTER);
        add(center, BorderLayout.CENTER);

        JButton cancel = Skin.button("取消", false);
        cancel.addActionListener(e -> frame.hideOverlay());
        JButton modernBtn = Skin.button("换新启动器", false);
        modernBtn.setToolTipText("回到新版界面（以后仍从这里切换）");
        modernBtn.addActionListener(e -> {
            config.setUiMode("modern");
            config.save();
            frame.hideOverlay();
            RetroTransition.switchToModern(frame);
        });
        JButton save = Skin.button("保存", true);
        save.addActionListener(e -> save());

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        buttons.add(modernBtn);
        buttons.add(cancel);
        buttons.add(save);
        add(buttons, BorderLayout.SOUTH);
    }

    private JPanel buildAccounts() {
        JPanel panel = new JPanel(new BorderLayout(0, 6));
        panel.setOpaque(false);
        JLabel label = Theme.label("账号管理", Theme.font(Font.BOLD, 13f), TEXT);
        panel.add(label, BorderLayout.NORTH);

        Skin.styleList(accountList);
        accountList.setVisibleRowCount(4);
        accountList.setCellRenderer(new javax.swing.DefaultListCellRenderer() {
            @Override
            public java.awt.Component getListCellRendererComponent(JList<?> list, Object value,
                                                                   int index, boolean sel, boolean focus) {
                super.getListCellRendererComponent(list, value, index, sel, focus);
                if (value instanceof Account) {
                    Account a = (Account) value;
                    boolean current = modern.currentAccount() != null
                            && modern.currentAccount().sameIdentity(a);
                    setText((current ? "● " : "   ") + a.label());
                }
                return this;
            }
        });
        JScrollPane scroll = new JScrollPane(accountList);
        scroll.setBorder(BorderFactory.createLineBorder(new Color(0xD6, 0xD0, 0xC6)));
        scroll.setPreferredSize(new Dimension(10, 112));
        panel.add(scroll, BorderLayout.CENTER);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        buttons.setOpaque(false);
        JButton add = Skin.button("添加 / 微软登录", false);
        add.addActionListener(e -> {
            modern.openAccountsFromRetro();
            reloadAccounts();
            modern.reloadFromConfig();
        });
        JButton use = Skin.button("设为当前", false);
        use.addActionListener(e -> {
            Account selected = accountList.getSelectedValue();
            if (selected != null) {
                modern.accountStore().select(selected);
                modern.accountStore().save();
                modern.reloadFromConfig();
                reloadAccounts();
            }
        });
        JButton delete = Skin.button("删除", false);
        delete.addActionListener(e -> {
            Account selected = accountList.getSelectedValue();
            if (selected != null) {
                modern.accountStore().remove(selected);
                modern.accountStore().save();
                modern.reloadFromConfig();
                reloadAccounts();
            }
        });
        buttons.add(add);
        buttons.add(use);
        buttons.add(delete);
        panel.add(buttons, BorderLayout.SOUTH);

        reloadAccounts();
        return panel;
    }

    private void reloadAccounts() {
        AccountStore store = modern.accountStore();
        Account current = store.selected();
        accountModel.clear();
        for (Account a : store.all()) {
            accountModel.addElement(a);
        }
        if (current != null) {
            for (int i = 0; i < accountModel.size(); i++) {
                if (accountModel.get(i).sameIdentity(current)) {
                    accountList.setSelectedIndex(i);
                    break;
                }
            }
        }
    }

    private int addRow(JPanel form, int row, String label, java.awt.Component field,
                       java.awt.Component extra) {
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(3, 2, 3, 6);
        c.anchor = GridBagConstraints.WEST;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.gridy = row;
        c.gridx = 0;
        c.weightx = 0;
        form.add(Theme.label(label, Theme.font(Font.PLAIN, 12f), TEXT), c);
        c.gridx = 1;
        c.weightx = 1;
        form.add(field, c);
        if (extra != null) {
            c.gridx = 2;
            c.weightx = 0;
            form.add(extra, c);
        }
        return row + 1;
    }

    private JButton browse(JTextField field, boolean directory) {
        JButton button = Skin.button("浏览…", false);
        button.addActionListener(e -> {
            JFileChooser chooser = new JFileChooser();
            chooser.setFileSelectionMode(directory ? JFileChooser.DIRECTORIES_ONLY
                    : JFileChooser.FILES_AND_DIRECTORIES);
            String current = field.getText().trim();
            if (!current.isEmpty()) {
                chooser.setCurrentDirectory(new File(current));
            }
            if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION
                    && chooser.getSelectedFile() != null) {
                field.setText(chooser.getSelectedFile().getAbsolutePath());
            }
        });
        return button;
    }

    private JButton reloadJavaButton() {
        JButton button = Skin.button("重新检测", false);
        button.addActionListener(e -> reloadJava());
        return button;
    }

    /** 异步填充 Java 下拉框：绝不在 EDT 上探测进程（会造成「打开设置卡死」）。 */
    private void reloadJava() {
        final Object previous = javaCombo.getSelectedItem();
        final String configured = config.getJavaPath();
        javaCombo.removeAllItems();
        JavaRuntime.scanAsync(new Runnable() {
            @Override
            public void run() {
                javaCombo.removeAllItems();
                JavaRuntime selected = previous instanceof JavaRuntime
                        ? (JavaRuntime) previous : null;
                for (JavaRuntime rt : JavaRuntime.snapshot()) {
                    javaCombo.addItem(rt);
                    if (selected == null && !configured.isEmpty()
                            && rt.path.equalsIgnoreCase(configured)) {
                        selected = rt;
                    }
                }
                if (selected != null) {
                    javaCombo.setSelectedItem(selected);
                }
            }
        });
    }

    private void save() {
        config.setGameDir(dirField.getText().trim());
        Object java = javaCombo.getSelectedItem();
        config.setJavaPath(java instanceof JavaRuntime ? ((JavaRuntime) java).path : "");
        config.setMemoryMb(((Number) memorySpinner.getValue()).intValue());
        Object source = sourceCombo.getSelectedItem();
        config.setDownloadSource(source instanceof DownloadSource ? ((DownloadSource) source).id : "official");
        config.setSegmentCount(((Number) segmentSpinner.getValue()).intValue());
        String isolation = String.valueOf(isolationCombo.getSelectedItem());
        config.setIsolation(isolation.startsWith("关闭") ? Isolation.OFF
                : isolation.startsWith("模组隔离") ? Isolation.VERSION : Isolation.FULL);
        config.setUiScale(scaleValue(String.valueOf(scaleCombo.getSelectedItem())));
        config.setCurseForgeKey(cfKeyField.getText().trim());
        boolean serviceBefore = config.getCoreServiceEnabled();
        config.setCoreServiceEnabled(serviceBox.isSelected());
        config.setPluginSystemEnabled(pluginBox.isSelected());
        if (serviceBefore != serviceBox.isSelected()) {
            com.forgottenmelody.core.Bootstrap.toggleService(config, serviceBox.isSelected());
        }
        if (pluginBox.isSelected()) {
            com.forgottenmelody.core.Bootstrap.reloadPlugins(config, null);
        } else {
            com.forgottenmelody.core.Bootstrap.stopPlugins();
        }
        if (cfBaseField != null) {
            config.setCurseForgeBase(cfBaseField.getText().trim());
            com.forgottenmelody.mc.CurseForge.setApiBase(cfBaseField.getText().trim());
        }
        config.save();
        modern.reloadFromConfig();
        frame.refreshVersions();
        frame.hideOverlay();
    }

    private static String scaleLabel(String value) {
        if (value == null || value.trim().isEmpty() || "auto".equalsIgnoreCase(value)) {
            return "自动";
        }
        try {
            return ((int) Math.round(Double.parseDouble(value) * 100)) + "%";
        } catch (NumberFormatException e) {
            return "自动";
        }
    }

    private static String scaleValue(String label) {
        if (label == null || label.startsWith("自动")) {
            return "";
        }
        int percent = Integer.parseInt(label.replace("%", "").trim());
        return percent == 100 ? "" : String.valueOf(percent / 100.0);
    }

    /** 供测试/诊断：当前面板宽度（避免未布局时取 0）。 */
    static int preferredWidth() {
        return 720;
    }

    static {
        // 确保首次创建时 UI 线程上的字体已初始化。
        SwingUtilities.invokeLater(() -> {
            // 无操作，仅提前触发类初始化。
        });
    }
}
