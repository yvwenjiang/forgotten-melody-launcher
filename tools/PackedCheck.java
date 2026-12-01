/*
 * 忘却的旋律启动器重制版 — Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
 * 全文见项目根目录 LICENSE；第三方组件与原版素材的版权说明见 NOTICE。
 *
 * 本程序不含任何担保，甚至不含适销性或特定用途适用性的默示担保。
 */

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
