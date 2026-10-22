import com.forgottenmelody.mc.DownloadSources;
import com.forgottenmelody.mc.VersionManifest;
import java.util.List;

public final class ManifestSmoke {
    public static void main(String[] args) throws Exception {
        for (String id : new String[]{"bmclapi", "official"}) {
            long t = System.currentTimeMillis();
            List<VersionManifest.Entry> list = VersionManifest.fetch(false, DownloadSources.byId(id));
            System.out.println(id + " count=" + list.size() + " first=" + list.get(0).id
                    + " elapsed=" + (System.currentTimeMillis() - t));
            System.out.println("  url=" + list.get(0).url);
        }
    }
}
