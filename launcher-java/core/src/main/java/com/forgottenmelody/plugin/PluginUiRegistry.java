/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 */
package com.forgottenmelody.plugin;

import com.forgottenmelody.util.Json;
import java.util.*;

/** One registry per running plugin process; only normalized plain text reaches renderers. */
final class PluginUiRegistry {
    private final Map<String, Map<String, Object>> items = new LinkedHashMap<>();

    synchronized Map<String, Object> register(String owner, Map<String, Object> data) {
        String id = Json.str(data.get("id"));
        String type = Json.str(data.get("type"));
        if (id.isEmpty() || !id.matches("[a-z0-9][a-z0-9._-]{0,63}") ||
                !("button".equals(type) || "page".equals(type))) {
            throw new IllegalArgumentException("无效的插件界面 ID 或类型");
        }
        String title = plain(data.get("title"), 80, false);
        if (title.trim().isEmpty()) throw new IllegalArgumentException("缺少标题");
        if (!items.containsKey(id) && items.size() >= 32)
            throw new IllegalArgumentException("每个插件最多注册 32 个界面项目");
        List<String> targets = new ArrayList<>();
        if (!(data.get("targets") instanceof List))
            throw new IllegalArgumentException("缺少界面目标列表");
        for (Object target : Json.list(data.get("targets"))) {
            if (!Arrays.asList("desktop", "retro", "web", "tui").contains(target))
                throw new IllegalArgumentException("未知界面目标");
            if (!targets.contains(target)) targets.add((String) target);
        }
        if (targets.isEmpty()) throw new IllegalArgumentException("未指定界面目标");
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("plugin", owner);
        row.put("id", id);
        row.put("type", type);
        row.put("title", title);
        if ("button".equals(type)) row.put("action", plain(data.get("action"), 80, false));
        if ("page".equals(type)) row.put("text", plain(data.get("text"), 2000, true));
        row.put("targets", Collections.unmodifiableList(targets));
        row = Collections.unmodifiableMap(row);
        items.put(id, row);
        return row;
    }

    synchronized void clear() {
        items.clear();
    }

    synchronized void remove(String id) {
        if (id.isEmpty()) items.clear();
        else items.remove(id);
    }

    synchronized List<Map<String, Object>> list(String target) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> row : items.values())
            if (Json.list(row.get("targets")).contains(target)) result.add(row);
        return result;
    }

    synchronized boolean permitsButton(String target, String id) {
        Map<String, Object> row = items.get(id);
        return row != null && "button".equals(row.get("type")) && Json.list(row.get("targets")).contains(target);
    }

    private static String plain(Object value, int max, boolean multiline) {
        if (!(value instanceof String)) throw new IllegalArgumentException("界面内容必须是文本");
        String str = (String) value;
        if (str.length() > max || str.codePoints().anyMatch(c ->
                (Character.isISOControl(c) && !(multiline && c == '\n')) ||
                (c >= 0x202a && c <= 0x202e) || (c >= 0x2066 && c <= 0x2069))) {
            throw new IllegalArgumentException("界面文字过长或含控制字符");
        }
        return str;
    }
}
