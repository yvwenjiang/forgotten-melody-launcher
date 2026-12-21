/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.ui;

import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.core.Bootstrap;
import com.forgottenmelody.core.CoreService;
import com.forgottenmelody.plugin.PluginManifest;
import com.forgottenmelody.plugin.PluginProcess;
import com.forgottenmelody.plugin.PluginSystem;
import com.forgottenmelody.plugin.PythonRuntime;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.awt.BorderLayout;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Window;
import java.io.File;
import java.util.List;

/**
 * 插件管理页（白皮书第 5 章 + 本版增强）。
 *
 * <p>功能：
 * <ul>
 *   <li>列表：每个插件的状态、版本、能力数量、是否被禁用；</li>
 *   <li>启用 / 禁用（写 {@code plugins/disabled.json}，下次启动生效）；</li>
 *   <li>安装插件（选文件夹或 .zip）、删除插件、打开插件目录；</li>
 *   <li>启动 / 停止 / 重新加载，状态每 2 秒自动刷新；</li>
 *   <li>右下角显示本地服务端点、连接数、以及选中插件的最近日志（含 stderr）。</li>
 * </ul>
 */
public final class PluginsDialog extends JDialog {

    private final ConfigStore config;
    private final com.forgottenmelody.api.FacadePlugins pluginManager;
    private final DefaultListModel<Row> model = new DefaultListModel<Row>();
    private final JList<Row> list = new JList<Row>(model);
    private final JTextArea logArea = Skin.textArea("", false);
    private final JLabel serviceLabel = Theme.label("", 11f, Skin.MUTED);
    private final JLabel status = Theme.label("", 11f, Skin.MUTED);
    private final JCheckBox enableBox = new JCheckBox("启用插件系统");
    private final JButton startButton = Skin.button("启动全部", true);
    private final JButton stopButton = Skin.button("停止全部", false);
    private final JButton installButton = Skin.button("安装插件…", false);
    private final JButton deleteButton = Skin.button("删除", false);
    private final JButton toggleButton = Skin.button("禁用", false);
    private final JLabel pythonLabel = Theme.label("", 10.5f, Skin.MUTED);
    private final JButton pythonButton = Skin.button("安装 Python", false);
    private Timer timer;
    /** 一次性提示（如「Python 已安装」）保留到什么时候，避免 2 秒刷新立刻覆盖。 */
    private long noticeUntil;

    /** 列表行：插件 + 状态。 */
    private static final class Row {
        final PluginProcess plugin;

        Row(PluginProcess plugin) {
            this.plugin = plugin;
        }

        @Override
        public String toString() {
            PluginManifest m = plugin.manifest();
            StringBuilder sb = new StringBuilder();
            sb.append(m.valid() ? m.name : m.name + "（清单有问题）");
            sb.append("　v").append(m.version);
            sb.append(m.javaPlugin() ? "　[Java]" : "　[Python]");
            sb.append("　").append(stateLabel(plugin));
            if (!m.valid()) {
                sb.append("　").append(m.problem);
            }
            return sb.toString();
        }

        private static String stateLabel(PluginProcess plugin) {
            switch (plugin.state()) {
                case RUNNING:
                    return "运行中";
                case STARTING:
                    return "启动中";
                case FAILED:
                    return "失败";
                case STOPPED:
                    return "已停止";
                default:
                    return "未启动";
            }
        }
    }

    public PluginsDialog(Window owner, ConfigStore config) {
        super(owner, "插件管理", Dialog.ModalityType.APPLICATION_MODAL);
        this.config = config;
        this.pluginManager = new com.forgottenmelody.api.FacadePlugins(config);

        JPanel root = new JPanel(new BorderLayout(0, 8));
        root.setBackground(Skin.CARD);
        root.setBorder(BorderFactory.createEmptyBorder(14, 16, 12, 16));

        JPanel head = new JPanel(new BorderLayout(0, 3));
        head.setOpaque(false);
        head.add(Skin.strong("插件管理", 16f), BorderLayout.NORTH);
        head.add(serviceLabel, BorderLayout.CENTER);
        JPanel headRow = new JPanel(new BorderLayout(8, 0));
        headRow.setOpaque(false);
        enableBox.setOpaque(false);
        enableBox.setFont(Theme.font(Font.PLAIN, 10.5f));
        enableBox.setForeground(Skin.MUTED);
        enableBox.setSelected(config.getPluginSystemEnabled());
        enableBox.setToolTipText("支持 Python 子进程插件与进程内 Java 插件；Python 插件需要本机 Python 3.9+，Java 插件与启动器同 JVM 运行");
        enableBox.addActionListener(e -> {
            config.setPluginSystemEnabled(enableBox.isSelected());
            config.save();
            if (enableBox.isSelected()) {
                Bootstrap.reloadPlugins(config, null);
            } else {
                Bootstrap.stopPlugins();
            }
            refresh();
        });
        headRow.add(enableBox, BorderLayout.WEST);
        headRow.add(Theme.label("插件目录：" + pluginsDir().getAbsolutePath(), 10.5f, Skin.MUTED),
                BorderLayout.CENTER);
        JPanel sub = new JPanel(new java.awt.GridLayout(2, 1, 0, 2));
        sub.setOpaque(false);
        sub.add(headRow);
        JPanel pythonRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        pythonRow.setOpaque(false);
        pythonButton.setToolTipText("下载便携版 Python 到启动器数据目录，不写注册表、不改 PATH");
        pythonButton.addActionListener(e -> installPython());
        pythonRow.add(pythonLabel);
        pythonRow.add(pythonButton);
        JButton contributions = Skin.button("插件界面…", false);
        contributions.addActionListener(e -> PluginUiDialog.open(this,
                owner instanceof RetroFrame ? "retro" : "desktop"));
        pythonRow.add(contributions);
        sub.add(pythonRow);
        head.add(sub, BorderLayout.SOUTH);
        root.add(head, BorderLayout.NORTH);

        Skin.styleList(list);
        list.setCellRenderer(Skin.renderer());
        list.setFixedCellHeight(34);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.addListSelectionListener(e -> showLog());
        JScrollPane listScroll = new JScrollPane(list);
        listScroll.setBorder(BorderFactory.createLineBorder(Skin.LINE));
        listScroll.setPreferredSize(new Dimension(780, 190));

        logArea.setRows(9);
        JScrollPane logScroll = new JScrollPane(logArea);
        logScroll.setBorder(BorderFactory.createLineBorder(Skin.LINE));
        logScroll.setPreferredSize(new Dimension(780, 168));

        JPanel center = new JPanel(new BorderLayout(0, 6));
        center.setOpaque(false);
        center.add(listScroll, BorderLayout.NORTH);
        center.add(logScroll, BorderLayout.CENTER);
        root.add(center, BorderLayout.CENTER);

        JPanel south = new JPanel(new BorderLayout(8, 4));
        south.setOpaque(false);
        south.add(status, BorderLayout.NORTH);

        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        left.setOpaque(false);
        installButton.setToolTipText("选择插件文件夹，或打包好的 .zip（里面要有 plugin.json）");
        installButton.addActionListener(e -> installPlugin());
        deleteButton.addActionListener(e -> deletePlugin());
        toggleButton.addActionListener(e -> togglePlugin());
        left.add(installButton);
        JButton store = Skin.button("插件商店…", false);
        store.addActionListener(e -> openStore());
        left.add(store);
        left.add(toggleButton);
        left.add(deleteButton);

        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        right.setOpaque(false);
        JButton folder = Skin.button("打开目录", false);
        folder.addActionListener(e -> openDir());
        JButton reload = Skin.button("重新扫描", false);
        reload.addActionListener(e -> reload());
        startButton.addActionListener(e -> startAll());
        stopButton.addActionListener(e -> stopAll());
        JButton close = Skin.button("关闭", false);
        close.addActionListener(e -> dispose());
        right.add(folder);
        right.add(reload);
        right.add(stopButton);
        right.add(startButton);
        right.add(close);

        south.add(left, BorderLayout.WEST);
        south.add(right, BorderLayout.EAST);
        root.add(south, BorderLayout.SOUTH);

        setContentPane(root);
        GlassDialog.wrap(this);
        pack();
        UiScale.fitToScreen(this, 840, 620);
        setLocationRelativeTo(owner);
        refresh();

        timer = new Timer(2000, e -> refreshQuiet());
        timer.start();
        addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowClosed(java.awt.event.WindowEvent e) {
                if (timer != null) {
                    timer.stop();
                }
            }
        });
    }

    // ---------------------------------------------------------------- 刷新

    private void refresh() {
        refreshQuiet();
        showLog();
    }

    private void refreshQuiet() {
        refreshPython();
        if (System.currentTimeMillis() < noticeUntil) {
            return;
        }
        String selectedId = null;
        Row current = list.getSelectedValue();
        if (current != null) {
            selectedId = current.plugin.manifest().id;
        }
        model.clear();
        CoreService service = Bootstrap.service();
        if (service != null && service.isRunning()) {
            serviceLabel.setText("本地服务：运行中 " + service.endpoint()
                    + "　连接数 " + service.connections()
                    + (service.token().isEmpty() ? "" : "　需要令牌")
                    + "　（" + config.getCoreServiceBind() + "）");
        } else {
            serviceLabel.setText("本地服务：未启动（可在「启动设置」里启用）");
        }
        PluginSystem system = Bootstrap.plugins();
        PluginSystem scanner = scanOnly();
        java.util.Map<File, PluginProcess> live = new java.util.HashMap<File, PluginProcess>();
        if (system != null) {
            for (PluginProcess plugin : system.plugins()) live.put(plugin.dir(), plugin);
        }
        List<PluginProcess> plugins = new java.util.ArrayList<PluginProcess>();
        for (PluginProcess installed : scanner.scan()) {
            PluginProcess running = live.get(installed.dir());
            plugins.add(running == null ? installed : running);
        }
        for (PluginProcess plugin : plugins) {
            Row row = new Row(plugin);
            model.addElement(row);
            if (selectedId != null && selectedId.equals(plugin.manifest().id)) {
                list.setSelectedValue(row, true);
            }
        }
        if (model.isEmpty()) {
            status.setText("还没有插件。点「安装插件…」选择文件夹或 .zip，"
                    + "或者把插件目录放到 " + pluginsDir().getAbsolutePath());
        } else {
            int running = 0;
            for (PluginProcess plugin : plugins) {
                if (plugin.running()) {
                    running++;
                }
            }
            status.setText("共 " + model.size() + " 个插件 · 运行中 " + running
                    + (system == null ? "　（插件系统未启动）"
                    : "　Python：" + (system.python().isEmpty() ? "未找到" : system.python())));
        }
        if (!Bootstrap.lastError().isEmpty()) {
            status.setText(status.getText() + "　" + Bootstrap.lastError());
        }
        boolean hasPlugin = list.getSelectedValue() != null;
        toggleButton.setEnabled(hasPlugin);
        deleteButton.setEnabled(hasPlugin);
        startButton.setEnabled(enableBox.isSelected());
        stopButton.setEnabled(enableBox.isSelected());
        Row row = list.getSelectedValue();
        if (row != null) {
            boolean disabled = scanner.isDisabled(row.plugin.manifest().id);
            toggleButton.setText(disabled ? "启用" : "禁用");
        }
    }

    private void showLog() {
        Row row = list.getSelectedValue();
        if (row == null) {
            logArea.setText("（选中一个插件查看日志）");
            return;
        }
        PluginManifest manifest = row.plugin.manifest();
        StringBuilder sb = new StringBuilder();
        sb.append("id: ").append(manifest.id).append("　版本: ").append(manifest.version)
                .append("　语言: ").append(manifest.language)
                .append("　入口: ").append(manifest.entry).append('\n');
        if (manifest.javaPlugin()) {
            sb.append("主类: ").append(manifest.mainClass).append('\n');
        }
        sb.append("界面: ").append(manifest.uiType);
        if (!manifest.windowTitle.isEmpty()) {
            sb.append("（").append(manifest.windowTitle).append("）");
        }
        sb.append('\n');
        sb.append("能力: ").append(manifest.capabilities.isEmpty() ? "（未声明）"
                : manifest.capabilityList().toString()).append('\n');
        sb.append("目录: ").append(row.plugin.dir().getAbsolutePath()).append('\n');
        if (!manifest.valid()) {
            sb.append("清单问题: ").append(manifest.problem).append('\n');
        }
        if (!row.plugin.error().isEmpty()) {
            sb.append("错误: ").append(row.plugin.error()).append('\n');
        }
        sb.append("---- 最近日志 ----\n");
        for (String line : row.plugin.logLines()) {
            sb.append(line).append('\n');
        }
        logArea.setText(sb.toString());
        logArea.setCaretPosition(0);
    }

    // ---------------------------------------------------------------- 操作

    private PluginSystem scanOnly() {
        PluginSystem system = new PluginSystem(Bootstrap.engine(config), config.getPluginDir(),
                config.getPythonPath());
        system.loadDisabled();
        return system;
    }

    private File pluginsDir() {
        return scanOnly().dir();
    }

    /** 刷新 Python 一行：找到就显示版本，没有就提示怎么装。 */
    private void refreshPython() {
        String configured = config.getPythonPath();
        boolean ok = PythonInstaller.available(configured);
        pythonLabel.setForeground(ok ? Skin.MUTED : Theme.STATUS_ERROR);
        pythonLabel.setText(PythonInstaller.statusText(configured)
                + (ok ? (configured.isEmpty() ? "" : "　指定：" + configured)
                      : "　" + PythonRuntime.installHint()));
        pythonButton.setText(ok ? "重新安装" : "安装 Python");
    }

    /** 一键安装 Python：公共实现见 PythonInstaller（设置页用的是同一份）。 */
    private void installPython() {
        PythonInstaller.install(this, config, pythonLabel, pythonButton, new Runnable() {
            @Override
            public void run() {
                noticeUntil = System.currentTimeMillis() + 8000;
                status.setText("Python 已安装 —— 正在拉起插件");
                // Python 到位后把插件拉起来，玩家不用再点一次「启动全部」
                if (config.getPluginSystemEnabled()) {
                    Bootstrap.reloadPlugins(config, null);
                }
                refresh();
            }
        });
    }

    private void openDir() {
        File dir = pluginsDir();
        try {
            java.awt.Desktop.getDesktop().open(dir);
        } catch (Throwable t) {
            new MessageDialog(this, "打开失败", dir.getAbsolutePath() + "\n" + t, true).setVisible(true);
        }
    }

    private void openStore() {
        final com.forgottenmelody.api.FacadePlugins plugins = pluginManager;
        status.setText("正在扫描插件库（支持镜像站）…");
        new javax.swing.SwingWorker<List<Object>, Void>() {
            @Override protected List<Object> doInBackground() throws Exception {
                return plugins.catalog(true);
            }
            @Override protected void done() {
                try {
                    List<Object> entries = get();
                    if (entries.isEmpty()) {
                        status.setText("商店暂无插件");
                        return;
                    }
                    status.setText("插件库扫描完成，共 " + entries.size() + " 个插件");
                    String[] labels = new String[entries.size()];
                    for (int i = 0; i < labels.length; i++) {
                        java.util.Map<String, Object> item = com.forgottenmelody.util.Json.obj(entries.get(i));
                        String lang = "java".equals(item.get("language")) ? "[Java] " : "[Python] ";
                        labels[i] = lang + item.get("name") + " · " + item.get("version")
                                + " (" + item.get("id") + ")";
                    }
                    javax.swing.JComboBox<String> choices = new javax.swing.JComboBox<String>(labels);
                    if (javax.swing.JOptionPane.showConfirmDialog(PluginsDialog.this, new Object[]{choices,
                            "下载后默认禁用。Python 插件运行独立子进程；Java 插件与启动器同 JVM，不是安全沙箱。"},
                            "插件商店", javax.swing.JOptionPane.OK_CANCEL_OPTION) != javax.swing.JOptionPane.OK_OPTION) return;
                    String id = String.valueOf(com.forgottenmelody.util.Json.obj(
                            entries.get(choices.getSelectedIndex())).get("id"));
                    status.setText("正在下载 " + id);
                    new javax.swing.SwingWorker<Void, Void>() {
                        @Override protected Void doInBackground() throws Exception {
                            plugins.installFromCatalog(id);
                            return null;
                        }
                        @Override protected void done() {
                            try {
                                get();
                                refresh();
                                status.setText("已安装（默认禁用）：" + id);
                            } catch (Exception e) {
                                status.setText("安装失败：" + (e.getCause() == null ? e.getMessage() : e.getCause().getMessage()));
                            }
                        }
                    }.execute();
                } catch (Exception e) {
                    status.setText("读取商店失败：" + (e.getCause() == null ? e.getMessage() : e.getCause().getMessage()));
                }
            }
        }.execute();
    }

    private void installPlugin() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("选择插件文件夹或 .zip");
        chooser.setFileSelectionMode(JFileChooser.FILES_AND_DIRECTORIES);
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        final File source = chooser.getSelectedFile();
        status.setText("正在安装：" + source.getName());
        new Thread(new Runnable() {
            public void run() {
                String message;
                try {
                    File target = pluginManager.installLocal(source);
                    message = "已安装到 " + target.getName();
                } catch (Exception e) {
                    message = "安装失败：" + e.getMessage();
                }
                final String text = message;
                SwingUtilities.invokeLater(new Runnable() {
                    public void run() {
                        refresh();
                        status.setText(text);
                    }
                });
            }
        }, "plugin-install").start();
    }

    private void deletePlugin() {
        Row row = list.getSelectedValue();
        if (row == null) return;
        String id = row.plugin.manifest().id;
        if (!ConfirmDialog.ask(this, "卸载插件", "将 " + id
                + " 移到插件目录下的 .melody-removed-plugins，继续？", "卸载")) return;
        runManagement(() -> pluginManager.uninstall(id), "已归档插件 " + id);
    }

    private void togglePlugin() {
        Row row = list.getSelectedValue();
        if (row == null) return;
        String id = row.plugin.manifest().id;
        boolean enable = scanOnly().isDisabled(id);
        if (enable && !ConfirmDialog.ask(this, "启用插件", "仅启用可信插件。"
                + id + " 将以当前用户权限运行，继续？", "启用")) return;
        runManagement(() -> pluginManager.setEnabled(id, enable), (enable ? "已启用 " : "已禁用 ") + id);
    }

    @FunctionalInterface
    private interface ManagementAction { void run() throws Exception; }

    private void runManagement(ManagementAction action, String success) {
        new javax.swing.SwingWorker<Void, Void>() {
            @Override protected Void doInBackground() throws Exception {
                action.run();
                return null;
            }
            @Override protected void done() {
                refresh();
                try {
                    get();
                    status.setText(success);
                } catch (Exception e) {
                    status.setText("操作失败：" + (e.getCause() == null ? e.getMessage() : e.getCause().getMessage()));
                }
            }
        }.execute();
    }

    private void startAll() {
        config.setPluginSystemEnabled(true);
        config.save();
        status.setText("正在启动插件…");
        new Thread(new Runnable() {
            public void run() {
                final int started = Bootstrap.reloadPlugins(config, null);
                SwingUtilities.invokeLater(new Runnable() {
                    public void run() {
                        refresh();
                        status.setText("已启动 " + started + " 个插件");
                    }
                });
            }
        }, "plugins-start").start();
    }

    private void stopAll() {
        Bootstrap.stopPlugins();
        refresh();
        status.setText("已停止全部插件");
    }

    private void reload() {
        noticeUntil = 0;
        refresh();
    }
}
