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
 * Rust 安装链路测试：复用目录 / 严格校验 / 取消。
 *
 * 用法：InstallTest <gameDir> <version> [reuseDir] [cancelAfterSec]
 */
public final class InstallTest {
    public static void main(String[] args) throws Exception {
        String gameDir = args[0];
        String version = args[1];
        String reuse = args.length > 2 ? args[2] : "";
        int cancelAfter = args.length > 3 ? Integer.parseInt(args[3]) : 0;
        new File(gameDir).mkdirs();
        StringBuilder json = new StringBuilder();
        json.append("{\"gameDir\":\"").append(new File(gameDir).getAbsolutePath().replace("\\", "/"))
                .append("\",\"versionId\":\"").append(version).append("\",")
                .append("\"concurrency\":8,\"verifySha1\":true,\"verifyExisting\":true,")
                .append("\"platformOs\":\"linux\",\"arch\":\"x64\",\"source\":")
                .append("{\"id\":\"official\",\"libraries\":\"https://libraries.minecraft.net\",")
                .append("\"resources\":\"https://resources.download.minecraft.net\",")
                .append("\"launchermeta\":\"https://launchermeta.mojang.com\",")
                .append("\"pistonData\":\"https://piston-data.mojang.com\"}");
        if (reuse != null && !reuse.isEmpty()) {
            json.append(",\"reuseDirs\":[\"").append(new File(reuse).getAbsolutePath().replace("\\", "/")).append("\"]");
        }
        json.append("}");
        final long start = System.currentTimeMillis();
        final long[] last = {0};
        final long[] max = {0};
        final long[] lastAt = {start};
        final StringBuilder notes = new StringBuilder();
        String result = NativeCore.install(json.toString(), new NativeCore.Callback() {
            @Override
            public boolean onProgress(long done, long total, long filesDone, long filesTotal, String current) {
                max[0] = Math.max(max[0], done);
                if (done > last[0]) {
                    last[0] = done;
                }
                return cancelAfter > 0 && System.currentTimeMillis() - start > cancelAfter * 1000L;
            }

            @Override
            public void onLog(String line) {
                if (line.contains("复用") || line.contains("校验") || line.contains("下载完成")
                        || line.contains("开始下载") || line.contains("资源对象")
                        || line.contains("失败") || line.contains("重试")) {
                    notes.append("  ").append(line).append('\n');
                }
            }
        });
        long ms = System.currentTimeMillis() - start;
        boolean ok = result != null && result.contains("\"ok\":true");
        System.out.printf("ok=%s elapsed=%.1fs bytes=%s%n", ok, ms / 1000.0,
                String.format("%.1fMB", max[0] / 1048576.0));
        System.out.print(notes);
        if (!ok) {
            System.out.println("result=" + result);
        } else {
            System.out.println("verified=" + field(result, "verified")
                    + " reused=" + field(result, "reused"));
        }
    }

    private static String field(String json, String key) {
        int at = json.indexOf("\"" + key + "\":");
        if (at < 0) {
            return "?";
        }
        int i = at + key.length() + 3;
        int end = i;
        while (end < json.length() && (Character.isDigit(json.charAt(end))
                || json.charAt(end) == '.' || json.charAt(end) == '-')) {
            end++;
        }
        return json.substring(i, end);
    }
}
