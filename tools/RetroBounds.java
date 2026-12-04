/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import com.forgottenmelody.ui.*;
import javax.swing.*;
import java.awt.*;
import java.io.File;
import java.lang.reflect.Field;

public class RetroBounds {
    static Object field(Object o, String n) throws Exception {
        Class<?> c = o.getClass();
        while (c != null) { try { Field f = c.getDeclaredField(n); f.setAccessible(true); return f.get(o); } catch (NoSuchFieldException e) { c = c.getSuperclass(); } }
        throw new NoSuchFieldException(n);
    }
    public static void main(String[] a) throws Exception {
        System.setProperty("user.home", a[0]);
        Skin.installDefaults();
        final MainFrame[] modern = new MainFrame[1];
        final RetroFrame[] retro = new RetroFrame[1];
        SwingUtilities.invokeAndWait(() -> modern[0] = new MainFrame());
        Thread.sleep(2000);
        SwingUtilities.invokeAndWait(() -> retro[0] = new RetroFrame(modern[0]));
        Thread.sleep(800);
        SwingUtilities.invokeAndWait(() -> {
            retro[0].pack();
            retro[0].setSize(1280,720); retro[0].validate(); retro[0].doLayout();
            retro[0].getContentPane().setSize(1280, 720);
            retro[0].getContentPane().doLayout();
            for (String n : new String[]{"launchButton","versionCombo","watermark","frosted"}) {
                try {
                    Component c = (Component) field(retro[0], n);
                    Rectangle r = SwingUtilities.convertRectangle(c.getParent(), c.getBounds(), retro[0].getContentPane());
                    System.out.println(n + " " + r + " visible=" + c.isVisible());
                } catch (Exception e) { System.out.println(n + " ? " + e); }
            }
            try {
                java.lang.reflect.Method m = RetroFrame.class.getDeclaredMethod("showSettings");
                m.setAccessible(true); m.invoke(retro[0]);
            } catch (Exception e) { e.printStackTrace(); }
        });
        Thread.sleep(600);
        SwingUtilities.invokeAndWait(() -> {
            JComponent frosted = null;
            try { frosted = (JComponent) field(retro[0], "frosted"); } catch (Exception e) {}
            if (frosted != null) {
                frosted.revalidate();
                frosted.doLayout();
                if (frosted.getComponentCount() > 0) {
                    Component w = frosted.getComponent(0);
                    w.doLayout();
                    if (w instanceof Container && ((Container) w).getComponentCount() > 0) {
                        ((Container) w).getComponent(0).doLayout();
                        ((Container) w).getComponent(0).validate();
                    }
                }
            }
            retro[0].validate(); retro[0].doLayout();
            try { frosted = (JComponent) field(retro[0], "frosted"); } catch (Exception e) {}
            if (frosted != null) {
                System.out.println("frosted " + frosted.getBounds() + " visible=" + frosted.isVisible()
                        + " children=" + frosted.getComponentCount());
                if (frosted.getComponentCount() > 0) {
                    Component w = frosted.getComponent(0);
                    System.out.println(" wrapper " + w.getBounds());
                    if (w instanceof Container && ((Container) w).getComponentCount() > 0) {
                        System.out.println(" card " + ((Container) w).getComponent(0).getBounds());
                    }
                }
            }
        });
        System.exit(0);
    }
}
