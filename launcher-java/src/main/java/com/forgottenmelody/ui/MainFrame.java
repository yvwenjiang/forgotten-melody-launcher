package com.forgottenmelody.ui;

import com.forgottenmelody.auth.Account;
import com.forgottenmelody.auth.AccountStore;
import com.forgottenmelody.auth.AuthResult;
import com.forgottenmelody.auth.MicrosoftAuth;
import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.download.DownloadTask;
import com.forgottenmelody.download.HttpUtil;
import com.forgottenmelody.mc.DownloadSource;
import com.forgottenmelody.mc.DownloadSources;
import com.forgottenmelody.mc.MinecraftLauncher;
import com.forgottenmelody.mc.ModLoaders;
import com.forgottenmelody.mc.VersionManifest;

import javax.imageio.ImageIO;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.ScrollPaneConstants;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;
import javax.swing.table.AbstractTableModel;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Desktop;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.LayoutManager;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.InputStream;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/**
 * 主窗口：忠实还原「忘却的旋律启动器」的界面与行为。
 *
 * <p>布局与功能对齐原版：菜单栏（启动游戏 / 更新游戏 / 下载中心 / 设置）、
 * 正版/离线账号管理、版本/内存选择、启动游戏；同时保留白皮书的分段下载中心。
 * 所有耗时操作（认证、版本清单、启动下载）在后台线程执行，UI 仅在 EDT 上更新。
 */
public final class MainFrame extends JFrame {

    private static final String TITLE = "忘却的旋律启动器";

    private final ConfigStore config = new ConfigStore();

    // ---- 登录 / 启动状态 ----
    private final AccountStore accounts = new AccountStore();
    private volatile Account current;
    private File gameDir;
    private volatile JDialog deviceDialog;

    // ---- 启动器卡片组件 ----
    private final JComboBox<Account> accountCombo = new JComboBox<Account>();
    private final JButton premiumButton = new JButton("正版登录");
    private final JButton offlineButton = new JButton("离线登录");
    private final JButton removeButton = new JButton("删除账号");
    private final JLabel loginStatus = new JLabel("未登录");

    private final JComboBox<String> versionTypeCombo =
            new JComboBox<String>(new String[]{"游戏版本", "Forge", "Forge+OptiFine"});
    private final JComboBox<String> versionCombo = new JComboBox<String>();
    /** 未经「游戏类型」过滤的全部版本（本地 + 在线）。 */
    private final List<String> allVersions = new ArrayList<String>();
    private final JComboBox<DownloadSource> mainSourceCombo =
            new JComboBox<DownloadSource>(DownloadSources.all());
    /** 配置回填时抑制 combo 的 action，避免启动阶段重复拉取版本清单。 */
    private boolean syncingSource;
    private final JSpinner memorySpinner = new JSpinner(new SpinnerNumberModel(1024, 256, 16384, 256));
    private final JButton launchButton = new JButton("启动游戏");
    private final JButton downloadVersionButton = new JButton("下载所选版本");
    private final JButton modLoaderButton = new JButton("安装模组加载器...");
    private final JLabel dirLabel = new JLabel(" ");

    // ---- 下载中心卡片组件 ----
    private final JTextField urlField = new JTextField(30);
    private final JTextField saveField = new JTextField(22);
    private final JSpinner segmentSpinner = new JSpinner(new SpinnerNumberModel(4, 1, 32, 1));
    private final JButton startButton = new JButton("开始下载");
    private final JButton cancelButton = new JButton("取消选中");
    private final DownloadTableModel model = new DownloadTableModel();
    private final JTable table = new JTable(model);

    // ---- 共享底部 ----
    private final ProgressPanel progressPanel = new ProgressPanel();
    private final JTextArea logArea = new JTextArea(6, 60);

    // ---- 卡片切换 ----
    private final CardLayout cardLayout = new CardLayout();
    private final JPanel cardPanel = new JPanel(cardLayout);

    // ---- 背景资源 ----
    private BufferedImage bgImage;
    private BufferedImage bannerImage;

    private volatile long lastProgressUi;

    private final ExecutorService workers = Executors.newCachedThreadPool(new ThreadFactory() {
        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "launcher-worker");
            t.setDaemon(true);
            return t;
        }
    });

    private final ExecutorService downloadStarter = Executors.newSingleThreadExecutor(new ThreadFactory() {
        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "download-starter");
            t.setDaemon(true);
            return t;
        }
    });

    public MainFrame() {
        super(TITLE);
        setDefaultCloseOperation(WindowConstants.EXIT_ON_CLOSE);
        loadImages();
        buildUi();
        loadConfig();
        fitWindowToContent();
        fetchVersionsAsync();
    }

    /**
     * 按内容实际需要定窗口大小，并限制在屏幕内。
     *
     * <p>之前固定 {@code setSize(860, 560)}，而卡片内容（横幅 + 账号/版本面板 + 底部
     * 进度与日志）需要约 950px 高，导致「正版登录 / 离线登录 / 下载源 / 启动游戏」
     * 都被裁到可视区之外——看起来就像“界面没有配置好、下载源不填充”。
     */
    private void fitWindowToContent() {
        pack();
        Dimension pref = getSize();
        Dimension screen = Toolkit.getDefaultToolkit().getScreenSize();
        int maxW = (int) (screen.width * 0.95);
        int maxH = (int) (screen.height * 0.92);
        int w = Math.min(Math.max(pref.width, 860), maxW);
        int h = Math.min(Math.max(pref.height, 620), maxH);
        setSize(w, h);
        setMinimumSize(new Dimension(680, 460));
        setLocationRelativeTo(null);
    }

    // ---- UI 构建 ----

    private void buildUi() {
        setJMenuBar(buildMenuBar());

        BackgroundPanel root = new BackgroundPanel(new BorderLayout(6, 6));
        setContentPane(root);

        cardPanel.setOpaque(false);
        cardPanel.add(buildLauncherCard(), "launcher");
        cardPanel.add(buildDownloaderCard(), "downloader");
        // 窗口小于内容时也能滚动查看，避免控件被裁掉、看起来像“没配置”。
        JScrollPane cardScroll = new JScrollPane(cardPanel,
                ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        cardScroll.setOpaque(false);
        cardScroll.setBorder(BorderFactory.createEmptyBorder());
        cardScroll.getViewport().setOpaque(false);
        cardScroll.getVerticalScrollBar().setUnitIncrement(24);
        root.add(cardScroll, BorderLayout.CENTER);
        root.add(buildBottomPanel(), BorderLayout.SOUTH);

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                for (int i = 0; i < model.getRowCount(); i++) {
                    DownloadTask t = model.getTask(i);
                    if (t.getState() == DownloadTask.State.RUNNING) {
                        t.cancel();
                    }
                }
                workers.shutdownNow();
                downloadStarter.shutdownNow();
            }
        });
    }

    private JMenuBar buildMenuBar() {
        JMenuBar bar = new JMenuBar();

        JMenu game = new JMenu("启动游戏");
        JMenuItem launcherItem = new JMenuItem("打开启动器");
        launcherItem.addActionListener(e -> cardLayout.show(cardPanel, "launcher"));
        game.add(launcherItem);
        bar.add(game);

        JMenu update = new JMenu("更新游戏");
        JMenuItem checkItem = new JMenuItem("检查启动器更新");
        checkItem.addActionListener(e -> checkLauncherUpdate());
        update.add(checkItem);
        bar.add(update);

        JMenu center = new JMenu("下载中心");
        JMenuItem centerItem = new JMenuItem("打开下载中心");
        centerItem.addActionListener(e -> cardLayout.show(cardPanel, "downloader"));
        center.add(centerItem);
        bar.add(center);

        JMenu settings = new JMenu("设置");
        JMenuItem optionItem = new JMenuItem("选项...");
        optionItem.addActionListener(e -> openSettings());
        settings.add(optionItem);
        bar.add(settings);

        return bar;
    }

    private JPanel buildLauncherCard() {
        JPanel card = new JPanel(new GridBagLayout());
        card.setOpaque(false);
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(6, 8, 6, 8);
        c.fill = GridBagConstraints.HORIZONTAL;
        c.anchor = GridBagConstraints.NORTH;

        if (bannerImage != null) {
            JLabel banner = new JLabel(new javax.swing.ImageIcon(scaleImage(bannerImage, 760, 200)));
            banner.setBorder(BorderFactory.createLineBorder(new Color(0, 0, 0, 80)));
            c.gridx = 0;
            c.gridy = 0;
            c.gridwidth = 2;
            c.weightx = 1;
            c.anchor = GridBagConstraints.CENTER;
            card.add(banner, c);
        }

        c.gridwidth = 1;
        c.gridx = 0;
        c.gridy = 1;
        c.weightx = 0.5;
        c.weighty = 0;
        c.anchor = GridBagConstraints.NORTHWEST;
        card.add(buildLoginBox(), c);

        c.gridx = 1;
        c.gridy = 1;
        c.weightx = 0.5;
        card.add(buildVersionBox(), c);

        c.gridx = 0;
        c.gridy = 2;
        c.gridwidth = 2;
        c.weightx = 1;
        c.weighty = 1;
        c.anchor = GridBagConstraints.NORTH;
        JLabel tip = new JLabel("提示：请先在左侧登录正版账号或添加离线账号，再选择版本启动游戏。");
        tip.setForeground(Color.WHITE);
        card.add(tip, c);
        return card;
    }

    private JPanel buildLoginBox() {
        JPanel box = new JPanel(new GridBagLayout());
        box.setOpaque(true);
        box.setBackground(new Color(0xF5F5F5));
        box.setBorder(BorderFactory.createTitledBorder(
                BorderFactory.createEtchedBorder(), "账号管理"));

        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(4, 6, 4, 6);
        c.fill = GridBagConstraints.HORIZONTAL;
        c.anchor = GridBagConstraints.WEST;

        c.gridx = 0;
        c.gridy = 0;
        c.gridwidth = 2;
        JLabel note = new JLabel("<html>Mojang 账号已迁移至微软账号；<br>正版请用微软登录，离线可直接添加玩家名。</html>");
        note.setForeground(new Color(0x555555));
        box.add(note, c);

        c.gridx = 0;
        c.gridy = 1;
        c.weightx = 0;
        box.add(new JLabel("当前账号:"), c);
        c.gridx = 1;
        c.weightx = 1;
        box.add(accountCombo, c);
        accountCombo.addActionListener(e -> onAccountSelected());

        c.gridx = 0;
        c.gridy = 2;
        c.gridwidth = 2;
        c.weightx = 1;
        c.anchor = GridBagConstraints.EAST;
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        buttons.setOpaque(false);
        buttons.add(premiumButton);
        buttons.add(offlineButton);
        buttons.add(removeButton);
        box.add(buttons, c);
        premiumButton.addActionListener(e -> doPremiumLogin());
        offlineButton.addActionListener(e -> doOfflineLogin());
        removeButton.addActionListener(e -> doRemoveAccount());

        c.gridx = 0;
        c.gridy = 3;
        c.gridwidth = 2;
        c.weightx = 1;
        c.anchor = GridBagConstraints.WEST;
        loginStatus.setForeground(new Color(0x005500));
        box.add(loginStatus, c);
        return box;
    }

    private JPanel buildVersionBox() {
        JPanel box = new JPanel(new GridBagLayout());
        box.setOpaque(true);
        box.setBackground(new Color(0xF5F5F5));
        box.setBorder(BorderFactory.createTitledBorder(
                BorderFactory.createEtchedBorder(), "版本选择"));

        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(4, 6, 4, 6);
        c.fill = GridBagConstraints.HORIZONTAL;
        c.anchor = GridBagConstraints.WEST;

        c.gridx = 0;
        c.gridy = 0;
        c.weightx = 0;
        box.add(new JLabel("游戏类型:"), c);
        c.gridx = 1;
        c.weightx = 1;
        box.add(versionTypeCombo, c);
        versionTypeCombo.addActionListener(e -> applyVersionFilter());

        c.gridx = 0;
        c.gridy = 1;
        c.weightx = 0;
        box.add(new JLabel("版　　本:"), c);
        c.gridx = 1;
        c.weightx = 1;
        versionCombo.setEditable(true);
        box.add(versionCombo, c);

        c.gridx = 0;
        c.gridy = 2;
        c.weightx = 0;
        box.add(new JLabel("分配内存:"), c);
        c.gridx = 1;
        c.weightx = 1;
        JPanel memPanel = new JPanel(new BorderLayout(4, 0));
        memPanel.setOpaque(false);
        memPanel.add(memorySpinner, BorderLayout.CENTER);
        memPanel.add(new JLabel("MB"), BorderLayout.EAST);
        box.add(memPanel, c);

        c.gridx = 0;
        c.gridy = 3;
        c.weightx = 0;
        box.add(new JLabel("下载源:"), c);
        c.gridx = 1;
        c.weightx = 1;
        box.add(mainSourceCombo, c);
        mainSourceCombo.addActionListener(e -> onMainSourceChanged());

        c.gridx = 0;
        c.gridy = 4;
        c.weightx = 0;
        box.add(new JLabel("游戏目录:"), c);
        c.gridx = 1;
        c.weightx = 1;
        JButton dirButton = new JButton("选择...");
        dirButton.addActionListener(e -> browseGameDir());
        box.add(dirButton, c);

        c.gridx = 0;
        c.gridy = 5;
        c.gridwidth = 2;
        c.weightx = 1;
        dirLabel.setForeground(new Color(0x333333));
        box.add(dirLabel, c);

        c.gridx = 0;
        c.gridy = 6;
        c.gridwidth = 2;
        c.weightx = 1;
        JPanel tools = new JPanel(new FlowLayout(FlowLayout.CENTER, 6, 0));
        tools.setOpaque(false);
        tools.add(downloadVersionButton);
        tools.add(modLoaderButton);
        box.add(tools, c);
        downloadVersionButton.addActionListener(e -> doDownloadVersion());
        modLoaderButton.addActionListener(e -> doInstallModLoader());

        c.gridx = 0;
        c.gridy = 7;
        c.gridwidth = 2;
        c.weightx = 1;
        c.anchor = GridBagConstraints.EAST;
        box.add(launchButton, c);
        launchButton.addActionListener(e -> doLaunch());
        return box;
    }

    /** 主界面切换下载源：立即持久化并重新拉取版本清单。 */
    private void onMainSourceChanged() {
        if (syncingSource) {
            return;
        }
        DownloadSource sel = (DownloadSource) mainSourceCombo.getSelectedItem();
        if (sel == null) {
            return;
        }
        config.setDownloadSource(sel.id);
        config.save();
        setStatus("下载源已切换为「" + sel.name + "」，正在刷新版本列表...");
        fetchVersionsAsync();
    }

    private JPanel buildDownloaderCard() {
        JPanel card = new JPanel(new BorderLayout(4, 4));
        card.setOpaque(false);

        JPanel form = new JPanel(new GridBagLayout());
        form.setOpaque(false);
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(4, 6, 4, 6);
        c.fill = GridBagConstraints.HORIZONTAL;
        c.anchor = GridBagConstraints.WEST;

        c.gridx = 0;
        c.gridy = 0;
        c.weightx = 0;
        form.add(new JLabel("下载地址:"), c);
        c.gridx = 1;
        c.weightx = 1;
        form.add(urlField, c);

        c.gridx = 0;
        c.gridy = 1;
        c.weightx = 0;
        form.add(new JLabel("保存目录:"), c);
        c.gridx = 1;
        c.weightx = 1;
        form.add(saveField, c);
        c.gridx = 2;
        c.weightx = 0;
        JButton browseButton = new JButton("浏览...");
        browseButton.addActionListener(e -> browseSaveDir());
        form.add(browseButton, c);

        c.gridx = 0;
        c.gridy = 2;
        c.weightx = 0;
        form.add(new JLabel("分段数:"), c);
        c.gridx = 1;
        c.weightx = 1;
        form.add(segmentSpinner, c);
        c.gridx = 2;
        c.weightx = 0;
        JPanel dlButtons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        dlButtons.setOpaque(false);
        dlButtons.add(startButton);
        dlButtons.add(cancelButton);
        form.add(dlButtons, c);

        card.add(form, BorderLayout.NORTH);

        JScrollPane scroll = new JScrollPane(table);
        scroll.setOpaque(false);
        table.setFillsViewportHeight(true);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.getColumnModel().getColumn(0).setPreferredWidth(220);
        table.getColumnModel().getColumn(1).setPreferredWidth(180);
        table.getColumnModel().getColumn(2).setPreferredWidth(100);
        card.add(scroll, BorderLayout.CENTER);

        table.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                int row = table.getSelectedRow();
                if (row >= 0) {
                    DownloadTask t = model.getTask(row);
                    progressPanel.setProgress(t.getDownloaded(), t.getTotal());
                }
            }
        });

        startButton.addActionListener(e -> startDownload());
        cancelButton.addActionListener(e -> cancelSelected());
        return card;
    }

    private JPanel buildBottomPanel() {
        JPanel bottom = new JPanel(new BorderLayout(4, 4));
        bottom.setOpaque(false);
        bottom.setBorder(BorderFactory.createEmptyBorder(4, 6, 6, 6));

        bottom.add(progressPanel, BorderLayout.NORTH);

        logArea.setEditable(false);
        logArea.setLineWrap(false);
        logArea.setFont(new java.awt.Font("Monospaced", java.awt.Font.PLAIN, 12));
        logArea.setBackground(new Color(0x1E1E1E));
        logArea.setForeground(new Color(0xDDDDDD));
        JScrollPane logScroll = new JScrollPane(logArea);
        logScroll.setPreferredSize(new Dimension(100, 92));
        bottom.add(logScroll, BorderLayout.CENTER);
        return bottom;
    }

    // ---- 背景绘制 ----

    private final class BackgroundPanel extends JPanel {
        BackgroundPanel(LayoutManager lm) {
            super(lm);
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            int w = getWidth();
            int h = getHeight();
            if (bgImage != null) {
                g.drawImage(bgImage, 0, 0, w, h, this);
            } else {
                g.setColor(new Color(0x2B2B2B));
                g.fillRect(0, 0, w, h);
            }
            g.setColor(new Color(0, 0, 0, 90));
            g.fillRect(0, 0, w, h);
        }
    }

    private void loadImages() {
        bgImage = loadImage("/bgskin.jpg");
        bannerImage = loadImage("/banner.jpg");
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

    /** 按最大宽高等比缩小（只缩不放），避免横幅沍掉整个版面。 */
    private static BufferedImage scaleImage(BufferedImage src, int maxWidth, int maxHeight) {
        int w = src.getWidth();
        int h = src.getHeight();
        if (w <= maxWidth && h <= maxHeight) {
            return src;
        }
        double scale = Math.min((double) maxWidth / w, (double) maxHeight / h);
        int nw = Math.max(1, (int) Math.round(w * scale));
        int nh = Math.max(1, (int) Math.round(h * scale));
        BufferedImage out = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.drawImage(src, 0, 0, nw, nh, null);
        g.dispose();
        return out;
    }

    // ---- 配置加载 ----

    private void loadConfig() {
        String dir = config.getGameDir();
        gameDir = dir == null || dir.isEmpty() ? MinecraftLauncher.defaultGameDir() : new File(dir);
        dirLabel.setText(gameDir.getAbsolutePath());

        refreshAccountCombo();
        syncingSource = true;
        try {
            mainSourceCombo.setSelectedItem(DownloadSources.byId(config.getDownloadSource()));
        } finally {
            syncingSource = false;
        }
        versionTypeCombo.setSelectedItem(config.getVersionType());
        memorySpinner.setValue(config.getMemoryMb());
        segmentSpinner.setValue(config.getSegmentCount());
        saveField.setText(config.getGameDir());
    }

    // ---- 版本清单 ----

    /** 按「游戏类型」过滤版本下拉框（游戏版本 / Forge / Forge+OptiFine）。 */
    private void applyVersionFilter() {
        applyVersionFilter(null);
    }

    private void applyVersionFilter(String prefer) {
        Object current = prefer != null ? prefer : versionCombo.getSelectedItem();
        String type = String.valueOf(versionTypeCombo.getSelectedItem());
        List<String> filtered = new ArrayList<String>();
        for (String id : allVersions) {
            if (matchesVersionType(id, type)) {
                filtered.add(id);
            }
        }
        // 过滤后为空时不做限制，避免“选了 Forge 就一个版本都看不到”，
        // 并在状态栏提示可以用「安装模组加载器...」。
        boolean noMatch = filtered.isEmpty() && !allVersions.isEmpty();
        if (noMatch) {
            filtered.addAll(allVersions);
        }
        versionCombo.removeAllItems();
        for (String id : filtered) {
            versionCombo.addItem(id);
        }
        if (current != null) {
            versionCombo.setSelectedItem(current);
        }
        if (prefer != null && versionCombo.getSelectedItem() == null && versionCombo.getItemCount() > 0) {
            versionCombo.setSelectedIndex(0);
        }
        if (noMatch) {
            setStatus("还没有安装「" + type + "」版本，可点击「安装模组加载器...」进行安装");
        }
    }

    /** 版本 ID 是否属于所选游戏类型。 */
    private static boolean matchesVersionType(String id, String type) {
        if (id == null || type == null) {
            return true;
        }
        String lower = id.toLowerCase(Locale.ROOT);
        boolean modded = lower.contains("forge") || lower.contains("fabric")
                || lower.contains("quilt") || lower.contains("optifine");
        if (type.startsWith("Forge+OptiFine")) {
            return lower.contains("forge") && lower.contains("optifine");
        }
        if (type.startsWith("Forge")) {
            return lower.contains("forge");
        }
        return !modded;
    }

    private void fetchVersionsAsync() {
        versionCombo.removeAllItems();
        versionCombo.addItem("加载中...");
        final File dir = gameDir;
        final DownloadSource wanted = DownloadSources.byId(config.getDownloadSource());
        setStatus("正在从「" + wanted.name + "」获取版本清单...");
        workers.submit(new Runnable() {
            @Override
            public void run() {
                final List<String> list = new ArrayList<String>();
                list.addAll(MinecraftLauncher.scanLocalVersions(dir));
                final int localCount = list.size();

                // 先在选定源上拉取；失败则自动回退到另一个源，避免“版本列表一直是空的”。
                DownloadSource used = wanted;
                String error = null;
                List<VersionManifest.Entry> entries = null;
                for (DownloadSource s : new DownloadSource[]{wanted, otherSource(wanted)}) {
                    if (s == null) {
                        continue;
                    }
                    try {
                        entries = VersionManifest.fetch(false, s);
                        used = s;
                        break;
                    } catch (Exception ex) {
                        error = s.name + "：" + briefMessage(ex.getMessage());
                    }
                }
                if (entries != null) {
                    for (VersionManifest.Entry e : entries) {
                        if (!list.contains(e.id)) {
                            list.add(e.id);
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
                        allVersions.addAll(list);
                        String saved = config.getVersion();
                        applyVersionFilter(saved);
                        if (ok) {
                            setStatus("版本清单已加载：" + remoteCount + " 个在线版本，"
                                    + localCount + " 个本地版本（源：" + usedSource.name + "）");
                            if (usedSource != wanted) {
                                appendLog("「" + wanted.name + "」不可用，已自动切换到「"
                                        + usedSource.name + "」");
                            }
                        } else {
                            setStatus("版本清单获取失败，仅显示本地版本");
                            appendLog("版本清单获取失败：" + (failReason == null ? "未知原因" : failReason));
                        }
                    }
                });
            }
        });
    }

    /** 取另一个内置源（用于失败回退）；只有一个源时返回 null。 */
    private static DownloadSource otherSource(DownloadSource current) {
        for (DownloadSource s : DownloadSources.all()) {
            if (s != current) {
                return s;
            }
        }
        return null;
    }

    private static String briefMessage(String msg) {
        if (msg == null) {
            return "";
        }
        String s = msg.replace('\n', ' ').replace('\r', ' ').trim();
        return s.length() > 160 ? s.substring(0, 160) + "..." : s;
    }

    // ---- 账号管理 ----

    private void doPremiumLogin() {
        premiumButton.setEnabled(false);
        loginStatus.setText("正在获取验证码...");
        final java.util.concurrent.atomic.AtomicBoolean cancelled =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        workers.submit(new Runnable() {
            @Override
            public void run() {
                try {
                    final AuthResult result = MicrosoftAuth.authenticate(
                            new MicrosoftAuth.DeviceCodeListener() {
                                @Override
                                public void onDeviceCode(String userCode, String verificationUri,
                                                         String message) {
                                    showDeviceCodeDialog(userCode, verificationUri, message, cancelled);
                                    final String code = userCode;
                                    SwingUtilities.invokeLater(new Runnable() {
                                        @Override
                                        public void run() {
                                            loginStatus.setText("请在浏览器输入验证码 " + code + " 完成授权");
                                        }
                                    });
                                }
                            },
                            null,
                            new MicrosoftAuth.CancelCheck() {
                                @Override
                                public boolean cancelled() {
                                    return cancelled.get();
                                }
                            });
                    closeDeviceDialog();
                    accounts.add(Account.microsoft(result));
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            refreshAccountCombo();
                            loginStatus.setText("登录成功：" + result.playerName);
                            premiumButton.setEnabled(true);
                        }
                    });
                } catch (final Exception ex) {
                    closeDeviceDialog();
                    final boolean wasCancelled = cancelled.get();
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            loginStatus.setText(wasCancelled ? "已取消登录" : "登录失败");
                            premiumButton.setEnabled(true);
                            if (!wasCancelled) {
                                showError("登录失败", ex.getMessage());
                            }
                        }
                    });
                }
            }
        });
    }

    private void doOfflineLogin() {
        String name = (String) JOptionPane.showInputDialog(this,
                "请输入离线玩家名：", "离线登录", JOptionPane.PLAIN_MESSAGE, null, null, "");
        if (name == null) {
            return; // 用户取消
        }
        String trimmed = name.trim();
        if (trimmed.isEmpty()) {
            JOptionPane.showMessageDialog(this, "玩家名不能为空", "提示", JOptionPane.WARNING_MESSAGE);
            return;
        }
        accounts.add(Account.offline(trimmed));
        refreshAccountCombo();
        loginStatus.setText("已登录离线账号：" + trimmed);
    }

    private void doRemoveAccount() {
        Account account = (Account) accountCombo.getSelectedItem();
        if (account == null) {
            JOptionPane.showMessageDialog(this, "请先选择要删除的账号", "提示", JOptionPane.WARNING_MESSAGE);
            return;
        }
        int r = JOptionPane.showConfirmDialog(this,
                "确定删除账号 " + account.label() + " 吗？", "删除账号",
                JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE);
        if (r != JOptionPane.YES_OPTION) {
            return;
        }
        accounts.remove(account);
        refreshAccountCombo();
        loginStatus.setText("已删除：" + account.label());
    }

    private void refreshAccountCombo() {
        accountCombo.removeAllItems();
        for (Account a : accounts.all()) {
            accountCombo.addItem(a);
        }
        Account sel = accounts.selected();
        if (sel != null) {
            accountCombo.setSelectedItem(sel);
        }
        updateAccountSelection();
    }

    private void onAccountSelected() {
        updateAccountSelection();
    }

    private void updateAccountSelection() {
        Account account = (Account) accountCombo.getSelectedItem();
        current = account;
        if (account != null) {
            accounts.select(account);
            loginStatus.setText("当前账号：" + account.label());
        } else {
            loginStatus.setText("未登录");
        }
        removeButton.setEnabled(account != null);
    }

    private void showDeviceCodeDialog(final String userCode, final String verificationUri,
                                      final String message,
                                      final java.util.concurrent.atomic.AtomicBoolean cancelled) {
        try {
            SwingUtilities.invokeAndWait(new Runnable() {
                @Override
                public void run() {
                    final JDialog d = new JDialog(MainFrame.this, "微软账号登录", false);
                    d.setLayout(new GridBagLayout());
                    GridBagConstraints c = new GridBagConstraints();
                    c.insets = new Insets(8, 12, 8, 12);
                    c.fill = GridBagConstraints.HORIZONTAL;
                    c.anchor = GridBagConstraints.WEST;

                    c.gridx = 0;
                    c.gridy = 0;
                    c.gridwidth = 2;
                    d.add(new JLabel("请使用浏览器打开以下地址并输入验证码："), c);

                    JLabel uri = new JLabel(verificationUri);
                    uri.setForeground(new Color(0x0033CC));
                    uri.setFont(uri.getFont().deriveFont(java.awt.Font.BOLD, 14f));
                    c.gridy = 1;
                    d.add(uri, c);

                    JLabel code = new JLabel(userCode);
                    code.setFont(code.getFont().deriveFont(java.awt.Font.BOLD, 22f));
                    code.setForeground(new Color(0xCC0000));
                    c.gridy = 2;
                    d.add(code, c);

                    if (message != null && !message.isEmpty()) {
                        JTextArea msg = new JTextArea(message);
                        msg.setEditable(false);
                        msg.setLineWrap(true);
                        msg.setWrapStyleWord(true);
                        msg.setOpaque(false);
                        msg.setRows(2);
                        c.gridy = 3;
                        d.add(msg, c);
                    }

                    c.gridy = 4;
                    c.gridwidth = 2;
                    c.anchor = GridBagConstraints.CENTER;
                    JPanel buttons = new JPanel(new FlowLayout(FlowLayout.CENTER, 8, 0));
                    JButton copy = new JButton("复制验证码");
                    copy.addActionListener(e -> {
                        try {
                            java.awt.datatransfer.StringSelection sel =
                                    new java.awt.datatransfer.StringSelection(userCode);
                            java.awt.Toolkit.getDefaultToolkit().getSystemClipboard()
                                    .setContents(sel, null);
                            copy.setText("已复制");
                        } catch (Exception ignored) {
                            // 剪贴板不可用时忽略。
                        }
                    });
                    buttons.add(copy);
                    JButton openBrowser = new JButton("打开授权页");
                    openBrowser.addActionListener(e -> openInBrowser(verificationUri));
                    buttons.add(openBrowser);
                    JButton cancel = new JButton("取消登录");
                    cancel.addActionListener(e -> {
                        cancelled.set(true);
                        d.dispose();
                    });
                    buttons.add(cancel);
                    d.add(buttons, c);

                    d.addWindowListener(new WindowAdapter() {
                        @Override
                        public void windowClosing(WindowEvent e) {
                            cancelled.set(true);
                            d.dispose();
                        }
                    });

                    c.gridy = 5;
                    c.anchor = GridBagConstraints.CENTER;
                    JLabel wait = new JLabel("等待授权完成，请勿关闭浏览器页面...");
                    wait.setForeground(new Color(0x555555));
                    d.add(wait, c);

                    d.pack();
                    d.setLocationRelativeTo(MainFrame.this);
                    deviceDialog = d;
                    d.setVisible(true);
                    d.toFront();
                    d.requestFocus();
                }
            });
        } catch (Exception e) {
            // EDT 被中断时忽略。
        }
    }

    /** 用默认浏览器打开授权页（Desktop 不可用时回退 xdg-open / open）。 */
    private static void openInBrowser(final String uri) {
        if (uri == null || uri.isEmpty()) {
            return;
        }
        try {
            if (Desktop.isDesktopSupported()
                    && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(new URI(uri));
                return;
            }
        } catch (Exception ignored) {
            // 继续尝试命令行。
        }
        for (String cmd : new String[]{"xdg-open", "open"}) {
            try {
                new ProcessBuilder(cmd, uri).start();
                return;
            } catch (Exception ignored) {
                // 尝试下一个。
            }
        }
    }

    private void closeDeviceDialog() {
        SwingUtilities.invokeLater(new Runnable() {
            @Override
            public void run() {
                JDialog d = deviceDialog;
                if (d != null) {
                    d.dispose();
                    deviceDialog = null;
                }
            }
        });
    }

    // ---- 启动游戏 ----

    private void doLaunch() {
        String version = (String) versionCombo.getSelectedItem();
        if (version == null || version.trim().isEmpty() || "加载中...".equals(version)) {
            JOptionPane.showMessageDialog(this, "请选择游戏版本", "提示", JOptionPane.WARNING_MESSAGE);
            return;
        }
        if (current == null) {
            int r = JOptionPane.showConfirmDialog(this,
                    "尚未选择账号。是否现在添加一个离线账号？", "提示",
                    JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE);
            if (r != JOptionPane.YES_OPTION) {
                return;
            }
            doOfflineLogin();
            return;
        }
        final AuthResult authResult = current.toAuthResult();

        final MinecraftLauncher.Config cfg = new MinecraftLauncher.Config();
        cfg.gameDir = gameDir;
        cfg.javaPath = config.getJavaPath();
        cfg.versionId = version.trim();
        cfg.versionType = String.valueOf(versionTypeCombo.getSelectedItem());
        cfg.memoryMB = ((Number) memorySpinner.getValue()).intValue();
        cfg.segments = config.getSegmentCount();
        cfg.auth = authResult;
        cfg.source = DownloadSources.byId(config.getDownloadSource());

        config.setVersion(cfg.versionId);
        config.setVersionType(cfg.versionType);
        config.setMemoryMb(cfg.memoryMB);
        config.save();

        launchButton.setEnabled(false);
        logArea.setText("");
        setStatus("准备启动 " + cfg.versionId + " ...");
        workers.submit(new Runnable() {
            @Override
            public void run() {
                try {
                    MinecraftLauncher.launch(cfg, new MinecraftLauncher.Listener() {
                        @Override
                        public void onLog(final String line) {
                            appendLog(line);
                        }

                        @Override
                        public void onStatus(final String status) {
                            setStatus(status);
                        }

                        @Override
                        public void onProgress(long downloaded, long total) {
                            updateProgress(downloaded, total);
                        }
                    }, new HttpUtil.CancelCheck() {
                        @Override
                        public boolean isCancelled() {
                            return false;
                        }
                    });
                } catch (final Exception ex) {
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            appendLog("启动失败：" + ex.getMessage());
                            showError("启动失败", ex.getMessage());
                        }
                    });
                } finally {
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            launchButton.setEnabled(true);
                        }
                    });
                }
            }
        });
    }

    // ---- 下载版本 / 安装模组加载器 ----

    /** 把界面上的选择组装成启动配置（下载与启动共用）。 */
    private MinecraftLauncher.Config buildConfig(String versionId) {
        MinecraftLauncher.Config cfg = new MinecraftLauncher.Config();
        cfg.gameDir = gameDir;
        cfg.javaPath = config.getJavaPath();
        cfg.versionId = versionId;
        cfg.versionType = String.valueOf(versionTypeCombo.getSelectedItem());
        cfg.memoryMB = ((Number) memorySpinner.getValue()).intValue();
        cfg.segments = config.getSegmentCount();
        cfg.auth = current == null ? null : current.toAuthResult();
        cfg.source = DownloadSources.byId(config.getDownloadSource());
        return cfg;
    }

    /** 「下载所选版本」：只下载客户端/运行库/资源，不启动游戏。 */
    private void doDownloadVersion() {
        final String version = selectedVersion();
        if (version == null) {
            return;
        }
        final MinecraftLauncher.Config cfg = buildConfig(version);
        config.setVersion(version);
        config.save();

        downloadVersionButton.setEnabled(false);
        launchButton.setEnabled(false);
        logArea.setText("");
        setStatus("开始下载 " + version + " ...");
        workers.submit(new Runnable() {
            @Override
            public void run() {
                try {
                    MinecraftLauncher.prepare(cfg, launcherListener(), new HttpUtil.CancelCheck() {
                        @Override
                        public boolean isCancelled() {
                            return false;
                        }
                    });
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            setStatus("版本 " + version + " 下载完成，可以点击「启动游戏」");
                            appendLog("版本 " + version + " 下载完成。");
                        }
                    });
                } catch (final Exception ex) {
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            appendLog("下载失败：" + ex.getMessage());
                            showError("下载失败", ex.getMessage());
                        }
                    });
                } finally {
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            downloadVersionButton.setEnabled(true);
                            launchButton.setEnabled(true);
                        }
                    });
                }
            }
        });
    }

    /** 「安装模组加载器」：Fabric / Quilt / Forge / NeoForge。 */
    private void doInstallModLoader() {
        final JComboBox<ModLoaders.Type> typeCombo = new JComboBox<ModLoaders.Type>(ModLoaders.Type.values());
        typeCombo.setSelectedItem(ModLoaders.Type.FABRIC);

        final JComboBox<String> mcCombo = new JComboBox<String>();
        mcCombo.setEditable(true);
        for (int i = 0; i < versionCombo.getItemCount(); i++) {
            String v = versionCombo.getItemAt(i);
            if (v != null && !v.isEmpty() && !"加载中...".equals(v)) {
                mcCombo.addItem(v);
            }
        }
        String sel = selectedVersion();
        if (sel != null) {
            mcCombo.setSelectedItem(sel);
        }

        final JComboBox<String> loaderCombo = new JComboBox<String>();
        loaderCombo.setEditable(true);
        loaderCombo.addItem("（自动选择最新）");
        loaderCombo.setSelectedIndex(0);

        JPanel panel = new JPanel(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(5, 6, 5, 6);
        c.fill = GridBagConstraints.HORIZONTAL;
        c.anchor = GridBagConstraints.WEST;

        c.gridx = 0;
        c.gridy = 0;
        c.weightx = 0;
        panel.add(new JLabel("加载器:"), c);
        c.gridx = 1;
        c.weightx = 1;
        panel.add(typeCombo, c);

        c.gridx = 0;
        c.gridy = 1;
        c.weightx = 0;
        panel.add(new JLabel("游戏版本:"), c);
        c.gridx = 1;
        c.weightx = 1;
        panel.add(mcCombo, c);

        c.gridx = 0;
        c.gridy = 2;
        c.weightx = 0;
        panel.add(new JLabel("加载器版本:"), c);
        c.gridx = 1;
        c.weightx = 1;
        panel.add(loaderCombo, c);

        c.gridx = 1;
        c.gridy = 3;
        JButton query = new JButton("查询可用版本");
        panel.add(query, c);

        c.gridx = 1;
        c.gridy = 4;
        JLabel hint = new JLabel("<html>Fabric/Quilt 直接写入官方 profile；<br>Forge/NeoForge 会下载并运行官方安装器。</html>");
        hint.setForeground(new Color(0x555555));
        panel.add(hint, c);

        query.addActionListener(e -> {
            final ModLoaders.Type type = (ModLoaders.Type) typeCombo.getSelectedItem();
            final String mc = String.valueOf(mcCombo.getSelectedItem()).trim();
            if (mc.isEmpty()) {
                JOptionPane.showMessageDialog(this, "请先填写游戏版本", "提示", JOptionPane.WARNING_MESSAGE);
                return;
            }
            query.setEnabled(false);
            query.setText("查询中...");
            workers.submit(new Runnable() {
                @Override
                public void run() {
                    try {
                        final List<String> versions = ModLoaders.loaderVersions(type, mc,
                                DownloadSources.byId(config.getDownloadSource()));
                        SwingUtilities.invokeLater(new Runnable() {
                            @Override
                            public void run() {
                                loaderCombo.removeAllItems();
                                loaderCombo.addItem("（自动选择最新）");
                                for (String v : versions) {
                                    loaderCombo.addItem(v);
                                }
                                query.setText("查询可用版本");
                                query.setEnabled(true);
                                if (versions.isEmpty()) {
                                    JOptionPane.showMessageDialog(MainFrame.this,
                                            type.displayName + " 没有找到适配 " + mc + " 的版本。",
                                            "提示", JOptionPane.INFORMATION_MESSAGE);
                                }
                            }
                        });
                    } catch (final Exception ex) {
                        SwingUtilities.invokeLater(new Runnable() {
                            @Override
                            public void run() {
                                query.setText("查询可用版本");
                                query.setEnabled(true);
                                showError("查询失败", ex.getMessage());
                            }
                        });
                    }
                }
            });
        });

        int r = JOptionPane.showConfirmDialog(this, panel, "安装模组加载器",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (r != JOptionPane.OK_OPTION) {
            return;
        }

        final ModLoaders.Type type = (ModLoaders.Type) typeCombo.getSelectedItem();
        final String mc = String.valueOf(mcCombo.getSelectedItem()).trim();
        if (mc.isEmpty()) {
            JOptionPane.showMessageDialog(this, "请填写游戏版本", "提示", JOptionPane.WARNING_MESSAGE);
            return;
        }
        String loader = String.valueOf(loaderCombo.getSelectedItem()).trim();
        if (loader.startsWith("（")) {
            loader = "";
        }
        final String loaderVersion = loader;
        final String mcVersion = mc;

        modLoaderButton.setEnabled(false);
        logArea.setText("");
        setStatus("正在安装 " + type.displayName + " ...");
        workers.submit(new Runnable() {
            @Override
            public void run() {
                try {
                    final ModLoaders.Result result = ModLoaders.install(type, mcVersion, loaderVersion,
                            gameDir, config.getJavaPath(), config.getSegmentCount(),
                            new ModLoaders.Listener() {
                                @Override
                                public void onLog(String line) {
                                    appendLog(line);
                                }

                                @Override
                                public void onStatus(String status) {
                                    setStatus(status);
                                }

                                @Override
                                public void onProgress(long downloaded, long total) {
                                    updateProgress(downloaded, total);
                                }
                            }, new HttpUtil.CancelCheck() {
                                @Override
                                public boolean isCancelled() {
                                    return false;
                                }
                            }, DownloadSources.byId(config.getDownloadSource()));
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            setStatus("已安装 " + type.displayName + " " + result.loaderVersion
                                    + "，版本：" + result.versionId);
                            appendLog("安装完成：" + result.versionId);
                            fetchVersionsAsync();
                            versionCombo.setSelectedItem(result.versionId);
                        }
                    });
                } catch (final Exception ex) {
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            appendLog("安装失败：" + ex.getMessage());
                            showError("安装失败", ex.getMessage());
                        }
                    });
                } finally {
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            modLoaderButton.setEnabled(true);
                        }
                    });
                }
            }
        });
    }

    /** 取版本下拉框的当前值；无效时提示并返回 null。 */
    private String selectedVersion() {
        String version = versionCombo.getSelectedItem() == null
                ? null : String.valueOf(versionCombo.getSelectedItem()).trim();
        if (version == null || version.isEmpty() || "加载中...".equals(version)) {
            JOptionPane.showMessageDialog(this, "请选择游戏版本", "提示", JOptionPane.WARNING_MESSAGE);
            return null;
        }
        return version;
    }

    private MinecraftLauncher.Listener launcherListener() {
        return new MinecraftLauncher.Listener() {
            @Override
            public void onLog(String line) {
                appendLog(line);
            }

            @Override
            public void onStatus(String status) {
                setStatus(status);
            }

            @Override
            public void onProgress(long downloaded, long total) {
                updateProgress(downloaded, total);
            }
        };
    }

    // ---- 下载中心 ----

    private void startDownload() {
        final String url = urlField.getText().trim();
        if (url.isEmpty()) {
            JOptionPane.showMessageDialog(this, "请输入下载地址", "提示", JOptionPane.WARNING_MESSAGE);
            return;
        }
        final String dir = saveField.getText().trim();
        final File dirFile = new File(dir.isEmpty() ? System.getProperty("user.home") : dir);
        if (!dirFile.isDirectory()) {
            JOptionPane.showMessageDialog(this, "保存目录不存在：" + dirFile.getAbsolutePath(),
                    "提示", JOptionPane.WARNING_MESSAGE);
            return;
        }
        final int segments = ((Number) segmentSpinner.getValue()).intValue();
        final File target = uniqueFile(new File(dirFile, extractFileName(url)));

        final DownloadTask task = new DownloadTask(url, target.getAbsolutePath(), segments);
        final int row = model.addTask(task);
        task.setListener(new DownloadTask.Listener() {
            @Override
            public void onProgress(long downloaded, long total) {
                model.notifyRow(row);
                if (table.getSelectedRow() == row) {
                    progressPanel.setProgress(downloaded, total);
                }
            }

            @Override
            public void onComplete() {
                model.notifyRow(row);
                progressPanel.setStatus("完成：" + target.getName());
            }

            @Override
            public void onError(String message) {
                model.notifyRow(row);
                progressPanel.setStatus("失败：" + message);
            }
        });

        downloadStarter.submit(new Runnable() {
            @Override
            public void run() {
                try {
                    if (!task.start()) {
                        SwingUtilities.invokeLater(new Runnable() {
                            @Override
                            public void run() {
                                model.notifyRow(row);
                                progressPanel.setStatus("启动失败");
                            }
                        });
                    }
                } catch (Throwable t) {
                    final String msg = describe(t);
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            model.notifyRow(row);
                            progressPanel.setStatus("启动失败：" + msg);
                        }
                    });
                }
            }
        });

        config.setSegmentCount(segments);
        config.save();
    }

    private void cancelSelected() {
        int row = table.getSelectedRow();
        if (row < 0) {
            JOptionPane.showMessageDialog(this, "请先在表格中选中一个任务",
                    "提示", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        DownloadTask task = model.getTask(row);
        if (task.getState() == DownloadTask.State.RUNNING) {
            task.cancel();
            progressPanel.setStatus("正在取消：" + new File(task.getSavePath()).getName());
        }
    }

    // ---- 设置 / 更新 / 目录 ----

    private void openSettings() {
        final JDialog dialog = new JDialog(this, "设置", true);
        dialog.setLayout(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(6, 8, 6, 8);
        c.fill = GridBagConstraints.HORIZONTAL;
        c.anchor = GridBagConstraints.WEST;

        final JTextField dirField = new JTextField(gameDir.getAbsolutePath(), 28);
        final JTextField javaField = new JTextField(config.getJavaPath(), 28);
        final JSpinner segSpinner = new JSpinner(new SpinnerNumberModel(config.getSegmentCount(), 1, 32, 1));
        final JComboBox<DownloadSource> sourceCombo = new JComboBox<DownloadSource>(DownloadSources.all());
        sourceCombo.setSelectedItem(DownloadSources.byId(config.getDownloadSource()));

        c.gridx = 0;
        c.gridy = 0;
        c.weightx = 0;
        dialog.add(new JLabel("游戏目录:"), c);
        c.gridx = 1;
        c.weightx = 1;
        dialog.add(dirField, c);
        c.gridx = 2;
        c.weightx = 0;
        JButton browseDir = new JButton("浏览...");
        browseDir.addActionListener(e -> {
            JFileChooser chooser = new JFileChooser();
            chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            String cur = dirField.getText().trim();
            if (!cur.isEmpty()) {
                chooser.setCurrentDirectory(new File(cur));
            }
            if (chooser.showOpenDialog(dialog) == JFileChooser.APPROVE_OPTION
                    && chooser.getSelectedFile() != null) {
                dirField.setText(chooser.getSelectedFile().getAbsolutePath());
            }
        });
        dialog.add(browseDir, c);

        c.gridx = 0;
        c.gridy = 1;
        c.weightx = 0;
        dialog.add(new JLabel("Java 路径:"), c);
        c.gridx = 1;
        c.weightx = 1;
        dialog.add(javaField, c);
        c.gridx = 2;
        c.weightx = 0;
        JButton browseJava = new JButton("浏览...");
        browseJava.addActionListener(e -> {
            JFileChooser chooser = new JFileChooser();
            chooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
            String cur = javaField.getText().trim();
            if (!cur.isEmpty()) {
                chooser.setCurrentDirectory(new File(cur));
            }
            if (chooser.showOpenDialog(dialog) == JFileChooser.APPROVE_OPTION
                    && chooser.getSelectedFile() != null) {
                javaField.setText(chooser.getSelectedFile().getAbsolutePath());
            }
        });
        dialog.add(browseJava, c);

        c.gridx = 0;
        c.gridy = 2;
        c.weightx = 0;
        dialog.add(new JLabel("下载分段数:"), c);
        c.gridx = 1;
        c.weightx = 1;
        dialog.add(segSpinner, c);

        c.gridx = 0;
        c.gridy = 3;
        c.weightx = 0;
        dialog.add(new JLabel("下载源:"), c);
        c.gridx = 1;
        c.weightx = 1;
        dialog.add(sourceCombo, c);

        c.gridx = 0;
        c.gridy = 4;
        c.gridwidth = 3;
        c.weightx = 1;
        c.anchor = GridBagConstraints.EAST;
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        JButton ok = new JButton("确定");
        JButton cancel = new JButton("取消");
        buttons.add(ok);
        buttons.add(cancel);
        dialog.add(buttons, c);

        ok.addActionListener(e -> {
            File d = new File(dirField.getText().trim());
            if (!d.isDirectory()) {
                JOptionPane.showMessageDialog(dialog, "游戏目录不存在", "提示", JOptionPane.WARNING_MESSAGE);
                return;
            }
            gameDir = d;
            config.setGameDir(d.getAbsolutePath());
            config.setJavaPath(javaField.getText().trim());
            config.setSegmentCount(((Number) segSpinner.getValue()).intValue());
            DownloadSource sel = (DownloadSource) sourceCombo.getSelectedItem();
            config.setDownloadSource(sel == null ? "official" : sel.id);
            config.save();
            syncingSource = true;
            try {
                mainSourceCombo.setSelectedItem(DownloadSources.byId(config.getDownloadSource()));
            } finally {
                syncingSource = false;
            }
            dirLabel.setText(d.getAbsolutePath());
            saveField.setText(d.getAbsolutePath());
            dialog.dispose();
            fetchVersionsAsync();
        });
        cancel.addActionListener(e -> dialog.dispose());

        dialog.pack();
        dialog.setLocationRelativeTo(this);
        dialog.setVisible(true);
    }

    private void checkLauncherUpdate() {
        // 原版更新源 http://updatemc.mcsky.net//launchernew/checkversion 已停用，
        // 重制版固定当前版本号，仅做本地提示。
        JOptionPane.showMessageDialog(this,
                "当前版本：" + MinecraftLauncher.LAUNCHER_VERSION + "\n已是最新版本。",
                "更新游戏", JOptionPane.INFORMATION_MESSAGE);
    }

    private void browseGameDir() {
        JFileChooser chooser = new JFileChooser();
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        chooser.setDialogTitle("选择游戏目录");
        chooser.setCurrentDirectory(gameDir);
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION
                && chooser.getSelectedFile() != null) {
            gameDir = chooser.getSelectedFile();
            config.setGameDir(gameDir.getAbsolutePath());
            config.save();
            dirLabel.setText(gameDir.getAbsolutePath());
            saveField.setText(gameDir.getAbsolutePath());
            fetchVersionsAsync();
        }
    }

    private void browseSaveDir() {
        JFileChooser chooser = new JFileChooser();
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        chooser.setDialogTitle("选择保存目录");
        String current = saveField.getText().trim();
        if (!current.isEmpty()) {
            chooser.setCurrentDirectory(new File(current));
        }
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION
                && chooser.getSelectedFile() != null) {
            saveField.setText(chooser.getSelectedFile().getAbsolutePath());
        }
    }

    // ---- EDT 辅助 ----

    private void onEdt(Runnable r) {
        if (SwingUtilities.isEventDispatchThread()) {
            r.run();
        } else {
            SwingUtilities.invokeLater(r);
        }
    }

    private void appendLog(final String line) {
        onEdt(new Runnable() {
            @Override
            public void run() {
                logArea.append(line == null ? "" : line + "\n");
                if (logArea.getText().length() > 100000) {
                    String text = logArea.getText();
                    logArea.setText(text.substring(text.length() - 50000));
                }
                logArea.setCaretPosition(logArea.getDocument().getLength());
            }
        });
    }

    private void setStatus(final String status) {
        onEdt(new Runnable() {
            @Override
            public void run() {
                progressPanel.setStatus(status);
            }
        });
    }

    /** 统一错误弹窗：截断超长消息并用可滚动区域承载，避免弹窗过大。 */
    private void showError(String title, String message) {
        String msg = message == null ? "未知错误" : message.trim();
        if (msg.isEmpty()) {
            msg = "未知错误";
        }
        if (msg.length() > 400) {
            msg = msg.substring(0, 400) + "...";
        }
        JTextArea area = new JTextArea(msg);
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setOpaque(false);
        JScrollPane scroll = new JScrollPane(area);
        scroll.setPreferredSize(new Dimension(420, 150));
        scroll.setBorder(null);
        JOptionPane.showMessageDialog(this, scroll, title, JOptionPane.ERROR_MESSAGE);
    }

    private void updateProgress(final long downloaded, final long total) {
        long now = System.currentTimeMillis();
        if (now - lastProgressUi < 60 && total > 0 && downloaded < total) {
            return;
        }
        lastProgressUi = now;
        onEdt(new Runnable() {
            @Override
            public void run() {
                progressPanel.setProgress(downloaded, total);
            }
        });
    }

    // ---- 工具 ----

    private static String extractFileName(String url) {
        String u = url;
        int q = u.indexOf('?');
        if (q >= 0) {
            u = u.substring(0, q);
        }
        int slash = u.lastIndexOf('/');
        String name = slash >= 0 ? u.substring(slash + 1) : u;
        if (name.isEmpty()) {
            name = "download.bin";
        }
        return name;
    }

    private static File uniqueFile(File f) {
        if (!f.exists()) {
            return f;
        }
        File parent = f.getParentFile();
        String name = f.getName();
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; ; i++) {
            File candidate = new File(parent, base + " (" + i + ")" + ext);
            if (!candidate.exists()) {
                return candidate;
            }
        }
    }

    private static String describe(Throwable t) {
        if (t instanceof UnsatisfiedLinkError) {
            return "找不到 mc_download 动态库，请确认与 JAR/EXE 位于同一目录";
        }
        String msg = t.getMessage();
        return t.getClass().getSimpleName() + (msg == null ? "" : ": " + msg);
    }

    /** 下载队列表格模型。所有更新都在 EDT 上发生。 */
    private static final class DownloadTableModel extends AbstractTableModel {
        private static final String[] COLUMNS = {"文件", "大小", "状态"};
        private final List<DownloadTask> tasks = new ArrayList<DownloadTask>();

        int addTask(DownloadTask task) {
            tasks.add(task);
            int row = tasks.size() - 1;
            fireTableRowsInserted(row, row);
            return row;
        }

        DownloadTask getTask(int row) {
            return tasks.get(row);
        }

        void notifyRow(int row) {
            if (row >= 0 && row < tasks.size()) {
                fireTableRowsUpdated(row, row);
            }
        }

        @Override
        public int getRowCount() {
            return tasks.size();
        }

        @Override
        public int getColumnCount() {
            return COLUMNS.length;
        }

        @Override
        public String getColumnName(int column) {
            return COLUMNS[column];
        }

        @Override
        public Object getValueAt(int rowIndex, int columnIndex) {
            DownloadTask t = tasks.get(rowIndex);
            switch (columnIndex) {
                case 0:
                    return new File(t.getSavePath()).getName();
                case 1:
                    long total = t.getTotal();
                    long downloaded = t.getDownloaded();
                    if (total <= 0) {
                        return ProgressPanel.formatBytes(downloaded);
                    }
                    return ProgressPanel.formatBytes(downloaded) + " / " + ProgressPanel.formatBytes(total);
                case 2:
                    return stateText(t.getState());
                default:
                    return "";
            }
        }

        private static String stateText(DownloadTask.State s) {
            switch (s) {
                case PENDING:
                    return "等待中";
                case RUNNING:
                    return "下载中";
                case COMPLETED:
                    return "完成";
                case CANCELLED:
                    return "已取消";
                case FAILED:
                    return "失败";
                default:
                    return s.name();
            }
        }
    }
}
