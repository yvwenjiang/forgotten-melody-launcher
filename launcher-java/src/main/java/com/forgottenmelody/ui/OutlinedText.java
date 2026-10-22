package com.forgottenmelody.ui;

import javax.swing.JComponent;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.font.FontRenderContext;
import java.awt.font.GlyphVector;
import java.awt.geom.AffineTransform;

/**
 * 「线条字体」文本：只描边不填充（空心字），带一层深色投影。
 *
 * <p>用于 2014 界面的「打开目录」——在亮背景上也清晰，又符合老界面的线条感。
 */
final class OutlinedText extends JComponent {

    private final String text;
    private final float size;
    private final Color stroke;
    private Runnable action;

    OutlinedText(String text, float size, Color stroke) {
        this.text = text;
        this.size = size;
        this.stroke = stroke;
        setOpaque(false);
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (action != null) {
                    action.run();
                }
            }
        });
    }

    void setAction(Runnable action) {
        this.action = action;
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        Font font = Theme.font(Font.BOLD, size);
        FontRenderContext frc = g2.getFontRenderContext();
        GlyphVector gv = font.createGlyphVector(frc, text);
        java.awt.geom.Rectangle2D bounds = gv.getVisualBounds();
        // 右对齐
        double x = getWidth() - bounds.getWidth() - 1;
        double y = (getHeight() - bounds.getHeight()) / 2 - bounds.getY();

        // 投影（先画偏移的实心笔画，再画空心字）
        AffineTransform tx = AffineTransform.getTranslateInstance(x + 1.5, y + 1.5);
        java.awt.Shape shadow = gv.getOutline();
        shadow = tx.createTransformedShape(shadow);
        g2.setColor(new Color(0, 0, 0, 170));
        g2.setStroke(new BasicStroke(2.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g2.draw(shadow);

        // 白色空心字
        AffineTransform at = AffineTransform.getTranslateInstance(x, y);
        java.awt.Shape outline = at.createTransformedShape(gv.getOutline());
        g2.setColor(stroke);
        g2.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g2.draw(outline);
        g2.dispose();
    }
}
