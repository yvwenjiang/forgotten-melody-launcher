/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.ui;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListCellRenderer;
import javax.swing.UIManager;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;

/** 对话框内部的统一控件外观（浅色卡片风格）。 */
public final class Skin {

    public static final Color CARD = new Color(0xF7, 0xF5, 0xF0);
    public static final Color FIELD = new Color(0xFF, 0xFF, 0xFF);
    public static final Color LINE = new Color(0xD6, 0xD0, 0xC6);
    public static final Color TEXT = new Color(0x33, 0x30, 0x2C);
    public static final Color MUTED = new Color(0x74, 0x6E, 0x66);

    private Skin() {
    }

    /** 全局字体与少量默认色，保证对话框与主界面一致。 */
    public static void installDefaults() {
        UIManager.put("Label.font", Theme.font(Font.PLAIN, 12f));
        UIManager.put("Button.font", Theme.font(Font.BOLD, 12f));
        UIManager.put("TextField.font", Theme.font(Font.PLAIN, 12f));
        UIManager.put("TextArea.font", Theme.font(Font.PLAIN, 12f));
        UIManager.put("ComboBox.font", Theme.font(Font.PLAIN, 12f));
        UIManager.put("List.font", Theme.font(Font.PLAIN, 12f));
        UIManager.put("Table.font", Theme.font(Font.PLAIN, 12f));
        UIManager.put("Spinner.font", Theme.font(Font.PLAIN, 12f));
        UIManager.put("OptionPane.messageFont", Theme.font(Font.PLAIN, 12f));
        // 统一底色，避免 Swing 默认的淡蓝灰面板色与浅色卡片不协调。
        UIManager.put("Panel.background", CARD);
        UIManager.put("TabbedPane.background", CARD);
        UIManager.put("TabbedPane.selected", FIELD);
        UIManager.put("TabbedPane.contentAreaColor", CARD);
        UIManager.put("TabbedPane.highlight", LINE);
        UIManager.put("TabbedPane.shadow", LINE);
        UIManager.put("TabbedPane.darkShadow", LINE);
        UIManager.put("SplitPane.background", CARD);
        UIManager.put("SplitPane.dividerSize", 6);
        UIManager.put("ScrollPane.background", CARD);
        UIManager.put("Viewport.background", FIELD);
        UIManager.put("List.background", FIELD);
        UIManager.put("List.foreground", TEXT);
        UIManager.put("TextArea.background", FIELD);
        UIManager.put("CheckBox.background", CARD);
    }

    public static JButton button(String text, boolean accent) {
        return new SkinButton(text, accent);
    }

    public static JTextField field(String value) {
        JTextField f = new JTextField(value == null ? "" : value);
        f.setFont(Theme.font(Font.PLAIN, 12f));
        f.setForeground(TEXT);
        f.setBackground(FIELD);
        f.setCaretColor(TEXT);
        f.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(LINE),
                BorderFactory.createEmptyBorder(5, 8, 5, 8)));
        return f;
    }

    public static javax.swing.JPasswordField passwordField() {
        javax.swing.JPasswordField f = new javax.swing.JPasswordField();
        f.setFont(Theme.font(Font.PLAIN, 12f));
        f.setForeground(TEXT);
        f.setBackground(FIELD);
        f.setCaretColor(TEXT);
        f.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(LINE),
                BorderFactory.createEmptyBorder(5, 8, 5, 8)));
        return f;
    }

    public static JTextArea textArea(String value, boolean editable) {
        JTextArea area = new JTextArea(value == null ? "" : value);
        area.setEditable(editable);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setFont(Theme.font(Font.PLAIN, 12f));
        area.setForeground(TEXT);
        area.setBackground(FIELD);
        area.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
        return area;
    }

    public static JScrollPane scroll(JComponent view) {
        JScrollPane pane = new JScrollPane(view);
        pane.setBorder(BorderFactory.createLineBorder(LINE));
        pane.getViewport().setBackground(FIELD);
        return pane;
    }

    public static void styleCombo(JComboBox<?> combo) {
        Theme.styleCombo(combo);
        combo.setBackground(FIELD);
        combo.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(LINE),
                BorderFactory.createEmptyBorder(3, 8, 3, 4)));
    }

    public static void styleSpinner(JSpinner spinner) {
        spinner.setFont(Theme.font(Font.PLAIN, 12f));
        spinner.setBorder(BorderFactory.createLineBorder(LINE));
        ((JSpinner.DefaultEditor) spinner.getEditor()).getTextField()
                .setBackground(FIELD);
    }

    public static void styleList(JList<?> list) {
        list.setBackground(FIELD);
        list.setForeground(TEXT);
        list.setSelectionBackground(new Color(0xEF, 0xE2, 0xD8));
        list.setSelectionForeground(TEXT);
        list.setFixedCellHeight(30);
        list.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
    }

    public static void styleTable(JTable table) {
        table.setBackground(FIELD);
        table.setForeground(TEXT);
        table.setGridColor(new Color(0xE7, 0xE2, 0xDA));
        table.setRowHeight(24);
        table.getTableHeader().setFont(Theme.font(Font.BOLD, 11f));
        table.getTableHeader().setBackground(new Color(0xEF, 0xEB, 0xE4));
        table.getTableHeader().setForeground(TEXT);
        table.setFillsViewportHeight(true);
    }

    public static JPanel card() {
        JPanel p = new JPanel();
        p.setBackground(CARD);
        return p;
    }

    public static JLabel muted(String text, float size) {
        JLabel l = Theme.label(text, size, MUTED);
        return l;
    }

    public static JLabel strong(String text, float size) {
        JLabel l = Theme.label(text, Theme.font(Font.BOLD, size), TEXT);
        return l;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    public static ListCellRenderer renderer() {
        return new javax.swing.DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList list, Object value,
                                                          int index, boolean selected,
                                                          boolean cellHasFocus) {
                JLabel l = (JLabel) super.getListCellRendererComponent(list, value, index,
                        selected, cellHasFocus);
                l.setFont(Theme.font(Font.PLAIN, 12f));
                l.setBorder(BorderFactory.createEmptyBorder(0, 6, 0, 6));
                return l;
            }
        };
    }

    /** 圆角浅色按钮；accent 变体为强调色实心。 */
    private static final class SkinButton extends JButton {
        private final boolean accent;
        private boolean hover;

        SkinButton(String text, boolean accent) {
            super(text);
            this.accent = accent;
            setOpaque(false);
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setFont(Theme.font(Font.BOLD, 12f));
            setForeground(accent ? Color.WHITE : TEXT);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setMargin(new Insets(6, 14, 6, 14));
            addMouseListener(new java.awt.event.MouseAdapter() {
                @Override
                public void mouseEntered(java.awt.event.MouseEvent e) {
                    hover = true;
                    repaint();
                }

                @Override
                public void mouseExited(java.awt.event.MouseEvent e) {
                    hover = false;
                    repaint();
                }
            });
        }

        @Override
        public Dimension getPreferredSize() {
            Dimension d = super.getPreferredSize();
            return new Dimension(Math.max(76, d.width + 18), 32);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = Theme.create(g);
            int w = getWidth();
            int h = getHeight();
            if (!isEnabled()) {
                g2.setComposite(java.awt.AlphaComposite.SrcOver.derive(0.5f));
            }
            if (accent) {
                g2.setPaint(new java.awt.GradientPaint(0, 0,
                        hover ? new Color(0xEA, 0xA6, 0x80) : new Color(0xE2, 0x9A, 0x74),
                        0, h, new Color(0xC7, 0x7B, 0x56)));
                g2.fillRoundRect(0, 0, w, h, 8, 8);
                g2.setColor(new Color(255, 255, 255, 80));
            } else {
                g2.setColor(hover ? new Color(0xFF, 0xFF, 0xFF) : new Color(0xF2, 0xEF, 0xE8));
                g2.fillRoundRect(0, 0, w, h, 8, 8);
                g2.setColor(LINE);
            }
            g2.setStroke(new BasicStroke(1f));
            g2.drawRoundRect(0, 0, w - 1, h - 1, 8, 8);
            g2.setColor(getForeground());
            g2.setFont(getFont());
            int tx = (w - g2.getFontMetrics().stringWidth(getText())) / 2;
            int ty = (h - g2.getFontMetrics().getHeight()) / 2 + g2.getFontMetrics().getAscent();
            g2.drawString(getText(), tx, ty);
            g2.dispose();
        }
    }
}
