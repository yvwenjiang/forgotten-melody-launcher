package com.forgottenmelody.ui;

import com.forgottenmelody.auth.Account;
import com.forgottenmelody.auth.AccountStore;
import com.forgottenmelody.auth.AuthResult;
import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.download.HttpUtil;
import com.forgottenmelody.mc.DownloadSource;
import com.forgottenmelody.mc.DownloadSources;
import com.forgottenmelody.mc.MinecraftLauncher;
import com.forgottenmelody.mc.VersionManifest;

import javax.imageio.ImageIO;
import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;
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
 * 主窗口：对齐「忘却的旋律启动器重制版」的界面语言。
 *
 * <p>无系统标题栏的整幅背景 + 左下账号卡片 + 右下启动面板 + 底部玻璃条。
 * 所有耗时操作（版本清单、下载、安装、启动）都在后台线程执行，
 * 界面更新统一回到 EDT。
 */
public final class MainFrame extends JFrame {

    private static final String TITLE = "忘却的旋律启动器";
    private static final int WINDOW_W = 945;
    private static final int WINDOW_H = 582;

    private final ConfigStore config = new ConfigStore();
    private final AccountStore accounts = new AccountStore();
    private volatile Account current;
    private File gameDir;

    private final AccountChip accountChip = new AccountChip();
    private final SurfaceButton launchButton =
            new SurfaceButton("启动游戏", "请先选择已安装版本", Glyphs.PLAY, false);
    private final SurfaceButton versionsButton =
            new SurfaceButton("切换版本", "正在读取版本…", Glyphs.VERSIONS, false, true);
    private final SurfaceButton settingsButton =
            new SurfaceButton("启动设置", "Java、内存与下载", Glyphs.SETTINGS, false, true);

    private final javax.swing.JComboBox<String> versionCombo = new javax.swing.JComboBox<String>();
    private final List<String> allVersions = new ArrayList<String>();

    private final StatusLine statusLine = new StatusLine();
    private final BadgeLabel badge = new BadgeLabel();
    private final ProgressLine progressLine = new ProgressLine();

    private BufferedImage bgImage;
    private volatile long lastProgressUi;
    private volatile boolean busy;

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
        setMinimumSize(new Dimension(880, 560));
        setLocationRelativeTo(null);
        versionCombo.addItem("正在读取版本…");
        loadConfig();
        refreshAccounts();
        fetchVersionsAsync();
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

        JPanel utilities = new JPanel(new java.awt.GridLayout(2, 1, 0, 6));
        utilities.setOpaque(false);
        utilities.setPreferredSize(new Dimension(152, 78));
        utilities.add(versionsButton);
        utilities.add(settingsButton);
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
        JLabel brand = Theme.label("忘却的旋律",
                Theme.font(Font.BOLD, 12.5f), new Color(240, 235, 228));
        left.add(brand);
        JLabel ver = Theme.label("Launcher " + MinecraftLauncher.LAUNCHER_VERSION, 10.5f,
                new Color(200, 194, 186));
        left.add(ver);
        FlatButton refresh = new FlatButton("", Glyphs.REFRESH, false);
        refresh.setToolTipText("刷新版本列表");
        refresh.addActionListener(e -> fetchVersionsAsync());
        left.add(refresh);
        footer.add(left, BorderLayout.WEST);

        JPanel right = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.RIGHT, 10, 7));
        right.setOpaque(false);
        FlatButton tools = new FlatButton("下载工具", Glyphs.DOWNLOAD, false);
        tools.addActionListener(e -> new DownloadDialog(this, config).setVisible(true));
        FlatButton log = new FlatButton("运行日志", null, false);
        log.addActionListener(e -> new LogDialog(this, getLogText()).setVisible(true));
        right.add(tools);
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
        bgImage = loadImage("/bgskin.jpg");
        BufferedImage icon = loadImage("/mclauncher.png");
        if (icon != null) {
            setIconImage(icon);
        }
    }

    private static BufferedImage loadImage(String path) {
        InputStream in = MainFrame.class.getResourceAsStream(path);
        if (in == null) {
            return null;
        }
        try {
            return ImageIO.read(in);
        } catch (Exception e) {
            return null;
        } finally {
            try {
                in.close();
            } catch (Exception ignored) {
                // 忽略关闭异常。
            }
        }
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
        versionCombo.setSelectedItem(config.getVersion());
    }

    private void refreshAccounts() {
        current = accounts.selected();
        accountChip.setAccount(current);
        updateLaunchHint();
    }

    private void onVersionSelected() {
        Object item = versionCombo.getSelectedItem();
        if (item == null || "加载中...".equals(item)
                || String.valueOf(item).startsWith("正在读取")) {
            return;
        }
        config.setVersion(String.valueOf(item));
        config.save();
        updateLaunchHint();
    }

    private String selectedVersion() {
        Object item = versionCombo.getSelectedItem();
        if (item == null) {
            return null;
        }
        String v = String.valueOf(item).trim();
        return v.isEmpty() || "加载中...".equals(v) || v.startsWith("正在读取") ? null : v;
    }

    private void updateLaunchHint() {
        String version = selectedVersion();
        String account = current == null ? null : current.name;
        String hint;
        if (version == null && account == null) {
            hint = "请先登录账户并选择版本";
        } else if (version == null) {
            hint = "已登录 " + account + "，请选择版本";
        } else if (account == null) {
            hint = version + " · 未登录账户";
        } else {
            hint = version + " · " + account;
        }
        launchButton.setHint(hint);
        versionsButton.setToolTipText(version == null ? "尚未选择版本" : "当前：" + version);
    }

    // ---------------------------------------------------------------- 版本清单

    private void fetchVersionsAsync() {
        final File dir = gameDir;
        final DownloadSource wanted = DownloadSources.byId(config.getDownloadSource());
        setStatus("正在从「" + wanted.name + "」获取版本清单…", Theme.STATUS_BUSY);
        workers.submit(new Runnable() {
            @Override
            public void run() {
                final List<String> local = new ArrayList<String>(
                        MinecraftLauncher.scanLocalVersions(dir));
                final int localCount = local.size();
                DownloadSource used = wanted;
                List<VersionManifest.Entry> entries = null;
                String error = null;
                for (DownloadSource s : new DownloadSource[]{wanted, otherSource(wanted)}) {
                    if (s == null) {
                        continue;
                    }
                    try {
                        entries = VersionManifest.fetch(false, s);
                        used = s;
                        break;
                    } catch (Exception ex) {
                        error = s.name + "：" + brief(ex.getMessage());
                    }
                }
                final List<String> remote = new ArrayList<String>();
                if (entries != null) {
                    for (VersionManifest.Entry e : entries) {
                        if (!remote.contains(e.id) && !local.contains(e.id)) {
                            remote.add(e.id);
                        }
                    }
                }
                final DownloadSource usedSource = used;
                final boolean ok = entries != null;
                final String failReason = error;
                final int remoteCount = entries == null ? 0 : entries.size();
                SwingUtilities.invokeLater(new Runnable() {
                    @Override
                    public void run() {
                        allVersions.clear();
                        allVersions.addAll(local);
                        allVersions.addAll(remote);
                        versionCombo.removeAllItems();
                        if (allVersions.isEmpty()) {
                            versionCombo.addItem("正在读取版本…");
                        } else {
                            for (String id : allVersions) {
                                versionCombo.addItem(id);
                            }
                            String saved = config.getVersion();
                            if (saved != null && allVersions.contains(saved)) {
                                versionCombo.setSelectedItem(saved);
                            }
                        }
                        versionsButton.setHint(localCount + " 个本地版本已安装");
                        updateLaunchHint();
                        if (ok) {
                            setStatus("版本清单就绪：" + localCount + " 个本地 / "
                                    + remoteCount + " 个在线（" + usedSource.name + "）",
                                    localCount > 0 ? Theme.STATUS_OK : Theme.STATUS_BUSY);
                            if (usedSource != wanted) {
                                log("「" + wanted.name + "」不可用，已自动切换到「"
                                        + usedSource.name + "」");
                            }
                        } else {
                            setStatus("版本清单获取失败，仅显示本地版本", Theme.STATUS_ERROR);
                            log("版本清单获取失败：" + (failReason == null ? "未知原因" : failReason));
                        }
                    }
                });
            }
        });
    }

    private static DownloadSource otherSource(DownloadSource current) {
        for (DownloadSource s : DownloadSources.all()) {
            if (s != current) {
                return s;
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- 动作

    private void doLaunch() {
        final String version = selectedVersion();
        if (version == null) {
            setStatus("请先选择游戏版本", Theme.STATUS_ERROR);
            return;
        }
        if (current == null) {
            setStatus("请先添加账户", Theme.STATUS_ERROR);
            openAccounts();
            return;
        }
        final AuthResult auth = current.toAuthResult();
        final MinecraftLauncher.Config cfg = new MinecraftLauncher.Config();
        cfg.gameDir = gameDir;
        cfg.javaPath = config.getJavaPath();
        cfg.versionId = version;
        cfg.versionType = config.getVersionType();
        cfg.memoryMB = config.getMemoryMb();
        cfg.segments = config.getSegmentCount();
        cfg.auth = auth;
        cfg.source = DownloadSources.byId(config.getDownloadSource());
        config.setVersion(version);
        config.save();
        startBusy("准备启动 " + version + " …");
        workers.submit(new Runnable() {
            @Override
            public void run() {
                try {
                    MinecraftLauncher.launch(cfg, new MinecraftLauncher.Listener() {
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
                    setStatus("游戏已启动：" + version, Theme.STATUS_OK);
                } catch (final Exception ex) {
                    SwingUtilities.invokeLater(() -> {
                        setStatus("启动失败：" + brief(ex.getMessage()), Theme.STATUS_ERROR);
                        log("启动失败：" + ex.getMessage());
                        showError("启动失败", ex.getMessage());
                    });
                } finally {
                    endBusy();
                }
            }
        });
    }

    private static final HttpUtil.CancelCheck CANCEL_NEVER = new HttpUtil.CancelCheck() {
        @Override
        public boolean isCancelled() {
            return false;
        }
    };

    private void openVersions() {
        VersionsDialog dialog = new VersionsDialog(this, config, gameDir, accounts);
        dialog.setVisible(true);
        if (dialog.isChanged()) {
            if (dialog.getSelectedVersion() != null) {
                config.setVersion(dialog.getSelectedVersion());
                config.save();
            }
            fetchVersionsAsync();
        }
    }

    private void openAccounts() {
        AccountsDialog dialog = new AccountsDialog(this, accounts);
        dialog.setVisible(true);
        refreshAccounts();
    }

    private void openSettings() {
        SettingsDialog dialog = new SettingsDialog(this, config, gameDir);
        dialog.setVisible(true);
        if (dialog.isSaved()) {
            gameDir = dialog.getGameDir();
            fetchVersionsAsync();
            updateLaunchHint();
        }
    }

    private void openGameDir() {
        try {
            if (!gameDir.isDirectory() && !gameDir.mkdirs()) {
                showError("打开目录失败", "目录不存在且无法创建：" + gameDir.getAbsolutePath());
                return;
            }
            if (Desktop.isDesktopSupported()
                    && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                Desktop.getDesktop().open(gameDir);
                return;
            }
        } catch (Exception ignored) {
            // 继续尝试命令行。
        }
        for (String cmd : new String[]{"xdg-open", "open", "explorer"}) {
            try {
                new ProcessBuilder(cmd, gameDir.getAbsolutePath()).start();
                return;
            } catch (Exception ignored) {
                // 尝试下一个。
            }
        }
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
            launchButton.setEnabled(true);
            versionsButton.setEnabled(true);
        });
    }

    private void progress(long done, long total) {
        long now = System.currentTimeMillis();
        if (now - lastProgressUi < 70 && total > 0 && done < total) {
            return;
        }
        lastProgressUi = now;
        SwingUtilities.invokeLater(() -> progressLine.update(done, total));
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

    private void shutdown() {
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

    /** 供外部（如托盘、测试）触发一次版本刷新。 */
    public void refreshVersions() {
        fetchVersionsAsync();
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
