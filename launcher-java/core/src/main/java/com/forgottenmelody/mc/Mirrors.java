/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.mc;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 下载镜像池 + 自动切换。
 *
 * <p>Forge / NeoForge / Fabric 的 maven 与 Mojang 的资源在国内外都有多个入口，
 * 单个地址经常出现 404（官方下架旧安装器）、429（镜像限流）、超时（跨境线路）。
 * 这里统一维护「官方地址 → 候选镜像列表」，并记录每个主机的健康度与实测速度：
 *
 * <ul>
 *   <li>{@link #candidates(String)}：按「健康 + 快」排序的候选地址列表；</li>
 *   <li>{@link #recordSuccess(String, long, long)}：记录一次成功下载的吞吐；</li>
 *   <li>{@link #recordFailure(String, String)}：404 记为「缺失」，429/5xx/超时记为「冷却」，
 *       冷却期内其它镜像优先，实现自动切换；</li>
 *   <li>{@link #forgeInstallerCandidates(String, String)}：Forge 安装器的全部候选
 *       （官方 maven / BMCLAPI / files.minecraftforge.net / BMCLAPI 旧版 build 入口）。</li>
 * </ul>
 */
public final class Mirrors {

    /** 某个主机的健康状态。 */
    private static final class Host {
        int failures;
        long cooldownUntil;
        double bytesPerMs;   // EWMA
        boolean missing;     // 404：该主机没有这个文件

        boolean healthy(long now) {
            return now >= cooldownUntil;
        }
    }

    private static final Map<String, Host> HOSTS = new LinkedHashMap<String, Host>();

    private Mirrors() {
    }

    /** 官方 maven / 资源主机 → 镜像根地址（与官方 URL 的相对路径保持一致）。 */
    private static final String[][] MAVEN_MIRRORS = {
            // Fabric / NeoForge / Mojang libraries / Forge maven 都能在 BMCLAPI 的 /maven 下找到
            {"https://maven.fabricmc.net/", "https://bmclapi2.bangbang93.com/maven/"},
            {"https://maven.neoforged.net/releases/", "https://bmclapi2.bangbang93.com/maven/"},
            {"https://maven.minecraftforge.net/", "https://bmclapi2.bangbang93.com/maven/"},
            {"https://files.minecraftforge.net/maven/", "https://bmclapi2.bangbang93.com/maven/"},
            {"https://libraries.minecraft.net/", "https://bmclapi2.bangbang93.com/maven/"},
            // Maven Central 兜底：asm / guava / scala / akka / commons 等公共库都有
            {"https://libraries.minecraft.net/", "https://repo1.maven.org/maven2/"},
            {"https://maven.minecraftforge.net/", "https://repo1.maven.org/maven2/"},
            // 国内 Maven Central 代理：asm / guava / scala / akka / commons 等公共库的兜底
            {"https://libraries.minecraft.net/", "https://maven.aliyun.com/repository/public/"},
            {"https://maven.minecraftforge.net/", "https://maven.aliyun.com/repository/public/"},
            {"https://libraries.minecraft.net/", "https://mirrors.huaweicloud.com/repository/maven/"},
            {"https://libraries.minecraft.net/",
                    "https://mirrors.cloud.tencent.com/nexus/repository/maven-public/"},
    };

    /** 主机名 → 主页地址（用于统计与提示）。 */
    private static String hostOf(String url) {
        try {
            java.net.URL u = new java.net.URL(url);
            return u.getProtocol() + "://" + u.getHost() + "/";
        } catch (Exception e) {
            return url;
        }
    }

    private static Host host(String key) {
        Host h = HOSTS.get(key);
        if (h == null) {
            h = new Host();
            HOSTS.put(key, h);
        }
        return h;
    }

    /**
     * 返回某个官方地址的全部候选（含官方本身），按健康度与实测速度排序。
     *
     * @param officialUrl 官方（或当前下载源给出的）绝对地址
     */
    public static List<String> candidates(String officialUrl) {
        List<String> out = new ArrayList<String>();
        if (officialUrl == null || officialUrl.isEmpty()) {
            return out;
        }
        out.add(officialUrl);
        String lower = officialUrl.toLowerCase(Locale.ROOT);
        for (String[] pair : MAVEN_MIRRORS) {
            String base = pair[0];
            if (!lower.startsWith(base)) {
                continue;
            }
            String mirror = pair[1] + officialUrl.substring(base.length());
            if (!out.contains(mirror)) {
                out.add(mirror);
            }
        }
        long now = System.currentTimeMillis();
        // 健康优先，其次按实测速度（未知速度排中间），最后保持原有顺序
        out.sort((a, b) -> {
            Host ha = HOSTS.get(hostOf(a));
            Host hb = HOSTS.get(hostOf(b));
            boolean oka = ha == null || ha.healthy(now);
            boolean okb = hb == null || hb.healthy(now);
            if (oka != okb) {
                return oka ? -1 : 1;
            }
            boolean missA = ha != null && ha.missing;
            boolean missB = hb != null && hb.missing;
            if (missA != missB) {
                return missA ? 1 : -1;
            }
            double sa = ha == null || ha.bytesPerMs <= 0 ? 0.5 : ha.bytesPerMs;
            double sb = hb == null || hb.bytesPerMs <= 0 ? 0.5 : hb.bytesPerMs;
            return Double.compare(sb, sa);
        });
        return out;
    }

    /** 记录一次成功下载：更新吞吐 EWMA 并清除失败计数。 */
    public static void recordSuccess(String url, long bytes, long millis) {
        if (url == null) {
            return;
        }
        Host h = host(hostOf(url));
        h.failures = 0;
        h.cooldownUntil = 0;
        h.missing = false;
        if (bytes > 0 && millis > 0) {
            double speed = bytes / (double) millis;
            h.bytesPerMs = h.bytesPerMs <= 0 ? speed : (h.bytesPerMs * 0.7 + speed * 0.3);
        }
    }

    /** 记录一次失败：404 记缺失（该主机跳过），其余记冷却（自动切到别的镜像）。 */
    public static void recordFailure(String url, String message) {
        if (url == null) {
            return;
        }
        String text = message == null ? "" : message;
        boolean notFound = text.contains("404");
        boolean rateLimited = text.contains("429") || text.contains("403")
                || text.contains("503") || text.toLowerCase(Locale.ROOT).contains("timed out")
                || text.contains("超时") || text.contains("IO Error");
        Host h = host(hostOf(url));
        h.failures++;
        if (notFound) {
            h.missing = true;
            h.cooldownUntil = System.currentTimeMillis() + 6 * 3600 * 1000L;   // 6 小时内不再优先
        } else if (rateLimited) {
            long cooldown = Math.min(10 * 60 * 1000L, 30 * 1000L * h.failures);
            h.cooldownUntil = System.currentTimeMillis() + cooldown;
        } else {
            h.cooldownUntil = System.currentTimeMillis() + 60 * 1000L;
        }
    }

    /**
     * Forge 安装器的全部候选地址（按优先级）：
     * 首选当前下载源 → 官方 maven → BMCLAPI maven → files.minecraftforge.net →
     * BMCLAPI 旧版 build 入口（官方下架的老版本只能走这里）。
     */
    public static List<String> forgeInstallerCandidates(String mcVersion, String loader,
                                                        DownloadSource source) {
        List<String> out = new ArrayList<String>();
        // Forge 的 maven 坐标有两套命名：
        //   现代（1.13+）：<mc>-<loader>
        //   旧版（<=1.12.2）：<mc>-<loader>-<mc>     ← 少写后缀就会 404
        // 用户也可能直接给出完整坐标，这里统一展开。
        java.util.LinkedHashSet<String> coords = new java.util.LinkedHashSet<String>();
        String mc = mcVersion == null ? "" : mcVersion.trim();
        String ver = loader == null ? "" : loader.trim();
        if (ver.startsWith(mc + "-")) {
            coords.add(ver);
        } else {
            coords.add(mc + "-" + ver);
            coords.add(mc + "-" + ver + "-" + mc);
        }
        for (String coord : coords) {
            String path = "net/minecraftforge/forge/" + coord + "/forge-" + coord
                    + "-installer.jar";
            addUnique(out, source == null ? null : source.forgeMavenBase() + "/" + path);
            addUnique(out, "https://maven.minecraftforge.net/" + path);
            addUnique(out, "https://bmclapi2.bangbang93.com/maven/" + path);
            addUnique(out, "https://files.minecraftforge.net/maven/" + path);
        }
        // 兜底：BMCLAPI 的旧版 build 下载入口（按 build 号）
        addUnique(out, legacyBuildUrl(mc, ver));
        return out;
    }

    /** BMCLAPI 的旧版 Forge 下载入口（按 build 号）。 */
    private static String legacyBuildUrl(String mcVersion, String loader) {
        try {
            String json = com.forgottenmelody.download.HttpUtil.getString(
                    "https://bmclapi2.bangbang93.com/forge/minecraft/" + mcVersion);
            List<Object> list = com.forgottenmelody.util.Json.list(
                    com.forgottenmelody.util.Json.parse(json));
            if (list == null) {
                return null;
            }
            for (Object o : list) {
                Map<String, Object> m = com.forgottenmelody.util.Json.obj(o);
                if (m == null) {
                    continue;
                }
                if (!loader.equals(com.forgottenmelody.util.Json.str(m.get("version"), ""))) {
                    continue;
                }
                long build = com.forgottenmelody.util.Json.lng(m.get("build"), 0);
                if (build > 0) {
                    return "https://bmclapi2.bangbang93.com/forge/download/" + build;
                }
            }
        } catch (Exception ignored) {
            // 镜像不可用：交给调用方按其它候选继续
        }
        return null;
    }

    private static void addUnique(List<String> list, String value) {
        if (value != null && !value.isEmpty()) {
            LinkedHashSet<String> set = new LinkedHashSet<String>(list);
            set.add(value);
            list.clear();
            list.addAll(set);
        }
    }

    /** 供日志/界面展示当前主机健康度（调试用）。 */
    public static String describe() {
        StringBuilder sb = new StringBuilder();
        long now = System.currentTimeMillis();
        for (Map.Entry<String, Host> e : HOSTS.entrySet()) {
            Host h = e.getValue();
            sb.append(e.getKey()).append(' ')
                    .append(h.healthy(now) ? "OK" : "COOLDOWN")
                    .append(" speed=").append(String.format("%.2f", h.bytesPerMs)).append("KB/ms")
                    .append(h.missing ? " MISSING" : "")
                    .append('\n');
        }
        return sb.toString();
    }
}
