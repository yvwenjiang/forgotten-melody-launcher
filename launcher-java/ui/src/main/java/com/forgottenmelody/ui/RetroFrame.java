/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.ui;

import com.forgottenmelody.mc.MinecraftLauncher;

import javax.imageio.ImageIO;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JLayeredPane;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Desktop;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.RenderingHints;
import java.awt.SystemTray;
import java.awt.TrayIcon;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.InputStream;
import java.util.List;

/**
 * 2014 年风格的主界面（无边框 1280×720）。
 *
 * <p>完全使用 JDK 8 自带 Swing/Java2D：背景图铺满、绝对定位、右侧大按钮、
 * 左下角红色水印、左侧 40px 深蓝侧边栏；点击「设置」/「更新及下载」时在
 * 当前窗口上叠加毛玻璃层（{@link FrostedOverlay}），不再弹独立的现代对话框。
 *
 * <p>启动、版本选择等实际逻辑委托给隐藏的 {@link MainFrame}，保证两套界面
 * 行为一致（兼容性检查、结束进程、日志、账户等）。
 */
public final class RetroFrame extends JFrame {

    private static final String LEGACY_TITLE = "MineCraft Launcher";
    private static final String LEGACY_TRAY_TITLE = "忘却的旋律启动器";
    private static final String LEGACY_WATERMARK = "MineCraft Launcher 5.31";
    private static final int W = 1280;
    private static final int H = 720;

    private final MainFrame modern;
    private final BufferedImage background;
    private final JLayeredPane layers = new JLayeredPane();
    private final JPanel ui = new JPanel(null);
    private final FrostedOverlay frosted;
    private final JComboBox<String> versionCombo = new JComboBox<String>();
    private final JLabel watermark;
    private final RetroButton launchButton;
    private final JComponent backgroundLayer;
    private final JComponent closeLabel;
    private final JPanel actionPanel;
    private final Component openDirLabel;

    private Point dragStart;
    private BufferedImage blurredCache;

    public RetroFrame(MainFrame modern) {
        super(LEGACY_TITLE);
        this.modern = modern;
        this.background = loadBackground();
        // 2014 界面的图标是原版「末影人头」（原版素材，版权属原作者，见 NOTICE），
        // 现代界面用新图标——任务栏图标也跟着界面一起切。
        BufferedImage retroIcon = Backgrounds.image("/mclauncher.png");
        if (retroIcon != null) {
            setIconImage(retroIcon);
            addWindowListener(new WindowAdapter() {
                private TrayIcon icon;

                @Override
                public void windowOpened(WindowEvent event) {
                    if (!isDisplayable() || icon != null) return;
                    try {
                        if (!SystemTray.isSupported()) return;
                        TrayIcon candidate = new TrayIcon(retroIcon, LEGACY_TRAY_TITLE);
                        candidate.setImageAutoSize(true);
                        candidate.addActionListener(e -> SwingUtilities.invokeLater(() -> {
                            if (!isDisplayable()) return;
                            setVisible(true);
                            setExtendedState(getExtendedState() & ~ICONIFIED);
                            toFront();
                        }));
                        SystemTray.getSystemTray().add(candidate);
                        icon = candidate;
                    } catch (java.awt.AWTException | UnsupportedOperationException | SecurityException ignored) {
                        // 托盘不可用时保留原版窗口图标，正常启动。
                    }
                }

                @Override
                public void windowClosed(WindowEvent event) {
                    if (icon != null) {
                        SystemTray.getSystemTray().remove(icon);
                        icon = null;
                    }
                }
            });
        }

        setUndecorated(true);
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        java.awt.Rectangle screen = java.awt.GraphicsEnvironment
                .getLocalGraphicsEnvironment().getMaximumWindowBounds();
        // 小屏 / 高缩放（1366×768 @150% 只有 911×512 逻辑像素）时不能再硬套 960×540，
        // 否则整个窗口比屏幕还大，居中的「更新及下载」卡片会被推到屏幕外，看起来像打不开。
        int availW = Math.max(360, screen.width - 40);
        int availH = Math.max(280, screen.height - 60);
        setSize(Math.min(W, availW), Math.min(H, availH));
        // 最小尺寸也不允许超过可用屏幕（否则 150% 缩放的小屏上窗口比屏幕还大）
        setMinimumSize(new Dimension(Math.min(960, availW), Math.min(540, availH)));
        setLocationRelativeTo(null);

        layers.setLayout(null);
        setContentPane(layers);

        JComponent bg = new JComponent() {
            @Override
            protected void paintComponent(Graphics g) {
                paintBackground((Graphics2D) g);
            }
        };
        bg.setBounds(0, 0, getWidth(), getHeight());
        backgroundLayer = bg;
        layers.add(bg, Integer.valueOf(0));

        ui.setOpaque(false);
        ui.setBounds(0, 0, getWidth(), getHeight());
        layers.add(ui, Integer.valueOf(100));

        // 右上角关闭：叉号用 Java2D 画出来。
        // 用 JLabel("✕") 时，Windows 上「微软雅黑」等字体没有 U+2715，
        // 会显示成方框 □，所以这里改为绘制两条线。
        final JComponent close = new JComponent() {
            @Override
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                try {
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                            RenderingHints.VALUE_ANTIALIAS_ON);
                    g2.setColor(new Color(255, 255, 255, 210));
                    g2.setStroke(new java.awt.BasicStroke(1.7f, java.awt.BasicStroke.CAP_ROUND,
                            java.awt.BasicStroke.JOIN_ROUND));
                    int w = getWidth();
                    int h = getHeight();
                    int pad = Math.max(9, w / 3);
                    g2.drawLine(pad, pad, w - pad, h - pad);
                    g2.drawLine(w - pad, pad, pad, h - pad);
                } finally {
                    g2.dispose();
                }
            }
        };
        close.setOpaque(false);
        closeLabel = close;
        close.setBounds(getWidth() - 10 - 32, 10, 32, 32);
        close.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        close.setToolTipText("关闭");
        close.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                System.exit(0);
            }
        });
        ui.add(close);

        // 右下角操作区
        launchButton = new RetroButton("启动游戏", true, 28f);
        launchButton.setBounds(0, 0, 200, 90);
        launchButton.addActionListener(e -> {
            if (modern.isGameRunning()) {
                modern.launchFromRetro();
                SwingUtilities.invokeLater(this::refreshLaunchButton);
            } else {
                modern.launchFromRetro();
                refreshLaunchButton();
            }
        });

        RetroButton update = new RetroButton("更新及下载", false, 16f);
        update.setBounds(212, 0, 120, 38);
        update.addActionListener(e -> showDownloads());

        RetroButton settings = new RetroButton("设置", false, 16f);
        settings.setBounds(212, 52, 120, 38);
        settings.addActionListener(e -> showSettings());

        JPanel action = new JPanel(null);
        action.setOpaque(false);
        actionPanel = action;
        action.setBounds(actionX(), actionY(), 332, 90);
        action.add(launchButton);
        action.add(update);
        action.add(settings);
        ui.add(action);

        // 版本下拉 + 打开目录：下拉框与「启动游戏」同宽（200），右列与「设置」同宽（120），
        // 左右边缘分别与上方按钮区对齐；不显示下拉箭头按钮。
        versionCombo.setUI(new RetroComboUI());
        versionCombo.setOpaque(false);
        versionCombo.setBorder(javax.swing.BorderFactory.createEmptyBorder(0, 8, 2, 6));
        versionCombo.setForeground(new Color(0x11, 0x18, 0x27));
        versionCombo.setFont(Theme.font(Font.PLAIN, 12.5f));
        versionCombo.setRenderer(new javax.swing.DefaultListCellRenderer() {
            @Override
            public java.awt.Component getListCellRendererComponent(JList<?> list, Object value,
                                                                   int index, boolean sel, boolean focus) {
                super.getListCellRendererComponent(list, value, index, sel, focus);
                setText(value == null ? "" : String.valueOf(value));
                setFont(Theme.font(Font.PLAIN, 12.5f));
                setForeground(new Color(0x11, 0x18, 0x27));
                // 不透明背景会盖掉亚克力玻璃面，这里保持透明
                setOpaque(false);
                setBackground(new Color(0, 0, 0, 0));
                setBorder(javax.swing.BorderFactory.createEmptyBorder(3, 6, 3, 6));
                return this;
            }
        });
        versionCombo.setBounds(actionX(), Math.max(0, getHeight() - 40 - 30), comboWidth(), 30);
        versionCombo.addActionListener(e -> {
            Object item = versionCombo.getSelectedItem();
            if (item != null) {
                modern.selectVersion(String.valueOf(item));
            }
        });
        ui.add(versionCombo);

        SingleLineText openDir = new SingleLineText("打开目录", 20f);
        openDir.setAction(this::openGameDir);
        openDirLabel = openDir;
        openDir.setBounds(actionX() + comboWidth(), Math.max(0, getHeight() - 40 - 30),
                Math.max(60, 332 - comboWidth()), 30);
        ui.add(openDir);

        // 左下角水印
        watermark = new JLabel(LEGACY_WATERMARK);
        watermark.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 14));
        watermark.setForeground(new Color(0xFF, 0x00, 0x00));
        watermark.setBounds(10, getHeight() - 10 - 18, 520, 18);
        ui.add(watermark);

        // 毛玻璃层
        frosted = new FrostedOverlay(() -> snapshot());
        frosted.setBounds(0, 0, getWidth(), getHeight());
        layers.add(frosted, Integer.valueOf(300));

        // 拖动窗口
        MouseAdapter drag = new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                dragStart = e.getPoint();
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                if (dragStart != null) {
                    Point p = e.getLocationOnScreen();
                    setLocation(p.x - dragStart.x, p.y - dragStart.y);
                }
            }
        };
        bg.addMouseListener(drag);
        bg.addMouseMotionListener(drag);
        ui.addMouseListener(drag);
        ui.addMouseMotionListener(drag);

        refreshVersions();
        refreshLaunchButton();
        // 现代主界面是异步扫描版本的；这里轮询几次，保证下拉框最终填满。
        javax.swing.Timer refresh = new javax.swing.Timer(2500, e -> {
            refreshVersions();
            refreshLaunchButton();
        });
        refresh.start();
    }

    /** 版本下拉的宽度：与「启动游戏」同宽，再向「设置」按钮里伸进 1/4（120/4=30）。 */
    private static int comboWidth() {
        return 200 + 12 + 30;   // 242
    }

    private int actionX() {
        return Math.max(0, getWidth() - 40 - 332);
    }

    private int actionY() {
        // 底部 40px 边距内：版本行 30 + 间距 10 + 操作区 90（与按钮实际高度一致）
        return Math.max(0, getHeight() - 40 - 30 - 10 - 90);
    }

    @Override
    public void doLayout() {
        super.doLayout();
        layoutChildren();
    }

    /** 绝对定位按实际窗口大小重算，兼容小于 1280×720 的屏幕。 */
    private void layoutChildren() {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        blurredCache = null;
        backgroundLayer.setBounds(0, 0, w, h);
        ui.setBounds(0, 0, w, h);
        frosted.setBounds(0, 0, w, h);
        if (closeLabel != null) {
            closeLabel.setBounds(w - 10 - 32, 10, 32, 32);
        }
        if (actionPanel != null) {
            actionPanel.setBounds(actionX(), actionY(), 332, 90);
        }
        int rowY = Math.max(0, getHeight() - 40 - 30);
        versionCombo.setBounds(actionX(), rowY, comboWidth(), 30);
        if (openDirLabel != null) {
            openDirLabel.setBounds(actionX() + comboWidth(), rowY,
                    Math.max(60, 332 - comboWidth()), 30);
        }
        watermark.setBounds(10, h - 10 - 18, 520, 18);
    }

    // ---------------------------------------------------------------- 数据

    void refreshVersions() {
        String current = modern.currentVersion();
        List<String> versions = modern.localVersions();
        SwingUtilities.invokeLater(() -> {
            versionCombo.removeAllItems();
            for (String v : versions) {
                versionCombo.addItem(v);
            }
            if (current != null) {
                for (int i = 0; i < versionCombo.getItemCount(); i++) {
                    if (current.equals(versionCombo.getItemAt(i))) {
                        versionCombo.setSelectedIndex(i);
                        break;
                    }
                }
            }
            if (versionCombo.getItemCount() == 0) {
                versionCombo.addItem("（未安装版本）");
            }
        });
    }

    private void refreshLaunchButton() {
        boolean running = modern.isGameRunning();
        launchButton.setText(running ? "结束游戏" : "启动游戏");
    }

    private void openGameDir() {
        modern.openGameDirFromRetro();
    }

    // ---------------------------------------------------------------- 叠加层

    private void showSettings() {
        try {
            frosted.showCard(new RetroSettingsPanel(modern, this));
            frosted.centerCard();
        } catch (Throwable t) {
            modern.reportOpenFailure("2014 设置", t);
        }
    }

    private void showDownloads() {
        try {
            frosted.showCard(new RetroDownloadsPanel(modern, this));
            frosted.centerCard();
        } catch (Throwable t) {
            modern.reportOpenFailure("2014 更新及下载", t);
        }
    }

    void hideOverlay() {
        frosted.hideCard();
    }

    /** 右下角操作区（按钮 + 版本下拉）在窗口内的矩形，供切换动画对齐。 */
    java.awt.Rectangle controlArea() {
        int top = actionY();
        int bottom = Math.max(0, getHeight() - 40);
        return new java.awt.Rectangle(actionX(), top, 332, Math.max(1, bottom - top));
    }

    /** 供控件（版本下拉/弹出列表）做「真毛玻璃」用的模糊背景，按尺寸缓存。 */
    synchronized BufferedImage blurredBackground() {
        int w = Math.max(1, getWidth());
        int h = Math.max(1, getHeight());
        if (blurredCache == null || blurredCache.getWidth() != w
                || blurredCache.getHeight() != h) {
            blurredCache = FrostedOverlay.blur(snapshot(), w, h, 8);
        }
        return blurredCache;
    }

    /** 供毛玻璃层取背景（不含 UI 与叠加层）。 */
    BufferedImage snapshot() {
        BufferedImage img = new BufferedImage(Math.max(1, getWidth()), Math.max(1, getHeight()),
                BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        paintBackground(g);
        g.dispose();
        return img;
    }

    /**
     * 与新版主界面完全一致的背景绘制（同一张图 + 同一套渐变）。
     *
     * <p>切换动画只覆盖右下角，背景必须“看起来没动”，所以这里的缩放与压暗
     * 参数与 {@link MainFrame} 的 BackgroundPanel 保持一致。
     */
    private void paintBackground(Graphics2D g) {
        int w = getWidth();
        int h = getHeight();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        if (background != null) {
            double scale = Math.max((double) w / background.getWidth(),
                    (double) h / background.getHeight());
            int dw = (int) Math.round(background.getWidth() * scale);
            int dh = (int) Math.round(background.getHeight() * scale);
            g.drawImage(background, (w - dw) / 2, (h - dh) / 2, dw, dh, null);
        } else {
            g.setColor(new Color(0x22, 0x1E, 0x20));
            g.fillRect(0, 0, w, h);
        }
        // 使用原版背景，不叠加任何压暗/色调
    }

    /**
     * 加载并只对 2014 界面的背景做对比度增强（新版界面不受影响）。
     *
     * <p>做法是在加载时把像素按 {@code (v-128)*factor+128} 重算一次并缓存，
     * 这样背景细节更清楚，同时不额外增加每帧开销。
     */
    private static BufferedImage loadBackground() {
        // 静态缓存 + 多路兜底：切换界面时直接复用同一张图，不会再出现「背景丢失」
        return Backgrounds.background("/retro-background.jpg", "/bgskin.jpg");
    }

    /** 切换界面后确保背景、层尺寸与整棵树都重新校验并重绘。 */
    void ensureBackground() {
        if (background == null) {
            BufferedImage loaded = loadBackground();
            if (loaded != null) {
                backgroundLayer.invalidate();
                backgroundLayer.repaint();
            }
        }
        invalidate();
        validate();
        repaint();
        backgroundLayer.invalidate();
        backgroundLayer.validate();
        backgroundLayer.repaint();
        ui.invalidate();
        ui.validate();
        ui.repaint();
    }

    /**
     * 动画结束后询问：是否以后每次启动都留在 2014。
     *
     * <p>「是」→ 写入 {@code ui_mode=retro}（下次启动直接进经典界面）；
     * 「否」→ 本次继续使用 2014 界面，但不写配置（下次仍是新版）。
     */
    void askStayInRetro() {
        java.util.Optional<Boolean> answer = RetroPrompt.ask(this,
                "是否以后每次启动都留在 2014？",
                "选择「是」会记住这个选择；选择「否」只在本次使用 2014 界面。\n"
                        + "之后可以在「设置 → 换新启动器」回到新版。");
        if (answer.isPresent() && Boolean.TRUE.equals(answer.get())) {
            modern.configStore().setUiMode("retro");
            modern.configStore().save();
        }
    }

    MainFrame modernController() {
        return modern;
    }

    static String title() {
        return "未尽之弦 v" + MinecraftLauncher.LAUNCHER_UI_VERSION + " "
                + MinecraftLauncher.LAUNCHER_CHANNEL;
    }
}
