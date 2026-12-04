/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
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
