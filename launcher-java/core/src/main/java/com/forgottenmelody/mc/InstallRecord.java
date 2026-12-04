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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 安装记录：每次安装/修补后，在版本目录写一份「这次到底装了什么」的验证文件。
 *
 * <p>为什么需要它：自动修复 / 校验修复在面对整合包或加载器环境时，只能看到「版本 JSON 缺了」
 * 或「加载器目录没了」，很容易修错方向——比如把整合包当原版重下、把 Forge 环境换成别的
 * 加载器、或者只重建 JSON 却丢掉了原本的模组清单。有了安装记录就能：
 *
 * <ul>
 *   <li>知道这个版本是「原版 / 加载器 / 整合包 / 加载器+OptiFine」中的哪一种；</li>
 *   <li>知道当初用的加载器类型与版本（修补时按原样重装，不串版本）；</li>
 *   <li>知道整合包的来源文件与逐文件清单（路径 + 大小 + SHA-1），修补实例环境时
 *       只补缺失/损坏的模组，不会覆盖用户自己加的东西；</li>
 *   <li>缓存原始整合包文件，离线也能修补。</li>
 * </ul>
 *
 * <p>文件位置：{@code versions/<id>/.mclauncher-install.json}（与旧的
 * {@code .mclauncher-meta} 并存，旧文件继续给老逻辑读）。
 */
public final class InstallRecord {

    /** 记录文件版本，便于以后升级格式。 */
    private static final int FORMAT = 2;
    private static final String FILE = ".mclauncher-install.json";

    /** 一个被安装的文件（整合包实例文件或加载器产物）。 */
    public static final class Entry {
        public String path;
        public long size;
        public String sha1;
        /** 下载地址（来自整合包索引）；用于缓存里没有、需要重新下载的文件。 */
        public String url = "";

        Entry(String path, long size, String sha1) {
            this.path = path;
            this.size = size;
            this.sha1 = sha1 == null ? "" : sha1;
        }
    }

    // ---- 内容 ----
    public String versionId = "";
    /** vanilla / loader / pack / combo / optifine */
    public String kind = "";
    public String mc = "";
    /** fabric / quilt / forge / neoforge / "" */
    public String loaderType = "";
    public String loaderVersion = "";
    /** 加载器对应的版本目录名（inheritsFrom 指向它） */
    public String loaderId = "";
    public String packId = "";
    public String packName = "";
    public String packVersion = "";
    public String packFormat = "";
    /** 原始整合包文件的 SHA-1 与缓存副本（修补用） */
    public String packSha1 = "";
    public String packCache = "";
    public long createdAt;
    public String tool = "";
    /** 整合包实例文件清单（相对实例目录）。 */
    public final List<Entry> files = new ArrayList<Entry>();

    private InstallRecord() {
    }

    private static File fileOf(File gameDir, String versionId) {
        return new File(new File(new File(gameDir, "versions"), versionId), FILE);
    }

    /** 读取安装记录；不存在或损坏返回 {@code null}。 */
    public static InstallRecord read(File gameDir, String versionId) {
        if (gameDir == null || versionId == null || versionId.isEmpty()) {
            return null;
        }
        File file = fileOf(gameDir, versionId);
        try {
            String text = com.forgottenmelody.util.Text.readOrNull(file);
            if (text == null) {
                return null;
            }
            Map<String, Object> m = Json.obj(Json.parse(text));
            if (m == null) {
                return null;
            }
            InstallRecord record = new InstallRecord();
            record.versionId = Json.str(m.get("versionId"), versionId);
            record.kind = Json.str(m.get("kind"), "");
            record.mc = Json.str(m.get("mc"), "");
            record.loaderType = Json.str(m.get("loaderType"), "");
            record.loaderVersion = Json.str(m.get("loaderVersion"), "");
            record.loaderId = Json.str(m.get("loaderId"), "");
            record.packId = Json.str(m.get("packId"), "");
            record.packName = Json.str(m.get("packName"), "");
            record.packVersion = Json.str(m.get("packVersion"), "");
            record.packFormat = Json.str(m.get("packFormat"), "");
            record.packSha1 = Json.str(m.get("packSha1"), "");
            record.packCache = Json.str(m.get("packCache"), "");
            record.createdAt = Json.lng(m.get("createdAt"), 0);
            record.tool = Json.str(m.get("tool"), "");
            List<Object> list = Json.list(m.get("files"));
            if (list != null) {
                for (Object o : list) {
                    Map<String, Object> f = Json.obj(o);
                    if (f == null) {
                        continue;
                    }
                    String path = Json.str(f.get("path"), "");
                    if (!path.isEmpty()) {
                        Entry entry = new Entry(path, Json.lng(f.get("size"), 0),
                                Json.str(f.get("sha1"), ""));
                        entry.url = Json.str(f.get("url"), "");
                        record.files.add(entry);
                    }
                }
            }
            return record;
        } catch (Exception e) {
            return null;
        }
    }

    /** 写盘（失败只忽略，不影响安装）。 */
    public boolean save(File gameDir) {
        if (gameDir == null || versionId == null || versionId.isEmpty()) {
            return false;
        }
        File dir = new File(new File(gameDir, "versions"), versionId);
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
            return false;
        }
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("format", FORMAT);
        m.put("versionId", versionId);
        m.put("kind", kind);
        m.put("mc", mc);
        m.put("loaderType", loaderType);
        m.put("loaderVersion", loaderVersion);
        m.put("loaderId", loaderId);
        m.put("packId", packId);
        m.put("packName", packName);
        m.put("packVersion", packVersion);
        m.put("packFormat", packFormat);
        m.put("packSha1", packSha1);
        m.put("packCache", packCache);
        m.put("createdAt", createdAt <= 0 ? System.currentTimeMillis() : createdAt);
        m.put("tool", "ForgottenMelodyLauncher/" + MinecraftLauncher.LAUNCHER_UI_VERSION);
        List<Object> list = new ArrayList<Object>(files.size());
        for (Entry e : files) {
            Map<String, Object> f = new LinkedHashMap<String, Object>();
            f.put("path", e.path);
            f.put("size", e.size);
            f.put("sha1", e.sha1);
            if (e.url != null && !e.url.isEmpty()) {
                f.put("url", e.url);
            }
            list.add(f);
        }
        m.put("files", list);
        try {
            com.forgottenmelody.util.Text.write(fileOf(gameDir, versionId),
                    Json.stringify(m));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** 新建一条记录（自动填当前时间）。 */
    public static InstallRecord create(String versionId, String kind, String mc) {
        InstallRecord record = new InstallRecord();
        record.versionId = versionId;
        record.kind = kind;
        record.mc = mc == null ? "" : mc;
        record.createdAt = System.currentTimeMillis();
        return record;
    }

    /** 追加一个文件条目（自动算 SHA-1，文件不存在则忽略）。 */
    /** 记录文件的下载地址（整合包索引里的文件缺失时可重新下载）。 */
    public void setFileUrl(String relativePath, String url) {
        if (relativePath == null || url == null || url.isEmpty()) {
            return;
        }
        for (Entry entry : files) {
            if (entry.path.equals(relativePath)) {
                entry.url = url;
                return;
            }
        }
    }

    public void addFile(File instanceDir, File file, String relativePath) {
        if (file == null || !file.isFile()) {
            return;
        }
        String rel = relativePath;
        if (rel == null || rel.isEmpty()) {
            rel = relative(instanceDir, file);
        }
        String sha1 = com.forgottenmelody.util.Digest.sha1(file);
        files.add(new Entry(rel, file.length(), sha1 == null ? "" : sha1));
    }

    private static String relative(File base, File file) {
        try {
            String root = base.getCanonicalPath();
            String path = file.getCanonicalPath();
            if (path.startsWith(root + File.separator)) {
                return path.substring(root.length() + 1).replace(File.separatorChar, '/');
            }
        } catch (Exception ignored) {
            // 落到文件名
        }
        return file.getName();
    }

    /** 缺失/损坏的实例文件（size 或 sha1 不符）。 */
    public List<Entry> damaged(File instanceDir) {
        List<Entry> out = new ArrayList<Entry>();
        for (Entry e : files) {
            File file = new File(instanceDir, e.path.replace('/', File.separatorChar));
            if (!file.isFile() || file.length() == 0) {
                out.add(e);
                continue;
            }
            if (e.size > 0 && file.length() != e.size) {
                out.add(e);
                continue;
            }
            if (e.sha1 != null && !e.sha1.isEmpty()) {
                String actual = com.forgottenmelody.util.Digest.sha1(file);
                if (actual != null && !actual.equalsIgnoreCase(e.sha1)) {
                    out.add(e);
                }
            }
        }
        return out;
    }

    /** 实例目录：整合包实例放在启动器数据目录（~/.forgotten-melody/instances/<id>）。 */
    public File instanceDir(String versionId) {
        String id = versionId == null || versionId.isEmpty() ? this.versionId : versionId;
        return new File(Paths.instances(), id);
    }

    /**
     * 实例目录（考虑用户在启动器里重命名过的实例文件夹 / 自定义实例路径）。
     *
     * <p>不查 {@code [instance]} 映射的话，重命名过实例再点「修复」会把文件补到
     * 旧路径，等于白修、还会多出一个空目录。
     */
    public File instanceDir(File gameDir, String versionId) {
        String id = versionId == null || versionId.isEmpty() ? this.versionId : versionId;
        String mapped = null;
        try {
            mapped = new com.forgottenmelody.config.ConfigStore().getInstanceDir(id);
        } catch (Throwable ignored) {
            // 读配置失败就退回默认路径
        }
        if (mapped != null && !mapped.trim().isEmpty()) {
            File dir = new File(mapped.trim());
            if (dir.isAbsolute()) {
                return dir;
            }
            if (gameDir != null) {
                return new File(gameDir, mapped.trim());
            }
        }
        return new File(Paths.instances(), id);
    }

    /** 记录的原始整合包在缓存里的副本（可能已被清理）。 */
    public File cachedPack() {
        if (packCache == null || packCache.isEmpty()) {
            return null;
        }
        File file = new File(packCache);
        return file.isFile() ? file : null;
    }

    public String summary() {
        StringBuilder sb = new StringBuilder();
        sb.append(kind.isEmpty() ? "版本" : kind);
        if (!mc.isEmpty()) {
            sb.append(" · Minecraft ").append(mc);
        }
        if (!loaderType.isEmpty()) {
            sb.append(" · ").append(loaderType);
            if (!loaderVersion.isEmpty()) {
                sb.append(' ').append(loaderVersion);
            }
        }
        if (!packName.isEmpty()) {
            sb.append(" · 整合包 ").append(packName);
            if (!packVersion.isEmpty()) {
                sb.append(' ').append(packVersion);
            }
        }
        if (!files.isEmpty()) {
            sb.append(" · ").append(files.size()).append(" 个文件");
        }
        return sb.toString();
    }

    /**
     * 把原始整合包复制到启动器缓存（供离线修补），返回缓存路径。
     *
     * @return 缓存文件路径；复制失败返回空串
     */
    public static String cachePack(File packFile, String packId) {
        if (packFile == null || !packFile.isFile()) {
            return "";
        }
        try {
            File dir = new File(com.forgottenmelody.mc.Paths.cache(), "packs");
            if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
                return "";
            }
            String sha1 = com.forgottenmelody.util.Digest.sha1(packFile);
            String name = (packId == null || packId.isEmpty() ? "pack" : packId)
                    .replaceAll("[^A-Za-z0-9._-]", "_")
                    + (sha1 == null || sha1.length() < 8 ? "" : "-" + sha1.substring(0, 8))
                    + "-" + (packFile.getName().replaceAll("[^A-Za-z0-9._-]", "_"));
            File target = new File(dir, name);
            if (!target.isFile() || target.length() != packFile.length()) {
                java.nio.file.Files.copy(packFile.toPath(), target.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            return target.getAbsolutePath();
        } catch (Exception e) {
            return "";
        }
    }
}
