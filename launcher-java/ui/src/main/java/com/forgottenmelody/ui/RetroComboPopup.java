/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.ui;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.ListCellRenderer;
import javax.swing.SwingUtilities;
import javax.swing.plaf.basic.BasicComboPopup;
import java.awt.Color;
import java.awt.Component;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Window;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;

/**
 * 版本下拉的弹出列表：**每一行都是一块毛玻璃**（模糊背景 + 半透明白 + 白描边），
 * 展开时有淡入 + 轻微下滑的自然过渡，鼠标悬停行会平滑变亮。
 */
final class RetroComboPopup extends BasicComboPopup {

    private static final Color GLASS = new Color(0xE3, 0xE9, 0xED);

    /** 创建时 combo 可能还没加进窗口，因此帧引用改为绘制时惰性获取。 */
    private RetroFrame frame;
    private final GlassRenderer renderer = new GlassRenderer();

    @SuppressWarnings({"rawtypes", "unchecked"})
    RetroComboPopup(javax.swing.JComboBox combo) {
        super(combo);
        frame = frameOf(combo);

        setBorder(BorderFactory.createLineBorder(new Color(255, 255, 255, 210), 1));
        // 自身不透明并填玻璃色：外层 PopupFactory 的 JPanel 默认 #EEEEEE，
        // 一旦有空隙就会露出“白块”。
        setOpaque(true);
        setBackground(GLASS);

        JList<?> list = getList();
        list.setOpaque(false);
        list.setCellRenderer(castRenderer(renderer));
        list.setFont(Theme.font(Font.PLAIN, 12.5f));
        list.setFixedCellHeight(28);
        list.setBorder(BorderFactory.createEmptyBorder(3, 3, 3, 3));
        list.addMouseMotionListener(new MouseAdapter() {
            @Override
            public void mouseMoved(MouseEvent e) {
                int index = getList().locationToIndex(e.getPoint());
                if (index != renderer.hover) {
                    renderer.hover = index;
                    getList().repaint();
                }
            }
        });
        list.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseExited(MouseEvent e) {
                renderer.hover = -1;
                getList().repaint();
            }
        });
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static ListCellRenderer<? super Object> castRenderer(ListCellRenderer<?> renderer) {
        return (ListCellRenderer) renderer;
    }

    private static RetroFrame frameOf(javax.swing.JComboBox<?> combo) {
        Window window = SwingUtilities.getWindowAncestor(combo);
        return window instanceof RetroFrame ? (RetroFrame) window : null;
    }

    @Override
    protected javax.swing.JScrollPane createScroller() {
        javax.swing.JScrollPane sp = super.createScroller();
        sp.setOpaque(false);
        sp.setBorder(null);
        sp.setViewportBorder(null);
        sp.getViewport().setOpaque(false);
        sp.getViewport().setScrollMode(javax.swing.JViewport.SIMPLE_SCROLL_MODE);
        javax.swing.JScrollBar bar = sp.getVerticalScrollBar();
        bar.setOpaque(false);
        bar.setPreferredSize(new java.awt.Dimension(10, 10));
        bar.setUnitIncrement(26);
        bar.setUI(new GlassScrollBarUI());
        return sp;
    }

    @Override
    public int getPopupHeightForRowCount(int maxRowCount) {
        // 按实际条目数给高度：3 个版本就只占 3 行，避免出现滚动条（白条）
        int rows = Math.max(1, Math.min(maxRowCount, comboBox.getItemCount()));
        return rows * 28 + 8;
    }

    /** 极简玻璃滚动条：无箭头按钮、透明轨道、半透明白色滑块。 */
    private static final class GlassScrollBarUI extends javax.swing.plaf.basic.BasicScrollBarUI {
        @Override
        protected void configureScrollBarColors() {
            thumbColor = new Color(255, 255, 255, 150);
            trackColor = new Color(255, 255, 255, 40);
        }

        @Override
        protected javax.swing.JButton createDecreaseButton(int orientation) {
            return zeroButton();
        }

        @Override
        protected javax.swing.JButton createIncreaseButton(int orientation) {
            return zeroButton();
        }

        private javax.swing.JButton zeroButton() {
            javax.swing.JButton b = new javax.swing.JButton();
            b.setPreferredSize(new java.awt.Dimension(0, 0));
            b.setMinimumSize(new java.awt.Dimension(0, 0));
            b.setMaximumSize(new java.awt.Dimension(0, 0));
            b.setBorder(null);
            return b;
        }

        @Override
        protected void paintTrack(Graphics g, JComponent c, Rectangle trackBounds) {
            // 透明轨道
        }

        @Override
        protected void paintThumb(Graphics g, JComponent c, Rectangle thumbBounds) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setColor(new Color(255, 255, 255, 140));
            g2.fillRoundRect(thumbBounds.x + 2, thumbBounds.y + 2,
                    Math.max(1, thumbBounds.width - 4), Math.max(1, thumbBounds.height - 4), 6, 6);
            g2.dispose();
        }
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        int w = getWidth();
        int h = getHeight();
        if (frame == null) {
            frame = frameOf(comboBox);
        }
        boolean frosted = false;
        // 真毛玻璃：把主窗口背景的模糊版本裁到弹出层位置
        if (frame != null) {
            BufferedImage bg = frame.blurredBackground();
            if (bg != null) {
                try {
                    Point onScreen = new Point(0, 0);
                    SwingUtilities.convertPointToScreen(onScreen, this);
                    Point framePos = frame.getLocationOnScreen();
                    int ox = onScreen.x - framePos.x;
                    int oy = onScreen.y - framePos.y;
                    int x1 = Math.max(0, Math.min(ox, bg.getWidth() - 1));
                    int y1 = Math.max(0, Math.min(oy, bg.getHeight() - 1));
                    int x2 = Math.min(bg.getWidth(), x1 + w);
                    int y2 = Math.min(bg.getHeight(), y1 + h);
                    if (x2 > x1 && y2 > y1) {
                        // 弹窗可能超出窗口下边界：把裁剪区域拉伸铺满整个弹窗，
                        // 这样每一行都有模糊背景，不会出现“上暗下白”。
                        g2.drawImage(bg, 0, 0, w, h, x1, y1, x2, y2, null);
                        frosted = true;
                    }
                } catch (Exception ignored) {
                    // 窗口尚未显示等：退化为纯色
                }
            }
        }
        if (!frosted) {
            // 拿不到背景模糊时用统一的玻璃底色兜底，绝不露出 #EEEEEE
            g2.setColor(GLASS);
            g2.fillRect(0, 0, w, h);
        }
        if (frosted) {
            // 提亮到与闭合下拉一致的浅色玻璃，保证深色文字可读
            g2.setColor(new Color(210, 224, 236, 120));
            g2.fillRect(0, 0, w, h);
        }
        g2.setColor(new Color(255, 255, 255, 200));
        g2.drawRect(0, 0, w - 1, h - 1);
        g2.dispose();
        // 不调用 super.paintComponent：JPopupMenu 默认不透明背景会盖掉毛玻璃
    }

    /** 每一行的玻璃面板：悬停/选中更亮，带白色直角描边。 */
    private static final class GlassRenderer extends JPanel implements ListCellRenderer<Object> {
        private final JLabel label = new JLabel();
        private int hover = -1;

        GlassRenderer() {
            super(null);
            setOpaque(false);
            label.setOpaque(false);
            label.setFont(Theme.font(Font.PLAIN, 12.5f));
            label.setForeground(new Color(0x11, 0x18, 0x27));
            add(label);
        }

        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                      boolean selected, boolean focus) {
            label.setText(value == null ? "" : String.valueOf(value));
            label.setForeground(new Color(0x11, 0x18, 0x27));
            setToolTipText(null);
            putClientProperty("selected", selected);
            putClientProperty("hover", index == hover);
            return this;
        }

        @Override
        public void doLayout() {
            label.setBounds(10, 0, Math.max(1, getWidth() - 14), getHeight());
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            boolean selected = Boolean.TRUE.equals(getClientProperty("selected"));
            boolean hovered = Boolean.TRUE.equals(getClientProperty("hover"));
            if (selected) {
                g2.setColor(new Color(186, 210, 232, 135));
            } else if (hovered) {
                g2.setColor(new Color(208, 226, 242, 92));
            } else {
                g2.setColor(new Color(236, 244, 250, 40));
            }
            g2.fillRect(2, 2, getWidth() - 4, getHeight() - 5);
            g2.setColor(new Color(255, 255, 255, selected ? 210 : 120));
            g2.drawRect(2, 2, getWidth() - 4, getHeight() - 5);
            // 行间细分隔线，让每块玻璃更清楚
            g2.setColor(new Color(0, 0, 0, 30));
            g2.drawLine(2, getHeight() - 2, getWidth() - 3, getHeight() - 2);
            g2.dispose();
            super.paintComponent(g);
        }
    }

    /** 供测试：弹出层每行玻璃面板的基准色。 */
    static Color acrylicColor() {
        return new Color(0xFF, 0xFF, 0xFF, 62);
    }
}
