/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.plugin.api;

import com.forgottenmelody.core.Engine;

import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 进程内 Java 插件与启动器交互的上下文。
 *
 * <p>与 Python 插件一样，{@link #call(String, Map)} 仍受 plugin.json 能力白名单约束；
 * 同时提供宿主事件、界面注册、插件数据和 {@link #engine()}，供可信 Java 插件做
 * 更深层的集成。Java 插件与启动器同 JVM 运行，权限等同宿主进程，不做沙箱隔离。
 */
public interface JavaPluginContext {

    String pluginId();

    File pluginDir();

    File dataDir();

    /** 宿主核心引擎；可直接访问公开方法/事件总线，但请自行遵守兼容性约束。 */
    Engine engine();

    boolean hasCapability(String capability);

    /** 以能力白名单校验后调用宿主 JSON-RPC 方法，返回 result 对象。 */
    Object call(String method, Map<String, Object> params) throws Exception;

    void log(String message);

    Object readData(String key);

    void writeData(String key, Object value) throws Exception;

    List<String> listData();

    /** 订阅宿主事件（在插件事件线程中回调）。 */
    void subscribe(String type, Consumer<Map<String, Object>> handler);

    void unsubscribe(String type);

    /** 向宿主事件总线广播自定义事件。 */
    void emit(String type, Map<String, Object> data);

    /**
     * 注册跨界面按钮；需要 plugin.json 声明 {@code plugin.ui} 能力。
     *
     * @param targets 目标界面：desktop / retro / web / tui；不传则注册到全部
     */
    void registerButton(String id, String title, Consumer<String> handler, String... targets);

    /** 注册或更新纯文本页面；需要 {@code plugin.ui} 能力。 */
    void registerPage(String id, String title, String text, String... targets);

    /** 移除单个界面项目；id 为空时移除本插件全部界面项目。 */
    void removeUi(String id);
}
