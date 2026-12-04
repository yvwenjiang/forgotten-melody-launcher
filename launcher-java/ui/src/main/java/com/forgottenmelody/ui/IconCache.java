/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.ui;

import com.forgottenmelody.download.HttpUtil;
import com.forgottenmelody.mc.Paths;

import javax.imageio.ImageIO;
import javax.swing.ImageIcon;
import javax.swing.SwingUtilities;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/**
 * 模组 / 整合包 / 材质 / 光影 图标缓存。
 *
 * <p>四级加速：内存 LRU（400）→ 已缩放磁盘缓存（{@code icons/s<尺寸>}）→ 原图磁盘缓存
 * → 网络。网络请求走 6 个并发线程的固定线程池，避免每个图标一个线程造成拥塞；
 * 加载失败的 URL 会被记住，不再重试。
 *
 * <p>Modrinth 的缩略图多为 WebP（Java 8 的 ImageIO 无法解码），这里直接请求原始地址并用内置的
 * {@link WebP} 解码器解码；万一失败再退到同名的 PNG / JPG 变体。
 */
final class IconCache {

    private static final int MAX = 400;

    private static final Map<String, ImageIcon> MEMORY =
            new LinkedHashMap<String, ImageIcon>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, ImageIcon> eldest) {
                    return size() > MAX;
                }
            };
    private static final Map<String, Boolean> LOADING = new LinkedHashMap<String, Boolean>();
    private static final Map<String, Boolean> FAILED = new LinkedHashMap<String, Boolean>();
    /** 正在下载的图标上挂着的回调（列表已经画过占位图时用）。 */
    private static final Map<String, java.util.List<Runnable>> PENDING =
            new LinkedHashMap<String, java.util.List<Runnable>>();

    private static final ExecutorService POOL =
            Executors.newFixedThreadPool(6, new ThreadFactory() {
                @Override
                public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "icon-loader");
                    t.setDaemon(true);
                    return t;
                }
            });

    private IconCache() {
    }

    private static String key(String url, int size) {
        return size + "|" + url;
    }

    /**
     * 取图标；首次调用触发后台下载，完成后在 EDT 上执行 {@code onLoaded}。
     *
     * <p>若图标正在下载中，{@code onLoaded} 会在下载完成后一起执行，这样已经画过占位图的行
     * 也能在图标到位后重绘。
     */
    static ImageIcon get(final String url, final int size, final Runnable onLoaded) {
        if (url == null || url.isEmpty()) {
            return null;
        }
        final String cacheKey = key(url, size);
        synchronized (MEMORY) {
            ImageIcon hit = MEMORY.get(cacheKey);
            if (hit != null) {
                return hit;
            }
            if (FAILED.containsKey(cacheKey)) {
                return null;
            }
            if (LOADING.containsKey(cacheKey)) {
                addPending(cacheKey, onLoaded);
                return null;
            }
            LOADING.put(cacheKey, Boolean.TRUE);
            addPending(cacheKey, onLoaded);
        }
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                ImageIcon icon = null;
                try {
                    icon = loadScaled(url, size);
                } catch (Exception e) {
                    icon = null;
                }
                java.util.List<Runnable> callbacks;
                synchronized (MEMORY) {
                    LOADING.remove(cacheKey);
                    callbacks = PENDING.remove(cacheKey);
                    if (icon == null) {
                        FAILED.put(cacheKey, Boolean.TRUE);
                    } else {
                        MEMORY.put(cacheKey, icon);
                    }
                }
                if (icon != null && callbacks != null) {
                    for (Runnable callback : callbacks) {
                        SwingUtilities.invokeLater(callback);
                    }
                }
            }
        });
        return null;
    }

    private static void addPending(String cacheKey, Runnable onLoaded) {
        if (onLoaded == null) {
            return;
        }
        java.util.List<Runnable> list = PENDING.get(cacheKey);
        if (list == null) {
            list = new java.util.ArrayList<Runnable>(2);
            PENDING.put(cacheKey, list);
        }
        if (list.size() < 8) {
            list.add(onLoaded);
        }
    }

    /** 预热：后台批量下载（列表加载后调用，可减少滚动时的空白）。 */
    static void prefetch(final java.util.List<String> urls, final int size) {
        for (String url : urls) {
            get(url, size, null);
        }
    }

    /** 缩放后的磁盘缓存优先，其次原图缓存，最后才联网。 */
    private static ImageIcon loadScaled(String url, int size) throws Exception {
        File scaled = scaledFile(url, size);
        if (scaled != null && scaled.isFile() && scaled.length() > 0) {
            BufferedImage img = ImageIO.read(scaled);
            if (img != null) {
                return new ImageIcon(img);
            }
        }
        BufferedImage raw = decode(loadRaw(url));
        if (raw == null) {
            return null;
        }
        BufferedImage small = scale(raw, size);
        if (scaled != null && small != null) {
            writeScaled(scaled, small);
        }
        return small == null ? null : new ImageIcon(small);
    }

    /** 原始字节：磁盘缓存 → 网络（自动挑选可解码的 PNG 变体）。 */
    private static byte[] loadRaw(String url) throws Exception {
        File file = rawFile(url);
        if (file != null && file.isFile() && file.length() > 0) {
            byte[] cached = readAll(file);
            if (decode(cached) != null) {
                return cached;
            }
            // 缓存损坏/格式不支持：删掉重下
            if (!file.delete()) {
                file.setLastModified(0L);
            }
        }
        byte[] bytes = null;
        for (String candidate : candidates(url)) {
            try {
                byte[] body = HttpUtil.getBytes(candidate);
                if (decode(body) != null) {
                    bytes = body;
                    break;
                }
            } catch (Exception ignored) {
                // 试下一个候选地址
            }
        }
        if (bytes == null) {
            return null;
        }
        if (file != null && bytes.length > 0) {
            writeAll(file, bytes);
        }
        return bytes;
    }

    /**
     * 候选图片地址（按命中率排序）。
     *
     * <p>Modrinth 的列表缩略图是 WebP，先直接取原始地址（体积小、命中率 100%）；
     * 若解码失败再尝试同一项目保留的原始 PNG / JPG：
     * <ul>
     *   <li>{@code /data/<id>/<hash>_96.webp} → {@code /data/<id>/<hash>.png}</li>
     *   <li>失败再试 {@code .jpg} / {@code .gif}，最后退回 {@code /data/<id>/icon.png}</li>
     * </ul>
     */
    private static java.util.List<String> candidates(String url) {
        java.util.List<String> list = new java.util.ArrayList<String>(4);
        list.add(url);
        String lower = url.toLowerCase(java.util.Locale.ROOT);
        int data = lower.indexOf("/data/");
        String base = null;
        if (data >= 0) {
            int slash = url.indexOf('/', data + 6);
            if (slash > 0) {
                base = url.substring(0, slash);
            }
        }
        if (base != null && lower.endsWith(".webp")) {
            String stem = url.substring(0, url.length() - 5);
            int nameStart = base.lastIndexOf('/') + 1;
            int underscore = stem.lastIndexOf('_');
            if (underscore > nameStart) {
                stem = stem.substring(0, underscore);
            }
            list.add(stem + ".png");
            list.add(stem + ".jpg");
            list.add(stem + ".gif");
        }
        if (base != null) {
            list.add(base + "/icon.png");
        }
        return list;
    }

    private static File rawFile(String url) {
        return cacheFile("", url);
    }

    private static File scaledFile(String url, int size) {
        return cacheFile("s" + size + "-", url);
    }

    private static File cacheFile(String prefix, String url) {
        File dir = new File(Paths.cache(), "icons");
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
            return null;
        }
        String name = prefix + Integer.toHexString(url.hashCode()) + "-" + url.length();
        return new File(dir, name + (prefix.isEmpty() ? ".img" : ".png"));
    }

    /** 等比缩放并居中，避免非正方形图标被拉扁。 */
    private static BufferedImage scale(BufferedImage raw, int size) {
        if (raw == null) {
            return null;
        }
        int w = raw.getWidth();
        int h = raw.getHeight();
        if (w <= 0 || h <= 0) {
            return null;
        }
        double factor = Math.min((double) size / w, (double) size / h);
        int tw = Math.max(1, (int) Math.round(w * factor));
        int th = Math.max(1, (int) Math.round(h * factor));
        BufferedImage out = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                    RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.drawImage(raw.getScaledInstance(tw, th, Image.SCALE_SMOOTH),
                    (size - tw) / 2, (size - th) / 2, null);
        } finally {
            g.dispose();
        }
        return out;
    }

    private static BufferedImage decode(byte[] bytes) {
        if (bytes == null || bytes.length < 32) {
            return null;
        }
        try {
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
            if (image != null) {
                return image;
            }
        } catch (Exception ignored) {
            // 交给 WebP 解码器再试一次
        }
        return WebP.decode(bytes);
    }

    private static byte[] readAll(File file) throws Exception {
        java.io.InputStream in = new java.io.FileInputStream(file);
        try {
            byte[] out = new byte[(int) Math.min(Integer.MAX_VALUE, file.length())];
            int read = 0;
            while (read < out.length) {
                int r = in.read(out, read, out.length - read);
                if (r < 0) {
                    break;
                }
                read += r;
            }
            return read == out.length ? out : java.util.Arrays.copyOf(out, read);
        } finally {
            in.close();
        }
    }

    private static void writeAll(File file, byte[] bytes) {
        try {
            java.io.OutputStream out = new java.io.FileOutputStream(file);
            try {
                out.write(bytes);
            } finally {
                out.close();
            }
        } catch (Exception ignored) {
            // 缓存失败不影响显示
        }
    }

    private static void writeScaled(File file, BufferedImage image) {
        try {
            ImageIO.write(image, "png", file);
        } catch (Exception ignored) {
            // 缓存失败不影响显示
        }
    }
}
