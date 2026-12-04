/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.util;

/**
 * 把「切到界面线程」这件事从业务层解耦出来。
 *
 * <p>业务代码（下载回调、Java 扫描、引擎推送）经常需要「在界面线程上跑一下」，
 * 但它<b>不应该知道界面是 Swing</b>——否则业务就绑死了 java.desktop，
 * 也就没法单独打成无界面的 core jar。
 *
 * <p>用法：
 * <ul>
 *   <li>界面层启动时装一个 {@link Delegate}（本项目是 {@code ui/SwingUiThread}）；</li>
 *   <li>无界面场景（{@code --core-service}、批量下载子进程、单元测试）不装，
 *       所有回调<b>就地同步执行</b>——这正是 headless 语义，不需要特殊处理；</li>
 *   <li>业务层只调 {@link #run(Runnable)} 与 {@link #isUiThread()}。</li>
 * </ul>
 *
 * <p>注意：{@link Delegate} 的实现里不得再回调业务层，否则容易绕成环。
 */
public final class UiThread {

    /** 界面线程的实现，由界面层注入。 */
    public interface Delegate {
        /** 在界面线程执行；已经在界面线程时可以立即执行。 */
        void run(Runnable task);

        /** 当前线程是不是界面线程。 */
        boolean isUiThread();
    }

    private static volatile Delegate delegate;

    private UiThread() {
    }

    /**
     * 安装/卸载界面线程实现。
     *
     * @param value 界面层启动时传入；传 {@code null} 表示回到「就地执行」
     */
    public static void setDelegate(Delegate value) {
        delegate = value;
    }

    /** 当前是否已接入界面线程（headless 场景为 false）。 */
    public static boolean hasDelegate() {
        return delegate != null;
    }

    /**
     * 在界面线程执行任务。
     *
     * <p>没有界面层时直接同步执行——headless 下「界面线程」就是当前线程。
     */
    public static void run(Runnable task) {
        if (task == null) {
            return;
        }
        Delegate current = delegate;
        if (current == null) {
            task.run();
            return;
        }
        current.run(task);
    }

    /**
     * 当前线程是否界面线程。
     *
     * <p>headless 场景一律返回 {@code false}（没有界面线程可言）。
     * 业务层用它避免「在界面线程上同步等待后台结果」这类死锁。
     */
    public static boolean isUiThread() {
        Delegate current = delegate;
        return current != null && current.isUiThread();
    }
}
