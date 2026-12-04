/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.download;

/**
 * 封装一次下载的生命周期：从发起 JNI 调用到回调通知 UI。
 *
 * <p>状态机：PENDING → RUNNING → COMPLETED / CANCELLED / FAILED。
 */
public final class DownloadTask {

    /** UI 侧监听器。所有回调都已由 NativeBridge 派发到 EDT 上执行。 */
    public interface Listener {
        void onProgress(long downloaded, long total);

        void onComplete();

        void onError(String message);
    }

    public enum State {
        PENDING, RUNNING, COMPLETED, CANCELLED, FAILED
    }

    private final String url;
    private final String savePath;
    private final int segmentCount;

    private volatile long handle = -1L;
    private volatile State state = State.PENDING;
    private volatile boolean cancelled = false;
    private volatile Listener listener;

    private volatile long downloaded;
    private volatile long total;

    public DownloadTask(String url, String savePath, int segmentCount) {
        this.url = url;
        this.savePath = savePath;
        this.segmentCount = segmentCount;
    }

    public String getUrl() {
        return url;
    }

    public String getSavePath() {
        return savePath;
    }

    public State getState() {
        return state;
    }

    public long getDownloaded() {
        return downloaded;
    }

    public long getTotal() {
        return total;
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    /**
     * 发起下载。调用方应保证在非 EDT 线程执行，避免 JNI 调用阻塞界面。
     *
     * @return true 表示已启动；false 表示启动失败（Rust 返回 -1）。
     */
    public synchronized boolean start() {
        if (state == State.RUNNING) {
            return false;
        }
        state = State.RUNNING;
        handle = NativeBridge.startDownload(url, savePath, segmentCount);
        if (handle < 0) {
            state = State.FAILED;
            return false;
        }
        NativeBridge.register(handle, this);
        return true;
    }

    /** 请求取消。取消是异步的：Rust 分段线程收尾后回调 onError。 */
    public synchronized void cancel() {
        cancelled = true;
        if (state == State.RUNNING && handle >= 0) {
            NativeBridge.cancelDownload(handle);
        }
    }

    // ---- 由 NativeBridge 在 EDT 上回调 ----

    void onProgress(long downloaded, long total) {
        this.downloaded = downloaded;
        this.total = total;
        Listener l = listener;
        if (l != null) {
            l.onProgress(downloaded, total);
        }
    }

    void onComplete() {
        state = State.COMPLETED;
        release();
        Listener l = listener;
        if (l != null) {
            l.onComplete();
        }
    }

    void onError(String message) {
        state = cancelled ? State.CANCELLED : State.FAILED;
        release();
        Listener l = listener;
        if (l != null) {
            l.onError(message);
        }
    }

    /** 释放 Rust 侧句柄。 */
    private synchronized void release() {
        if (handle >= 0) {
            NativeBridge.unregister(handle);
            NativeBridge.freeHandle(handle);
            handle = -1;
        }
    }
}
