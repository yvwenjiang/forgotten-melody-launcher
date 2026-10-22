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
