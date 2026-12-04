/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.ui;

import com.forgottenmelody.config.ConfigStore;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 界面缩放（HiDPI）。
 *
 * <p>Swing 在 Linux 上**不会**自动跟随桌面环境的缩放：默认 1.0，窗口在 2x 屏上只有一半大小。
 * 这里在 AWT 初始化之前决定 {@code sun.java2d.uiScale}：
 *
 * <ol>
 *   <li>命令行/JVM 已显式指定 {@code -Dsun.java2d.uiScale} → 尊重用户；</li>
 *   <li>设置页保存的 {@code ui_scale}（1 / 1.25 / 1.5 / 2）；</li>
 *   <li>自动：Windows 交给 JVM 自己按系统 DPI 缩放（见下），
 *       Linux/macOS 依次看 {@code GDK_SCALE} → {@code QT_SCALE_FACTOR} → {@code Xft.dpi}。</li>
 * </ol>
 *
 * <p><b>Windows 为什么要单独处理：</b>JDK 9+ 在 Windows 上会按系统 DPI 自动设置
 * {@code sun.java2d.uiScale}，我们**不能再按 GDK/QT/xrdb 猜一次**：那些环境变量在
 * Windows 上不存在，猜出来是 1，反而会把 JVM 已经算好的 1.5 覆盖成 1，
 * 结果是 150% 缩放下界面变成一半大小。所以 Windows 上默认什么都不设；
 * 只有用户在设置里显式选了缩放才覆盖。JDK 8 没有 {@code uiScale} 机制，
 * 高 DPI 靠 {@code sun.java2d.dpiaware}（默认开）+ EXE 清单里的 dpiAware 声明。</p>
 *
 * <p>必须在创建任何 AWT/Swing 组件之前调用，否则属性不会生效。
 */
public final class UiScale {

    private static final Pattern DPI = Pattern.compile("Xft\\.dpi:\\s*([0-9.]+)");

    private UiScale() {
    }

    /** 应用缩放设置；返回最终生效的缩放值（1.0 表示未设置）。 */
    public static double apply(ConfigStore config) {
        if (System.getProperty("sun.java2d.uiScale") != null) {
            return parse(System.getProperty("sun.java2d.uiScale"), 1);
        }
        String configured = config == null ? "" : config.getUiScale();
        boolean explicit = configured != null && !configured.trim().isEmpty()
                && !"auto".equalsIgnoreCase(configured);
        if (isWindows()) {
            double scale = explicit ? parse(configured, 1) : 1;
            if (jvmMajor() < 9) {
                // JDK 8：没有 uiScale，只能让 AWT 按真实 DPI 走（默认就是 true，
                // 显式写一次是为了兜住被人改过 dpiaware=false 的机器）。
                System.setProperty("sun.java2d.dpiaware", "true");
            } else if (explicit && scale > 0) {
                // JDK 9+：显式设置才覆盖，否则让 JVM 用系统 DPI（150% → 1.5）
                System.setProperty("sun.java2d.uiScale", trim(scale));
                System.setProperty("sun.java2d.uiScale.enabled", "true");
            }
            return scale;
        }
        double scale;
        if (explicit) {
            scale = parse(configured, 1);
        } else {
            scale = detect();
        }
        if (scale > 1.0) {
            System.setProperty("sun.java2d.uiScale", trim(scale));
            // JDK 在部分桌面环境下只有开启该开关才读取 Xft.dpi
            System.setProperty("sun.java2d.uiScale.enabled", "true");
        }
        return scale;
    }

    /** 是不是 Windows（缩放逻辑完全不同，不能共用一套探测）。 */
    static boolean isWindows() {
        String os = System.getProperty("os.name");
        return os != null && os.toLowerCase(java.util.Locale.ROOT).contains("win");
    }

    /** 运行中的 JVM 主版本：8 返回 8，11 及以后返回 11/17/21… */
    static int jvmMajor() {
        String spec = System.getProperty("java.specification.version", "8");
        try {
            if (spec.startsWith("1.")) {
                return Integer.parseInt(spec.substring(2));
            }
            int dot = spec.indexOf('.');
            return Integer.parseInt(dot < 0 ? spec : spec.substring(0, dot));
        } catch (RuntimeException e) {
            return 8;
        }
    }

    /** 自动探测桌面缩放；无法判断时返回 1。 */
    public static double detect() {
        if (isWindows()) {
            // Windows 由 JVM 按系统 DPI 处理（见类注释）；这里返回 1 表示「不需要我们设」，
            // 同时避免为了读 Xft.dpi 去启动一个根本不存在的 xrdb 进程。
            return 1;
        }
        double gdk = parse(System.getenv("GDK_SCALE"), 0);
        if (gdk >= 1) {
            // GDK_SCALE 只给整数倍
            double qt = parse(System.getenv("QT_SCALE_FACTOR"), 0);
            return qt >= 1 ? Math.max(gdk, qt) : gdk;
        }
        double qt = parse(System.getenv("QT_SCALE_FACTOR"), 0);
        if (qt >= 1) {
            return qt;
        }
        double dpi = xftDpi();
        if (dpi >= 110) {
            double scale = dpi / 96.0;
            // 吸附到 0.25 的倍数，避免 1.0417 这类奇怪比例
            return Math.round(scale * 4) / 4.0;
        }
        return 1;
    }

    /** 读取 X 资源里的 Xft.dpi（没有 xrdb 或读取失败时返回 0）。 */
    static double xftDpi() {
        Process process = null;
        try {
            process = new ProcessBuilder("xrdb", "-query").redirectErrorStream(true).start();
            StringBuilder out = new StringBuilder();
            BufferedReader reader = new BufferedReader(new InputStreamReader(
                    process.getInputStream(), "UTF-8"));
            try {
                String line;
                while ((line = reader.readLine()) != null) {
                    out.append(line).append('\n');
                }
            } finally {
                reader.close();
            }
            process.waitFor();
            Matcher m = DPI.matcher(out.toString());
            if (m.find()) {
                return parse(m.group(1), 0);
            }
        } catch (Exception ignored) {
            // 没有 xrdb：交给默认值。
        } finally {
            if (process != null) {
                process.destroy();
            }
        }
        return 0;
    }

    private static double parse(String text, double fallback) {
        if (text == null) {
            return fallback;
        }
        String value = text.trim();
        if (value.isEmpty()) {
            return fallback;
        }
        try {
            return Double.parseDouble(value);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static String trim(double scale) {
        return scale == Math.rint(scale) ? String.valueOf((int) scale)
                : String.valueOf(Math.round(scale * 100) / 100.0);
    }

    // ---------------------------------------------------------------- 屏幕适配

    /**
     * 可用的屏幕区域（已排除任务栏）。
     *
     * <p>Windows 上这一步很关键：1366×768 的笔记本常见 125%–150% 缩放，
     * 逻辑分辨率只有 1093×614 / 911×512，而对话框的最小尺寸是 960×570 之类，
     * 直接 {@code setLocationRelativeTo} 会把整个「下载」区域推到屏幕外，
     * 用户看到的现象就是「下载页面打不开」。
     */
    public static java.awt.Rectangle usableScreen(java.awt.Window window) {
        try {
            java.awt.GraphicsConfiguration gc = window == null ? null
                    : window.getGraphicsConfiguration();
            java.awt.Insets insets = java.awt.Toolkit.getDefaultToolkit().getScreenInsets(gc);
            java.awt.Rectangle bounds = gc == null
                    ? java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment()
                            .getMaximumWindowBounds()
                    : gc.getBounds();
            java.awt.Rectangle usable = new java.awt.Rectangle(
                    bounds.x + insets.left,
                    bounds.y + insets.top,
                    Math.max(1, bounds.width - insets.left - insets.right),
                    Math.max(1, bounds.height - insets.top - insets.bottom));
            if (usable.width < 200 || usable.height < 200) {
                return java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment()
                        .getMaximumWindowBounds();
            }
            return usable;
        } catch (Throwable ignored) {
            return java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment()
                    .getMaximumWindowBounds();
        }
    }

    /**
     * 把窗口夹进屏幕并居中：尺寸不超过可用区域，位置不越界。
     *
     * <p>屏幕比 {@code minWidth×minHeight} 还小时，最小尺寸也一起缩小，
     * 否则 Swing 会强行按最小尺寸显示，底部按钮再次跑到屏幕外。
     */
    public static void fitToScreen(java.awt.Window window, int minWidth, int minHeight) {
        if (window == null) {
            return;
        }
        java.awt.Rectangle usable = usableScreen(window);
        int maxWidth = Math.max(320, usable.width - 8);
        int maxHeight = Math.max(240, usable.height - 8);
        int width = Math.min(Math.max(window.getWidth(), minWidth), maxWidth);
        int height = Math.min(Math.max(window.getHeight(), minHeight), maxHeight);
        window.setMinimumSize(new java.awt.Dimension(Math.min(minWidth, maxWidth),
                Math.min(minHeight, maxHeight)));
        window.setSize(width, height);
        int x = usable.x + Math.max(0, (usable.width - width) / 2);
        int y = usable.y + Math.max(0, (usable.height - height) / 2);
        window.setLocation(x, y);
    }

    /** 供界面展示：当前建议的缩放（自动模式下显示探测结果）。 */
    public static String describe(ConfigStore config) {
        String configured = config == null ? "" : config.getUiScale();
        if (configured != null && !configured.trim().isEmpty()
                && !"auto".equalsIgnoreCase(configured)) {
            return configured + "×";
        }
        if (isWindows()) {
            return "跟随系统（Windows DPI）";
        }
        return trim(detect()) + "×（自动）";
    }
}
