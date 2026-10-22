package com.forgottenmelody.mc;

import com.forgottenmelody.download.HttpUtil;
import com.forgottenmelody.download.NativeCore;
import com.forgottenmelody.util.Json;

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
        String text = HttpUtil.getString(source.versionManifestUrl());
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
