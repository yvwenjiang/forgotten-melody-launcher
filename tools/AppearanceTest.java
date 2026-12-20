/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import com.forgottenmelody.mc.MinecraftLauncher;
import com.forgottenmelody.ui.MainFrame;
import com.forgottenmelody.ui.RetroFrame;

import javax.imageio.ImageIO;
import java.awt.GraphicsEnvironment;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.lang.reflect.Field;

public final class AppearanceTest {

    private static int failed = 0;

    private static void check(boolean ok, String label) {
        System.out.println((ok ? "  ✓ " : "  ✗ ") + label);
        if (!ok) {
            failed++;
        }
    }

    private static BufferedImage resource(String path) throws Exception {
        InputStream in = AppearanceTest.class.getResourceAsStream(path);
        if (in == null) {
            return null;
        }
        try {
            return ImageIO.read(in);
        } finally {
            in.close();
        }
    }

    private static String field(Object target, String name) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        Object value = f.get(target);
        return value == null ? "" : String.valueOf(value);
    }

    public static void main(String[] args) throws Exception {
        if (GraphicsEnvironment.isHeadless()) {
            System.out.println("  跳过：没有图形环境（isHeadless）");
            return;
        }
        MinecraftLauncher.setAutoReplaceSource(false);

        MainFrame modern = new MainFrame();
        String modernTitle = modern.getTitle();
        check(modernTitle.contains("未尽之弦"),
                "现代界面标题用新品牌名（" + modernTitle + "）");
        java.awt.Image modernIcon = modern.getIconImage();
        BufferedImage newArt = resource("/unfinished-strings.png");
        BufferedImage oldArt = resource("/mclauncher.png");
        check(modernIcon != null && newArt != null && size(modernIcon).equals(size(newArt)),
                "现代界面图标是新图标（" + (modernIcon == null ? "无" : size(modernIcon) + "）"));

        RetroFrame retro = new RetroFrame(modern);
        String retroTitle = retro.getTitle();
        check("MineCraft Launcher".equals(retroTitle), "2014 界面使用报告中的原版窗口标题（" + retroTitle + "）");
        java.awt.Image retroIcon = retro.getIconImage();
        check(sameImage(retroIcon, oldArt),
                "2014 界面图标是原版末影人头（" + (retroIcon == null ? "无" : size(retroIcon) + "）"));
        check(modernIcon != null && retroIcon != null && modernIcon != retroIcon,
                "两代界面图标不是同一张图");

        String markText = watermarkText(retro);
        check("MineCraft Launcher 5.31".equals(markText),
                "2014 角标使用原版文字，不附加重制版本号（" + markText + "）");

        if (java.awt.SystemTray.isSupported()) {
            javax.swing.SwingUtilities.invokeAndWait(() -> retro.setVisible(true));
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                boolean found = false;
                for (java.awt.TrayIcon icon : java.awt.SystemTray.getSystemTray().getTrayIcons()) {
                    if ("忘却的旋律启动器".equals(icon.getToolTip()) && sameImage(icon.getImage(), oldArt)) {
                        found = true;
                    }
                }
                check(found, "2014 系统托盘使用原版图标与名称");
                retro.dispose();
            });
            javax.swing.SwingUtilities.invokeAndWait(() ->
                    check(java.awt.SystemTray.getSystemTray().getTrayIcons().length == 0,
                            "关闭 2014 窗口后移除托盘图标"));
        } else {
            System.out.println("  跳过系统托盘断言：当前图形环境不支持");
            retro.dispose();
        }
        pluginScan(modern);
        modern.dispose();
        System.out.println(failed == 0 ? "\n结果：全部通过 ✓" : "\n结果：失败 " + failed + " 项");
        System.exit(failed == 0 ? 0 : 1);
    }

    private static void pluginScan(MainFrame owner) throws Exception {
        java.nio.file.Path root = java.nio.file.Files.createTempDirectory("melody-plugin-scan-");
        com.forgottenmelody.config.ConfigStore config = new com.forgottenmelody.config.ConfigStore();
        config.setPluginDir(root.toString());
        config.setPluginSystemEnabled(false);
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            com.forgottenmelody.ui.PluginsDialog dialog = new com.forgottenmelody.ui.PluginsDialog(owner, config);
            try {
                Field field = dialog.getClass().getDeclaredField("model");
                field.setAccessible(true);
                javax.swing.ListModel<?> model = (javax.swing.ListModel<?>) field.get(dialog);
                check(model.getSize() == 0, "空扫描目录显示空列表");
                java.nio.file.Path entry = java.nio.file.Files.createDirectory(root.resolve("fixture"));
                java.nio.file.Files.write(entry.resolve("plugin.json"),
                        "{\"id\":\"fixture-scan\",\"name\":\"Fixture scan\",\"version\":\"1.0.0\"}"
                                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
                java.nio.file.Files.write(entry.resolve("main.py"), new byte[0]);
                java.lang.reflect.Method reload = dialog.getClass().getDeclaredMethod("reload");
                reload.setAccessible(true);
                reload.invoke(dialog);
                check(model.getSize() == 1 && model.getElementAt(0).toString().contains("Fixture scan"),
                        "插件系统关闭时，重新扫描也能发现磁盘上的新插件");
                check(new com.forgottenmelody.core.Engine(config).pluginDir().toPath().equals(root),
                        "核心报告的目录与桌面扫描目录一致");
            } catch (Exception e) {
                throw new IllegalStateException(e);
            } finally {
                dialog.dispose();
            }
        });
    }

    /** 图片尺寸，用来区分「是不是同一张资源」；不看像素值也不依赖 AWT 的 Image 子类。 */
    private static String size(java.awt.Image image) {
        int w = image.getWidth(null);
        int h = image.getHeight(null);
        return (w < 0 || h < 0) ? "未加载" : w + "×" + h;
    }

    private static boolean sameImage(java.awt.Image image, BufferedImage expected) {
        if (!(image instanceof BufferedImage) || expected == null || !size(image).equals(size(expected))) {
            return false;
        }
        BufferedImage actual = (BufferedImage) image;
        int w = expected.getWidth(), h = expected.getHeight();
        return java.util.Arrays.equals(actual.getRGB(0, 0, w, h, null, 0, w),
                expected.getRGB(0, 0, w, h, null, 0, w));
    }

    private static String watermarkText(RetroFrame retro) {
        try {
            Field f = RetroFrame.class.getDeclaredField("watermark");
            f.setAccessible(true);
            Object label = f.get(retro);
            return label instanceof javax.swing.JLabel
                    ? ((javax.swing.JLabel) label).getText() : "";
        } catch (Exception e) {
            return "";
        }
    }
}
