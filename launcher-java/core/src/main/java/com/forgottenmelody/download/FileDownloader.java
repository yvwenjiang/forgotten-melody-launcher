/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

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

        // 已有连续 .part 时直接走 HTTP Range，保留上次中断的进度；Rust 分段文件是
        // 预分配的稀疏/洞文件，不能拿来当 HTTP 续传前缀。
        File existingPart = new File(dest.getAbsolutePath() + ".part");
        if (existingPart.isFile() && existingPart.length() > 0) {
            HttpUtil.downloadToFile(url, dest, progress, cancel);
            return;
        }
        // 分段数 > 1 且原生库可用时才走 Rust 分段核心；否则回退顺序 HTTP。
        boolean useNative = NativeBridge.isAvailable() && segments > 1;
        if (!useNative) {
            HttpUtil.downloadToFile(url, dest, progress, cancel);
            return;
        }

        // 原生核心也只写 .part；正式文件由 Java 在成功后原子替换。
        // Rust 分段下载会预分配完整文件，失败时的洞文件不能直接拿来续传，
        // 因此只保留 HTTP 回退产生的连续 .part。
        File part = new File(dest.getAbsolutePath() + ".part");
        if (part.isFile()) part.delete();
        NativeOutcome outcome = nativeDownload(url, part, segments, progress, cancel);
        if (outcome == NativeOutcome.OK) {
            replaceAtomically(part, dest);
            return;
        }
        // 原生启动失败或下载失败都交给支持 Range 的 HTTP 回退；丢弃 Rust 的预分配洞文件。
        part.delete();
        HttpUtil.downloadToFile(url, dest, progress, cancel);
    }

    private static void replaceAtomically(File part, File dest) throws IOException {
        try {
            java.nio.file.Files.move(part.toPath(), dest.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException atomicFailure) {
            java.nio.file.Files.move(part.toPath(), dest.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** 最近一次原生下载的错误原因（供异常信息使用）。 */
    private static final ThreadLocal<String> LAST_ERROR = new ThreadLocal<String>();

    /** 原生下载无进展多久后判定卡死（毫秒）。 */
    private static final long STALL_TIMEOUT_MS = 45000L;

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
        // 保留 Rust 侧的错误原因（HTTP 状态码/超时等）——上层要靠它决定换镜像还是重试
        final java.util.concurrent.atomic.AtomicReference<String> errorText =
                new java.util.concurrent.atomic.AtomicReference<String>("");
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
                errorText.set(message == null ? "" : message);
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
                LAST_ERROR.set("45 秒无数据（" + url + "）");
                task.cancel();
                return NativeOutcome.FAILED;
            }
        }
        if (ok.get()) {
            LAST_ERROR.remove();
            return NativeOutcome.OK;
        }
        LAST_ERROR.set(errorText.get());
        return NativeOutcome.FAILED;
    }
}
