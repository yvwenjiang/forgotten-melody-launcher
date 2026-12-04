/*
 * 未尽之弦 · 界面外观自检（窗口标题 / 图标 / 2014 角标） — Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
 * 全文见项目根目录 LICENSE。
 *
 * 这三件事都只能「跑起来看」，静态检查看不出来：
 *   1. 窗口标题就是任务栏 / Alt-Tab / 托盘提示里显示的那一行；
 *   2. 两个界面的图标必须是不同的两张图（现代=自有美术，2014=原版末影人头）；
 *   3. 2014 界面左下角的角标要保持原版风味，不能被改名波及。
 *
 *   DISPLAY=:78 java -cp build/classes:build/tools AppearanceTest
 *
 * 没有图形环境时直接跳过（退出码 0）。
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
        check(retroTitle.contains("未尽之弦"), "2014 界面标题不再残留旧名字（" + retroTitle + "）");
        check(retroTitle.endsWith("2014"), "2014 界面标题保留「· 2014」区分");
        java.awt.Image retroIcon = retro.getIconImage();
        check(retroIcon != null && oldArt != null && size(retroIcon).equals(size(oldArt)),
                "2014 界面图标是原版末影人头（" + (retroIcon == null ? "无" : size(retroIcon) + "）"));
        check(modernIcon != null && retroIcon != null && modernIcon != retroIcon,
                "两代界面图标不是同一张图");

        // 角标（左下角水印）：2014 界面的原版风味，不能被改名波及。
        String markText = watermarkText(retro);
        check(markText.startsWith("MineCraft Launcher 5.31"),
                "2014 角标保留原版字样（" + markText + "）");

        retro.dispose();
        modern.dispose();
        System.out.println(failed == 0 ? "\n结果：全部通过 ✓" : "\n结果：失败 " + failed + " 项");
        System.exit(failed == 0 ? 0 : 1);
    }

    /** 图片尺寸，用来区分「是不是同一张资源」；不看像素值也不依赖 AWT 的 Image 子类。 */
    private static String size(java.awt.Image image) {
        int w = image.getWidth(null);
        int h = image.getHeight(null);
        return (w < 0 || h < 0) ? "未加载" : w + "×" + h;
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
