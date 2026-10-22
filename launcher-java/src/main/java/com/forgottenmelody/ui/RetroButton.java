package com.forgottenmelody.ui;

import javax.swing.JButton;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

/** 2014 界面的浅色圆角按钮（#F3F4F6 背景、#111827 文字）。 */
final class RetroButton extends JButton {

    private static final Color BG = new Color(0xF3, 0xF4, 0xF6);
    private static final Color BG_HOVER = new Color(0xE0, 0xE3, 0xE8);
    private static final Color BG_DOWN = new Color(0xCF, 0xD3, 0xD9);
    private static final Color TEXT = new Color(0x11, 0x18, 0x27);
    private static final int ARC = 4;

    private final boolean big;
    private boolean hover;
    private boolean down;

    RetroButton(String text, boolean big, float fontSize) {
        super(text);
        this.big = big;
        setFont(Theme.font(Font.BOLD, fontSize));
        setForeground(TEXT);
        setContentAreaFilled(false);
        setBorderPainted(false);
        setFocusPainted(false);
        setOpaque(false);
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        addMouseListener(new MouseAdapter() {
            @Override
            public void mouseEntered(MouseEvent e) {
                hover = true;
                repaint();
            }

            @Override
            public void mouseExited(MouseEvent e) {
                hover = false;
                down = false;
                repaint();
            }

            @Override
            public void mousePressed(MouseEvent e) {
                down = true;
                repaint();
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                down = false;
                repaint();
            }
        });
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setColor(down ? BG_DOWN : hover ? BG_HOVER : BG);
        g2.fillRoundRect(0, 0, getWidth() - 1, getHeight() - 1, ARC, ARC);
        g2.dispose();
        super.paintComponent(g);
    }
}
