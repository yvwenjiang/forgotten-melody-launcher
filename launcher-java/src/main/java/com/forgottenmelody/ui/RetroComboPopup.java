package com.forgottenmelody.ui;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.ListCellRenderer;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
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

    private final RetroFrame frame;
    private final GlassRenderer renderer = new GlassRenderer();
    private float appear = 1f;
    private int baseX;
    private int baseY;

    RetroComboPopup(javax.swing.JComboBox<?> combo) {
        super(combo);
        Window window = SwingUtilities.getWindowAncestor(combo);
        frame = window instanceof RetroFrame ? (RetroFrame) window : null;

        setBorder(BorderFactory.createLineBorder(new Color(255, 255, 255, 210), 1));
        setOpaque(false);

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

    @Override
    protected javax.swing.JScrollPane createScroller() {
        javax.swing.JScrollPane sp = super.createScroller();
        sp.setOpaque(false);
        sp.setBorder(null);
        sp.getViewport().setOpaque(false);
        sp.getViewport().setScrollMode(javax.swing.JViewport.SIMPLE_SCROLL_MODE);
        return sp;
    }

    @Override
    public void show() {
        super.show();
        baseX = getX();
        baseY = getY();
        appear = 0f;
        final long start = System.currentTimeMillis();
        final Timer timer = new Timer(16, null);
        timer.addActionListener(e -> {
            float t = Math.min(1f, (System.currentTimeMillis() - start) / 150f);
            appear = t;
            setLocation(baseX, baseY + Math.round(8 * (1 - t)));
            repaint();
            if (t >= 1f) {
                ((Timer) e.getSource()).stop();
            }
        });
        timer.start();
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        int w = getWidth();
        int h = getHeight();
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
                        g2.drawImage(bg, 0, 0, x2 - x1, y2 - y1, x1, y1, x2, y2, null);
                    }
                } catch (Exception ignored) {
                    // 窗口尚未显示等：退化为纯色
                }
            }
        }
        g2.setColor(new Color(250, 252, 253, 110));
        g2.fillRect(0, 0, w, h);
        g2.setColor(new Color(255, 255, 255, 200));
        g2.drawRect(0, 0, w - 1, h - 1);
        // 展开过渡：从白色薄纱淡入
        if (appear < 1f) {
            g2.setColor(new Color(255, 255, 255, (int) (235 * (1 - appear))));
            g2.fillRect(0, 0, w, h);
        }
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
            int alpha = selected ? 200 : hovered ? 165 : 100;
            g2.setColor(new Color(255, 255, 255, alpha));
            g2.fillRect(2, 2, getWidth() - 4, getHeight() - 5);
            g2.setColor(new Color(255, 255, 255, selected ? 235 : 150));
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
