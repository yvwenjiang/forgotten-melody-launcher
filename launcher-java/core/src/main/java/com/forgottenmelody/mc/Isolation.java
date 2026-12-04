/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.mc;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 版本隔离：决定每个版本用哪个目录作为 {@code --gameDir}。
 *
 * <p>三种模式（设置页可切换，默认「完全隔离」）：
 *
 * <table>
 *   <caption>隔离模式</caption>
 *   <tr><th>模式</th><th>目录</th><th>说明</th></tr>
 *   <tr><td>{@code full} 完全隔离</td><td>{@code versions/<id>/}</td>
 *       <td>存档、配置、模组、资源包、截图全部独立</td></tr>
 *   <tr><td>{@code version} 模组隔离</td><td>{@code versions/<id>/}</td>
 *       <td>同上，但 {@code saves}/{@code screenshots} 用目录联接指回游戏根目录（存档共享）</td></tr>
 *   <tr><td>{@code off} 关闭隔离</td><td>游戏根目录</td>
 *       <td>与原版启动器一致，所有版本共享</td></tr>
 * </table>
 *
 * <p>整合包 / 加载器+OptiFine 组合版本有自己显式的实例目录，优先级高于隔离模式。
 *
 * <p>默认**不使用任何链接**：模组隔离模式下第一次进版本时把根目录的
 * {@code saves}/{@code screenshots} 复制一份到实例里；只有设置里的实验室开关
 * 「允许链接（硬链接 / 目录联接）」打开时才会用 {@code mklink /J} / 符号链接共享。
 */
public final class Isolation {

    public static final String OFF = "off";
    public static final String VERSION = "version";
    public static final String FULL = "full";

    /** 模组隔离模式下共享给游戏根目录的子目录。 */
    private static final String[] SHARED = {"saves", "screenshots"};

    private Isolation() {
    }

    public static String label(String mode) {
        if (OFF.equals(mode)) {
            return "关闭隔离（所有版本共享）";
        }
        if (VERSION.equals(mode)) {
            return "模组隔离（存档共享）";
        }
        return "完全隔离（推荐，默认）";
    }

    public static String normalize(String mode) {
        if (OFF.equalsIgnoreCase(mode)) {
            return OFF;
        }
        if (VERSION.equalsIgnoreCase(mode)) {
            return VERSION;
        }
        return FULL;
    }

    /**
     * 解析某个版本实际使用的游戏目录。
     *
     * @param instancePath 显式实例目录（整合包 / 组合版本），可空
     * @param mode         隔离模式
     */
    public static File resolve(File gameDir, String versionId, String instancePath, String mode) {
        if (instancePath != null && !instancePath.trim().isEmpty()) {
            File dir = new File(instancePath.trim());
            return dir.isAbsolute() ? dir : new File(gameDir, instancePath.trim());
        }
        if (versionId == null || versionId.trim().isEmpty() || OFF.equals(normalize(mode))) {
            return gameDir;
        }
        File dir = new File(new File(gameDir, "versions"), versionId.trim());
        if (!dir.isDirectory()) {
            dir.mkdirs();
        }
        if (VERSION.equals(normalize(mode))) {
            for (String name : SHARED) {
                File shared = new File(gameDir, name);
                File local = new File(dir, name);
                if (FileOps.isLinkAllowed()) {
                    // 实验室：用目录联接共享存档（改一个实例，另一个也能看到）
                    link(local, shared);
                } else if (!local.exists() && shared.isDirectory()) {
                    // 默认：复制一份（每个版本自己的存档，互不影响，也不是链接）
                    FileOps.copyTree(shared, local);
                }
            }
        }
        return dir;
    }

    /** 该模式是否会改变 gameDir（用于提示用户模组位置变化）。 */
    public static boolean isolates(String mode) {
        return !OFF.equals(normalize(mode));
    }

    /** 建立目录联接/符号链接：{@code link} → {@code target}。 */
    private static void link(File link, File target) {
        try {
            if (!target.isDirectory() || link.exists()) {
                return;
            }
            File parent = link.getParentFile();
            if (parent != null && !parent.isDirectory()) {
                parent.mkdirs();
            }
            if (MinecraftLauncher.isWindows()) {
                Process p = new ProcessBuilder("cmd", "/c", "mklink", "/J",
                        link.getAbsolutePath(), target.getAbsolutePath())
                        .redirectErrorStream(true).start();
                p.waitFor();
            } else {
                Path source = target.toPath();
                Path dest = link.toPath();
                Files.createSymbolicLink(dest, source);
            }
        } catch (Exception ignored) {
            // 链接失败：该目录保持独立，不影响启动。
        }
    }
}
