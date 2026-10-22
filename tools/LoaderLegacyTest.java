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
