package com.forgottenmelody.ui;

import com.forgottenmelody.auth.Account;
import com.forgottenmelody.auth.AccountStore;
import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.download.HttpUtil;
import com.forgottenmelody.mc.DownloadSource;
import com.forgottenmelody.mc.DownloadSources;
import com.forgottenmelody.mc.MinecraftLauncher;
import com.forgottenmelody.mc.ModLoaders;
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
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/** 版本管理：浏览/筛选、下载版本、删除本地版本、安装模组加载器。 */
public final class VersionsDialog extends JDialog {

    private static final String ALL = "全部版本";
    private static final String INSTALLED = "已安装";
    private static final String RELEASE = "正式版";
    private static final String SNAPSHOT = "快照";
    private static final String LOADERS = "模组加载器";

    private final ConfigStore config;
    private final File gameDir;
    private final AccountStore accounts;

    private final DefaultListModel<Entry> model = new DefaultListModel<Entry>();
    private final JList<Entry> list = new JList<Entry>(model);
    private final JTextField searchField = Skin.field("");
    private final JComboBox<String> filterCombo = new JComboBox<String>(
            new String[]{ALL, INSTALLED, RELEASE, SNAPSHOT, "Forge", "Fabric", "Quilt",
                    "NeoForge", "OptiFine"});
    private final JLabel countLabel = Theme.label("正在读取版本…", 11f, Skin.MUTED);
    private final JLabel statusLabel = Theme.label(" ", 11f, Skin.MUTED);
    private final JProgressBar progressBar = new JProgressBar();
    private final JButton downloadButton = Skin.button("下载所选版本", true);
    private final JButton deleteButton = Skin.button("删除本地版本", false);
    private final JButton refreshButton = Skin.button("刷新", false);

    private final JComboBox<ModLoaders.Type> loaderType =
            new JComboBox<ModLoaders.Type>(ModLoaders.Type.values());
    private final JComboBox<String> loaderMc = new JComboBox<String>();
    private final JComboBox<String> loaderVersion = new JComboBox<String>();
    private final JButton queryButton = Skin.button("查询", false);
    private final JButton installButton = Skin.button("安装", false);

    private final List<Entry> all = new ArrayList<Entry>();
    private final AtomicBoolean cancel = new AtomicBoolean(false);
    private volatile boolean busy;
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

        JPanel center = new JPanel(new BorderLayout(12, 0));
        center.setOpaque(false);
        center.add(buildBrowser(), BorderLayout.CENTER);
        center.add(buildSide(), BorderLayout.EAST);
        root.add(center, BorderLayout.CENTER);

        JPanel bottom = new JPanel(new BorderLayout());
        bottom.setOpaque(false);
        bottom.add(buildStatus(), BorderLayout.CENTER);
        JPanel closeRow = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        closeRow.setOpaque(false);
        JButton close = Skin.button("关闭", false);
        close.addActionListener(e -> dispose());
        closeRow.add(close);
        bottom.add(closeRow, BorderLayout.EAST);
        root.add(bottom, BorderLayout.SOUTH);

        setContentPane(root);
        pack();
        setSize(new Dimension(Math.max(940, getWidth()), Math.max(560, getHeight())));
        setMinimumSize(new Dimension(880, 520));
        setLocationRelativeTo(owner);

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
        searchField.addActionListener(e -> applyFilter());

        list.addListSelectionListener(e -> onSelection());
        downloadButton.addActionListener(e -> downloadSelected());
        deleteButton.addActionListener(e -> deleteSelected());
        refreshButton.addActionListener(e -> refresh());
        queryButton.addActionListener(e -> queryLoaders());
        installButton.addActionListener(e -> installLoader());
        loaderType.addActionListener(e -> {
            loaderVersion.removeAllItems();
            loaderVersion.addItem("（自动选择最新）");
        });
        loaderVersion.addItem("（自动选择最新）");

        refresh();
    }

    // ---------------------------------------------------------------- 布局

    private JPanel buildBrowser() {
        JPanel p = new JPanel(new BorderLayout(0, 8));
        p.setOpaque(false);

        JPanel bar = new JPanel(new BorderLayout(8, 0));
        bar.setOpaque(false);
        searchField.setToolTipText("按版本名搜索");
        bar.add(searchField, BorderLayout.CENTER);
        Skin.styleCombo(filterCombo);
        filterCombo.setPreferredSize(new Dimension(132, 30));
        bar.add(filterCombo, BorderLayout.EAST);
        p.add(bar, BorderLayout.NORTH);

        Skin.styleList(list);
        list.setCellRenderer(new EntryRenderer());
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        JScrollPane scroll = new JScrollPane(list);
        scroll.setBorder(BorderFactory.createLineBorder(Skin.LINE));
        scroll.setPreferredSize(new Dimension(560, 360));
        p.add(scroll, BorderLayout.CENTER);
        return p;
    }

    private JPanel buildSide() {
        JPanel side = new JPanel(new GridBagLayout());
        side.setOpaque(false);
        side.setPreferredSize(new Dimension(300, 10));
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.gridwidth = 2;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.insets = new Insets(0, 0, 6, 0);

        c.gridy = 0;
        side.add(Skin.strong("所选版本", 12.5f), c);
        c.gridy = 1;
        downloadButton.setEnabled(false);
        side.add(downloadButton, c);
        c.gridy = 2;
        JPanel minor = new JPanel(new java.awt.GridLayout(1, 2, 6, 0));
        minor.setOpaque(false);
        deleteButton.setEnabled(false);
        minor.add(deleteButton);
        minor.add(refreshButton);
        side.add(minor, c);
        c.gridy = 3;
        side.add(new JPanel() {{ setOpaque(false); }}, c);

        c.gridy = 4;
        c.insets = new Insets(14, 0, 6, 0);
        side.add(Skin.muted("安装模组加载器", 11f), c);

        c.gridy = 5;
        JPanel form = new JPanel(new GridBagLayout());
        form.setOpaque(false);
        GridBagConstraints f = new GridBagConstraints();
        f.insets = new Insets(2, 0, 2, 0);
        f.fill = GridBagConstraints.HORIZONTAL;
        f.gridx = 0;
        f.gridy = 0;
        f.weightx = 1;
        Skin.styleCombo(loaderType);
        form.add(loaderType, f);
        f.gridy = 1;
        loaderMc.setEditable(true);
        Skin.styleCombo(loaderMc);
        loaderMc.setToolTipText("Minecraft 版本，可手动输入");
        form.add(loaderMc, f);
        f.gridy = 2;
        loaderVersion.setEditable(true);
        Skin.styleCombo(loaderVersion);
        form.add(loaderVersion, f);
        f.gridy = 3;
        JPanel q = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        q.setOpaque(false);
        q.add(queryButton);
        q.add(installButton);
        form.add(q, f);
        side.add(form, c);

        c.gridy = 6;
        c.weighty = 1;
        c.insets = new Insets(10, 0, 0, 0);
        JLabel hint = Skin.muted("<html>Fabric / Quilt 会写入官方 profile；"
                + "Forge / NeoForge 会运行官方安装器。</html>", 10.5f);
        side.add(hint, c);
        return side;
    }

    private JPanel buildStatus() {
        JPanel p = new JPanel(new BorderLayout(0, 4));
        p.setOpaque(false);
        p.setPreferredSize(new Dimension(10, 40));
        p.add(statusLabel, BorderLayout.NORTH);
        progressBar.setMaximum(100);
        progressBar.setValue(0);
        progressBar.setPreferredSize(new Dimension(10, 6));
        progressBar.setBorderPainted(false);
        progressBar.setForeground(Theme.ACCENT);
        progressBar.setBackground(new Color(0xE4, 0xDF, 0xD6));
        p.add(progressBar, BorderLayout.CENTER);
        return p;
    }

    // ---------------------------------------------------------------- 数据

    private void refresh() {
        countLabel.setText("正在读取版本…");
        statusLabel.setText("正在获取版本清单…");
        list.setEnabled(false);
        final DownloadSource wanted = DownloadSources.byId(config.getDownloadSource());
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<String> local = new ArrayList<String>(
                        MinecraftLauncher.scanLocalVersions(gameDir));
                Collections.sort(local, Collections.reverseOrder());
                DownloadSource used = wanted;
                List<VersionManifest.Entry> remote = null;
                for (DownloadSource s : new DownloadSource[]{wanted, otherSource(wanted)}) {
                    if (s == null) {
                        continue;
                    }
                    try {
                        remote = VersionManifest.fetch(false, s);
                        used = s;
                        break;
                    } catch (Exception ignored) {
                        // 尝试下一个源。
                    }
                }
                final List<Entry> entries = new ArrayList<Entry>();
                for (String id : local) {
                    entries.add(new Entry(id, "local", typeOf(id)));
                }
                if (remote != null) {
                    for (VersionManifest.Entry e : remote) {
                        if (!local.contains(e.id)) {
                            entries.add(new Entry(e.id, e.type, typeOf(e.id)));
                        }
                    }
                }
                final String sourceName = used.name;
                final int remoteSize = remote == null ? 0 : remote.size();
                SwingUtilities.invokeLater(() -> {
                    all.clear();
                    all.addAll(entries);
                    countLabel.setText(local.size() + " 个本地 / "
                            + remoteSize + " 个在线（" + sourceName + "）");
                    list.setEnabled(true);
                    applyFilter();
                    fillMcVersions();
                });
            }
        }, "versions-load").start();
    }

    private void applyFilter() {
        String text = searchField.getText().trim().toLowerCase();
        String filter = String.valueOf(filterCombo.getSelectedItem());
        Entry keep = list.getSelectedValue();
        model.clear();
        for (Entry e : all) {
            if (!text.isEmpty() && !e.id.toLowerCase().contains(text)) {
                continue;
            }
            if (INSTALLED.equals(filter) && !e.isLocal()) {
                continue;
            }
            if (RELEASE.equals(filter) && !"release".equals(e.type)) {
                continue;
            }
            if (SNAPSHOT.equals(filter) && !"snapshot".equals(e.type)) {
                continue;
            }
            if ("Forge".equals(filter) && !e.id.toLowerCase().contains("forge")) {
                continue;
            }
            if ("Fabric".equals(filter) && !e.id.toLowerCase().contains("fabric")) {
                continue;
            }
            if ("Quilt".equals(filter) && !e.id.toLowerCase().contains("quilt")) {
                continue;
            }
            if ("NeoForge".equals(filter) && !e.id.toLowerCase().contains("neoforge")) {
                continue;
            }
            if ("OptiFine".equals(filter) && !e.id.toLowerCase().contains("optifine")) {
                continue;
            }
            model.addElement(e);
        }
        if (keep != null) {
            for (int i = 0; i < model.size(); i++) {
                if (model.get(i).id.equals(keep.id)) {
                    list.setSelectedIndex(i);
                    break;
                }
            }
        }
        if (model.isEmpty()) {
            statusLabel.setText(all.isEmpty() ? "没有可用版本" : "没有符合筛选条件的版本");
        }
        onSelection();
    }

    private void onSelection() {
        Entry e = list.getSelectedValue();
        boolean selected = e != null && !busy;
        downloadButton.setEnabled(selected);
        deleteButton.setEnabled(selected && e.isLocal() && !busy);
        if (e != null) {
            statusLabel.setText(e.id + (e.isLocal() ? " · 已安装" : " · 未安装，启动时会自动下载"));
            if (!busy) {
                selectedVersion = e.id;
            }
        }
    }

    private void fillMcVersions() {
        String current = String.valueOf(loaderMc.getSelectedItem());
        loaderMc.removeAllItems();
        int n = 0;
        for (Entry e : all) {
            if (e.id.matches("\\d+\\.\\d+(\\.\\d+)?")) {
                loaderMc.addItem(e.id);
                n++;
            }
            if (n > 60) {
                break;
            }
        }
        if (current != null && !"null".equals(current) && !current.isEmpty()) {
            loaderMc.setSelectedItem(current);
        }
    }

    private static String typeOf(String id) {
        String lower = id.toLowerCase();
        if (lower.contains("forge") || lower.contains("fabric") || lower.contains("quilt")
                || lower.contains("optifine")) {
            return "modded";
        }
        return id.matches(".*[a-zA-Z].*") ? "snapshot" : "release";
    }

    private static DownloadSource otherSource(DownloadSource current) {
        for (DownloadSource s : DownloadSources.all()) {
            if (s != current) {
                return s;
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- 下载

    private void downloadSelected() {
        Entry e = list.getSelectedValue();
        if (e == null || busy) {
            return;
        }
        final String version = e.id;
        final MinecraftLauncher.Config cfg = new MinecraftLauncher.Config();
        cfg.gameDir = gameDir;
        cfg.javaPath = config.getJavaPath();
        cfg.versionId = version;
        cfg.versionType = config.getVersionType();
        cfg.memoryMB = config.getMemoryMb();
        cfg.segments = config.getSegmentCount();
        cfg.source = DownloadSources.byId(config.getDownloadSource());
        Account account = accounts.selected();
        cfg.auth = account == null ? null : account.toAuthResult();

        setBusy(true, "正在下载 " + version + " …");
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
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
                    }, new HttpUtil.CancelCheck() {
                        @Override
                        public boolean isCancelled() {
                            return cancel.get();
                        }
                    });
                    setStatus("下载完成：" + version);
                    changed = true;
                    selectedVersion = version;
                    SwingUtilities.invokeLater(() -> refresh());
                } catch (final Exception ex) {
                    final boolean wasCancelled = cancel.get();
                    SwingUtilities.invokeLater(() -> {
                        setBusy(false, wasCancelled ? "已取消下载" : "下载失败：" + brief(ex.getMessage()));
                        if (!wasCancelled) {
                            new MessageDialog(VersionsDialog.this, "下载失败", ex.getMessage(), true)
                                    .setVisible(true);
                        }
                    });
                }
            }
        }, "version-download").start();
    }

    private void deleteSelected() {
        Entry e = list.getSelectedValue();
        if (e == null || !e.isLocal()) {
            return;
        }
        File dir = new File(new File(gameDir, "versions"), e.id);
        if (!dir.isDirectory()) {
            return;
        }
        if (deleteTree(dir)) {
            changed = true;
            selectedVersion = null;
            statusLabel.setText("已删除：" + e.id);
            refresh();
        } else {
            new MessageDialog(this, "删除失败",
                    "无法删除目录（可能仍被游戏占用）：" + dir.getAbsolutePath(), true).setVisible(true);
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

    // ---------------------------------------------------------------- 加载器

    private void queryLoaders() {
        if (busy) {
            return;
        }
        final ModLoaders.Type type = (ModLoaders.Type) loaderType.getSelectedItem();
        final String mc = String.valueOf(loaderMc.getSelectedItem()).trim();
        if (mc.isEmpty()) {
            new MessageDialog(this, "提示", "请先选择或填写 Minecraft 版本。", false).setVisible(true);
            return;
        }
        setBusy(true, "正在查询 " + type.displayName + " 版本…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final List<String> versions = ModLoaders.loaderVersions(type, mc,
                            DownloadSources.byId(config.getDownloadSource()));
                    SwingUtilities.invokeLater(() -> {
                        loaderVersion.removeAllItems();
                        loaderVersion.addItem("（自动选择最新）");
                        for (String v : versions) {
                            loaderVersion.addItem(v);
                        }
                        setBusy(false, versions.isEmpty()
                                ? type.displayName + " 没有适配 " + mc + " 的版本"
                                : type.displayName + " 可用版本：" + versions.size() + " 个");
                    });
                } catch (final Exception ex) {
                    SwingUtilities.invokeLater(() -> setBusy(false,
                            "查询失败：" + brief(ex.getMessage())));
                }
            }
        }, "loader-query").start();
    }

    private void installLoader() {
        if (busy) {
            return;
        }
        final ModLoaders.Type type = (ModLoaders.Type) loaderType.getSelectedItem();
        final String mc = String.valueOf(loaderMc.getSelectedItem()).trim();
        if (mc.isEmpty()) {
            new MessageDialog(this, "提示", "请先选择或填写 Minecraft 版本。", false).setVisible(true);
            return;
        }
        String lv = String.valueOf(loaderVersion.getSelectedItem()).trim();
        if (lv.startsWith("（")) {
            lv = "";
        }
        final String loader = lv;
        cancel.set(false);
        setBusy(true, "正在安装 " + type.displayName + " …");
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final ModLoaders.Result result = ModLoaders.install(type, mc, loader, gameDir,
                            config.getJavaPath(), config.getSegmentCount(),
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
                            }, new HttpUtil.CancelCheck() {
                                @Override
                                public boolean isCancelled() {
                                    return cancel.get();
                                }
                            }, DownloadSources.byId(config.getDownloadSource()));
                    changed = true;
                    selectedVersion = result.versionId;
                    SwingUtilities.invokeLater(() -> {
                        setBusy(false, "已安装 " + type.displayName + " "
                                + result.loaderVersion + " → " + result.versionId);
                        refresh();
                    });
                } catch (final Exception ex) {
                    SwingUtilities.invokeLater(() -> {
                        setBusy(false, "安装失败：" + brief(ex.getMessage()));
                        new MessageDialog(VersionsDialog.this, "安装失败", ex.getMessage(), true)
                                .setVisible(true);
                    });
                }
            }
        }, "loader-install").start();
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
        SwingUtilities.invokeLater(() -> {
            list.setEnabled(!value);
            downloadButton.setEnabled(!value && list.getSelectedValue() != null);
            deleteButton.setEnabled(!value && list.getSelectedValue() != null
                    && list.getSelectedValue().isLocal());
            refreshButton.setEnabled(!value);
            queryButton.setEnabled(!value);
            installButton.setEnabled(!value);
            loaderType.setEnabled(!value);
            loaderMc.setEnabled(!value);
            loaderVersion.setEnabled(!value);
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

    private void setProgress(final long done, final long total) {
        if (total <= 0) {
            return;
        }
        final int pct = (int) Math.max(0, Math.min(100, done * 100 / total));
        SwingUtilities.invokeLater(() -> progressBar.setValue(pct));
    }

    private static String brief(String msg) {
        if (msg == null) {
            return "";
        }
        String s = msg.replace('\n', ' ').trim();
        return s.length() > 100 ? s.substring(0, 100) + "…" : s;
    }

    // ---------------------------------------------------------------- 结果

    public boolean isChanged() {
        return changed;
    }

    public String getSelectedVersion() {
        return selectedVersion;
    }

    /** 列表行数据。 */
    private static final class Entry {
        final String id;
        final String type;
        final String kind;

        Entry(String id, String type, String kind) {
            this.id = id;
            this.type = type;
            this.kind = kind;
        }

        boolean isLocal() {
            return "local".equals(type);
        }
    }

    /** 渲染：版本名 + 本地/在线标签。 */
    private final class EntryRenderer extends JPanel
            implements javax.swing.ListCellRenderer<Entry> {
        private final JLabel name = new JLabel();
        private final JLabel tag = new JLabel();

        EntryRenderer() {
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
        public Component getListCellRendererComponent(JList<? extends Entry> list, Entry value,
                                                      int index, boolean selected,
                                                      boolean cellHasFocus) {
            boolean local = value.isLocal();
            name.setText(value.id);
            name.setForeground(Skin.TEXT);
            tag.setText(local ? "已安装" : ("modded".equals(value.kind) ? "模组" : "在线"));
            tag.setForeground(local ? new Color(0x4E, 0x7B, 0x45) : Skin.MUTED);
            setBackground(selected ? new Color(0xEF, 0xE2, 0xD8) : Skin.FIELD);
            return this;
        }
    }
}
