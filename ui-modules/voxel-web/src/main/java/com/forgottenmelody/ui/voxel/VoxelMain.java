/*
 * SPDX-License-Identifier: MIT
 * Copyright (C) 2025 yvwenjiang 及贡献者
 * Copyright (c) 2026 FlashyBow2077（Voxel Launcher 原作者）
 *
 * 本文件属于「网页界面」部分，以MIT发布，全文见 LICENSES/MIT.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

/*
 * voxel-web —— 忘却的旋律启动器的 Voxel 风格网页界面（附加模块）。
 * 页面样式参考 Voxel Launcher（MIT）；Java 侧只依赖 launcher-core 公开 API。
 */
package com.forgottenmelody.ui.voxel;

import com.forgottenmelody.util.Platform;

/**
 * Voxel 风格网页界面的入口。
 *
 * <p>上游 Voxel Launcher 用 Python 起本地 HTTP 服务 + pywebview 开窗；这里换成
 * JDK 自带的 {@code com.sun.net.httpserver}，用系统浏览器打开同一个本地地址，
 * 界面资源（HTML/CSS/JS）随模块 JAR 发布。业务仍由 launcher-core 提供，不需要
 * Python、不需要 launcher-ui.jar。
 *
 * <p><b>默认把网页嵌进一个 Java 窗口</b>（JavaFX WebView）。找不到 JavaFX 时退回
 * 系统浏览器，并提示怎么装（JavaFX 约 50 MB，不打进发行包）。
 *
 * <pre>
 *   java -jar launcher-ui.jar --web                 # 内嵌窗口
 *   java -jar launcher-ui.jar --web --browser       # 强制用系统浏览器
 *   java -jar launcher-core.jar --ui-module voxel-web.jar --port 8736 --no-open
 * </pre>
 */
public final class VoxelMain {

    private VoxelMain() {
    }

    public static void main(String[] args) {
        int port = 8736;
        boolean open = true;
        boolean browser = false;
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            if ("--port".equals(arg) && i + 1 < args.length) {
                try {
                    port = Integer.parseInt(args[++i].trim());
                } catch (NumberFormatException ignored) {
                    port = 8736;
                }
            } else if ("--no-open".equals(arg)) {
                open = false;
            } else if ("--browser".equals(arg)) {
                browser = true;
            } else if ("--window".equals(arg)) {
                browser = false;
            } else if ("--help".equals(arg) || "-h".equals(arg)) {
                usage();
                return;
            } else if ("--version".equals(arg)) {
                System.out.println("voxel-web " + com.forgottenmelody.mc.MinecraftLauncher.LAUNCHER_VERSION);
                return;
            }
        }
        if (Platform.isHeadless()) {
            open = false;
        }
        try {
            com.forgottenmelody.api.Facade.get().refresh();
        } catch (Throwable ignored) {
            // 扫描失败也让界面起来，用户可以在设置里改目录。
        }
        // 起一遍附加模块（本地服务 + 插件）。幂等：Swing 界面里已经起过就直接返回。
        // 插件登记了网页接口的话（plugin.api.register），这里就是它们被接上的地方；
        // 没装插件只是少了那几个接口，界面照常能用。
        try {
            com.forgottenmelody.core.Bootstrap.start(com.forgottenmelody.api.Facade.get().config);
            String failure = com.forgottenmelody.core.Bootstrap.lastError();
            if (failure != null && !failure.isEmpty()) {
                System.out.println("附加模块提示：" + failure + "（不影响界面）");
            }
        } catch (Throwable t) {
            System.out.println("附加模块未启动：" + t + "（不影响界面）");
        }

        WebServer server = null;
        Exception last = null;
        for (int attempt = 0; attempt < 12 && server == null; attempt++) {
            try {
                server = new WebServer(port + attempt);
            } catch (Exception e) {
                last = e;
            }
        }
        if (server == null) {
            System.err.println("无法监听本地端口：" + (last == null ? "未知错误" : last.getMessage()));
            System.exit(2);
            return;
        }
        server.start();
        final WebServer running = server;
        Runtime.getRuntime().addShutdownHook(new Thread(new Runnable() {
            @Override
            public void run() {
                running.stop();
            }
        }, "voxel-web-stop"));

        String url = "http://127.0.0.1:" + server.port() + "/";
        System.out.println("Voxel Launcher（未尽之弦 Web 界面）已启动：" + url);
        if (open) {
            boolean windowed = !browser && WebWindow.open(url,
                    "Voxel Launcher · 未尽之弦  v"
                            + com.forgottenmelody.mc.MinecraftLauncher.LAUNCHER_VERSION,
                    1000, 700);
            if (!windowed) {
                if (!browser) {
                    System.out.println("内嵌网页窗口需要 JavaFX（约 50 MB，不随启动器分发）。");
                    System.out.println("  · 装一次：./scripts/get-openjfx.sh");
                    System.out.println("  · 或系统 JDK 自带 JavaFX（Oracle JDK 8 / Liberica Full）");
                    System.out.println("  · 现在先用系统浏览器打开；想强制用浏览器可加 --browser");
                }
                if (!Platform.openUrl(url)) {
                    System.out.println("没能自动打开浏览器，请手动访问上面的地址。");
                }
            }
        }
        System.out.println("（关闭页面不会退出启动器；点页面右上角 × 或按 Ctrl+C 结束）");
        try {
            server.await();
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        } finally {
            server.stop();
        }
    }

    private static void usage() {
        System.out.println("未尽之弦 · Web —— 在同一个 Java 进程里跑的本地网页界面");
        System.out.println();
        System.out.println("用法（内置，推荐）： java -jar launcher-ui.jar --web [选项]");
        System.out.println("用法（模块，兼容）： java -jar launcher-core.jar --ui-module voxel-web.jar [选项]");
        System.out.println();
        System.out.println("  --port <端口>   本地监听端口（默认 8736，占用时自动 +1 重试）");
        System.out.println("  --window        把网页嵌进 Java 窗口（默认；需要 JavaFX）");
        System.out.println("  --browser       改用系统浏览器打开");
        System.out.println("  --no-open       什么都不打开，只起本地服务");
        System.out.println("  --help          显示本帮助");
    }
}
