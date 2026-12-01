/*
 * 忘却的旋律启动器重制版 — Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
 * 全文见项目根目录 LICENSE；第三方组件与原版素材的版权说明见 NOTICE。
 *
 * 本程序不含任何担保，甚至不含适销性或特定用途适用性的默示担保。
 */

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

/**
 * 2014 界面的亚克力按钮。
 *
 * <p>底色为 {@code rgba(255,255,255,0.35)} 的半透明白，配 1px 白色描边与柔和投影，
 * 叠在全屏毛玻璃层上就是「整页覆盖毛玻璃」的观感；文字仍是深色 #111827。
 */
final class RetroButton extends JButton {

    /** 直角边框：2014 界面不使用圆角。 */
    private static final int ARC = 0;
    private static final Color TEXT = new Color(0x11, 0x18, 0x27);

    private boolean hover;
    private boolean down;

    RetroButton(String text, boolean big, float fontSize) {
        super(text);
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
        int w = getWidth();
        int h = getHeight();
        // 柔和投影，让半透明面板在亮背景上也有层次
        g2.setColor(new Color(0, 0, 0, 38));
        g2.fillRoundRect(1, 2, w - 2, h - 2, ARC, ARC);
        // 亚克力底：rgba(255,255,255,0.35)，悬停/按下略微加深
        int alpha = down ? 150 : hover ? 122 : 92;
        g2.setColor(new Color(255, 255, 255, alpha));
        g2.fillRoundRect(0, 0, w - 1, h - 2, ARC, ARC);
        // 顶部高光 + 白色描边
        g2.setColor(new Color(255, 255, 255, down ? 60 : 110));
        g2.drawRoundRect(0, 0, w - 1, h - 2, ARC, ARC);
        g2.dispose();
        super.paintComponent(g);
    }
}
