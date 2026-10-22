package com.forgottenmelody.ui;

import javax.swing.BorderFactory;
import javax.swing.JList;
import javax.swing.plaf.basic.BasicComboPopup;
import javax.swing.plaf.basic.ComboPopup;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;

/**
 * 版本下拉的弹出列表：与主界面一致的亚克力底面 + 直角白边，
 * 让列表里的文字也“落在毛玻璃上”。
 */
final class RetroComboPopup extends BasicComboPopup {

    private static final Color ACRYLIC = new Color(0xEE, 0xF3, 0xF6);
    private static final Color LINE = new Color(0xFF, 0xFF, 0xFF, 200);
    private static final Color TEXT = new Color(0x11, 0x18, 0x27);
    private static final Color SELECTED = new Color(0xC9, 0xD9, 0xE8);

    RetroComboPopup(javax.swing.JComboBox<?> combo) {
        super(combo);
        setBorder(BorderFactory.createLineBorder(LINE, 1));
        setOpaque(true);
        JList<?> list = getList();
        list.setOpaque(true);
        list.setBackground(ACRYLIC);
        list.setSelectionBackground(SELECTED);
        list.setSelectionForeground(TEXT);
        list.setForeground(TEXT);
        list.setFont(Theme.font(Font.PLAIN, 12.5f));
        list.setBorder(BorderFactory.createEmptyBorder(2, 4, 2, 4));
        list.setFixedCellHeight(26);
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        // 玻璃面：上亮下暗的极轻渐变
        g2.setPaint(new java.awt.GradientPaint(0, 0,
                new Color(255, 255, 255, 225),
                0, getHeight(), new Color(232, 238, 242)));
        g2.fillRect(0, 0, getWidth(), getHeight());
        g2.setColor(new Color(0, 0, 0, 34));
        g2.drawRect(0, 0, getWidth() - 1, getHeight() - 1);
        g2.dispose();
        super.paintComponent(g);
    }

    /** 供单元测试：确认弹出层是亚克力风格。 */
    static Color acrylicColor() {
        return ACRYLIC;
    }

    static ComboPopup create(javax.swing.JComboBox<?> combo) {
        return new RetroComboPopup(combo);
    }
}
