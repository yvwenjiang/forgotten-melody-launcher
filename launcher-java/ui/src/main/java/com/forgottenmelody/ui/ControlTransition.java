/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.ui;

import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JWindow;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.image.BufferedImage;

/**
 * 局部界面切换动画：**只覆盖右下角操作区**，背景保持不动。
 *
 * <p>等价于 JavaFX 的 {@code FadeTransition + TranslateTransition}：
 * <ul>
 *   <li>前半段：旧操作区在**它自己的位置**淡出，同时染上暖褐色（老照片）并右移；</li>
 *   <li>后半段：窗口交换，叠加层移动到新操作区，再让新按钮从左侧淡入、颜色恢复；</li>
 *   <li>叠加层里有一道扫光与年份文字（2026 → 2014），用来表达「时代变迁」。</li>
 * </ul>
 *
 * <p>动画 100% 结束后才调用 {@code onFinished}（等价 JavaFX
 * {@code transition.setOnFinished(...)}），确认框不会抢跑。
 */
final class ControlTransition {

    private static final int DURATION = 700;
    private static final int FRAME_MS = 16;

    private ControlTransition() {
    }

    /**
     * 播放局部切换动画。
     *
     * @param from       旧窗口（可见）
     * @param to         新窗口（动画中点才显示）
     * @param onFinished 动画完全结束后执行
     */
    static void run(final JFrame from, final JFrame to, final Runnable onFinished) {
        final Rectangle bounds = from.getBounds();
        if (!from.isDisplayable()) {
            layoutOffscreen(from, bounds.width, bounds.height);
        }
        // 两套界面的窗口尺寸不一样（新版 945×582、2014 可到 1280×720）。
        // 以前这里把旧窗口的 bounds 硬套给新窗口，会把 2014 界面压成 945×582，
        // 背景按 cover 缩放后看起来"缺一块"。现在只沿用位置，尺寸各自保留。
        int width = Math.max(640, to.getWidth() > 0 ? to.getWidth() : bounds.width);
        int height = Math.max(480, to.getHeight() > 0 ? to.getHeight() : bounds.height);
        to.setBounds(bounds.x, bounds.y, width, height);
        layoutOffscreen(to, width, height);

        // 两个窗口的操作区位置不同，分别取各自的矩形（这是位置对齐的关键）
        final Rectangle oldArea = controlArea(from, bounds);
        final Rectangle newArea = controlArea(to, bounds);
        final BufferedImage oldShot = crop(render(from), oldArea);
        final BufferedImage newShot = crop(render(to), newArea);

        final JWindow overlay = new JWindow();
        overlay.setBounds(bounds.x + oldArea.x, bounds.y + oldArea.y, oldArea.width, oldArea.height);
        final long start = System.currentTimeMillis();
        final boolean[] swapped = {false};

        JComponent painter = new JComponent() {
            @Override
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                        RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                int w = getWidth();
                int h = getHeight();
                double t = Math.min(1.0, (System.currentTimeMillis() - start) / (double) DURATION);
                g2.setColor(new Color(24, 22, 20));
                g2.fillRect(0, 0, w, h);

                boolean firstHalf = t < 0.5;
                double p = firstHalf ? t / 0.5 : (t - 0.5) / 0.5;
                // 旧：淡出 + 右移 + 轻微放大；新：淡入 + 左滑 + 回弹
                double alpha = firstHalf ? 1 - p : p;
                int dx = firstHalf ? (int) (22 * p) : (int) (-22 * (1 - p));
                double zoom = firstHalf ? 1.0 + 0.03 * p : 0.97 + 0.03 * p;
                drawShot(g2, firstHalf ? oldShot : newShot, w, h, dx, (float) alpha, zoom);

                // 老照片色调：前半段越来越浓，后半段褪掉
                double sepia = firstHalf ? 0.55 * p : 0.55 * (1 - p);
                g2.setColor(new Color(120, 78, 32, (int) Math.round(190 * sepia)));
                g2.fillRect(0, 0, w, h);

                // 扫光（横向掠过）
                double strength = Math.sin(Math.PI * t);
                int bandW = Math.max(28, w / 5);
                int bandX = (int) (-bandW + (w + bandW) * t);
                g2.setColor(new Color(255, 246, 220, (int) Math.round(80 * strength)));
                g2.fillRect(bandX, 0, bandW, h);

                // 顶部/底部细边框，像取景框，强调「一格画面」
                g2.setColor(new Color(255, 255, 255, (int) Math.round(120 * strength)));
                g2.drawRect(0, 0, w - 1, h - 1);

                // 年份：前半段「2026」，后半段「2014」
                String year = firstHalf ? "2026" : "2014";
                double local = firstHalf ? p : p;
                int textAlpha = (int) Math.round(235 * Math.sin(Math.PI * local));
                if (textAlpha > 6) {
                    g2.setFont(Theme.font(Font.BOLD, 15f));
                    g2.setColor(new Color(0, 0, 0, Math.min(160, textAlpha)));
                    g2.drawString(year, 13, h - 11);
                    g2.setColor(new Color(255, 246, 226, textAlpha));
                    g2.drawString(year, 12, h - 12);
                }
                g2.dispose();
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
                    from.setVisible(false);
                    to.setVisible(true);
                    // 叠加层跟着移动到新窗口的操作区，避免“动画位置不对”
                    overlay.setBounds(to.getX() + newArea.x, to.getY() + newArea.y,
                            newArea.width, newArea.height);
                }
                painter.repaint();
                if (t >= 1.0) {
                    ((Timer) e.getSource()).stop();
                    overlay.setVisible(false);
                    overlay.dispose();
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            // 切换后强制重新校验/重绘背景，避免个别平台留下未铺满的
                            // 旧帧缓冲（表现为"背景图丢失/黑块"）。
                            if (to instanceof MainFrame) {
                                ((MainFrame) to).ensureBackground();
                            } else if (to instanceof RetroFrame) {
                                ((RetroFrame) to).ensureBackground();
                            }
                            if (onFinished != null) {
                                onFinished.run();
                            }
                        }
                    });
                }
            }
        });
        timer.start();
    }

    /** 取窗口自己的操作区；两套界面的按钮位置不同，不能共用一个写死的矩形。 */
    private static Rectangle controlArea(JFrame frame, Rectangle bounds) {
        try {
            if (frame instanceof MainFrame) {
                Rectangle r = ((MainFrame) frame).controlArea();
                if (r != null && r.width > 10 && r.height > 10) {
                    return r;
                }
            } else if (frame instanceof RetroFrame) {
                Rectangle r = ((RetroFrame) frame).controlArea();
                if (r != null && r.width > 10 && r.height > 10) {
                    return r;
                }
            }
        } catch (Throwable ignored) {
            // 回退到右下角默认区域
        }
        return new Rectangle(Math.max(0, bounds.width - 40 - 340),
                Math.max(0, bounds.height - 40 - 150), 340, 150);
    }

    private static void drawShot(Graphics2D g, BufferedImage shot, int w, int h, int dx,
                                 float alpha, double zoom) {
        if (shot == null) {
            return;
        }
        java.awt.Composite old = g.getComposite();
        g.setComposite(java.awt.AlphaComposite.getInstance(
                java.awt.AlphaComposite.SRC_OVER, Math.max(0f, Math.min(1f, alpha))));
        int dw = (int) Math.round(w * zoom);
        int dh = (int) Math.round(h * zoom);
        g.drawImage(shot, dx + (w - dw) / 2, (h - dh) / 2, dw, dh, null);
        g.setComposite(old);
    }

    private static BufferedImage render(JFrame frame) {
        int w = Math.max(1, frame.getWidth());
        int h = Math.max(1, frame.getHeight());
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        try {
            frame.getContentPane().printAll(g);
        } catch (Exception ignored) {
            // 渲染失败时退化为纯色
        }
        g.dispose();
        return img;
    }

    private static BufferedImage crop(BufferedImage src, Rectangle area) {
        if (src == null) {
            return null;
        }
        int x = Math.max(0, Math.min(area.x, src.getWidth() - 1));
        int y = Math.max(0, Math.min(area.y, src.getHeight() - 1));
        int w = Math.max(1, Math.min(area.width, src.getWidth() - x));
        int h = Math.max(1, Math.min(area.height, src.getHeight() - y));
        return src.getSubimage(x, y, w, h);
    }

    static void layoutOffscreen(JFrame frame, int width, int height) {
        if (!frame.isDisplayable()) {
            frame.addNotify();
        }
        frame.setSize(width, height);
        frame.getContentPane().setSize(width, height);
        frame.validate();
        frame.getContentPane().validate();
        frame.doLayout();
        frame.getContentPane().doLayout();
    }
}
