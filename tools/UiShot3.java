/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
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
