/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.File;

/**
 * 生成 voxel-web 的品牌标记（logo.png / favicon.png）。
 *
 * <p>为什么需要这个工具：这两张图原本是<strong>原版「忘却的旋律」的图标副本</strong>
 * （与原版 {@code mclauncher.png} 逐字节相同）。网页界面会把它们当静态文件
 * 直接发给浏览器，无法像启动器内嵌资源那样封装，所以干脆换成自己画的标记——
 * 这样该模块里不再含任何第三方美术资源，可以纯 LGPL 分发。
 *
 * <p>画法：4 倍超采样后缩小，抗锯齿更干净；深蓝→墨绿渐变底 + 金色声波条，
 * 与界面主题（{@code Theme} 里的深色面板与琥珀色强调）一致。
 *
 * <p>用法：{@code java GenBrand <输出目录>}，会写 {@code logo.png} 与
 * {@code favicon.png}（内容相同，都是 64×64）。
 */
public final class GenBrand {

    private static final int SIZE = 64;
    private static final int SCALE = 4;

    public static void main(String[] args) throws Exception {
        File dir = new File(args.length > 0 ? args[0] : ".");
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new java.io.IOException("无法创建目录：" + dir);
        }
        BufferedImage image = render();
        File logo = new File(dir, "logo.png");
        File icon = new File(dir, "favicon.png");
        ImageIO.write(image, "png", logo);
        ImageIO.write(image, "png", icon);
        System.out.println("已生成 " + logo + " 与 " + icon + "（" + image.getWidth()
                + "×" + image.getHeight() + "）");
    }

    private static BufferedImage render() {
        int big = SIZE * SCALE;
        BufferedImage canvas = new BufferedImage(big, big, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = canvas.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);

        // 圆角底：深蓝 → 墨绿（和主界面的夜色背景同色系）
        float r = big * 0.22f;
        RoundRectangle2D plate = new RoundRectangle2D.Float(
                big * 0.03f, big * 0.03f, big * 0.94f, big * 0.94f, r, r);
        g.setPaint(new java.awt.GradientPaint(0, 0, new Color(0x14, 0x1E, 0x33),
                0, big, new Color(0x1B, 0x2C, 0x1C)));
        g.fill(plate);

        // 顶部一道高光，避免纯色发闷
        g.setPaint(new java.awt.GradientPaint(0, big * 0.03f, new Color(255, 255, 255, 46),
                0, big * 0.45f, new Color(255, 255, 255, 0)));
        g.fill(plate);

        // 金色描边
        g.setColor(new Color(0xD8, 0xB2, 0x6A, 190));
        g.setStroke(new BasicStroke(big * 0.018f));
        g.draw(new RoundRectangle2D.Float(
                big * 0.03f, big * 0.03f, big * 0.94f, big * 0.94f, r, r));

        // 声波：五根圆头竖条，中间高两边低
        float[] heights = {0.26f, 0.46f, 0.62f, 0.42f, 0.22f};
        float barWidth = big * 0.085f;
        float gap = big * 0.045f;
        float total = heights.length * barWidth + (heights.length - 1) * gap;
        float x = (big - total) / 2f;
        g.setStroke(new BasicStroke(barWidth, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        for (float h : heights) {
            float half = big * h / 2f;
            g.setColor(new Color(0xE2, 0xC0, 0x7C));
            g.draw(new java.awt.geom.Line2D.Float(
                    x + barWidth / 2f, big / 2f - half, x + barWidth / 2f, big / 2f + half));
            x += barWidth + gap;
        }
        g.dispose();

        // 超采样缩回目标尺寸
        BufferedImage small = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
        Graphics2D s = small.createGraphics();
        s.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        s.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        s.drawImage(canvas, 0, 0, SIZE, SIZE, null);
        s.dispose();
        return small;
    }
}
