/*
 * 忘却的旋律启动器重制版 — Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
 * 全文见项目根目录 LICENSE；第三方组件与原版素材的版权说明见 NOTICE。
 *
 * 本程序不含任何担保，甚至不含适销性或特定用途适用性的默示担保。
 */

package com.forgottenmelody.ui;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/**
 * 背景 / 图标等内嵌图片的统一缓存。
 *
 * <p>为什么单独抽出来：切换「新版 ↔ 2014」界面时会新建窗口，每帧都要重新解一张
 * 720×450 的 JPEG。如果某次解码失败（资源流只读一次、被打包器换了位置、窗口还没
 * 完成 addNotify 就去取图），新界面的背景就会变成纯黑——这正是「切换界面版本后
 * 背景图丢失」的观感。
 *
 * <p>这里做三件事：
 * <ol>
 *   <li>解码结果进程内缓存，切界面时直接复用，不再重复 IO/解码；</li>
 *   <li>多路兜底：类路径 → 系统类加载器 → 从启动器 jar 直接读 → jar 同目录文件；</li>
 *   <li>彻底失败时返回一张预先画好的渐变图，保证界面永远有背景（不会出黑块）。</li>
 * </ol>
 *
 * <p>资源有两套名字：{@code /bgskin.jpg} 和 {@code /bgskin.jpg.enc}。前者是玩家
 * 自己放的普通图片，后者是仓库内随包发行的封装素材（见
 * {@link com.forgottenmelody.util.AssetCipher}，版权的说明也写在那里）。
 * 先找明文，找不到再找封装版——这样自定义背景永远优先于内置素材。
 */
final class Backgrounds {

    private static final Map<String, BufferedImage> CACHE = new HashMap<String, BufferedImage>();

    private Backgrounds() {
    }

    /** 取内嵌图片（路径以 / 开头）；失败返回 null。 */
    static synchronized BufferedImage image(String path) {
        if (path == null || path.isEmpty()) {
            return null;
        }
        BufferedImage cached = CACHE.get(path);
        if (cached != null) {
            return cached;
        }
        BufferedImage loaded = load(path);
        if (loaded != null) {
            CACHE.put(path, loaded);
        }
        return loaded;
    }

    /** 取背景图；找不到时返回渐变兜底图（永不为 null）。 */
    static synchronized BufferedImage background(String... paths) {
        if (paths != null) {
            for (String path : paths) {
                BufferedImage image = image(path);
                if (image != null) {
                    return image;
                }
            }
        }
        BufferedImage fallback = CACHE.get("fallback");
        if (fallback == null) {
            fallback = gradient();
            CACHE.put("fallback", fallback);
        }
        return fallback;
    }

    /** 清空缓存（测试用）。 */
    static synchronized void clear() {
        CACHE.clear();
    }

    private static BufferedImage load(String path) {
        BufferedImage image = readName(path);
        if (image != null) {
            return image;
        }
        // 内置素材以封装形式随包发行（assets/encrypted → resources/*.enc）
        if (!path.endsWith(".enc")) {
            return readName(path + ".enc");
        }
        return null;
    }

    private static BufferedImage readName(String path) {
        String name = path.startsWith("/") ? path.substring(1) : path;
        // 1) 自己的类加载器（打包后由 Boot 的 PackedClassLoader 委托给系统加载器）
        BufferedImage image = read(Backgrounds.class.getResourceAsStream(path));
        if (image != null) {
            return image;
        }
        // 2) 系统类加载器
        try {
            image = read(ClassLoader.getSystemResourceAsStream(name));
            if (image != null) {
                return image;
            }
        } catch (Throwable ignored) {
            // 继续
        }
        // 3) 直接从启动器 jar 读（Launch4j 释放出来的临时 jar 同样适用）
        try {
            File jar = com.forgottenmelody.Boot.jarDirectory();
            File candidate = new File(jar, "launcher.jar");
            File[] siblings = jar.listFiles();
            java.util.List<File> jars = new java.util.ArrayList<File>();
            if (candidate.isFile()) {
                jars.add(candidate);
            }
            if (siblings != null) {
                for (File file : siblings) {
                    if (file.isFile() && file.getName().toLowerCase(java.util.Locale.ROOT)
                            .endsWith(".jar") && !jars.contains(file)) {
                        jars.add(file);
                    }
                }
            }
            for (File file : jars) {
                java.util.zip.ZipFile zip = null;
                try {
                    zip = new java.util.zip.ZipFile(file);
                    java.util.zip.ZipEntry entry = zip.getEntry(name);
                    if (entry == null) {
                        continue;
                    }
                    image = read(zip.getInputStream(entry));
                    if (image != null) {
                        return image;
                    }
                } catch (Throwable ignored) {
                    // 换下一个 jar
                } finally {
                    if (zip != null) {
                        try {
                            zip.close();
                        } catch (Exception ignored) {
                            // 忽略
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
            // 落到兜底
        }
        // 4) jar 同目录的散文件（开发模式 / 用户自定义背景）
        try {
            File file = new File(com.forgottenmelody.Boot.jarDirectory(), name);
            if (file.isFile()) {
                image = read(new java.io.FileInputStream(file));
                if (image != null) {
                    return image;
                }
            }
        } catch (Throwable ignored) {
            // 落到兜底
        }
        return null;
    }

    private static BufferedImage read(InputStream in) {
        if (in == null) {
            return null;
        }
        try {
            byte[] bytes = drain(in);
            if (bytes.length == 0) {
                return null;
            }
            // 封装素材在这里还原；普通图片原样返回
            bytes = com.forgottenmelody.util.AssetCipher.open(bytes);
            try {
                return ImageIO.read(new ByteArrayInputStream(bytes));
            } catch (Throwable ignored) {
                return WebP.decode(bytes);
            }
        } catch (Throwable ignored) {
            return null;
        } finally {
            try {
                in.close();
            } catch (Exception ignored) {
                // 忽略
            }
        }
    }

    private static byte[] drain(InputStream in) throws java.io.IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(64 * 1024);
        byte[] buffer = new byte[16 * 1024];
        int read;
        while ((read = in.read(buffer)) > 0) {
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    /** 兜底背景：深蓝夜色渐变，和原版背景色调接近，至少不会是一块纯黑。 */
    private static BufferedImage gradient() {
        BufferedImage image = new BufferedImage(720, 450, BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D g = image.createGraphics();
        try {
            g.setPaint(new java.awt.GradientPaint(0, 0, new java.awt.Color(0x0D, 0x1B, 0x33),
                    0, 450, new java.awt.Color(0x1B, 0x2C, 0x1C)));
            g.fillRect(0, 0, 720, 450);
            g.setPaint(new java.awt.RadialGradientPaint(
                    new java.awt.geom.Point2D.Float(520, 120), 380,
                    new float[]{0f, 1f},
                    new java.awt.Color[]{new java.awt.Color(0x66, 0x8C, 0xB8, 120),
                            new java.awt.Color(0, 0, 0, 0)}));
            g.fillRect(0, 0, 720, 450);
        } finally {
            g.dispose();
        }
        return image;
    }
}
