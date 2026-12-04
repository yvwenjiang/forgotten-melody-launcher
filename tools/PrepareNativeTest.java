/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import com.forgottenmelody.auth.AuthResult;
import com.forgottenmelody.mc.DownloadSources;
import com.forgottenmelody.mc.MinecraftLauncher;

import java.io.File;

public final class PrepareNativeTest {
    public static void main(String[] args) throws Exception {
        MinecraftLauncher.Config cfg = new MinecraftLauncher.Config();
        cfg.gameDir = new File(args.length > 0 ? args[0] : "/tmp/native-e2e");
        cfg.versionId = args.length > 1 ? args[1] : "1.8.9";
        cfg.memoryMB = 1024;
        cfg.segments = 16;
        cfg.source = DownloadSources.byId("bmclapi");
        cfg.auth = new AuthResult("0", "0", "00000000000000000000000000000001",
                "Steve", "mojang", null);

        long start = System.currentTimeMillis();
        MinecraftLauncher.Prepared prepared = MinecraftLauncher.prepare(cfg, new MinecraftLauncher.Listener() {
            @Override
            public void onLog(String line) {
                System.out.println("[log] " + line);
            }

            @Override
            public void onStatus(String status) {
                System.out.println("[status] " + status);
            }

            @Override
            public void onProgress(long downloaded, long total) {
            }
        }, null);
        System.out.println("id=" + prepared.versionId + " natives=" + prepared.nativesDir
                + " assets=" + prepared.assetsRoot);
        System.out.println("args=" + prepared.command.size());
        for (int i = 0; i < prepared.command.size(); i++) {
            System.out.println("  [" + i + "] " + prepared.command.get(i));
        }
        System.out.println("elapsed=" + (System.currentTimeMillis() - start) + "ms");
    }
}
