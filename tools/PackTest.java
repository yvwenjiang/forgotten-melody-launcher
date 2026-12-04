/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import com.forgottenmelody.mc.*;
import java.io.File;

public final class PackTest {
    public static void main(String[] args) throws Exception {
        File pack = new File(args[0]);
        File game = new File(args[1]);
        Modpack.Result info = Modpack.describe(pack);
        System.out.println("describe: " + info.packName + " " + info.packVersion + " mc=" + info.mcVersion
                + " loader=" + info.loaderName + " files=" + info.files + " id=" + info.packId);
        Modpack.Result r = Modpack.install(pack, game, "", 8, DownloadSources.byId("official"),
                new Modpack.Listener() {
                    public void onLog(String s) { System.out.println("[log] " + s); }
                    public void onStatus(String s) { System.out.println("[status] " + s); }
                    public void onProgress(long d, long t) { }
                }, null);
        System.out.println("OK id=" + r.packId + " instance=" + r.instanceDir + " files=" + r.files
                + " bytes=" + r.bytes);
        for (Mods.ModFile m : Mods.list(new File(r.instanceDir, "mods"))) {
            System.out.println("  mod: " + m.label() + " | " + m.loader);
        }
        File versionJson = new File(new File(new File(game, "versions"), r.packId), r.packId + ".json");
        System.out.println("versionJson=" + versionJson + " exists=" + versionJson.isFile());
        System.out.println("overrides config=" + new File(r.instanceDir, "config/testpack.txt").isFile());
        System.out.println("client overrides=" + new File(r.instanceDir, "options.txt").isFile());
    }
}
