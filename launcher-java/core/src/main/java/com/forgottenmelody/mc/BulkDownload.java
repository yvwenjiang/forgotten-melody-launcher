/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.mc;

import com.forgottenmelody.download.HttpUtil;
import com.forgottenmelody.util.Digest;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 多文件并发下载。
 *
 * <p>整合包/批量安装模组时，文件数量多但每个都不大，逐个下载会把时间浪费在等网络上。
 * 这里用固定线程池并发抓取（默认 4–8 路），进度按**总字节数**汇总，
 * 因此界面上的百分比/速度是整体进度而不是单个文件。
 *
 * <p>任一文件失败会立刻取消其余任务并抛出第一个异常，避免留下半成品；
 * 每个文件都校验大小与 SHA-1（可选校验 jar 头）。
 */
public final class BulkDownload {

    /** 一个待下载文件。 */
    public static final class Item {
        public String url;
        /** 备用地址（镜像失败时回退官方）；为空表示不重试。 */
        public String fallbackUrl;
        public File dest;
        public long size;
        public String sha1;
        /** 可选 SHA-256；存在时与 SHA-1 一起校验。 */
        public String sha256;
        public String label;
        /** 是否额外校验 zip/jar 文件头（模组文件用）。 */
        public boolean checkJar;
        /**
         * 额外候选地址（按顺序尝试）。
         *
         * <p>加载器运行库的 maven 坐标可能位于 Mojang libraries 或 Forge maven，
         * 这里一次给出所有候选，避免"猜错来源就 404 直接失败"。
         */
        public final java.util.List<String> candidates = new java.util.ArrayList<String>();

        public Item(String url, File dest, long size, String sha1) {
            this(url, dest, size, sha1, "");
        }

        public Item(String url, File dest, long size, String sha1, String sha256) {
            this.url = url;
            this.dest = dest;
            this.size = size;
            this.sha1 = sha1;
            this.sha256 = sha256;
        }
    }

    private BulkDownload() {
    }

    /**
     * 并发下载全部文件。
     *
     * @param threads 并发数（会被限制在 1–16）
     * @return 实际写入/复用的文件数
     */
    /**
     * 容错批量下载：单个文件失败只记录、不中断整批。
     *
     * <p>用于「预取」场景（加载器运行库、安装器数据）：预取只是加速手段，
     * 某个镜像 404 不应该让整个安装失败，缺失的交给安装器/启动流程兜底。
     *
     * @return 失败的文件数
     */
    public static int fetchTolerant(final List<Item> items, int threads,
                                    final HttpUtil.ProgressCallback progress,
                                    final HttpUtil.CancelCheck cancel,
                                    final FileListener fileListener,
                                    final java.util.List<String> failures) throws Exception {
        if (items == null || items.isEmpty()) {
            return 0;
        }
        java.util.List<String> collected = failures == null
                ? new java.util.ArrayList<String>() : failures;
        fetchImpl(items, threads, progress, cancel, fileListener, true, collected);
        return collected.size();
    }

    private static String briefError(Exception e) {
        String text = e.getMessage() == null ? e.toString() : e.getMessage();
        int cut = text.indexOf("：http");
        if (cut > 0) {
            text = text.substring(0, cut);
        }
        return text.length() > 60 ? text.substring(0, 60) + "…" : text;
    }

    /**
     * 实验：多进程下载（设置里手动开启）。
     *
     * <p>把文件均分给 2–4 个子进程，每个子进程内部再开多连接。整合包几百个文件时，
     * 能绕开单进程的连接/限速瓶颈。关闭时全部在进程内完成。
     */
    private static volatile boolean multiProcess;
    private static final String[] lastMultiFile = new String[]{""};

    public static void setMultiProcess(boolean value) {
        multiProcess = value;
    }

    public static boolean isMultiProcess() {
        return multiProcess;
    }

    /**
     * 单调 + 节流的进度包装。
     *
     * <p>批量下载会经历「多进程 → 原生批量 → Java 回退」几种链路，每种链路的进度都从 0 开始，
     * 直接透传会让界面上的进度条来回跳。这里保证：进度只增不减、最多 5 次/秒、
     * 结束时一定是满进度。
     */
    public static final class ProgressGate implements HttpUtil.ProgressCallback {
        private final HttpUtil.ProgressCallback target;
        private long max;
        private long lastAt;

        public ProgressGate(HttpUtil.ProgressCallback target) {
            this.target = target;
        }

        @Override
        public void onProgress(long done, long total) {
            if (target == null) {
                return;
            }
            long scale = Math.max(Math.max(done, total), 1);
            long value = Math.max(done, 0);
            if (value <= max && value < scale) {
                return;   // 不回退
            }
            long now = System.currentTimeMillis();
            if (value < scale && now - lastAt < 200) {
                return;   // 节流
            }
            max = Math.max(max, value);
            lastAt = now;
            target.onProgress(max, scale);
        }

        /** 直接把进度推到满（链路结束时调用）。 */
        public void finish(long total) {
            if (target == null) {
                return;
            }
            long scale = Math.max(total, Math.max(max, 1));
            max = scale;
            target.onProgress(scale, scale);
        }
    }

    /** 文件级进度（用于显示「正在下载 xxx (12/318)」）。 */
    public interface FileListener {
        void onFile(String name, long filesDone, long filesTotal);
    }

    public static int fetch(final List<Item> items, int threads,
                            final HttpUtil.ProgressCallback progress,
                            final HttpUtil.CancelCheck cancel) throws Exception {
        return fetch(items, threads, progress, cancel, null);
    }

    public static int fetch(final List<Item> items, int threads,
                            final HttpUtil.ProgressCallback progress,
                            final HttpUtil.CancelCheck cancel,
                            final FileListener fileListener) throws Exception {
        return fetchImpl(items, threads, progress, cancel, fileListener, false,
                new java.util.ArrayList<String>());
    }

    /** 真正的实现：{@code tolerant=true} 时单个文件失败只记录、不中断整批。 */
    private static int fetchImpl(final List<Item> items, int threads,
                                 final HttpUtil.ProgressCallback progress,
                                 final HttpUtil.CancelCheck cancel,
                                 final FileListener fileListener,
                                 final boolean tolerant,
                                 final java.util.List<String> failures) throws Exception {
        if (items == null || items.isEmpty()) {
            return 0;
        }
        final ProgressGate gate = progress == null ? null : new ProgressGate(progress);
        final AtomicLong totalBytes = new AtomicLong();
        final List<Item> pending = new ArrayList<Item>();
        for (Item item : items) {
            if (item == null || item.url == null || item.url.isEmpty() || item.dest == null) {
                continue;
            }
            if (isComplete(item)) {
                totalBytes.addAndGet(item.size > 0 ? item.size : 0);
                continue;
            }
            pending.add(item);
            totalBytes.addAndGet(item.size > 0 ? item.size : 0);
        }
        if (pending.isEmpty()) {
            if (gate != null) {
                gate.finish(1);
            }
            return items.size();
        }

        // 实验：多进程 + 多线程（仅当设置里开启、文件足够多且能定位到 jar）
        if (multiProcess && pending.size() >= 24
                && com.forgottenmelody.download.NativeCore.isAvailable()) {
            try {
                java.util.List<com.forgottenmelody.download.MultiProcessDownloader.Item> parts =
                        new java.util.ArrayList<com.forgottenmelody.download.MultiProcessDownloader.Item>();
                for (Item item : pending) {
                    com.forgottenmelody.download.MultiProcessDownloader.Item part =
                            new com.forgottenmelody.download.MultiProcessDownloader.Item(
                                    item.url, item.dest, item.size, item.sha1);
                    part.fallback = item.fallbackUrl == null ? "" : item.fallbackUrl;
                    part.label = item.label == null ? item.dest.getName() : item.label;
                    parts.add(part);
                }
                Integer done = com.forgottenmelody.download.MultiProcessDownloader.fetch(parts,
                        Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors() / 2)),
                        Math.max(8, Math.min(24, threads * 2)),
                        new com.forgottenmelody.download.MultiProcessDownloader.Progress() {
                            @Override
                            public void onProgress(long done, long total, long filesDone,
                                                   long filesTotal, String name) {
                                if (gate != null) {
                                    gate.onProgress(done, total > 0 ? total : totalBytes.get());
                                }
                                if (fileListener != null && name != null && !name.isEmpty()
                                        && !name.equals(lastMultiFile[0])) {
                                    lastMultiFile[0] = name;
                                    fileListener.onFile(name, filesDone, filesTotal);
                                }
                            }
                        }, cancel);
                if (done != null) {
                    int remaining = 0;
                    for (Item item : pending) {
                        if (!isComplete(item)) {
                            remaining++;
                        }
                    }
                    if (remaining == 0) {
                        if (gate != null) {
                            gate.finish(Math.max(1, totalBytes.get()));
                        }
                        return items.size();
                    }
                    // 有漏网文件：清理列表，交给下面的进程内链路补齐
                    pending.clear();
                    for (Item item : items) {
                        if (!isComplete(item)) {
                            pending.add(item);
                        }
                    }
                    if (pending.isEmpty()) {
                        return items.size();
                    }
                }
            } catch (java.io.IOException cancelOrFail) {
                if (cancel != null && cancel.isCancelled()) {
                    throw cancelOrFail;
                }
                // 多进程失败：回退进程内下载
            } catch (Throwable ignored) {
                // 回退进程内下载
            }
        }

        // 优先走 Rust 批量下载（多连接分段 + 连接池 + 严格校验），失败再回退纯 Java。
        if (com.forgottenmelody.download.NativeCore.isAvailable()) {
            String json = toNativeJson(pending, threads);
            if (json != null) {
                try {
                    final long totalForProgress = totalBytes.get();
                    final long[] lastReported = {0};
                    final String[] lastFile = {""};
                    final long start = System.currentTimeMillis();
                    final AtomicBoolean cancelled2 = new AtomicBoolean(false);
                    String result = com.forgottenmelody.download.NativeCore.downloadBatch(json,
                            new com.forgottenmelody.download.NativeCore.Callback() {
                                @Override
                                public boolean onProgress(long done, long total, long filesDone,
                                                          long filesTotal, String current) {
    
                                    if (fileListener != null && current != null
                                            && !current.isEmpty() && !current.equals(lastFile[0])) {
                                        lastFile[0] = current;
                                        fileListener.onFile(current, filesDone, filesTotal);
                                    }
                                    if (cancel != null && cancel.isCancelled()) {
                                        cancelled2.set(true);
                                    }
                                    lastReported[0] = done;
                                    return cancelled2.get();
                                }

                                @Override
                                public void onLog(String line) {
                                    // 批量下载不逐行输出
                                }
                            });
                    if (result != null && result.contains("\"ok\":true")) {
                        if (cancel != null && cancel.isCancelled()) {
                            throw new IOException("已取消下载");
                        }
                        int remaining = 0;
                        for (Item item : pending) {
                            if (!isComplete(item)) remaining++;
                        }
                        if (remaining == 0) {
                            if (gate != null) gate.finish(totalForProgress);
                            return items.size();
                        }
                        // Rust 当前校验 SHA-1；若条目还要求 SHA-256，Java 再严格检查，
                        // 未通过者交给 HTTP 回退链路重取。
                    }
                    if (result != null && result.contains("已取消")) {
                        throw new IOException("已取消下载");
                    }
                } catch (IOException e) {
                    throw e;
                } catch (Throwable ignored) {
                    // 原生批量下载异常：继续走下面的 Java 实现
                }
            }
        }

        // 原生批量下载可能已经完成了一部分：回退前重新过滤，避免重复下载。
        List<Item> stillPending = new ArrayList<Item>(pending.size());
        for (Item item : pending) {
            if (!isComplete(item)) {
                stillPending.add(item);
            }
        }
        if (stillPending.isEmpty()) {
            if (gate != null) {
                gate.finish(Math.max(1, totalBytes.get()));
            }
            return items.size();
        }
        pending.clear();
        pending.addAll(stillPending);

        int workers = Math.max(1, Math.min(16, threads));
        workers = Math.min(workers, pending.size());
        final ExecutorService pool = Executors.newFixedThreadPool(workers, new java.util.concurrent.ThreadFactory() {
            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "bulk-download");
                t.setDaemon(true);
                return t;
            }
        });
        final AtomicLong downloaded = new AtomicLong(0);
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        final AtomicReference<Exception> failure = new AtomicReference<Exception>();
        final CountDownLatch latch = new CountDownLatch(pending.size());
        final AtomicLong filesStarted = new AtomicLong(0);
        final long total = totalBytes.get();

        for (final Item item : pending) {
            pool.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        if (cancelled.get() || (cancel != null && cancel.isCancelled())) {
                            return;
                        }
                        final AtomicLong last = new AtomicLong(0);
                        HttpUtil.ProgressCallback perFile = new HttpUtil.ProgressCallback() {
                            @Override
                            public void onProgress(long done, long fileTotal) {
                                long delta = done - last.getAndSet(done);
                                if (delta > 0) {
                                    downloaded.addAndGet(delta);
                                }
                                if (gate != null) {
                                    gate.onProgress(downloaded.get(),
                                            total > 0 ? total : Math.max(downloaded.get(), 1));
                                }
                            }
                        };
                        HttpUtil.CancelCheck combined = new HttpUtil.CancelCheck() {
                            @Override
                            public boolean isCancelled() {
                                return cancelled.get() || (cancel != null && cancel.isCancelled());
                            }
                        };
                        if (fileListener != null) {
                            fileListener.onFile(item.label == null ? item.dest.getName() : item.label,
                                    filesStarted.incrementAndGet(), items.size());
                        }
                        File parent = item.dest.getParentFile();
                        // 多线程可能同时创建同一目录：mkdirs 返回 false 时再确认一次，
                        // 否则会把并发的正常情况误判成失败。
                        if (parent != null && !parent.isDirectory() && !parent.mkdirs()
                                && !parent.isDirectory()) {
                            throw new IOException("无法创建目录：" + parent);
                        }
                        java.util.List<String> urls = new java.util.ArrayList<String>();
                        if (item.url != null && !item.url.isEmpty()) {
                            urls.add(item.url);
                        }
                        if (item.fallbackUrl != null && !item.fallbackUrl.isEmpty()
                                && !urls.contains(item.fallbackUrl)) {
                            urls.add(item.fallbackUrl);
                        }
                        for (String extra : item.candidates) {
                            if (extra != null && !extra.isEmpty() && !urls.contains(extra)) {
                                urls.add(extra);
                            }
                        }
                        IOException first = null;
                        boolean done = false;
                        boolean firstCandidate = true;
                        for (String url : urls) {
                            if (!firstCandidate) {
                                File part = new File(item.dest.getAbsolutePath() + ".part");
                                if (part.isFile() && !part.delete()) {
                                    throw new IOException("无法重置备用地址的临时文件：" + part.getName());
                                }
                            }
                            firstCandidate = false;
                            try {
                                HttpUtil.downloadToFile(url, item.dest, perFile, combined);
                                done = true;
                                break;
                            } catch (IOException e) {
                                if (first == null) {
                                    first = e;
                                }
                                if (combined.isCancelled()) {
                                    throw e;
                                }
                                if (item.dest.isFile()) {
                                    item.dest.delete();
                                }
                            }
                        }
                        if (!done) {
                            throw first == null ? new IOException("没有可用的下载地址") : first;
                        }
                        if (item.size > 0 && item.dest.length() != item.size) {
                            item.dest.delete();
                            throw new IOException("文件大小不符：" + item.dest.getName());
                        }
                        if (item.sha1 != null && !item.sha1.isEmpty()
                                && !Digest.sha1Matches(item.dest, item.sha1)) {
                            item.dest.delete();
                            throw new IOException("SHA-1 校验失败：" + item.dest.getName());
                        }
                        if (item.sha256 != null && !item.sha256.isEmpty()
                                && !Digest.sha256Matches(item.dest, item.sha256)) {
                            item.dest.delete();
                            throw new IOException("SHA-256 校验失败：" + item.dest.getName());
                        }
                        if (item.checkJar && !Mods.looksLikeJar(item.dest)) {
                            item.dest.delete();
                            throw new IOException("不是有效的 jar：" + item.dest.getName());
                        }
                    } catch (Exception e) {
                        if (tolerant) {
                            synchronized (failures) {
                                failures.add((item.label == null ? item.dest.getName()
                                        : item.label) + "：" + briefError(e));
                            }
                        } else if (failure.compareAndSet(null, e)) {
                            cancelled.set(true);
                        }
                    } finally {
                        latch.countDown();
                    }
                }
            });
        }
        pool.shutdown();
        while (!latch.await(200, TimeUnit.MILLISECONDS)) {
            if (cancel != null && cancel.isCancelled() && failure.get() == null) {
                cancelled.set(true);
            }
        }
        pool.awaitTermination(5, TimeUnit.SECONDS);
        Exception error = failure.get();
        if (error != null) {
            if (cancel != null && cancel.isCancelled()) {
                throw new IOException("已取消下载");
            }
            if (!tolerant) {
                throw error;
            }
        }
        if (cancel != null && cancel.isCancelled()) {
            throw new IOException("已取消下载");
        }
        if (gate != null) {
            gate.finish(Math.max(total, downloaded.get()));
        }
        return items.size();
    }

    /** 已存在且大小/哈希都正确时跳过下载。 */
    /** 把待下载项转成 Rust 侧 JSON（一次调用完成整批下载）。 */
    private static String toNativeJson(List<Item> items, int threads) {
        try {
            List<Object> files = new ArrayList<Object>(items.size());
            for (Item item : items) {
                java.util.Map<String, Object> file = new java.util.LinkedHashMap<String, Object>();
                file.put("url", item.url == null ? "" : item.url);
                file.put("fallback", item.fallbackUrl == null ? "" : item.fallbackUrl);
                file.put("dest", item.dest.getAbsolutePath());
                file.put("size", item.size);
                file.put("sha1", item.sha1 == null ? "" : item.sha1);
                file.put("sha256", item.sha256 == null ? "" : item.sha256);
                file.put("name", item.label == null ? item.dest.getName() : item.label);
                files.add(file);
            }
            java.util.Map<String, Object> root = new java.util.LinkedHashMap<String, Object>();
            root.put("concurrency", Math.max(8, Math.min(32, threads * 2)));
            root.put("verify", Boolean.TRUE);
            root.put("files", files);
            return com.forgottenmelody.util.Json.stringify(root);
        } catch (Exception e) {
            return null;
        }
    }

    static boolean isComplete(Item item) {
        if (item.dest == null || !item.dest.isFile() || item.dest.length() == 0) {
            // 0 字节文件（早期版本中断/磁盘满）一律视为未完成，必须重下。
            return false;
        }
        if (item.size > 0 && item.dest.length() != item.size) {
            return false;
        }
        if (item.sha1 != null && !item.sha1.isEmpty() && !Digest.sha1Matches(item.dest, item.sha1)) {
            return false;
        }
        if (item.sha256 != null && !item.sha256.isEmpty()
                && !Digest.sha256Matches(item.dest, item.sha256)) return false;
        return !(item.checkJar && !Mods.looksLikeJar(item.dest));
    }
}
