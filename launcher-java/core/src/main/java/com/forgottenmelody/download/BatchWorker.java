/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.download;

import com.forgottenmelody.util.Json;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 多进程下载的子进程入口（松散 class，可被 {@code java -cp launcher.jar} 直接启动）。
 *
 * <p>父进程（{@link MultiProcessDownloader}）把一批文件写成 JSON 文件，然后用
 * {@code java -cp launcher.jar com.forgottenmelody.download.BatchWorker <json>} 启动它。
 * 子进程复用 Rust 批量下载器（多连接分段 + 镜像回退 + 校验），把进度打到 stdout，
 * 父进程汇总。这样整合包里几百个文件可以由多个进程同时下载，避免单进程/单连接的吞吐上限。
 *
 * <p>协议（每行）：
 * <pre>
 * PROGRESS &lt;done&gt; &lt;total&gt; &lt;filesDone&gt; &lt;filesTotal&gt; &lt;name&gt;
 * DONE ok|fail &lt;detail&gt;
 * </pre>
 */
public final class BatchWorker {

    private BatchWorker() {
    }

    public static void main(String[] args) {
        if (args.length < 1) {
            System.out.println("DONE fail 缺少清单文件");
            System.exit(2);
        }
        try {
            File file = new File(args[0]);
            byte[] bytes = new byte[(int) Math.min(Integer.MAX_VALUE, file.length())];
            java.io.InputStream in = new java.io.FileInputStream(file);
            int read = 0;
            try {
                while (read < bytes.length) {
                    int n = in.read(bytes, read, bytes.length - read);
                    if (n < 0) {
                        break;
                    }
                    read += n;
                }
            } finally {
                in.close();
            }
            String json = new String(read == bytes.length ? bytes
                    : java.util.Arrays.copyOf(bytes, read), "UTF-8");
            String result = NativeCore.downloadBatch(json, new NativeCore.Callback() {
                @Override
                public boolean onProgress(long done, long total, long filesDone, long filesTotal,
                                          String current) {
                    System.out.println("PROGRESS " + done + " " + total + " " + filesDone + " "
                            + filesTotal + " " + (current == null ? "" : current));
                    System.out.flush();
                    return false;
                }

                @Override
                public void onLog(String line) {
                    // 子进程不逐行转发日志，父进程只看进度与结果
                }
            });
            Map<String, Object> m = result == null ? null : Json.obj(Json.parse(result));
            boolean ok = m != null && Boolean.TRUE.equals(m.get("ok"));
            System.out.println("DONE " + (ok ? "ok" : "fail") + " "
                    + (ok ? "" : Json.str(m == null ? null : m.get("error"), "")));
            System.out.flush();
            System.exit(ok ? 0 : 1);
        } catch (Throwable t) {
            System.out.println("DONE fail " + t);
            System.exit(3);
        }
    }

    /** 供父进程构造清单：把下载项转成 BatchWorker 需要的 JSON。 */
    public static String buildManifest(List<BatchItemView> items, int concurrency, boolean verify) {
        List<Object> files = new ArrayList<Object>();
        for (BatchItemView item : items) {
            Map<String, Object> f = new java.util.LinkedHashMap<String, Object>();
            f.put("url", item.url);
            f.put("fallback", item.fallback);
            f.put("dest", item.dest);
            f.put("size", item.size);
            f.put("sha1", item.sha1);
            f.put("name", item.name);
            files.add(f);
        }
        Map<String, Object> root = new java.util.LinkedHashMap<String, Object>();
        root.put("concurrency", concurrency);
        root.put("verify", verify);
        root.put("files", files);
        return Json.stringify(root);
    }

    /** 清单里的一个下载项（避免与父进程的 BulkDownload.Item 互相依赖）。 */
    public static final class BatchItemView {
        public String url;
        public String fallback;
        public String dest;
        public long size;
        public String sha1;
        public String name;
    }
}
