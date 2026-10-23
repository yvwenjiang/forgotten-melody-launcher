package com.forgottenmelody.ui;

import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.download.HttpUtil;
import com.forgottenmelody.mc.Modrinth;
import com.forgottenmelody.mc.Translator;

import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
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
 * 材质包 / 光影包浏览器：推荐、搜索、图片、简介（自动翻译）与安装。
 *
 * <p>数据来自 Modrinth；安装目标是实例目录下的 {@code resourcepacks/} 或
 * {@code shaderpacks/}。打开页签时先展示热门推荐。
 */
final class ContentBrowser extends JPanel {

    private final File instanceDir;
    private final String mcVersion;
    private final ConfigStore config;
    private final String projectType;
    private final String targetDirName;
    private final String label;

    private final JTextField query = Skin.field("");
    private final JButton searchButton = Skin.button("搜索", true);
    private final DefaultListModel<Modrinth.Project> model = new DefaultListModel<Modrinth.Project>();
    private final JList<Modrinth.Project> list = new JList<Modrinth.Project>(model);
    private final JButton installButton = Skin.button("安装所选", true);
    private final JLabel status = Skin.muted("正在加载推荐…", 10.5f);
    private final JTextArea detail = Skin.textArea("", false);

    private volatile boolean busy;
    private int detailToken;

    ContentBrowser(File instanceDir, String mcVersion, ConfigStore config,
                   String projectType, String targetDirName, String label) {
        super(new BorderLayout(0, 8));
        this.instanceDir = instanceDir;
        this.mcVersion = mcVersion;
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
        row.add(searchButton, BorderLayout.EAST);
        top.add(row, BorderLayout.NORTH);
        top.add(status, BorderLayout.SOUTH);
        add(top, BorderLayout.NORTH);

        Skin.styleList(list);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer(new ProjectRenderer());
        JScrollPane scroll = new JScrollPane(list);
        scroll.setBorder(BorderFactory.createLineBorder(Skin.LINE));

        detail.setRows(4);
        detail.setEditable(false);
        detail.setLineWrap(true);
        detail.setWrapStyleWord(true);
        detail.setFont(Theme.font(Font.PLAIN, 10.5f));
        detail.setText("选中一项查看简介（英文会自动翻译）。");
        JScrollPane detailScroll = Skin.scroll(detail);
        detailScroll.setBorder(BorderFactory.createLineBorder(Skin.LINE));
        detailScroll.setPreferredSize(new Dimension(10, 96));

        javax.swing.JSplitPane split = new javax.swing.JSplitPane(
                javax.swing.JSplitPane.VERTICAL_SPLIT, scroll, detailScroll);
        split.setResizeWeight(0.66);
        split.setDividerSize(6);
        split.setBorder(null);
        split.setOpaque(false);
        add(split, BorderLayout.CENTER);

        JPanel south = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        south.setOpaque(false);
        installButton.setEnabled(false);
        south.add(installButton);
        south.add(Skin.muted("安装到 " + targetDirName + "/，打开游戏即可在选项里选择", 10.5f));
        add(south, BorderLayout.SOUTH);

        searchButton.addActionListener(e -> search(false));
        query.addActionListener(e -> search(false));
        installButton.addActionListener(e -> install());
        list.addListSelectionListener(e -> {
            Modrinth.Project p = list.getSelectedValue();
            installButton.setEnabled(!busy && p != null);
            if (!e.getValueIsAdjusting()) {
                loadDetail(p);
            }
        });
        SwingUtilities.invokeLater(() -> search(true));
    }

    private void search(final boolean recommend) {
        if (busy) {
            return;
        }
        final String text = recommend ? "" : query.getText().trim();
        busy = true;
        setEnabledState(false);
        status.setText(recommend ? "正在加载热门推荐…" : "正在搜索…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                List<Modrinth.Project> found;
                String error = null;
                try {
                    found = Modrinth.searchType(projectType, text, null, mcVersion,
                            Modrinth.Sort.DOWNLOADS, 25, 0);
                } catch (Exception e) {
                    found = new ArrayList<Modrinth.Project>();
                    error = e.getMessage();
                }
                final List<Modrinth.Project> result = found;
                final String fail = error;
                SwingUtilities.invokeLater(new Runnable() {
                    @Override
                    public void run() {
                        busy = false;
                        setEnabledState(true);
                        model.clear();
                        for (Modrinth.Project p : result) {
                            model.addElement(p);
                        }
                        status.setText(result.isEmpty()
                                ? (fail == null ? "没有找到" + label : "搜索失败：" + fail)
                                : (recommend ? "热门推荐 · " : "") + result.size() + " 个" + label);
                        installButton.setEnabled(false);
                    }
                });
            }
        }, "browser-search").start();
    }

    private void setEnabledState(boolean enabled) {
        searchButton.setEnabled(enabled);
        query.setEnabled(enabled);
        installButton.setEnabled(enabled && list.getSelectedValue() != null);
    }

    /** 选中项简介 + 自动翻译。 */
    private void loadDetail(final Modrinth.Project project) {
        final int token = ++detailToken;
        if (project == null) {
            return;
        }
        detail.setText("正在加载简介…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                String text = project.description == null ? "" : project.description;
                try {
                    Modrinth.Project full = Modrinth.project(project.slug);
                    if (full != null && full.body != null && !full.body.trim().isEmpty()) {
                        text = full.body.replace("\r", "");
                    }
                } catch (Exception ignored) {
                    // 用搜索结果的短简介
                }
                text = plain(text);
                String translated = null;
                if (config.getAutoTranslate()) {
                    translated = Translator.toChinese(text);
                }
                final String show = translated == null ? text
                        : "【机器翻译】\n" + translated;
                SwingUtilities.invokeLater(new Runnable() {
                    @Override
                    public void run() {
                        if (token != detailToken) {
                            return;
                        }
                        detail.setText(show.trim().isEmpty() ? "（没有简介）" : show);
                        detail.setCaretPosition(0);
                    }
                });
            }
        }, "browser-detail").start();
    }

    private void install() {
        final Modrinth.Project project = list.getSelectedValue();
        if (project == null || busy) {
            return;
        }
        busy = true;
        setEnabledState(false);
        status.setText("正在获取 " + project.title + " 的文件…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    List<Modrinth.Version> versions = Modrinth.versions(project.slug, null, mcVersion);
                    Modrinth.Version target = Modrinth.newest(versions);
                    if (target == null) {
                        target = Modrinth.newest(Modrinth.allVersions(project.slug));
                    }
                    if (target == null) {
                        throw new Exception("该" + label + "没有可下载的文件");
                    }
                    File dir = new File(instanceDir, targetDirName);
                    final File file = Modrinth.install(target, dir, null,
                            new HttpUtil.ProgressCallback() {
                                @Override
                                public void onProgress(long done, long total) {
                                    // 状态行显示百分比
                                }
                            }, null);
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            busy = false;
                            setEnabledState(true);
                            status.setText("已安装：" + file.getName());
                        }
                    });
                } catch (final Exception e) {
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            busy = false;
                            setEnabledState(true);
                            status.setText("安装失败：" + e.getMessage());
                            new MessageDialog(javax.swing.SwingUtilities.getWindowAncestor(
                                    ContentBrowser.this), "安装失败", e.getMessage(), true)
                                    .setVisible(true);
                        }
                    });
                }
            }
        }, "browser-install").start();
    }

    /** 简易 Markdown/HTML 清洗。 */
    private static String plain(String text) {
        if (text == null) {
            return "";
        }
        String out = text
                .replaceAll("!\\[[^\\]]*\\]\\([^)]*\\)", "")
                .replaceAll("\\[([^\\]]*)\\]\\([^)]*\\)", "$1")
                .replaceAll("(?m)^#{1,6}\\s*", "")
                .replace("<br>", "\n").replace("<br/>", "\n")
                .replaceAll("<[^>]+>", "")
                .replace("**", "").replace("__", "").replace("`", "")
                .replaceAll("\\n{3,}", "\n\n");
        return out.trim();
    }

    /** 带图标的列表项。 */
    private static final class ProjectRenderer extends JPanel
            implements javax.swing.ListCellRenderer<Modrinth.Project> {
        private final JLabel icon = new JLabel();
        private final JLabel title = new JLabel();
        private final JLabel meta = new JLabel();

        ProjectRenderer() {
            super(new BorderLayout(8, 0));
            setOpaque(true);
            icon.setPreferredSize(new Dimension(40, 40));
            icon.setBorder(BorderFactory.createEmptyBorder(2, 4, 2, 0));
            JPanel text = new JPanel(new BorderLayout());
            text.setOpaque(false);
            title.setFont(Theme.font(Font.BOLD, 12f));
            meta.setFont(Theme.font(Font.PLAIN, 10.5f));
            meta.setForeground(Skin.MUTED);
            text.add(title, BorderLayout.NORTH);
            text.add(meta, BorderLayout.CENTER);
            add(icon, BorderLayout.WEST);
            add(text, BorderLayout.CENTER);
            setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 6));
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
            if (desc.length() > 90) {
                desc = desc.substring(0, 90) + "…";
            }
            meta.setText("↓ " + value.downloads + "　" + desc);
            javax.swing.ImageIcon cached = IconCache.get(value.iconUrl, 40, new Runnable() {
                @Override
                public void run() {
                    list.repaint();
                }
            });
            icon.setIcon(cached);
            setBackground(selected ? new Color(0xEF, 0xE2, 0xD8) : Skin.FIELD);
            return this;
        }
    }
}
