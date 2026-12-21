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
import com.forgottenmelody.auth.AuthResult;
import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.download.HttpUtil;
import com.forgottenmelody.mc.AuthlibInjector;
import com.forgottenmelody.mc.Compatibility;
import com.forgottenmelody.mc.DownloadSources;
import com.forgottenmelody.mc.Isolation;
import com.forgottenmelody.mc.JavaDownloader;
import com.forgottenmelody.mc.JavaMemory;
import com.forgottenmelody.mc.JavaPlan;
import com.forgottenmelody.mc.JavaRuntime;
import com.forgottenmelody.mc.LogAnalyzer;
import com.forgottenmelody.mc.LaunchScript;
import com.forgottenmelody.mc.MinecraftLauncher;
import com.forgottenmelody.mc.Mods;

import javax.imageio.ImageIO;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;
import java.io.IOException;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Desktop;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/**
 * 主窗口：对齐「未尽之弦」的界面语言（复古 Swing 观感）。
 *
 * <p>无系统标题栏的整幅背景 + 左下账号卡片 + 右下启动面板 + 底部玻璃条。
 * 所有耗时操作（版本清单、下载、安装、启动）都在后台线程执行，
 * 界面更新统一回到 EDT。
 */
public final class MainFrame extends JFrame {

    private static final String TITLE = "未尽之弦 · Unfinished Strings  v"
            + MinecraftLauncher.LAUNCHER_UI_VERSION + " " + MinecraftLauncher.LAUNCHER_CHANNEL;
    private static final int WINDOW_W = 945;
    private static final int WINDOW_H = 582;

    private final ConfigStore config = new ConfigStore();
    private final AccountStore accounts = new AccountStore();
    private volatile Account current;
    private File gameDir;

    private final AccountChip accountChip = new AccountChip();
    private JComponent deckPanel;

    private final SurfaceButton launchButton =
            new SurfaceButton("启动游戏", "请先选择已安装版本", Glyphs.PLAY, false);
    private final SurfaceButton versionsButton =
            new SurfaceButton("版本管理", "正在读取版本…", Glyphs.VERSIONS, false, true);
    private final SurfaceButton settingsButton =
            new SurfaceButton("启动设置", "Java、内存与下载", Glyphs.SETTINGS, false, true);
    private final SurfaceButton pluginsButton =
            new SurfaceButton("插件管理", "扩展与本地服务", Glyphs.GRID, false, true);

    private final javax.swing.JComboBox<String> versionCombo = new javax.swing.JComboBox<String>();

    /** 未安装任何版本时的占位项，避免把提示文字当成版本号。 */
    private static final String NO_VERSION = "（尚未安装任何版本）";

    private final StatusLine statusLine = new StatusLine();
    private final BadgeLabel badge = new BadgeLabel();
    private final ProgressLine progressLine = new ProgressLine();

    private BufferedImage bgImage;
    private volatile long lastProgressUi;
    private volatile boolean busy;
    private volatile MinecraftLauncher.LaunchHandle activeGame;
    /** 最近一次启动使用的 Java / 版本（游戏退出后写入经验库）。 */
    private String lastLaunchJava = "";
    private String lastLaunchVersion = "";
    /** 本次启动时启动器的自动处理记录（参数纠正、补全 --userProperties 等）。 */
    private java.util.List<String> lastLaunchNotes = new java.util.ArrayList<String>();
    private volatile boolean stoppingGame;

    private final ExecutorService workers = Executors.newCachedThreadPool(new ThreadFactory() {
        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "launcher-worker");
            t.setDaemon(true);
            return t;
        }
    });

    public MainFrame() {
        super(TITLE);
        setUndecorated(true);
        setDefaultCloseOperation(WindowConstants.EXIT_ON_CLOSE);
        loadImages();
        setContentPane(buildRoot());
        setSize(WINDOW_W, WINDOW_H);
        // 高 DPI / 小屏（Windows 1366×768 @150%）下把窗口夹进可用区域
        UiScale.fitToScreen(this, 880, 560);
        versionCombo.addItem("正在扫描版本…");
        // 启动即后台扫描本机 Java：真正点「启动游戏」时不必再等探测（避免界面卡顿）。
        JavaRuntime.warmUp();
        log("未尽之弦 · Unfinished Strings  v" + MinecraftLauncher.LAUNCHER_UI_VERSION
                + "（" + MinecraftLauncher.LAUNCHER_CHANNEL + "）"
                + " · 下载/安装最快 · 每一步严格校验"
                + (com.forgottenmelody.util.BuildInfo.describe().isEmpty()
                        ? "" : " · " + com.forgottenmelody.util.BuildInfo.describe()));
        loadConfig();
        refreshAccounts();
        refreshInstalledVersions();
        installDropTarget();
    }

    /** 拖入 .jar → 装进当前实例 mods；拖入整合包 → 打开模组中心并自动安装。 */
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
                    setStatus("拖入失败：" + e.getMessage(), Theme.STATUS_ERROR);
                    return false;
                }
            }
        });
    }

    private boolean handleDropped(java.util.List<File> files) {
        String version = selectedVersion();
        if (version == null) {
            setStatus("请先选择游戏版本，再拖入模组或整合包", Theme.STATUS_ERROR);
            return false;
        }
        File modsDir = Mods.modsDir(instanceDirOf(version), true);
        File pack = null;
        int mods = 0;
        StringBuilder errors = new StringBuilder();
        for (File file : files) {
            String name = file.getName().toLowerCase(java.util.Locale.ROOT);
            if (name.endsWith(".jar") || name.endsWith(".jar.disabled")) {
                try {
                    Mods.installJar(modsDir, file);
                    mods++;
                } catch (Exception e) {
                    errors.append(file.getName()).append("：").append(e.getMessage()).append('\n');
                }
            } else if (name.endsWith(".mrpack") || name.endsWith(".zip")) {
                pack = file;
            } else {
                errors.append(file.getName()).append("：不支持的格式\n");
            }
        }
        if (mods > 0) {
            log("拖入安装模组 ×" + mods + " → " + modsDir.getAbsolutePath());
            setStatus("已安装 " + mods + " 个模组，重启游戏后生效", Theme.STATUS_OK);
        }
        if (pack != null) {
            log("拖入整合包：" + pack.getName() + "，开始安装");
            ModsDialog dialog = new ModsDialog(this, config, gameDir, version, pack);
            dialog.setVisible(true);
            if (dialog.installedPackVersion() != null) {
                refreshInstalledVersions();
                log("已安装整合包：" + dialog.installedPackVersion());
            }
        }
        if (errors.length() > 0) {
            new MessageDialog(this, "部分文件未安装", errors.toString(), true).setVisible(true);
        }
        return mods > 0 || pack != null;
    }

    // ---------------------------------------------------------------- 界面骨架

    private JComponent buildRoot() {
        BackgroundPanel root = new BackgroundPanel(new BorderLayout());
        root.add(buildTitleBar(), BorderLayout.NORTH);
        root.add(buildContent(), BorderLayout.CENTER);
        root.add(buildFooter(), BorderLayout.SOUTH);
        return root;
    }

    private JComponent buildTitleBar() {
        JPanel bar = new JPanel(new BorderLayout());
        bar.setOpaque(false);
        bar.setBorder(BorderFactory.createEmptyBorder(8, 16, 0, 8));

        JPanel brand = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 8, 0));
        brand.setOpaque(false);
        JLabel dot = Theme.label("◆", 9f, Theme.ACCENT);
        JLabel name = Theme.label(TITLE, 11.5f, new Color(255, 255, 255, 190));
        brand.add(dot);
        brand.add(name);

        JPanel buttons = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.RIGHT, 2, 0));
        buttons.setOpaque(false);
        FlatButton minimize = new FlatButton("", Glyphs.MINIMIZE, false);
        minimize.setToolTipText("最小化");
        minimize.addActionListener(e -> setState(JFrame.ICONIFIED));
        FlatButton close = new FlatButton("", Glyphs.CLOSE, true);
        close.setToolTipText("关闭");
        close.addActionListener(e -> {
            shutdown();
            dispose();
        });
        buttons.add(minimize);
        buttons.add(close);

        bar.add(brand, BorderLayout.WEST);
        bar.add(buttons, BorderLayout.EAST);
        installDrag(bar, brand, name, dot);
        return bar;
    }

    /** 无边框窗口的拖动：按住标题栏任意空白处移动窗口。 */
    private void installDrag(JComponent... areas) {
        for (final JComponent area : areas) {
            MouseAdapter drag = new MouseAdapter() {
                private int dx;
                private int dy;

                @Override
                public void mousePressed(MouseEvent e) {
                    dx = e.getXOnScreen() - getX();
                    dy = e.getYOnScreen() - getY();
                }

                @Override
                public void mouseDragged(MouseEvent e) {
                    setLocation(e.getXOnScreen() - dx, e.getYOnScreen() - dy);
                }
            };
            area.addMouseListener(drag);
            area.addMouseMotionListener(drag);
        }
    }

    private JComponent buildContent() {
        JPanel content = new JPanel(new BorderLayout());
        content.setOpaque(false);
        content.setBorder(BorderFactory.createEmptyBorder(0, 18, 0, 18));

        JPanel cluster = new JPanel(new BorderLayout());
        cluster.setOpaque(false);
        cluster.setBorder(BorderFactory.createEmptyBorder(0, 0, 12, 0));

        JPanel accountWrap = new JPanel(new BorderLayout());
        accountWrap.setOpaque(false);
        accountWrap.add(accountChip, BorderLayout.SOUTH);

        JPanel deckWrap = new JPanel(new BorderLayout());
        deckWrap.setOpaque(false);
        JComponent deck = buildDeck();
        deck.setPreferredSize(new Dimension(486, 144));
        deckWrap.add(deck, BorderLayout.EAST);

        cluster.add(accountWrap, BorderLayout.WEST);
        cluster.add(deckWrap, BorderLayout.CENTER);

        content.add(cluster, BorderLayout.SOUTH);
        return content;
    }

    private JComponent buildDeck() {
        JPanel deck = new JPanel(new BorderLayout(0, 6));
        this.deckPanel = deck;
        deck.setOpaque(false);

        JPanel status = new JPanel(new BorderLayout());
        status.setOpaque(false);
        JPanel statusLeft = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 4, 0));
        statusLeft.setOpaque(false);
        statusLeft.add(statusLine);
        status.add(statusLeft, BorderLayout.WEST);
        status.add(badge, BorderLayout.EAST);

        JPanel top = new JPanel(new BorderLayout(0, 2));
        top.setOpaque(false);
        top.add(status, BorderLayout.NORTH);
        top.add(progressLine, BorderLayout.SOUTH);

        JPanel launchRow = new JPanel(new BorderLayout(10, 0));
        launchRow.setOpaque(false);
        launchRow.add(launchButton, BorderLayout.CENTER);

        JPanel utilities = new JPanel(new java.awt.GridLayout(3, 1, 0, 6));
        utilities.setOpaque(false);
        utilities.setPreferredSize(new Dimension(152, 116));
        utilities.add(versionsButton);
        utilities.add(settingsButton);
        utilities.add(pluginsButton);
        launchRow.add(utilities, BorderLayout.EAST);

        JPanel versionRow = new JPanel(new BorderLayout(10, 0));
        versionRow.setOpaque(false);
        JLabel listLabel = Theme.label("游戏列表", 12f, new Color(235, 230, 222));
        JPanel listLeft = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 0, 0));
        listLeft.setOpaque(false);
        listLeft.add(listLabel);
        versionRow.add(listLeft, BorderLayout.WEST);

        Theme.styleCombo(versionCombo);
        versionCombo.setPreferredSize(new Dimension(250, 32));
        versionCombo.addActionListener(e -> onVersionSelected());
        JPanel comboWrap = new JPanel(new BorderLayout(8, 0));
        comboWrap.setOpaque(false);
        comboWrap.add(versionCombo, BorderLayout.CENTER);
        SurfaceButton openDir = new SurfaceButton("打开目录", null, Glyphs.FOLDER, false, true);
        openDir.setPreferredSize(new Dimension(96, 32));
        openDir.addActionListener(e -> openGameDir());
        comboWrap.add(openDir, BorderLayout.EAST);
        versionRow.add(comboWrap, BorderLayout.CENTER);

        deck.add(top, BorderLayout.NORTH);
        deck.add(launchRow, BorderLayout.CENTER);
        deck.add(versionRow, BorderLayout.SOUTH);

        launchButton.addActionListener(e -> doLaunch());
        versionsButton.addActionListener(e -> openVersions());
        settingsButton.addActionListener(e -> openSettings());
        pluginsButton.addActionListener(e -> new PluginsDialog(this, config).setVisible(true));
        accountChip.setOnManage(this::openAccounts);
        return deck;
    }

    private JComponent buildFooter() {
        JPanel footer = new JPanel(new BorderLayout()) {
            @Override
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = Theme.create(g);
                g2.setColor(new Color(10, 8, 9, 150));
                g2.fillRect(0, 0, getWidth(), getHeight());
                g2.setColor(new Color(255, 255, 255, 26));
                g2.fillRect(0, 0, getWidth(), 1);
                g2.dispose();
            }
        };
        footer.setOpaque(false);
        footer.setBorder(BorderFactory.createEmptyBorder(0, 18, 0, 12));
        footer.setPreferredSize(new Dimension(10, 36));

        JPanel left = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 10, 9));
        left.setOpaque(false);
        JLabel brand = Theme.label("未尽之弦",
                Theme.font(Font.BOLD, 12.5f), new Color(240, 235, 228));
        left.add(brand);
        JLabel ver = Theme.label("v" + MinecraftLauncher.LAUNCHER_UI_VERSION + " "
                + MinecraftLauncher.LAUNCHER_CHANNEL, 10.5f, new Color(200, 194, 186));
        left.add(ver);
        FlatButton refresh = new FlatButton("", Glyphs.REFRESH, false);
        refresh.setToolTipText("刷新版本列表");
        refresh.addActionListener(e -> refreshInstalledVersions());
        left.add(refresh);
        footer.add(left, BorderLayout.WEST);

        JPanel right = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.RIGHT, 10, 7));
        right.setOpaque(false);
        FlatButton tools = new FlatButton("下载工具", Glyphs.DOWNLOAD, false);
        tools.addActionListener(e -> new DownloadDialog(this, config).setVisible(true));
        FlatButton mods = new FlatButton("模组和整合包", Glyphs.VERSIONS, false);
        mods.setToolTipText("模组管理 / 下载模组 / 安装整合包");
        mods.addActionListener(e -> openMods());
        FlatButton java = new FlatButton("Java 环境", Glyphs.REFRESH, false);
        java.setToolTipText("Java 下载页：多版本下载 / 设为默认 / 删除 / 打开目录");
        java.addActionListener(e -> openJavaManager());
        FlatButton log = new FlatButton("运行日志", null, false);
        log.addActionListener(e -> {
            String version = selectedVersion();
            new LogDialog(this, getLogText(), gameDir,
                    version == null ? null : instanceDirOf(version), version).setVisible(true);
        });
        right.add(java);
        right.add(tools);
        right.add(mods);
        right.add(log);
        footer.add(right, BorderLayout.EAST);
        return footer;
    }

    // ---------------------------------------------------------------- 背景

    private final class BackgroundPanel extends JPanel {
        BackgroundPanel(java.awt.LayoutManager lm) {
            super(lm);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = Theme.create(g);
            int w = getWidth();
            int h = getHeight();
            if (bgImage != null) {
                double scale = Math.max((double) w / bgImage.getWidth(),
                        (double) h / bgImage.getHeight());
                int dw = (int) Math.round(bgImage.getWidth() * scale);
                int dh = (int) Math.round(bgImage.getHeight() * scale);
                g2.drawImage(bgImage, (w - dw) / 2, (h - dh) / 2, dw, dh, null);
            } else {
                g2.setColor(new Color(0x22, 0x1E, 0x20));
                g2.fillRect(0, 0, w, h);
            }
            // 顶部压暗，保证标题栏可读；底部渐暗，让账号卡片与启动面板落在暗部。
            g2.setPaint(new java.awt.GradientPaint(0, 0, new Color(8, 6, 8, 150),
                    0, h * 0.30f, new Color(8, 6, 8, 0)));
            g2.fillRect(0, 0, w, h);
            g2.setPaint(new java.awt.GradientPaint(0, h * 0.35f, new Color(8, 6, 8, 0),
                    0, h, new Color(8, 6, 8, 215)));
            g2.fillRect(0, 0, w, h);
            g2.setColor(new Color(0, 0, 0, 40));
            g2.fillRect(0, 0, w, h);
            g2.dispose();
        }
    }

    private void loadImages() {
        bgImage = Backgrounds.background("/bgskin.jpg");
        // 现代界面用自己的图标；2014 界面用原版「末影人头」（见 RetroFrame），
        // 两者刻意不同——切回 2014 时任务栏/托盘里应该是原来那张脸。
        BufferedImage icon = Backgrounds.image("/unfinished-strings.png");
        if (icon == null) {
            icon = Backgrounds.image("/mclauncher.png");
        }
        if (icon != null) {
            setIconImage(icon);
        }
    }

    /** 切换界面/尺寸变化后确保背景还在（背景图丢失的兜底）。 */
    void ensureBackground() {
        if (bgImage == null) {
            bgImage = Backgrounds.background("/bgskin.jpg");
        }
        invalidate();
        validate();
        repaint();
        getContentPane().invalidate();
        getContentPane().validate();
        getContentPane().repaint();
    }

    // ---------------------------------------------------------------- 状态区

    /** 状态行：状态点 + 文本；悬浮时不拦截点击。 */
    private final class StatusLine extends JComponent {
        private String text = "正在准备启动器…";
        private Color color = Theme.STATUS_BUSY;

        StatusLine() {
            setPreferredSize(new Dimension(360, 18));
        }

        void set(String value, Color c) {
            text = value == null ? "" : value;
            color = c;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = Theme.create(g);
            int cy = getHeight() / 2;
            g2.setColor(color);
            g2.fillOval(1, cy - 4, 8, 8);
            g2.setColor(new Color(0, 0, 0, 90));
            g2.drawOval(1, cy - 4, 8, 8);
            g2.setColor(new Color(244, 240, 233));
            g2.setFont(Theme.font(Font.PLAIN, 12.5f));
            int ty = (getHeight() - g2.getFontMetrics().getHeight()) / 2
                    + g2.getFontMetrics().getAscent();
            g2.drawString(Theme.elide(text, 56), 16, ty);
            g2.dispose();
        }
    }

    /** 细进度条：下载/安装时显示，空闲时完全透明。 */
    private final class ProgressLine extends JComponent {
        private long done;
        private long total;

        ProgressLine() {
            setPreferredSize(new Dimension(10, 3));
        }

        void update(long d, long t) {
            done = d;
            total = t;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            if (total <= 0) {
                return;
            }
            Graphics2D g2 = Theme.create(g);
            int w = getWidth();
            g2.setColor(new Color(255, 255, 255, 40));
            g2.fillRoundRect(0, 0, w, 3, 3, 3);
            int fill = (int) Math.max(0, Math.min(w, w * done / total));
            g2.setColor(Theme.ACCENT);
            g2.fillRoundRect(0, 0, Math.max(3, fill), 3, 3, 3);
            g2.dispose();
        }
    }

    /** 右侧大写状态徽标（READY / SELECTED / LOADING…）。 */
    private final class BadgeLabel extends JComponent {
        private String text = "LOADING";
        private Color color = new Color(205, 197, 188);

        BadgeLabel() {
            setPreferredSize(new Dimension(110, 18));
        }

        void set(String value, Color c) {
            text = value;
            color = c;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = Theme.create(g);
            g2.setFont(Theme.font(Font.BOLD, 10f));
            g2.setColor(color);
            int spacing = 2;
            int width = 0;
            for (int i = 0; i < text.length(); i++) {
                width += g2.getFontMetrics().charWidth(text.charAt(i)) + spacing;
            }
            int x = getWidth() - width + spacing;
            int ty = (getHeight() - g2.getFontMetrics().getHeight()) / 2
                    + g2.getFontMetrics().getAscent();
            for (int i = 0; i < text.length(); i++) {
                String ch = String.valueOf(text.charAt(i));
                g2.drawString(ch, x, ty);
                x += g2.getFontMetrics().charWidth(text.charAt(i)) + spacing;
            }
            g2.dispose();
        }
    }

    private void setStatus(String text, Color color) {
        SwingUtilities.invokeLater(() -> {
            statusLine.set(text, color);
            String badgeText = color == Theme.STATUS_ERROR ? "ERROR"
                    : color == Theme.STATUS_OK ? (current == null ? "OFFLINE" : "SELECTED")
                    : "WORKING";
            badge.set(badgeText, color);
        });
    }

    // ---------------------------------------------------------------- 配置 / 账号

    private void loadConfig() {
        String dir = config.getGameDir();
        gameDir = dir == null || dir.isEmpty() ? MinecraftLauncher.defaultGameDir() : new File(dir);
    }

    private void refreshAccounts() {
        current = accounts.selected();
        accountChip.setAccount(current);
        updateLaunchHint();
    }

    private void onVersionSelected() {
        String item = normalizeVersion(versionCombo.getSelectedItem());
        if (item == null) {
            return;
        }
        config.setVersion(item);
        config.save();
        updateLaunchHint();
    }

    /** 占位提示返回 null，只有真实版本目录名会返回非空。 */
    private static String normalizeVersion(Object item) {
        if (item == null) {
            return null;
        }
        String v = String.valueOf(item).trim();
        if (v.isEmpty() || v.startsWith("正在") || v.startsWith("（") || "加载中...".equals(v)) {
            return null;
        }
        return v;
    }

    private String selectedVersion() {
        return normalizeVersion(versionCombo.getSelectedItem());
    }

    private void updateLaunchHint() {
        MinecraftLauncher.LaunchHandle running = activeGame;
        if (running != null && running.isRunning()) {
            launchButton.setTitle("结束游戏");
            launchButton.setHint("游戏运行中 · 点击结束进程");
            return;
        }
        String version = selectedVersion();
        String account = current == null ? null : current.name;
        String hint;
        if (version == null && account == null) {
            hint = "请先下载版本并登录账户";
        } else if (version == null) {
            hint = "已登录 " + account + "，请先下载版本";
        } else if (account == null) {
            hint = version + " · 未登录账户";
        } else {
            hint = version + " · " + account;
        }
        launchButton.setHint(hint);
        versionsButton.setToolTipText(version == null ? "尚未选择版本" : "当前：" + version);
    }

    // ---------------------------------------------------------------- 已安装版本

    /** 只扫描游戏目录下已安装的版本；在线清单只在「版本管理/下载」里使用。 */
    private void refreshInstalledVersions() {
        final File dir = gameDir;
        setStatus("正在扫描已安装版本…", Theme.STATUS_BUSY);
        workers.submit(new Runnable() {
            @Override
            public void run() {
                // 一次扫描同时拿到「已安装」与「未完成安装」，避免两次遍历 + 两次 JSON 解析
                final MinecraftLauncher.VersionScan scan =
                        MinecraftLauncher.scanVersionIndex(dir);
                final List<String> local = scan.installedIds();
                final List<String> broken = scan.incompleteIds();
                log("版本列表：" + local.size() + " 个已安装"
                        + (broken.isEmpty() ? "" : "、" + broken.size() + " 个未完成")
                        + "（" + scan.source + " " + scan.elapsedMs + " ms）");
                SwingUtilities.invokeLater(new Runnable() {
                    @Override
                    public void run() {
                        versionCombo.removeAllItems();
                        if (local.isEmpty()) {
                            versionCombo.addItem(NO_VERSION);
                        } else {
                            for (String id : local) {
                                versionCombo.addItem(id);
                            }
                            String saved = config.getVersion();
                            if (saved != null && local.contains(saved)) {
                                versionCombo.setSelectedItem(saved);
                            } else {
                                versionCombo.setSelectedItem(local.get(0));
                                config.setVersion(local.get(0));
                                config.save();
                            }
                        }
                        if (!broken.isEmpty()) {
                            log("发现 " + broken.size() + " 个未完成安装的版本：" + broken
                                    + "（可在「版本管理 → 校验/修复」补齐）");
                        }
                        versionsButton.setHint(local.isEmpty()
                                ? "尚未安装任何版本" : local.size() + " 个版本已安装"
                                        + (broken.isEmpty() ? "" : " · " + broken.size() + " 个待修复"));
                        updateLaunchHint();
                        if (local.isEmpty() && !broken.isEmpty()) {
                            setStatus("有 " + broken.size() + " 个版本未完成安装，请打开「版本管理」校验修复",
                                    Theme.STATUS_BUSY);
                        } else if (local.isEmpty()) {
                            setStatus("未找到已安装版本，请打开「版本管理」下载",
                                    Theme.STATUS_BUSY);
                        } else {
                            setStatus("已安装 " + local.size() + " 个版本 · " + dir.getName(),
                                    Theme.STATUS_OK);
                        }
                    }
                });
            }
        });
    }

    // ---------------------------------------------------------------- 动作

    private void doLaunch() {
        MinecraftLauncher.LaunchHandle running = activeGame;
        if (running != null && running.isRunning()) {
            stopGame(running);
            return;
        }
        final String version = selectedVersion();
        if (version == null) {
            setStatus("请先选择游戏版本", Theme.STATUS_ERROR);
            return;
        }
        final Account account = current;
        if (account == null) {
            setStatus("请先添加账户", Theme.STATUS_ERROR);
            openAccounts();
            return;
        }

        startBusy("正在检查运行环境…");
        stoppingGame = false;
        // Java 探测 / 兼容性检查 / 外置登录组件下载都可能联网或起子进程，
        // 一律放到后台线程，EDT 只负责弹框和更新状态（否则会「概率性卡死」）。
        workers.submit(new Runnable() {
            @Override
            public void run() {
                LaunchPrep prep;
                try {
                    prep = prepareLaunch(version, account);
                } catch (final Exception ex) {
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            endBusy();
                            setStatus("启动前检查失败：" + brief(ex.getMessage()), Theme.STATUS_ERROR);
                            log("启动前检查失败：" + ex.getMessage());
                        }
                    });
                    return;
                }
                final LaunchPrep result = prep;
                SwingUtilities.invokeLater(new Runnable() {
                    @Override
                    public void run() {
                        continueLaunch(version, account, result);
                    }
                });
            }
        });
    }

    /** 后台阶段产出的启动参数。 */
    private static final class LaunchPrep {
        JavaRuntime java;
        Compatibility.Report report;
        JavaPlan plan;
        int requiredJava;
        String authlibInjector = "";
        String authlibError;
    }

    /** 后台：选 Java、跑兼容性检查、准备外置登录组件。 */
    private LaunchPrep prepareLaunch(String version, Account account) throws Exception {
        LaunchPrep prep = new LaunchPrep();
        // 更智能的 Java 选择：版本 JSON 声明 + 加载器规则 + 模组 depends.java + 经验库
        prep.plan = JavaPlan.forInstance(gameDir, version);
        prep.requiredJava = prep.plan.required;
        String configured = config.getJavaForVersion(version);
        if (configured == null || configured.trim().isEmpty()) {
            configured = config.getJavaPath();
        }
        // 有必要时才等一次完整扫描；配置了路径的直接探测即可。
        if (configured == null || configured.trim().isEmpty()) {
            JavaRuntime.detectAllBlocking(12000L);
        } else {
            JavaRuntime.warmUp();
        }
        prep.java = prep.plan.pick(configured);
        prep.report = Compatibility.check(gameDir, version, prep.java, config.getMemoryMb());
        String server = account.server;
        if (server != null && !server.trim().isEmpty()) {
            try {
                prep.authlibInjector = AuthlibInjector.ensure().getAbsolutePath();
            } catch (IOException e) {
                prep.authlibError = e.getMessage();
            }
        }
        return prep;
    }

    /** EDT：展示检查结果，必要时提示自动下载 Java，然后真正启动。 */
    private void continueLaunch(final String version, final Account account, final LaunchPrep prep) {
        final Compatibility.Report report = prep.report;
        if (prep.plan != null) {
            log("Java 需求：" + prep.plan.summary());
            for (String reason : prep.plan.reasons) {
                log("  · " + reason);
            }
        }
        log("兼容性检查：" + report.summary());
        for (Compatibility.Issue issue : report.issues) {
            log(issue.toString());
        }
        if (prep.authlibError != null) {
            endBusy();
            setStatus("外置登录组件下载失败", Theme.STATUS_ERROR);
            new MessageDialog(this, "外置登录组件下载失败",
                    prep.authlibError + "\n\n请检查网络后重试，或改用离线 / 微软账号。", true)
                    .setVisible(true);
            return;
        }
        // Java 缺失或版本过低：主动提示自动下载（Adoptium / Mojang 运行时）。
        if (prep.requiredJava > 0
                && (prep.java == null || prep.java.major < prep.requiredJava)) {
            final int target = prep.requiredJava;
            endBusy();
            boolean go = ConfirmDialog.ask(this, "需要安装 Java " + target,
                    "该版本需要 Java " + target + " 或更高版本，"
                            + (prep.java == null ? "当前没有可用的 Java。"
                                    : "当前只有 Java " + prep.java.major + "。")
                            + "\n\n要现在自动下载 Java " + target + " 吗？"
                            + "（约 40–80 MB，下载后自动继续启动）", "自动下载");
            if (!go) {
                setStatus("已取消：缺少 Java " + target, Theme.STATUS_ERROR);
                openJavaManager();
                return;
            }
            autoDownloadJava(version, account, target);
            return;
        }
        if (prep.java != null) {
            log("使用 Java " + prep.java.major + "（" + prep.java.vendor + "）：" + prep.java.path);
        }
        if (report.hasError()) {
            String hint = "\n\n可在「版本管理 → 实例设置」中为该版本单独指定 Java。";
            if (report.overrideable()) {
                endBusy();
                boolean go = ConfirmDialog.ask(this, "兼容性检查未通过",
                        report.text() + hint + "\n\n仍然尝试启动吗？", "仍然启动");
                if (!go) {
                    setStatus(report.summary(), Theme.STATUS_ERROR);
                    log("已取消启动：" + report.summary());
                    return;
                }
                log("用户选择忽略兼容性错误继续启动");
            } else {
                endBusy();
                setStatus(report.summary(), Theme.STATUS_ERROR);
                RepairDialog.show(this, config, gameDir, version, "兼容性检查未通过",
                        report.text() + hint, null, new Runnable() {
                            @Override
                            public void run() {
                                doLaunch();
                            }
                        });
                return;
            }
        } else if (report.hasWarning()) {
            setStatus(report.summary(), Theme.STATUS_BUSY);
            log("兼容性提示共 " + report.warnings() + " 条（不阻止启动）");
        }
        startGame(version, account, prep.java, prep.authlibInjector);
    }

    /** EDT：后台下载 Java（带进度条），完成后再走一次完整的启动流程。 */
    private void autoDownloadJava(final String version, final Account account, final int major) {
        endBusy();
        final ProgressPanel panel = new ProgressPanel();
        final javax.swing.JDialog dialog = new javax.swing.JDialog(this, "正在下载 Java " + major, false);
        final JButton cancelButton = new JButton("取消");
        final java.util.concurrent.atomic.AtomicBoolean cancelled =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        cancelButton.addActionListener(e -> {
            cancelled.set(true);
            cancelButton.setEnabled(false);
            panel.setStatus("正在取消…");
        });
        JPanel south = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.RIGHT));
        south.add(cancelButton);
        JPanel wrap = new JPanel(new BorderLayout(0, 6));
        wrap.setBorder(BorderFactory.createEmptyBorder(12, 14, 10, 14));
        wrap.add(panel, BorderLayout.CENTER);
        wrap.add(south, BorderLayout.SOUTH);
        dialog.setContentPane(wrap);
        panel.setStatus("正在连接 Adoptium…");
        dialog.pack();
        dialog.setLocationRelativeTo(this);
        dialog.setVisible(true);
        workers.submit(new Runnable() {
            @Override
            public void run() {
                String error = null;
                try {
                    JavaDownloader.download(major, new JavaDownloader.Listener() {
                        @Override
                        public void onStatus(final String text) {
                            SwingUtilities.invokeLater(new Runnable() {
                                @Override
                                public void run() {
                                    panel.setStatus(text);
                                }
                            });
                        }

                        @Override
                        public void onProgress(final long done, final long total) {
                            SwingUtilities.invokeLater(new Runnable() {
                                @Override
                                public void run() {
                                    panel.setProgress(done, total);
                                }
                            });
                        }

                        @Override
                        public void onLog(final String line) {
                            log(line);
                        }
                    }, new HttpUtil.CancelCheck() {
                        @Override
                        public boolean isCancelled() {
                            return cancelled.get();
                        }
                    });
                } catch (Exception e) {
                    error = e.getMessage();
                }
                final String fail = error;
                SwingUtilities.invokeLater(new Runnable() {
                    @Override
                    public void run() {
                        dialog.dispose();
                        if (fail != null) {
                            setStatus("Java " + major + " 下载失败", Theme.STATUS_ERROR);
                            boolean retry = ConfirmDialog.ask(MainFrame.this, "Java 下载失败",
                                    fail + "\n\n可以打开「Java 管理」重新下载，或手动选择已安装的 Java。",
                                    "打开 Java 管理");
                            if (retry) {
                                openJavaManager();
                            }
                            return;
                        }
                        if (cancelled.get()) {
                            setStatus("已取消 Java 下载", Theme.STATUS_ERROR);
                            return;
                        }
                        log("Java " + major + " 下载完成，重新检查后启动");
                        doLaunch();
                    }
                });
            }
        });
    }

    /** 打开 Java 运行时管理面板（多版本下载 / 删除 / 设为默认）。 */
    void openJavaManager() {
        new JavaDialog(this, config).setVisible(true);
    }

    /** 组装并启动游戏进程（后台线程）。 */
    private void startGame(final String version, final Account account, final JavaRuntime java,
                           final String authlibInjector) {
        final AuthResult auth = account.toAuthResult();
        final MinecraftLauncher.Config cfg = new MinecraftLauncher.Config();
        cfg.gameDir = gameDir;
        cfg.javaPath = java == null ? config.getJavaPath() : java.path;
        cfg.java64 = java == null || java.x64;
        cfg.autoChinese = config.getAutoChinese();
        cfg.versionId = version;
        cfg.instanceDir = instanceDirOf(version);
        cfg.versionType = config.getVersionType();
        cfg.memoryMB = config.getMemoryMb();
        cfg.segments = config.getSegmentCount();
        cfg.auth = auth;
        cfg.authlibServer = auth.authlibServer == null ? "" : auth.authlibServer;
        if (!cfg.authlibServer.isEmpty()) {
            cfg.authlibInjector = authlibInjector;
            log("外置登录：authlib-injector = " + authlibInjector + " → " + cfg.authlibServer);
        }
        cfg.source = config.source();
        cfg.reuseDirs = config.getReuseDirs();
        // 启动路径默认只校验大小（快）；下载/安装/校验修复才做全量 SHA-1
        cfg.strictVerify = config.getStrictVerify() && config.getVerifyOnLaunch();
        cfg.extraJvmArgs = config.getInstanceJvmArgs(version);
        cfg.extraGameArgs = config.getInstanceGameArgs(version);
        cfg.mcVersion = com.forgottenmelody.mc.Paths.readVersionMeta(gameDir, version) == null
                ? "" : com.forgottenmelody.mc.Paths.readVersionMeta(gameDir, version)[1];
        java.util.List<String> launchNotes = new java.util.ArrayList<String>();
        cfg.launchLog = launchNotes;
        lastLaunchNotes = launchNotes;
        com.forgottenmelody.mc.JvmArgs.Result cleanedArgs =
                com.forgottenmelody.mc.MinecraftLauncher.prependExtraJvmArgs(cfg);
        if (cleanedArgs.changed()) {
            for (String note : cleanedArgs.dropped) {
                log(note);
            }
            if (!cleanedArgs.game.isEmpty()) {
                log("已把 JVM 参数里的游戏选项挪到游戏参数：" + cleanedArgs.game);
            }
        }
        lastLaunchJava = cfg.javaPath;
        lastLaunchVersion = version;
        emitLaunchStatus("launching", version, 0, "");
        config.setVersion(version);
        config.save();
        if (cfg.instanceDir != null && !cfg.instanceDir.equals(gameDir)) {
            log("版本隔离（" + Isolation.label(config.getIsolation()) + "）："
                    + cfg.instanceDir.getAbsolutePath());
            log("提示：该版本的 mods / config / saves 位于上面这个目录；"
                    + "如需全部共享，可在「启动设置 → 版本隔离」切换。");
        }
        startBusy("准备启动 " + version + " …");
        workers.submit(new Runnable() {
            @Override
            public void run() {
                try {
                    final MinecraftLauncher.LaunchHandle handle = MinecraftLauncher.launch(cfg,
                            new MinecraftLauncher.Listener() {
                                @Override
                                public void onLog(String line) {
                                    log(line);
                                }

                                @Override
                                public void onStatus(String status) {
                                    setStatus(status, Theme.STATUS_BUSY);
                                }

                                @Override
                                public void onProgress(long downloaded, long total) {
                                    progress(downloaded, total);
                                }
                            }, CANCEL_NEVER);
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            activeGame = handle;
                            updateRunningState(true);
                            setStatus("游戏运行中：" + version, Theme.STATUS_OK);
                        }
                    });
                    handle.setExitListener(new MinecraftLauncher.LaunchHandle.ExitListener() {
                        @Override
                        public void onExit(int code, MinecraftLauncher.LaunchHandle h) {
                            gameExited(h, code);
                        }
                    });
                } catch (final Exception ex) {
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            activeGame = null;
                            updateRunningState(false);
                            setStatus("启动失败：" + brief(ex.getMessage()), Theme.STATUS_ERROR);
                            log("启动失败：" + ex.getMessage());
                            java.util.List<LogAnalyzer.Finding> findings =
                                    LogAnalyzer.analyze(ex.getMessage());
                            RepairDialog.show(MainFrame.this, config, gameDir, version,
                                    "启动失败", ex.getMessage(), findings, new Runnable() {
                                        @Override
                                        public void run() {
                                            doLaunch();
                                        }
                                    });
                        }
                    });
                } finally {
                    endBusy();
                }
            }
        });
    }

    /** 游戏进程结束：恢复正常按钮，异常退出时把最后几行输出显示出来。 */
    private void gameExited(final MinecraftLauncher.LaunchHandle handle, final int code) {
        SwingUtilities.invokeLater(new Runnable() {
            @Override
            public void run() {
                if (activeGame == handle) {
                    activeGame = null;
                }
                updateRunningState(false);
                if (stoppingGame) {
                    stoppingGame = false;
                    emitLaunchStatus("stopped", lastLaunchVersion, code, "");
                    setStatus("已结束游戏进程", Theme.STATUS_OK);
                    log("用户结束了游戏进程（退出码 " + code + "）");
                    return;
                }
                StringBuilder tail = new StringBuilder();
                for (String line : handle.tail(12)) {
                    tail.append(line).append('\n');
                }
                final String exitVersion = lastLaunchVersion == null ? config.getVersion() : lastLaunchVersion;
                final String exitJava = lastLaunchJava;
                if (code != 0) {
                    emitLaunchStatus("crashed", exitVersion, code, tail.toString());
                    setStatus("游戏异常退出（代码 " + code + "）", Theme.STATUS_ERROR);
                    log("游戏异常退出（代码 " + code + "），最近输出：\n" + tail);
                    String combined = tail + "\n" + readGameLog();
                    int learned = JavaMemory.learnFromLog(exitVersion, combined);
                    if (learned > 0) {
                        log("经验库：从崩溃日志学到该实例需要 Java " + learned
                                + "，下次启动会自动选择更高的 Java");
                    } else if (!combined.contains("UnsupportedClassVersionError")) {
                        // JVM 正常起来了（只是模组/游戏崩了），这个 Java 可以继续用
                        JavaMemory.recordGood(exitVersion, exitJava);
                    }
                    String analysis = LogAnalyzer.report(LogAnalyzer.analyze(combined),
                            LogAnalyzer.rootCauseLine(combined));
                    if (!lastLaunchNotes.isEmpty()) {
                        StringBuilder notes = new StringBuilder();
                        for (String note : lastLaunchNotes) {
                            notes.append("· ").append(note).append('\n');
                        }
                        analysis = "本次启动已自动处理：" + notes + "\n" + analysis;
                    }
                    java.util.List<LogAnalyzer.Finding> findings = LogAnalyzer.analyze(combined);
                    RepairDialog.show(MainFrame.this, config, gameDir,
                            selectedVersion() == null ? config.getVersion() : selectedVersion(),
                            "游戏异常退出（代码 " + code + "）",
                            analysis + "\n\n最近输出：\n" + tail, findings, new Runnable() {
                                @Override
                                public void run() {
                                    doLaunch();
                                }
                            });
                } else {
                    JavaMemory.recordGood(exitVersion, exitJava);
                    emitLaunchStatus("exited", exitVersion, 0, "");
                    setStatus("游戏已退出", Theme.STATUS_OK);
                    log("游戏已退出（代码 0）");
                }
            }
        });
    }

    /**
     * 把游戏状态推给插件与本地服务（{@code launch.status} 事件）。
     *
     * <p>没有这一步，插件只能靠猜：之前的版本<b>从不发这个事件</b>，
     * 示例插件里的 {@code launch.status} 订阅形同虚设。
     */
    private void emitLaunchStatus(String status, String versionId, int exitCode, String tail) {
        try {
            com.forgottenmelody.core.Engine engine =
                    com.forgottenmelody.core.Bootstrap.engine(config);
            if (engine == null) {
                return;
            }
            java.util.Map<String, Object> data = new java.util.LinkedHashMap<String, Object>();
            data.put("status", status);
            data.put("versionId", versionId == null ? "" : versionId);
            data.put("exitCode", exitCode);
            if (tail != null && !tail.isEmpty()) {
                data.put("tail", tail);
            }
            engine.emit("launch.status", data);
        } catch (RuntimeException ignored) {
            // 没人订阅时出问题不影响游戏
        }
    }

    /** 读取最近的游戏日志（最多 60 KB），供报错分析使用。 */
    private String readGameLog() {
        File logFile = MinecraftLauncher.gameLogFile();
        if (!logFile.isFile()) {
            return "";
        }
        java.io.InputStream in = null;
        try {
            long length = logFile.length();
            long skip = Math.max(0, length - 60 * 1024);
            in = new java.io.FileInputStream(logFile);
            long skipped = 0;
            while (skipped < skip) {
                long n = in.skip(skip - skipped);
                if (n <= 0) {
                    break;
                }
                skipped += n;
            }
            byte[] buf = new byte[(int) Math.min(60 * 1024, length - skipped)];
            int off = 0;
            int n;
            while (off < buf.length && (n = in.read(buf, off, buf.length - off)) > 0) {
                off += n;
            }
            return new String(buf, 0, off, "UTF-8");
        } catch (Exception e) {
            return "";
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (Exception ignored) {
                    // 忽略。
                }
            }
        }
    }

    private void stopGame(final MinecraftLauncher.LaunchHandle handle) {
        if (handle == null || !handle.isRunning()) {
            return;
        }
        if (!ConfirmDialog.ask(this, "结束游戏",
                "确定要结束正在运行的游戏进程吗？未保存的世界进度可能丢失。", "结束游戏")) {
            return;
        }
        stoppingGame = true;
        setStatus("正在结束游戏进程…", Theme.STATUS_BUSY);
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                handle.stop();
            }
        }, "game-stopper");
        t.setDaemon(true);
        t.start();
    }

    private void updateRunningState(boolean running) {
        if (running) {
            launchButton.setTitle("结束游戏");
            launchButton.setHint("游戏运行中 · 点击结束进程");
            versionsButton.setEnabled(false);
        } else {
            launchButton.setTitle("启动游戏");
            versionsButton.setEnabled(true);
            updateLaunchHint();
        }
    }

    /**
     * 该版本实际使用的游戏目录：整合包实例优先，其次是版本隔离目录。
     *
     * <p>默认「完全隔离」下每个版本使用 {@code versions/<id>/}，
     * 关卡隔离/关闭隔离可在设置里切换。
     */
    private File instanceDirOf(String version) {
        return Isolation.resolve(gameDir, version, config.getInstanceDir(version),
                config.getIsolation());
    }

    private static final HttpUtil.CancelCheck CANCEL_NEVER = new HttpUtil.CancelCheck() {
        @Override
        public boolean isCancelled() {
            return false;
        }
    };

    private void openVersions() {
        try {
            VersionsDialog dialog = new VersionsDialog(this, config, gameDir, accounts);
            dialog.setVisible(true);
            if (dialog.isChanged()) {
                if (dialog.getSelectedVersion() != null) {
                    config.setVersion(dialog.getSelectedVersion());
                    config.save();
                }
                refreshInstalledVersions();
            }
        } catch (Throwable t) {
            // 打不开时给出可诊断的信息，而不是「点了没反应」
            reportOpenFailure("版本管理 / 下载", t);
        }
    }

    private void openAccounts() {
        try {
            AccountsDialog dialog = new AccountsDialog(this, accounts);
            dialog.setVisible(true);
            refreshAccounts();
        } catch (Throwable t) {
            reportOpenFailure("账户管理", t);
        }
    }

    private void openMods() {
        String version = selectedVersion();
        if (version == null) {
            setStatus("请先选择游戏版本", Theme.STATUS_ERROR);
            return;
        }
        try {
            ModsDialog dialog = new ModsDialog(this, config, gameDir, version);
            dialog.setVisible(true);
            if (dialog.installedPackVersion() != null) {
                // 整合包安装后会切到新版本并可能补充版本文件，重扫一次。
                refreshInstalledVersions();
                log("已安装整合包：" + dialog.installedPackVersion());
            } else if (dialog.isChanged()) {
                log("模组目录已更新：" + version);
            }
        } catch (Throwable t) {
            reportOpenFailure("模组和整合包", t);
        }
    }

    /** 对话框构造/显示失败时的统一兜底：记日志 + 弹窗，避免「点了没反应」。 */
    void reportOpenFailure(String what, Throwable t) {
        String message = t == null ? "" : String.valueOf(t.getMessage());
        log("打开「" + what + "」失败：" + t);
        setStatus("打开「" + what + "」失败", Theme.STATUS_ERROR);
        try {
            new MessageDialog(this, "打开失败：" + what,
                    "界面初始化时出错，已记录日志。\n\n" + t + (message.isEmpty() ? "" : "\n" + message)
                            + "\n\n常见原因：屏幕缩放过大导致窗口超出可用区域、"
                            + "Java 运行时缺少 Swing 组件、或系统字体异常。\n"
                            + "可尝试在「启动设置」把界面缩放改成 100% 后重试。", true)
                    .setVisible(true);
        } catch (Throwable ignored) {
            // 连提示框都开不了时只能依赖日志
        }
    }

    /** 右下角操作区（启动按钮 + 版本下拉）在窗口内的矩形，供切换动画对齐。 */
    java.awt.Rectangle controlArea() {
        if (deckPanel != null && deckPanel.getParent() != null) {
            return SwingUtilities.convertRectangle(deckPanel.getParent(), deckPanel.getBounds(),
                    getContentPane());
        }
        return new java.awt.Rectangle(Math.max(0, getWidth() - 500),
                Math.max(0, getHeight() - 160), 486, 144);
    }

    // ---------------------------------------------------------------- 供 2014 界面调用

    /** 已安装版本列表（主界面下拉框的当前内容）。 */
    java.util.List<String> localVersions() {
        java.util.List<String> list = new java.util.ArrayList<String>();
        for (int i = 0; i < versionCombo.getItemCount(); i++) {
            String id = normalizeVersion(versionCombo.getItemAt(i));
            if (id != null) {
                list.add(id);
            }
        }
        return list;
    }

    /** 2014 界面里选择版本：同步到主界面下拉框与配置。 */
    void selectVersion(String id) {
        if (id == null) {
            return;
        }
        for (int i = 0; i < versionCombo.getItemCount(); i++) {
            if (id.equals(normalizeVersion(versionCombo.getItemAt(i)))) {
                versionCombo.setSelectedIndex(i);
                return;
            }
        }
    }

    String currentVersion() {
        return selectedVersion();
    }

    boolean isGameRunning() {
        MinecraftLauncher.LaunchHandle handle = activeGame;
        return handle != null && handle.isRunning();
    }

    /** 2014 界面点「启动游戏」：复用主界面的启动流程（含兼容性检查/结束进程）。 */
    void launchFromRetro() {
        doLaunch();
    }

    void openVersionsFromRetro() {
        openVersions();
    }

    void openModsFromRetro() {
        openMods();
    }

    void openAccountsFromRetro() {
        openAccounts();
    }

    void openGameDirFromRetro() {
        openGameDir();
    }

    void openDownloadToolsFromRetro() {
        try {
            new DownloadDialog(this, config).setVisible(true);
        } catch (Throwable t) {
            reportOpenFailure("下载工具", t);
        }
    }

    /** 2014 界面的「生成启动脚本」入口：用当前选中版本与当前账户。 */
    void openLaunchScriptFromRetro() {
        openLaunchScript();
    }

    /** 生成启动脚本（现代界面菜单/2014 卡片共用）。 */
    private void openLaunchScript() {
        String version = selectedVersion();
        if (version == null) {
            setStatus("请先选择游戏版本", Theme.STATUS_ERROR);
            return;
        }
        try {
            new LaunchScriptDialog(this, config, gameDir, version, current).setVisible(true);
        } catch (Throwable t) {
            reportOpenFailure("启动脚本", t);
        }
    }

    /** 2014 界面的设置面板保存后：重新读取目录/账号/版本。 */
    void reloadFromConfig() {
        loadConfig();
        refreshAccounts();
        refreshInstalledVersions();
        updateLaunchHint();
    }

    ConfigStore configStore() {
        return config;
    }

    AccountStore accountStore() {
        return accounts;
    }

    File gameDirectory() {
        return gameDir;
    }

    Account currentAccount() {
        return current;
    }

    private void openSettings() {
        try {
            SettingsDialog dialog = new SettingsDialog(this, config, gameDir);
            dialog.setRetroAction(() -> RetroTransition.switchToRetro(this));
            dialog.setVisible(true);
            if (dialog.isSaved()) {
                gameDir = dialog.getGameDir();
                refreshInstalledVersions();
                updateLaunchHint();
            }
        } catch (Throwable t) {
            reportOpenFailure("启动设置", t);
        }
    }

    /**
     * 「打开目录」打开的应该是**当前选中实例**的文件夹（隔离模式下实例在
     * versions/&lt;id&gt; 或 instances/&lt;packId&gt;），而不是游戏根目录。
     */
    private void openGameDir() {
        File dir = currentInstanceDir();
        try {
            if (!dir.isDirectory() && !dir.mkdirs()) {
                showError("打开目录失败", "目录不存在且无法创建：" + dir.getAbsolutePath());
                return;
            }
            if (Desktop.isDesktopSupported()
                    && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                Desktop.getDesktop().open(dir);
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
    }

    /** 当前选中版本实际使用的实例目录（隔离/整合包实例都算）。 */
    File currentInstanceDir() {
        String version = selectedVersion();
        if (version == null || version.isEmpty()) {
            version = config.getVersion();
        }
        return com.forgottenmelody.mc.InstanceLayout.activeDir(gameDir, version,
                config.getIsolation(), version == null ? "" : config.getInstanceDir(version));
    }

    // ---------------------------------------------------------------- 状态更新

    private void startBusy(final String text) {
        busy = true;
        SwingUtilities.invokeLater(() -> {
            launchButton.setEnabled(false);
            versionsButton.setEnabled(false);
            setStatus(text, Theme.STATUS_BUSY);
        });
    }

    private void endBusy() {
        busy = false;
        SwingUtilities.invokeLater(() -> {
            MinecraftLauncher.LaunchHandle running = activeGame;
            boolean gameRunning = running != null && running.isRunning();
            launchButton.setEnabled(true);
            versionsButton.setEnabled(!gameRunning);
            if (gameRunning) {
                updateRunningState(true);
            }
        });
    }

    private long maxProgressSeen;

    private void progress(long done, long total) {
        if (done < maxProgressSeen && total > 0 && done < total) {
            return;   // 进度只增不减（多进程/回退链路会各自从 0 开始）
        }
        maxProgressSeen = Math.max(maxProgressSeen, done);
        long now = System.currentTimeMillis();
        if (now - lastProgressUi < 70 && total > 0 && done < total) {
            return;
        }
        lastProgressUi = now;
        SwingUtilities.invokeLater(() -> progressLine.update(done, total));
        // 速度按 ≥700ms 的窗口算，避免抖动
        if (speedWindowAt == 0 || now - speedWindowAt >= 700) {
            if (speedWindowAt > 0 && done >= speedWindowBytes) {
                double perSec = (done - speedWindowBytes) * 1000.0 / (now - speedWindowAt);
                if (perSec > 1024 && total > 0 && done < total) {
                    long eta = (long) ((total - done) / perSec);
                    setStatus("下载中 " + percentOf(done, total) + "% · " + humanSpeed(perSec)
                            + (eta > 0 && eta < 36000 ? " · 剩余 " + humanEta(eta) : ""),
                            Theme.STATUS_BUSY);
                }
            }
            speedWindowAt = now;
            speedWindowBytes = done;
        }
    }

    private long speedWindowAt;
    private long speedWindowBytes;

    private static int percentOf(long done, long total) {
        return (int) Math.max(0, Math.min(100, total <= 0 ? 0 : done * 100 / total));
    }

    private static String humanSpeed(double bytesPerSec) {
        if (bytesPerSec < 1024 * 1024) {
            return String.format("%.0f KB/s", bytesPerSec / 1024.0);
        }
        return String.format("%.2f MB/s", bytesPerSec / 1048576.0);
    }

    private static String humanEta(long seconds) {
        if (seconds < 60) {
            return seconds + "s";
        }
        if (seconds < 3600) {
            return (seconds / 60) + "m" + (seconds % 60) + "s";
        }
        return (seconds / 3600) + "h" + ((seconds % 3600) / 60) + "m";
    }

    private void showError(String title, String message) {
        new MessageDialog(this, title, message, true).setVisible(true);
    }

    private final List<String> logLines = new ArrayList<String>();

    private void log(String line) {
        if (line == null) {
            return;
        }
        synchronized (logLines) {
            logLines.add(line);
            if (logLines.size() > 500) {
                logLines.remove(0);
            }
        }
    }

    private String getLogText() {
        synchronized (logLines) {
            StringBuilder sb = new StringBuilder();
            for (String line : logLines) {
                sb.append(line).append('\n');
            }
            return sb.toString();
        }
    }

    void shutdown() {
        workers.shutdownNow();
    }

    private static String brief(String msg) {
        if (msg == null) {
            return "";
        }
        String s = msg.replace('\n', ' ').replace('\r', ' ').trim();
        return s.length() > 120 ? s.substring(0, 120) + "…" : s;
    }

    /** 供启动器主类与测试读取当前游戏目录。 */
    public File getGameDir() {
        return gameDir;
    }

    /** 供外部（如托盘、测试）触发一次已安装版本刷新。 */
    public void refreshVersions() {
        refreshInstalledVersions();
    }

    /** 简单提示窗（保留给外部调用）。 */
    public void alert(String message) {
        JOptionPane.showMessageDialog(this, message, TITLE, JOptionPane.INFORMATION_MESSAGE);
    }

    /** 记录一份可读的界面快照，便于回归比对（开发期使用）。 */
    public BufferedImage renderSnapshot() {
        BufferedImage img = new BufferedImage(Math.max(1, getWidth()), Math.max(1, getHeight()),
                BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        printAll(g);
        g.dispose();
        return img;
    }

    /** 关闭钩子：停止后台线程池。 */
    {
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                shutdown();
            }
        });
    }
}
