import com.forgottenmelody.mc.*;
import java.io.File;

public final class PackFormatTest {
    public static void main(String[] args) throws Exception {
        File game = new File(args[0]);
        for (int i = 1; i < args.length; i++) {
            File pack = new File(args[i]);
            System.out.println("== " + pack.getName());
            Modpack.Result info = Modpack.describe(pack);
            System.out.println("   format=" + info.format.label + " name=" + info.packName
                    + " ver=" + info.packVersion + " mc=" + info.mcVersion
                    + " loader=" + info.loaderName + " files=" + info.files + " id=" + info.packId);
            try {
                Modpack.Result r = Modpack.install(pack, game, "", 8,
                        DownloadSources.byId("official"), null, "26.1.1",
                        new Modpack.Listener() {
                            public void onLog(String s) { System.out.println("   [log] " + s); }
                            public void onStatus(String s) { System.out.println("   [status] " + s); }
                            public void onProgress(long d, long t) { }
                        }, null);
                System.out.println("   OK id=" + r.packId + " instance=" + r.instanceDir
                        + " files=" + r.files);
                File mods = new File(r.instanceDir, "mods");
                System.out.println("   mods=" + Mods.list(mods).size()
                        + " versionJson=" + new File(new File(new File(game, "versions"), r.packId),
                        r.packId + ".json").isFile());
            } catch (Exception e) {
                System.out.println("   FAIL: " + e.getMessage());
            }
        }
    }
}
