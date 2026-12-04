/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import com.forgottenmelody.download.HttpUtil;
import com.forgottenmelody.mc.*;
import java.io.File;
import java.util.*;

public final class BulkTest {
    public static void main(String[] args) throws Exception {
        File dir = new File(args[0]);
        dir.mkdirs();
        String loader = "fabric";
        String mc = "1.20.1";
        String[] slugs = {"sodium", "iris", "jei", "ferrite-core"};
        List<Modrinth.Version> targets = new ArrayList<Modrinth.Version>();
        for (String slug : slugs) {
            Modrinth.Version v = Modrinth.newest(Modrinth.versions(slug, loader, mc));
            if (v != null) {
                targets.add(v);
                System.out.println("target " + slug + " -> " + v.fileName + " (" + v.size + ")");
            }
        }
        long t = System.currentTimeMillis();
        final long[] lastPrint = {0};
        List<File> files = Modrinth.installAll(targets, dir, 4, new HttpUtil.ProgressCallback() {
            public void onProgress(long done, long total) {
                long now = System.currentTimeMillis();
                if (now - lastPrint[0] > 700) {
                    lastPrint[0] = now;
                    System.out.println("  progress " + done + "/" + total
                            + " (" + (done * 100 / Math.max(1, total)) + "%)");
                }
            }
        }, null);
        System.out.println("files=" + files.size() + " elapsed=" + (System.currentTimeMillis() - t) + "ms");
        for (File f : files) System.out.println("  " + f.getName() + " " + f.length());
        long t2 = System.currentTimeMillis();
        Modrinth.installAll(targets, dir, 4, null, null);
        System.out.println("second run (all cached)=" + (System.currentTimeMillis() - t2) + "ms");
    }
}
