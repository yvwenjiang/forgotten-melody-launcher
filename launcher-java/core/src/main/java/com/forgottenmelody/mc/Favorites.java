/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.mc;

import com.forgottenmelody.util.Json;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 收藏的下载资源（模组 / 整合包 / 材质包 / 光影包）。
 *
 * <p>收藏只记录 Modrinth（或 CurseForge）的项目标识与展示信息，文件本身仍在安装时下载，
 * 因此收藏不会因为版本更新而过期。数据存于 {@code ~/.forgotten-melody/favorites.json}，
 * 不动 {@code .minecraft} 目录结构。
 */
public final class Favorites {

    /** 一条收藏。 */
    public static final class Item {
        public String type = "mod";       // mod / modpack / resourcepack / shader
        public String source = "modrinth";
        public String slug;
        public String id;
        public String title;
        public String description;
        public String iconUrl;
        public long downloads;
        public long cfId;

        /** 同一项目用 type + slug 判定（CurseForge 项目退回用数字 ID）。 */
        public String key() {
            String name = slug == null || slug.isEmpty() ? String.valueOf(cfId) : slug;
            return type + "|" + source + "|" + name.toLowerCase(java.util.Locale.ROOT);
        }

        public String typeLabel() {
            if ("modpack".equals(type)) {
                return "整合包";
            }
            if ("resourcepack".equals(type)) {
                return "材质包";
            }
            if ("shader".equals(type)) {
                return "光影包";
            }
            return "模组";
        }
    }

    private static final Map<String, Item> ITEMS = new LinkedHashMap<String, Item>();
    private static boolean loaded;

    private Favorites() {
    }

    private static File file() {
        return new File(Paths.root(), "favorites.json");
    }

    private static synchronized void load() {
        if (loaded) {
            return;
        }
        loaded = true;
        File f = file();
        if (!f.isFile()) {
            return;
        }
        try {
            InputStream in = new FileInputStream(f);
            byte[] buf;
            try {
                buf = new byte[(int) Math.min(Integer.MAX_VALUE, f.length())];
                int read = 0;
                while (read < buf.length) {
                    int n = in.read(buf, read, buf.length - read);
                    if (n < 0) {
                        break;
                    }
                    read += n;
                }
                buf = read == buf.length ? buf : java.util.Arrays.copyOf(buf, read);
            } finally {
                in.close();
            }
            List<Object> list = Json.list(Json.parse(new String(buf, "UTF-8")));
            if (list != null) {
                for (Object o : list) {
                    Map<String, Object> m = Json.obj(o);
                    if (m == null) {
                        continue;
                    }
                    Item item = new Item();
                    item.type = Json.str(m.get("type"), "mod");
                    item.source = Json.str(m.get("source"), "modrinth");
                    item.slug = Json.str(m.get("slug"), "");
                    item.id = Json.str(m.get("id"), "");
                    item.title = Json.str(m.get("title"), item.slug);
                    item.description = Json.str(m.get("description"), "");
                    item.iconUrl = Json.str(m.get("icon"), "");
                    item.downloads = Json.lng(m.get("downloads"), 0);
                    item.cfId = Json.lng(m.get("cfId"), 0);
                    ITEMS.put(item.key(), item);
                }
            }
        } catch (Exception ignored) {
            // 收藏文件损坏时按空处理，不影响启动
        }
    }

    /** 全部收藏（按加入顺序）。 */
    public static synchronized List<Item> all() {
        load();
        return new ArrayList<Item>(ITEMS.values());
    }

    public static synchronized List<Item> ofType(String type) {
        load();
        List<Item> out = new ArrayList<Item>();
        for (Item item : ITEMS.values()) {
            if (type == null || type.equals(item.type)) {
                out.add(item);
            }
        }
        return out;
    }

    public static synchronized boolean contains(Item probe) {
        load();
        return probe != null && ITEMS.containsKey(probe.key());
    }

    /** 已收藏则取消，未收藏则加入；返回 true 表示现在已收藏。 */
    public static synchronized boolean toggle(Modrinth.Project project, String type) {
        load();
        Item item = from(project, type);
        if (item == null) {
            return false;
        }
        if (ITEMS.remove(item.key()) != null) {
            save();
            return false;
        }
        ITEMS.put(item.key(), item);
        save();
        return true;
    }

    public static synchronized void remove(Item item) {
        load();
        if (item != null && ITEMS.remove(item.key()) != null) {
            save();
        }
    }

    /** 由搜索结果转成收藏项。 */
    public static Item from(Modrinth.Project project, String type) {
        if (project == null) {
            return null;
        }
        Item item = new Item();
        item.type = type == null || type.isEmpty() ? "mod" : type;
        item.source = project.source == null ? "modrinth" : project.source;
        item.slug = project.slug == null ? "" : project.slug;
        item.id = project.id == null ? "" : project.id;
        item.title = project.title == null ? item.slug : project.title;
        item.description = project.description == null ? "" : project.description;
        item.iconUrl = project.iconUrl == null ? "" : project.iconUrl;
        item.downloads = project.downloads;
        item.cfId = project.cfId;
        return item;
    }

    /** 收藏项转回搜索结果结构，供安装流程复用。 */
    public static Modrinth.Project toProject(Item item) {
        Modrinth.Project project = new Modrinth.Project();
        project.id = item.id;
        project.slug = item.slug;
        project.title = item.title;
        project.description = item.description;
        project.iconUrl = item.iconUrl;
        project.downloads = item.downloads;
        project.projectType = item.type;
        project.source = item.source == null ? "modrinth" : item.source;
        project.cfId = item.cfId;
        return project;
    }

    private static void save() {
        List<Object> list = new ArrayList<Object>();
        for (Item item : ITEMS.values()) {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("type", item.type);
            m.put("source", item.source);
            m.put("slug", item.slug);
            m.put("id", item.id);
            m.put("title", item.title);
            m.put("description", item.description);
            m.put("icon", item.iconUrl);
            m.put("downloads", item.downloads);
            m.put("cfId", item.cfId);
            list.add(m);
        }
        File f = file();
        File parent = f.getParentFile();
        if (parent != null && !parent.isDirectory()) {
            parent.mkdirs();
        }
        try {
            com.forgottenmelody.util.Text.write(f, Json.stringify(list));
        } catch (Exception ignored) {
            // 收藏保存失败不影响使用
        }
    }
}
