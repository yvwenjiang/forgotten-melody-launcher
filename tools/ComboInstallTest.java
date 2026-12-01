/*
 * 忘却的旋律启动器重制版 — Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
 * 全文见项目根目录 LICENSE；第三方组件与原版素材的版权说明见 NOTICE。
 *
 * 本程序不含任何担保，甚至不含适销性或特定用途适用性的默示担保。
 */

import com.forgottenmelody.download.HttpUtil;
import com.forgottenmelody.mc.DownloadSource;
import com.forgottenmelody.mc.DownloadSources;
import com.forgottenmelody.mc.MinecraftLauncher;
import com.forgottenmelody.mc.ModLoaders;

import java.io.File;

/** 验证「先装基础版本、再附带加载器」这一条组合安装流水线。 */
public final class ComboInstallTest {
    public static void main(String[] args) throws Exception {
        File gameDir = new File(args[0]);
        String mc = args[1];
        ModLoaders.Type type = args.length > 2 && !args[2].isEmpty()
                ? ModLoaders.Type.valueOf(args[2]) : null;
        String loader = args.length > 3 ? args[3] : "";

        MinecraftLauncher.Config cfg = new MinecraftLauncher.Config();
        cfg.gameDir = gameDir;
        cfg.versionId = mc;
        cfg.segments = 24;
        cfg.source = DownloadSources.byId(args.length > 4 ? args[4] : "bmclapi");
        HttpUtil.CancelCheck cancel = new HttpUtil.CancelCheck() {
            @Override
            public boolean isCancelled() {
                return false;
            }
        };

        long t0 = System.currentTimeMillis();
        MinecraftLauncher.Prepared base = MinecraftLauncher.prepare(cfg,
                new MinecraftLauncher.Listener() {
                    @Override
                    public void onLog(String line) {
                        System.out.println("[base] " + line);
                    }

                    @Override
                    public void onStatus(String status) {
                        System.out.println("[base] " + status);
                    }

                    @Override
                    public void onProgress(long done, long total) {
                    }
                }, cancel);
        System.out.println("base=" + base.versionId + " cp=" + base.command.size()
                + " (" + (System.currentTimeMillis() - t0) + " ms)");

        String installed = mc;
        if (type != null) {
            ModLoaders.Result r = ModLoaders.install(type, mc, loader, gameDir, null, 24,
                    new ModLoaders.Listener() {
                        @Override
                        public void onLog(String line) {
                            System.out.println("[loader] " + line);
                        }

                        @Override
                        public void onStatus(String status) {
                            System.out.println("[loader] " + status);
                        }

                        @Override
                        public void onProgress(long done, long total) {
                        }
                    }, cancel, DownloadSources.byId(args.length > 4 ? args[4] : "bmclapi"));
            installed = r.versionId;
            System.out.println("loader=" + installed + " (" + (System.currentTimeMillis() - t0) + " ms)");
        }

        MinecraftLauncher.Config launch = new MinecraftLauncher.Config();
        launch.gameDir = gameDir;
        launch.versionId = installed;
        launch.segments = 24;
        launch.source = DownloadSources.byId(args.length > 4 ? args[4] : "bmclapi");
        MinecraftLauncher.Prepared p = MinecraftLauncher.prepare(launch,
                new MinecraftLauncher.Listener() {
                    @Override
                    public void onLog(String line) {
                    }

                    @Override
                    public void onStatus(String status) {
                    }

                    @Override
                    public void onProgress(long done, long total) {
                    }
                }, cancel);
        System.out.println("OK version=" + p.versionId + " command=" + p.command.size()
                + " natives=" + p.nativesDir + " total=" + (System.currentTimeMillis() - t0) + " ms");
        System.exit(0);
    }
}
