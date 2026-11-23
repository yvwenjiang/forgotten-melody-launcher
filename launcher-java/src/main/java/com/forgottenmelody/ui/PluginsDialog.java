package com.forgottenmelody.ui;

import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.core.Bootstrap;
import com.forgottenmelody.core.CoreService;
import com.forgottenmelody.plugin.PluginManifest;
import com.forgottenmelody.plugin.PluginProcess;
import com.forgottenmelody.plugin.PluginSystem;

import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.ListSelectionModel;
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
 * 「插件与本地服务」管理页（白皮书第 5 / 6 章）。
 *
 * <p>一眼看清：本地服务有没有在跑、端点与令牌在哪、装了哪些插件、每个插件是什么状态。
 * 按钮只有四个：重新加载、启动全部、停止全部、打开插件目录；
 * 选中插件时下方直接显示它的最近日志，排查插件问题不用去翻控制台。
 */
public final class PluginsDialog extends JDialog {

    private final ConfigStore config;
    private final DefaultListModel<Row> model = new DefaultListModel<Row>();
    private final JList<Row> list = new JList<Row>(model);
    private final JTextArea logArea = Skin.textArea("", false);
    private final JLabel serviceLabel = Theme.label("", 11f, Skin.MUTED);
    private final JLabel status = Theme.label("", 11f, Skin.MUTED);

    /** 列表行：插件 + 状态。 */
    private static final class Row {
        final PluginProcess plugin;

        Row(PluginProcess plugin) {
            this.plugin = plugin;
        }

        @Override
        public String toString() {
            PluginManifest m = plugin.manifest();
            String state = plugin.state().name();
            String label = m.valid() ? m.name : m.name + "（清单有问题）";
            return label + "  ·  v" + m.version + "  ·  " + state;
        }
    }

    public PluginsDialog(Window owner, ConfigStore config) {
        super(owner, "插件与本地服务", Dialog.ModalityType.APPLICATION_MODAL);
        this.config = config;

        JPanel root = new JPanel(new BorderLayout(0, 8));
        root.setBackground(Skin.CARD);
        root.setBorder(BorderFactory.createEmptyBorder(14, 16, 12, 16));

        JPanel head = new JPanel(new BorderLayout(0, 3));
        head.setOpaque(false);
        head.add(Skin.strong("插件与本地服务", 16f), BorderLayout.NORTH);
        head.add(serviceLabel, BorderLayout.CENTER);
        head.add(Theme.label("插件是独立的 Python 进程，崩溃不会影响启动器；"
                + "本地服务只监听 127.0.0.1，供第三方程序调用核心能力。", 10.5f, Skin.MUTED),
                BorderLayout.SOUTH);
        root.add(head, BorderLayout.NORTH);

        Skin.styleList(list);
        list.setCellRenderer(Skin.renderer());
        list.setFixedCellHeight(34);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.addListSelectionListener(e -> showLog());
        JScrollPane listScroll = new JScrollPane(list);
        listScroll.setBorder(BorderFactory.createLineBorder(Skin.LINE));
        listScroll.setPreferredSize(new Dimension(760, 180));

        logArea.setRows(9);
        JScrollPane logScroll = new JScrollPane(logArea);
        logScroll.setBorder(BorderFactory.createLineBorder(Skin.LINE));
        logScroll.setPreferredSize(new Dimension(760, 170));

        JPanel center = new JPanel(new BorderLayout(0, 6));
        center.setOpaque(false);
        center.add(listScroll, BorderLayout.NORTH);
        center.add(logScroll, BorderLayout.CENTER);
        root.add(center, BorderLayout.CENTER);

        JPanel south = new JPanel(new BorderLayout(8, 4));
        south.setOpaque(false);
        south.add(status, BorderLayout.NORTH);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        JButton folder = Skin.button("打开插件目录", false);
        folder.addActionListener(e -> openPluginsDir());
        JButton reload = Skin.button("重新加载", false);
        reload.addActionListener(e -> reload());
        JButton start = Skin.button("启动全部", true);
        start.addActionListener(e -> startAll());
        JButton stop = Skin.button("停止全部", false);
        stop.addActionListener(e -> stopAll());
        JButton close = Skin.button("关闭", false);
        close.addActionListener(e -> dispose());
        buttons.add(folder);
        buttons.add(reload);
        buttons.add(stop);
        buttons.add(start);
        buttons.add(close);
        south.add(buttons, BorderLayout.SOUTH);
        root.add(south, BorderLayout.SOUTH);

        setContentPane(root);
        GlassDialog.wrap(this);
        pack();
        UiScale.fitToScreen(this, 820, 560);
        setLocationRelativeTo(owner);
        refresh();
    }

    private void refresh() {
        model.clear();
        CoreService service = Bootstrap.service();
        if (service != null && service.isRunning()) {
            serviceLabel.setText("本地服务：运行中 " + service.endpoint()
                    + "　连接数 " + service.connections()
                    + (service.token().isEmpty() ? "" : "　需要令牌"));
        } else {
            serviceLabel.setText("本地服务：未启动（" + config.getCoreServiceBind() + "，端口 "
                    + (config.getCoreServicePort() == 0 ? "自动" : String.valueOf(config.getCoreServicePort()))
                    + "）");
        }
        PluginSystem system = Bootstrap.plugins();
        List<PluginProcess> plugins;
        if (system != null) {
            plugins = system.plugins();
        } else {
            plugins = new PluginSystem(Bootstrap.engine(config), config.getPluginDir(),
                    config.getPythonPath()).scan();
        }
        for (PluginProcess plugin : plugins) {
            model.addElement(new Row(plugin));
        }
        if (model.isEmpty()) {
            status.setText("没有发现插件。插件放在 " + new PluginSystem(Bootstrap.engine(config),
                    config.getPluginDir(), config.getPythonPath()).dir().getAbsolutePath()
                    + "，每个插件一个子目录（含 plugin.json）。");
        } else {
            status.setText("共 " + model.size() + " 个插件"
                    + (system == null ? "（插件系统未启用）" : "　Python：" + system.python()));
        }
        if (!Bootstrap.lastError().isEmpty()) {
            status.setText(status.getText() + "　" + Bootstrap.lastError());
        }
        showLog();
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
                .append("　入口: ").append(manifest.entry).append('\n');
        sb.append("能力: ").append(manifest.capabilities.isEmpty() ? "（未声明）"
                : manifest.capabilityList().toString()).append('\n');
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

    private void openPluginsDir() {
        File dir = new PluginSystem(Bootstrap.engine(config), config.getPluginDir(),
                config.getPythonPath()).dir();
        try {
            java.awt.Desktop.getDesktop().open(dir);
        } catch (Throwable t) {
            new MessageDialog(this, "打开失败", dir.getAbsolutePath() + "\n" + t, true).setVisible(true);
        }
    }

    private void startAll() {
        status.setText("正在启动插件…");
        new Thread(new Runnable() {
            public void run() {
                int started = Bootstrap.reloadPlugins(config, null);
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
        PluginSystem system = Bootstrap.plugins();
        if (system != null) {
            system.shutdown();
        }
        refresh();
        status.setText("已停止全部插件");
    }

    private void reload() {
        status.setText("正在重新扫描…");
        PluginSystem system = Bootstrap.plugins();
        if (system != null) {
            system.reload();
        }
        refresh();
    }
}
