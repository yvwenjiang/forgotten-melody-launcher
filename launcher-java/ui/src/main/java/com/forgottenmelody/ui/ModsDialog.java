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
import com.forgottenmelody.mc.BulkDownload;
import com.forgottenmelody.mc.CurseForge;
import com.forgottenmelody.mc.Favorites;
import com.forgottenmelody.mc.DownloadSources;
import com.forgottenmelody.mc.Isolation;
import com.forgottenmelody.mc.Modpack;
import com.forgottenmelody.mc.Modrinth;
import com.forgottenmelody.mc.PackTuning;
import com.forgottenmelody.mc.Translator;
import com.forgottenmelody.mc.Mods;
import com.forgottenmelody.mc.Paths;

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
    private final JButton triageButton = Skin.button("智能归类（实验）", false);
    private final JButton folderButton = Skin.button("打开目录", false);
    private final JButton updateButton = Skin.button("检查更新", false);
    private final JButton depsButton = Skin.button("补全依赖", false);

    // 下载模组
    private final JTextField query = Skin.field("");
    private final DefaultListModel<Modrinth.Project> resultModel =
            new DefaultListModel<Modrinth.Project>();
    private final JList<Modrinth.Project> resultList = new JList<Modrinth.Project>(resultModel);
    private final JButton searchButton = Skin.button("搜索", true);
    private final JButton installButton = Skin.button("安装所选", false);
    private final JButton prevPageButton = Skin.button("‹ 上一页", false);
    private final JButton nextPageButton = Skin.button("下一页 ›", false);
    private final JLabel pageLabel = Skin.muted("第 1 页", 10.5f);
    private final JComboBox<Modrinth.Sort> sortCombo = new JComboBox<Modrinth.Sort>(Modrinth.Sort.values());
    private final JComboBox<String> gameVersionCombo = new JComboBox<String>();
    private final JComboBox<Modrinth.Version> versionCombo = new JComboBox<Modrinth.Version>();
    private final JCheckBox withDeps = new JCheckBox("自动安装必需依赖", true);
    private final JLabel searchStatus = Skin.muted("输入关键词后回车搜索；未输入时显示热门推荐", 10.5f);
    private final JComboBox<String> sourceCombo = new JComboBox<String>(
            new String[]{"Modrinth", "CurseForge"});
    private final javax.swing.JCheckBox filterToggle = new javax.swing.JCheckBox("按当前版本过滤", true);
    private final javax.swing.JTextArea detail = Skin.textArea("", false);
    private final JLabel speedLabel = Theme.label(" ", 10.5f, Skin.MUTED);
    private final SpeedMeter speed = new SpeedMeter();
    private javax.swing.JSplitPane searchSplit;
    private final java.util.List<Modrinth.Project> resultIndex = new ArrayList<Modrinth.Project>();
    private volatile int searchOffset;
    /** 每页条数。 */
    private static final int PAGE_SIZE = 20;
    /** 正在翻页：翻页时 performSearch 不能把页码重置回 1。 */
    private boolean searchPaging;

    /** 翻页状态（推荐 / 关键词搜索共用，模式随页面保持）。 */
    private final com.forgottenmelody.mc.Pager pager =
            new com.forgottenmelody.mc.Pager(PAGE_SIZE);
    private volatile int searchToken;
    private volatile int versionToken;
    private volatile boolean canLoadMore;

    // 整合包
    private final JLabel packInfo = Theme.label("尚未选择整合包文件", 11.5f, Skin.MUTED);
    private final JTextArea packLog = Skin.textArea("", false);
    private final JButton choosePackButton = Skin.button("选择整合包…", false);
    private final JTextField packQuery = Skin.field("");
    private final JButton packSearchButton = Skin.button("搜索在线整合包", true);
    private final JButton packPrevButton = Skin.button("‹", false);
    private final JButton packNextButton = Skin.button("›", false);
    private final JLabel packPageLabel = Skin.muted("1/1", 10.5f);
    private final com.forgottenmelody.mc.Pager packPager =
            new com.forgottenmelody.mc.Pager(PAGE_SIZE);
    private final JButton packOnlineButton = Skin.button("下载并安装", false);
    private final DefaultListModel<Modrinth.Project> packModel =
            new DefaultListModel<Modrinth.Project>();
    private final JList<Modrinth.Project> packList = new JList<Modrinth.Project>(packModel);
    private final JLabel packOnlineHint = Skin.muted("从 Modrinth 直接下载整合包（.mrpack）", 10.5f);
    private final JComboBox<Modrinth.Version> packVersionCombo =
            new JComboBox<Modrinth.Version>();
    private final JButton installPackButton = Skin.button("安装整合包", true);
    /** 实例文件夹名（可留空 = 用整合包自带名字）。 */
    private final javax.swing.JTextField instanceNameField = new javax.swing.JTextField();

    private final JProgressBar progress = new JProgressBar();
    private final JLabel statusLabel = Theme.label(" ", 11f, Skin.MUTED);

    // 收藏
    private final DefaultListModel<Favorites.Item> favModel =
            new DefaultListModel<Favorites.Item>();
    private final JList<Favorites.Item> favList = new JList<Favorites.Item>(favModel);
    private final JComboBox<Modrinth.Version> favVersionCombo = new JComboBox<Modrinth.Version>();
    private final JButton favInstallButton = Skin.button("安装收藏", false);
    private final JButton favRemoveButton = Skin.button("取消收藏", false);
    private final JLabel favStatus = Skin.muted("收藏的模组 / 整合包 / 材质包 / 光影包会列在这里", 10.5f);
    private final JButton favoriteButton = Skin.button("收藏", false);
    private volatile int favToken;

    private volatile boolean busy;
    private volatile boolean packBusy;
    private int modsToken;
    private int packDetailToken;
    private File packFile;
    private String installedPackVersion;
    private boolean changed;

    public ModsDialog(Window owner, ConfigStore config, File gameDir, String versionId) {
        this(owner, config, gameDir, versionId, null);
    }

    /**
     * @param autoPack 拖入窗口的整合包；非空时打开后立即安装
     */
    public ModsDialog(Window owner, ConfigStore config, File gameDir, String versionId,
                      File autoPack) {
        super(owner, "模组和整合包", Dialog.ModalityType.APPLICATION_MODAL);
        this.config = config;
        this.gameDir = gameDir;
        this.versionId = versionId;

        JPanel root = new JPanel(new BorderLayout(0, 10));
        root.setBackground(Skin.CARD);
        root.setBorder(BorderFactory.createEmptyBorder(14, 16, 12, 16));

        JPanel head = new JPanel(new BorderLayout());
        head.setOpaque(false);
        head.add(Skin.strong("模组和整合包", 16f), BorderLayout.WEST);
        head.add(Theme.label(versionId, 11f, Skin.MUTED), BorderLayout.EAST);
        root.add(head, BorderLayout.NORTH);

        JTabbedPane tabs = new JTabbedPane();
        tabs.setFont(Theme.font(Font.PLAIN, 11.5f));
        tabs.addTab("已安装模组", buildInstalledPane());
        tabs.addTab("下载模组", buildSearchPane());
        final File instance = modsDir().getParentFile();
        final String mcForPacks = Mods.mcVersionOf(gameDir, versionId);
        tabs.addTab("材质包", new ContentBrowser(instance, mcForPacks, config,
                "resourcepack", "resourcepacks", "材质包"));
        tabs.addTab("光影包", new ContentBrowser(instance, mcForPacks, config,
                "shader", "shaderpacks", "光影包"));
        tabs.addTab("整合包", buildPackPane());
        tabs.addTab("收藏", buildFavoritesPane());
        tabs.addChangeListener(e -> {
            // 首次切到「整合包」时才加载推荐，打开对话框更快。
            if (tabs.getSelectedIndex() == 4 && packModel.isEmpty() && !packBusy) {
                searchPacks("");
            }
            if (tabs.getSelectedIndex() == 5) {
                reloadFavorites();
            }
        });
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
        GlassDialog.wrap(this);
        pack();
        // 页签内容随功能增加变高：按首选尺寸撑开，避免底部按钮/文字被裁
        setSize(new Dimension(Math.max(880, getWidth()), Math.max(690, getHeight())));
        UiScale.fitToScreen(this, 820, 620);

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
        triageButton.setToolTipText("实验：元数据缺失的模组会去实例日志/崩溃报告里找 modid，"
                + "未识别与崩溃嫌疑的可归类到子目录（设置 → 实验室里开启）");
        triageButton.addActionListener(e -> {
            try {
                new ModTriageDialog(this, config, gameDir, versionId).setVisible(true);
                reloadMods();
            } catch (Throwable t) {
                showError("智能归类失败", String.valueOf(t));
            }
        });
        toggleButton.addActionListener(e -> toggleSelected());
        deleteButton.addActionListener(e -> deleteSelected());
        refreshButton.addActionListener(e -> reloadMods());
        folderButton.addActionListener(e -> openFolder());
        updateButton.addActionListener(e -> checkUpdates());
        depsButton.addActionListener(e -> completeDependencies());
        query.addActionListener(e -> doSearch());
        searchButton.addActionListener(e -> doSearch());
        installButton.addActionListener(e -> installSelected());
        choosePackButton.addActionListener(e -> choosePack());
        packSearchButton.addActionListener(e -> searchPacksOnline());
        packPrevButton.setEnabled(false);
        packNextButton.setEnabled(false);
        packPrevButton.addActionListener(e -> turnPackPage(-1));
        packNextButton.addActionListener(e -> turnPackPage(1));
        packQuery.addActionListener(e -> searchPacksOnline());
        packOnlineButton.addActionListener(e -> installPackOnline());
        packList.addListSelectionListener(e -> {
            packOnlineButton.setEnabled(!busy && packList.getSelectedValue() != null);
            if (!e.getValueIsAdjusting()) {
                loadPackVersions(packList.getSelectedValue());
            }
        });
        Skin.styleList(packList);
        packList.setFixedCellHeight(56);
        packList.setCellRenderer(new ProjectRenderer());
        installPackButton.addActionListener(e -> installPack());
        gameVersionCombo.addActionListener(e -> {
            if (!busy) {
                doSearch();
                if (!packQuery.getText().trim().isEmpty()) {
                    searchPacks(packQuery.getText().trim());
                }
            }
        });
        prevPageButton.addActionListener(e -> goPage(-1));
        nextPageButton.addActionListener(e -> goPage(1));
        filterToggle.addActionListener(e -> {
            if (!busy) {
                doSearch();
            }
        });
        sourceCombo.addActionListener(e -> {
            if (!busy) {
                doSearch();
            }
        });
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
            updateFavoriteButton();
            loadVersionsForSelection();
        });
        favoriteButton.addActionListener(e -> toggleFavorite());
        favList.addListSelectionListener(e -> {
            favInstallButton.setEnabled(!busy && favList.getSelectedValue() != null);
            favRemoveButton.setEnabled(favList.getSelectedValue() != null);
            if (!e.getValueIsAdjusting()) {
                loadFavoriteVersions(favList.getSelectedValue());
            }
        });
        favInstallButton.addActionListener(e -> installFavorite());
        favRemoveButton.addActionListener(e -> removeFavorite());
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

        installDropTarget();
        reloadMods();
        SwingUtilities.invokeLater(() -> {
            if (searchSplit != null) {
                searchSplit.setDividerLocation(0.66);
            }
            autoLoadRecommendations();
            if (autoPack != null) {
                selectPackFile(autoPack);
                installPack();
            }
        });
    }

    /** 拖入 .jar 自动装模组，拖入整合包自动安装。 */
    private void installDropTarget() {
        setTransferHandler(new javax.swing.TransferHandler() {
            @Override
            public boolean canImport(TransferSupport support) {
                return support.isDataFlavorSupported(java.awt.datatransfer.DataFlavor.javaFileListFlavor);
            }

            @Override
            public boolean importData(TransferSupport support) {
                if (!canImport(support)) {
                    return false;
                }
                try {
                    @SuppressWarnings("unchecked")
                    java.util.List<File> files = (java.util.List<File>) support.getTransferable()
                            .getTransferData(java.awt.datatransfer.DataFlavor.javaFileListFlavor);
                    return handleDropped(files);
                } catch (Exception e) {
                    statusLabel.setText("拖入失败：" + e.getMessage());
                    return false;
                }
            }
        });
    }

    private boolean handleDropped(java.util.List<File> files) {
        if (files == null || files.isEmpty()) {
            return false;
        }
        File pack = null;
        int mods = 0;
        StringBuilder errors = new StringBuilder();
        for (File file : files) {
            String name = file.getName().toLowerCase(java.util.Locale.ROOT);
            if (name.endsWith(".jar") || name.endsWith(".jar.disabled")) {
                try {
                    Mods.installJar(modsDir(), file);
                    mods++;
                } catch (Exception e) {
                    errors.append(file.getName()).append("：").append(brief(e.getMessage())).append('\n');
                }
            } else if (name.endsWith(".mrpack") || name.endsWith(".zip")) {
                pack = file;
            } else {
                errors.append(file.getName()).append("：不支持的格式\n");
            }
        }
        if (mods > 0) {
            changed = true;
            reloadMods();
            statusLabel.setText("已安装 " + mods + " 个模组");
        }
        if (pack != null) {
            selectPackFile(pack);
            installPack();
        }
        if (errors.length() > 0) {
            showError("部分文件未安装", errors.toString());
        }
        return mods > 0 || pack != null;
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
        buttons.add(depsButton);
        buttons.add(triageButton);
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
        Skin.styleCombo(gameVersionCombo);
        gameVersionCombo.setPreferredSize(new Dimension(116, 30));
        gameVersionCombo.setToolTipText("按哪个 Minecraft 版本搜索 / 下载（可自由选择）");
        fillGameVersions();
        JPanel searchRow = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        searchRow.setOpaque(false);
        searchRow.add(gameVersionCombo);
        searchRow.add(sortCombo);
        searchRow.add(searchButton);
        top.add(searchRow, BorderLayout.EAST);
        JPanel hint = new JPanel(new BorderLayout(0, 4));
        hint.setOpaque(false);
        hint.add(searchStatus, BorderLayout.NORTH);

        JPanel sourceRow = new JPanel(new BorderLayout(6, 0));
        sourceRow.setOpaque(false);
        Skin.styleCombo(sourceCombo);
        sourceCombo.setPreferredSize(new Dimension(116, 28));
        sourceCombo.setToolTipText("模组来源：Modrinth（无需 Key）或 CurseForge（需 API Key）");
        sourceRow.add(sourceCombo, BorderLayout.WEST);
        JPanel filterBox = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 10, 0));
        filterBox.setOpaque(false);
        filterToggle.setOpaque(false);
        filterToggle.setFont(Theme.font(Font.PLAIN, 10.5f));
        filterToggle.setForeground(Skin.MUTED);
        filterToggle.setToolTipText("关闭后不限制加载器与 Minecraft 版本，可浏览全部模组");
        filterBox.add(filterToggle);
        filterBox.add(withDeps);
        sourceRow.add(filterBox, BorderLayout.CENTER);
        hint.add(sourceRow, BorderLayout.SOUTH);

        JPanel versionRow = new JPanel(new BorderLayout(6, 0));
        versionRow.setOpaque(false);
        Skin.styleCombo(versionCombo);
        versionCombo.setToolTipText("选择要安装的文件版本（默认最新适配版）");
        versionRow.add(versionCombo, BorderLayout.CENTER);
        withDeps.setOpaque(false);
        withDeps.setFont(Theme.font(Font.PLAIN, 10.5f));
        withDeps.setForeground(Skin.MUTED);
        hint.add(versionRow, BorderLayout.CENTER);

        top.add(hint, BorderLayout.SOUTH);
        p.add(top, BorderLayout.NORTH);

        Skin.styleList(resultList);
        resultList.setFixedCellHeight(58);
        resultList.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        resultList.setCellRenderer(new ProjectRenderer());
        JScrollPane scroll = new JScrollPane(resultList);
        scroll.setBorder(BorderFactory.createLineBorder(Skin.LINE));

        detail.setRows(4);
        detail.setEditable(false);
        detail.setLineWrap(true);
        detail.setWrapStyleWord(true);
        detail.setFont(Theme.font(Font.PLAIN, 10.5f));
        detail.setText("选中一个模组即可查看简介与可用文件版本。");
        JScrollPane detailScroll = Skin.scroll(detail);
        detailScroll.setBorder(BorderFactory.createLineBorder(Skin.LINE));
        detailScroll.setPreferredSize(new Dimension(10, 92));

        searchSplit = new javax.swing.JSplitPane(
                javax.swing.JSplitPane.VERTICAL_SPLIT, scroll, detailScroll);
        searchSplit.setResizeWeight(0.66);
        searchSplit.setDividerSize(6);
        searchSplit.setBorder(null);
        searchSplit.setOpaque(false);
        p.add(searchSplit, BorderLayout.CENTER);

        JPanel south = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        south.setOpaque(false);
        installButton.setEnabled(false);
        prevPageButton.setEnabled(false);
        nextPageButton.setEnabled(false);
        south.add(installButton);
        south.add(favoriteButton);
        south.add(prevPageButton);
        south.add(pageLabel);
        south.add(nextPageButton);
        south.add(speedLabel);
        p.add(south, BorderLayout.SOUTH);
        return p;
    }

    // ---------------------------------------------------------------- 收藏

    private JPanel buildFavoritesPane() {
        JPanel p = new JPanel(new BorderLayout(0, 8));
        p.setOpaque(false);
        p.setBorder(BorderFactory.createEmptyBorder(10, 0, 6, 0));

        final JLabel head = Skin.muted(
                "在「下载模组 / 材质包 / 光影包 / 整合包」里点「收藏」即可加入这里，"
                        + "换版本或重装时不必再搜索。", 10.5f);
        p.add(head, BorderLayout.NORTH);

        Skin.styleList(favList);
        favList.setFixedCellHeight(58);
        favList.setCellRenderer(new FavoriteRenderer());
        JScrollPane scroll = new JScrollPane(favList);
        scroll.setBorder(BorderFactory.createLineBorder(Skin.LINE));
        p.add(scroll, BorderLayout.CENTER);

        JPanel bottom = new JPanel(new BorderLayout(6, 0));
        bottom.setOpaque(false);
        Skin.styleCombo(favVersionCombo);
        favVersionCombo.setToolTipText("选择要安装的文件版本（默认最新适配版）");
        bottom.add(favVersionCombo, BorderLayout.CENTER);
        JPanel buttons = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.RIGHT, 6, 0));
        buttons.setOpaque(false);
        favInstallButton.setEnabled(false);
        favRemoveButton.setEnabled(false);
        buttons.add(favInstallButton);
        buttons.add(favRemoveButton);
        bottom.add(buttons, BorderLayout.EAST);
        p.add(bottom, BorderLayout.SOUTH);
        return p;
    }

    private void reloadFavorites() {
        favModel.clear();
        for (Favorites.Item item : Favorites.all()) {
            favModel.addElement(item);
        }
        if (favModel.isEmpty()) {
            favStatus.setText("还没有收藏。在下载列表选中资源后点「收藏」即可加入。");
        }
        updateFavoriteButton();
    }

    /** 当前选中的搜索结果是否已收藏 → 切换按钮文字。 */
    private void updateFavoriteButton() {
        Modrinth.Project project = resultList.getSelectedValue();
        if (project == null) {
            favoriteButton.setText("收藏");
            favoriteButton.setEnabled(false);
            return;
        }
        favoriteButton.setEnabled(true);
        Favorites.Item probe = Favorites.from(project, "mod");
        favoriteButton.setText(Favorites.contains(probe) ? "取消收藏" : "收藏");
    }

    private void toggleFavorite() {
        Modrinth.Project project = resultList.getSelectedValue();
        if (project == null) {
            return;
        }
        boolean added = Favorites.toggle(project, "mod");
        updateFavoriteButton();
        reloadFavorites();
        status(added ? "已收藏：" + project.title : "已取消收藏：" + project.title);
    }

    private void removeFavorite() {
        Favorites.Item item = favList.getSelectedValue();
        if (item == null) {
            return;
        }
        Favorites.remove(item);
        reloadFavorites();
        favStatus.setText("已取消收藏：" + item.title);
    }

    /** 加载收藏项的可下载文件（按当前实例的加载器 / 版本过滤）。 */
    private void loadFavoriteVersions(final Favorites.Item item) {
        final int token = ++favToken;
        favVersionCombo.removeAllItems();
        if (item == null) {
            return;
        }
        final String loader = "mod".equals(item.type) ? Mods.loaderOf(gameDir, versionId) : null;
        final String mc = Mods.mcVersionOf(gameDir, versionId);
        new Thread(new Runnable() {
            @Override
            public void run() {
                List<Modrinth.Version> versions;
                try {
                    versions = Modrinth.versions(item.slug, loader, mc);
                } catch (Exception e) {
                    versions = new ArrayList<Modrinth.Version>();
                }
                final List<Modrinth.Version> result = versions;
                SwingUtilities.invokeLater(new Runnable() {
                    @Override
                    public void run() {
                        if (token != favToken) {
                            return;
                        }
                        favVersionCombo.removeAllItems();
                        for (Modrinth.Version v : result) {
                            favVersionCombo.addItem(v);
                        }
                        favInstallButton.setEnabled(!result.isEmpty());
                        favStatus.setText(result.isEmpty()
                                ? item.title + "：没有适配当前版本的文件"
                                : item.title + " · " + result.size() + " 个文件可选");
                    }
                });
            }
        }, "favorite-versions").start();
    }

    private void installFavorite() {
        final Favorites.Item item = favList.getSelectedValue();
        if (item == null || busy) {
            return;
        }
        Object picked = favVersionCombo.getSelectedItem();
        final Modrinth.Version target = picked instanceof Modrinth.Version
                ? (Modrinth.Version) picked : null;
        if (target == null) {
            favStatus.setText("请先选择要安装的文件版本");
            return;
        }
        setBusy(true, "正在下载 " + target.fileName + " …");
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    if ("modpack".equals(item.type)) {
                        File file = Modrinth.install(target, Paths.cache(), null,
                                new HttpUtil.ProgressCallback() {
                                    @Override
                                    public void onProgress(long done, long total) {
                                        progress(done, total);
                                    }
                                }, NEVER);
                        SwingUtilities.invokeLater(new Runnable() {
                            @Override
                            public void run() {
                                setBusy(false, "已下载整合包：" + file.getName());
                                selectPackFile(file);
                                installPack();
                            }
                        });
                        return;
                    }
                    File parent = modsDir().getParentFile();
                    File dir;
                    if ("resourcepack".equals(item.type)) {
                        dir = new File(parent, "resourcepacks");
                    } else if ("shader".equals(item.type)) {
                        dir = new File(parent, "shaderpacks");
                    } else {
                        dir = modsDir();
                    }
                    final File file = Modrinth.install(target, dir, null,
                            new HttpUtil.ProgressCallback() {
                                @Override
                                public void onProgress(long done, long total) {
                                    progress(done, total);
                                }
                            }, NEVER);
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            setBusy(false, "已安装到 " + file.getParent() + "：" + file.getName());
                            reloadMods();
                        }
                    });
                } catch (final Exception ex) {
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            setBusy(false, "安装失败：" + brief(ex.getMessage()));
                            showError("安装收藏失败", ex.getMessage());
                        }
                    });
                }
            }
        }, "favorite-install").start();
    }

    /** 收藏列表渲染：44px 图标 + 标题 + 类型/简介。 */
    private final class FavoriteRenderer extends JPanel
            implements javax.swing.ListCellRenderer<Favorites.Item> {
        private final JLabel icon = new JLabel();
        private final JLabel title = new JLabel();
        private final JLabel meta = new JLabel();

        FavoriteRenderer() {
            super(new BorderLayout(8, 0));
            setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
            icon.setPreferredSize(new Dimension(44, 44));
            icon.setHorizontalAlignment(JLabel.CENTER);
            icon.setOpaque(true);
            icon.setBackground(new Color(0xEA, 0xE4, 0xDA));
            add(icon, BorderLayout.WEST);
            JPanel text = new JPanel(new java.awt.GridLayout(2, 1, 0, 2));
            text.setOpaque(false);
            title.setFont(Theme.font(Font.BOLD, 12f));
            meta.setFont(Theme.font(Font.PLAIN, 10.5f));
            text.add(title);
            text.add(meta);
            add(text, BorderLayout.CENTER);
        }

        @Override
        public java.awt.Component getListCellRendererComponent(JList<? extends Favorites.Item> list,
                                                               Favorites.Item value, int index,
                                                               boolean selected, boolean focus) {
            setBackground(selected ? new Color(0xEF, 0xE2, 0xD8) : Skin.CARD);
            title.setForeground(Skin.TEXT);
            meta.setForeground(Skin.MUTED);
            if (value == null) {
                return this;
            }
            title.setText(value.title == null ? value.slug : value.title);
            String desc = value.description == null ? "" : value.description.replace('\n', ' ');
            if (desc.length() > 90) {
                desc = desc.substring(0, 90) + "…";
            }
            meta.setText(value.typeLabel() + " · " + desc);
            javax.swing.ImageIcon cached = IconCache.get(value.iconUrl, 44, new Runnable() {
                @Override
                public void run() {
                    favList.repaint();
                }
            });
            icon.setIcon(cached);
            icon.setText(cached == null ? "" : "");
            return this;
        }
    }

    private JPanel buildPackPane() {
        JPanel p = new JPanel(new BorderLayout(0, 8));
        p.setOpaque(false);
        p.setBorder(BorderFactory.createEmptyBorder(10, 0, 6, 0));

        JPanel top = new JPanel(new BorderLayout(0, 6));
        top.setOpaque(false);
        JPanel localRow = new JPanel(new BorderLayout(8, 0));
        localRow.setOpaque(false);
        localRow.add(packInfo, BorderLayout.CENTER);
        localRow.add(choosePackButton, BorderLayout.EAST);
        top.add(localRow, BorderLayout.NORTH);

        JPanel onlineRow = new JPanel(new BorderLayout(6, 4));
        onlineRow.setOpaque(false);
        JPanel queryRow = new JPanel(new BorderLayout(6, 0));
        queryRow.setOpaque(false);
        packQuery.setToolTipText("搜索 Modrinth 上的整合包，例如 fabulously-optimized");
        queryRow.add(packQuery, BorderLayout.CENTER);
        Skin.styleCombo(packVersionCombo);
        packVersionCombo.setRenderer(new javax.swing.DefaultListCellRenderer() {
            @Override
            public java.awt.Component getListCellRendererComponent(JList<?> list, Object value,
                                                                   int index, boolean sel, boolean focus) {
                super.getListCellRendererComponent(list, value, index, sel, focus);
                if (value instanceof Modrinth.Version) {
                    setText(((Modrinth.Version) value).toString());
                } else {
                    setText("最新版本");
                }
                return this;
            }
        });
        packVersionCombo.setPreferredSize(new Dimension(178, 30));
        packVersionCombo.setToolTipText("选择要下载的整合包版本（默认最新）");
        JPanel queryButtons = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.RIGHT, 6, 0));
        queryButtons.setOpaque(false);
        queryButtons.add(packVersionCombo);
        queryButtons.add(packPrevButton);
        queryButtons.add(packPageLabel);
        queryButtons.add(packNextButton);
        queryButtons.add(packSearchButton);
        queryButtons.add(packOnlineButton);
        queryRow.add(queryButtons, BorderLayout.EAST);
        onlineRow.add(queryRow, BorderLayout.NORTH);
        onlineRow.add(packOnlineHint, BorderLayout.SOUTH);
        top.add(onlineRow, BorderLayout.SOUTH);
        p.add(top, BorderLayout.NORTH);

        JScrollPane listScroll = new JScrollPane(packList);
        listScroll.setBorder(BorderFactory.createLineBorder(Skin.LINE));
        listScroll.setPreferredSize(new Dimension(10, 96));
        packLog.setRows(6);
        packLog.setEditable(false);
        JScrollPane logScroll = Skin.scroll(packLog);
        logScroll.setBorder(BorderFactory.createLineBorder(Skin.LINE));
        javax.swing.JSplitPane split = new javax.swing.JSplitPane(
                javax.swing.JSplitPane.VERTICAL_SPLIT, listScroll, logScroll);
        split.setResizeWeight(0.42);
        split.setDividerSize(6);
        split.setBorder(null);
        split.setOpaque(false);
        p.add(split, BorderLayout.CENTER);

        JPanel south = new JPanel(new BorderLayout(0, 6));
        south.setOpaque(false);
        JPanel actions = new JPanel(new BorderLayout(8, 0));
        actions.setOpaque(false);
        actions.add(Skin.muted("支持 Modrinth .mrpack / MultiMC·Prism / CurseForge / 纯压缩包；"
                + "每个整合包装到独立实例目录，mods 与存档互不干扰。", 10.5f), BorderLayout.CENTER);
        installPackButton.setEnabled(false);
        instanceNameField.setToolTipText("实例文件夹名，可留空（默认用整合包名字+版本）");
        instanceNameField.setPreferredSize(new Dimension(190, 28));
        JPanel nameRow = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.RIGHT, 6, 0));
        nameRow.setOpaque(false);
        nameRow.add(Skin.muted("实例文件夹名：", 10.5f));
        nameRow.add(instanceNameField);
        nameRow.add(installPackButton);
        actions.add(nameRow, BorderLayout.EAST);
        south.add(actions, BorderLayout.CENTER);
        p.add(south, BorderLayout.SOUTH);
        return p;
    }

    // ---------------------------------------------------------------- 已安装模组

    private File modsDir() {
        File instance = Isolation.resolve(gameDir, versionId, config.getInstanceDir(versionId),
                config.getIsolation());
        return Mods.modsDir(instance, true);
    }

    private void reloadMods() {
        final File dir = modsDir();
        modsPath.setText("目录：" + dir.getAbsolutePath());
        // 先立刻显示文件名（不解析 jar），再后台补齐加载器/版本，避免大整合包卡住界面。
        List<Mods.ModFile> fast = Mods.listFast(dir);
        applyMods(fast, false);
        final int token = ++modsToken;
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<Mods.ModFile> full = Mods.list(dir);
                SwingUtilities.invokeLater(new Runnable() {
                    @Override
                    public void run() {
                        if (token == modsToken) {
                            applyMods(full, true);
                        }
                    }
                });
            }
        }, "mods-scan").start();
    }

    private void applyMods(List<Mods.ModFile> all, boolean detailed) {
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
        // 版本隔离提示：新装/升级后玩家可能奇怪「原来的模组不见了」。
        if (Isolation.isolates(config.getIsolation()) && all.isEmpty()
                && !modsDir().equals(new File(gameDir, "mods"))) {
            File shared = new File(new File(gameDir, "mods"), "");
            File[] sharedJars = shared.getParentFile() == null ? null : shared.getParentFile().listFiles();
            int count = 0;
            if (sharedJars != null) {
                for (File f : sharedJars) {
                    if (f.getName().toLowerCase().endsWith(".jar")) {
                        count++;
                    }
                }
            }
            if (count > 0) {
                statusLabel.setText("当前版本启用了版本隔离；.minecraft/mods 里的 " + count
                        + " 个模组不会加载（可在「启动设置 → 版本隔离」关闭或把模组移到本目录）");
            }
        }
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
        depsButton.setEnabled(!busy);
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
        pager.reset(false);
        searchOffset = 0;
        performSearch(false, false);
    }

    /** 翻页：-1 上一页，+1 下一页（保持当前是「推荐」还是「关键词搜索」）。 */
    private void goPage(int delta) {
        if (busy) {
            return;
        }
        int before = pager.page();
        int after = pager.turn(delta);
        if (after == before) {
            return;
        }
        searchOffset = pager.offset();
        searchPaging = true;
        try {
            performSearch(false, pager.isRecommend());
        } finally {
            searchPaging = false;
        }
    }

    /** 打开页签时展示热门推荐（按下载量排序），已有结果时不打扰。 */
    private void autoLoadRecommendations() {
        if (busy || !resultModel.isEmpty()) {
            return;
        }
        pager.reset(true);
        performSearch(false, true);
    }

    /** 手动切换来源/过滤条件时重新加载推荐。 */
    private void loadRecommendations() {
        if (busy) {
            return;
        }
        performSearch(false, true);
    }

    private boolean curseforge() {
        return sourceCombo.getSelectedIndex() == 1;
    }

    /** 填充「游戏版本」下拉框：本实例版本 + 全部正式版，首项为“全部版本”。 */
    private void fillGameVersions() {
        final String current = Mods.mcVersionOf(gameDir, versionId);
        gameVersionCombo.removeAllItems();
        gameVersionCombo.addItem("全部版本");
        if (current != null && !current.isEmpty()) {
            gameVersionCombo.addItem(current);
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                final java.util.List<String> versions = Modrinth.gameVersions();
                SwingUtilities.invokeLater(new Runnable() {
                    @Override
                    public void run() {
                        Object selected = gameVersionCombo.getSelectedItem();
                        for (String v : versions) {
                            boolean exists = false;
                            for (int i = 0; i < gameVersionCombo.getItemCount(); i++) {
                                if (v.equals(gameVersionCombo.getItemAt(i))) {
                                    exists = true;
                                    break;
                                }
                            }
                            if (!exists) {
                                gameVersionCombo.addItem(v);
                            }
                        }
                        if (selected != null) {
                            gameVersionCombo.setSelectedItem(selected);
                        } else {
                            gameVersionCombo.setSelectedIndex(0);
                        }
                    }
                });
            }
        }, "game-versions").start();
    }

    /** 当前选择的 Minecraft 版本；「全部版本」或过滤关闭时返回 null。 */
    private String targetMcVersion() {
        if (!filterToggle.isSelected()) {
            return null;
        }
        Object value = gameVersionCombo.getSelectedItem();
        if (value == null || "全部版本".equals(value)) {
            return Mods.mcVersionOf(gameDir, versionId);
        }
        return String.valueOf(value);
    }

    /**
     * CurseForge 访问凭据：留空也能用（自动走 api.curse.tools 公共反代），
     * 填了 Key 则走官方 API（更稳定、限速更宽松）。
     */
    private String requireCurseForgeKey() {
        String key = config.getCurseForgeKey();
        return key == null ? "" : key.trim();
    }

    /**
     * 执行搜索。
     *
     * @param append        true = 加载更多
     * @param recommend     true = 热门推荐（无关键词、按下载量）
     */
    private void performSearch(final boolean append, final boolean recommend) {
        final String text = recommend ? "" : query.getText().trim();
        if (!recommend && text.isEmpty() && pager.page() == 0) {
            loadRecommendations();
            return;
        }
        if (!append && !searchPaging) {
            pager.reset(recommend);
        }
        final boolean filter = filterToggle.isSelected();
        final String loader = filter ? Mods.loaderOf(gameDir, versionId) : null;
        final String mc = targetMcVersion();
        final Modrinth.Sort sort = recommend ? Modrinth.Sort.DOWNLOADS
                : (Modrinth.Sort) sortCombo.getSelectedItem();
        final int offset = append ? searchOffset : pager.offset();
        final boolean cf = curseforge();
        // 精选清单只在第 1 页合并，避免第 2 页又重复一遍（这就是「只更新一半」的原因）
        final boolean curated = recommend && pager.page() == 0;
        final int token = ++searchToken;
        setBusy(true, recommend ? "正在加载热门推荐…"
                : (append ? "正在加载更多…" : "正在搜索 " + text + " …"));
        searchStatus.setText((recommend ? "热门推荐" : "正在搜索")
                + "（" + (cf ? "CurseForge" : "Modrinth") + " · "
                + (loader == null ? "任意加载器" : loader)
                + (mc == null ? "" : " · " + mc) + "）…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                List<Modrinth.Project> found;
                String error = null;
                boolean fellBack = false;
                try {
                    if (cf) {
                        String key = requireCurseForgeKey();
                        found = CurseForge.search(key, text, loader, mc,
                                sort == null ? "relevance" : sort.id, offset, PAGE_SIZE);
                    } else {
                        found = Modrinth.search(text, loader, mc, sort, PAGE_SIZE, offset);
                    }
                    if (curated) {
                        // 推荐页：精选清单（性能优化 / JEI / Create / 光影…）+ 下载量排行
                        found = com.forgottenmelody.mc.Recommendations.merge(
                                com.forgottenmelody.mc.Recommendations.curated("mod", 24),
                                found, PAGE_SIZE + 24);
                    }
                } catch (Exception e) {
                    found = new ArrayList<Modrinth.Project>();
                    error = brief(e.getMessage());
                    if (cf && (requireCurseForgeKey().isEmpty() || CurseForge.isAuthError(e))) {
                        // CF 搜索没有 Key 不可用：自动改用 Modrinth，别让用户卡住
                        try {
                            found = Modrinth.search(text, loader, mc, sort, 20, offset);
                            error = null;
                            fellBack = true;
                        } catch (Exception second) {
                            found = new ArrayList<Modrinth.Project>();
                            error = brief(second.getMessage());
                        }
                    }
                }
                final List<Modrinth.Project> result = found;
                final int liveCount = found.size();
                final String fail = error;
                final boolean isRecommend = recommend;
                final boolean fallback = fellBack;
                SwingUtilities.invokeLater(new Runnable() {
                    @Override
                    public void run() {
                        if (token != searchToken) {
                            return;
                        }
                        if (!append) {
                            resultModel.clear();
                            resultIndex.clear();
                            versionCombo.removeAllItems();
                        }
                        java.util.Set<String> seen = new java.util.HashSet<String>();
                        for (Modrinth.Project p : resultIndex) {
                            seen.add(p.source + "/" + p.slug);
                        }
                        for (Modrinth.Project p : result) {
                            if (seen.add(p.source + "/" + p.slug)) {
                                resultModel.addElement(p);
                                resultIndex.add(p);
                            }
                        }
                        java.util.List<String> icons = new java.util.ArrayList<String>();
                        for (Modrinth.Project p : resultIndex) {
                            if (p.iconUrl != null) {
                                icons.add(p.iconUrl);
                            }
                        }
                        IconCache.prefetch(icons, 44);
                        if (result.isEmpty() && pager.page() > 0) {
                            // 翻过头了：自动退回上一页，别让玩家看到空白列表
                            pager.recoverFromEmpty();
                            searchOffset = pager.offset();
                            SwingUtilities.invokeLater(new Runnable() {
                                @Override
                                public void run() {
                                    searchPaging = true;
                                    try {
                                        performSearch(false, isRecommend);
                                    } finally {
                                        searchPaging = false;
                                    }
                                }
                            });
                            return;
                        }
                        pager.onResult(liveCount);
                        searchOffset = pager.offset() + PAGE_SIZE;
                        canLoadMore = pager.canNext();
                        pageLabel.setText(pager.label());
                        prevPageButton.setEnabled(pager.canPrev());
                        nextPageButton.setEnabled(pager.canNext());
                        if (fallback) {
                            sourceCombo.setSelectedIndex(0);
                            appendPack("CurseForge 搜索通道暂时不可用（MCIM 镜像 + 内置 Key 都失败），"
                                    + "已自动改用 Modrinth 搜索");
                        }
                        installButton.setEnabled(false);
                        setBusy(false, resultIndex.isEmpty()
                                ? (fail == null ? (isRecommend ? "暂时无法获取推荐" : "没有找到匹配的模组")
                                        : "搜索失败：" + fail)
                                : (isRecommend ? "热门推荐 · " + resultIndex.size() + " 个"
                                        : "共 " + resultIndex.size() + " 个结果"));
                        searchStatus.setText(resultIndex.isEmpty()
                                ? (fail == null ? "换个关键词试试，或关闭「按当前版本过滤」浏览全部模组"
                                        : "搜索失败：" + fail)
                                : (isRecommend ? "热门推荐（" + (filter ? "已过滤" : "未过滤") + "）"
                                        : "排序：" + (sort == null ? "相关性" : sort.label)
                                                + (filter ? " · 已按当前版本过滤" : " · 未过滤")));
                    }
                });
            }
        }, "mod-search").start();
    }

    /** 选中搜索结果后拉取可用文件版本，并加载模组简介。 */
    private void loadVersionsForSelection() {
        final Modrinth.Project project = resultList.getSelectedValue();
        final int token = ++versionToken;
        versionCombo.removeAllItems();
        if (project == null) {
            return;
        }
        final boolean filter = filterToggle.isSelected();
        final String loader = filter ? Mods.loaderOf(gameDir, versionId) : null;
        final String mc = targetMcVersion();
        final boolean cf = "curseforge".equals(project.source);
        detail.setText("正在加载简介…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                List<Modrinth.Version> versions;
                String description;
                try {
                    if (cf) {
                        String key = requireCurseForgeKey();
                        versions = CurseForge.files(key, project.cfId, loader, mc);
                        description = CurseForge.description(key, project.cfId);
                    } else {
                        versions = Modrinth.versions(project.slug, loader, mc);
                        Modrinth.Project full = Modrinth.projectCached(project.slug);
                        description = full == null ? project.description : plain(full.body);
                    }
                } catch (Exception e) {
                    versions = new ArrayList<Modrinth.Version>();
                    description = "加载简介失败：" + brief(e.getMessage());
                }
                final String original = description == null ? "" : description;
                final List<Modrinth.Version> result = versions;
                // 先显示原文（不用等翻译），翻译完成后再替换成双语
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
                        detail.setText(original.trim().isEmpty() ? "（该模组没有提供简介）" : original);
                        detail.setCaretPosition(0);
                    }
                });
                Translator.Result tr = null;
                if (config.getAutoTranslate() && description != null
                        && !description.startsWith("加载简介失败")) {
                    tr = Translator.translate(description);
                }
                final String bilingual;
                if (tr == null || tr.empty()) {
                    bilingual = description;
                } else if (Translator.isMostlyChinese(description)) {
                    bilingual = "【中文】\n" + description;
                } else {
                    String head = tr.complete() ? "【中文】"
                            : "【中文 · 部分译文 " + tr.translated + "/" + tr.chunks + " 段"
                                    + (tr.failure.isEmpty() ? "" : "：" + tr.failure) + "】";
                    bilingual = head + "\n" + tr.text + "\n\n【English 原文】\n" + description;
                }
                final String desc = bilingual;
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
                        detail.setText(desc == null || desc.trim().isEmpty()
                                ? "（该模组没有提供简介）" : desc.trim());
                        detail.setCaretPosition(0);
                        searchStatus.setText(result.isEmpty()
                                ? "该模组没有匹配当前过滤条件的文件，可关闭过滤后重试"
                                : project.title + " · " + result.size() + " 个可用文件");
                    }
                });
            }
        }, "mod-detail").start();
    }

    /** markdown → 纯文本（只处理常见语法，够阅读即可）。 */
    private static String plain(String markdown) {
        // 统一交给 TextFormat：HTML 实体、Markdown 表格/强调/代码围栏都能清干净
        return com.forgottenmelody.mc.TextFormat.clean(markdown);
    }

    private void installSelected() {
        final List<Modrinth.Project> selected = resultList.getSelectedValuesList();
        if (selected.isEmpty() || busy) {
            return;
        }
        final boolean cf = "curseforge".equals(selected.get(0).source);
        final boolean filter = filterToggle.isSelected();
        final String loader = Mods.loaderOf(gameDir, versionId);
        final String mc = targetMcVersion() == null ? Mods.mcVersionOf(gameDir, versionId)
                : targetMcVersion();
        final File dir = modsDir();
        final Modrinth.Version chosen = (Modrinth.Version) versionCombo.getSelectedItem();
        final boolean deps = withDeps.isSelected();
        final int threads = Math.max(6, Math.min(16, config.getSegmentCount() * 3));
        setBusy(true, "正在准备 " + selected.size() + " 个模组…");
        speed.reset();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    HttpUtil.ProgressCallback pc = new HttpUtil.ProgressCallback() {
                        @Override
                        public void onProgress(long downloaded, long total) {
                            progress(downloaded, total);
                        }
                    };
                    List<File> files;
                    if (cf) {
                        String key = requireCurseForgeKey();
                        List<Modrinth.Version> targets = new ArrayList<Modrinth.Version>();
                        for (Modrinth.Project project : selected) {
                            Modrinth.Version target = selected.size() == 1 ? chosen : null;
                            if (target == null) {
                                List<Modrinth.Version> versions = CurseForge.files(key,
                                        project.cfId, loader, mc);
                                target = Modrinth.newest(versions);
                            }
                            if (target != null) {
                                targets.add(target);
                            }
                        }
                        if (targets.isEmpty()) {
                            throw new Exception("选中的模组没有适配当前版本的文件");
                        }
                        // CurseForge 需要先解析出下载地址，再统一并发下载。
                        List<BulkDownload.Item> items = new ArrayList<BulkDownload.Item>();
                        java.util.Set<Long> visited = new java.util.HashSet<Long>();
                        for (Modrinth.Version target : targets) {
                            collectCurseForgeItems(key, target, dir, deps, visited, items);
                        }
                        status("正在并行下载 " + items.size() + " 个文件…");
                        BulkDownload.fetch(items, threads, pc, NEVER);
                        files = new ArrayList<File>();
                        for (BulkDownload.Item item : items) {
                            files.add(item.dest);
                        }
                    } else {
                        List<Modrinth.Version> targets = new ArrayList<Modrinth.Version>();
                        for (Modrinth.Project project : selected) {
                            Modrinth.Version target = selected.size() == 1 ? chosen : null;
                            if (target == null) {
                                target = Modrinth.newest(Modrinth.versions(project.slug, loader, mc));
                            }
                            if (target != null) {
                                targets.add(target);
                            }
                        }
                        if (targets.isEmpty()) {
                            throw new Exception("选中的模组没有适配 " + (mc == null ? "当前版本" : mc) + " 的文件");
                        }
                        status("正在并行下载 " + targets.size() + " 个文件…");
                        files = Modrinth.installAll(targets, dir, threads, pc, NEVER);
                        if (deps) {
                            status("正在补齐依赖…");
                            Modrinth.Completion completion = Modrinth.completeDependencies(dir,
                                    loader, mc, new Modrinth.Listener() {
                                        @Override
                                        public void onLog(String line) {
                                            appendPack(line);
                                        }

                                        @Override
                                        public void onStatus(String s) {
                                            status(s);
                                        }
                                    }, pc, NEVER);
                            files.addAll(completion.installed);
                        }
                    }
                    changed = true;
                    final StringBuilder names = new StringBuilder();
                    for (File f : files) {
                        if (names.length() > 0) {
                            names.append("、");
                        }
                        names.append(f.getName());
                    }
                    final int count = files.size();
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            setBusy(false, "已安装 " + count + " 个文件：" + names);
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
        }, "mod-install").start();
    }

    /** CurseForge 安装（含 required 依赖递归，最多 10 个文件）。 */
    private List<File> installCurseForge(String key, Modrinth.Version target, File dir,
                                         boolean withDeps, HttpUtil.ProgressCallback pc)
            throws Exception {
        List<File> out = new ArrayList<File>();
        java.util.Set<Long> visited = new java.util.HashSet<Long>();
        installCurseForgeInto(key, target, dir, withDeps, pc, out, visited);
        return out;
    }

    /** 递归收集 CurseForge 待下载文件（含 required 依赖），供并发下载使用。 */
    private void collectCurseForgeItems(String key, Modrinth.Version target, File dir,
                                        boolean withDeps, java.util.Set<Long> visited,
                                        List<BulkDownload.Item> items) throws Exception {
        if (target == null || !visited.add(target.cfFileId) || items.size() >= 20) {
            return;
        }
        String url = CurseForge.downloadUrl(key, target.cfModId, target.cfFileId);
        if (url == null || url.isEmpty()) {
            appendPack("跳过（作者关闭了第三方下载）：" + target.fileName);
            return;
        }
        File dest = new File(dir, Modrinth.sanitize(target.fileName == null
                ? target.cfFileId + ".jar" : target.fileName));
        BulkDownload.Item item = new BulkDownload.Item(url, dest, target.size, null);
        item.checkJar = true;
        item.label = target.fileName;
        items.add(item);
        appendPack("已加入下载队列：" + item.label);
        if (!withDeps) {
            return;
        }
        for (String[] dep : target.dependencies) {
            if (!"required".equals(dep[1])) {
                continue;
            }
            long depMod;
            try {
                depMod = Long.parseLong(dep[0]);
            } catch (NumberFormatException e) {
                continue;
            }
            if (visited.contains(depMod)) {
                continue;
            }
            List<Modrinth.Version> depFiles = CurseForge.files(key, depMod,
                    Mods.loaderOf(gameDir, versionId), Mods.mcVersionOf(gameDir, versionId));
            Modrinth.Version depVersion = Modrinth.newest(depFiles);
            if (depVersion == null) {
                appendPack("依赖没有匹配文件，已跳过：" + dep[0]);
                continue;
            }
            collectCurseForgeItems(key, depVersion, dir, true, visited, items);
        }
    }

    /** 同 {@link #installCurseForge}，但复用外部的文件列表与已访问集合（批量安装用）。 */
    private void installCurseForgeInto(String key, Modrinth.Version target, File dir,
                                       boolean withDeps, HttpUtil.ProgressCallback pc,
                                       List<File> out, java.util.Set<Long> visited)
            throws Exception {
        installCurseForgeRecursive(key, target, dir, withDeps, pc, out, visited);
    }

    private void installCurseForgeRecursive(String key, Modrinth.Version target, File dir,
                                            boolean withDeps, HttpUtil.ProgressCallback pc,
                                            List<File> out, java.util.Set<Long> visited)
            throws Exception {
        if (target == null || !visited.add(target.cfFileId) || out.size() >= 10) {
            return;
        }
        status("正在下载 " + target.fileName + " …");
        File file = CurseForge.download(key, target.cfModId, target.cfFileId, target.fileName,
                target.size, dir, pc, NEVER);
        out.add(file);
        appendPack("已安装：" + file.getName());
        if (!withDeps) {
            return;
        }
        for (String[] dep : target.dependencies) {
            if (!"required".equals(dep[1])) {
                continue;
            }
            long depMod;
            try {
                depMod = Long.parseLong(dep[0]);
            } catch (NumberFormatException e) {
                continue;
            }
            if (visited.contains(depMod)) {
                continue;
            }
            List<Modrinth.Version> depFiles = CurseForge.files(key, depMod,
                    Mods.loaderOf(gameDir, versionId), Mods.mcVersionOf(gameDir, versionId));
            Modrinth.Version depVersion = Modrinth.newest(depFiles);
            if (depVersion == null) {
                appendPack("依赖没有匹配文件，已跳过：" + dep[0]);
                continue;
            }
            installCurseForgeRecursive(key, depVersion, dir, true, pc, out, visited);
        }
    }

    // ---------------------------------------------------------------- 依赖补全

    /**
     * 扫描当前实例已安装的模组，自动补装缺失依赖。
     *
     * <p>典型场景：手动拷贝了一批模组，或从旧整合包迁移过来，缺少 Fabric API、
     * Architectury 等前置；这里读取每个 jar 的元数据，按需从 Modrinth 补装。
     */
    private void completeDependencies() {
        if (busy) {
            return;
        }
        final File dir = modsDir();
        final List<Mods.ModFile> mods = Mods.list(dir);
        if (mods.isEmpty()) {
            statusLabel.setText("当前实例还没有模组，无法补全依赖");
            return;
        }
        final String loader = Mods.loaderOf(gameDir, versionId);
        final String mc = Mods.mcVersionOf(gameDir, versionId);
        setBusy(true, "正在分析 " + mods.size() + " 个模组的依赖…");
        speed.reset();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final Modrinth.Completion result = Modrinth.completeDependencies(dir, loader, mc,
                        new Modrinth.Listener() {
                            @Override
                            public void onLog(String line) {
                                appendPack(line);
                            }

                            @Override
                            public void onStatus(String s) {
                                status(s);
                            }
                        }, new HttpUtil.ProgressCallback() {
                            @Override
                            public void onProgress(long downloaded, long total) {
                                progress(downloaded, total);
                            }
                        }, NEVER);
                SwingUtilities.invokeLater(new Runnable() {
                    @Override
                    public void run() {
                        StringBuilder text = new StringBuilder();
                        if (result.installed.isEmpty()) {
                            text.append("依赖已齐全，无需补装");
                        } else {
                            text.append("已补装 ").append(result.installed.size()).append(" 个依赖：");
                            for (int i = 0; i < result.installed.size(); i++) {
                                if (i > 0) {
                                    text.append("、");
                                }
                                text.append(result.installed.get(i).getName());
                            }
                        }
                        if (!result.unresolved.isEmpty()) {
                            text.append("；未找到：").append(joinLimited(result.unresolved, 4));
                        }
                        setBusy(false, text.toString());
                        changed = true;
                        reloadMods();
                    }
                });
            }
        }, "mod-deps").start();
    }

    private static String joinLimited(List<String> items, int max) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size() && i < max; i++) {
            if (i > 0) {
                sb.append("、");
            }
            sb.append(items.get(i));
        }
        if (items.size() > max) {
            sb.append(" 等 ").append(items.size()).append(" 个");
        }
        return sb.toString();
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
        selectPackFile(chooser.getSelectedFile());
    }

    /** 选中一个本地/已下载的整合包文件并展示其信息。 */
    private void selectPackFile(File file) {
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

    /** 在线搜索 Modrinth 整合包。 */
    private void searchPacksOnline() {
        searchPacks(packQuery.getText().trim());
    }

    /** 搜索整合包；query 为空时加载热门推荐。 */
    /** 在线整合包翻页。 */
    private void turnPackPage(int delta) {
        if (packBusy) {
            return;
        }
        int before = packPager.page();
        if (packPager.turn(delta) == before) {
            return;
        }
        packPaging = true;
        try {
            searchPacks(packQuery.getText().trim());
        } finally {
            packPaging = false;
        }
    }

    /** 正在翻页（searchPacks 不重置页码）。 */
    private boolean packPaging;

    private void searchPacks(String query) {
        if (packBusy) {
            return;
        }
        packBusy = true;
        final String text = query == null ? "" : query;
        final boolean recommend = text.isEmpty();
        if (!packPaging) {
            packPager.reset(recommend);
        }
        packSearchButton.setEnabled(false);
        packOnlineHint.setText(recommend ? "正在加载热门整合包推荐…" : "正在搜索整合包…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                java.util.List<Modrinth.Project> found;
                String error = null;
                int liveCount = 0;
                try {
                    found = Modrinth.searchType("modpack", text, null, null,
                            Modrinth.Sort.DOWNLOADS, packPager.pageSize(), packPager.offset());
                    liveCount = found.size();
                    if (recommend && packPager.page() == 0) {
                        // 推荐整合包：精选（Fabulously Optimized / ATM9 / RLCraft…）+ 下载量排行
                        found = com.forgottenmelody.mc.Recommendations.merge(
                                com.forgottenmelody.mc.Recommendations.curated("modpack", 12),
                                found, packPager.pageSize() + 12);
                    }
                } catch (Exception e) {
                    found = new ArrayList<Modrinth.Project>();
                    error = brief(e.getMessage());
                }
                final java.util.List<Modrinth.Project> result = found;
                final int live = liveCount;
                final boolean packRecommend = recommend;
                final String fail = error;
                SwingUtilities.invokeLater(new Runnable() {
                    @Override
                    public void run() {
                        packBusy = false;
                        packSearchButton.setEnabled(true);
                        if (result.isEmpty() && packPager.page() > 0) {
                            packPager.recoverFromEmpty();
                            SwingUtilities.invokeLater(new Runnable() {
                                @Override
                                public void run() {
                                    searchPacks(packQuery.getText().trim());
                                }
                            });
                            return;
                        }
                        packPager.onResult(live);
                        packPageLabel.setText("第 " + (packPager.page() + 1) + " 页");
                        packPrevButton.setEnabled(packPager.canPrev());
                        packNextButton.setEnabled(packPager.canNext());
                        packModel.clear();
                        for (Modrinth.Project p : result) {
                            packModel.addElement(p);
                        }
                        packOnlineHint.setText(result.isEmpty()
                                ? (fail == null ? "没有找到整合包" : "搜索失败：" + fail)
                                : (recommend ? "热门整合包推荐 · " : "找到 ")
                                        + result.size() + " 个，选中后点「下载并安装」");
                    }
                });
            }
        }, "pack-search").start();
    }

    /** 选中在线整合包时拉取可用版本，供「自由选择版本」使用。 */
    private void loadPackVersions(final Modrinth.Project project) {
        final int token = ++packDetailToken;
        packVersionCombo.removeAllItems();
        if (project == null) {
            return;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                java.util.List<Modrinth.Version> versions;
                try {
                    versions = Modrinth.allVersions(project.slug);
                } catch (Exception e) {
                    versions = new ArrayList<Modrinth.Version>();
                }
                final java.util.List<Modrinth.Version> result = versions;
                SwingUtilities.invokeLater(new Runnable() {
                    @Override
                    public void run() {
                        if (token != packDetailToken) {
                            return;
                        }
                        packVersionCombo.removeAllItems();
                        int shown = 0;
                        for (Modrinth.Version v : result) {
                            if (v.fileName == null
                                    || !v.fileName.toLowerCase(java.util.Locale.ROOT).endsWith(".mrpack")) {
                                continue;
                            }
                            packVersionCombo.addItem(v);
                            shown++;
                            if (shown >= 60) {
                                break;
                            }
                        }
                        if (shown == 0) {
                            packOnlineHint.setText(project.title + "：没有 .mrpack 文件，可尝试其它整合包");
                        } else {
                            packOnlineHint.setText(project.title + " · " + shown
                                    + " 个版本可选（默认最新），点「下载并安装」");
                        }
                    }
                });
            }
        }, "pack-versions").start();
    }

    /** 从 Modrinth 下载所选整合包并直接进入安装流程。 */
    private void installPackOnline() {
        final Modrinth.Project project = packList.getSelectedValue();
        if (project == null || busy) {
            return;
        }
        final String mc = Mods.mcVersionOf(gameDir, versionId);
        setBusy(true, "正在获取 " + project.title + " 的整合包文件…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Object picked = packVersionCombo.getSelectedItem();
                    Modrinth.Version version = picked instanceof Modrinth.Version
                            ? (Modrinth.Version) picked : Modrinth.newestPack(project.slug, mc);
                    if (version == null) {
                        throw new Exception("该整合包没有提供 .mrpack 文件");
                    }
                    File dir = Paths.cache();
                    status("正在下载 " + version.fileName + " …");
                    File file = Modrinth.install(version, dir, null,
                            new HttpUtil.ProgressCallback() {
                                @Override
                                public void onProgress(long done, long total) {
                                    progress(done, total);
                                }
                            }, NEVER);
                    changed = true;
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            setBusy(false, "已下载：" + file.getName());
                            selectPackFile(file);
                            installPack();
                        }
                    });
                } catch (final Exception ex) {
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            setBusy(false, "下载失败：" + brief(ex.getMessage()));
                            showError("下载整合包失败", ex.getMessage());
                        }
                    });
                }
            }
        }, "pack-install-online").start();
    }

    private void installPack() {
        if (busy || packFile == null) {
            return;
        }
        final File file = packFile;
        final String instanceName = instanceNameField.getText().trim();
        com.forgottenmelody.mc.Modpack.setInstanceNameOverride(instanceName);
        if (!instanceName.isEmpty()) {
            appendPack("实例文件夹名：" + instanceName);
        }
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
                    // 已知大型整合包（GTNH / ATM / RLCraft）写推荐内存与 JVM 参数
                    for (String note : PackTuning.apply(config, result.packId,
                            result.packId, result.packName)) {
                        appendPack(note);
                    }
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
                depsButton.setEnabled(!value);
                prevPageButton.setEnabled(!value && pager.canPrev());
                nextPageButton.setEnabled(!value && pager.canNext());
                sortCombo.setEnabled(!value);
                sourceCombo.setEnabled(!value);
                filterToggle.setEnabled(!value);
                versionCombo.setEnabled(!value);
                withDeps.setEnabled(!value);
                gameVersionCombo.setEnabled(!value);
                packVersionCombo.setEnabled(!value);
                choosePackButton.setEnabled(!value);
                packSearchButton.setEnabled(!value);
                packOnlineButton.setEnabled(!value && packList.getSelectedValue() != null);
                installPackButton.setEnabled(!value && packFile != null);
                statusLabel.setText(text);
                if (value) {
                    progress.setValue(0);
                    speed.reset();
                } else {
                    progress.setValue(100);
                    speedLabel.setText("");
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
        speed.update(done);
        final String speedText = speed.text();
        final String eta = speed.eta(done, total);
        if (total <= 0) {
            if (!speedText.isEmpty()) {
                SwingUtilities.invokeLater(new Runnable() {
                    @Override
                    public void run() {
                        speedLabel.setText(speedText);
                    }
                });
            }
            return;
        }
        final int pct = (int) Math.max(0, Math.min(100, done * 100 / total));
        SwingUtilities.invokeLater(new Runnable() {
            @Override
            public void run() {
                progress.setValue(pct);
                if (!speedText.isEmpty()) {
                    speedLabel.setText(eta.isEmpty() ? speedText : speedText + " · " + eta);
                }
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
        private final JLabel icon = new JLabel();
        private final JLabel title = new JLabel();
        private final JLabel meta = new JLabel();

        ProjectRenderer() {
            super(new BorderLayout(10, 0));
            setOpaque(true);
            icon.setPreferredSize(new Dimension(44, 44));
            icon.setOpaque(true);
            icon.setBackground(new Color(0xEA, 0xE4, 0xDA));
            icon.setMinimumSize(new Dimension(44, 44));
            icon.setHorizontalAlignment(JLabel.CENTER);
            icon.setVerticalAlignment(JLabel.CENTER);
            javax.swing.JPanel text = new javax.swing.JPanel(new java.awt.GridLayout(2, 1, 0, 0));
            text.setOpaque(false);
            title.setFont(Theme.font(Font.BOLD, 12f));
            title.setVerticalAlignment(JLabel.BOTTOM);
            meta.setFont(Theme.font(Font.PLAIN, 10.5f));
            meta.setVerticalAlignment(JLabel.TOP);
            meta.setForeground(Skin.MUTED);
            text.add(title);
            text.add(meta);
            add(icon, BorderLayout.WEST);
            add(text, BorderLayout.CENTER);
            setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 10));
        }

        @Override
        public Component getListCellRendererComponent(JList<? extends Modrinth.Project> list,
                                                      Modrinth.Project value, int index,
                                                      boolean selected, boolean focus) {
            if (value == null) {
                title.setText("");
                meta.setText("");
                icon.setIcon(null);
                return this;
            }
            icon.setIcon(IconCache.get(value.iconUrl, 44, new Runnable() {
                @Override
                public void run() {
                    resultList.repaint();
                    packList.repaint();
                }
            }));
            title.setText(value.title);
            String desc = value.description == null ? "" : value.description;
            if (desc.length() > 64) {
                desc = desc.substring(0, 64) + "…";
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
