/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import com.forgottenmelody.mc.*;
import java.io.File;

public final class LoaderLegacyTest {
    public static void main(String[] args) throws Exception {
        File game = new File(args[0]);
        String mc = args[1];
        String loader = args[2];
        long start = System.currentTimeMillis();
        ModLoaders.Result r = ModLoaders.install(ModLoaders.Type.FORGE, mc, loader, game, "", 8,
                new ModLoaders.Listener() {
                    public void onLog(String s) { System.out.println("[log] " + s); }
                    public void onStatus(String s) { System.out.println("[status] " + s); }
                    public void onProgress(long d, long t) { }
                }, null, DownloadSources.byId("official"));
        System.out.println("OK id=" + r.versionId + " elapsed=" + (System.currentTimeMillis() - start) + "ms");
        File json = new File(new File(new File(game, "versions"), r.versionId), r.versionId + ".json");
        System.out.println("json=" + json.isFile() + " size=" + (json.isFile() ? json.length() : 0));
    }
}
