package com.forgottenmelody.download;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 统一文件下载入口：优先走 Rust JNI 分段下载核心（{@link NativeBridge}），
 * 原生库缺失或启动失败时自动回退 HttpURLConnection 顺序下载。
 *
 * <p>调用方应保证在后台线程执行；进度回调可能来自 Rust 工作线程（经 EDT）
 * 或当前线程（HTTP 回退），UI 需自行派发到 EDT。
 */
public final class FileDownloader {

    /** 小于该阈值的文件直接用 HTTP，避免为小文件建立分段连接的开销。 */
    private static final long NATIVE_MIN_BYTES = 512L * 1024L;

    private FileDownloader() {
    }

    /**
     * 下载文件到目标路径。目标已存在且非空时直接返回（调用方负责校验完整性）。
     *
     * @return true 表示成功；false 表示原生启动失败且 HTTP 回退也失败时抛异常
     */
    public static void download(String url, File dest, int segments,
                                HttpUtil.ProgressCallback progress, HttpUtil.CancelCheck cancel)
            throws IOException, InterruptedException {
        if (dest.isFile() && dest.length() > 0) {
            return;
        }
        File parent = dest.getParentFile();
        if (parent != null && !parent.isDirectory()) {
            parent.mkdirs();
        }

        boolean useNative = NativeBridge.isAvailable() && segments > 1;
        if (!useNative) {
            HttpUtil.downloadToFile(url, dest, progress, cancel);
            return;
        }

        NativeOutcome outcome = nativeDownload(url, dest, segments, progress, cancel);
        if (outcome == NativeOutcome.OK) {
            return;
        }
        if (outcome == NativeOutcome.FAILED) {
            throw new IOException("下载失败：" + dest.getName());
        }
        // NOT_STARTED：原生启动失败，回退 HTTP。
        HttpUtil.downloadToFile(url, dest, progress, cancel);
    }

    private enum NativeOutcome {
        OK, FAILED, NOT_STARTED
    }

    private static NativeOutcome nativeDownload(final String url, final File dest, int segments,
                                                final HttpUtil.ProgressCallback progress,
                                                final HttpUtil.CancelCheck cancel)
            throws InterruptedException {
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicBoolean ok = new AtomicBoolean(false);
        final AtomicBoolean started = new AtomicBoolean(false);
        final DownloadTask task = new DownloadTask(url, dest.getAbsolutePath(), segments);
        task.setListener(new DownloadTask.Listener() {
            @Override
            public void onProgress(long downloaded, long total) {
                if (progress != null) {
                    progress.onProgress(downloaded, total);
                }
            }

            @Override
            public void onComplete() {
                ok.set(true);
                latch.countDown();
            }

            @Override
            public void onError(String message) {
                ok.set(false);
                latch.countDown();
            }
        });

        try {
            if (task.start()) {
                started.set(true);
            }
        } catch (Throwable ignored) {
            started.set(false);
        }
        if (!started.get()) {
            return NativeOutcome.NOT_STARTED;
        }

        while (!latch.await(250, TimeUnit.MILLISECONDS)) {
            if (cancel != null && cancel.isCancelled()) {
                task.cancel();
            }
        }
        return ok.get() ? NativeOutcome.OK : NativeOutcome.FAILED;
    }
}
