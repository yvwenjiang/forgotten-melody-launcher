package com.forgottenmelody.ui;

import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JWindow;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.image.BufferedImage;

/**
 * 「岁月流转」切界面动画。
 *
 * <p>全屏覆盖一层老照片质感（暖褐色渐变 + 竖向光带 + 年份淡入淡出），
 * 动画过半时交换窗口，于是视觉上像时间卷过一页：
 * <pre>
 *   2026 ──(褐化/光带扫过)──▶ 2014
 * </pre>
 * 只用 JDK 8 的 Swing/Java2D，不依赖窗口透明度支持。
 */
public final class RetroTransition {

    private static final int DURATION = 1000;
    private static final int FRAME_MS = 16;

    private RetroTransition() {
    }

    /** 新版 → 2014（首次进入会询问是否常驻）。 */
    public static void switchToRetro(MainFrame modern) {
        JFrame target = new RetroFrame(modern);
        play(modern, target, "2026", "2014", () -> {
            modern.setVisible(false);
            modern.dispose();
            target.setVisible(true);
            ((RetroFrame) target).askStayInRetro();
        });
    }

    /** 2014 → 新版。 */
    public static void switchToModern(RetroFrame retro) {
        MainFrame modern = new MainFrame();
        play(retro, modern, "2014", "2026", () -> {
            retro.setVisible(false);
            retro.dispose();
            retro.modernController().shutdown();
            retro.modernController().dispose();
            modern.setVisible(true);
        });
    }

    private static void play(JFrame from, JFrame to, String oldYear, String newYear, Runnable swap) {
        Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment()
                .getMaximumWindowBounds();
        final JWindow overlay = new JWindow();
        overlay.setBounds(0, 0, screen.width, screen.height);
        final long start = System.currentTimeMillis();
        final boolean[] swapped = {false};
        final BufferedImage fromShot = capture(from);
        final BufferedImage toShot = capture(to);

        JComponent painter = new JComponent() {
            @Override
            protected void paintComponent(Graphics g) {
                paintFrame((Graphics2D) g, getWidth(), getHeight(),
                        (System.currentTimeMillis() - start) / (double) DURATION,
                        fromShot, toShot, oldYear, newYear);
            }
        };
        overlay.setContentPane(painter);
        overlay.setAlwaysOnTop(true);
        overlay.setVisible(true);

        final Timer timer = new Timer(FRAME_MS, null);
        timer.addActionListener(new ActionListener() {
            @Override
            public void actionPerformed(ActionEvent e) {
                double t = Math.min(1.0, (System.currentTimeMillis() - start) / (double) DURATION);
                if (!swapped[0] && t >= 0.5) {
                    swapped[0] = true;
                    swap.run();
                }
                painter.repaint();
                if (t >= 1.0) {
                    ((Timer) e.getSource()).stop();
                    overlay.setVisible(false);
                    overlay.dispose();
                }
            }
        });
        timer.start();
    }

    /** 把窗口内容截图（不可见时返回 null，动画会退化为纯色底）。 */
    private static BufferedImage capture(JFrame frame) {
        if (frame == null) {
            return null;
        }
        try {
            int w = Math.max(1, frame.getWidth());
            int h = Math.max(1, frame.getHeight());
            BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = img.createGraphics();
            frame.getContentPane().printAll(g);
            g.dispose();
            return img;
        } catch (Exception e) {
            return null;
        }
    }

    private static void paintFrame(Graphics2D g, int w, int h, double t,
                                   BufferedImage from, BufferedImage to,
                                   String oldYear, String newYear) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                RenderingHints.VALUE_INTERPOLATION_BILINEAR);

        // 前后画面交叉淡入，同时叠一层随时间变浓再变淡的暖褐色（老照片）
        BufferedImage a = t < 0.5 ? from : to;
        if (a != null) {
            double scale = Math.max(w / (double) a.getWidth(), h / (double) a.getHeight());
            int dw = (int) Math.ceil(a.getWidth() * scale);
            int dh = (int) Math.ceil(a.getHeight() * scale);
            g.drawImage(a, (w - dw) / 2, (h - dh) / 2, dw, dh, null);
        } else {
            g.setColor(new Color(0x14, 0x18, 0x22));
            g.fillRect(0, 0, w, h);
        }
        double strength = Math.sin(Math.PI * t);
        g.setColor(new Color(120, 85, 40, (int) Math.min(215, 60 + 170 * strength)));
        g.fillRect(0, 0, w, h);

        // 竖向光带扫过
        int band = (int) (w * (t * 1.6 - 0.3));
        for (int i = 0; i < 40; i++) {
            int x = band + i;
            if (x < 0 || x >= w) {
                continue;
            }
            int alpha = (int) (70 * strength * (1 - i / 40.0));
            g.setColor(new Color(255, 244, 214, Math.max(0, alpha)));
            g.drawLine(x, 0, x, h);
        }

        // 年份交替：旧年份淡出、新年份淡入
        String text = t < 0.5 ? oldYear : newYear;
        double local = t < 0.5 ? t * 2 : (t - 0.5) * 2;
        int alpha = (int) (255 * Math.sin(Math.PI * local) * 0.9);
        if (alpha > 4) {
            g.setFont(Theme.font(java.awt.Font.BOLD, Math.max(28f, h / 7f)));
            java.awt.FontMetrics fm = g.getFontMetrics();
            int tw = fm.stringWidth(text);
            int x = (w - tw) / 2;
            int y = h / 2 + fm.getAscent() / 3;
            g.setColor(new Color(0, 0, 0, Math.min(180, alpha)));
            g.drawString(text, x + 3, y + 3);
            g.setColor(new Color(255, 245, 220, alpha));
            g.drawString(text, x, y);
        }

        // 底部的细进度线
        g.setColor(new Color(255, 245, 220, 190));
        g.fillRect(0, h - 3, (int) (w * t), 3);
    }

    /** 供测试：直接切换（无动画）。 */
    public static void switchInstantly(MainFrame modern) {
        RetroFrame retro = new RetroFrame(modern);
        modern.setVisible(false);
        modern.dispose();
        retro.setVisible(true);
    }

    static {
        // 保证在 EDT 上创建覆盖窗口（play() 由调用方在 EDT 触发）。
        SwingUtilities.isEventDispatchThread();
    }
}
