/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.mc.Favorites;
import com.forgottenmelody.mc.Modrinth;
import com.forgottenmelody.ui.JavaDialog;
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

/** 离屏渲染「收藏」页与 Java 管理面板，检查新增界面不抛异常且布局正常。 */
public final class FavoritesShot {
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

    private static void shot(java.awt.Component w, int width, int height, String out) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try {
                w.validate();
                BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
                java.awt.Graphics2D g = img.createGraphics();
                w.paint(g);
                g.dispose();
                ImageIO.write(img, "png", new File(out));
                System.out.println("saved " + out);
            } catch (Exception e) {
                e.printStackTrace();
            }
        });
    }

    public static void main(String[] args) throws Exception {
        // 用独立 HOME，避免污染真实收藏（必须在任何 Paths/ConfigStore 之前设置）
        if (args.length > 0) {
            System.setProperty("user.home", args[0]);
        }
        Skin.installDefaults();
        final ConfigStore config = new ConfigStore();
        System.out.println("favorites root=" + com.forgottenmelody.mc.Paths.root());

        String[] slugs = {"sodium", "iris", "fabulously-optimized", "faithful-32x"};
        String[] types = {"mod", "shader", "modpack", "resourcepack"};
        // 每次先清空再写入，保证重复运行结果稳定（Favorites.toggle 第二次会取消收藏）
        for (Favorites.Item old : Favorites.all()) {
            Favorites.remove(old);
        }
        for (int i = 0; i < slugs.length; i++) {
            Modrinth.Project p = new Modrinth.Project();
            p.slug = slugs[i];
            p.id = "id-" + slugs[i];
            p.title = "示例项目 " + (i + 1) + " · " + slugs[i];
            p.description = "用于检查收藏列表两行文字是否被裁切（A quick brown fox jumps over the lazy dog）";
            p.iconUrl = "";
            p.downloads = 1234567L;
            Favorites.toggle(p, types[i]);
        }
        System.out.println("favorites count=" + Favorites.all().size());

        final JFrame holder = new JFrame();
        holder.setUndecorated(true);
        final ModsDialog[] mods = new ModsDialog[1];
        SwingUtilities.invokeAndWait(() -> {
            mods[0] = new ModsDialog(holder, config, new File("/tmp/ft/.minecraft"), "1.20.1", (File) null);
            mods[0].pack();
            mods[0].setSize(940, 760);
            mods[0].addNotify();
            mods[0].validate();
            JTabbedPane tabs = findTabs(mods[0].getContentPane());
            if (tabs != null) {
                tabs.setSelectedIndex(5);
                System.out.println("tabs=" + tabs.getTabCount());
            } else {
                System.out.println("TABS NOT FOUND");
            }
        });
        Thread.sleep(2500);
        shot(mods[0].getContentPane(), 940, 760, "/tmp/fav_tab.png");

        final JavaDialog[] jd = new JavaDialog[1];
        SwingUtilities.invokeAndWait(() -> {
            jd[0] = new JavaDialog(holder, config);
            jd[0].pack();
            jd[0].setSize(660, 560);
            jd[0].addNotify();
            jd[0].validate();
        });
        Thread.sleep(3000);
        shot(jd[0].getContentPane(), 660, 560, "/tmp/java_dialog.png");

        SwingUtilities.invokeAndWait(() -> {
            mods[0].dispose();
            jd[0].dispose();
            holder.dispose();
        });
        System.exit(0);
    }
}
