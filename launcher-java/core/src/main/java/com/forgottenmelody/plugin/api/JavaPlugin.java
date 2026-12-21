/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.plugin.api;

/**
 * 进程内 Java 插件入口接口。
 *
 * <p>Java 插件与启动器运行在同一个 JVM 中，通过 {@link JavaPluginContext} 可以直接
 * 调用核心方法、订阅事件、注册跨界面按钮/页面并读写插件私有数据。因为与宿主同进程，
 * Java 插件拥有当前 JVM 的完整权限，不是安全沙箱；只启用可信来源的 Java 插件。
 */
public interface JavaPlugin {

    /** 插件被启用时调用；抛异常会让插件进入 FAILED 状态。 */
    default void onLoad(JavaPluginContext context) throws Exception {
    }

    /** 插件被停止或卸载时调用；即使 onLoad 失败也会尽量调用。 */
    default void onDisable() throws Exception {
    }
}
