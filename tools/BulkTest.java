/*
 * 忘却的旋律启动器重制版 — Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
 * 全文见项目根目录 LICENSE；第三方组件与原版素材的版权说明见 NOTICE。
 *
 * 本程序不含任何担保，甚至不含适销性或特定用途适用性的默示担保。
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
