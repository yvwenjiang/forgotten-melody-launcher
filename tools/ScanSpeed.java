/*
 * 忘却的旋律启动器重制版 — Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
 * 全文见项目根目录 LICENSE；第三方组件与原版素材的版权说明见 NOTICE。
 *
 * 本程序不含任何担保，甚至不含适销性或特定用途适用性的默示担保。
 */

import com.forgottenmelody.mc.MinecraftLauncher;

import java.io.File;

/** 版本列表扫描基准：Java 回退 vs Rust 核心（含二次缓存命中）。 */
public final class ScanSpeed {
    public static void main(String[] args) throws Exception {
        File gameDir = new File(args[0]);
        for (int round = 1; round <= 3; round++) {
            long t0 = System.nanoTime();
            MinecraftLauncher.VersionScan javaScan = MinecraftLauncher.scanJava(gameDir);
            long javaMs = (System.nanoTime() - t0) / 1000000L;
            t0 = System.nanoTime();
            MinecraftLauncher.VersionScan nativeScan = MinecraftLauncher.scanVersionIndex(gameDir);
            long nativeMs = (System.nanoTime() - t0) / 1000000L;
            System.out.printf("round %d: java=%dms (%d installed, %d broken) | %s=%dms (%d installed, %d broken)%n",
                    round, javaMs, javaScan.installed.size(), javaScan.incomplete.size(),
                    nativeScan.source, nativeMs, nativeScan.installed.size(),
                    nativeScan.incomplete.size());
            if (round == 1) {
                System.out.println("  首项：" + nativeScan.installed.get(0).label()
                        + " releaseTime=" + nativeScan.installed.get(0).releaseTime);
                System.out.println("  未完成：" + nativeScan.incompleteIds());
            }
        }
    }
}
