/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import com.forgottenmelody.download.NativeCore;

import java.io.File;

/**
 * 下载速度基准：用 Rust 核心安装一个版本，统计耗时 / 字节数 / 并发。
 *
 * 用法：java -cp classes:. SpeedTest <gameDir> <versionId> [concurrency]
 */
public final class SpeedTest {
    public static void main(String[] args) throws Exception {
        String gameDir = args[0];
        String version = args[1];
        int concurrency = args.length > 2 ? Integer.parseInt(args[2]) : 4;
        new File(gameDir).mkdirs();
        if (!NativeCore.isAvailable()) {
            System.out.println("native core unavailable");
            System.exit(2);
        }
        String json = "{\"gameDir\":\"" + new File(gameDir).getAbsolutePath().replace("\\", "/") + "\","
                + "\"versionId\":\"" + version + "\","
                + "\"concurrency\":" + concurrency + ","
                + "\"verifySha1\":true,"
                + "\"platformOs\":\"" + (System.getProperty("os.name").toLowerCase().contains("win") ? "windows" : "linux") + "\","
                + "\"arch\":\"x64\","
                + "\"source\":{\"id\":\"official\",\"libraries\":\"https://libraries.minecraft.net\","
                + "\"resources\":\"https://resources.download.minecraft.net\","
                + "\"launchermeta\":\"https://launchermeta.mojang.com\","
                + "\"pistonData\":\"https://piston-data.mojang.com\"}}";
        final long[] bytes = {0};
        final long[] last = {System.currentTimeMillis()};
        final long start = System.currentTimeMillis();
        String result = NativeCore.install(json, new NativeCore.Callback() {
            @Override
            public boolean onProgress(long done, long total, long filesDone, long filesTotal,
                                      String current) {
                bytes[0] = Math.max(bytes[0], done);
                return false;
            }

            @Override
            public void onLog(String line) {
                if (line.contains("开始下载") || line.contains("下载完成") || line.contains("运行库")) {
                    System.out.println("[log] " + line);
                }
            }
        });
        long ms = System.currentTimeMillis() - start;
        boolean ok = result != null && result.contains("\"ok\":true");
        System.out.printf("ok=%s elapsed=%.1fs bytes=%.1fMB speed=%.2fMB/s%n",
                ok, ms / 1000.0, bytes[0] / 1048576.0, bytes[0] / 1048576.0 / (ms / 1000.0));
        if (!ok) {
            System.out.println(result);
        }
    }
}
