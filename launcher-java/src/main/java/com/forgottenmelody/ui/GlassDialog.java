package com.forgottenmelody.ui;

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Container;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Window;
import java.awt.image.BufferedImage;

/**
 * 给普通对话框套一层「毛玻璃」：把所属窗口的内容截图 → 模糊 → 作为对话框背景，
 * 再在上面放半透明的白色卡片，于是设置/版本/账户等窗口也有了与 2014 界面一致的质感。
 *
 * <p>只做一次截图（打开时），不增加交互期开销；取不到父窗口时退化为普通浅色卡片。
 */
public final class GlassDialog {

    private GlassDialog() {
    }

    /** 在 {@code setContentPane(...)} 之后、{@code pack()} 之前调用。 */
    public static void wrap(final JDialog dialog) {
        Window owner = dialog.getOwner();
        BufferedImage blurred = null;
        if (owner != null && owner.isShowing() && owner.getWidth() > 0) {
            try {
                int w = owner.getWidth();
                int h = owner.getHeight();
                BufferedImage shot = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
                Graphics2D g = shot.createGraphics();
                if (owner instanceof javax.swing.JFrame) {
                    ((javax.swing.JFrame) owner).getContentPane().printAll(g);
                } else if (owner instanceof javax.swing.JDialog) {
                    ((javax.swing.JDialog) owner).getContentPane().printAll(g);
                }
                g.dispose();
                blurred = FrostedOverlay.blur(shot, w, h, 10);
            } catch (Throwable ignored) {
                blurred = null;
            }
        }
        final BufferedImage background = blurred;
        final Container content = dialog.getContentPane();
        if (content instanceof JComponent) {
            ((JComponent) content).setOpaque(false);
        }
        JPanel glass = new JPanel(new BorderLayout()) {
            @Override
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                        RenderingHints.VALUE_ANTIALIAS_ON);
                int w = getWidth();
                int h = getHeight();
                if (background != null) {
                    double scale = Math.max(w / (double) background.getWidth(),
                            h / (double) background.getHeight());
                    int dw = (int) Math.ceil(background.getWidth() * scale);
                    int dh = (int) Math.ceil(background.getHeight() * scale);
                    g2.drawImage(background, (w - dw) / 2, (h - dh) / 2, dw, dh, null);
                } else {
                    g2.setColor(Skin.CARD);
                    g2.fillRect(0, 0, w, h);
                }
                // 卡片主体：半透明白（能透出一点模糊背景）+ 细边
                java.awt.Insets in = getInsets();
                int cw = w - in.left - in.right;
                int ch = h - in.top - in.bottom;
                // 先铺一层薄纱，避免圆角处露出黑色/桌面
                g2.setColor(new Color(252, 250, 247, 150));
                g2.fillRect(in.left, in.top, cw, ch);
                g2.setColor(new Color(250, 248, 244, 205));
                g2.fillRoundRect(in.left, in.top, cw - 1, ch - 1, 10, 10);
                g2.setColor(new Color(255, 255, 255, 210));
                g2.drawRoundRect(in.left, in.top, cw - 1, ch - 1, 10, 10);
                g2.dispose();
            }
        };
        // 留出 8px 边缘，让模糊背景在卡片外圈露出来（毛玻璃边框）
        glass.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        glass.add(content, BorderLayout.CENTER);
        dialog.setContentPane(glass);
    }
}
