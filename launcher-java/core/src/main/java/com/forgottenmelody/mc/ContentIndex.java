/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

/*
 * 已安装内容的「来路」记录：项目 → 装进来的文件名。
 */
package com.forgottenmelody.mc;

import com.forgottenmelody.util.Json;
import com.forgottenmelody.util.Text;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 「这个东西装过了」的索引。
 *
 * <p>界面要显示「已安装」标记，但光看文件名猜不可靠：模组文件常叫
 * {@code sodium-fabric-0.5.8.jar}，项目页叫 {@code Sodium}。所以分两层：
 *
 * <ol>
 *   <li><b>确凿记录</b>：从启动器装过的，装完把「项目 id → 文件名」写进来。
 *       搜索时对照当前文件列表，手动删除的文件不再标为已安装；</li>
 *   <li><b>名字兜底</b>：玩家自己放进 {@code mods/} 的，没有记录，就按
 *       「项目 slug/id 出现在文件名里」判断（slug 至少 4 个字符，避免 {@code ae2} 这类
 *       短名到处误命中）。</li>
 * </ol>
 *
 * <p>为什么不按哈希查 Modrinth：一个搜索结果页 20+ 项，逐项反查要让页面等十几秒。
 * 索引是本地的、瞬时的，宁可偶尔漏标（玩家自己放的文件），也不让列表卡住。
 *
 * <p>存哪儿：{@code <数据目录>/index/content.json}。**不写进游戏目录**——那里属于玩家和
 * 游戏本体，启动器自己的记忆不该混进去。
 */
public final class ContentIndex {

    private static final String FILE_NAME = "content.json";
    /** 兜底匹配的最小 slug 长度：太短的名字（ae2、jei 之类）容易误命中。 */
    private static final int MIN_SLUG = 4;

    private static final Object LOCK = new Object();
    private static Map<String, Object> cache;

    private ContentIndex() {
    }

    // ------------------------------------------------------------------ 读写

    public static File file() {
        return new File(new File(Paths.root(), "index"), FILE_NAME);
    }

    private static Map<String, Object> data() {
        if (cache != null) {
            return cache;
        }
        Map<String, Object> loaded = null;
        File file = file();
        if (file.isFile()) {
            try {
                loaded = Json.obj(Json.parse(Text.read(file)));
            } catch (Exception ignored) {
                // 索引坏了就当空的：重新装一次会补回来，不能因为它挡住界面
                loaded = null;
            }
        }
        cache = loaded == null ? new LinkedHashMap<String, Object>() : loaded;
        return cache;
    }

    /** 测试用：扔掉内存缓存，强制从磁盘重读。 */
    public static void reload() {
        synchronized (LOCK) {
            cache = null;
        }
    }

    private static void save() {
        try {
            File file = file();
            File dir = file.getParentFile();
            if (dir != null && !dir.isDirectory()) {
                dir.mkdirs();
            }
            Text.write(file, Json.stringify(data()));
        } catch (Exception ignored) {
            // 存不下来只影响「已安装」标记，不影响装东西本身
        }
    }

    /** 一台实例一张表：{@code 实例 id → { "源:项目 id" → 条目 }}。 */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> ofInstance(String instance, boolean create) {
        String key = safe(instance);
        if (key.isEmpty()) {
            return null;
        }
        Map<String, Object> all = data();
        Object raw = all.get(key);
        Map<String, Object> table = raw instanceof Map ? (Map<String, Object>) raw : null;
        if (table == null && create) {
            table = new LinkedHashMap<String, Object>();
            all.put(key, table);
        }
        return table;
    }

    // ------------------------------------------------------------------ 记录

    /** 装完一个东西后登记：项目 id → 文件名（界面靠它对上「已安装」）。 */
    public static void record(String instance, String source, String projectId, String kind,
                              String title, String file, String versionId, String version) {
        String project = safe(projectId);
        if (project.isEmpty() || file == null || file.isEmpty()) {
            return;
        }
        synchronized (LOCK) {
            Map<String, Object> table = ofInstance(instance, true);
            if (table == null) {
                return;
            }
            Map<String, Object> entry = new LinkedHashMap<String, Object>();
            entry.put("source", source == null ? "modrinth" : source);
            entry.put("projectId", projectId);
            entry.put("kind", kind == null ? "mod" : kind);
            entry.put("title", title == null ? "" : title);
            entry.put("file", file);
            entry.put("versionId", versionId == null ? "" : versionId);
            entry.put("version", version == null ? "" : version);
            entry.put("at", Long.valueOf(System.currentTimeMillis()));
            table.put(safe(source) + ":" + project, entry);
            save();
        }
    }

    /** 某个文件被删了：把指向它的记录一起删掉（否则「已安装」标记会赖着不走）。 */
    public static void forgetFile(String instance, String fileName) {
        if (fileName == null || fileName.isEmpty()) {
            return;
        }
        synchronized (LOCK) {
            Map<String, Object> table = ofInstance(instance, false);
            if (table == null) {
                return;
            }
            List<Object> dead = new ArrayList<Object>();
            for (Map.Entry<String, Object> item : table.entrySet()) {
                Map<String, Object> entry = Json.obj(item.getValue());
                if (entry != null && fileName.equals(Json.str(entry.get("file"), ""))) {
                    dead.add(item.getKey());
                }
            }
            if (dead.isEmpty()) {
                return;
            }
            for (Object key : dead) {
                table.remove(String.valueOf(key));
            }
            save();
        }
    }

    /** 查一个项目在这台实例里装没装。 */
    public static Map<String, Object> find(String instance, String source, String projectId) {
        synchronized (LOCK) {
            Map<String, Object> table = ofInstance(instance, false);
            if (table == null) {
                return null;
            }
            String project = safe(projectId);
            Map<String, Object> entry = Json.obj(table.get(safe(source) + ":" + project));
            if (entry != null) {
                return new LinkedHashMap<String, Object>(entry);
            }
            // 保留旧索引的换源兜底规则。
            for (Object value : table.values()) {
                Map<String, Object> other = Json.obj(value);
                if (other != null && project.equals(safe(Json.str(other.get("projectId"), "")))) {
                    return new LinkedHashMap<String, Object>(other);
                }
            }
            return null;
        }
    }

    /** 这台实例的全部记录（界面「已安装」页/排错用）。 */
    public static List<Object> list(String instance) {
        List<Object> out = new ArrayList<Object>();
        synchronized (LOCK) {
            Map<String, Object> table = ofInstance(instance, false);
            if (table == null) {
                return out;
            }
            for (Map.Entry<String, Object> item : table.entrySet()) {
                Map<String, Object> entry = Json.obj(item.getValue());
                if (entry != null) {
                    Map<String, Object> copy = new LinkedHashMap<String, Object>(entry);
                    copy.put("key", item.getKey());
                    out.add(copy);
                }
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ 标记

    /**
     * 给一批搜索结果打上「已安装」标记。
     *
     * @param installed 这台实例里该分类的当前文件名；null 表示没有文件列表，不核对记录
     * @return 同一批 map（就地改，调用方不用换引用）
     */
    public static List<Object> annotate(String instance, String source, String kind,
                                        List<Object> projects, Set<String> installed) {
        if (projects == null) {
            return new ArrayList<Object>();
        }
        if (projects.isEmpty()) {
            return projects;
        }
        Map<String, String> names = new LinkedHashMap<String, String>();
        Map<String, String> disabledNames = new LinkedHashMap<String, String>();
        if (installed != null) {
            for (String name : installed) {
                String token = normalizeToken(name);
                if (!token.isEmpty()) {
                    names.putIfAbsent(token, name);
                }
                if (name != null && name.toLowerCase(Locale.ROOT).endsWith(Mods.DISABLED_SUFFIX)) {
                    disabledNames.putIfAbsent(
                            name.substring(0, name.length() - Mods.DISABLED_SUFFIX.length()), name);
                }
            }
        }
        Map<String, String> exact = new LinkedHashMap<String, String>();
        Map<String, String> byProject = new LinkedHashMap<String, String>();
        String category = safe(kind);
        synchronized (LOCK) {
            Map<String, Object> table = ofInstance(instance, false);
            if (table != null) {
                for (Map.Entry<String, Object> item : table.entrySet()) {
                    Map<String, Object> entry = Json.obj(item.getValue());
                    if (entry == null || !category.equals(safe(Json.str(entry.get("kind"), "mod")))) {
                        continue;
                    }
                    String filename = Json.str(entry.get("file"), "");
                    if (filename.isEmpty()) {
                        continue;
                    }
                    if (installed != null && !installed.contains(filename)) {
                        filename = disabledNames.get(filename);
                        if (filename == null) {
                            continue;
                        }
                    }
                    exact.put(item.getKey(), filename);
                    byProject.putIfAbsent(safe(Json.str(entry.get("projectId"), "")), filename);
                }
            }
        }
        String sourcePrefix = safe(source) + ":";
        for (Object raw : projects) {
            Map<String, Object> project = Json.obj(raw);
            if (project == null) {
                continue;
            }
            String id = Json.str(project.get("id"), "");
            String key = safe(id);
            String match = key.isEmpty() ? null : exact.get(sourcePrefix + key);
            if (match == null && !key.isEmpty()) {
                match = byProject.get(key);
            }
            String matchedBy = "record";
            if (match == null) {
                match = matchByName(Json.str(project.get("slug"), ""), names);
                if (match == null) {
                    match = matchByName(id, names);
                }
                matchedBy = "name";
            }
            project.put("installed", Boolean.valueOf(match != null));
            if (match == null) {
                project.remove("installedFile");
                project.remove("installedBy");
            } else {
                project.put("installedFile", match);
                project.put("installedBy", matchedBy);
            }
        }
        return projects;
    }

    /** 文件名里带 slug 就认（slug 至少 4 个字符，短名不猜）。 */
    private static String matchByName(String slug, Map<String, String> installedNames) {
        String needle = normalizeToken(slug);
        if (needle.length() < MIN_SLUG) {
            return null;
        }
        for (Map.Entry<String, String> name : installedNames.entrySet()) {
            if (name.getKey().contains(needle)) {
                return name.getValue();
            }
        }
        return null;
    }

    /** 只留字母数字（小写）：{@code Sodium-Fabric 0.5.8.jar} → {@code sodiumfabric058jar}。 */
    static String normalizeToken(String text) {
        if (text == null) {
            return "";
        }
        String lower = text.toLowerCase(Locale.ROOT);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < lower.length(); i++) {
            char ch = lower.charAt(i);
            if (Character.isLetterOrDigit(ch)) {
                out.append(ch);
            }
        }
        return out.toString();
    }

    private static String safe(String text) {
        return text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
    }
}
