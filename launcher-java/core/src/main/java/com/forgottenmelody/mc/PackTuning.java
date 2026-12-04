/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.mc;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 已知整合包的「推荐运行参数」。
 *
 * <p>GTNH（GregTech: New Horizons）这类 1.7.10 大型整合包对 JVM 参数很敏感：
 * 需要 Java 8、4 GB 以上堆、G1GC 与一批 Forge 兼容开关；官方 wiki 也是这么要求的。
 * 安装完成后按包名自动写入实例设置，用户可以在「实例设置」里改。
 *
 * <p>只做"推荐"不强制：写入后仍以用户设置为准（再次安装不会覆盖用户改过的值，
 * 除非用户没有设置过）。
 */
public final class PackTuning {

    /** 一条推荐。 */
    public static final class Recommendation {
        public final String name;
        public final int memoryMb;
        public final String jvmArgs;
        public final String note;

        Recommendation(String name, int memoryMb, String jvmArgs, String note) {
            this.name = name;
            this.memoryMb = memoryMb;
            this.jvmArgs = jvmArgs;
            this.note = note;
        }
    }

    private PackTuning() {
    }

    /** 按包 id / 名称匹配已知整合包；没有匹配返回 null。 */
    public static Recommendation match(String packId, String packName) {
        String key = ((packId == null ? "" : packId) + " " + (packName == null ? "" : packName))
                .toLowerCase(Locale.ROOT);
        if (key.contains("gtnh") || key.contains("gt-new-horizons")
                || key.contains("gt new horizons") || key.contains("new-horizons")) {
            return new Recommendation("GTNH（GregTech: New Horizons）", 4096,
                    "-XX:+UseG1GC -XX:+UnlockExperimentalVMOptions -XX:+DisableExplicitGC "
                            + "-XX:MaxGCPauseMillis=200 -Dfml.ignoreInvalidMinecraftCertificates=true "
                            + "-Dfml.ignorePatchDiscrepancies=true",
                    "1.7.10 + Forge 大型整合包：建议 Java 8、4 GB 以上内存、G1GC");
        }
        if (key.contains("all-the-mods") || key.contains("all the mods") || key.contains("atm-")) {
            return new Recommendation("All the Mods", 6144,
                    "-XX:+UseG1GC -XX:+UnlockExperimentalVMOptions -XX:+DisableExplicitGC",
                    "中大型 Forge/Fabric 整合包：建议 6 GB 内存与 G1GC");
        }
        if (key.contains("rlcraft")) {
            return new Recommendation("RLCraft", 4096,
                    "-XX:+UseG1GC -XX:+UnlockExperimentalVMOptions",
                    "1.12.2 大型整合包：建议 4 GB 内存");
        }
        return null;
    }

    /**
     * 把推荐写入配置（只在用户没设置过时写入，避免覆盖手动调参）。
     *
     * @return 说明文字供日志展示
     */
    public static List<String> apply(com.forgottenmelody.config.ConfigStore config, String versionId,
                                     String packId, String packName) {
        List<String> notes = new ArrayList<String>();
        Recommendation rec = match(packId, packName);
        if (rec == null || config == null || versionId == null || versionId.trim().isEmpty()) {
            return notes;
        }
        if (config.getMemoryMb() < rec.memoryMb) {
            config.setMemoryMb(rec.memoryMb);
            notes.add("已按「" + rec.name + "」推荐把内存设为 " + rec.memoryMb + " MB");
        }
        if (config.getInstanceJvmArgs(versionId).isEmpty()) {
            config.setInstanceJvmArgs(versionId, rec.jvmArgs);
            notes.add("已按「" + rec.name + "」推荐写入 JVM 参数：" + rec.jvmArgs);
        }
        notes.add(rec.note);
        config.save();
        return notes;
    }
}
