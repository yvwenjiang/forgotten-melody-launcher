/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.plugin;

import com.forgottenmelody.core.Dispatcher;
import com.forgottenmelody.core.Engine;
import com.forgottenmelody.core.PluginStore;
import com.forgottenmelody.plugin.api.JavaPluginContext;
import com.forgottenmelody.util.Json;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/** 进程内 Java 插件上下文实现。 */
final class JavaPluginContextImpl implements JavaPluginContext {

    private static final String[] TARGETS = {"desktop", "retro", "web", "tui"};

    private final PluginProcess process;
    private final PluginManifest manifest;
    private final PluginStore store;
    private final Engine engine;
    private final Dispatcher dispatcher;
    private final PluginUiRegistry ui;
    private final Executor executor;
    private final Map<String, Consumer<String>> buttons =
            new ConcurrentHashMap<String, Consumer<String>>();
    private final Map<String, List<Consumer<Map<String, Object>>>> handlers =
            new ConcurrentHashMap<String, List<Consumer<Map<String, Object>>>>();

    JavaPluginContextImpl(PluginProcess process, Engine engine, Dispatcher dispatcher,
                          PluginUiRegistry ui, Executor executor) {
        this.process = process;
        this.manifest = process.manifest();
        this.store = process.store();
        this.engine = engine;
        this.dispatcher = dispatcher;
        this.ui = ui;
        this.executor = executor;
    }

    @Override
    public String pluginId() {
        return manifest.id;
    }

    @Override
    public File pluginDir() {
        return process.dir();
    }

    @Override
    public File dataDir() {
        return store.dir();
    }

    @Override
    public Engine engine() {
        return engine;
    }

    @Override
    public boolean hasCapability(String capability) {
        return capability != null && manifest.capabilities.contains(capability);
    }

    @Override
    public Object call(String method, Map<String, Object> params) throws Exception {
        Map<String, Object> request = new LinkedHashMap<String, Object>();
        request.put("jsonrpc", "2.0");
        request.put("id", Long.valueOf(System.nanoTime()));
        request.put("method", method == null ? "" : method);
        request.put("params", params == null ? new LinkedHashMap<String, Object>() : params);
        String response = dispatcher.handle(Json.stringify(request));
        Map<String, Object> parsed = Json.obj(Json.parse(response));
        if (parsed == null) {
            throw new IOException("宿主返回了无效响应");
        }
        if (parsed.get("error") != null) {
            Map<String, Object> error = Json.obj(parsed.get("error"));
            long code = error == null ? -32000 : Json.lng(error.get("code"), -32000);
            String message = error == null ? "调用失败" : Json.str(error.get("message"), "调用失败");
            throw new IOException("[" + code + "] " + message);
        }
        return parsed.get("result");
    }

    @Override
    public void log(String message) {
        process.log("[" + manifest.id + "] " + (message == null ? "" : message));
    }

    @Override
    public Object readData(String key) {
        return store.read(key);
    }

    @Override
    public void writeData(String key, Object value) throws Exception {
        store.write(key, value);
    }

    @Override
    public List<String> listData() {
        return store.list();
    }

    @Override
    public void subscribe(String type, Consumer<Map<String, Object>> handler) {
        if (type == null || type.trim().isEmpty()) {
            throw new IllegalArgumentException("事件类型不能为空");
        }
        if (handler == null) {
            throw new IllegalArgumentException("事件回调不能为空");
        }
        List<Consumer<Map<String, Object>>> list = handlers.get(type);
        if (list == null) {
            list = new CopyOnWriteArrayList<Consumer<Map<String, Object>>>();
            List<Consumer<Map<String, Object>>> existing =
                    handlers.putIfAbsent(type, list);
            if (existing != null) {
                list = existing;
            }
        }
        list.add(handler);
        dispatcher.subscribe(type);
    }

    @Override
    public void unsubscribe(String type) {
        if (type == null || type.trim().isEmpty()) {
            return;
        }
        handlers.remove(type);
        dispatcher.unsubscribe(type);
    }

    @Override
    public void emit(String type, Map<String, Object> data) {
        if (type == null || type.trim().isEmpty()) {
            return;
        }
        engine.emit(type, data == null ? new LinkedHashMap<String, Object>() : data);
    }

    @Override
    public void registerButton(String id, String title, Consumer<String> handler,
                               String... targets) {
        requireUiCapability();
        if (handler == null) {
            throw new IllegalArgumentException("按钮回调不能为空");
        }
        Map<String, Object> data = new LinkedHashMap<String, Object>();
        data.put("id", id);
        data.put("type", "button");
        data.put("title", title);
        data.put("action", id);
        data.put("targets", targetList(targets));
        ui.register(manifest.id, data);
        buttons.put(id, handler);
    }

    @Override
    public void registerPage(String id, String title, String text, String... targets) {
        requireUiCapability();
        Map<String, Object> data = new LinkedHashMap<String, Object>();
        data.put("id", id);
        data.put("type", "page");
        data.put("title", title);
        data.put("text", text);
        data.put("targets", targetList(targets));
        ui.register(manifest.id, data);
        buttons.remove(id);
    }

    @Override
    public void removeUi(String id) {
        ui.remove(id == null ? "" : id);
        if (id == null || id.isEmpty()) {
            buttons.clear();
        } else {
            buttons.remove(id);
        }
    }

    private void requireUiCapability() {
        if (!manifest.capabilities.contains("plugin.ui")) {
            throw new IllegalStateException("Java 插件注册界面需要声明 plugin.ui 能力");
        }
    }

    private static List<String> targetList(String... targets) {
        List<String> out = new ArrayList<String>();
        if (targets == null || targets.length == 0) {
            Collections.addAll(out, TARGETS);
        } else {
            Collections.addAll(out, targets);
        }
        return out;
    }

    /** 由 PluginProcess 在宿主界面触发按钮时调用；已由宿主的 ui.permitsButton 校验。 */
    void fireButton(String target, String id) {
        Consumer<String> handler = buttons.get(id);
        if (handler == null) {
            return;
        }
        try {
            handler.accept(target);
        } catch (Throwable t) {
            log("按钮 " + id + " 回调失败：" + t);
        }
    }

    /** 接收 Engine 推送的事件帧（event.emit 通知）。 */
    void onFrame(String frame) {
        final String type;
        final Map<String, Object> data;
        try {
            Map<String, Object> message = Json.obj(Json.parse(frame));
            if (message == null || !"event.emit".equals(Json.str(message.get("method"), ""))) {
                return;
            }
            Map<String, Object> params = Json.obj(message.get("params"));
            if (params == null) {
                return;
            }
            type = Json.str(params.get("type"), "");
            Map<String, Object> raw = Json.obj(params.get("data"));
            data = raw == null ? new LinkedHashMap<String, Object>() : raw;
        } catch (Exception e) {
            return;
        }
        final List<Consumer<Map<String, Object>>> list =
                new ArrayList<Consumer<Map<String, Object>>>();
        List<Consumer<Map<String, Object>>> direct = handlers.get(type);
        if (direct != null) {
            list.addAll(direct);
        }
        List<Consumer<Map<String, Object>>> all = handlers.get("*");
        if (all != null) {
            list.addAll(all);
        }
        for (final Consumer<Map<String, Object>> handler : list) {
            try {
                executor.execute(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            handler.accept(data);
                        } catch (Throwable t) {
                            log("事件 " + type + " 回调失败：" + t);
                        }
                    }
                });
            } catch (Exception e) {
                log("事件 " + type + " 调度失败：" + e);
            }
        }
    }

    void close() {
        handlers.clear();
        buttons.clear();
    }
}
