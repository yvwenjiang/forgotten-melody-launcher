/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

/*
 * 忘却的旋律启动器 —— 附加界面模块共用的后台任务模型。
 *
 * <p>这个类只描述进度 / 日志 / 取消状态，不依赖 Swing/AWT。网页界面和终端界面
 * 都通过 {@link Facade#task()} 读取同一份快照，因此安装、校验、下载 Java、
 * 安装内容等耗时操作只在 core 里实现一次。
 */
package com.forgottenmelody.api;

import com.forgottenmelody.download.HttpUtil;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 一个可取消、可观察的后台任务。 */
public final class Task {

    private final Object lock = new Object();
    private final List<String> logs = new ArrayList<String>();
    private volatile String kind = "";
    private volatile String title = "";
    private volatile String status = "空闲";
    private volatile String error = "";
    private volatile boolean running;
    private volatile boolean cancelled;
    private volatile long done;
    private volatile long total;
    private volatile String result = "";
    private volatile Map<String, Object> detail = new LinkedHashMap<String, Object>();

    public boolean isRunning() {
        return running;
    }

    public boolean isCancelled() {
        return cancelled;
    }

    public String kind() {
        return kind;
    }

    public String title() {
        return title;
    }

    public String status() {
        return status;
    }

    public String error() {
        return error;
    }

    public String result() {
        return result;
    }

    public long done() {
        return done;
    }

    public long total() {
        return total;
    }

    public Map<String, Object> detail() {
        synchronized (lock) {
            return new LinkedHashMap<String, Object>(detail);
        }
    }

    public List<String> logs() {
        synchronized (lock) {
            return new ArrayList<String>(logs);
        }
    }

    public String logText(int maxLines) {
        List<String> copy = logs();
        int from = Math.max(0, copy.size() - Math.max(1, maxLines));
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < copy.size(); i++) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(copy.get(i));
        }
        return sb.toString();
    }

    /** 清空已结束任务的提示，供界面关闭结果面板。 */
    public void clear() {
        synchronized (lock) {
            if (running) {
                return;
            }
            this.kind = "";
            this.title = "";
            this.status = "空闲";
            this.error = "";
            this.result = "";
            this.done = 0;
            this.total = 0;
            this.detail.clear();
            this.logs.clear();
        }
    }

    public void begin(String kind, String title) {
        synchronized (lock) {
            this.kind = kind == null ? "" : kind;
            this.title = title == null ? "" : title;
            this.status = "正在准备…";
            this.error = "";
            this.result = "";
            this.done = 0;
            this.total = 0;
            this.cancelled = false;
            this.running = true;
            this.detail.clear();
            this.logs.clear();
        }
    }

    public void log(String line) {
        if (line == null) {
            return;
        }
        synchronized (lock) {
            logs.add(line);
            if (logs.size() > 500) {
                logs.remove(0);
            }
        }
    }

    public void status(String text) {
        if (text != null && !text.isEmpty()) {
            status = text;
        }
    }

    public void progress(long done, long total) {
        this.done = Math.max(0L, done);
        this.total = Math.max(0L, total);
    }

    public void detail(String key, Object value) {
        synchronized (lock) {
            detail.put(key, value);
        }
    }

    public void finish(String result) {
        this.result = result == null ? "" : result;
        this.status = this.result.isEmpty() ? "完成" : this.result;
        this.running = false;
        this.done = this.total > 0 ? this.total : this.done;
    }

    public void fail(String message) {
        this.error = message == null ? "操作失败" : message;
        this.status = this.error;
        this.running = false;
    }

    public void cancel() {
        cancelled = true;
        status = "正在取消…";
    }

    /** 给 launcher-core 的下载器使用的取消检查。 */
    public HttpUtil.CancelCheck cancelCheck() {
        return new HttpUtil.CancelCheck() {
            @Override
            public boolean isCancelled() {
                return cancelled;
            }
        };
    }

    /** 给 launcher-core 的进度回调。 */
    public HttpUtil.ProgressCallback progressCallback() {
        return new HttpUtil.ProgressCallback() {
            @Override
            public void onProgress(long done, long total) {
                progress(done, total);
            }
        };
    }

    /** 统一的任务状态快照（JSON 友好）。 */
    public Map<String, Object> snapshot() {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("kind", kind);
        out.put("title", title);
        out.put("status", status);
        out.put("error", error);
        out.put("result", result);
        out.put("running", Boolean.valueOf(running));
        out.put("cancelled", Boolean.valueOf(cancelled));
        out.put("done", Long.valueOf(done));
        out.put("total", Long.valueOf(total));
        out.put("detail", detail());
        out.put("logs", logs());
        return out;
    }
}
