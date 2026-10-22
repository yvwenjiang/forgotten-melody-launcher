package com.forgottenmelody.ui;

import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.download.HttpUtil;
import com.forgottenmelody.mc.DownloadSources;
import com.forgottenmelody.mc.Modpack;
import com.forgottenmelody.mc.Modrinth;
import com.forgottenmelody.mc.Mods;

import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;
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
import java.awt.GridLayout;
import java.awt.Window;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 模组中心：已安装模组管理、Modrinth 模组下载、整合包安装。
 *
 * <p>三个页签共用同一个实例目录解析规则：整合包版本使用自己的
 * {@code instances/<包名>-<版本>/mods}，普通版本使用游戏目录下的 {@code mods/}。
 */
public final class ModsDialog extends JDialog {

    private final ConfigStore config;
    private final File gameDir;
    private final String versionId;

    // 已安装
    private final DefaultListModel<Mods.ModFile> modModel = new DefaultListModel<Mods.ModFile>();
    private final JList<Mods.ModFile> modList = new JList<Mods.ModFile>(modModel);
    private final JTextField filter = Skin.field("");
    private final JLabel modsCount = Theme.label(" ", 11f, Skin.MUTED);
    private final JLabel modsPath = Skin.muted(" ", 10f);
    private final JButton toggleButton = Skin.button("启用/禁用", false);
    private final JButton deleteButton = Skin.button("删除", false);
    private final JButton refreshButton = Skin.button("刷新", false);
    private final JButton folderButton = Skin.button("打开目录", false);
    private final JButton updateButton = Skin.button("检查更新", false);

    // 下载模组
    private final JTextField query = Skin.field("");
    private final DefaultListModel<Modrinth.Project> resultModel =
            new DefaultListModel<Modrinth.Project>();
    private final JList<Modrinth.Project> resultList = new JList<Modrinth.Project>(resultModel);
    private final JButton searchButton = Skin.button("搜索", true);
    private final JButton installButton = Skin.button("安装所选", false);
    private final JButton moreButton = Skin.button("加载更多", false);
    private final JComboBox<Modrinth.Sort> sortCombo = new JComboBox<Modrinth.Sort>(Modrinth.Sort.values());
    private final JComboBox<Modrinth.Version> versionCombo = new JComboBox<Modrinth.Version>();
    private final JCheckBox withDeps = new JCheckBox("自动安装必需依赖", true);
    private final JLabel searchStatus = Skin.muted("输入关键词后回车搜索（结果按当前版本的加载器与 Minecraft 版本过滤）", 10.5f);
    private final java.util.List<Modrinth.Project> resultIndex = new ArrayList<Modrinth.Project>();
    private volatile int searchOffset;
    private volatile int versionToken;
    private volatile boolean canLoadMore;

    // 整合包
    private final JLabel packInfo = Theme.label("尚未选择整合包文件", 11.5f, Skin.MUTED);
    private final JTextArea packLog = Skin.textArea("", false);
    private final JButton choosePackButton = Skin.button("选择整合包…", false);
    private final JButton installPackButton = Skin.button("安装整合包", true);
    private final JTextField cfKeyField = Skin.field("");
    private final JButton cfKeySave = Skin.button("保存 Key", false);

    private final JProgressBar progress = new JProgressBar();
    private final JLabel statusLabel = Theme.label(" ", 11f, Skin.MUTED);

    private volatile boolean busy;
    private File packFile;
    private String installedPackVersion;
    private boolean changed;

    public ModsDialog(Window owner, ConfigStore config, File gameDir, String versionId) {
        super(owner, "模组中心", Dialog.ModalityType.APPLICATION_MODAL);
        this.config = config;
        this.gameDir = gameDir;
        this.versionId = versionId;

        JPanel root = new JPanel(new BorderLayout(0, 10));
        root.setBackground(Skin.CARD);
        root.setBorder(BorderFactory.createEmptyBorder(14, 16, 12, 16));

        JPanel head = new JPanel(new BorderLayout());
        head.setOpaque(false);
        head.add(Skin.strong("模组中心", 16f), BorderLayout.WEST);
        head.add(Theme.label(versionId, 11f, Skin.MUTED), BorderLayout.EAST);
        root.add(head, BorderLayout.NORTH);

        JTabbedPane tabs = new JTabbedPane();
        tabs.setFont(Theme.font(Font.PLAIN, 11.5f));
        tabs.addTab("已安装模组", buildInstalledPane());
        tabs.addTab("下载模组", buildSearchPane());
        tabs.addTab("整合包", buildPackPane());
        root.add(tabs, BorderLayout.CENTER);

        JPanel south = new JPanel(new BorderLayout(0, 6));
        south.setOpaque(false);
        south.add(statusLabel, BorderLayout.NORTH);
        progress.setMaximum(100);
        progress.setValue(0);
        progress.setPreferredSize(new Dimension(10, 6));
        progress.setBorderPainted(false);
        progress.setForeground(Theme.ACCENT);
        progress.setBackground(new Color(0xE4, 0xDF, 0xD6));
        south.add(progress, BorderLayout.CENTER);
        root.add(south, BorderLayout.SOUTH);

        setContentPane(root);
        pack();
        setSize(new Dimension(760, 520));
        setMinimumSize(new Dimension(700, 460));
        setLocationRelativeTo(owner);

        filter.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            @Override
            public void insertUpdate(javax.swing.event.DocumentEvent e) {
                reloadMods();
            }

            @Override
            public void removeUpdate(javax.swing.event.DocumentEvent e) {
                reloadMods();
            }

            @Override
            public void changedUpdate(javax.swing.event.DocumentEvent e) {
                reloadMods();
            }
        });
        modList.addListSelectionListener(e -> onModSelected());
        toggleButton.addActionListener(e -> toggleSelected());
        deleteButton.addActionListener(e -> deleteSelected());
        refreshButton.addActionListener(e -> reloadMods());
        folderButton.addActionListener(e -> openFolder());
        updateButton.addActionListener(e -> checkUpdates());
        query.addActionListener(e -> doSearch());
        searchButton.addActionListener(e -> doSearch());
        installButton.addActionListener(e -> installSelected());
        choosePackButton.addActionListener(e -> choosePack());
        installPackButton.addActionListener(e -> installPack());
        cfKeySave.addActionListener(e -> {
            config.setCurseForgeKey(cfKeyField.getText().trim());
            config.save();
            statusLabel.setText(cfKeyField.getText().trim().isEmpty()
                    ? "已清空 CurseForge API Key" : "已保存 CurseForge API Key");
        });
        moreButton.addActionListener(e -> loadMore());
        sortCombo.addActionListener(e -> {
            if (!busy) {
                doSearch();
            }
        });
        resultList.addListSelectionListener(e -> {
            installButton.setEnabled(!busy && resultList.getSelectedValue() != null);
            if (e.getValueIsAdjusting()) {
                return;
            }
            loadVersionsForSelection();
        });
        versionCombo.setRenderer(new javax.swing.DefaultListCellRenderer() {
            @Override
            public java.awt.Component getListCellRendererComponent(JList<?> list, Object value,
                                                                   int index, boolean selected,
                                                                   boolean focus) {
                super.getListCellRendererComponent(list, value, index, selected, focus);
                setText(value == null ? "（自动选择最新适配版）" : value.toString());
                return this;
            }
        });

        reloadMods();
    }

    /** 是否安装了整合包（调用方据此刷新版本列表）。 */
    public String installedPackVersion() {
        return installedPackVersion;
    }

    public boolean isChanged() {
        return changed;
    }

    // ---------------------------------------------------------------- 布局

    private JPanel buildInstalledPane() {
        JPanel p = new JPanel(new BorderLayout(0, 8));
        p.setOpaque(false);
        p.setBorder(BorderFactory.createEmptyBorder(10, 0, 6, 0));

        JPanel top = new JPanel(new BorderLayout(8, 0));
        top.setOpaque(false);
        filter.setToolTipText("按模组名筛选");
        top.add(filter, BorderLayout.CENTER);
        top.add(modsCount, BorderLayout.EAST);
        p.add(top, BorderLayout.NORTH);

        Skin.styleList(modList);
        modList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        modList.setCellRenderer(new ModRenderer());
        JScrollPane scroll = new JScrollPane(modList);
        scroll.setBorder(BorderFactory.createLineBorder(Skin.LINE));
        p.add(scroll, BorderLayout.CENTER);

        JPanel south = new JPanel(new BorderLayout(0, 4));
        south.setOpaque(false);
        south.add(modsPath, BorderLayout.NORTH);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        buttons.setOpaque(false);
        toggleButton.setEnabled(false);
        deleteButton.setEnabled(false);
        buttons.add(toggleButton);
        buttons.add(deleteButton);
        buttons.add(refreshButton);
        buttons.add(updateButton);
        buttons.add(folderButton);
        south.add(buttons, BorderLayout.SOUTH);
        p.add(south, BorderLayout.SOUTH);
        return p;
    }

    private JPanel buildSearchPane() {
        JPanel p = new JPanel(new BorderLayout(0, 8));
        p.setOpaque(false);
        p.setBorder(BorderFactory.createEmptyBorder(10, 0, 6, 0));

        JPanel top = new JPanel(new BorderLayout(8, 4));
        top.setOpaque(false);
        query.setToolTipText("输入模组名称，例如 sodium / jei");
        top.add(query, BorderLayout.CENTER);
        Skin.styleCombo(sortCombo);
        sortCombo.setPreferredSize(new Dimension(104, 30));
        sortCombo.setToolTipText("排序方式");
        JPanel searchRow = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        searchRow.setOpaque(false);
        searchRow.add(sortCombo);
        searchRow.add(searchButton);
        top.add(searchRow, BorderLayout.EAST);
        JPanel hint = new JPanel(new BorderLayout(0, 4));
        hint.setOpaque(false);
        hint.add(searchStatus, BorderLayout.NORTH);
        JPanel versionRow = new JPanel(new BorderLayout(6, 0));
        versionRow.setOpaque(false);
        Skin.styleCombo(versionCombo);
        versionCombo.setToolTipText("选择要安装的文件版本（默认最新适配版）");
        versionRow.add(versionCombo, BorderLayout.CENTER);
        versionRow.add(withDeps, BorderLayout.EAST);
        withDeps.setOpaque(false);
        withDeps.setFont(Theme.font(Font.PLAIN, 10.5f));
        withDeps.setForeground(Skin.MUTED);
        hint.add(versionRow, BorderLayout.SOUTH);
        top.add(hint, BorderLayout.SOUTH);
        p.add(top, BorderLayout.NORTH);

        Skin.styleList(resultList);
        resultList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        resultList.setCellRenderer(new ProjectRenderer());
        JScrollPane scroll = new JScrollPane(resultList);
        scroll.setBorder(BorderFactory.createLineBorder(Skin.LINE));
        p.add(scroll, BorderLayout.CENTER);

        JPanel south = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        south.setOpaque(false);
        installButton.setEnabled(false);
        moreButton.setEnabled(false);
        south.add(installButton);
        south.add(moreButton);
        south.add(Skin.muted("Modrinth 公开 API，无需登录；依赖会自动补齐", 10.5f));
        p.add(south, BorderLayout.SOUTH);
        return p;
    }

    private JPanel buildPackPane() {
        JPanel p = new JPanel(new BorderLayout(0, 8));
        p.setOpaque(false);
        p.setBorder(BorderFactory.createEmptyBorder(10, 0, 6, 0));

        JPanel top = new JPanel(new BorderLayout(8, 0));
        top.setOpaque(false);
        top.add(packInfo, BorderLayout.CENTER);
        top.add(choosePackButton, BorderLayout.EAST);
        p.add(top, BorderLayout.NORTH);

        packLog.setRows(9);
        packLog.setEditable(false);
        JScrollPane scroll = Skin.scroll(packLog);
        scroll.setBorder(BorderFactory.createLineBorder(Skin.LINE));
        p.add(scroll, BorderLayout.CENTER);

        JPanel south = new JPanel(new BorderLayout(0, 6));
        south.setOpaque(false);
        JPanel keyRow = new JPanel(new BorderLayout(6, 0));
        keyRow.setOpaque(false);
        cfKeyField.setToolTipText("CurseForge API Key（仅安装 CurseForge 包需要，免费申请）");
        cfKeyField.setText(config.getCurseForgeKey());
        keyRow.add(cfKeyField, BorderLayout.CENTER);
        keyRow.add(cfKeySave, BorderLayout.EAST);
        south.add(keyRow, BorderLayout.NORTH);
        JPanel actions = new JPanel(new BorderLayout(8, 0));
        actions.setOpaque(false);
        actions.add(Skin.muted("支持 Modrinth .mrpack / MultiMC·Prism / CurseForge(需 Key) / 纯压缩包；"
                + "每个整合包装到独立实例目录，mods 与存档互不干扰。", 10.5f), BorderLayout.CENTER);
        installPackButton.setEnabled(false);
        actions.add(installPackButton, BorderLayout.EAST);
        south.add(actions, BorderLayout.CENTER);
        p.add(south, BorderLayout.SOUTH);
        return p;
    }

    // ---------------------------------------------------------------- 已安装模组

    private File modsDir() {
        String instance = config.getInstanceDir(versionId);
        return Mods.resolveModsDir(gameDir, versionId, instance, true);
    }

    private void reloadMods() {
        File dir = modsDir();
        modsPath.setText("目录：" + dir.getAbsolutePath());
        List<Mods.ModFile> all = Mods.list(dir);
        String text = filter.getText().trim().toLowerCase();
        Mods.ModFile keep = modList.getSelectedValue();
        modModel.clear();
        int enabled = 0;
        for (Mods.ModFile mod : all) {
            if (mod.enabled) {
                enabled++;
            }
            if (text.isEmpty() || mod.name.toLowerCase().contains(text)
                    || mod.fileName().toLowerCase().contains(text)) {
                modModel.addElement(mod);
            }
        }
        modsCount.setText(all.size() + " 个模组（启用 " + enabled + "）");
        if (keep != null) {
            for (int i = 0; i < modModel.size(); i++) {
                if (modModel.get(i).file.equals(keep.file)) {
                    modList.setSelectedIndex(i);
                    break;
                }
            }
        }
        onModSelected();
    }

    private void onModSelected() {
        Mods.ModFile mod = modList.getSelectedValue();
        boolean has = mod != null && !busy;
        toggleButton.setEnabled(has);
        deleteButton.setEnabled(has);
        updateButton.setEnabled(!busy);
        toggleButton.setText(mod != null && !mod.enabled ? "启用" : "禁用");
    }

    private void toggleSelected() {
        Mods.ModFile mod = modList.getSelectedValue();
        if (mod == null) {
            return;
        }
        boolean target = !mod.enabled;
        if (!Mods.setEnabled(mod, target)) {
            showError("操作失败", "无法重命名文件，可能被游戏占用：" + mod.fileName());
            return;
        }
        changed = true;
        statusLabel.setText((target ? "已启用：" : "已禁用：") + mod.name);
        reloadMods();
    }

    private void deleteSelected() {
        Mods.ModFile mod = modList.getSelectedValue();
        if (mod == null) {
            return;
        }
        if (!ConfirmDialog.ask(this, "删除模组", "确定删除 " + mod.fileName() + " 吗？", "删除")) {
            return;
        }
        if (!Mods.delete(mod)) {
            showError("删除失败", "无法删除文件，可能被游戏占用：" + mod.fileName());
            return;
        }
        changed = true;
        statusLabel.setText("已删除：" + mod.name);
        reloadMods();
    }

    private void openFolder() {
        final File dir = modsDir();
        try {
            if (java.awt.Desktop.isDesktopSupported()
                    && java.awt.Desktop.getDesktop().isSupported(java.awt.Desktop.Action.OPEN)) {
                java.awt.Desktop.getDesktop().open(dir);
                return;
            }
        } catch (Exception ignored) {
            // 继续尝试命令行。
        }
        for (String cmd : new String[]{"xdg-open", "open", "explorer"}) {
            try {
                new ProcessBuilder(cmd, dir.getAbsolutePath()).start();
                return;
            } catch (Exception ignored) {
                // 尝试下一个。
            }
        }
        showError("无法打开目录", dir.getAbsolutePath());
    }

    // ---------------------------------------------------------------- 下载模组

    private void doSearch() {
        if (busy) {
            return;
        }
        searchOffset = 0;
        performSearch(false);
    }

    private void loadMore() {
        if (busy || !canLoadMore) {
            return;
        }
        performSearch(true);
    }

    /** @param append true 表示「加载更多」，保留已有结果 */
    private void performSearch(final boolean append) {
        final String text = query.getText().trim();
        final String loader = Mods.loaderOf(gameDir, versionId);
        final String mc = Mods.mcVersionOf(gameDir, versionId);
        if (text.isEmpty()) {
            searchStatus.setText("请输入关键词，例如 sodium、jei、iris");
            return;
        }
        final Modrinth.Sort sort = (Modrinth.Sort) sortCombo.getSelectedItem();
        final int offset = append ? searchOffset : 0;
        setBusy(true, append ? "正在加载更多…" : "正在搜索 " + text + " …");
        searchStatus.setText("正在搜索（" + (loader == null ? "任意加载器" : loader)
                + (mc == null ? "" : " · " + mc) + "）…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                List<Modrinth.Project> found;
                String error = null;
                try {
                    found = Modrinth.search(text, loader, mc, sort, 20, offset);
                } catch (Exception e) {
                    found = new ArrayList<Modrinth.Project>();
                    error = brief(e.getMessage());
                }
                final List<Modrinth.Project> result = found;
                final String fail = error;
                SwingUtilities.invokeLater(new Runnable() {
                    @Override
                    public void run() {
                        if (!append) {
                            resultModel.clear();
                            resultIndex.clear();
                            versionCombo.removeAllItems();
                        }
                        java.util.Set<String> seen = new java.util.HashSet<String>();
                        for (Modrinth.Project p : resultIndex) {
                            seen.add(p.slug);
                        }
                        for (Modrinth.Project p : result) {
                            if (seen.add(p.slug)) {
                                resultModel.addElement(p);
                                resultIndex.add(p);
                            }
                        }
                        searchOffset = resultIndex.size();
                        canLoadMore = result.size() >= 20;
                        installButton.setEnabled(false);
                        setBusy(false, resultIndex.isEmpty()
                                ? (fail == null ? "没有找到匹配的模组" : "搜索失败：" + fail)
                                : "共 " + resultIndex.size() + " 个结果（已按当前加载器 / 版本过滤）");
                        searchStatus.setText(resultIndex.isEmpty()
                                ? (fail == null ? "换个关键词试试，或检查当前版本是否为原版（原版不能装模组）"
                                        : "搜索失败：" + fail)
                                : "排序：" + (sort == null ? "相关性" : sort.label)
                                        + " · 选中条目可选择具体版本并安装");
                    }
                });
            }
        }, "modrinth-search").start();
    }

    /** 选中搜索结果后拉取该模组与当前版本匹配的文件列表。 */
    private void loadVersionsForSelection() {
        final Modrinth.Project project = resultList.getSelectedValue();
        final int token = ++versionToken;
        versionCombo.removeAllItems();
        if (project == null) {
            return;
        }
        final String loader = Mods.loaderOf(gameDir, versionId);
        final String mc = Mods.mcVersionOf(gameDir, versionId);
        new Thread(new Runnable() {
            @Override
            public void run() {
                List<Modrinth.Version> versions;
                try {
                    versions = Modrinth.versions(project.slug, loader, mc);
                } catch (Exception e) {
                    versions = new ArrayList<Modrinth.Version>();
                }
                final List<Modrinth.Version> result = versions;
                SwingUtilities.invokeLater(new Runnable() {
                    @Override
                    public void run() {
                        if (token != versionToken) {
                            return;
                        }
                        versionCombo.removeAllItems();
                        for (Modrinth.Version v : result) {
                            versionCombo.addItem(v);
                        }
                        searchStatus.setText(result.isEmpty()
                                ? "该模组没有适配当前版本的文件"
                                : project.title + " · " + result.size() + " 个可用文件");
                    }
                });
            }
        }, "modrinth-versions").start();
    }

    private void installSelected() {
        final Modrinth.Project project = resultList.getSelectedValue();
        if (project == null || busy) {
            return;
        }
        final String loader = Mods.loaderOf(gameDir, versionId);
        final String mc = Mods.mcVersionOf(gameDir, versionId);
        final File dir = modsDir();
        final Modrinth.Version chosen = (Modrinth.Version) versionCombo.getSelectedItem();
        final boolean deps = withDeps.isSelected();
        setBusy(true, "正在准备 " + project.title + " …");
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Modrinth.Version target = chosen;
                    if (target == null) {
                        List<Modrinth.Version> versions = Modrinth.versions(project.slug, loader, mc);
                        target = Modrinth.newest(versions);
                    }
                    if (target == null) {
                        throw new Exception("该模组没有适配 " + (mc == null ? "当前版本" : mc) + " 的文件");
                    }
                    final Modrinth.Version version = target;
                    status("正在下载 " + version.fileName + " …");
                    HttpUtil.ProgressCallback pc = new HttpUtil.ProgressCallback() {
                        @Override
                        public void onProgress(long downloaded, long total) {
                            progress(downloaded, total);
                        }
                    };
                    List<File> files;
                    if (deps) {
                        files = Modrinth.installWithDependencies(version, dir, loader, mc,
                                new Modrinth.Listener() {
                                    @Override
                                    public void onLog(String line) {
                                        appendPack(line);
                                    }

                                    @Override
                                    public void onStatus(String s) {
                                        status(s);
                                    }
                                }, pc, NEVER);
                    } else {
                        files = new ArrayList<File>();
                        files.add(Modrinth.install(version, dir, null, pc, NEVER));
                    }
                    changed = true;
                    final StringBuilder names = new StringBuilder();
                    for (File f : files) {
                        if (names.length() > 0) {
                            names.append("、");
                        }
                        names.append(f.getName());
                    }
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            setBusy(false, "已安装 " + files.size() + " 个文件：" + names);
                            reloadMods();
                        }
                    });
                } catch (final Exception ex) {
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            setBusy(false, "安装失败：" + brief(ex.getMessage()));
                            showError("安装失败", ex.getMessage());
                        }
                    });
                }
            }
        }, "modrinth-install").start();
    }

    // ---------------------------------------------------------------- 更新检查

    private void checkUpdates() {
        if (busy) {
            return;
        }
        final List<Mods.ModFile> all = Mods.list(modsDir());
        if (all.isEmpty()) {
            statusLabel.setText("没有已安装模组，无需检查更新");
            return;
        }
        final String loader = Mods.loaderOf(gameDir, versionId);
        final String mc = Mods.mcVersionOf(gameDir, versionId);
        setBusy(true, "正在检查 " + all.size() + " 个模组的更新…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<Modrinth.Update> updates = Modrinth.checkUpdates(all, loader, mc,
                        new Modrinth.Listener() {
                            @Override
                            public void onLog(String line) {
                                appendPack(line);
                            }

                            @Override
                            public void onStatus(String s) {
                                status(s);
                            }
                        });
                SwingUtilities.invokeLater(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false, updates.isEmpty()
                                ? "所有模组都是最新版本" : "发现 " + updates.size() + " 个可更新模组");
                        if (!updates.isEmpty()) {
                            showUpdates(updates, loader, mc);
                        }
                    }
                });
            }
        }, "modrinth-updates").start();
    }

    /** 更新列表对话框：多选后一次性更新。 */
    private void showUpdates(final List<Modrinth.Update> updates, final String loader,
                             final String mc) {
        final JDialog dialog = new JDialog(this, "模组更新", Dialog.ModalityType.APPLICATION_MODAL);
        JPanel root = new JPanel(new BorderLayout(0, 10));
        root.setBackground(Skin.CARD);
        root.setBorder(BorderFactory.createEmptyBorder(14, 16, 12, 16));
        root.add(Skin.strong("可更新的模组（" + updates.size() + "）", 14f), BorderLayout.NORTH);
        final DefaultListModel<Modrinth.Update> model = new DefaultListModel<Modrinth.Update>();
        for (Modrinth.Update u : updates) {
            model.addElement(u);
        }
        final JList<Modrinth.Update> list = new JList<Modrinth.Update>(model);
        Skin.styleList(list);
        list.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        JScrollPane scroll = new JScrollPane(list);
        scroll.setBorder(BorderFactory.createLineBorder(Skin.LINE));
        scroll.setPreferredSize(new Dimension(560, 220));
        root.add(scroll, BorderLayout.CENTER);

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        actions.setOpaque(false);
        JButton cancel = Skin.button("关闭", false);
        cancel.addActionListener(e -> dialog.dispose());
        JButton apply = Skin.button("更新所选", true);
        apply.addActionListener(e -> {
            List<Modrinth.Update> chosen = list.getSelectedValuesList();
            if (chosen == null || chosen.isEmpty()) {
                chosen = updates;
            }
            dialog.dispose();
            applyUpdates(chosen, loader, mc);
        });
        actions.add(cancel);
        actions.add(apply);
        root.add(actions, BorderLayout.SOUTH);
        dialog.setContentPane(root);
        dialog.pack();
        dialog.setLocationRelativeTo(this);
        dialog.setVisible(true);
    }

    private void applyUpdates(final List<Modrinth.Update> chosen, final String loader,
                              final String mc) {
        final File dir = modsDir();
        setBusy(true, "正在更新 " + chosen.size() + " 个模组…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                int ok = 0;
                StringBuilder failed = new StringBuilder();
                for (Modrinth.Update update : chosen) {
                    try {
                        File file = Modrinth.install(update.latest, dir, null, null, NEVER);
                        if (update.installed != null && update.installed.file != null
                                && !update.installed.file.equals(file)
                                && !update.installed.file.getName().equals(file.getName())) {
                            update.installed.file.delete();
                        }
                        ok++;
                        appendPack("已更新：" + update.projectTitle + " → " + file.getName());
                    } catch (Exception e) {
                        failed.append(update.projectTitle).append("：").append(brief(e.getMessage()))
                                .append('\n');
                    }
                }
                final int success = ok;
                final String failText = failed.toString();
                SwingUtilities.invokeLater(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false, "已更新 " + success + " 个模组"
                                + (failText.isEmpty() ? "" : "，失败 " + failText.split("\n").length));
                        changed = true;
                        reloadMods();
                        if (!failText.isEmpty()) {
                            new MessageDialog(ModsDialog.this, "部分模组更新失败", failText, true)
                                    .setVisible(true);
                        }
                    }
                });
            }
        }, "modrinth-update").start();
    }

    // ---------------------------------------------------------------- 整合包

    private void choosePack() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("选择整合包（.mrpack / .zip）");
        chooser.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter(
                "整合包 (*.mrpack, *.zip)", "mrpack", "zip"));
        chooser.setAcceptAllFileFilterUsed(true);
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION
                || chooser.getSelectedFile() == null) {
            return;
        }
        File file = chooser.getSelectedFile();
        try {
            Modpack.Result info = Modpack.describe(file);
            packFile = file;
            packInfo.setText(info.packName + " " + info.packVersion + " · " + info.format.label
                    + " · Minecraft " + (info.mcVersion == null || info.mcVersion.isEmpty()
                            ? "（沿用当前版本）" : info.mcVersion)
                    + " · " + info.loaderName + " · " + info.files + " 个文件");
            installPackButton.setEnabled(true);
            packLog.setText("");
            appendPack("实例 ID：" + info.packId);
            appendPack("整合包文件：" + file.getAbsolutePath());
        } catch (Exception e) {
            packFile = null;
            installPackButton.setEnabled(false);
            packInfo.setText("无法读取整合包");
            showError("无法读取整合包", e.getMessage());
        }
    }

    private void installPack() {
        if (busy || packFile == null) {
            return;
        }
        final File file = packFile;
        setBusy(true, "正在安装整合包…");
        packLog.setText("");
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Modpack.Result result = Modpack.install(file, gameDir,
                            config.getJavaPath(), config.getSegmentCount(),
                            DownloadSources.byId(config.getDownloadSource()),
                            config.getCurseForgeKey(), versionId,
                            new Modpack.Listener() {
                                @Override
                                public void onLog(String line) {
                                    appendPack(line);
                                }

                                @Override
                                public void onStatus(String status) {
                                    status(status);
                                }

                                @Override
                                public void onProgress(long done, long total) {
                                    progress(done, total);
                                }
                            }, NEVER);
                    // 实例目录相对游戏目录保存，便于整体移动
                    String path = result.instanceDir.getAbsolutePath();
                    String base = gameDir.getAbsolutePath();
                    if (path.startsWith(base + File.separator)) {
                        path = path.substring(base.length() + 1);
                    }
                    config.setInstanceDir(result.packId, path);
                    config.setVersion(result.packId);
                    config.save();
                    installedPackVersion = result.packId;
                    changed = true;
                    final String id = result.packId;
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            setBusy(false, "整合包安装完成：" + id);
                            appendPack("已切换到版本：" + id);
                            installPackButton.setEnabled(false);
                        }
                    });
                } catch (final Exception ex) {
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            setBusy(false, "整合包安装失败：" + brief(ex.getMessage()));
                            appendPack("失败：" + ex.getMessage());
                            showError("整合包安装失败", ex.getMessage());
                        }
                    });
                }
            }
        }, "modpack-install").start();
    }

    // ---------------------------------------------------------------- 状态

    private static final HttpUtil.CancelCheck NEVER = new HttpUtil.CancelCheck() {
        @Override
        public boolean isCancelled() {
            return false;
        }
    };

    private void setBusy(final boolean value, final String text) {
        busy = value;
        SwingUtilities.invokeLater(new Runnable() {
            @Override
            public void run() {
                searchButton.setEnabled(!value);
                query.setEnabled(!value);
                installButton.setEnabled(!value && resultList.getSelectedValue() != null);
                toggleButton.setEnabled(!value && modList.getSelectedValue() != null);
                deleteButton.setEnabled(!value && modList.getSelectedValue() != null);
                refreshButton.setEnabled(!value);
                updateButton.setEnabled(!value);
                moreButton.setEnabled(!value && canLoadMore);
                sortCombo.setEnabled(!value);
                versionCombo.setEnabled(!value);
                withDeps.setEnabled(!value);
                cfKeySave.setEnabled(!value);
                choosePackButton.setEnabled(!value);
                installPackButton.setEnabled(!value && packFile != null);
                statusLabel.setText(text);
                if (value) {
                    progress.setValue(0);
                } else {
                    progress.setValue(100);
                }
            }
        });
    }

    private void status(final String text) {
        SwingUtilities.invokeLater(new Runnable() {
            @Override
            public void run() {
                statusLabel.setText(text);
            }
        });
    }

    private void progress(final long done, final long total) {
        if (total <= 0) {
            return;
        }
        final int pct = (int) Math.max(0, Math.min(100, done * 100 / total));
        SwingUtilities.invokeLater(new Runnable() {
            @Override
            public void run() {
                progress.setValue(pct);
            }
        });
    }

    private void appendPack(final String line) {
        if (line == null) {
            return;
        }
        SwingUtilities.invokeLater(new Runnable() {
            @Override
            public void run() {
                String text = packLog.getText();
                StringBuilder sb = new StringBuilder(text == null ? "" : text);
                if (sb.length() > 40000) {
                    sb.setLength(0);
                }
                sb.append(line).append('\n');
                packLog.setText(sb.toString());
                packLog.setCaretPosition(packLog.getDocument().getLength());
            }
        });
    }

    private void showError(String title, String message) {
        new MessageDialog(this, title, message, true).setVisible(true);
    }

    private static String brief(String msg) {
        if (msg == null) {
            return "";
        }
        String s = msg.replace('\n', ' ').trim();
        return s.length() > 140 ? s.substring(0, 140) + "…" : s;
    }

    /** 已安装模组行。 */
    private final class ModRenderer extends JPanel
            implements javax.swing.ListCellRenderer<Mods.ModFile> {
        private final JLabel title = new JLabel();
        private final JLabel tag = new JLabel();

        ModRenderer() {
            super(new BorderLayout());
            setOpaque(true);
            title.setFont(Theme.font(Font.BOLD, 12f));
            tag.setFont(Theme.font(Font.PLAIN, 10f));
            tag.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 8));
            add(title, BorderLayout.WEST);
            add(tag, BorderLayout.EAST);
            setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 0));
        }

        @Override
        public Component getListCellRendererComponent(JList<? extends Mods.ModFile> list,
                                                      Mods.ModFile value, int index,
                                                      boolean selected, boolean focus) {
            title.setText(value == null ? "" : value.label());
            title.setForeground(value != null && !value.enabled ? Skin.MUTED : Skin.TEXT);
            String loader = value == null ? "" : value.loader;
            tag.setText(value == null ? "" : (value.enabled ? "" : "已禁用") + loader);
            tag.setForeground(Theme.ACCENT_DARK);
            setBackground(selected ? new Color(0xEF, 0xE2, 0xD8) : Skin.FIELD);
            setToolTipText(value == null ? null : value.description);
            return this;
        }
    }

    /** Modrinth 搜索结果行。 */
    private final class ProjectRenderer extends JPanel
            implements javax.swing.ListCellRenderer<Modrinth.Project> {
        private final JLabel title = new JLabel();
        private final JLabel meta = new JLabel();

        ProjectRenderer() {
            super(new BorderLayout(8, 0));
            setOpaque(true);
            title.setFont(Theme.font(Font.BOLD, 12f));
            meta.setFont(Theme.font(Font.PLAIN, 10.5f));
            meta.setForeground(Skin.MUTED);
            add(title, BorderLayout.NORTH);
            add(meta, BorderLayout.CENTER);
            setBorder(BorderFactory.createEmptyBorder(5, 8, 5, 8));
        }

        @Override
        public Component getListCellRendererComponent(JList<? extends Modrinth.Project> list,
                                                      Modrinth.Project value, int index,
                                                      boolean selected, boolean focus) {
            if (value == null) {
                title.setText("");
                meta.setText("");
                return this;
            }
            title.setText(value.title);
            String desc = value.description == null ? "" : value.description;
            if (desc.length() > 110) {
                desc = desc.substring(0, 110) + "…";
            }
            meta.setText("↓ " + compact(value.downloads) + "　" + desc);
            title.setForeground(Skin.TEXT);
            setBackground(selected ? new Color(0xEF, 0xE2, 0xD8) : Skin.FIELD);
            return this;
        }

        private String compact(long n) {
            if (n >= 10000000L) {
                return (n / 1000000L) + "M";
            }
            if (n >= 10000L) {
                return (n / 1000L) + "K";
            }
            return String.valueOf(n);
        }
    }

    /** 供测试/诊断：当前使用的模组目录。 */
    public File currentModsDir() {
        return modsDir();
    }

    /** 供测试/诊断：当前版本推断出的加载器与 Minecraft 版本。 */
    public String describeTarget() {
        String loader = Mods.loaderOf(gameDir, versionId);
        String mc = Mods.mcVersionOf(gameDir, versionId);
        return (loader == null ? "原版" : loader) + " · " + (mc == null ? "未知" : mc);
    }
}
