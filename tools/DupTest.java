/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import com.forgottenmelody.auth.Account;
import com.forgottenmelody.mc.MinecraftLauncher;
import com.forgottenmelody.mc.Paths;

import java.io.File;

/** 复现「重复安装的版本启动失败」：分别测试别名版本与完整副本。 */
public final class DupTest {
    public static void main(String[] args) throws Exception {
        File gameDir = new File(args[0]);
        String source = args.length > 1 ? args[1] : "1.20.1";
        String alias = Paths.createAlias(gameDir, source);
        System.out.println("alias=" + alias);
        String copy = Paths.copyVersion(gameDir, source);
        System.out.println("copy=" + copy);
        int ok = 0;
        for (String id : new String[]{alias, copy}) {
            System.out.println("---- 启动 " + id + " ----");
            try {
                if (launch(gameDir, id)) {
                    ok++;
                }
            } catch (Exception e) {
                System.out.println("启动异常：" + e);
            }
        }
        System.out.println("通过 " + ok + "/2");
    }

    private static boolean launch(File gameDir, String id) throws Exception {
        MinecraftLauncher.Config cfg = new MinecraftLauncher.Config();
        cfg.gameDir = gameDir;
        cfg.versionId = id;
        cfg.memoryMB = 1024;
        cfg.segments = 4;
        cfg.javaPath = "/usr/lib/jvm/java-26-jdk/bin/java";
        cfg.java64 = true;
        cfg.auth = Account.offline("DupTester").toAuthResult();
        final StringBuilder log = new StringBuilder();
        MinecraftLauncher.LaunchHandle handle = MinecraftLauncher.launch(cfg, new MinecraftLauncher.Listener() {
            @Override
            public void onLog(String line) {
                synchronized (log) {
                    log.append(line).append('\n');
                }
            }

            @Override
            public void onStatus(String status) {
            }

            @Override
            public void onProgress(long downloaded, long total) {
            }
        }, null);
        long deadline = System.currentTimeMillis() + 15000;
        while (System.currentTimeMillis() < deadline && handle.isRunning()) {
            Thread.sleep(400);
        }
        boolean alive = handle.isRunning();
        StringBuilder tail = new StringBuilder();
        for (String line : handle.tail(8)) {
            tail.append("   | ").append(line).append('\n');
        }
        System.out.println("running=" + alive + "\n" + tail);
        if (alive) {
            handle.stop();
            return true;
        }
        synchronized (log) {
            System.out.print("launcher log tail:\n");
            String[] lines = log.toString().split("\n");
            for (int i = Math.max(0, lines.length - 8); i < lines.length; i++) {
                System.out.println("   > " + lines[i]);
            }
        }
        return false;
    }
}
