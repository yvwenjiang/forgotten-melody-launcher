package com.forgottenmelody.ui;

import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JWindow;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.image.BufferedImage;

/**
 * 局部界面切换动画：**只覆盖右下角操作区**，背景保持不动。
 *
 * <p>等价于 JavaFX 的 {@code FadeTransition}/{@code TranslateTransition}：
 * 旧按钮淡出并轻微右移、新按钮淡入并从左侧滑入，中间叠一层
 * {@code rgba(255,255,255,0.35)} 的亚克力面板。
 *
 * <p>动画结束（100%）后才通过 {@code onFinished} 回调弹确认框，
 * 对应 JavaFX 的 {@code transition.setOnFinished(...)}。
 */
final class ControlTransition {

    /** 操作区相对窗口的边距：右下角 40px，覆盖按钮 + 版本下拉。 */
    private static final int MARGIN = 40;
    private static final int AREA_W = 372;
    private static final int AREA_H = 214;

    private static final int DURATION = 640;
    private static final int FRAME_MS = 16;

    private ControlTransition() {
    }

    /** 计算操作区在窗口内的矩形（右下角）。 */
    static Rectangle controlRect(int width, int height) {
        int w = Math.min(AREA_W, Math.max(200, width - MARGIN * 2));
        int h = Math.min(AREA_H, Math.max(140, height - MARGIN * 2));
        return new Rectangle(Math.max(0, width - MARGIN - w), Math.max(0, height - MARGIN - h), w, h);
    }

    /**
     * 播放局部切换动画。
     *
     * @param from       旧窗口（保持可见直到动画中点）
     * @param to         新窗口（动画开始前已按旧窗口尺寸布局好，但不可见）
     * @param onFinished 动画完全结束后执行（用于弹确认框）
     */
    static void run(final JFrame from, final JFrame to, final Runnable onFinished) {
        final Rectangle bounds = from.getBounds();
        if (!from.isDisplayable()) {
            // 旧窗口若还没显示（例如从对话框里直接切换），也补一次离屏布局
            layoutOffscreen(from, bounds.width, bounds.height);
        }
        to.setBounds(bounds);
        layoutOffscreen(to, bounds.width, bounds.height);

        final Rectangle area = controlRect(bounds.width, bounds.height);
        final BufferedImage oldShot = crop(render(from), area);
        final BufferedImage newShot = crop(render(to), area);

        // 叠加窗口只覆盖右下角，避免影响背景
        final JWindow overlay = new JWindow();
        overlay.setBounds(bounds.x + area.x, bounds.y + area.y, area.width, area.height);
        final long start = System.currentTimeMillis();
        final boolean[] swapped = {false};

        JComponent painter = new JComponent() {
            @Override
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                        RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                        RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                double t = Math.min(1.0, (System.currentTimeMillis() - start) / (double) DURATION);
                int w = getWidth();
                int h = getHeight();
                g2.setColor(new Color(20, 26, 38));
                g2.fillRect(0, 0, w, h);

                if (t < 0.5) {
                    // 旧操作区：淡出 + 右移 + 轻微放大
                    double p = t / 0.5;
                    drawShot(g2, oldShot, w, h, (int) (24 * p), (float) (1 - p), 1.0 + 0.03 * p);
                } else {
                    // 新操作区：淡入 + 从左侧滑入 + 回弹到原大小
                    double p = (t - 0.5) / 0.5;
                    drawShot(g2, newShot, w, h, (int) (-24 * (1 - p)), (float) p,
                            0.97 + 0.03 * p);
                }
                double strength = Math.sin(Math.PI * t);
                // 亚克力面板：中间最浓，两端淡出
                g2.setColor(new Color(255, 255, 255, (int) Math.round(150 * strength)));
                g2.fillRoundRect(0, 0, w, h, 10, 10);
                g2.setColor(new Color(255, 255, 255, (int) Math.round(110 * strength)));
                g2.drawRoundRect(0, 0, w - 1, h - 1, 10, 10);
                // 一道扫光 + 年份角标，确保动画“看得见”
                int bandW = Math.max(24, w / 6);
                int bandX = (int) (-bandW + (w + bandW) * t);
                g2.setColor(new Color(255, 255, 255, (int) Math.round(90 * strength)));
                g2.fillRect(bandX, 0, bandW, h);
                String label = t < 0.5 ? "2014 ↔ 新版" : "2014";
                g2.setFont(Theme.font(java.awt.Font.BOLD, 12f));
                g2.setColor(new Color(0x11, 0x18, 0x27, (int) Math.round(220 * strength)));
                g2.drawString(label, 12, h - 12);
                g2.dispose();
            }
        };
        overlay.setContentPane(painter);
        overlay.setAlwaysOnTop(true);
        overlay.setVisible(true);

        final Timer timer = new Timer(FRAME_MS, null);
        timer.addActionListener(new ActionListener() {
            @Override
            public void actionPerformed(ActionEvent e) {
                double t = Math.min(1.0, (System.currentTimeMillis() - start) / (double) DURATION);
                if (!swapped[0] && t >= 0.5) {
                    swapped[0] = true;
                    // 动画中点交换窗口：此时操作区被叠加层遮住，背景仍是同一张图
                    from.setVisible(false);
                    to.setVisible(true);
                }
                painter.repaint();
                if (t >= 1.0) {
                    ((Timer) e.getSource()).stop();
                    overlay.setVisible(false);
                    overlay.dispose();
                    // 等一帧让新界面画完，再执行回调（弹窗不会抢在动画前面）
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            if (onFinished != null) {
                                onFinished.run();
                            }
                        }
                    });
                }
            }
        });
        timer.start();
    }

    private static void drawShot(Graphics2D g, BufferedImage shot, int w, int h, int dx,
                                 float alpha, double zoom) {
        if (shot == null) {
            return;
        }
        java.awt.Composite old = g.getComposite();
        g.setComposite(java.awt.AlphaComposite.getInstance(
                java.awt.AlphaComposite.SRC_OVER, Math.max(0f, Math.min(1f, alpha))));
        int dw = (int) Math.round(w * zoom);
        int dh = (int) Math.round(h * zoom);
        g.drawImage(shot, dx + (w - dw) / 2, (h - dh) / 2, dw, dh, null);
        g.setComposite(old);
    }

    /** 把窗口内容渲染成图片；不可见窗口也能画（先离屏布局）。 */
    private static BufferedImage render(JFrame frame) {
        int w = Math.max(1, frame.getWidth());
        int h = Math.max(1, frame.getHeight());
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        try {
            frame.getContentPane().printAll(g);
        } catch (Exception ignored) {
            // 渲染失败时退化为纯色，动画仍可完成。
        }
        g.dispose();
        return img;
    }

    private static BufferedImage crop(BufferedImage src, Rectangle area) {
        if (src == null) {
            return null;
        }
        int x = Math.max(0, Math.min(area.x, src.getWidth() - 1));
        int y = Math.max(0, Math.min(area.y, src.getHeight() - 1));
        int w = Math.max(1, Math.min(area.width, src.getWidth() - x));
        int h = Math.max(1, Math.min(area.height, src.getHeight() - y));
        return src.getSubimage(x, y, w, h);
    }

    /** 让不可见窗口完成布局，保证截图/首次显示时尺寸正确。 */
    static void layoutOffscreen(JFrame frame, int width, int height) {
        if (!frame.isDisplayable()) {
            // 让窗口拥有 peer（仍不可见），这样离屏截图才是真实内容而不是黑屏
            frame.addNotify();
        }
        frame.setSize(width, height);
        frame.getContentPane().setSize(width, height);
        frame.validate();
        frame.getContentPane().validate();
        frame.doLayout();
        frame.getContentPane().doLayout();
    }
}
