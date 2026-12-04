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
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 本地模组管理：列出、启用/禁用、删除 {@code mods/} 中的模组。
 *
 * <p>元数据按加载器从 jar 内读取：Fabric/Quilt 读 {@code fabric.mod.json} /
 * {@code quilt.mod.json}，Forge 读 {@code META-INF/mods.toml}，NeoForge 读
 * {@code META-INF/neoforge.mods.toml}，旧版 Forge 读 {@code mcmod.info}；
 * 都没有时回退到文件名。
 *
 * <p>禁用模组不会删除文件，只把扩展名改成 {@code .jar.disabled}（游戏只加载 .jar），
 * 这样再次启用即可恢复，也能避免误删。
 */
public final class Mods {

    public static final String DISABLED_SUFFIX = ".disabled";

    /** 一个本地模组文件。 */
    public static final class ModFile {
        public File file;
        public String name;
        public String version;
        public String loader;
        public String description;
        public boolean enabled;
        public long size;

        public String fileName() {
            return file == null ? "" : file.getName();
        }

        /** 用于列表展示的一行摘要。 */
        public String label() {
            StringBuilder sb = new StringBuilder(name);
            if (version != null && !version.isEmpty()) {
                sb.append("  ").append(version);
            }
            return sb.toString();
        }

        @Override
        public String toString() {
            return label();
        }
    }

    private Mods() {
    }

    /** 某个版本使用的实例目录：整合包会为每个实例使用独立目录。 */
    public static File instanceDir(File gameDir, String instancePath) {
        if (instancePath != null && !instancePath.trim().isEmpty()) {
            File dir = new File(instancePath.trim());
            return dir.isAbsolute() ? dir : new File(gameDir, instancePath.trim());
        }
        return gameDir;
    }

    /** 模组目录（不存在时创建）。 */
    public static File modsDir(File instanceDir, boolean create) {
        File dir = new File(instanceDir, "mods");
        if (create && !dir.isDirectory()) {
            dir.mkdirs();
        }
        return dir;
    }

    /** 已解析过的元数据缓存：key = 路径|大小|修改时间。 */
    private static final java.util.Map<String, String[]> META_CACHE =
            java.util.Collections.synchronizedMap(
                    new java.util.LinkedHashMap<String, String[]>(128, 0.75f, true) {
                        @Override
                        protected boolean removeEldestEntry(java.util.Map.Entry<String, String[]> e) {
                            return size() > 2000;
                        }
                    });

    private static String metaKey(File file) {
        return file.getAbsolutePath() + '|' + file.length() + '|' + file.lastModified();
    }

    /**
     * 快速列出模组（只读文件名/大小，不解析 jar 元数据），用于界面先出列表。
     */
    public static List<ModFile> listFast(File modsDir) {
        List<ModFile> result = new ArrayList<ModFile>();
        File[] files = modsDir == null ? null : modsDir.listFiles();
        if (files == null) {
            return result;
        }
        for (File f : files) {
            String lower = f.getName().toLowerCase();
            boolean disabled = lower.endsWith(".jar" + DISABLED_SUFFIX);
            if (!f.isFile() || !(lower.endsWith(".jar") || disabled)) {
                continue;
            }
            ModFile mod = new ModFile();
            mod.file = f;
            mod.enabled = !disabled;
            mod.size = f.length();
            mod.name = stripName(f.getName());
            mod.loader = "";
            mod.version = "";
            mod.description = "";
            result.add(mod);
        }
        Collections.sort(result, new Comparator<ModFile>() {
            @Override
            public int compare(ModFile a, ModFile b) {
                return a.name.compareToIgnoreCase(b.name);
            }
        });
        return result;
    }

    /** 列出模组，启用与禁用都包含；按名称排序（元数据有磁盘缓存）。 */
    public static List<ModFile> list(File modsDir) {
        List<ModFile> result = new ArrayList<ModFile>();
        File[] files = modsDir == null ? null : modsDir.listFiles();
        if (files == null) {
            return result;
        }
        for (File f : files) {
            String lower = f.getName().toLowerCase();
            boolean disabled = lower.endsWith(".jar" + DISABLED_SUFFIX);
            if (!f.isFile() || !(lower.endsWith(".jar") || disabled)) {
                continue;
            }
            ModFile mod = new ModFile();
            mod.file = f;
            mod.enabled = !disabled;
            mod.size = f.length();
            mod.name = stripName(f.getName());
            mod.loader = "未知";
            mod.version = "";
            mod.description = "";
            readCached(mod);
            result.add(mod);
        }
        Collections.sort(result, new Comparator<ModFile>() {
            @Override
            public int compare(ModFile a, ModFile b) {
                return a.name.compareToIgnoreCase(b.name);
            }
        });
        return result;
    }

    /** 启用/禁用：改扩展名，不改文件内容。 */
    public static boolean setEnabled(ModFile mod, boolean enabled) {
        if (mod == null || mod.file == null) {
            return false;
        }
        String name = mod.file.getName();
        String target;
        if (enabled) {
            if (!name.toLowerCase().endsWith(DISABLED_SUFFIX)) {
                return true;
            }
            target = name.substring(0, name.length() - DISABLED_SUFFIX.length());
        } else {
            if (name.toLowerCase().endsWith(DISABLED_SUFFIX)) {
                return true;
            }
            target = name + DISABLED_SUFFIX;
        }
        File dest = new File(mod.file.getParentFile(), target);
        if (mod.file.renameTo(dest)) {
            mod.file = dest;
            mod.enabled = enabled;
            return true;
        }
        return false;
    }

    public static boolean delete(ModFile mod) {
        return mod != null && mod.file != null && mod.file.delete();
    }

    /**
     * 沿 {@code inheritsFrom} 链读取版本 JSON，得到真实加载器（Modrinth 标识）。
     * 整合包版本本身不带加载器关键字，必须查父版本。
     */
    public static String loaderOf(File gameDir, String versionId) {
        String fromName = loaderOf(versionId);
        if (fromName != null) {
            return fromName;
        }
        String id = versionId;
        for (int i = 0; i < 6 && id != null; i++) {
            Map<String, Object> m = readVersionJson(gameDir, id);
            if (m == null) {
                break;
            }
            String parent = Json.str(m.get("inheritsFrom"));
            if (parent == null || parent.isEmpty()) {
                break;
            }
            String loader = loaderOf(parent);
            if (loader != null) {
                return loader;
            }
            id = parent;
        }
        // 版本 JSON 丢了（整合包半成品）时，用安装记录 / 元数据兜底
        InstallRecord record = InstallRecord.read(gameDir, versionId);
        if (record != null && record.loaderType != null && !record.loaderType.isEmpty()) {
            return record.loaderType;
        }
        String[] meta = Paths.readVersionMeta(gameDir, versionId);
        if (meta != null && meta.length >= 3) {
            return meta[2];
        }
        String[] sniffed = sniffFromInstance(gameDir, versionId);
        return sniffed[1];
    }

    /** 沿继承链找到真正的基础 Minecraft 版本号。 */
    public static String mcVersionOf(File gameDir, String versionId) {
        String direct = Compatibility.baseVersion(versionId);
        if (direct != null && direct.matches("\\d+\\.\\d+(\\.\\d+)?.*")) {
            return direct;
        }
        String id = versionId;
        for (int i = 0; i < 6 && id != null; i++) {
            Map<String, Object> m = readVersionJson(gameDir, id);
            if (m == null) {
                break;
            }
            String parent = Json.str(m.get("inheritsFrom"));
            if (parent == null || parent.isEmpty()) {
                break;
            }
            String base = Compatibility.baseVersion(parent);
            if (base != null && base.matches("\\d+\\.\\d+(\\.\\d+)?.*")) {
                return base;
            }
            id = parent;
        }
        InstallRecord record = InstallRecord.read(gameDir, versionId);
        if (record != null && record.mc != null && !record.mc.isEmpty()) {
            return record.mc;
        }
        String[] meta = Paths.readVersionMeta(gameDir, versionId);
        if (meta != null && meta.length >= 2) {
            return meta[1];
        }
        String[] sniffed = sniffFromInstance(gameDir, versionId);
        return sniffed[0] == null ? direct : sniffed[0];
    }

    /** 推断结果缓存：gameDir|versionId -> {mc, loader}。 */
    private static final Map<String, String[]> SNIFF_CACHE =
            java.util.Collections.synchronizedMap(new java.util.HashMap<String, String[]>());

    /**
     * 版本 JSON / 安装记录都没有时，从实例 mods 里的 jar 推断 MC 版本与加载器。
     *
     * <p>老版本启动器装的整合包可能只剩实例目录，没有版本 JSON；这时如果不去推断，
     * 模组搜索会因为「当前版本未知」而下载错版本的模组，进游戏当然加载失败。
     */
    static String[] sniffFromInstance(File gameDir, String versionId) {
        String key = gameDir.getAbsolutePath() + "|" + versionId;
        String[] cached = SNIFF_CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        String[] result = new String[]{null, null};
        try {
            com.forgottenmelody.config.ConfigStore config =
                    new com.forgottenmelody.config.ConfigStore();
            File instance = Isolation.resolve(gameDir, versionId,
                    config.getInstanceDir(versionId), config.getIsolation());
            File modsDir = new File(instance, "mods");
            File[] jars = modsDir.listFiles();
            if (jars == null) {
                modsDir = new File(gameDir, "mods");
                jars = modsDir.listFiles();
            }
            if (jars == null) {
                SNIFF_CACHE.put(key, result);
                return result;
            }
            java.util.Map<String, Integer> mcVotes = new java.util.HashMap<String, Integer>();
            java.util.Map<String, Integer> loaderVotes = new java.util.HashMap<String, Integer>();
            int checked = 0;
            for (File jar : jars) {
                if (checked >= 12) {
                    break;
                }
                if (!jar.isFile() || !jar.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".jar")) {
                    continue;
                }
                checked++;
                try {
                    ModSorter.Spec spec = ModSorter.metaSpec(jar);
                    if (spec != null && spec.known()) {
                        Integer c = mcVotes.get(spec.version);
                        mcVotes.put(spec.version, c == null ? 1 : c + 1);
                    }
                    String loader = ModSorter.loaderOf(jar);
                    if (loader != null && !loader.isEmpty()) {
                        Integer c = loaderVotes.get(loader);
                        loaderVotes.put(loader, c == null ? 1 : c + 1);
                    }
                } catch (Throwable ignored) {
                    // 单个坏 jar 不影响推断
                }
            }
            result[0] = mostVoted(mcVotes);
            result[1] = mostVoted(loaderVotes);
        } catch (Throwable ignored) {
            // 推断失败就当未知
        }
        SNIFF_CACHE.put(key, result);
        return result;
    }

    private static String mostVoted(Map<String, Integer> votes) {
        String best = null;
        int bestCount = 0;
        for (Map.Entry<String, Integer> e : votes.entrySet()) {
            if (e.getValue() > bestCount) {
                best = e.getKey();
                bestCount = e.getValue();
            }
        }
        return best;
    }

    private static Map<String, Object> readVersionJson(File gameDir, String id) {
        File json = new File(new File(new File(gameDir, "versions"), id), id + ".json");
        if (!json.isFile()) {
            return null;
        }
        try {
            byte[] bytes = java.nio.file.Files.readAllBytes(json.toPath());
            return Json.obj(Json.parse(new String(bytes, StandardCharsets.UTF_8)));
        } catch (Exception e) {
            return null;
        }
    }

    /** 从版本 ID 推断加载器（Modrinth 的加载器标识）。 */
    public static String loaderOf(String versionId) {
        if (versionId == null) {
            return null;
        }
        String lower = versionId.toLowerCase();
        if (lower.contains("neoforge")) {
            return "neoforge";
        }
        if (lower.contains("forge")) {
            return "forge";
        }
        if (lower.contains("quilt")) {
            return "quilt";
        }
        if (lower.contains("fabric")) {
            return "fabric";
        }
        return null;
    }

    /**
     * 读取一个版本可用的模组目录：优先整合包实例目录，其次游戏目录。
     */
    public static File resolveModsDir(File gameDir, String versionId, String instancePath,
                                      boolean create) {
        File instance = instanceDir(gameDir, instancePath);
        return modsDir(instance, create);
    }

    // ---------------------------------------------------------------- 元数据

    /** 读取并缓存 jar 内的模组元数据（Fabric/Quilt/Forge/NeoForge/mcmod.info）。 */
    private static void readCached(ModFile mod) {
        String key = metaKey(mod.file);
        String[] cached = META_CACHE.get(key);
        if (cached != null) {
            mod.loader = cached[0];
            mod.version = cached[1];
            return;
        }
        readMetadata(mod);
        META_CACHE.put(key, new String[]{mod.loader, mod.version});
    }

    private static void readMetadata(ModFile mod) {
        ZipFile zip = null;
        try {
            zip = new ZipFile(mod.file);
            String fabricated = readEntry(zip, "fabric.mod.json");
            if (fabricated != null) {
                parseFabric(mod, fabricated, "Fabric");
                return;
            }
            String quilt = readEntry(zip, "quilt.mod.json");
            if (quilt != null) {
                parseQuilt(mod, quilt);
                return;
            }
            String neo = readEntry(zip, "META-INF/neoforge.mods.toml");
            if (neo != null) {
                parseToml(mod, neo, "NeoForge");
                return;
            }
            String forge = readEntry(zip, "META-INF/mods.toml");
            if (forge != null) {
                parseToml(mod, forge, "Forge");
                return;
            }
            String legacy = readEntry(zip, "mcmod.info");
            if (legacy != null) {
                parseMcmodInfo(mod, legacy);
            }
        } catch (Exception ignored) {
            // 损坏的 jar 仍可列出，删除/禁用由用户决定。
        } finally {
            if (zip != null) {
                try {
                    zip.close();
                } catch (IOException ignored) {
                    // 忽略。
                }
            }
        }
    }

    private static String readEntry(ZipFile zip, String name) {
        ZipEntry entry = zip.getEntry(name);
        if (entry == null || entry.getSize() > 512 * 1024) {
            return null;
        }
        InputStream in = null;
        try {
            in = zip.getInputStream(entry);
            byte[] buf = new byte[8192];
            StringBuilder sb = new StringBuilder();
            int n;
            while ((n = in.read(buf)) > 0 && sb.length() < 256 * 1024) {
                sb.append(new String(buf, 0, n, StandardCharsets.UTF_8));
            }
            return sb.toString();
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

    private static void parseFabric(ModFile mod, String json, String loader) {
        Map<String, Object> m = Json.obj(Json.parse(json));
        if (m == null) {
            return;
        }
        mod.loader = loader;
        String name = Json.str(m.get("name"));
        if (name != null && !name.isEmpty()) {
            mod.name = name;
        }
        mod.version = Json.str(m.get("version"), "");
        mod.description = Json.str(m.get("description"), "");
    }

    private static void parseQuilt(ModFile mod, String json) {
        Map<String, Object> root = Json.obj(Json.parse(json));
        Map<String, Object> m = root == null ? null : Json.obj(root.get("quilt_loader"));
        Map<String, Object> meta = m == null ? null : Json.obj(m.get("metadata"));
        mod.loader = "Quilt";
        if (meta != null) {
            String name = Json.str(meta.get("name"));
            if (name != null && !name.isEmpty()) {
                mod.name = name;
            }
            mod.version = Json.str(meta.get("version"), "");
            mod.description = Json.str(meta.get("description"), "");
        }
        if (m != null && mod.version.isEmpty()) {
            mod.version = Json.str(m.get("version"), "");
        }
    }

    /** 极简 TOML 解析：只取第一个 [[mods]] 块的 modId/version/displayName/description。 */
    private static void parseToml(ModFile mod, String toml, String loader) {
        mod.loader = loader;
        String[] lines = toml.split("\n");
        boolean inMods = false;
        for (String raw : lines) {
            String line = raw.trim();
            if (line.startsWith("[[")) {
                inMods = line.replace(" ", "").startsWith("[[mods]]");
                continue;
            }
            if (!inMods || line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            int eq = line.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String key = line.substring(0, eq).trim();
            String value = unquote(line.substring(eq + 1).trim());
            if ("displayName".equals(key) && !value.isEmpty()) {
                mod.name = value;
            } else if ("version".equals(key) && !value.isEmpty()) {
                mod.version = value;
            } else if ("description".equals(key) && !value.isEmpty()) {
                mod.description = value;
            }
        }
    }

    private static void parseMcmodInfo(ModFile mod, String json) {
        Object root = Json.parse(json);
        List<Object> list = Json.list(root);
        if (list == null) {
            Map<String, Object> m = Json.obj(root);
            list = m == null ? null : Json.list(m.get("modList"));
        }
        if (list == null || list.isEmpty()) {
            return;
        }
        Map<String, Object> m = Json.obj(list.get(0));
        if (m == null) {
            return;
        }
        mod.loader = "Forge";
        String name = Json.str(m.get("name"));
        if (name != null && !name.isEmpty()) {
            mod.name = name;
        }
        mod.version = Json.str(m.get("version"), "");
        mod.description = Json.str(m.get("description"), "");
    }

    private static String unquote(String value) {
        if (value.length() >= 2 && (value.startsWith("\"") && value.endsWith("\"")
                || value.startsWith("'") && value.endsWith("'"))) {
            return value.substring(1, value.length() - 1);
        }
        int hash = value.indexOf('#');
        return (hash > 0 ? value.substring(0, hash) : value).trim();
    }

    private static String stripName(String fileName) {
        String name = fileName;
        int dot = name.toLowerCase().lastIndexOf(".jar");
        if (dot > 0) {
            name = name.substring(0, dot);
        }
        return name.replace('_', ' ').trim();
    }

    /**
     * 拖入/选择的模组文件复制进 mods 目录，不覆盖同名文件（自动加 -2/-3）。
     */
    public static File installJar(File modsDir, File jar) throws IOException {
        if (jar == null || !jar.isFile()) {
            throw new IOException("文件不存在");
        }
        if (!looksLikeJar(jar)) {
            throw new IOException("不是有效的模组文件（.jar）");
        }
        if (!modsDir.isDirectory() && !modsDir.mkdirs() && !modsDir.isDirectory()) {
            throw new IOException("无法创建 mods 目录：" + modsDir);
        }
        File dest = new File(modsDir, jar.getName());
        if (dest.isFile() && dest.length() == jar.length()) {
            return dest;
        }
        int n = 2;
        String base = jar.getName();
        String stem = base;
        String ext = "";
        int dot = base.lastIndexOf('.');
        if (dot > 0) {
            stem = base.substring(0, dot);
            ext = base.substring(dot);
        }
        while (dest.exists()) {
            dest = new File(modsDir, stem + "-" + n + ext);
            n++;
        }
        java.io.InputStream in = new java.io.FileInputStream(jar);
        try {
            java.io.OutputStream out = new java.io.FileOutputStream(dest);
            try {
                byte[] buf = new byte[65536];
                int r;
                while ((r = in.read(buf)) > 0) {
                    out.write(buf, 0, r);
                }
            } finally {
                out.close();
            }
        } finally {
            in.close();
        }
        return dest;
    }

    /** 读取文件头判断 jar 是否为有效 zip（用于安装后的快速校验）。 */
    public static boolean looksLikeJar(File file) {
        if (file == null || !file.isFile() || file.length() < 4) {
            return false;
        }
        InputStream in = null;
        try {
            in = new FileInputStream(file);
            return in.read() == 'P' && in.read() == 'K';
        } catch (IOException e) {
            return false;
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
}
