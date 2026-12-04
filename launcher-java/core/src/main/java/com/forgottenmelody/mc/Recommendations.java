/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.mc;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 推荐资源：每个分类维护一份**精选清单**，再和「按下载量排行的实时搜索结果」合并去重。
 *
 * <p>为什么需要精选：Modrinth 的下载量排行里经常是些停更很久的模组，
 * 而对新手最有用的（性能优化、JEI/REI、Create、光影、材质包）并不总在前 20 名。
 * 精选清单按 slug 写死，用批量接口一次拉回来（失败就自动忽略，不影响搜索）。
 *
 * <p>分类与 Modrinth 的 {@code project_type} 一致：
 * {@code mod} / {@code modpack} / {@code resourcepack} / {@code shader}。
 */
public final class Recommendations {

    private Recommendations() {
    }

    /** 模组。 */
    private static final String[] MODS = {
            "sodium", "lithium", "ferrite-core", "iris", "indium",
            "jei", "rei", "emi", "jade", "appleskin",
            "fabric-api", "modmenu", "cloth-config", "architectury-api",
            "create", "create-fabric", "farmers-delight", "sophisticated-backpacks",
            "quark", "supplementaries", "waystones",
            "xaeros-minimap", "xaeros-world-map", "journeymap",
            "mekanism", "ae2", "iron-chests", "cobblemon",
            "terralith", "tectonic", "biomes-o-plenty",
            "distanthorizons", "entityculling", "modernfix", "krypton",
            "spark", "chunky", "carpet"
    };

    /** 整合包。 */
    private static final String[] PACKS = {
            "fabulously-optimized", "adrenaline", "simply-optimized-reloaded",
            "better-mc-forge-bmc4", "rlcraft_2", "rlfabric",
            "cobblemon-fabric", "prominence-2-fabric", "minecraft-ultimate-plus"
    };

    /** 材质包。 */
    private static final String[] RESOURCEPACKS = {
            "faithful-32x", "faithful-64x", "fresh-animations", "better-leaves",
            "better-grass", "modern-mizunos", "mizuno-better-leaves",
            "crystal-vanilla-tweaks", "visible-ores", "furfsky-reborn"
    };

    /** 光影包。 */
    private static final String[] SHADERS = {
            "complementary-reimagined", "complementary-unbound",
            "bsl-shaders", "makeup-ultra-fast-shaders", "sildurs-vibrant-shaders",
            "rethinking-voxels", "solas-shader", "insanity-shader",
            "photon-shader", "astralex"
    };

    /** 某个分类的精选 slug。 */
    public static List<String> slugsFor(String projectType) {
        String[] source;
        if (projectType == null) {
            source = MODS;
        } else if ("modpack".equalsIgnoreCase(projectType)) {
            source = PACKS;
        } else if ("resourcepack".equalsIgnoreCase(projectType)) {
            source = RESOURCEPACKS;
        } else if ("shader".equalsIgnoreCase(projectType)) {
            source = SHADERS;
        } else {
            source = MODS;
        }
        List<String> out = new ArrayList<String>();
        for (String slug : source) {
            out.add(slug);
        }
        return out;
    }

    /**
     * 拉取精选资源（网络失败时返回空列表，不会影响调用方的搜索）。
     *
     * @param limit 最多返回多少个（0 = 全部）
     */
    public static List<Modrinth.Project> curated(String projectType, int limit) {
        List<String> slugs = slugsFor(projectType);
        if (limit > 0 && slugs.size() > limit) {
            slugs = slugs.subList(0, limit);
        }
        try {
            List<Modrinth.Project> fetched = Modrinth.projectsByIds(slugs);
            List<Modrinth.Project> out = new ArrayList<Modrinth.Project>();
            Set<String> seen = new HashSet<String>();
            for (Modrinth.Project project : fetched) {
                if (project == null || project.slug == null || !seen.add(project.slug)) {
                    continue;
                }
                if (projectType != null && project.projectType != null
                        && !project.projectType.isEmpty()
                        && !project.projectType.equalsIgnoreCase(projectType)
                        && !("mod".equalsIgnoreCase(projectType) && "mod".equals(project.projectType))) {
                    continue;
                }
                out.add(project);
            }
            return out;
        } catch (Exception e) {
            return new ArrayList<Modrinth.Project>();
        }
    }

    /**
     * 精选 + 实时结果合并（精选在前，按 slug 去重；实时结果补充新内容）。
     */
    public static List<Modrinth.Project> merge(List<Modrinth.Project> curated,
                                               List<Modrinth.Project> live, int limit) {
        List<Modrinth.Project> out = new ArrayList<Modrinth.Project>();
        Set<String> seen = new LinkedHashSet<String>();
        if (curated != null) {
            for (Modrinth.Project project : curated) {
                if (project == null) {
                    continue;
                }
                String key = key(project);
                if (seen.add(key)) {
                    out.add(project);
                }
            }
        }
        if (live != null) {
            for (Modrinth.Project project : live) {
                if (project == null) {
                    continue;
                }
                String key = key(project);
                if (seen.add(key)) {
                    out.add(project);
                }
            }
        }
        if (limit > 0 && out.size() > limit) {
            return new ArrayList<Modrinth.Project>(out.subList(0, limit));
        }
        return out;
    }

    private static String key(Modrinth.Project project) {
        String source = project.source == null ? "modrinth" : project.source.toLowerCase(Locale.ROOT);
        String slug = project.slug == null ? String.valueOf(project.cfId) : project.slug;
        return source + "/" + slug;
    }
}
