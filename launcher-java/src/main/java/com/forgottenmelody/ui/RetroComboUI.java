package com.forgottenmelody.ui;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.SwingUtilities;
import javax.swing.plaf.basic.BasicComboBoxUI;
import java.awt.Color;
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
        // 自己掌控绘制：亚克力底面 + 文字，避免 BasicComboBoxUI 用默认背景盖掉。
        // 背景用组件尺寸（rectangleForCurrentValue 在首次布局前可能是 0 宽）。
        paintAcrylic(g, new Rectangle(0, 0, comboBox.getWidth(), comboBox.getHeight()));
        Rectangle bounds = rectangleForCurrentValue();
        if (bounds.width <= 2 || bounds.height <= 2) {
            bounds = new Rectangle(comboBox.getInsets().left, 1,
                    Math.max(1, comboBox.getWidth() - comboBox.getInsets().left - 4),
                    Math.max(1, comboBox.getHeight() - 3));
        }
        paintCurrentValue(g, bounds, comboBox.hasFocus());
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
        g2.setColor(new Color(255, 255, 255, 92));
        g2.fillRect(bounds.x, bounds.y, bounds.width - 1, bounds.height - 2);
        // 文字所在的玻璃亮面（让选中版本名也落在毛玻璃上）
        g2.setPaint(new java.awt.GradientPaint(
                bounds.x, bounds.y + 2,
                new Color(255, 255, 255, 150),
                bounds.x, bounds.y + bounds.height - 5,
                new Color(255, 255, 255, 92)));
        g2.fillRect(bounds.x + 2, bounds.y + 2,
                Math.max(1, bounds.width - 5), Math.max(1, bounds.height - 6));
        // 顶部高光 + 直角白边
        g2.setColor(new Color(255, 255, 255, 190));
        g2.fillRect(bounds.x + 2, bounds.y + 2, Math.max(1, bounds.width - 5), 1);
        g2.setColor(new Color(255, 255, 255, 140));
        g2.drawRect(bounds.x, bounds.y, bounds.width - 1, bounds.height - 2);
        g2.dispose();
    }
}
