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
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 读取模组 jar 内部声明的依赖。
 *
 * <p>Modrinth 的 API 只列出「项目级依赖」，很多加载器层面的前置（最典型的是
 * Fabric API：JEI 的 {@code fabric.mod.json} 里写着 {@code fabric-api >=0.92}，
 * 但 Modrinth API 不把它列进 dependencies）不会被返回。此时只能靠读 jar 元数据：
 *
 * <ul>
 *   <li>Fabric：{@code fabric.mod.json} 的 {@code depends}</li>
 *   <li>Quilt：{@code quilt.mod.json} 的 {@code quilt_loader.depends}</li>
 *   <li>Forge / NeoForge：{@code META-INF/mods.toml} / {@code neoforge.mods.toml}
 *       中 {@code mandatory=true} 的依赖项</li>
 * </ul>
 *
 * <p>结果里会过滤掉游戏/加载器/Java 这类不是「可安装模组」的 ID。
 */
public final class Dependencies {

    /** 一个模组 ID 到版本范围的映射（顺序保持可读）。 */
    public static final class Declared {
        public final Map<String, String> mods = new LinkedHashMap<String, String>();
        /** 本模组自身的 ID（含 Fabric 的 provides 别名），用于判断依赖是否已满足。 */
        public final java.util.Set<String> provides = new java.util.LinkedHashSet<String>();
        public final String loader;

        Declared(String loader) {
            this.loader = loader;
        }

        public boolean isEmpty() {
            return mods.isEmpty();
        }
    }

    private Dependencies() {
    }

    /** 解析结果缓存（300 个模组的包反复补依赖时，省掉上千次 zip 打开）。 */
    private static final Map<String, Declared> CACHE =
            java.util.Collections.synchronizedMap(new LinkedHashMap<String, Declared>() {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Declared> eldest) {
                    return size() > 4000;
                }
            });

    private static String cacheKey(File jar) {
        if (jar == null) {
            return null;
        }
        return jar.getAbsolutePath() + "|" + jar.length() + "|" + jar.lastModified();
    }

    /** 解析 jar 内声明的依赖（带缓存）；无法识别时返回空结果。 */
    public static Declared read(File jar) {
        String key = cacheKey(jar);
        if (key != null) {
            Declared cached = CACHE.get(key);
            if (cached != null) {
                return cached;
            }
        }
        Declared parsed = readUncached(jar);
        if (key != null && parsed != null) {
            CACHE.put(key, parsed);
        }
        return parsed;
    }

    private static Declared readUncached(File jar) {
        ZipFile zip = null;
        try {
            zip = new ZipFile(jar);
            Declared fabric = fabric(zip, "fabric.mod.json", "Fabric");
            if (fabric != null) {
                return fabric;
            }
            Declared quilt = quilt(zip);
            if (quilt != null) {
                return quilt;
            }
            Declared neo = toml(zip, "META-INF/neoforge.mods.toml", "NeoForge");
            if (neo != null) {
                return neo;
            }
            Declared forge = toml(zip, "META-INF/mods.toml", "Forge");
            if (forge != null) {
                return forge;
            }
        } catch (Exception ignored) {
            // 损坏的 jar：没有依赖信息。
        } finally {
            if (zip != null) {
                try {
                    zip.close();
                } catch (IOException ignored) {
                    // 忽略。
                }
            }
        }
        return new Declared("");
    }

    /** 该模组 ID 是否是可安装的依赖（过滤掉 minecraft/fabricloader/java 等）。 */
    static boolean installable(String id) {
        if (id == null || id.isEmpty()) {
            return false;
        }
        String lower = id.toLowerCase();
        // 这些是「环境/加载器」而不是可安装的模组；fabric-api 仍是模组，需要保留。
        String[] skip = {"minecraft", "java", "fabricloader", "fabric-loader", "quilt_loader",
                "quilt-loader", "forge", "neoforge", "javafml", "lowcodefml", "mixinextras"};
        for (String s : skip) {
            if (lower.equals(s)) {
                return false;
            }
        }
        return true;
    }

    // ---------------------------------------------------------------- 解析

    private static Declared fabric(ZipFile zip, String entry, String loader) {
        String text = readText(zip, entry);
        if (text == null) {
            return null;
        }
        Map<String, Object> m = Json.obj(Json.parse(text));
        if (m == null) {
            return null;
        }
        Declared declared = new Declared(loader);
        String id = Json.str(m.get("id"));
        if (id != null && !id.isEmpty()) {
            declared.provides.add(id);
        }
        Map<String, Object> provided = Json.obj(m.get("provides"));
        if (provided != null) {
            for (String key : provided.keySet()) {
                declared.provides.add(key);
            }
        }
        collect(declared, Json.obj(m.get("depends")));
        return declared;
    }

    private static Declared quilt(ZipFile zip) {
        String text = readText(zip, "quilt.mod.json");
        if (text == null) {
            return null;
        }
        Map<String, Object> root = Json.obj(Json.parse(text));
        Map<String, Object> loader = root == null ? null : Json.obj(root.get("quilt_loader"));
        Declared declared = new Declared("Quilt");
        if (loader != null) {
            String id = Json.str(loader.get("id"));
            if (id != null && !id.isEmpty()) {
                declared.provides.add(id);
            }
            collect(declared, Json.obj(loader.get("depends")));
        }
        return declared;
    }

    /** 极简 mods.toml 解析：只取 [[dependencies.<modid>]] 中 mandatory=true 的 modId。 */
    private static Declared toml(ZipFile zip, String entry, String loader) {
        String text = readText(zip, entry);
        if (text == null) {
            return null;
        }
        Declared declared = new Declared(loader);
        boolean inModsBlock = false;
        String currentMod = null;
        String pendingModId = null;
        boolean mandatory = false;
        String pendingRange = "";
        for (String raw : text.split("\n")) {
            String line = raw.trim();
            if (line.startsWith("[[")) {
                flush(declared, pendingModId, mandatory, pendingRange);
                pendingModId = null;
                mandatory = false;
                pendingRange = "";
                inModsBlock = line.replace(" ", "").startsWith("[[mods]]");
                if (line.replace(" ", "").startsWith("[[dependencies.")) {
                    int dot = line.indexOf("dependencies.");
                    int end = line.indexOf(']', dot);
                    currentMod = end > dot ? line.substring(dot + 13, end).trim() : null;
                } else {
                    currentMod = null;
                }
                continue;
            }
            // [[mods]] 块里没有 currentMod，但这里的 modId 是「本模组自身的 ID」，
            // 必须收进 provides，否则已安装的 Forge/NeoForge 模组对依赖解析来说是“不存在”，
            // 每次「补全依赖」都会把已有前置重新下一次。
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            if (!inModsBlock && currentMod == null) {
                continue;
            }
            int eq = line.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String key = line.substring(0, eq).trim();
            String value = line.substring(eq + 1).trim();
            if ("modId".equals(key)) {
                String modId = unquote(value);
                if (inModsBlock) {
                    declared.provides.add(modId);
                } else {
                    pendingModId = modId;
                }
            } else if ("mandatory".equals(key)) {
                mandatory = "true".equalsIgnoreCase(unquote(value));
            } else if ("versionRange".equals(key)) {
                pendingRange = unquote(value);
            }
        }
        flush(declared, pendingModId, mandatory, pendingRange);
        return declared;
    }

    private static void flush(Declared declared, String modId, boolean mandatory, String range) {
        if (!mandatory || !installable(modId) || declared.mods.containsKey(modId)) {
            return;
        }
        declared.mods.put(modId, range == null ? "" : range);
    }

    private static void collect(Declared declared, Map<String, Object> depends) {
        if (depends == null) {
            return;
        }
        for (Map.Entry<String, Object> e : depends.entrySet()) {
            if (!installable(e.getKey())) {
                continue;
            }
            String range = e.getValue() instanceof String ? (String) e.getValue() : "";
            declared.mods.put(e.getKey(), range);
        }
    }

    private static String readText(ZipFile zip, String name) {
        ZipEntry entry = zip.getEntry(name);
        if (entry == null || entry.getSize() > 512 * 1024) {
            return null;
        }
        InputStream in = null;
        try {
            in = zip.getInputStream(entry);
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) {
                    // 忽略。
                }
            }
        }
    }

    private static String unquote(String value) {
        String v = value;
        int hash = v.indexOf('#');
        if (hash > 0) {
            v = v.substring(0, hash).trim();
        }
        if (v.length() >= 2 && (v.startsWith("\"") && v.endsWith("\"")
                || v.startsWith("'") && v.endsWith("'"))) {
            return v.substring(1, v.length() - 1);
        }
        return v;
    }
}
