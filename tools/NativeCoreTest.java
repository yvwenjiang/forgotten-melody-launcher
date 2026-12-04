/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import com.forgottenmelody.download.NativeCore;
import com.forgottenmelody.mc.DownloadSources;
import com.forgottenmelody.util.Json;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class NativeCoreTest {
    public static void main(String[] args) throws Exception {
        System.out.println("native=" + NativeCore.isAvailable());
        String sourceJson = Json.stringify(DownloadSources.byId("bmclapi").toJson());
        String manifest = NativeCore.manifest(sourceJson, false);
        Map<String, Object> m = Json.obj(Json.parse(manifest));
        System.out.println("manifest ok=" + Json.bool(m.get("ok"), false));
        List<Object> versions = Json.list(m.get("versions"));
        System.out.println("versions=" + (versions == null ? -1 : versions.size()));
        if (versions != null && !versions.isEmpty()) {
            System.out.println("first=" + Json.str(Json.obj(versions.get(0)).get("id")));
        }

        Map<String, Object> cfg = new LinkedHashMap<String, Object>();
        cfg.put("gameDir", args.length > 0 ? args[0] : "/tmp/native-e2e");
        cfg.put("versionId", args.length > 1 ? args[1] : "1.8.9");
        cfg.put("concurrency", Integer.valueOf(16));
        cfg.put("verifySha1", Boolean.TRUE);
        cfg.put("source", DownloadSources.byId("bmclapi").toJson());
        long start = System.currentTimeMillis();
        final int[] lastPct = {-1};
        String result = NativeCore.install(Json.stringify(cfg), new NativeCore.Callback() {
            @Override
            public boolean onProgress(long done, long total, long filesDone, long filesTotal, String current) {
                int pct = total <= 0 ? 0 : (int) (done * 100 / total);
                if (pct != lastPct[0] && pct % 10 == 0) {
                    lastPct[0] = pct;
                    System.out.println("progress " + pct + "% " + filesDone + "/" + filesTotal + " " + current);
                }
                return false;
            }

            @Override
            public void onLog(String line) {
                System.out.println("[log] " + line);
            }
        });
        Map<String, Object> r = Json.obj(Json.parse(result));
        System.out.println("ok=" + Json.bool(r.get("ok"), false) + " err=" + Json.str(r.get("error")));
        if (Json.bool(r.get("ok"), false)) {
            List<Object> cp = Json.list(r.get("classpath"));
            List<Object> natives = Json.list(r.get("nativeJars"));
            System.out.println("id=" + Json.str(r.get("id")) + " cp=" + (cp == null ? -1 : cp.size())
                    + " natives=" + (natives == null ? -1 : natives.size())
                    + " assetsRoot=" + Json.str(r.get("assetsRoot"))
                    + " index=" + Json.str(r.get("assetIndexId")));
            List<Object> jvm = Json.list(r.get("jvmArguments"));
            List<Object> game = Json.list(r.get("gameArguments"));
            System.out.println("jvmArgs=" + (jvm == null ? -1 : jvm.size())
                    + " gameArgs=" + (game == null ? -1 : game.size())
                    + " legacy=" + Json.str(r.get("minecraftArguments")));
        }
        System.out.println("elapsed=" + (System.currentTimeMillis() - start) + "ms");
    }
}
