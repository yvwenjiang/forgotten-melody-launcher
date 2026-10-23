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

        // 分段数 > 1 且原生库可用时才走 Rust 分段核心；否则回退顺序 HTTP。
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

    /** 原生下载无进展多久后判定卡死（毫秒）。 */
    private static final long STALL_TIMEOUT_MS = 120000L;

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
        // 进度时间戳：用于检测「Rust 线程没结束也不再回调」的僵死状态。
        final java.util.concurrent.atomic.AtomicLong lastActivity =
                new java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis());
        final DownloadTask task = new DownloadTask(url, dest.getAbsolutePath(), segments);
        task.setListener(new DownloadTask.Listener() {
            @Override
            public void onProgress(long downloaded, long total) {
                lastActivity.set(System.currentTimeMillis());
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
            // 120 秒没有任何进展就认为原生下载卡死：主动取消并回退，避免
            // 后台线程永久挂在 while 循环里（界面表现为「卡在准备启动」）。
            if (System.currentTimeMillis() - lastActivity.get() > STALL_TIMEOUT_MS) {
                task.cancel();
                return NativeOutcome.FAILED;
            }
        }
        return ok.get() ? NativeOutcome.OK : NativeOutcome.FAILED;
    }
}
