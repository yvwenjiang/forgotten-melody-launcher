package com.forgottenmelody.ui;

import com.forgottenmelody.download.HttpUtil;

import javax.swing.ImageIcon;
import java.awt.Image;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 模组/整合包图标缓存：按 URL 异步下载、缩放并缓存，界面通过回调重绘。
 *
 * <p>下载失败时缓存一个空占位，避免反复请求；不做磁盘缓存（图标很小）。
 */
final class IconCache {

    private static final int MAX = 200;
    private static final Map<String, ImageIcon> CACHE =
            new LinkedHashMap<String, ImageIcon>(64, 0.75f, true);
    private static final Map<String, Boolean> LOADING = new LinkedHashMap<String, Boolean>();

    private IconCache() {
    }

    /**
     * 取图标；首次调用会触发后台下载，完成后执行 {@code onLoaded}（在 EDT 上）。
     */
    static ImageIcon get(final String url, final int size, final Runnable onLoaded) {
        if (url == null || url.isEmpty()) {
            return null;
        }
        synchronized (CACHE) {
            if (CACHE.containsKey(url)) {
                return CACHE.get(url);
            }
            if (LOADING.containsKey(url)) {
                return null;
            }
            LOADING.put(url, Boolean.TRUE);
        }
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                ImageIcon icon = null;
                try {
                    byte[] bytes = HttpUtil.getBytes(url);
                    BufferedImage raw = javax.imageio.ImageIO.read(new ByteArrayInputStream(bytes));
                    if (raw != null) {
                        Image scaled = raw.getScaledInstance(size, size, Image.SCALE_SMOOTH);
                        icon = new ImageIcon(scaled);
                    }
                } catch (Exception ignored) {
                    icon = null;
                }
                synchronized (CACHE) {
                    CACHE.put(url, icon);
                    LOADING.remove(url);
                    if (CACHE.size() > MAX) {
                        String eldest = CACHE.keySet().iterator().next();
                        CACHE.remove(eldest);
                    }
                }
                if (onLoaded != null) {
                    javax.swing.SwingUtilities.invokeLater(onLoaded);
                }
            }
        }, "icon-loader");
        t.setDaemon(true);
        t.start();
        return null;
    }
}
