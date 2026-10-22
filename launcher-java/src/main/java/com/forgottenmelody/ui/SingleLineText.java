package com.forgottenmelody.ui;

import javax.swing.JComponent;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Path2D;
import java.util.HashMap;
import java.util.Map;

/**
 * 单线条（骨架）字体：每个字用一条条折线绘制，而不是给字形描边。
 *
 * <p>2014 界面的「打开目录」使用它：白色细线 + 深色投影，笔画只有一根线宽。
 * 目前内置了界面用到的四个字（打 / 开 / 目 / 录），未知字符会跳过。
 */
final class SingleLineText extends JComponent {

    /** 每个字的折线（坐标归一化到 0–100，y 向下）。 */
    private static final Map<Character, float[][]> GLYPHS = new HashMap<Character, float[][]>();

    static {
        GLYPHS.put('打', new float[][]{
                {6, 30, 34, 30}, {20, 14, 20, 86}, {20, 86, 30, 79}, {20, 42, 12, 54},
                {44, 26, 92, 26}, {68, 26, 68, 86}, {68, 86, 78, 79}
        });
        GLYPHS.put('开', new float[][]{
                {14, 24, 86, 24}, {14, 46, 86, 46},
                {32, 24, 32, 84, 42, 77}, {68, 24, 68, 84, 78, 77}
        });
        GLYPHS.put('目', new float[][]{
                {20, 12, 80, 12, 80, 88, 20, 88, 20, 12},
                {20, 38, 80, 38}, {20, 63, 80, 63}
        });
        GLYPHS.put('录', new float[][]{
                {24, 12, 76, 12}, {76, 12, 76, 52}, {24, 52, 76, 52}, {30, 32, 70, 32},
                {50, 52, 50, 88}, {50, 64, 24, 84}, {50, 64, 76, 84},
                {36, 56, 30, 66}, {64, 56, 70, 66}
        });
    }

    private final String text;
    private final float height;
    private Runnable action;

    SingleLineText(String text, float height) {
        this.text = text;
        this.height = height;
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
        float size = Math.min(height, getHeight() - 2);
        float cell = size * 0.92f;
        float gap = size * 0.06f;
        float totalW = cell * text.length() + gap * (text.length() - 1);
        float x0 = getWidth() - totalW - 1;
        float y0 = (getHeight() - size) / 2f;
        float scale = size / 100f;
        float strokeW = Math.max(1.1f, size / 22f);

        Path2D.Float path = new Path2D.Float();
        for (int i = 0; i < text.length(); i++) {
            float[][] strokes = GLYPHS.get(text.charAt(i));
            if (strokes == null) {
                continue;
            }
            float ox = x0 + i * (cell + gap);
            for (float[] s : strokes) {
                path.moveTo(ox + s[0] * scale, y0 + s[1] * scale);
                for (int k = 2; k + 1 < s.length; k += 2) {
                    path.lineTo(ox + s[k] * scale, y0 + s[k + 1] * scale);
                }
            }
        }

        BasicStroke stroke = new BasicStroke(strokeW, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
        // 投影
        Graphics2D shadow = (Graphics2D) g2.create();
        shadow.translate(1.4, 1.4);
        shadow.setStroke(stroke);
        shadow.setColor(new Color(0, 0, 0, 170));
        shadow.draw(path);
        shadow.dispose();
        // 白色单线
        g2.setStroke(stroke);
        g2.setColor(Color.WHITE);
        g2.draw(path);
        g2.dispose();
    }
}
