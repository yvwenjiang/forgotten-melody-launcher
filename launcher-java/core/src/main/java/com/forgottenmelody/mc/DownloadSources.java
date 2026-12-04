/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.mc;

/**
 * 内置下载源注册表。
 *
 * <p>原版启动器依赖 mcsky.net / googlecode / s3.amazonaws.com 等已停用的地址；
 * 重制版内置官方 Mojang 源与 BMCLAPI 镜像，可在设置中切换。
 */
public final class DownloadSources {

    /** 官方源：piston-meta / launchermeta / launcher / libraries / resources / Forge 官方仓库。 */
    public static final DownloadSource OFFICIAL = new DownloadSource(
            "official", "官方源 (Mojang)",
            "https://piston-meta.mojang.com",
            "https://piston-data.mojang.com",
            "https://launchermeta.mojang.com",
            "https://launcher.mojang.com",
            "https://libraries.minecraft.net",
            "https://resources.download.minecraft.net",
            "https://files.minecraftforge.net",
            "https://maven.minecraftforge.net",
            null);

    /** BMCLAPI 镜像：国内可用的 Mojang 资源镜像。 */
    public static final DownloadSource BMCLAPI = new DownloadSource(
            "bmclapi", "BMCLAPI 镜像",
            "https://bmclapi2.bangbang93.com",
            "https://bmclapi2.bangbang93.com",
            "https://bmclapi2.bangbang93.com",
            "https://bmclapi2.bangbang93.com",
            "https://bmclapi2.bangbang93.com/maven",
            "https://bmclapi2.bangbang93.com/assets",
            "https://bmclapi2.bangbang93.com",
            "https://bmclapi2.bangbang93.com/maven",
            "https://bmclapi2.bangbang93.com/version/{id}/json",
            "https://bmclapi2.bangbang93.com/fabric-meta",
            "https://bmclapi2.bangbang93.com/maven");

    /** 自动测速：在官方与 BMCLAPI 之间挑更快的那个（结果缓存 10 分钟）。 */
    public static final String AUTO_ID = "auto";
    /** 自定义镜像：所有基础地址都用用户填写的 URL。 */
    public static final String CUSTOM_ID = "custom";

    private static final DownloadSource[] ALL = {OFFICIAL, BMCLAPI};

    private static volatile DownloadSource autoPick;
    private static volatile long autoPickAt;

    private DownloadSources() {
    }

    /** 界面上可选的全部来源（含「自动」「自定义」两个虚拟项）。 */
    public static DownloadSource[] selectable() {
        return new DownloadSource[]{OFFICIAL, BMCLAPI,
                byId(AUTO_ID), byId(CUSTOM_ID)};
    }

    public static DownloadSource[] all() {
        return ALL;
    }

    /** 「自动」虚拟源：展示用（实际解析见 {@link #resolve}). */
    private static final DownloadSource AUTO = new DownloadSource(
            AUTO_ID, "自动选择（测速）",
            "https://piston-meta.mojang.com", "https://piston-data.mojang.com",
            "https://launchermeta.mojang.com", "https://launcher.mojang.com",
            "https://libraries.minecraft.net", "https://resources.download.minecraft.net",
            "https://files.minecraftforge.net", "https://maven.minecraftforge.net", null);

    /** 「自定义」虚拟源。 */
    private static final DownloadSource CUSTOM = new DownloadSource(
            CUSTOM_ID, "自定义镜像…",
            "", "", "", "", "", "", "", "", null);

    /**
     * 把配置里的 source id 解析成实际可用的 {@link DownloadSource}。
     *
     * <p>{@code auto} 会做一次很轻的测速（各取 32 KB 资源），选更快的；
     * {@code custom} 用用户填写的根地址套用到所有基础地址。
     */
    public static DownloadSource resolve(String id, String customUrl) {
        if (id == null || id.trim().isEmpty()) {
            return OFFICIAL;
        }
        String key = id.trim().toLowerCase(java.util.Locale.ROOT);
        if (CUSTOM_ID.equals(key)) {
            return custom(customUrl);
        }
        if (AUTO_ID.equals(key)) {
            return auto();
        }
        return byId(key);
    }

    /** 用自定义根地址构造一个源（路径规则与 BMCLAPI 一致）。 */
    public static DownloadSource custom(String baseUrl) {
        String base = baseUrl == null ? "" : baseUrl.trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        if (base.isEmpty()) {
            return OFFICIAL;
        }
        String maven = base.endsWith("/maven") ? base : base + "/maven";
        return new DownloadSource(CUSTOM_ID, "自定义镜像 " + base,
                base, base, base, base, maven, base + "/assets",
                base, maven, base + "/version/{id}/json",
                base + "/fabric-meta", maven);
    }

    /**
     * 常见 maven 主机的国内镜像（BMCLAPI `/maven` 反代）。
     *
     * <p>Fabric / Forge / Mojang libraries 的包在 BMCLAPI 上都能拿到，
     * 国内实测比直连快 3–8 倍。加载器运行库优先走镜像，失败再由下载器回退官方。
     *
     * @return 镜像地址；不是已知 maven 主机时返回 null
     */
    public static String mavenMirror(String officialUrl) {
        if (officialUrl == null || officialUrl.isEmpty()) {
            return null;
        }
        String lower = officialUrl.toLowerCase(java.util.Locale.ROOT);
        String[] hosts = {
                "https://maven.fabricmc.net/",
                "https://maven.minecraftforge.net/",
                "https://libraries.minecraft.net/",
                "https://files.minecraftforge.net/maven/",
                "https://maven.neoforged.net/releases/"
        };
        for (String host : hosts) {
            if (lower.startsWith(host)) {
                String path = officialUrl.substring(host.length());
                return "https://bmclapi2.bangbang93.com/maven/" + path;
            }
        }
        return null;
    }

    /** 另一个可用源（自动替换下载源用）：官方 ↔ BMCLAPI。 */
    public static DownloadSource alternate(DownloadSource current) {
        if (current == null || "official".equals(current.id)) {
            return BMCLAPI;
        }
        return OFFICIAL;
    }

    /** 测速选源（带 10 分钟缓存）。网络异常时退回官方源。 */
    public static DownloadSource auto() {
        long now = System.currentTimeMillis();
        DownloadSource cached = autoPick;
        if (cached != null && now - autoPickAt < 10 * 60 * 1000L) {
            return cached;
        }
        DownloadSource best = OFFICIAL;
        long bestMs = probeMillis(OFFICIAL);
        long bmcl = probeMillis(BMCLAPI);
        if (bmcl > 0 && (bestMs <= 0 || bmcl < bestMs)) {
            best = BMCLAPI;
            bestMs = bmcl;
        }
        autoPick = best;
        autoPickAt = now;
        return best;
    }

    /** 取一个 32 KB 分片测速；失败返回 -1。 */
    private static long probeMillis(DownloadSource source) {
        String url = source.rewrite(
                "https://resources.download.minecraft.net/00/0000000000000000000000000000000000000000");
        if (url == null || url.isEmpty()) {
            return -1;
        }
        long start = System.currentTimeMillis();
        try {
            java.net.HttpURLConnection conn = (java.net.HttpURLConnection) new java.net.URL(url)
                    .openConnection();
            conn.setConnectTimeout(2500);
            conn.setReadTimeout(2500);
            conn.setRequestProperty("Range", "bytes=0-32767");
            conn.setRequestProperty("User-Agent", com.forgottenmelody.download.HttpUtil.modernUserAgent());
            int code = conn.getResponseCode();
            java.io.InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            if (in != null) {
                byte[] buf = new byte[8192];
                int total = 0;
                while (total < 32768) {
                    int n = in.read(buf);
                    if (n <= 0) {
                        break;
                    }
                    total += n;
                }
                in.close();
            }
            conn.disconnect();
            if (code == 404 || code == 403) {
                // 来源可达（只是这个探测对象不存在），也算有效响应
                return System.currentTimeMillis() - start;
            }
            return code >= 200 && code < 400 ? System.currentTimeMillis() - start : -1;
        } catch (Exception e) {
            return -1;
        }
    }

    public static DownloadSource byId(String id) {
        if (id != null) {
            for (DownloadSource s : ALL) {
                if (s.id.equals(id)) {
                    return s;
                }
            }
        }
        if (AUTO_ID.equals(id)) {
            return AUTO;
        }
        if (CUSTOM_ID.equals(id)) {
            return CUSTOM;
        }
        return OFFICIAL;
    }
}
