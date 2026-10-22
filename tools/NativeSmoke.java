import com.forgottenmelody.download.NativeCore;
import com.forgottenmelody.mc.DownloadSources;
import com.forgottenmelody.util.Json;

public final class NativeSmoke {
    public static void main(String[] args) {
        System.out.println("available=" + NativeCore.isAvailable());
        for (String id : new String[]{"bmclapi", "official"}) {
            long t = System.currentTimeMillis();
            String r = NativeCore.manifest(Json.stringify(DownloadSources.byId(id).toJson()), false);
            System.out.println(id + " elapsed=" + (System.currentTimeMillis() - t)
                    + " prefix=" + (r.length() > 120 ? r.substring(0, 120) : r));
        }
    }
}
