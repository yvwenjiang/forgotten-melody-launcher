/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.ui;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.SwingUtilities;
import javax.swing.plaf.basic.BasicComboBoxUI;
import java.awt.Color;
import java.awt.Font;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;

/**
 * 2014 界面的版本下拉框样式：亚克力底、**不显示下拉箭头按钮**，
 * 只保留文字与整块圆角玻璃面，避免箭头抢视觉。
 */
final class RetroComboUI extends BasicComboBoxUI {

    /** 直角边框。 */
    private static final int ARC = 0;

    @Override
    protected javax.swing.plaf.basic.ComboPopup createPopup() {
        return new RetroComboPopup(comboBox);
    }

    @Override
    protected JButton createArrowButton() {
        JButton hidden = new JButton();
        hidden.setPreferredSize(new Dimension(0, 0));
        hidden.setMinimumSize(new Dimension(0, 0));
        hidden.setMaximumSize(new Dimension(0, 0));
        hidden.setBorder(null);
        hidden.setContentAreaFilled(false);
        hidden.setFocusable(false);
        hidden.setVisible(false);
        return hidden;
    }

    @Override
    public void paint(Graphics g, JComponent c) {
        // 完全自己绘制：亚克力底 + 选中文字。
        // 不调用 paintCurrentValue：BasicComboBoxUI 会先给 renderer 设 comboBox.getBackground()
        // （默认 #EEEEEE），某些 LAF 下就变成白块。
        int w = comboBox.getWidth();
        int h = comboBox.getHeight();
        paintAcrylic(g, new Rectangle(0, 0, w, h));
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        Object value = comboBox.getSelectedItem();
        String text = value == null ? "" : String.valueOf(value);
        java.awt.Insets in = comboBox.getInsets();
        g2.setFont(Theme.font(Font.PLAIN, 12.5f));
        java.awt.FontMetrics fm = g2.getFontMetrics();
        int x = in.left + 2;
        int y = (h - fm.getHeight()) / 2 + fm.getAscent();
        g2.setColor(new Color(255, 255, 255, 110));
        g2.drawString(text, x + 1, y + 1);
        g2.setColor(new Color(0x11, 0x18, 0x27));
        g2.drawString(text, x, y);
        g2.dispose();
    }

    private void paintAcrylic(Graphics g, Rectangle bounds) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        // 真毛玻璃：把窗口背景的模糊版本裁到控件位置
        java.awt.Window window = SwingUtilities.getWindowAncestor(comboBox);
        if (window instanceof RetroFrame) {
            RetroFrame frame = (RetroFrame) window;
            java.awt.image.BufferedImage bg = frame.blurredBackground();
            if (bg != null) {
                java.awt.Point p = SwingUtilities.convertPoint(comboBox, bounds.x, bounds.y,
                        frame.getContentPane());
                int x1 = Math.max(0, Math.min(p.x, bg.getWidth() - 1));
                int y1 = Math.max(0, Math.min(p.y, bg.getHeight() - 1));
                int x2 = Math.min(bg.getWidth(), x1 + bounds.width);
                int y2 = Math.min(bg.getHeight(), y1 + bounds.height);
                if (x2 > x1 && y2 > y1) {
                    g2.drawImage(bg, bounds.x, bounds.y,
                            bounds.x + bounds.width, bounds.y + bounds.height,
                            x1, y1, x2, y2, null);
                }
            }
        }
        // 投影 + 白色玻璃
        g2.setColor(new Color(0, 0, 0, 32));
        g2.fillRect(bounds.x + 1, bounds.y + 2, bounds.width - 2, bounds.height - 2);
        g2.setColor(new Color(206, 220, 232, 70));
        g2.fillRect(bounds.x, bounds.y, bounds.width - 1, bounds.height - 2);
        // 文字所在的玻璃亮面（让选中版本名也落在毛玻璃上）
        g2.setPaint(new java.awt.GradientPaint(
                bounds.x, bounds.y + 2,
                new Color(228, 238, 246, 106),
                bounds.x, bounds.y + bounds.height - 5,
                new Color(198, 212, 226, 68)));
        g2.fillRect(bounds.x + 2, bounds.y + 2,
                Math.max(1, bounds.width - 5), Math.max(1, bounds.height - 6));
        // 顶部高光 + 直角白边
        g2.setColor(new Color(255, 255, 255, 170));
        g2.fillRect(bounds.x + 2, bounds.y + 2, Math.max(1, bounds.width - 5), 1);
        g2.setColor(new Color(255, 255, 255, 130));
        g2.drawRect(bounds.x, bounds.y, bounds.width - 1, bounds.height - 2);
        g2.setColor(new Color(70, 90, 110, 45));
        g2.drawLine(bounds.x + 1, bounds.y + bounds.height - 2,
                bounds.x + bounds.width - 2, bounds.y + bounds.height - 2);
        g2.dispose();
    }
}
