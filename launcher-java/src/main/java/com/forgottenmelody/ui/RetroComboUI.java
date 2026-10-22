package com.forgottenmelody.ui;

import javax.swing.JButton;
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

    private static final int ARC = 4;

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
    public void paintCurrentValueBackground(Graphics g, Rectangle bounds, boolean hasFocus) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setColor(new Color(0, 0, 0, 32));
        g2.fillRoundRect(bounds.x + 1, bounds.y + 2, bounds.width - 2, bounds.height - 2, ARC, ARC);
        g2.setColor(new Color(255, 255, 255, 89));
        g2.fillRoundRect(bounds.x, bounds.y, bounds.width - 1, bounds.height - 2, ARC, ARC);
        g2.setColor(new Color(255, 255, 255, 110));
        g2.drawRoundRect(bounds.x, bounds.y, bounds.width - 1, bounds.height - 2, ARC, ARC);
        g2.dispose();
    }
}
