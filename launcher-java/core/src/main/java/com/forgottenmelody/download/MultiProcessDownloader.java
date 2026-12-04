/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.download;

import com.forgottenmelody.util.Json;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 多进程 + 多线程整合包下载（实验功能，设置里手动开启）。
 *
 * <p>思路：把待下载文件按字节大致均分给 K 个子进程，每个子进程内部再用 Rust 批量下载器
 * 开多连接。这样既有「进程级并行」（绕过单进程的 socket/GC 上限与单主机限速），
 * 又有「线程级并行」（每个进程内 8–32 路）。
 *
 * <p>限制：需要能定位到启动器 jar（单 EXE 会释放到临时目录，同样可用）。
 * 拿不到 jar、子进程启动失败、或文件数太少时返回 {@code null}，调用方回退到
 * 进程内 {@link BulkDownload}。取消会杀掉所有子进程。
 */
public final class MultiProcessDownloader {

    /** 子进程进度回调。 */
    public interface Progress {
        void onProgress(long done, long total, long filesDone, long filesTotal, String name);
    }

    /** 一个待下载项。 */
    public static final class Item {
        public String url;
        public String fallback;
        public File dest;
        public long size;
        public String sha1;
        public String label;

        public Item(String url, File dest, long size, String sha1) {
            this.url = url;
            this.dest = dest;
            this.size = size;
            this.sha1 = sha1;
        }
    }

    private MultiProcessDownloader() {
    }

    /** 启动器 jar 路径；开发模式（classes 目录）或找不到时返回 null。 */
    static File launcherJar() {
        try {
            File code = new File(com.forgottenmelody.Boot.jarDirectory().getAbsolutePath());
            File[] files = code.listFiles();
            if (files == null) {
                return null;
            }
            for (File file : files) {
                String name = file.getName().toLowerCase(java.util.Locale.ROOT);
                if (file.isFile() && name.endsWith(".jar") && name.contains("launcher")) {
                    return file;
                }
            }
            // Launch4j 释放的临时 jar 可能叫别的名字：挑第一个 jar 试一下
            for (File file : files) {
                if (file.isFile() && file.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".jar")) {
                    return file;
                }
            }
        } catch (Throwable ignored) {
            // 开发模式
        }
        return null;
    }

    /**
     * 多进程下载。
     *
     * @param processes 进程数（1–4）
     * @return 成功写入的文件数；不可用/失败返回 {@code null}（调用方回退）
     */
    public static Integer fetch(List<Item> items, int processes, int concurrencyPerProcess,
                                Progress progress, HttpUtil.CancelCheck cancel) throws Exception {
        if (items == null || items.isEmpty()) {
            return 0;
        }
        File jar = launcherJar();
        if (jar == null || items.size() < 12) {
            return null;
        }
        int workers = Math.max(2, Math.min(4, processes));
        workers = Math.min(workers, Math.max(2, items.size() / 6));
        if (workers < 2) {
            return null;
        }
        final long totalBytes = totalBytes(items);
        long targetPerProcess = Math.max(1, totalBytes / workers);

        List<List<Item>> chunks = new ArrayList<List<Item>>();
        for (int i = 0; i < workers; i++) {
            chunks.add(new ArrayList<Item>());
        }
        int index = 0;
        long current = 0;
        for (Item item : items) {
            if (current >= targetPerProcess && index + 1 < workers) {
                index++;
                current = 0;
            }
            chunks.get(index).add(item);
            current += Math.max(0, item.size);
        }

        // 每个分片单独记进度：子进程各自从 0 开始报，如果直接相加/覆盖会出现
        // 「进度条往回跳」。这里按分片累加，并做单调钳制。
        final java.util.concurrent.atomic.AtomicLongArray chunkBytes =
                new java.util.concurrent.atomic.AtomicLongArray(chunks.size());
        final java.util.concurrent.atomic.AtomicLongArray chunkFiles =
                new java.util.concurrent.atomic.AtomicLongArray(chunks.size());
        final AtomicLong lastReported = new AtomicLong(0);
        final AtomicLong lastReportAt = new AtomicLong(0);
        final java.util.concurrent.atomic.AtomicReference<String> lastName =
                new java.util.concurrent.atomic.AtomicReference<String>("");
        final AtomicLong totalFiles = new AtomicLong(items.size());
        final AtomicLong doneFiles = new AtomicLong();
        final List<Process> running = java.util.Collections.synchronizedList(new ArrayList<Process>());
        final AtomicBoolean failed = new AtomicBoolean(false);
        final StringBuilder failure = new StringBuilder();

        List<Thread> threads = new ArrayList<Thread>();
        for (int chunkIndex = 0; chunkIndex < chunks.size(); chunkIndex++) {
            final List<Item> part = chunks.get(chunkIndex);
            if (part.isEmpty()) {
                continue;
            }
            final int slot = chunkIndex;
            Thread thread = new Thread(new Runnable() {
                @Override
                public void run() {
                    File manifest = null;
                    Process process = null;
                    try {
                        List<BatchWorker.BatchItemView> views = new ArrayList<BatchWorker.BatchItemView>();
                        for (Item item : part) {
                            BatchWorker.BatchItemView view = new BatchWorker.BatchItemView();
                            view.url = item.url;
                            view.fallback = item.fallback;
                            view.dest = item.dest.getAbsolutePath();
                            view.size = item.size;
                            view.sha1 = item.sha1;
                            view.name = item.label == null ? item.dest.getName() : item.label;
                            views.add(view);
                        }
                        manifest = File.createTempFile("mc-batch-", ".json");
                        FileOutputStream out = new FileOutputStream(manifest);
                        try {
                            out.write(BatchWorker.buildManifest(views,
                                    Math.max(6, concurrencyPerProcess), true).getBytes("UTF-8"));
                        } finally {
                            out.close();
                        }
                        List<String> command = new ArrayList<String>();
                        command.add(javaExecutable());
                        command.add("-cp");
                        command.add(launcherJar().getAbsolutePath());
                        command.add("com.forgottenmelody.Boot");
                        command.add("--batch-worker");
                        command.add(manifest.getAbsolutePath());
                        ProcessBuilder builder = new ProcessBuilder(command);
                        builder.redirectErrorStream(true);
                        process = builder.start();
                        running.add(process);
                        BufferedReader reader = new BufferedReader(
                                new InputStreamReader(process.getInputStream(), "UTF-8"));
                        String line;
                        while ((line = reader.readLine()) != null) {
                            if (line.startsWith("PROGRESS ")) {
                                String[] parts = line.split(" ", 6);
                                if (parts.length >= 5) {
                                    try {
                                        long done = Long.parseLong(parts[1]);
                                        long filesDone = Long.parseLong(parts[3]);
                                        chunkBytes.set(slot, done);
                                        chunkFiles.set(slot, filesDone);
                                        reportProgress(progress, chunkBytes, chunkFiles,
                                                lastReported, lastReportAt, lastName, totalBytes,
                                                totalFiles.get(), 0,
                                                parts.length > 5 ? parts[5] : "");
                                    } catch (NumberFormatException ignored) {
                                        // 忽略坏行
                                    }
                                }
                            } else if (line.startsWith("DONE ")) {
                                String[] parts = line.split(" ", 3);
                                if (parts.length >= 2 && "ok".equals(parts[1])) {
                                    long bytes = 0;
                                    for (Item item : part) {
                                        bytes += Math.max(0, item.size);
                                    }
                                    // 未知大小时 item.size 为 0：只增不减地合并，
                                    // 不能用 0 覆盖子进程已经报上来的真实字节数
                                    chunkBytes.set(slot, Math.max(bytes, chunkBytes.get(slot)));
                                    chunkFiles.set(slot, Math.max(part.size(), chunkFiles.get(slot)));
                                    reportProgress(progress, chunkBytes, chunkFiles,
                                            lastReported, lastReportAt, lastName, totalBytes,
                                            totalFiles.get(), 0, "");
                                } else {
                                    failed.set(true);
                                    synchronized (failure) {
                                        if (failure.length() == 0) {
                                            failure.append(parts.length > 2 ? parts[2] : "子进程失败");
                                        }
                                    }
                                }
                            }
                        }
                        process.waitFor();
                        if (process.exitValue() != 0) {
                            failed.set(true);
                        }
                    } catch (Exception e) {
                        failed.set(true);
                        synchronized (failure) {
                            if (failure.length() == 0) {
                                failure.append(e.toString());
                            }
                        }
                    } finally {
                        if (process != null) {
                            running.remove(process);
                        }
                        if (manifest != null) {
                            manifest.delete();
                        }
                    }
                }
            }, "mc-batch-proc");
            thread.setDaemon(true);
            threads.add(thread);
            thread.start();
        }

        long lastCheck = System.currentTimeMillis();
        for (Thread thread : threads) {
            while (thread.isAlive()) {
                thread.join(200);
                if (cancel != null && cancel.isCancelled()) {
                    synchronized (running) {
                        for (Process process : running) {
                            process.destroy();
                        }
                    }
                    throw new java.io.IOException("已取消下载");
                }
                if (System.currentTimeMillis() - lastCheck > 1000) {
                    lastCheck = System.currentTimeMillis();
                }
                if (failed.get()) {
                    synchronized (running) {
                        for (Process process : running) {
                            process.destroy();
                        }
                    }
                    throw new java.io.IOException("多进程下载失败："
                            + (failure.length() == 0 ? "子进程退出" : failure.toString()));
                }
            }
        }
        int ok = 0;
        for (Item item : items) {
            if (item.dest != null && item.dest.isFile()
                    && (item.size <= 0 || item.dest.length() == item.size)) {
                ok++;
            }
        }
        long finalBytes = 0;
        for (int i = 0; i < chunkBytes.length(); i++) {
            finalBytes += chunkBytes.get(i);
        }
        if (progress != null) {
            if (totalBytes > 0) {
                progress.onProgress(Math.max(finalBytes, totalBytes), Math.max(1, totalBytes),
                        totalFiles.get(), Math.max(1, totalFiles.get()), "");
            } else {
                progress.onProgress(totalFiles.get(), Math.max(1, totalFiles.get()),
                        totalFiles.get(), Math.max(1, totalFiles.get()), "");
            }
        }
        return ok;
    }

    /**
     * 汇总各分片进度并回调。
     *
     * <p>三个要点：
     * <ol>
     *   <li>跨分片**累加**（子进程各自从 0 报，直接覆盖会来回跳）；</li>
     *   <li>**单调钳制**：永远不小于上次汇报值，进度条不会倒退；</li>
     *   <li>**节流**：最多 5 次/秒，避免几百个 PROGRESS 行把 EDT 刷爆。</li>
     * </ol>
     */
    private static void reportProgress(Progress progress,
                                       java.util.concurrent.atomic.AtomicLongArray chunkBytes,
                                       java.util.concurrent.atomic.AtomicLongArray chunkFiles,
                                       AtomicLong lastReported, AtomicLong lastReportAt,
                                       java.util.concurrent.atomic.AtomicReference<String> lastName,
                                       long totalBytes, long filesTotal, long extraBytes,
                                       String name) {
        if (progress == null) {
            return;
        }
        long now = System.currentTimeMillis();
        long done = extraBytes;
        long files = 0;
        for (int i = 0; i < chunkBytes.length(); i++) {
            done += chunkBytes.get(i);
            files += chunkFiles.get(i);
        }
        long scale = totalBytes;
        long value = done;
        if (totalBytes <= 0) {
            // 只知道文件数（没有 size）：用文件数当进度，界面才不会一直显示 0%
            scale = Math.max(1, filesTotal);
            value = files;
        } else if (done > totalBytes) {
            value = totalBytes;
        }
        long previous = lastReported.get();
        // 「当前文件」变化时即使字节数没涨也要刷新状态行（否则一直显示第一个文件名）
        boolean nameChanged = name != null && !name.isEmpty()
                && !name.equals(lastName.get());
        if (!nameChanged && value <= previous) {
            return;
        }
        if (!nameChanged && now - lastReportAt.get() < 200 && value < scale) {
            return;
        }
        if (nameChanged) {
            lastName.set(name);
        }
        lastReported.set(Math.max(previous, value));
        lastReportAt.set(now);
        progress.onProgress(Math.max(previous, value), Math.max(1, scale),
                Math.min(files, filesTotal), Math.max(1, filesTotal), name);
    }

    private static String javaExecutable() {
        String home = System.getProperty("java.home");
        String name = com.forgottenmelody.mc.MinecraftLauncher.isWindows() ? "java.exe" : "java";
        File file = new File(new File(home, "bin"), name);
        return file.isFile() ? file.getAbsolutePath() : name;
    }

    /** 统计数据总量（供调用方展示）。 */
    public static long totalBytes(List<Item> items) {
        long total = 0;
        for (Item item : items) {
            total += Math.max(0, item.size);
        }
        return total;
    }
}
