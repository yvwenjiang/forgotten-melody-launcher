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
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

/**
 * 浅色玻璃质感按钮：可选一行主标题 + 一行说明 + 左侧图标。
 *
 * <p>与原版重制版界面一致的视觉：圆角、暖白到暖灰的渐变面、顶部细高光，
 * 悬浮时整体提亮；{@code accent} 变体使用陶土色强调面。
 */
public final class SurfaceButton extends JButton {

    private String title;
    private String subtitle;
    private final Glyphs.Glyph glyph;
    private final boolean accent;
    private final boolean compact;
    private final int arc = 10;

    private boolean hover;
    private boolean down;

    public SurfaceButton(String title, String subtitle, Glyphs.Glyph glyph, boolean accent) {
        this(title, subtitle, glyph, accent, false);
    }

    public SurfaceButton(String title, String subtitle, Glyphs.Glyph glyph, boolean accent,
                         boolean compact) {
        super(title);
        this.title = title;
        this.subtitle = subtitle;
        this.glyph = glyph;
        this.accent = accent;
        this.compact = compact;
        setOpaque(false);
        setContentAreaFilled(false);
        setBorderPainted(false);
        setFocusPainted(false);
        setRolloverEnabled(true);
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        setFont(Theme.font(Font.BOLD, compact ? 12f : 20f));
        setForeground(accent ? Color.WHITE : Theme.INK);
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
    public Dimension getPreferredSize() {
        if (compact) {
            int w = subtitle == null || subtitle.isEmpty() ? 118 : 150;
            return new Dimension(w, 36);
        }
        return new Dimension(322, 74);
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = Theme.create(g);
        int w = getWidth();
        int h = getHeight();
        Rectangle r = new Rectangle(0, 0, w, h);
        java.awt.Paint paint;
        Color border;
        Color ink;
        Color sub;
        if (accent) {
            paint = Theme.surface(0, h, false, false);
            paint = new java.awt.GradientPaint(0, 0, new Color(0xE2, 0x9A, 0x74),
                    0, h, new Color(0xC7, 0x7B, 0x56));
            if (hover) {
                paint = new java.awt.GradientPaint(0, 0, new Color(0xEA, 0xA6, 0x80),
                        0, h, new Color(0xD0, 0x85, 0x5F));
            }
            border = new Color(255, 255, 255, 90);
            ink = Color.WHITE;
            sub = new Color(255, 255, 255, 190);
        } else {
            paint = Theme.surface(0, h, hover, down);
            border = new Color(255, 255, 255, 120);
            ink = Theme.INK;
            sub = Theme.SUB_INK;
        }
        if (!isEnabled()) {
            g2.setComposite(java.awt.AlphaComposite.SrcOver.derive(0.55f));
        }
        Theme.shadow(g2, 0, 0, w, h, arc, 4, accent ? 26 : 34);
        Theme.fillRound(g2, Theme.rect(0, 0, w, h, arc), paint);
        Theme.strokeRound(g2, Theme.rect(0, 0, w, h, arc), border, 1f);
        // 顶部高光
        g2.setColor(new Color(255, 255, 255, accent ? 40 : 70));
        g2.fillRoundRect(1, 1, w - 2, Math.max(2, h / 2), arc, arc);

        int iconSize = compact ? 16 : 26;
        int iconX = compact ? 10 : 20;
        int centerY = h / 2;
        if (glyph != null) {
            java.awt.Graphics2D ig = Theme.create(g2);
            ig.translate(iconX, centerY - iconSize / 2);
            glyph.paint(ig, iconSize, accent ? Color.WHITE : ink);
            ig.dispose();
        }
        g2.setColor(ink);
        if (compact) {
            g2.setFont(Theme.font(Font.BOLD, 12f));
            int textX = iconX + iconSize + 8;
            g2.drawString(title, textX, centerY - 1);
            if (subtitle != null && !subtitle.isEmpty()) {
                g2.setColor(sub);
                g2.setFont(Theme.font(Font.PLAIN, 9.5f));
                g2.drawString(Theme.elide(subtitle, 20), textX, centerY + 11);
            }
        } else {
            Font tf = Theme.font(Font.BOLD, 21f);
            g2.setFont(tf);
            int textX = iconX + iconSize + 16;
            int baseY = subtitle == null || subtitle.isEmpty()
                    ? centerY + g2.getFontMetrics().getAscent() / 2 - 2
                    : centerY - 2;
            g2.drawString(title, textX, baseY);
            if (subtitle != null && !subtitle.isEmpty()) {
                g2.setColor(sub);
                g2.setFont(Theme.font(Font.PLAIN, 10.5f));
                g2.drawString(Theme.elide(subtitle, 40), textX + 1, baseY + 18);
            }
        }
        g2.dispose();
    }

    /** 更新副标题（例如当前账号/版本、已安装数量）。 */
    public void setHint(String hint) {
        this.subtitle = hint;
        repaint();
    }

    /** 更新主标题。 */
    public void setTitle(String value) {
        this.title = value;
        repaint();
    }

    /** 仅供无障碍与测试：返回未被裁切的自定义提示。 */
    @Override
    public String getToolTipText(MouseEvent event) {
        if (subtitle == null || subtitle.isEmpty()) {
            return title;
        }
        return title + " — " + subtitle;
    }

    @Override
    public Point getToolTipLocation(MouseEvent event) {
        return null;
    }
}
