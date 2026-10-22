import com.forgottenmelody.mc.*;
import java.io.File;
import java.util.List;

public final class DepsTest {
    public static void main(String[] args) throws Exception {
        File dir = new File(args[0]);
        String loader = args.length > 1 ? args[1] : "fabric";
        String mc = args.length > 2 ? args[2] : "1.20.1";
        System.out.println("before=" + Mods.list(dir).size());
        for (Mods.ModFile m : Mods.list(dir)) {
            Dependencies.Declared d = Dependencies.read(m.file);
            System.out.println("  " + m.name + " provides=" + d.provides + " deps=" + d.mods.keySet());
        }
        Modrinth.Completion c = Modrinth.completeDependencies(dir, loader, mc,
                new Modrinth.Listener() {
                    public void onLog(String s) { System.out.println("   [log] " + s); }
                    public void onStatus(String s) { System.out.println("   [status] " + s); }
                }, null, null);
        System.out.println("installed=" + c.installed.size() + " unresolved=" + c.unresolved);
        for (File f : c.installed) System.out.println("   + " + f.getName());
        System.out.println("after=" + Mods.list(dir).size());
    }
}
