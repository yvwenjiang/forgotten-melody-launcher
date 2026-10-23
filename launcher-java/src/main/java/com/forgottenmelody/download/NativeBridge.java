package com.forgottenmelody.download;

import javax.swing.SwingUtilities;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 与 Rust 下载核心交互的唯一入口。所有 JNI 细节隔离在此类中，
 * 便于 ProGuard 保留规则精确匹配（见 launcher-java/proguard.pro）。
 *
 * <p>Rust 工作线程会通过 JNI 按名称调用本类的 {@code public static} 回调方法，
 * 因此这些方法名及其签名不可被混淆。
 */
public final class NativeBridge {

    /** 原生库是否成功加载。缺失时回退到纯 Java HTTP 下载，保证 JAR 可独立运行。 */
    private static final boolean AVAILABLE;

    static {
        // Windows 分发时 mc_download.dll 必须与 EXE/JAR 同目录；
        // Launch4j 的 chdir=. 保证工作目录正确，System.loadLibrary 可按平台查找。
        boolean ok = false;
        // 原生镜像里跳过 System.loadLibrary（见 NativeCore 的说明），直接交给 NativeCore。
        boolean nativeImage = System.getProperty("org.graalvm.nativeimage.imagecode") != null;
        if (!nativeImage) {
            try {
                System.loadLibrary("mc_download");
                ok = true;
            } catch (UnsatisfiedLinkError ignored) {
                ok = false;
            }
        }
        if (!ok) {
            // 单 EXE 发行时库在 JAR 里，需要先释放到缓存目录；交给 NativeCore 统一处理
            // （否则分段下载永远走 Java 回退，速度只有原生的几分之一）。
            try {
                ok = NativeCore.isAvailable();
            } catch (Throwable ignored) {
                ok = false;
            }
        }
        AVAILABLE = ok;
    }

    /** 原生下载核心是否可用（不可用时调用方应回退 HttpURLConnection）。 */
    public static boolean isAvailable() {
        return AVAILABLE;
    }

    /** 句柄 → 任务的注册表，供回调反查任务对象。 */
    private static final Map<Long, DownloadTask> TASKS = new ConcurrentHashMap<Long, DownloadTask>();

    private NativeBridge() {
    }

    // ---- native 方法（由 Rust 导出符号实现） ----

    /** 发起下载，返回下载句柄；失败返回负数。 */
    public static native long startDownload(String url, String savePath, int segmentCount);

    /** 请求取消，向 Rust 侧传播取消信号。 */
    public static native void cancelDownload(long handle);

    /** 释放句柄，移除 Rust 侧注册表项。 */
    public static native void freeHandle(long handle);

    // ---- 句柄注册（由 DownloadTask 调用，包内可见） ----

    static void register(long handle, DownloadTask task) {
        if (handle >= 0) {
            TASKS.put(handle, task);
        }
    }

    static void unregister(long handle) {
        TASKS.remove(handle);
    }

    // ---- Rust 工作线程通过 JNI 调用的回调，必须为 public static ----

    public static void onProgress(final long handle, final long downloaded, final long total) {
        final DownloadTask task = TASKS.get(handle);
        if (task != null) {
            SwingUtilities.invokeLater(new Runnable() {
                @Override
                public void run() {
                    task.onProgress(downloaded, total);
                }
            });
        }
    }

    public static void onComplete(final long handle) {
        final DownloadTask task = TASKS.get(handle);
        if (task != null) {
            SwingUtilities.invokeLater(new Runnable() {
                @Override
                public void run() {
                    task.onComplete();
                }
            });
        }
    }

    public static void onError(final long handle, final String message) {
        final DownloadTask task = TASKS.get(handle);
        if (task != null) {
            SwingUtilities.invokeLater(new Runnable() {
                @Override
                public void run() {
                    task.onError(message);
                }
            });
        }
    }
}
