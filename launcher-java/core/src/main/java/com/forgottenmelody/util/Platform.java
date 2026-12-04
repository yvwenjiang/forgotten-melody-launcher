/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.util;

import java.io.File;
import java.util.Locale;

/**
 * 平台与桌面环境判断——不引用 {@code java.awt}。
 *
 * <p>业务层需要知道「有没有图形界面」「能不能打开浏览器」，但直接调
 * {@code GraphicsEnvironment.isHeadless()} / {@code Desktop} 会让 core jar
 * 依赖 java.desktop，和「UI 与业务分两个 jar」的目标冲突。
 * 这里改成读系统属性与命令探测，纯 {@code java.base} 实现。
 */
public final class Platform {

    private Platform() {
    }

    public static boolean isWindows() {
        return osName().contains("win");
    }

    public static boolean isMac() {
        return osName().contains("mac") || osName().contains("darwin");
    }

    public static boolean isLinux() {
        return osName().contains("linux");
    }

    private static String osName() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
    }

    /**
     * 是否无图形环境。
     *
     * <p>判断依据（与 JDK 的规则一致，但不加载 AWT）：
     * <ul>
     *   <li>显式 {@code -Djava.awt.headless=true}；</li>
     *   <li>Windows 默认有桌面；</li>
     *   <li>macOS 默认有桌面；</li>
     *   <li>其它 Unix：没有 {@code DISPLAY} 也没有 {@code WAYLAND_DISPLAY} 就是无头
     *       （服务器、CI、SSH 会话都是这种）。</li>
     * </ul>
     */
    public static boolean isHeadless() {
        // 自测/CI：整个启动器按无界面处理，不弹任何窗口
        if (Boolean.getBoolean("mclauncher.selftest.noui")) {
            return true;
        }
        if (Boolean.getBoolean("java.awt.headless")) {
            return true;
        }
        if (isWindows() || isMac()) {
            return false;
        }
        return isEmpty(System.getenv("DISPLAY")) && isEmpty(System.getenv("WAYLAND_DISPLAY"));
    }

    /**
     * 打开系统浏览器。
     *
     * <p>不经过 {@code java.awt.Desktop}：一是避免依赖 java.desktop，
     * 二是 Desktop 在不少 Linux 精简环境里会抛 UnsupportedOperationException。
     * 直接按平台调命令，失败就返回 false（调用方据此回退到「显示地址让玩家自己点」）。
     *
     * @return 是否成功发起
     */
    public static boolean openUrl(String url) {
        if (url == null || url.isEmpty()) {
            return false;
        }
        if (Boolean.getBoolean("mclauncher.selftest.noui") || isHeadless()) {
            return false;
        }
        String[] command;
        if (isWindows()) {
            command = new String[]{"rundll32", "url.dll,FileProtocolHandler", url};
        } else if (isMac()) {
            command = new String[]{"open", url};
        } else {
            command = new String[]{"xdg-open", url};
        }
        try {
            // Java 8 没有 Redirect.DISCARD，用各平台的空设备代替，
            // 避免浏览器进程的输出把调用方的管道塞满。
            File sink = new File(isWindows() ? "NUL" : "/dev/null");
            new ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.to(sink))
                    .start();
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    /**
     * 在系统文件管理器里打开一个目录（界面模块的「打开目录」按钮）。
     *
     * <p>与 {@link #openUrl(String)} 一样不引用 {@code java.awt.Desktop}：
     * Windows 用 {@code explorer}、macOS 用 {@code open}、Linux 用 {@code xdg-open}。
     *
     * @return 是否成功发起
     */
    public static boolean openPath(File path) {
        if (path == null) {
            return false;
        }
        if (isHeadless()) {
            return false;
        }
        String target = path.getAbsolutePath();
        String[] command;
        if (isWindows()) {
            command = new String[]{"explorer", target};
        } else if (isMac()) {
            command = new String[]{"open", target};
        } else {
            command = new String[]{"xdg-open", target};
        }
        try {
            File sink = new File(isWindows() ? "NUL" : "/dev/null");
            new ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.to(sink))
                    .start();
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    private static boolean isEmpty(String value) {
        return value == null || value.trim().isEmpty();
    }
}
