/*
 * 忘却的旋律启动器重制版 — Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
 * 全文见项目根目录 LICENSE；第三方组件与原版素材的版权说明见 NOTICE。
 *
 * 本程序不含任何担保，甚至不含适销性或特定用途适用性的默示担保。
 */

import com.forgottenmelody.ui.MainFrame;
import com.forgottenmelody.ui.Skin;

import javax.imageio.ImageIO;
import javax.swing.SwingUtilities;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;

public final class UiShot3 {
    public static void main(String[] args) throws Exception {
        Skin.installDefaults();
        final MainFrame[] ref = new MainFrame[1];
        SwingUtilities.invokeAndWait(() -> ref[0] = new MainFrame());
        Thread.sleep(2500);
        final BufferedImage[] out = new BufferedImage[1];
        SwingUtilities.invokeAndWait(() -> {
            MainFrame f = ref[0];
            f.pack();
            f.setSize(945, 582);
            f.validate();
            f.doLayout();
            BufferedImage img = new BufferedImage(945, 582, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = img.createGraphics();
            f.getContentPane().printAll(g);
            g.dispose();
            out[0] = img;
            f.dispose();
        });
        ImageIO.write(out[0], "png", new File("/tmp/ui_v18.png"));
        System.out.println("rendered " + out[0].getWidth() + "x" + out[0].getHeight());
        System.exit(0);
    }
}
