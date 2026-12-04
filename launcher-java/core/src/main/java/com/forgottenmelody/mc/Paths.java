/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.mc;

import java.io.File;

/**
 * 启动器自身的数据目录（放在游戏目录之外）。
 *
 * <p>另一个启动器（官方 / HMCL / PCL 等）只认识 {@code .minecraft} 里的标准结构
 * （{@code versions/}、{@code libraries/}、{@code assets/}、{@code mods/}、{@code logs/}）。
 * 启动器自己的缓存、安装器、整合包实例、运行日志如果写进 {@code .minecraft}，
 * 会让目录看起来「被改过」，也容易被其他启动器/清理工具误删。
 *
 * <p>因此这些**非标准**内容统一放到 {@code ~/.forgotten-melody/}：
 * <ul>
 *   <li>{@code instances/}：整合包 / 加载器+OptiFine 组合版本的独立游戏目录；</li>
 *   <li>{@code cache/installers/}：Forge/NeoForge/OptiFine 安装器缓存；</li>
 *   <li>{@code logs/}：启动器捕获的游戏输出；</li>
 *   <li>{@code cache/}：版本清单缓存等。</li>
 * </ul>
 */
public final class Paths {

    public static final String DIR_NAME = ".forgotten-melody";
    /** 组合安装产生的中间版本标记文件。 */
    public static final String MARKER = ".mclauncher-intermediate";

    private Paths() {
    }

    /**
     * 启动器数据根目录。
     *
     * <p>默认 {@code ~/.forgotten-melody}；可以用 {@code -Dmelody.home=<目录>} 或环境变量
     * {@code FM_HOME} 换到别处。测试/多开时要紧：一份数据一个目录，别拿真实存档做实验。
     */
    public static File root() {
        String override = System.getProperty("melody.home");
        if (override == null || override.trim().isEmpty()) {
            override = System.getenv("FM_HOME");
        }
        File dir = override == null || override.trim().isEmpty()
                ? new File(System.getProperty("user.home", "."), DIR_NAME)
                : new File(override.trim());
        if (!dir.isDirectory()) {
            dir.mkdirs();
        }
        return dir;
    }

    /** 整合包 / 组合版本的独立实例目录。 */
    public static File instances() {
        return sub("instances");
    }

    /** 安装器缓存目录。 */
    public static File installers() {
        return sub("cache" + File.separator + "installers");
    }

    /** 启动器日志目录。 */
    public static File logs() {
        return sub("logs");
    }

    /** 启动器缓存目录（版本清单等）。 */
    public static File cache() {
        return sub("cache");
    }

    /** 安装元数据文件：版本 JSON 丢失时用于自动重建。 */
    public static final String META = ".mclauncher-meta";

    /** 记录版本由哪种加载器安装（kind/mc/loader），供自动修复重建。 */
    public static void writeVersionMeta(File gameDir, String versionId, String kind,
                                        String mc, String loader) {
        File dir = new File(new File(gameDir, "versions"), versionId);
        if (!dir.isDirectory()) {
            return;
        }
        java.util.Map<String, Object> m = new java.util.LinkedHashMap<String, Object>();
        m.put("kind", kind == null ? "" : kind);
        m.put("mc", mc == null ? "" : mc);
        m.put("loader", loader == null ? "" : loader);
        try {
            com.forgottenmelody.util.Text.write(new File(dir, META),
                    com.forgottenmelody.util.Json.stringify(m));
        } catch (Exception ignored) {
            // 元数据写入失败不影响安装
        }
    }

    /** 读取安装元数据；没有或损坏时返回 null。 */
    public static String[] readVersionMeta(File gameDir, String versionId) {
        File file = new File(new File(new File(gameDir, "versions"), versionId), META);
        try {
            String text = com.forgottenmelody.util.Text.readOrNull(file);
            if (text == null) {
                return null;
            }
            java.util.Map<String, Object> m = com.forgottenmelody.util.Json.obj(
                    com.forgottenmelody.util.Json.parse(text));
            if (m == null) {
                return null;
            }
            String kind = com.forgottenmelody.util.Json.str(m.get("kind"), "");
            String mc = com.forgottenmelody.util.Json.str(m.get("mc"), "");
            String loader = com.forgottenmelody.util.Json.str(m.get("loader"), "");
            if (kind.isEmpty() || mc.isEmpty() || loader.isEmpty()) {
                return null;
            }
            return new String[]{kind, mc, loader};
        } catch (Exception e) {
            return null;
        }
    }

    /** 标记为「中间版本」：文件仍保留（供 inheritance 使用），但不在版本列表里显示。 */
    public static void markIntermediate(File gameDir, String versionId) {
        File dir = new File(new File(gameDir, "versions"), versionId);
        if (!dir.isDirectory()) {
            return;
        }
        try {
            new File(dir, MARKER).createNewFile();
        } catch (Exception ignored) {
            // 标记失败不影响功能
        }
    }

    /** 是否为中间版本（组合安装产生的基版/加载器版本）。 */
    public static boolean isIntermediate(File versionDir) {
        return versionDir != null && new File(versionDir, MARKER).isFile();
    }

    /** 版本目录列表快照，用于判断某次安装新增了哪些版本。 */
    public static java.util.Set<String> versionIds(File gameDir) {
        java.util.Set<String> ids = new java.util.TreeSet<String>();
        File[] dirs = new File(gameDir, "versions").listFiles();
        if (dirs != null) {
            for (File d : dirs) {
                if (d.isDirectory()) {
                    ids.add(d.getName());
                }
            }
        }
        return ids;
    }

    private static File sub(String relative) {
        File dir = new File(root(), relative);
        if (!dir.isDirectory()) {
            dir.mkdirs();
        }
        return dir;
    }

    /**
     * 复制一个已安装版本（目录 + JSON），自动改名并同步 JSON 里的 {@code id}。
     *
     * <p>加载器 jar 都在共享的 {@code libraries/} 里，因此只要复制版本目录，
     * 就能得到一个可独立启动/单独配置的副本，不需要重新下载。
     *
     * @return 新版本 ID
     */
    public static String copyVersion(File gameDir, String sourceId) throws java.io.IOException {
        File versionsDir = new File(gameDir, "versions");
        File srcDir = new File(versionsDir, sourceId);
        String baseId = cloneBaseOf(srcDir, sourceId);
        String newId = uniqueId(versionsDir, null, baseId);
        File dstDir = new File(versionsDir, newId);
        copyTree(srcDir, dstDir);
        File srcJson = new File(srcDir, sourceId + ".json");
        File dstJson = new File(dstDir, newId + ".json");
        if (srcJson.isFile()) {
            String text = com.forgottenmelody.util.Text.readOrNull(srcJson);
            if (text != null) {
                java.util.Map<String, Object> json = com.forgottenmelody.util.Json.obj(
                        com.forgottenmelody.util.Json.parse(text));
                if (json != null) {
                    json.put("id", newId);
                    com.forgottenmelody.util.Text.write(dstJson,
                            com.forgottenmelody.util.Json.stringify(json));
                }
            }
        }
        File stale = new File(dstDir, sourceId + ".json");
        if (stale.isFile() && !stale.equals(dstJson)) {
            stale.delete();
        }
        // 复制过来的客户端 jar 仍叫 <sourceId>.jar，而新 JSON 的 id 是 newId，
        // jarName 会被推断成 <newId>.jar —— 不改名的话启动器会认为缺客户端而重新下载
        // 10–40 MB。这里直接改名，并把「克隆来源」记下来供下次命名使用。
        File srcJar = new File(dstDir, sourceId + ".jar");
        File dstJar = new File(dstDir, newId + ".jar");
        if (srcJar.isFile() && !srcJar.renameTo(dstJar)) {
            // 改名失败（被占用）时退回：在 JSON 里显式写 jar 字段
            String text = com.forgottenmelody.util.Text.readOrNull(dstJson);
            java.util.Map<String, Object> json = text == null ? null
                    : com.forgottenmelody.util.Json.obj(com.forgottenmelody.util.Json.parse(text));
            if (json != null) {
                json.put("jar", sourceId);
                com.forgottenmelody.util.Text.write(dstJson,
                        com.forgottenmelody.util.Json.stringify(json));
            }
        }
        markClone(dstDir, baseId);
        return newId;
    }

    /**
     * 为一个已安装的原版版本创建「别名版本」：{@code 1.8.9} → {@code 1.8.9-2}。
     *
     * <p>只写一个继承父版本的 JSON（几行），不复制 10 MB 客户端 jar：
     * 启动时父版本提供 classpath/参数，游戏目录则是别名自己的，从而实现
     * 「同一个原版版本装多份、各自独立存档/模组」。
     *
     * @return 新版本 ID
     */
    public static String createAlias(File gameDir, String parentId) throws java.io.IOException {
        File versionsDir = new File(gameDir, "versions");
        String baseId = cloneBaseOf(new File(versionsDir, parentId), parentId);
        String newId = uniqueId(versionsDir, null, baseId);
        File dir = new File(versionsDir, newId);
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new java.io.IOException("无法创建版本目录：" + dir);
        }
        java.util.Map<String, Object> json = new java.util.LinkedHashMap<String, Object>();
        json.put("id", newId);
        json.put("inheritsFrom", parentId);
        json.put("type", "release");
        json.put("releaseTime", new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX")
                .format(new java.util.Date()));
        com.forgottenmelody.util.Text.write(new File(dir, newId + ".json"),
                com.forgottenmelody.util.Json.stringify(json));
        markClone(dir, baseId);
        return newId;
    }

    /** 克隆元数据：记录这个版本是从哪个 ID 复制来的（用于继续 -2/-3 命名）。 */
    public static final String CLONE_META = ".mclauncher-clone";

    static void markClone(File dir, String baseId) {
        try {
            com.forgottenmelody.util.Text.write(new File(dir, CLONE_META), baseId);
        } catch (Exception ignored) {
            // 记录失败只影响命名，不影响启动
        }
    }

    /** 该版本目录是从哪个 ID 克隆出来的（没有元数据时就是它自己）。 */
    static String cloneBaseOf(File versionDir, String id) {
        String recorded = readCloneBase(new File(versionDir, CLONE_META));
        return recorded == null || recorded.isEmpty() ? id : recorded;
    }

    /**
     * 去掉重复安装产生的 {@code -2}/{@code -3}… 后缀。
     *
     * <p>只认自己写的克隆元数据：早期实现无条件剥掉结尾的 {@code -数字}，
     * 会把整合包名里的 {@code …-beta-2} 也吃掉，导致副本命名错乱（进而找不到原版本）。
     */
    public static String stripCloneSuffix(String id) {
        if (id == null) {
            return "";
        }
        File dir = new File(new File(root(), "instances"), id);
        String base = readCloneBase(new File(dir, CLONE_META));
        if (base != null) {
            return base;
        }
        // 版本目录里的元数据由调用方（copyVersion/createAlias）从 gameDir 侧传入，
        // 这里只能按约定返回原 id。
        return id;
    }

    /** 读取某版本目录里的克隆来源（没有返回 null）。 */
    public static String readCloneBase(File meta) {
        try {
            if (meta == null || !meta.isFile()) {
                return null;
            }
            String text = com.forgottenmelody.util.Text.readOrNull(meta);
            if (text == null) {
                return null;
            }
            text = text.trim();
            return text.isEmpty() ? null : text;
        } catch (Exception e) {
            return null;
        }
    }

    private static void copyTree(File from, File to) throws java.io.IOException {
        if (!from.isDirectory()) {
            return;
        }
        if (!to.isDirectory() && !to.mkdirs()) {
            throw new java.io.IOException("无法创建目录：" + to);
        }
        File[] children = from.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            File target = new File(to, child.getName());
            if (child.isDirectory()) {
                copyTree(child, target);
            } else {
                java.io.InputStream in = new java.io.FileInputStream(child);
                java.io.OutputStream out = new java.io.FileOutputStream(target);
                try {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                    }
                } finally {
                    in.close();
                    out.close();
                }
            }
        }
    }

    /**
     * 给重复的版本/实例挑一个不冲突的名字：{@code id} → {@code id-2} → {@code id-3}…
     *
     * @param versionDir 版本目录（{@code versions/}）
     * @param instance  实例目录（可以为 null，只检查版本目录）
     */
    public static String uniqueId(File versionDir, File instance, String baseId) {
        String id = baseId;
        for (int i = 2; i < 1000; i++) {
            boolean versionExists = new File(versionDir, id).exists();
            boolean instanceExists = instance != null && new File(instance, id).exists();
            if (!versionExists && !instanceExists) {
                return id;
            }
            id = baseId + "-" + i;
        }
        return baseId + "-" + System.currentTimeMillis();
    }
}
