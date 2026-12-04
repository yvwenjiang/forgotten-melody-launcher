/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import com.forgottenmelody.mc.*;
import java.io.File;
import java.util.List;

public final class ComboOptiTest {
    public static void main(String[] args) throws Exception {
        File game = new File(args[0]);
        String mc = args[1];
        String loaderName = args[2];
        ModLoaders.Type type = "forge".equals(loaderName) ? ModLoaders.Type.FORGE
                : "fabric".equals(loaderName) ? ModLoaders.Type.FABRIC : null;
        String loaderVersion = args.length > 3 ? args[3] : "";
        List<OptiFine.Release> rel = OptiFine.releases(mc);
        OptiFine.Release release = OptiFine.latestStable(rel);
        System.out.println("optifine=" + (release == null ? "none" : release.label()));
        OptiFine.Result r = OptiFine.installWithLoader(game, mc, release, type, loaderVersion,
                "", 8, DownloadSources.byId("official"),
                new OptiFine.Listener() {
                    public void onLog(String s) { System.out.println("[log] " + s); }
                    public void onStatus(String s) { System.out.println("[status] " + s); }
                    public void onProgress(long d, long t) { }
                }, null);
        System.out.println("OK id=" + r.versionId + " instance=" + r.instanceDir);
        for (Mods.ModFile m : Mods.list(new File(r.instanceDir, "mods"))) {
            System.out.println("  mod: " + m.fileName() + " | " + m.loader);
        }
        File json = new File(new File(new File(game, "versions"), r.versionId), r.versionId + ".json");
        System.out.println("json=" + json.isFile());
        MinecraftLauncher.Config cfg = new MinecraftLauncher.Config();
        cfg.gameDir = game; cfg.versionId = r.versionId; cfg.instanceDir = r.instanceDir;
        cfg.memoryMB = 2048; cfg.segments = 8; cfg.source = DownloadSources.byId("official");
        MinecraftLauncher.Prepared p = MinecraftLauncher.prepare(cfg, new MinecraftLauncher.Listener() {
            public void onLog(String s) { if (s.contains("未解析")) System.out.println("!! " + s); }
            public void onStatus(String s) { }
            public void onProgress(long d, long t) { }
        }, null);
        System.out.println("args=" + p.command.size() + " unresolved=" + p.command.toString().contains("${"));
        System.out.println("gameDirToken=" + p.command.get(p.command.indexOf("--gameDir") + 1));
    }
}
