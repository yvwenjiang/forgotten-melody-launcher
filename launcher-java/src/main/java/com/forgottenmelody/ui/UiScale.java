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
 *   <li>自动：{@code GDK_SCALE} → {@code QT_SCALE_FACTOR} → {@code Xft.dpi}（xrdb）。</li>
 * </ol>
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
        double scale;
        if (configured != null && !configured.trim().isEmpty() && !"auto".equalsIgnoreCase(configured)) {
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

    /** 自动探测桌面缩放；无法判断时返回 1。 */
    public static double detect() {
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

    /** 供界面展示：当前建议的缩放（自动模式下显示探测结果）。 */
    public static String describe(ConfigStore config) {
        String configured = config == null ? "" : config.getUiScale();
        if (configured != null && !configured.trim().isEmpty()
                && !"auto".equalsIgnoreCase(configured)) {
            return configured + "×";
        }
        return trim(detect()) + "×（自动）";
    }
}
