/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.core;

import com.forgottenmelody.mc.Paths;
import com.forgottenmelody.util.Json;
import com.forgottenmelody.util.Text;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 插件专属数据目录（白皮书 3.2 的 {@code PluginDataStore}）。
 *
 * <p>每个插件一个子目录，key 直接映射成一个 {@code .json} 文件；
 * 写入走 {@link Text#write}（临时文件 + 原子移动），插件写一半被杀也不会留下半截配置。
 * 插件之间互相读不到对方目录 —— 目录名就是插件 id，越界 key 会被拒绝。
 */
public final class PluginStore {

    private final File dir;

    public PluginStore(String pluginId) {
        this(new File(new File(Paths.root(), "plugins"), safe(pluginId) + "/data"));
    }

    public PluginStore(File dir) {
        this.dir = dir;
    }

    public File dir() {
        dir.mkdirs();
        return dir;
    }

    /** 读一个 key；不存在返回 null。 */
    public Object read(String key) {
        File file = file(key);
        if (file == null || !file.isFile()) {
            return null;
        }
        try {
            return Json.parse(Text.read(file));
        } catch (Exception e) {
            return null;
        }
    }

    /** 写一个 key（值为任意 JSON 结构）。 */
    public void write(String key, Object value) throws Exception {
        File file = file(key);
        if (file == null) {
            throw new IllegalArgumentException("非法 key：" + key);
        }
        file.getParentFile().mkdirs();
        Text.write(file, Json.stringify(value == null ? new java.util.LinkedHashMap<String, Object>() : value));
    }

    /** 列出全部 key。 */
    public List<String> list() {
        List<String> out = new ArrayList<String>();
        File[] files = dir().listFiles();
        if (files == null) {
            return out;
        }
        for (File file : files) {
            String name = file.getName();
            if (name.endsWith(".json")) {
                out.add(name.substring(0, name.length() - 5));
            }
        }
        java.util.Collections.sort(out);
        return out;
    }

    private File file(String key) {
        String safe = safe(key);
        if (safe.isEmpty()) {
            return null;
        }
        return new File(dir(), safe + ".json");
    }

    /** 只允许字母数字和 {@code ._-}，避免 {@code ..} 跳出数据目录。 */
    public static String safe(String name) {
        if (name == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < name.length() && sb.length() < 64; i++) {
            char c = name.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '.' || c == '_' || c == '-') {
                sb.append(c);
            }
        }
        return sb.toString().replace("..", "_");
    }
}
