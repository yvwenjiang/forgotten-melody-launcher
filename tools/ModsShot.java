/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.ui.ModsDialog;
import com.forgottenmelody.ui.Skin;

import javax.imageio.ImageIO;
import javax.swing.JFrame;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.awt.image.BufferedImage;
import java.io.File;

/** 离屏渲染模组中心，用于检查列表布局/图片/简介。 */
public final class ModsShot {
    private static JTabbedPane findTabs(Container c) {
        for (Component child : c.getComponents()) {
            if (child instanceof JTabbedPane) {
                return (JTabbedPane) child;
            }
            if (child instanceof Container) {
                JTabbedPane found = findTabs((Container) child);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static boolean anyListFilled(Container c) {
        for (Component child : c.getComponents()) {
            if (child instanceof javax.swing.JList) {
                javax.swing.ListModel<?> model = ((javax.swing.JList<?>) child).getModel();
                if (model != null && model.getSize() > 0) {
                    return true;
                }
            }
            if (child instanceof Container && anyListFilled((Container) child)) {
                return true;
            }
        }
        return false;
    }

    public static void main(String[] args) throws Exception {
        Skin.installDefaults();
        final ConfigStore config = new ConfigStore();
        final String gameDir = args.length > 0 ? args[0] : "/tmp/ft/.minecraft";
        final String version = args.length > 1 ? args[1] : "1.20.1";
        final int tab = args.length > 2 ? Integer.parseInt(args[2]) : 1;
        final int w = args.length > 3 ? Integer.parseInt(args[3]) : 940;
        final int h = args.length > 4 ? Integer.parseInt(args[4]) : 760;
        final String out = args.length > 5 ? args[5] : "/tmp/dlg_mods_new.png";
        final ModsDialog[] dialog = new ModsDialog[1];
        final JFrame[] holder = new JFrame[1];
        SwingUtilities.invokeAndWait(new Runnable() {
            @Override
            public void run() {
                holder[0] = new JFrame();
                holder[0].setUndecorated(true);
                dialog[0] = new ModsDialog(holder[0], config, new File(gameDir), version, (File) null);
                dialog[0].pack();
                dialog[0].setSize(w, h);
                dialog[0].addNotify();
                dialog[0].validate();
            }
        });
        Thread.sleep(1500);
        SwingUtilities.invokeAndWait(new Runnable() {
            @Override
            public void run() {
                JTabbedPane tabs = findTabs(dialog[0].getContentPane());
                if (tabs != null) {
                    tabs.setSelectedIndex(tab);
                }
            }
        });
        // 等列表真正填充（网络波动时 12 秒可能不够），再多给图标 6 秒并强制重绘一次。
        for (int i = 0; i < 40; i++) {
            final boolean[] filled = new boolean[1];
            SwingUtilities.invokeAndWait(new Runnable() {
                @Override
                public void run() {
                    filled[0] = anyListFilled(dialog[0].getContentPane());
                }
            });
            if (filled[0]) {
                break;
            }
            Thread.sleep(1000);
        }
        SwingUtilities.invokeAndWait(new Runnable() {
            @Override
            public void run() {
                dialog[0].validate();
                dialog[0].repaint();
                dialog[0].getContentPane().validate();
            }
        });
        Thread.sleep(6000);
        SwingUtilities.invokeAndWait(new Runnable() {
            @Override
            public void run() {
                try {
                    dialog[0].validate();
                    BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
                    java.awt.Graphics2D g = img.createGraphics();
                    dialog[0].getContentPane().paint(g);
                    g.dispose();
                    ImageIO.write(img, "png", new File(out));
                    System.out.println("saved " + out + " " + w + "x" + h);
                } catch (Exception e) {
                    e.printStackTrace();
                }
                dialog[0].dispose();
                holder[0].dispose();
            }
        });
        System.exit(0);
    }
}
