/*
 * 忘却的旋律启动器重制版 — Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
 * 全文见项目根目录 LICENSE；第三方组件与原版素材的版权说明见 NOTICE。
 *
 * 本程序不含任何担保，甚至不含适销性或特定用途适用性的默示担保。
 */

import com.forgottenmelody.auth.Account;
import com.forgottenmelody.mc.DownloadSources;
import com.forgottenmelody.mc.JavaPlan;
import com.forgottenmelody.mc.JavaRuntime;
import com.forgottenmelody.mc.MinecraftLauncher;

import java.io.File;

/**
 * 真实启动：安装好的版本 + 离线账户，启动后等 N 秒再结束进程，打印游戏日志尾部。
 *
 * 用法：java -cp classes:. LaunchRealTest <gameDir> <versionId> [seconds]
 */
public final class LaunchRealTest {
    public static void main(String[] args) throws Exception {
        File gameDir = new File(args[0]);
        String version = args[1];
        int seconds = args.length > 2 ? Integer.parseInt(args[2]) : 40;

        JavaPlan plan = JavaPlan.forInstance(gameDir, version);
        JavaRuntime java = plan.pick("");
        System.out.println("plan: " + plan.summary());
        System.out.println("java: " + (java == null ? "null" : java.label()));

        MinecraftLauncher.Config cfg = new MinecraftLauncher.Config();
        cfg.gameDir = gameDir;
        cfg.versionId = version;
        cfg.memoryMB = 1024;
        cfg.segments = 6;
        cfg.javaPath = java == null ? "" : java.path;
        cfg.java64 = java == null || java.x64;
        cfg.auth = Account.offline("LaunchTester").toAuthResult();
        cfg.source = DownloadSources.OFFICIAL;
        cfg.autoChinese = true;

        final StringBuilder log = new StringBuilder();
        Middleware mw = new Middleware();
        MinecraftLauncher.LaunchHandle handle = MinecraftLauncher.launch(cfg, new MinecraftLauncher.Listener() {
            @Override
            public void onLog(String line) {
                synchronized (log) {
                    log.append(line).append('\n');
                }
            }

            @Override
            public void onStatus(String status) {
                System.out.println("[status] " + status);
            }

            @Override
            public void onProgress(long downloaded, long total) {
                // 忽略
            }
        }, null);
        System.out.println("launched");
        long deadline = System.currentTimeMillis() + seconds * 1000L;
        while (System.currentTimeMillis() < deadline && handle.isRunning()) {
            Thread.sleep(500);
        }
        boolean alive = handle.isRunning();
        System.out.println("after " + seconds + "s running=" + alive);
        for (String line : handle.tail(60)) {
            System.out.println("GAME| " + line);
        }
        System.out.println("---- launcher log ----");
        synchronized (log) {
            String text = log.toString();
            String[] lines = text.split("\n");
            int from = Math.max(0, lines.length - 40);
            for (int i = from; i < lines.length; i++) {
                System.out.println("LOG| " + lines[i]);
            }
        }
        System.out.println("gameLog=" + MinecraftLauncher.gameLogFile().getAbsolutePath()
                + " exists=" + MinecraftLauncher.gameLogFile().isFile());
        if (alive) {
            handle.stop();
        }
        System.exit(alive ? 0 : 1);
    }

    static final class Middleware {
    }
}
