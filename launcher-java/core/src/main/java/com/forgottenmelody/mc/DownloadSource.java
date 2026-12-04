/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.mc;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 内置下载源：将 Mojang 官方下载地址按主机名映射到镜像源。
 *
 * <p>各源通过基础 URL 描述；{@link #rewrite(String)} 把版本 JSON 中的官方绝对地址
 * （客户端、资源索引、运行库、Forge 仓库、资源对象）重写为当前源地址。
 * 官方源的重写为恒等映射，镜像源按 {@code 主机 → 基础路径} 替换。
 */
public final class DownloadSource {

    public final String id;
    public final String name;

    private final String pistonMetaBase;   // 版本清单 + 版本 JSON + 新版资源索引（piston-meta.mojang.com）
    private final String pistonDataBase;   // 新版客户端 jar（piston-data.mojang.com）
    private final String launcherMetaBase; // 旧版资源索引（launchermeta.mojang.com）
    private final String launcherBase;     // 旧版客户端 jar（launcher.mojang.com）
    private final String librariesBase;    // 运行库（libraries.minecraft.net）
    private final String resourcesBase;    // 资源对象（resources.download.minecraft.net）
    private final String forgeHostBase;    // files.minecraftforge.net（仅主机，路径保留 /maven）
    private final String forgeMavenBase;   // maven.minecraftforge.net（含 /maven）
    private final String fabricMetaBase;   // Fabric Meta（官方 meta.fabricmc.net）
    private final String neoForgeMavenBase;// NeoForge Maven（官方 maven.neoforged.net/releases）
    private final String versionJsonTemplate; // null=用清单 url；否则用 {id} 占位（镜像自建路由）

    public DownloadSource(String id, String name,
                          String pistonMetaBase, String pistonDataBase,
                          String launcherMetaBase, String launcherBase,
                          String librariesBase, String resourcesBase,
                          String forgeHostBase, String forgeMavenBase,
                          String versionJsonTemplate) {
        this(id, name, pistonMetaBase, pistonDataBase, launcherMetaBase, launcherBase,
                librariesBase, resourcesBase, forgeHostBase, forgeMavenBase, versionJsonTemplate,
                "https://meta.fabricmc.net", "https://maven.neoforged.net/releases");
    }

    public DownloadSource(String id, String name,
                          String pistonMetaBase, String pistonDataBase,
                          String launcherMetaBase, String launcherBase,
                          String librariesBase, String resourcesBase,
                          String forgeHostBase, String forgeMavenBase,
                          String versionJsonTemplate,
                          String fabricMetaBase, String neoForgeMavenBase) {
        this.id = id;
        this.name = name;
        this.pistonMetaBase = pistonMetaBase;
        this.pistonDataBase = pistonDataBase;
        this.launcherMetaBase = launcherMetaBase;
        this.launcherBase = launcherBase;
        this.librariesBase = librariesBase;
        this.resourcesBase = resourcesBase;
        this.forgeHostBase = forgeHostBase;
        this.forgeMavenBase = forgeMavenBase;
        this.fabricMetaBase = fabricMetaBase;
        this.neoForgeMavenBase = neoForgeMavenBase;
        this.versionJsonTemplate = versionJsonTemplate;
    }

    @Override
    public String toString() {
        return name;
    }

    /** 模组加载器相关地址：Fabric Meta、NeoForge Maven、Forge Maven、Forge 版本列表。 */
    public String fabricMetaBase() {
        return fabricMetaBase;
    }

    public String quiltMetaBase() {
        return "https://meta.quiltmc.org";   // Quilt Meta 无国内镜像
    }

    public String neoForgeMavenBase() {
        return neoForgeMavenBase;
    }

    public String forgeMavenBase() {
        return forgeMavenBase;
    }

    public String forgePromotionsUrl() {
        return "https://files.minecraftforge.net/net/minecraftforge/forge/promotions_slim.json";
    }

    /** 序列化为 Rust 核心可读的配置（基础地址 + 版本 JSON 模板）。 */
    public Map<String, Object> toJson() {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("id", id);
        m.put("pistonMeta", pistonMetaBase);
        m.put("pistonData", pistonDataBase);
        m.put("launcherMeta", launcherMetaBase);
        m.put("launcher", launcherBase);
        m.put("libraries", librariesBase);
        m.put("resources", resourcesBase);
        m.put("forgeHost", forgeHostBase);
        m.put("forgeMaven", forgeMavenBase);
        m.put("fabricMeta", fabricMetaBase);
        m.put("neoforgeMaven", neoForgeMavenBase);
        m.put("versionJsonTemplate", versionJsonTemplate);
        return m;
    }

    /** 版本清单地址（versions manifest v2）。 */
    public String versionManifestUrl() {
        return pistonMetaBase + "/mc/game/version_manifest_v2.json";
    }

    /**
     * 按版本 ID 构造版本 JSON 地址；返回 null 表示应使用清单条目自带的 url
     * （官方源走 piston-meta 路径，镜像源一般走 /version/{id}/json）。
     */
    public String versionJsonUrl(String versionId) {
        if (versionJsonTemplate == null) {
            return null;
        }
        return versionJsonTemplate.replace("{id}", versionId);
    }

    /**
     * 重写官方绝对下载地址为当前源地址。
     * 未识别的地址原样返回（例如自建 Forge 私有仓库）。
     */
    public String rewrite(String url) {
        if (url == null || url.isEmpty()) {
            return url;
        }
        String r;
        r = mapHost(url, "libraries.minecraft.net", librariesBase);
        if (r != null) {
            return r;
        }
        r = mapHost(url, "resources.download.minecraft.net", resourcesBase);
        if (r != null) {
            return r;
        }
        r = mapHost(url, "piston-data.mojang.com", pistonDataBase);
        if (r != null) {
            return r;
        }
        r = mapHost(url, "piston-meta.mojang.com", pistonMetaBase);
        if (r != null) {
            return r;
        }
        r = mapHost(url, "launcher.mojang.com", launcherBase);
        if (r != null) {
            return r;
        }
        r = mapHost(url, "launchermeta.mojang.com", launcherMetaBase);
        if (r != null) {
            return r;
        }
        r = mapHost(url, "files.minecraftforge.net", forgeHostBase);
        if (r != null) {
            return r;
        }
        r = mapHost(url, "maven.minecraftforge.net", forgeMavenBase);
        if (r != null) {
            return r;
        }
        return url;
    }

    /** 若 url 的宿主等于 host，则替换为目标基础路径并保留 path/query，否则返回 null。 */
    private static String mapHost(String url, String host, String targetBase) {
        int scheme = url.indexOf("://");
        if (scheme < 0) {
            return null;
        }
        int hostEnd = url.indexOf('/', scheme + 3);
        String actual = hostEnd < 0 ? url.substring(scheme + 3) : url.substring(scheme + 3, hostEnd);
        if (!actual.equalsIgnoreCase(host)) {
            return null;
        }
        String path = hostEnd < 0 ? "" : url.substring(hostEnd);
        return targetBase + path;
    }
}
