import com.forgottenmelody.Boot;
import java.lang.reflect.Field;

public final class PackedCheck {
    public static void main(String[] args) throws Exception {
        System.out.println("packedClasses=" + Boot.packedClasses());
        System.out.println("verifyAll=" + Boot.verifyAll());
        System.out.println("jarDir=" + Boot.jarDirectory());
        ClassLoader loader = Boot.loader();
        Class<?> nativeCore = Class.forName("com.forgottenmelody.download.NativeCore", true, loader);
        Field available = nativeCore.getDeclaredField("AVAILABLE");
        available.setAccessible(true);
        System.out.println("nativeAvailable=" + available.get(null));
        Class<?> cfg = Class.forName("com.forgottenmelody.mc.MinecraftLauncher$Config", true, loader);
        System.out.println("configLoaded=" + cfg.getSimpleName());
    }
}
