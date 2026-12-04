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

import javax.swing.*;
import java.awt.*;
import java.io.File;

/** 无界面断言：检查收藏列表与 Java 面板的行文本/按钮是否存在。 */
public final class UiTextDump {
    private static void walk(Component c, java.util.List<String> out) {
        if (c instanceof JLabel) {
            String t = ((JLabel) c).getText();
            if (t != null && !t.trim().isEmpty()) out.add("label: " + t);
        } else if (c instanceof AbstractButton) {
            String t = ((AbstractButton) c).getText();
            if (t != null && !t.trim().isEmpty()) out.add("button: " + t);
        } else if (c instanceof JList) {
            ListModel<?> m = ((JList<?>) c).getModel();
            out.add("list: " + (m == null ? "null" : m.getSize() + " items"));
            for (int i = 0; m != null && i < m.getSize(); i++) {
                out.add("  item: " + m.getElementAt(i));
            }
        }
        if (c instanceof Container) {
            for (Component child : ((Container) c).getComponents()) walk(child, out);
        }
    }

    private static JTabbedPane findTabs(Component c) {
        if (c instanceof JTabbedPane) return (JTabbedPane) c;
        if (c instanceof Container) {
            for (Component x : ((Container) c).getComponents()) {
                JTabbedPane r = findTabs(x);
                if (r != null) return r;
            }
        }
        return null;
    }

    public static void main(String[] args) throws Exception {
        Skin.installDefaults();
        final ConfigStore config = new ConfigStore();
        String[] slugs = {"sodium", "iris", "fabulously-optimized", "faithful-32x"};
        String[] types = {"mod", "shader", "modpack", "resourcepack"};
        for (int i = 0; i < slugs.length; i++) {
            Modrinth.Project p = new Modrinth.Project();
            p.slug = slugs[i];
            p.id = "id-" + slugs[i];
            p.title = "示例 " + slugs[i];
            p.description = "desc";
            Favorites.toggle(p, types[i]);
        }
        final JFrame holder = new JFrame();
        holder.setUndecorated(true);
        final ModsDialog[] mods = new ModsDialog[1];
        final JavaDialog[] jd = new JavaDialog[1];
        SwingUtilities.invokeAndWait(() -> {
            mods[0] = new ModsDialog(holder, config, new File("/tmp/ft/.minecraft"), "1.20.1", (File) null);
            mods[0].pack();
            mods[0].setSize(940, 760);
            mods[0].addNotify();
            JTabbedPane tabs = findTabs(mods[0].getContentPane());
            System.out.println("tabs=" + (tabs == null ? "null" : tabs.getTabCount()));
            if (tabs != null) tabs.setSelectedIndex(5);
            jd[0] = new JavaDialog(holder, config);
            jd[0].addNotify();
        });
        Thread.sleep(2500);
        java.util.List<String> modsText = new java.util.ArrayList<>();
        java.util.List<String> javaText = new java.util.ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            walk(mods[0].getContentPane(), modsText);
            walk(jd[0].getContentPane(), javaText);
        });
        System.out.println("=== 收藏页 ===");
        for (String s : modsText) if (s.startsWith("list") || s.startsWith("  item") || s.startsWith("button")) System.out.println(s);
        System.out.println("=== Java 面板 ===");
        for (String s : javaText) System.out.println(s);
        SwingUtilities.invokeAndWait(() -> { mods[0].dispose(); jd[0].dispose(); holder.dispose(); });
        System.exit(0);
    }
}
