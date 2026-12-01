/*
 * 忘却的旋律启动器重制版 — Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
 * 全文见项目根目录 LICENSE；第三方组件与原版素材的版权说明见 NOTICE。
 *
 * 本程序不含任何担保，甚至不含适销性或特定用途适用性的默示担保。
 */

package com.forgottenmelody.ui;

/**
 * 下载速度统计（滑动窗口）。
 *
 * <p>下载回调只给累计字节，这里按时间差算出瞬时速度，并做简单平滑，
 * 避免界面上的数字剧烈跳动。
 */
public final class SpeedMeter {

    private long lastTime;
    private long lastBytes;
    private double smoothed;

    public void reset() {
        lastTime = 0;
        lastBytes = 0;
        smoothed = 0;
    }

    /** 传入累计已下载字节数。 */
    public void update(long bytes) {
        long now = System.currentTimeMillis();
        if (lastTime == 0) {
            lastTime = now;
            lastBytes = bytes;
            return;
        }
        long dt = now - lastTime;
        if (dt < 250) {
            return;
        }
        long delta = bytes - lastBytes;
        double instant = delta <= 0 ? 0 : delta * 1000.0 / dt;
        smoothed = smoothed <= 0 ? instant : smoothed * 0.6 + instant * 0.4;
        lastTime = now;
        lastBytes = bytes;
    }

    /** 形如 {@code 1.8 MB/s}；没有数据时返回空串。 */
    public String text() {
        double v = smoothed;
        if (v <= 0) {
            return "";
        }
        if (v >= 1024 * 1024) {
            return String.format(java.util.Locale.ROOT, "%.1f MB/s", v / (1024 * 1024));
        }
        if (v >= 1024) {
            return String.format(java.util.Locale.ROOT, "%.0f KB/s", v / 1024);
        }
        return String.format(java.util.Locale.ROOT, "%.0f B/s", v);
    }

    /** 剩余时间估算，形如 {@code 剩余 12 秒}；数据不足时返回空串。 */
    public String eta(long done, long total) {
        if (smoothed <= 0 || total <= 0 || done >= total) {
            return "";
        }
        long seconds = (long) Math.ceil((total - done) / smoothed);
        if (seconds > 3600) {
            return "";
        }
        return seconds < 60 ? "剩余 " + seconds + " 秒" : "剩余 " + (seconds / 60) + " 分 " + (seconds % 60) + " 秒";
    }
}
