/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.ui;

import javax.swing.BorderFactory;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.border.Border;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.LinearGradientPaint;
import java.awt.Paint;
import java.awt.RenderingHints;
import java.awt.geom.Point2D;
import java.awt.geom.RoundRectangle2D;

/**
 * 视觉主题：颜色、字体、圆角绘制等公共工具。
 *
 * <p>配色与「忘却的旋律启动器重制版」保持同一套语言：暖灰浅色控件面、
 * 陶土色强调色、半透明深色玻璃底栏。所有界面代码只从这里取色，便于统一调整。
 */
public final class Theme {

    /** 强调色（原版 #dd916b）。 */
    public static final Color ACCENT = new Color(0xDD, 0x91, 0x6B);
    public static final Color ACCENT_DARK = new Color(0xC2, 0x76, 0x51);
    public static final Color INK = new Color(0x2B, 0x29, 0x26);
    public static final Color SUB_INK = new Color(0x6B, 0x66, 0x60);
    public static final Color HAIRLINE = new Color(255, 255, 255, 60);
    public static final Color GLASS = new Color(16, 12, 14, 165);
    public static final Color GLASS_BORDER = new Color(255, 255, 255, 28);
    public static final Color STATUS_OK = new Color(0x7C, 0xCB, 0x6B);
    public static final Color STATUS_BUSY = new Color(0xE3, 0xB3, 0x4C);
    public static final Color STATUS_ERROR = new Color(0xE0, 0x6C, 0x5F);

    /**
     * 字体候选：从各平台常见中文字体一路退到逻辑字体。
     *
     * <p>「个别机器乱码」很多是没有装默认中文字体（尤其是精简版 Windows、
     * 只装 Noto 的 Linux 发行版），Swing 退回一个不含 CJK 字形的字体后就显示成方框。
     * 这里逐个用 {@code canDisplay('忘')} 验证，并把结果缓存下来。
     */
    private static final String[] FONT_FAMILIES = {
            "Microsoft YaHei UI", "Microsoft YaHei", "微软雅黑", "SimHei", "SimSun",
            "Microsoft JhengHei", "PingFang SC", "PingFang HK", "Hiragino Sans GB",
            "Noto Sans CJK SC", "Noto Sans CJK TC", "Noto Sans SC",
            "Source Han Sans SC", "Source Han Sans CN", "Source Han Sans",
            "WenQuanYi Micro Hei", "WenQuanYi Zen Hei", "Droid Sans Fallback",
            "AR PL UMing CN", "AR PL UKai CN", "SansSerif"};

    private static final String[] MONO_FAMILIES = {
            "Sarasa Mono SC", "Noto Sans Mono CJK SC", "Noto Sans Mono CJK",
            "Microsoft YaHei Mono", "Consolas", "DejaVu Sans Mono", "Monospaced"};

    private static volatile String baseFamily;
    private static volatile String monoFamily;

    private Theme() {
    }

    private static boolean canShowCjk(Font font) {
        return font != null && font.canDisplay('忘') && font.canDisplay('试')
                && font.canDisplay('（');
    }

    private static String resolveFamily(String[] families) {
        for (String family : families) {
            Font f = new Font(family, Font.PLAIN, 12);
            if (canShowCjk(f)) {
                return family;
            }
        }
        // 全部候选都不含中文字形：用逻辑字体交给系统做 fallback，
        // 并在控制台提示一次（不影响启动）。
        System.err.println("警告：没有找到包含中文字形的字体，界面可能显示为方框。"
                + "请安装 Noto Sans CJK / 微软雅黑 等中文字体。");
        return Font.SANS_SERIF;
    }

    public static Font font(int style, float size) {
        String family = baseFamily;
        if (family == null) {
            family = resolveFamily(FONT_FAMILIES);
            baseFamily = family;
        }
        return new Font(family, style, Math.round(size)).deriveFont(style, size);
    }

    /** 等宽字体（日志窗口用）：优先带中文字形的等宽字体。 */
    public static Font mono(float size) {
        String family = monoFamily;
        if (family == null) {
            family = resolveFamily(MONO_FAMILIES);
            monoFamily = family;
        }
        return new Font(family, Font.PLAIN, Math.round(size)).deriveFont(Font.PLAIN, size);
    }

    public static JLabel label(String text, float size, Color color) {
        JLabel l = new JLabel(text);
        l.setFont(font(Font.PLAIN, size));
        l.setForeground(color);
        return l;
    }

    public static JLabel label(String text, Font f, Color color) {
        JLabel l = new JLabel(text);
        l.setFont(f);
        l.setForeground(color);
        return l;
    }

    public static void antialias(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
    }

    /** 浅色控件面：自上而下由暖白渐到暖灰。 */
    public static Paint surface(int y, int height, boolean hover, boolean pressed) {
        Color top = new Color(0xF6, 0xF3, 0xEC);
        Color bottom = new Color(0xD5, 0xD0, 0xC7);
        if (hover) {
            top = new Color(0xFC, 0xF9, 0xF2);
            bottom = new Color(0xDE, 0xD8, 0xCE);
        }
        if (pressed) {
            top = new Color(0xE6, 0xE1, 0xD8);
            bottom = new Color(0xC9, 0xC3, 0xB9);
        }
        return new LinearGradientPaint(new Point2D.Float(0, y),
                new Point2D.Float(0, y + Math.max(1, height)),
                new float[]{0f, 1f}, new Color[]{top, bottom});
    }

    public static void fillRound(Graphics2D g, RoundRectangle2D shape, Paint paint) {
        g.setPaint(paint);
        g.fill(shape);
    }

    public static void strokeRound(Graphics2D g, RoundRectangle2D shape, Color color, float width) {
        g.setColor(color);
        g.setStroke(new java.awt.BasicStroke(width));
        g.draw(shape);
    }

    public static RoundRectangle2D rect(int x, int y, int w, int h, int arc) {
        return new RoundRectangle2D.Float(x, y, Math.max(1, w), Math.max(1, h), arc, arc);
    }

    /** 在控件下方画一层柔和投影，让浅色按钮从背景里“浮”起来。 */
    public static void shadow(Graphics2D g, int x, int y, int w, int h, int arc, int spread, int alpha) {
        for (int i = spread; i >= 1; i--) {
            int a = Math.max(0, alpha - (spread - i) * (alpha / Math.max(1, spread)));
            g.setColor(new Color(0, 0, 0, a));
            g.fillRoundRect(x - i, y + 1, w + i * 2, h + i, arc, arc);
        }
    }

    public static void styleCombo(JComboBox<?> combo) {
        combo.setFont(font(Font.PLAIN, 12f));
        combo.setForeground(INK);
        combo.setBackground(new Color(0xF1, 0xEE, 0xE7));
        combo.setOpaque(true);
        combo.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(new Color(0xB9, 0xB3, 0xAA)),
                BorderFactory.createEmptyBorder(1, 6, 1, 4)));
        combo.setFocusable(false);
    }

    public static Border padding(int top, int left, int bottom, int right) {
        return BorderFactory.createEmptyBorder(top, left, bottom, right);
    }

    public static void opaque(JComponent c, boolean opaque) {
        c.setOpaque(opaque);
    }

    public static String elide(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : text.substring(0, Math.max(0, max - 1)) + "…";
    }

    /** 生成头像：按名字散列出色调，逐像素画一个 8×8 的方块人。 */
    public static java.awt.image.BufferedImage avatar(String name, int size) {
        int hash = name == null ? 0 : name.hashCode();
        Color skin = new Color(0xE9, 0xC0, 0x9A);
        Color hair = new Color(0x3B, 0x2A, 0x20);
        Color shirt = new Color(0x4A, 0x7E, 0xB8);
        switch (Math.abs(hash) % 5) {
            case 1:
                skin = new Color(0xF2, 0xD3, 0xB3);
                hair = new Color(0x8A, 0x5A, 0x2B);
                break;
            case 2:
                skin = new Color(0xCB, 0x9E, 0x78);
                hair = new Color(0x24, 0x1C, 0x18);
                break;
            case 3:
                skin = new Color(0xA8, 0x7A, 0x56);
                hair = new Color(0x1A, 0x1A, 0x1A);
                break;
            case 4:
                skin = new Color(0xF0, 0xCF, 0xAA);
                hair = new Color(0xC8, 0xC2, 0xB4);
                break;
            default:
                break;
        }
        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(8, 8,
                java.awt.image.BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(hair);
        g.fillRect(0, 0, 8, 2);
        g.setColor(skin);
        g.fillRect(0, 2, 8, 5);
        g.setColor(hair);
        g.fillRect(0, 2, 1, 5);
        g.fillRect(7, 2, 1, 5);
        g.setColor(new Color(0x33, 0x33, 0x33));
        g.fillRect(2, 3, 1, 1);
        g.fillRect(5, 3, 1, 1);
        g.setColor(new Color(0x8A, 0x5B, 0x4A));
        g.fillRect(3, 5, 2, 1);
        g.setColor(shirt);
        g.fillRect(1, 7, 6, 1);
        g.dispose();
        if (size != 8) {
            java.awt.image.BufferedImage scaled = new java.awt.image.BufferedImage(size, size,
                    java.awt.image.BufferedImage.TYPE_INT_RGB);
            Graphics2D sg = scaled.createGraphics();
            sg.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                    RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            sg.drawImage(img, 0, 0, size, size, null);
            sg.dispose();
            return scaled;
        }
        return img;
    }

    /** 兼容 Java 8 的 Graphics2D 绘制入口（便于组件里减少样板代码）。 */
    public static Graphics2D create(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        antialias(g2);
        return g2;
    }
}
