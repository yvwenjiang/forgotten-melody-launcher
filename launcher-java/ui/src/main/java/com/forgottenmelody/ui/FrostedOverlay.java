/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.ui;

import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import java.awt.AlphaComposite;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.function.Supplier;

/**
 * 2014 界面上的「全局毛玻璃」层：把窗口背景截图做盒式模糊，再叠半透明白色，
 * 中间放一张卡片（设置/下载/账号）。
 */
final class FrostedOverlay extends JPanel {

    private final Supplier<BufferedImage> backgroundSource;
    private JComponent card;
    private BufferedImage blurred;
    private int blurRadius = 8;

    FrostedOverlay(Supplier<BufferedImage> backgroundSource) {
        this.backgroundSource = backgroundSource;
        setOpaque(false);
        setLayout(new BorderLayout());
        setVisible(false);
    }

    void showCard(JComponent content) {
        removeAll();
        card = content;
        // 卡片按自身首选大小居中，而不是铺满整层。
        JPanel wrapper = new JPanel(new java.awt.GridBagLayout());
        wrapper.setOpaque(false);
        wrapper.add(content);
        // 窗口比卡片还小（小屏 / 高缩放）时放进滚动面板，保证卡片内容仍然够得到，
        // 否则 GridBagLayout 会把卡片裁掉一部分，用户以为页面没打开。
        javax.swing.JScrollPane scroll = new javax.swing.JScrollPane(wrapper);
        scroll.setBorder(null);
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        scroll.setHorizontalScrollBarPolicy(
                javax.swing.JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        scroll.setVerticalScrollBarPolicy(
                javax.swing.JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED);
        scroll.getVerticalScrollBar().setUnitIncrement(18);
        add(scroll, BorderLayout.CENTER);
        wrapper.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                // 点击卡片外的模糊区域关闭
                hideCard();
            }
        });
        blurred = null;
        setVisible(true);
        revalidate();
        repaint();
    }

    void hideCard() {
        setVisible(false);
        removeAll();
    }

    @Override
    protected void paintComponent(Graphics g) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        if (blurred == null || blurred.getWidth() != w || blurred.getHeight() != h) {
            blurred = blur(backgroundSource.get(), w, h, blurRadius);
        }
        Graphics2D g2 = (Graphics2D) g.create();
        if (blurred != null) {
            g2.drawImage(blurred, 0, 0, null);
        } else {
            g2.setColor(new Color(20, 30, 50));
            g2.fillRect(0, 0, w, h);
        }
        // 亚克力材质：rgba(255,255,255,0.35)
        g2.setColor(new Color(255, 255, 255, 40));
        g2.fillRect(0, 0, w, h);
        g2.setComposite(AlphaComposite.SrcOver);
        g2.dispose();
    }

    /** 先缩小再模糊再放大：O(n) 的廉价毛玻璃。 */
    static BufferedImage blur(BufferedImage src, int width, int height, int radius) {
        if (src == null || width <= 0 || height <= 0) {
            return null;
        }
        int w = Math.max(1, width);
        int h = Math.max(1, height);
        BufferedImage cover = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = cover.createGraphics();
        double scale = Math.max(w / (double) src.getWidth(), h / (double) src.getHeight());
        int dw = (int) Math.ceil(src.getWidth() * scale);
        int dh = (int) Math.ceil(src.getHeight() * scale);
        g.drawImage(src, (w - dw) / 2, (h - dh) / 2, dw, dh, null);
        g.dispose();

        int step = Math.max(2, radius);
        int sw = Math.max(1, w / step);
        int sh = Math.max(1, h / step);
        BufferedImage small = new BufferedImage(sw, sh, BufferedImage.TYPE_INT_RGB);
        Graphics2D gs = small.createGraphics();
        gs.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION,
                java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        gs.drawImage(cover, 0, 0, sw, sh, null);
        gs.dispose();

        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D go = out.createGraphics();
        go.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION,
                java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        go.drawImage(small, 0, 0, w, h, null);
        go.dispose();
        return out;
    }

    /** 居中显示（供调用方在布局完成后使用）。 */
    void centerCard() {
        if (card != null) {
            card.revalidate();
            SwingUtilities.invokeLater(this::repaint);
        }
    }
}
