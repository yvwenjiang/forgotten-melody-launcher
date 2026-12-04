/*
 * SPDX-License-Identifier: MIT
 * Copyright (C) 2025 yvwenjiang 及贡献者
 * Copyright (c) 2026 FlashyBow2077（Voxel Launcher 原作者）
 *
 * 本文件属于「网页界面」部分，以MIT发布，全文见 LICENSES/MIT.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

/*
 * voxel-web —— 把本地网页嵌进一个 Java 窗口里（而不是丢给系统浏览器）。
 */
package com.forgottenmelody.ui.voxel;

import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.List;

/**
 * 用 JavaFX WebView 把网页嵌进一个 Java 窗口。
 *
 * <p>为什么是 JavaFX：JDK 里没有任何浏览器引擎。能「真的嵌在窗口里」的只有
 * JavaFX WebView（Oracle JDK 8 自带；OpenJDK 需要单独装 openjfx）或 JCEF
 * （要带 100 MB 级别的 Chromium）。启动器本体只有 1 MB，所以**不打进发行包**：
 *
 * <ol>
 *   <li>系统 JDK 自带 JavaFX（Oracle JDK 8、Liberica Full、装了 openjfx 的 JDK 11+）→ 直接用；</li>
 *   <li>{@code ~/.forgotten-melody/javafx/} 下有 jar（{@code scripts/get-openjfx.sh} 下载的）→ 用它；</li>
 *   <li>都没有 → 返回 false，调用方回落到系统浏览器，并打印怎么装。</li>
 * </ol>
 *
 * <p>两个刻意的约束：
 * <ul>
 *   <li><b>全部反射调用</b>：编译期不依赖 JavaFX，发行包不用带 50 MB 才构建；</li>
 *   <li><b>不碰 Swing/AWT</b>：网页模块本身是「无界面也能跑」的（有测试盯着），
 *       窗口用 JavaFX 自己的 {@code Stage}，不引入 javax.swing / java.awt。</li>
 * </ul>
 */
final class WebWindow {

    private static final String[] NEEDED = {
            "javafx.application.Platform",
            "javafx.scene.web.WebView",
            "javafx.stage.Stage",
    };

    private WebWindow() {
    }

    /** 找得到 JavaFX 就返回对应的类加载器，找不到返回 null。 */
    static ClassLoader javaFxLoader() {
        if (allPresent(WebWindow.class.getClassLoader())) {
            return WebWindow.class.getClassLoader();
        }
        File dir = runtimeDir();
        if (!dir.isDirectory()) {
            return null;
        }
        File[] jars = dir.listFiles(new java.io.FilenameFilter() {
            @Override
            public boolean accept(File d, String name) {
                return name.endsWith(".jar");
            }
        });
        if (jars == null || jars.length == 0) {
            return null;
        }
        List<URL> urls = new ArrayList<URL>();
        for (File jar : jars) {
            try {
                urls.add(jar.toURI().toURL());
            } catch (Exception ignored) {
                // 坏路径跳过：只要有一份完整的 JavaFX 就能跑
            }
        }
        ClassLoader loader = new URLClassLoader(urls.toArray(new URL[0]),
                WebWindow.class.getClassLoader());
        return allPresent(loader) ? loader : null;
    }

    /** JavaFX 运行时目录：~/.forgotten-melody/javafx/ */
    static File runtimeDir() {
        File base = new File(System.getProperty("user.home", "."), ".forgotten-melody");
        return new File(base, "javafx");
    }

    private static boolean allPresent(ClassLoader loader) {
        if (loader == null) {
            return false;
        }
        try {
            for (String name : NEEDED) {
                Class.forName(name, false, loader);
            }
            return true;
        } catch (Throwable missing) {
            return false;
        }
    }

    /**
     * 打开一个内嵌网页窗口。
     *
     * @return true 表示窗口已经起来；false 表示这台机器上没有可用的 JavaFX
     */
    static boolean open(final String url, final String title, final int width, final int height) {
        final ClassLoader loader = javaFxLoader();
        if (loader == null) {
            return false;
        }
        try {
            Class<?> platform = Class.forName("javafx.application.Platform", true, loader);
            final Method runLater = platform.getMethod("runLater", Runnable.class);

            // 窗口在 FX 线程里建。关掉「最后一个窗口关闭就退出 JVM」的默认行为：
            // 退出由启动器自己决定（和浏览器模式里点页面右上角 × 的行为对齐）。
            try {
                platform.getMethod("setImplicitExit", boolean.class).invoke(null, Boolean.FALSE);
            } catch (NoSuchMethodException ignored) {
                // JavaFX 8 也有这个方法；真没有就按默认来
            }

            Runnable build = (Runnable) Proxy.newProxyInstance(
                    WebWindow.class.getClassLoader(), new Class<?>[]{Runnable.class},
                    new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, Method method, Object[] args) {
                            if (!"run".equals(method.getName())) {
                                return null;
                            }
                            try {
                                Object stage = Class.forName("javafx.stage.Stage", true, loader)
                                        .getConstructor().newInstance();
                                Class<?> webViewClass = Class.forName(
                                        "javafx.scene.web.WebView", true, loader);
                                Object view = webViewClass.getConstructor().newInstance();
                                Class<?> sceneClass = Class.forName("javafx.scene.Scene", true, loader);
                                Object scene = sceneClass
                                        .getConstructor(Class.forName("javafx.scene.Parent", true, loader))
                                        .newInstance(view);
                                stage.getClass().getMethod("setScene", sceneClass).invoke(stage, scene);
                                stage.getClass().getMethod("setTitle", String.class)
                                        .invoke(stage, title == null ? "Voxel Launcher" : title);
                                try {
                                    stage.getClass().getMethod("setWidth", double.class)
                                            .invoke(stage, (double) width);
                                    stage.getClass().getMethod("setHeight", double.class)
                                            .invoke(stage, (double) height);
                                } catch (NoSuchMethodException ignored) {
                                    // 只有 Scene 尺寸也能显示
                                }
                                Object engine = webViewClass.getMethod("getEngine").invoke(view);
                                engine.getClass().getMethod("load", String.class).invoke(engine, url);
                                stage.getClass().getMethod("show").invoke(stage);
                            } catch (Throwable t) {
                                // 建窗口失败（常见：JavaFX 少装了 jar）→ 退回系统浏览器，
                                // 不要因为一个可选功能把整个启动器带走。
                                System.err.println("内嵌网页创建失败，改用系统浏览器：" + t);
                                com.forgottenmelody.util.Platform.openUrl(url);
                            }
                            return null;
                        }
                    });

            // 启动 JavaFX 工具包并把建窗口的任务排进去。
            // JavaFX 9+ 用 Platform.startup；JavaFX 8 只有内部的 PlatformImpl.startup。
            try {
                platform.getMethod("startup", Runnable.class).invoke(null, build);
            } catch (NoSuchMethodException older) {
                Class.forName("com.sun.javafx.application.PlatformImpl", true, loader)
                        .getMethod("startup", Runnable.class).invoke(null, build);
            }
            return true;
        } catch (Throwable t) {
            System.err.println("内嵌网页窗口启动失败：" + t);
            return false;
        }
    }
}
