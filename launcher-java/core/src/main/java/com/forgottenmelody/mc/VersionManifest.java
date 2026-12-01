/*
 * 忘却的旋律启动器重制版 — Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
 * 全文见项目根目录 LICENSE；第三方组件与原版素材的版权说明见 NOTICE。
 *
 * 本程序不含任何担保，甚至不含适销性或特定用途适用性的默示担保。
 */

package com.forgottenmelody.mc;

import com.forgottenmelody.download.HttpUtil;
import com.forgottenmelody.download.NativeCore;
import com.forgottenmelody.util.Json;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Mojang 官方版本清单（versions.json）。
 *
 * <p>原版启动器使用 {@code http://s3.amazonaws.com/Minecraft.Download/versions/versions.json}，
 * 该地址已迁移；重制版改用 Mojang 现行官方端点
 * {@code https://piston-meta.mojang.com/mc/game/version_manifest_v2.json}。
 */
public final class VersionManifest {

    public static final String MANIFEST_URL =
            "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";

    /**
     * 已知的愚人节版本（Mojang 每年 4 月 1 日的快照，清单里 type 都是 snapshot）。
     */
    private static final java.util.Set<String> APRIL_FOOLS = new java.util.HashSet<String>(
            java.util.Arrays.asList(
                    "15w14a",              // 2015 Love and Hugs
                    "1.RV-Pre1",           // 2016 Trendy
                    "3D Shareware v1.34",  // 2019
                    "20w14infinite",       // 2020 Infinite Dimensions
                    "22w13oneblockatatime",// 2022 One Block at a Time
                    "23w13a_or_b",         // 2023 Vote Update
                    "24w14potato",         // 2024 Poisonous Potato
                    "25w14craftmine"       // 2025 Craftmine
            ));

    /** 是否是愚人节版本。 */
    public static boolean isAprilFools(String id) {
        return id != null && APRIL_FOOLS.contains(id);
    }

    /** 分类标签：正式版 / 快照 / 愚人节 / 远古版。 */
    public static String kindLabel(String id, String type) {
        if ("old_beta".equals(type) || "old_alpha".equals(type)) {
            return "远古版";
        }
        if (isAprilFools(id)) {
            return "愚人节";
        }
        return "snapshot".equals(type) ? "快照" : "正式版";
    }

    /** 版本清单条目：ID、类型（release/snapshot）、版本 JSON 下载地址。 */
    public static final class Entry {
        public final String id;
        public final String type;
        public final String url;

        Entry(String id, String type, String url) {
            this.id = id;
            this.type = type;
            this.url = url;
        }

        @Override
        public String toString() {
            return id;
        }
    }

    private VersionManifest() {
    }

    /** 使用默认官方源拉取版本清单。 */
    public static List<Entry> fetch(boolean includeSnapshots) throws Exception {
        return fetch(includeSnapshots, DownloadSources.OFFICIAL);
    }

    /**
     * 拉取并解析版本清单。
     *
     * @param includeSnapshots 是否包含快照版本
     * @param source 下载源（决定清单地址）
     */
    public static List<Entry> fetch(boolean includeSnapshots, DownloadSource source) throws Exception {
        if (NativeCore.isAvailable()) {
            try {
                List<Entry> nativeList = fetchNative(includeSnapshots, source);
                if (nativeList != null) {
                    return nativeList;
                }
            } catch (Throwable ignored) {
                // 回退到 Java 实现
            }
        }
        String text = loadManifestText(source);
        Object root = Json.parse(text);
        Map<String, Object> m = Json.obj(root);
        if (m == null) {
            throw new Exception("版本清单解析失败");
        }
        List<Object> versions = Json.list(m.get("versions"));
        if (versions == null) {
            throw new Exception("版本清单缺少 versions 字段");
        }
        List<Entry> result = new ArrayList<Entry>();
        for (Object o : versions) {
            Map<String, Object> v = Json.obj(o);
            if (v == null) {
                continue;
            }
            String id = Json.str(v.get("id"));
            String type = Json.str(v.get("type"), "release");
            String url = Json.str(v.get("url"));
            if (id == null || url == null) {
                continue;
            }
            if (!includeSnapshots && !"release".equals(type)) {
                continue;
            }
            result.add(new Entry(id, type, url));
        }
        return result;
    }

    /**
     * 拉取清单正文：先直连（带 3 次重试），失败后回退到本地缓存。
     *
     * <p>Mojang / BMCLAPI 的清单地址偶尔会 `Connection reset` 或读超时，
     * 只因为一次抖动就让整个版本安装失败体验很差；清单本身变化很慢，
     * 因此成功时写一份缓存，网络不可用时用缓存继续解析版本 JSON 地址。
     */
    private static String loadManifestText(DownloadSource source) throws Exception {
        IOException last = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                String text = HttpUtil.getString(source.versionManifestUrl());
                saveCache(source, text);
                return text;
            } catch (IOException e) {
                last = e;
                if (attempt < 2) {
                    try {
                        Thread.sleep(600L + attempt * 900L);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }
        String cached = readCache(source);
        if (cached != null) {
            return cached;
        }
        throw last == null ? new IOException("版本清单下载失败") : last;
    }

    private static File cacheFile(DownloadSource source) {
        File dir = new File(new File(System.getProperty("user.home"), ".forgotten-melody"), "cache");
        return new File(dir, "manifest_" + source.id + ".json");
    }

    private static void saveCache(DownloadSource source, String text) {
        File file = cacheFile(source);
        File dir = file.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) {
            return;
        }
        try {
            FileOutputStream out = new FileOutputStream(file);
            try {
                out.write(text.getBytes("UTF-8"));
            } finally {
                out.close();
            }
        } catch (IOException ignored) {
            // 缓存失败不影响本次解析。
        }
    }

    private static String readCache(DownloadSource source) {
        File file = cacheFile(source);
        if (!file.isFile() || file.length() < 1024) {
            return null;
        }
        try {
            FileInputStream in = new FileInputStream(file);
            try {
                byte[] buf = new byte[(int) file.length()];
                int off = 0;
                while (off < buf.length) {
                    int n = in.read(buf, off, buf.length - off);
                    if (n < 0) {
                        break;
                    }
                    off += n;
                }
                return new String(buf, 0, off, "UTF-8");
            } finally {
                in.close();
            }
        } catch (Exception e) {
            return null;
        }
    }

    /** 优先使用 Rust 核心拉取清单；失败返回 null 以便回退。 */
    private static List<Entry> fetchNative(boolean includeSnapshots, DownloadSource source) {
        String text = NativeCore.manifest(Json.stringify(source.toJson()), includeSnapshots);
        Map<String, Object> root = Json.obj(Json.parse(text));
        if (root == null || !Boolean.TRUE.equals(root.get("ok"))) {
            return null;
        }
        List<Object> versions = Json.list(root.get("versions"));
        if (versions == null) {
            return null;
        }
        List<Entry> result = new ArrayList<Entry>();
        for (Object o : versions) {
            Map<String, Object> v = Json.obj(o);
            if (v == null) {
                continue;
            }
            String id = Json.str(v.get("id"));
            String url = Json.str(v.get("url"));
            if (id == null || url == null) {
                continue;
            }
            result.add(new Entry(id, Json.str(v.get("type"), "release"), url));
        }
        return result.isEmpty() ? null : result;
    }

    /** 查找指定 ID 的版本条目，找不到返回 null。 */
    public static Entry find(List<Entry> entries, String id) {
        for (Entry e : entries) {
            if (e.id.equals(id)) {
                return e;
            }
        }
        return null;
    }
}
