/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.ui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;

/** 界面用到的少量矢量图标（不依赖图片资源，任意缩放都清晰）。 */
public final class Glyphs {

    private Glyphs() {
    }

    public interface Glyph {
        void paint(Graphics2D g, int size, Color color);
    }

    public static final Glyph PLAY = new Glyph() {
        @Override
        public void paint(Graphics2D g, int size, Color color) {
            Path2D p = new Path2D.Float();
            p.moveTo(size * 0.30, size * 0.18);
            p.lineTo(size * 0.82, size * 0.50);
            p.lineTo(size * 0.30, size * 0.82);
            p.closePath();
            g.setColor(color);
            g.fill(p);
        }
    };

    /** 插件：一个 3×3 的方格（「扩展模块」的通用符号）。 */
    public static final Glyph GRID = new Glyph() {
        @Override
        public void paint(Graphics2D g, int size, Color color) {
            g.setColor(color);
            float cell = size * 0.22f;
            float gap = size * 0.10f;
            float start = size * 0.16f;
            for (int row = 0; row < 2; row++) {
                for (int column = 0; column < 2; column++) {
                    g.fill(new RoundRectangle2D.Float(start + column * (cell + gap),
                            start + row * (cell + gap), cell, cell,
                            size * 0.06f, size * 0.06f));
                }
            }
            g.setStroke(new BasicStroke(Math.max(1.2f, size * 0.07f)));
            g.draw(new RoundRectangle2D.Float(size * 0.14f, size * 0.14f,
                    size * 0.72f, size * 0.72f, size * 0.16f, size * 0.16f));
        }
    };

    public static final Glyph VERSIONS = new Glyph() {
        @Override
        public void paint(Graphics2D g, int size, Color color) {
            g.setColor(color);
            g.setStroke(new BasicStroke(Math.max(1.2f, size * 0.075f)));
            RoundRectangle2D back = new RoundRectangle2D.Float(size * 0.16f, size * 0.16f,
                    size * 0.58f, size * 0.58f, size * 0.18f, size * 0.18f);
            g.draw(back);
            RoundRectangle2D front = new RoundRectangle2D.Float(size * 0.30f, size * 0.30f,
                    size * 0.58f, size * 0.58f, size * 0.18f, size * 0.18f);
            g.draw(front);
        }
    };

    public static final Glyph SETTINGS = new Glyph() {
        @Override
        public void paint(Graphics2D g, int size, Color color) {
            g.setColor(color);
            g.setStroke(new BasicStroke(Math.max(1.2f, size * 0.075f),
                    BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            float x1 = size * 0.26f;
            float x2 = size * 0.74f;
            g.draw(new java.awt.geom.Line2D.Float(x1, size * 0.30f, x2, size * 0.30f));
            g.draw(new java.awt.geom.Line2D.Float(x1, size * 0.70f, x2, size * 0.70f));
            g.fill(new Ellipse2D.Float(size * 0.56f, size * 0.20f, size * 0.20f, size * 0.20f));
            g.fill(new Ellipse2D.Float(size * 0.24f, size * 0.60f, size * 0.20f, size * 0.20f));
        }
    };

    public static final Glyph ACCOUNT = new Glyph() {
        @Override
        public void paint(Graphics2D g, int size, Color color) {
            g.setColor(color);
            g.fill(new Ellipse2D.Float(size * 0.32f, size * 0.14f, size * 0.36f, size * 0.36f));
            Path2D body = new Path2D.Float();
            body.moveTo(size * 0.16, size * 0.88);
            body.curveTo(size * 0.16, size * 0.58, size * 0.84, size * 0.58, size * 0.84, size * 0.88);
            body.closePath();
            g.fill(body);
        }
    };

    public static final Glyph FOLDER = new Glyph() {
        @Override
        public void paint(Graphics2D g, int size, Color color) {
            g.setColor(color);
            Path2D p = new Path2D.Float();
            p.moveTo(size * 0.14, size * 0.30);
            p.lineTo(size * 0.42, size * 0.30);
            p.lineTo(size * 0.50, size * 0.40);
            p.lineTo(size * 0.86, size * 0.40);
            p.lineTo(size * 0.86, size * 0.78);
            p.lineTo(size * 0.14, size * 0.78);
            p.closePath();
            g.fill(p);
        }
    };

    public static final Glyph DOWNLOAD = new Glyph() {
        @Override
        public void paint(Graphics2D g, int size, Color color) {
            g.setColor(color);
            g.setStroke(new BasicStroke(Math.max(1.4f, size * 0.09f),
                    BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(new java.awt.geom.Line2D.Float(size * 0.5f, size * 0.16f,
                    size * 0.5f, size * 0.64f));
            Path2D arrow = new Path2D.Float();
            arrow.moveTo(size * 0.30, size * 0.46);
            arrow.lineTo(size * 0.50, size * 0.68);
            arrow.lineTo(size * 0.70, size * 0.46);
            g.draw(arrow);
            g.draw(new java.awt.geom.Line2D.Float(size * 0.22f, size * 0.84f,
                    size * 0.78f, size * 0.84f));
        }
    };

    public static final Glyph REFRESH = new Glyph() {
        @Override
        public void paint(Graphics2D g, int size, Color color) {
            g.setColor(color);
            g.setStroke(new BasicStroke(Math.max(1.3f, size * 0.085f),
                    BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            java.awt.geom.Arc2D arc = new java.awt.geom.Arc2D.Float(
                    size * 0.22f, size * 0.22f, size * 0.56f, size * 0.56f, 40f, 280f,
                    java.awt.geom.Arc2D.OPEN);
            g.draw(arc);
            Path2D head = new Path2D.Float();
            head.moveTo(size * 0.70, size * 0.10);
            head.lineTo(size * 0.84, size * 0.30);
            head.lineTo(size * 0.62, size * 0.32);
            head.closePath();
            g.fill(head);
        }
    };

    public static final Glyph MINIMIZE = new Glyph() {
        @Override
        public void paint(Graphics2D g, int size, Color color) {
            g.setColor(color);
            g.fillRect(Math.round(size * 0.30f), Math.round(size * 0.52f),
                    Math.round(size * 0.40f), Math.max(1, Math.round(size * 0.07f)));
        }
    };

    public static final Glyph CLOSE = new Glyph() {
        @Override
        public void paint(Graphics2D g, int size, Color color) {
            g.setColor(color);
            g.setStroke(new BasicStroke(Math.max(1.4f, size * 0.075f),
                    BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(new java.awt.geom.Line2D.Float(size * 0.32f, size * 0.32f,
                    size * 0.68f, size * 0.68f));
            g.draw(new java.awt.geom.Line2D.Float(size * 0.68f, size * 0.32f,
                    size * 0.32f, size * 0.68f));
        }
    };

    public static final Glyph PLUS = new Glyph() {
        @Override
        public void paint(Graphics2D g, int size, Color color) {
            g.setColor(color);
            g.setStroke(new BasicStroke(Math.max(1.4f, size * 0.09f),
                    BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(new java.awt.geom.Line2D.Float(size * 0.5f, size * 0.24f,
                    size * 0.5f, size * 0.76f));
            g.draw(new java.awt.geom.Line2D.Float(size * 0.24f, size * 0.5f,
                    size * 0.76f, size * 0.5f));
        }
    };

    public static Glyph dot(final Color color) {
        return new Glyph() {
            @Override
            public void paint(Graphics2D g, int size, Color ignored) {
                g.setColor(color);
                float d = size * 0.62f;
                g.fill(new Ellipse2D.Float((size - d) / 2f, (size - d) / 2f, d, d));
            }
        };
    }
}
