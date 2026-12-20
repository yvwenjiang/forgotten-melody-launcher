/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import com.forgottenmelody.auth.AccountStore;
import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.ui.MainFrame;
import com.forgottenmelody.ui.RetroFrame;
import com.forgottenmelody.ui.Skin;

import javax.imageio.ImageIO;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLayeredPane;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.File;
import java.lang.reflect.Method;

/** 离屏渲染 2014 界面（含毛玻璃设置/下载卡片），用于验证布局。 */
public final class RetroShot {
    public static void main(String[] args) throws Exception {
        System.setProperty("user.home", args.length > 0 ? args[0] : System.getProperty("user.home"));
        Skin.installDefaults();
        final MainFrame[] modern = new MainFrame[1];
        final RetroFrame[] retro = new RetroFrame[1];
        SwingUtilities.invokeAndWait(() -> modern[0] = new MainFrame());
        Thread.sleep(2500);
        SwingUtilities.invokeAndWait(() -> retro[0] = new RetroFrame(modern[0]));
        Thread.sleep(1200);
        render(retro[0], args.length > 1 ? args[1] : "/tmp/retro_home.png");
        if (args.length > 1) {
            SwingUtilities.invokeAndWait(() -> {
                retro[0].dispose();
                modern[0].dispose();
            });
            System.exit(0);
        }

        SwingUtilities.invokeAndWait(() -> {
            try {
                Method m = RetroFrame.class.getDeclaredMethod("showSettings");
                m.setAccessible(true);
                m.invoke(retro[0]);
            } catch (Exception e) {
                e.printStackTrace();
            }
        });
        Thread.sleep(800);
        render(retro[0], "/tmp/retro_settings.png");

        SwingUtilities.invokeAndWait(() -> {
            try {
                Method hide = RetroFrame.class.getDeclaredMethod("hideOverlay");
                hide.setAccessible(true);
                hide.invoke(retro[0]);
                Method m = RetroFrame.class.getDeclaredMethod("showDownloads");
                m.setAccessible(true);
                m.invoke(retro[0]);
            } catch (Exception e) {
                e.printStackTrace();
            }
        });
        Thread.sleep(600);
        render(retro[0], "/tmp/retro_downloads.png");
        SwingUtilities.invokeAndWait(() -> {
            retro[0].dispose();
            modern[0].dispose();
        });
        System.exit(0);
    }

    static void render(JFrame frame, String path) throws Exception {
        final BufferedImage[] out = new BufferedImage[1];
        SwingUtilities.invokeAndWait(() -> {
            frame.pack();
            frame.setSize(1280, 720);
            frame.validate();
            frame.doLayout();
            BufferedImage img = new BufferedImage(1280, 720, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = img.createGraphics();
            frame.getContentPane().printAll(g);
            g.dispose();
            out[0] = img;
        });
        ImageIO.write(out[0], "png", new File(path));
        System.out.println(path + " " + out[0].getWidth() + "x" + out[0].getHeight());
    }
}
