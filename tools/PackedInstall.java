/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import com.forgottenmelody.Boot;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;

/** 用打包后的 JAR 实际跑一次 prepare（只通过 Boot 的类加载器 + 反射，验证打包无缺类）。 */
public final class PackedInstall {
    public static void main(String[] args) throws Exception {
        ClassLoader loader = Boot.loader();
        String gameDir = args[0];
        String versionId = args[1];

        Class<?> launcher = Class.forName("com.forgottenmelody.mc.MinecraftLauncher", true, loader);
        Class<?> cfgType = Class.forName("com.forgottenmelody.mc.MinecraftLauncher$Config", true, loader);
        Class<?> listenerType = Class.forName("com.forgottenmelody.mc.MinecraftLauncher$Listener", true, loader);
        Class<?> cancelType = Class.forName("com.forgottenmelody.download.HttpUtil$CancelCheck", true, loader);
        Class<?> sources = Class.forName("com.forgottenmelody.mc.DownloadSources", true, loader);
        Class<?> prepared = Class.forName("com.forgottenmelody.mc.MinecraftLauncher$Prepared", true, loader);

        Object cfg = cfgType.getConstructor().newInstance();
        set(cfgType, cfg, "gameDir", new File(gameDir));
        set(cfgType, cfg, "versionId", versionId);
        set(cfgType, cfg, "memoryMB", 1024);
        set(cfgType, cfg, "segments", 8);
        Object source = sources.getMethod("byId", String.class).invoke(null, "official");
        cfgType.getField("source").set(cfg, source);

        Object listener = Proxy.newProxyInstance(loader, new Class<?>[]{listenerType},
                (proxy, method, methodArgs) -> null);
        Object cancel = Proxy.newProxyInstance(loader, new Class<?>[]{cancelType},
                (proxy, method, methodArgs) -> Boolean.FALSE);

        long start = System.currentTimeMillis();
        Method prepare = launcher.getMethod("prepare", cfgType, listenerType, cancelType);
        Object result = prepare.invoke(null, cfg, listener, cancel);
        Object id = prepared.getField("versionId").get(result);
        List<?> command = (List<?>) prepared.getField("command").get(result);
        System.out.println("packed prepare ok id=" + id + " args=" + command.size()
                + " elapsed=" + (System.currentTimeMillis() - start) + "ms");
        for (Object arg : command) {
            if (String.valueOf(arg).contains("${")) {
                System.out.println("UNRESOLVED: " + arg);
            }
        }
    }

    private static void set(Class<?> type, Object target, String field, Object value) throws Exception {
        Field f = type.getField(field);
        f.set(target, value);
    }
}
