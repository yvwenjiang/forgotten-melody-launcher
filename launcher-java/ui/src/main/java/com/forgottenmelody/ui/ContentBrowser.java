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
import com.forgottenmelody.mc.Favorites;
import com.forgottenmelody.mc.Modrinth;
import com.forgottenmelody.mc.Translator;

import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 材质包 / 光影包浏览器：推荐、搜索、图标、双语简介（自动翻译）与安装。
 *
 * <p>数据来自 Modrinth；安装目标为实例目录下的 {@code resourcepacks/} 或
 * {@code shaderpacks/}。打开页签即展示热门推荐，游戏版本可自由选择。
 */
final class ContentBrowser extends JPanel {

    private final File instanceDir;
    private final ConfigStore config;
    private final String projectType;
    private final String targetDirName;
    private final String label;

    private final JTextField query = Skin.field("");
    private final JComboBox<String> gameVersionCombo = new JComboBox<String>();
    private final JButton searchButton = Skin.button("搜索", true);
    private final DefaultListModel<Modrinth.Project> model = new DefaultListModel<Modrinth.Project>();
    private final JList<Modrinth.Project> list = new JList<Modrinth.Project>(model);
    private final JComboBox<Modrinth.Version> fileCombo = new JComboBox<Modrinth.Version>();
    private final JButton installButton = Skin.button("安装所选", true);
    private final JButton favoriteButton = Skin.button("收藏", false);
    private final JButton prevPageButton = Skin.button("‹ 上一页", false);
    private final JButton nextPageButton = Skin.button("下一页 ›", false);
    private final JLabel pageLabel = Skin.muted("第 1 页", 10.5f);
    private final JLabel status = Skin.muted("正在加载推荐…", 10.5f);
    private final JTextArea detail = Skin.textArea("", false);

    private volatile boolean busy;
    private int detailToken;
    /** 正在翻页（避免 search() 把页码重置回 0）。 */
    private boolean pagingInProgress;
    /** 翻页状态。 */
    private final com.forgottenmelody.mc.Pager pager =
            new com.forgottenmelody.mc.Pager(25);

    ContentBrowser(File instanceDir, String mcVersion, ConfigStore config,
                   String projectType, String targetDirName, String label) {
        super(new BorderLayout(0, 8));
        this.instanceDir = instanceDir;
        this.config = config;
        this.projectType = projectType;
        this.targetDirName = targetDirName;
        this.label = label;
        setOpaque(false);
        setBorder(BorderFactory.createEmptyBorder(10, 0, 6, 0));

        JPanel top = new JPanel(new BorderLayout(6, 4));
        top.setOpaque(false);
        JPanel row = new JPanel(new BorderLayout(8, 0));
        row.setOpaque(false);
        query.setToolTipText("搜索 " + label + "（留空显示热门推荐）");
        row.add(query, BorderLayout.CENTER);
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        right.setOpaque(false);
        Skin.styleCombo(gameVersionCombo);
        gameVersionCombo.setPreferredSize(new Dimension(118, 30));
        gameVersionCombo.setToolTipText("按哪个 Minecraft 版本搜索 / 下载（可自由选择）");
        fillGameVersions(mcVersion);
        right.add(gameVersionCombo);
        right.add(searchButton);
        row.add(right, BorderLayout.EAST);
        top.add(row, BorderLayout.NORTH);
        top.add(status, BorderLayout.SOUTH);
        add(top, BorderLayout.NORTH);

        Skin.styleList(list);
        list.setFixedCellHeight(58);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer(new ProjectRenderer());
        JScrollPane scroll = new JScrollPane(list);
        scroll.setBorder(BorderFactory.createLineBorder(Skin.LINE));

        detail.setRows(5);
        detail.setEditable(false);
        detail.setLineWrap(true);
        detail.setWrapStyleWord(true);
        detail.setFont(Theme.font(Font.PLAIN, 10.5f));
        detail.setText("选中一项查看简介（保留中英对照）。");
        JScrollPane detailScroll = Skin.scroll(detail);
        detailScroll.setBorder(BorderFactory.createLineBorder(Skin.LINE));
        detailScroll.setPreferredSize(new Dimension(10, 112));

        javax.swing.JSplitPane split = new javax.swing.JSplitPane(
                javax.swing.JSplitPane.VERTICAL_SPLIT, scroll, detailScroll);
        split.setResizeWeight(0.62);
        split.setDividerSize(6);
        split.setBorder(null);
        split.setOpaque(false);
        add(split, BorderLayout.CENTER);

        JPanel south = new JPanel(new BorderLayout(8, 0));
        south.setOpaque(false);
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        left.setOpaque(false);
        Skin.styleCombo(fileCombo);
        fileCombo.setPreferredSize(new Dimension(240, 30));
        fileCombo.setRenderer(new javax.swing.DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> l, Object value, int index,
                                                          boolean sel, boolean focus) {
                super.getListCellRendererComponent(l, value, index, sel, focus);
                setText(value instanceof Modrinth.Version ? ((Modrinth.Version) value).toString()
                        : "最新适配版本");
                return this;
            }
        });
        installButton.setEnabled(false);
        favoriteButton.setEnabled(false);
        favoriteButton.setToolTipText("把选中项加入「模组和整合包 → 收藏」，换版本时可直接安装");
        left.add(fileCombo);
        left.add(installButton);
        left.add(favoriteButton);
        south.add(left, BorderLayout.WEST);
        south.add(Skin.muted("安装到 " + targetDirName + "/，进游戏即可在选项里选择", 10.5f),
                BorderLayout.CENTER);
        JPanel pages = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        pages.setOpaque(false);
        pages.add(prevPageButton);
        pages.add(pageLabel);
        pages.add(nextPageButton);
        south.add(pages, BorderLayout.EAST);
        add(south, BorderLayout.SOUTH);

        prevPageButton.addActionListener(e -> turnPage(-1));
        nextPageButton.addActionListener(e -> turnPage(1));
        prevPageButton.setEnabled(false);
        nextPageButton.setEnabled(false);
        searchButton.addActionListener(e -> search(false));
        query.addActionListener(e -> search(false));
        gameVersionCombo.addActionListener(e -> {
            if (!busy) {
                search(query.getText().trim().isEmpty());
            }
        });
        installButton.addActionListener(e -> install());
        favoriteButton.addActionListener(e -> toggleFavorite());
        list.addListSelectionListener(e -> {
            updateFavoriteButton();
            Modrinth.Project p = list.getSelectedValue();
            if (!e.getValueIsAdjusting()) {
                loadDetail(p);
            }
        });
        SwingUtilities.invokeLater(() -> search(true));
    }

    // ---------------------------------------------------------------- 版本选择

    private void fillGameVersions(final String current) {
        gameVersionCombo.removeAllItems();
        gameVersionCombo.addItem("全部版本");
        if (current != null && !current.isEmpty()) {
            gameVersionCombo.addItem(current);
            gameVersionCombo.setSelectedItem(current);
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<String> versions = Modrinth.gameVersions();
                SwingUtilities.invokeLater(new Runnable() {
                    @Override
                    public void run() {
                        Object selected = gameVersionCombo.getSelectedItem();
                        for (String v : versions) {
                            if (!containsItem(v)) {
                                gameVersionCombo.addItem(v);
                            }
                        }
                        if (selected != null) {
                            gameVersionCombo.setSelectedItem(selected);
                        }
                    }
                });
            }
        }, "browser-versions").start();
    }

    private boolean containsItem(String value) {
        for (int i = 0; i < gameVersionCombo.getItemCount(); i++) {
            if (value.equals(gameVersionCombo.getItemAt(i))) {
                return true;
            }
        }
        return false;
    }

    private String selectedMc() {
        Object value = gameVersionCombo.getSelectedItem();
        return value == null || "全部版本".equals(value) ? null : String.valueOf(value);
    }

    // ---------------------------------------------------------------- 搜索

    /** 翻页（-1 上一页 / +1 下一页）。 */
    private void turnPage(int delta) {
        if (busy) {
            return;
        }
        int before = pager.page();
        if (pager.turn(delta) == before) {
            return;
        }
        pagingInProgress = true;
        try {
            search(pager.isRecommend());
        } finally {
            pagingInProgress = false;
        }
    }

    private void search(boolean recommend) {
        if (busy) {
            return;
        }
        // 只有新搜索（关键词/版本变化）才回到第 1 页；翻页时保留当前页
        if (!pagingInProgress) {
            pager.reset(recommend);
        }
        final boolean wantsCurated = recommend;
        final String text = recommend ? "" : query.getText().trim();
        final String mc = selectedMc();
        busy = true;
        setEnabledState(false);
        status.setText(recommend ? "正在加载热门推荐…" : "正在搜索…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                List<Modrinth.Project> found;
                String error = null;
                int liveCount = 0;
                try {
                    found = Modrinth.searchType(projectType, text, null, mc,
                            Modrinth.Sort.DOWNLOADS, pager.pageSize(), pager.offset());
                    liveCount = found.size();
                    if (wantsCurated && pager.page() == 0) {
                        // 推荐页：精选（Faithful / 光影 / Fresh Animations…）+ 下载量排行
                        found = com.forgottenmelody.mc.Recommendations.merge(
                                com.forgottenmelody.mc.Recommendations.curated(projectType, 20),
                                found, pager.pageSize() + 20);
                    }
                } catch (Exception e) {
                    found = new ArrayList<Modrinth.Project>();
                    error = e.getMessage();
                }
                final List<Modrinth.Project> result = found;
                final int live = liveCount;
                final String fail = error;
                SwingUtilities.invokeLater(new Runnable() {
                    @Override
                    public void run() {
                        busy = false;
                        setEnabledState(true);
                        model.clear();
                        List<String> icons = new ArrayList<String>();
                        for (Modrinth.Project p : result) {
                            model.addElement(p);
                            if (p.iconUrl != null) {
                                icons.add(p.iconUrl);
                            }
                        }
                        IconCache.prefetch(icons, 44);
                        if (result.isEmpty() && pager.page() > 0) {
                            pager.recoverFromEmpty();
                            SwingUtilities.invokeLater(new Runnable() {
                                @Override
                                public void run() {
                                    pagingInProgress = true;
                                    try {
                                        search(recommend);
                                    } finally {
                                        pagingInProgress = false;
                                    }
                                }
                            });
                            return;
                        }
                        pager.onResult(live);
                        pageLabel.setText(pager.label());
                        prevPageButton.setEnabled(pager.canPrev());
                        nextPageButton.setEnabled(pager.canNext());
                        status.setText(result.isEmpty()
                                ? (fail == null ? "没有找到" + label : "搜索失败：" + fail)
                                : (recommend ? "热门推荐 · " : "")
                                        + result.size() + " 个" + label);
                        installButton.setEnabled(false);
                    }
                });
            }
        }, "browser-search").start();
    }

    private void setEnabledState(boolean enabled) {
        searchButton.setEnabled(enabled);
        query.setEnabled(enabled);
        gameVersionCombo.setEnabled(enabled);
        fileCombo.setEnabled(enabled);
        installButton.setEnabled(enabled && list.getSelectedValue() != null);
    }

    // ---------------------------------------------------------------- 简介 + 文件版本

    private void loadDetail(final Modrinth.Project project) {
        final int token = ++detailToken;
        fileCombo.removeAllItems();
        installButton.setEnabled(project != null && !busy);
        if (project == null) {
            return;
        }
        detail.setText("正在加载简介…");
        final String mc = selectedMc();
        new Thread(new Runnable() {
            @Override
            public void run() {
                List<Modrinth.Version> versions;
                try {
                    versions = Modrinth.versions(project.slug, null, mc);
                    if (versions.isEmpty()) {
                        versions = Modrinth.allVersions(project.slug);
                    }
                } catch (Exception e) {
                    versions = new ArrayList<Modrinth.Version>();
                }
                final List<Modrinth.Version> result = versions;
                String text = project.description == null ? "" : project.description;
                try {
                    Modrinth.Project full = Modrinth.projectCached(project.slug);
                    if (full != null && full.body != null && !full.body.trim().isEmpty()) {
                        text = plain(full.body);
                    }
                } catch (Exception ignored) {
                    // 用短简介
                }
                final String original = text;
                SwingUtilities.invokeLater(new Runnable() {
                    @Override
                    public void run() {
                        if (token != detailToken) {
                            return;
                        }
                        detail.setText(original.trim().isEmpty() ? "（没有简介）" : original);
                        detail.setCaretPosition(0);
                    }
                });
                Translator.Result tr = config.getAutoTranslate() ? Translator.translate(text) : null;
                final String show;
                if (tr == null || tr.empty()) {
                    show = text;
                } else if (Translator.isMostlyChinese(text)) {
                    show = "【中文】\n" + text;
                } else {
                    String head = tr.complete() ? "【中文】"
                            : "【中文 · 部分译文 " + tr.translated + "/" + tr.chunks + " 段"
                                    + (tr.failure.isEmpty() ? "" : "：" + tr.failure) + "】";
                    show = head + "\n" + tr.text + "\n\n【English 原文】\n" + text;
                }
                SwingUtilities.invokeLater(new Runnable() {
                    @Override
                    public void run() {
                        if (token != detailToken) {
                            return;
                        }
                        detail.setText(show.trim().isEmpty() ? "（没有简介）" : show);
                        detail.setCaretPosition(0);
                        fileCombo.removeAllItems();
                        for (Modrinth.Version v : result) {
                            fileCombo.addItem(v);
                        }
                        if (result.isEmpty()) {
                            status.setText("该" + label + "没有适配此版本的下载文件，可换其它版本试试");
                        }
                        installButton.setEnabled(!busy && !result.isEmpty());
                    }
                });
            }
        }, "browser-detail").start();
    }

    /** 收藏 / 取消收藏当前选中项。 */
    private void toggleFavorite() {
        Modrinth.Project project = list.getSelectedValue();
        if (project == null) {
            return;
        }
        boolean added = Favorites.toggle(project, projectType);
        updateFavoriteButton();
        status.setText(added ? "已收藏：" + project.title + "（可在「模组和整合包 → 收藏」找到）"
                : "已取消收藏：" + project.title);
    }

    private void updateFavoriteButton() {
        Modrinth.Project project = list.getSelectedValue();
        if (project == null) {
            favoriteButton.setText("收藏");
            favoriteButton.setEnabled(false);
            return;
        }
        favoriteButton.setEnabled(true);
        favoriteButton.setText(Favorites.contains(Favorites.from(project, projectType))
                ? "取消收藏" : "收藏");
    }

    private void install() {
        final Modrinth.Project project = list.getSelectedValue();
        if (project == null || busy) {
            return;
        }
        Object picked = fileCombo.getSelectedItem();
        final Modrinth.Version target = picked instanceof Modrinth.Version
                ? (Modrinth.Version) picked : null;
        if (target == null) {
            status.setText("请先在下方选择要安装的文件版本");
            return;
        }
        busy = true;
        setEnabledState(false);
        status.setText("正在下载 " + target.fileName + " …");
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    File dir = new File(instanceDir, targetDirName);
                    final File file = Modrinth.install(target, dir, null,
                            new HttpUtil.ProgressCallback() {
                                @Override
                                public void onProgress(long done, long total) {
                                    // 状态行由下方统一刷新
                                }
                            }, null);
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            busy = false;
                            setEnabledState(true);
                            status.setText("已安装：" + file.getName() + "（打开游戏即可在选项里选择）");
                        }
                    });
                } catch (final Exception e) {
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            busy = false;
                            setEnabledState(true);
                            status.setText("安装失败：" + e.getMessage());
                            new MessageDialog(SwingUtilities.getWindowAncestor(ContentBrowser.this),
                                    "安装失败", e.getMessage(), true).setVisible(true);
                        }
                    });
                }
            }
        }, "browser-install").start();
    }

    /** 简易 Markdown/HTML 清洗。 */
    private static String plain(String text) {
        return com.forgottenmelody.mc.TextFormat.clean(text);
    }

    /** 带图标的列表项（两行文字，固定高度避免挤压）。 */
    private static final class ProjectRenderer extends JPanel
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
            icon.setHorizontalAlignment(JLabel.CENTER);
            icon.setVerticalAlignment(JLabel.CENTER);
            JPanel text = new JPanel(new java.awt.GridLayout(2, 1));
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
        public Component getListCellRendererComponent(final JList<? extends Modrinth.Project> list,
                                                      final Modrinth.Project value, int index,
                                                      boolean selected, boolean focus) {
            if (value == null) {
                title.setText("");
                meta.setText("");
                icon.setIcon(null);
                return this;
            }
            title.setText(value.title);
            String desc = value.description == null ? "" : value.description;
            if (desc.length() > 64) {
                desc = desc.substring(0, 64) + "…";
            }
            meta.setText("↓ " + compact(value.downloads) + "　" + desc);
            icon.setIcon(IconCache.get(value.iconUrl, 44, new Runnable() {
                @Override
                public void run() {
                    list.repaint();
                }
            }));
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
}
