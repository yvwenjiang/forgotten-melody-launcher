/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.ui;

import javax.swing.JButton;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

/** 透明扁平按钮：标题栏最小化/关闭、文字链、刷新小按钮。 */
public final class FlatButton extends JButton {

    private final Glyphs.Glyph glyph;
    private final boolean dangerHover;
    private boolean hover;

    public FlatButton(String text, Glyphs.Glyph glyph, boolean dangerHover) {
        super(text);
        this.glyph = glyph;
        this.dangerHover = dangerHover;
        setOpaque(false);
        setContentAreaFilled(false);
        setBorderPainted(false);
        setFocusPainted(false);
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        setFont(Theme.font(Font.BOLD, 12f));
        setForeground(new Color(0xE7, 0xE2, 0xDA));
        addMouseListener(new MouseAdapter() {
            @Override
            public void mouseEntered(MouseEvent e) {
                hover = true;
                repaint();
            }

            @Override
            public void mouseExited(MouseEvent e) {
                hover = false;
                repaint();
            }
        });
    }

    @Override
    public Dimension getPreferredSize() {
        if (glyph != null && (getText() == null || getText().isEmpty())) {
            return new Dimension(34, 28);
        }
        int w = getFontMetrics(getFont()).stringWidth(getText() == null ? "" : getText());
        return new Dimension(w + 18 + (glyph == null ? 0 : 20), 26);
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = Theme.create(g);
        int w = getWidth();
        int h = getHeight();
        if (hover) {
            g2.setColor(dangerHover ? new Color(0xC0, 0x4A, 0x3C, 190)
                    : new Color(255, 255, 255, 30));
            g2.fillRoundRect(0, 0, w, h, 7, 7);
        }
        Color fg = getForeground();
        if (hover && !dangerHover) {
            fg = Color.WHITE;
        }
        int textX = 0;
        if (glyph != null) {
            int size = 14;
            int ix = (getText() == null || getText().isEmpty()) ? (w - size) / 2 : 8;
            Graphics2D ig = Theme.create(g2);
            ig.translate(ix, (h - size) / 2);
            glyph.paint(ig, size, fg);
            ig.dispose();
            textX = ix + size + 6;
        }
        if (getText() != null && !getText().isEmpty()) {
            g2.setColor(fg);
            g2.setFont(getFont());
            int ty = (h - g2.getFontMetrics().getHeight()) / 2 + g2.getFontMetrics().getAscent();
            g2.drawString(getText(), textX, ty);
        }
        g2.dispose();
    }
}
