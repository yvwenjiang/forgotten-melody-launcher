/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import com.forgottenmelody.Boot;

import javax.swing.SwingUtilities;
import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;
import java.awt.Window;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Windows（Wine / 真机）冒烟探针：通过 Boot 的打包类加载器反射实例化各「下载页面」，
 * 打印尺寸、位置与任何构造期异常。用于定位「部分 Windows 环境打不开下载页」。
 *
 * 用法：java -cp launcher.exe.jar;. WinProbe
 */
public final class WinProbe {

    private static ClassLoader loader;
    private static Object config;

    public static void main(String[] args) throws Exception {
        System.out.println("os=" + System.getProperty("os.name") + " java="
                + System.getProperty("java.version") + " home=" + System.getProperty("java.home"));
        Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment()
                .getMaximumWindowBounds();
        System.out.println("screen=" + screen.width + "x" + screen.height);
        System.out.println("headless=" + GraphicsEnvironment.isHeadless());
        System.out.println("laf=" + javax.swing.UIManager.getLookAndFeel().getClass().getName());
        // 与 Main.installLookAndFeel 一致：Windows Classic → Windows → 系统 L&F
        for (String className : new String[]{
                "com.sun.java.swing.plaf.windows.WindowsClassicLookAndFeel",
                "com.sun.java.swing.plaf.windows.WindowsLookAndFeel"}) {
            try {
                javax.swing.UIManager.setLookAndFeel(className);
                break;
            } catch (Throwable ignored) {
                // 下一个
            }
        }
        System.out.println("laf(applied)=" + javax.swing.UIManager.getLookAndFeel().getClass().getName());
        loader = Boot.loader();
        config = Class.forName("com.forgottenmelody.config.ConfigStore", true, loader)
                .getConstructor().newInstance();

        // 主窗口
        Class<?> mfClass = Class.forName("com.forgottenmelody.ui.MainFrame", true, loader);
        final Object mainFrame = mfClass.getConstructor().newInstance();
        onEdt(() -> mfClass.getMethod("setVisible", boolean.class).invoke(mainFrame, true));
        Thread.sleep(2500);
        Window owner = (Window) mainFrame;
        System.out.println("mainFrame size=" + owner.getWidth() + "x" + owner.getHeight()
                + " showing=" + owner.isShowing() + " loc=" + owner.getLocationOnScreen());

        // 1) 版本管理 / 下载版本
        probe("VersionsDialog(版本管理)", new Call() {
            @Override
            public Object make(Window owner) throws Exception {
                Class<?> cfg = Class.forName("com.forgottenmelody.config.ConfigStore", true, loader);
                Class<?> acc = Class.forName("com.forgottenmelody.auth.AccountStore", true, loader);
                Object accounts = acc.getConstructor().newInstance();
                return Class.forName("com.forgottenmelody.ui.VersionsDialog", true, loader)
                        .getConstructor(Window.class, cfg, java.io.File.class, acc)
                        .newInstance(owner, config, new java.io.File("C:\\probe-mc"), accounts);
            }
        }, owner);

        // 2) 下载工具
        probe("DownloadDialog(下载工具)", new Call() {
            @Override
            public Object make(Window owner) throws Exception {
                Class<?> cfg = Class.forName("com.forgottenmelody.config.ConfigStore", true, loader);
                return Class.forName("com.forgottenmelody.ui.DownloadDialog", true, loader)
                        .getConstructor(Window.class, cfg).newInstance(owner, config);
            }
        }, owner);

        // 3) 模组和整合包（下载模组 / 材质 / 光影 / 整合包 / 收藏）
        probe("ModsDialog(模组和整合包)", new Call() {
            @Override
            public Object make(Window owner) throws Exception {
                Class<?> cfg = Class.forName("com.forgottenmelody.config.ConfigStore", true, loader);
                return Class.forName("com.forgottenmelody.ui.ModsDialog", true, loader)
                        .getConstructor(Window.class, cfg, java.io.File.class, String.class,
                                java.io.File.class)
                        .newInstance(owner, config, new java.io.File("C:\\probe-mc"), "1.20.1",
                                null);
            }
        }, owner);

        // 4) 2014 界面 + 「更新及下载」页
        try {
            Class<?> retroClass = Class.forName("com.forgottenmelody.ui.RetroFrame", true, loader);
            final Object retro = retroClass.getConstructor(mfClass).newInstance(mainFrame);
            onEdt(() -> retroClass.getMethod("setVisible", boolean.class).invoke(retro, true));
            Thread.sleep(2500);
            Window retroWindow = (Window) retro;
            System.out.println("[OK] RetroFrame size=" + retroWindow.getWidth() + "x"
                    + retroWindow.getHeight() + " loc=" + retroWindow.getLocationOnScreen());
            Method show = retroClass.getDeclaredMethod("showDownloads");
            show.setAccessible(true);
            onEdt(() -> show.invoke(retro));
            Thread.sleep(1500);
            System.out.println("[OK] 2014 更新及下载页已打开");
            // 卡片是否够得到：窗口比卡片小时应出现滚动面板
            javax.swing.JScrollPane scroll = find(retroWindow, javax.swing.JScrollPane.class);
            if (scroll != null) {
                java.awt.Dimension extent = scroll.getViewport().getExtentSize();
                java.awt.Dimension view = scroll.getViewport().getView().getPreferredSize();
                System.out.println("card reachable: viewport=" + extent.width + "x" + extent.height
                        + " cardArea=" + view.width + "x" + view.height
                        + " scrollable=" + (view.width > extent.width || view.height > extent.height));
            }
            onEdt(() -> retroClass.getMethod("setVisible", boolean.class).invoke(retro, false));
        } catch (Throwable t) {
            System.out.println("[FAIL] RetroFrame/showDownloads: " + chain(t));
        }
        System.exit(0);
    }

    static <T> T find(java.awt.Container c, Class<T> type) {
        for (java.awt.Component child : c.getComponents()) {
            if (type.isInstance(child)) {
                return type.cast(child);
            }
            if (child instanceof java.awt.Container) {
                T found = find((java.awt.Container) child, type);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    interface Call {
        Object make(Window owner) throws Exception;
    }

    private static void probe(String label, Call call, Window owner) {
        try {
            final Object dialog = call.make(owner);
            if (dialog instanceof javax.swing.JDialog) {
                final javax.swing.JDialog d = (javax.swing.JDialog) dialog;
                // 模态对话框会阻塞 EDT：改成非模态后真正显示一次，检查实际位置是否在屏幕内
                onEdt(() -> {
                    d.setModalityType(java.awt.Dialog.ModalityType.MODELESS);
                    d.setVisible(true);
                });
                Thread.sleep(900);
                Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment()
                        .getMaximumWindowBounds();
                java.awt.Point p = d.getLocation();
                boolean onScreen = p.x + d.getWidth() > screen.x
                        && p.y + d.getHeight() > screen.y
                        && p.x < screen.x + screen.width
                        && p.y < screen.y + screen.height;
                System.out.println("[OK] " + label + " size=" + d.getWidth() + "x" + d.getHeight()
                        + " loc=" + p + " screen=" + screen.width + "x" + screen.height
                        + " onScreen=" + onScreen + " fullyInside="
                        + (p.x >= screen.x && p.y >= screen.y
                        && p.x + d.getWidth() <= screen.x + screen.width
                        && p.y + d.getHeight() <= screen.y + screen.height));
                onEdt(() -> d.dispose());
            } else {
                System.out.println("[OK] " + label);
            }
        } catch (Throwable t) {
            System.out.println("[FAIL] " + label + ": " + chain(t));
        }
    }

    private static String chain(Throwable t) {
        StringBuilder sb = new StringBuilder();
        Throwable cur = t;
        int depth = 0;
        while (cur != null && depth < 6) {
            if (depth > 0) {
                sb.append(" <- ");
            }
            sb.append(cur.getClass().getName()).append(": ").append(cur.getMessage());
            StackTraceElement[] st = cur.getStackTrace();
            for (StackTraceElement e : st) {
                if (e.getClassName().startsWith("com.forgottenmelody")) {
                    sb.append(" @").append(e);
                    break;
                }
            }
            cur = cur.getCause();
            depth++;
        }
        return sb.toString();
    }

    interface Edt {
        void run() throws Exception;
    }

    private static void onEdt(final Edt body) throws Exception {
        final AtomicReference<Throwable> error = new AtomicReference<Throwable>();
        SwingUtilities.invokeAndWait(new Runnable() {
            @Override
            public void run() {
                try {
                    body.run();
                } catch (Throwable t) {
                    error.set(t);
                }
            }
        });
        if (error.get() != null) {
            throw new RuntimeException(error.get());
        }
    }

    private WinProbe() {
    }
}
