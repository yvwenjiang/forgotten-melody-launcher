/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.download;

import java.io.File;

/**
 * Rust 核心入口：版本解析 / 依赖规划 / 并发下载全部在 Rust 侧完成。
 *
 * <p>Java 只负责把配置序列化为 JSON、接收结果、解压原生库并拼接命令行。
 * 原生库缺失时 {@link #isAvailable()} 返回 {@code false}，调用方回退到
 * 纯 Java 下载链路，保证 JAR 在任意平台可独立运行。
 *
 * <p>JNI 方法必须保留原名（见 launcher-java/proguard.pro）。
 */
public final class NativeCore {

    /** Rust 侧进度回调；{@code onProgress} 返回 {@code true} 表示请求取消。 */
    public interface Callback {
        boolean onProgress(long done, long total, long filesDone, long filesTotal, String current);

        void onLog(String line);
    }

    private static final boolean AVAILABLE;

    static {
        boolean loaded = false;
        try {
            System.loadLibrary("mc_download");
            loaded = true;
        } catch (Throwable ignored) {
            loaded = loadBesideJar();
        }
        if (!loaded) {
            loaded = loadFromJar();
        }
        AVAILABLE = loaded;
    }

    /** 兜底：从 JAR 同目录、{@code native/} 子目录或工作目录加载原生库。 */
    private static boolean loadBesideJar() {
        try {
            String mapped = System.mapLibraryName("mc_download");
            File base = new File(".");
            try {
                File code = new File(NativeCore.class.getProtectionDomain().getCodeSource()
                        .getLocation().toURI());
                base = code.isDirectory() ? code : code.getParentFile();
            } catch (Throwable ignored) {
                // 使用工作目录
            }
            File[] candidates = {
                    new File(base, mapped),
                    new File(new File(base, "native"), mapped)
            };
            for (File candidate : candidates) {
                if (candidate.isFile()) {
                    System.load(candidate.getAbsolutePath());
                    return true;
                }
                // Linux/macOS 发行目录用压缩形式存放（体积约 1/2.4）。
                File packed = new File(candidate.getPath() + ".deflate");
                if (packed.isFile()) {
                    File unpacked = inflateToCache(packed, mapped);
                    if (unpacked != null) {
                        System.load(unpacked.getAbsolutePath());
                        return true;
                    }
                }
            }
            return false;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 把 {@code .deflate} 压缩的原生库解到缓存目录，返回可加载的文件。 */
    private static File inflateToCache(File packed, String mapped) {
        java.io.InputStream in = null;
        try {
            // 目录名带源文件大小：升级后不会继续用上一版解压出来的旧库
            File dir = new File(com.forgottenmelody.mc.Paths.cache(),
                    "native" + File.separator + mapped.replace('.', '_') + "-" + packed.length());
            if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
                return null;
            }
            File target = new File(dir, mapped);
            if (target.isFile() && target.length() > 0) {
                return target;
            }
            in = new java.util.zip.InflaterInputStream(new java.io.FileInputStream(packed));
            File tmp = new File(dir, mapped + ".tmp");
            java.io.OutputStream out = new java.io.FileOutputStream(tmp);
            try {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                }
            } finally {
                out.close();
            }
            if (!tmp.renameTo(target)) {
                tmp.delete();
                return target.isFile() ? target : null;
            }
            return target;
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (Exception ignored) {
                    // 忽略。
                }
            }
        }
    }

    /**
     * 单 EXE 版本：原生库被打进 JAR 的 {@code native/} 目录，
     * 首次运行时释放到启动器缓存目录再 {@code System.load}。
     */
    private static boolean loadFromJar() {
        String mapped = System.mapLibraryName("mc_download");
        java.io.InputStream in = null;
        try {
            // 打包脚本把原生库预先 deflate 成 native/<name>.deflate（体积更小），
            // 老格式 native/<name> 原样保留兼容。
            in = NativeCore.class.getResourceAsStream("/native/" + mapped + ".deflate");
            if (in != null) {
                in = new java.util.zip.InflaterInputStream(in);
            } else {
                in = NativeCore.class.getResourceAsStream("/native/" + mapped);
            }
            if (in == null) {
                return false;
            }
            // 先整段读进内存：既知道长度（用于版本化缓存目录），也避免半截文件。
            java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
            byte[] chunk = new byte[65536];
            int n;
            while ((n = in.read(chunk)) > 0) {
                buffer.write(chunk, 0, n);
            }
            byte[] bytes = buffer.toByteArray();
            if (bytes.length == 0) {
                return false;
            }
            // 目录带长度：升级启动器后不会继续加载上一版解压出来的旧 DLL
            File dir = new File(com.forgottenmelody.mc.Paths.cache(),
                    "native" + File.separator + mapped.replace('.', '_') + "-" + bytes.length);
            if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
                return false;
            }
            File target = new File(dir, mapped);
            if (!target.isFile() || target.length() != bytes.length) {
                File tmp = new File(dir, mapped + ".tmp");
                java.io.OutputStream out = new java.io.FileOutputStream(tmp);
                try {
                    out.write(bytes);
                } finally {
                    out.close();
                }
                if (!tmp.renameTo(target)) {
                    tmp.delete();
                    if (!target.isFile()) {
                        return false;
                    }
                }
            }
            System.load(target.getAbsolutePath());
            return true;
        } catch (Throwable ignored) {
            return false;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (Exception ignored) {
                    // 忽略。
                }
            }
        }
    }

    private NativeCore() {
    }

    public static boolean isAvailable() {
        return AVAILABLE;
    }

    /**
     * 执行安装（版本解析 + 依赖/资源下载）。
     *
     * @return Rust 返回的结果 JSON；失败时形如 {@code {"ok":false,"error":"..."}}。
     */
    public static String install(String configJson, Callback callback) {
        try {
            return nativeInstall(configJson, callback);
        } catch (LinkageError e) {
            // 加载到了旧版/不匹配的原生库（缺导出符号）：当作不可用，回退 Java 链路
            UNAVAILABLE_REASON = String.valueOf(e.getMessage());
            return null;
        }
    }

    /** 最近一次原生调用失败的原因（诊断用）。 */
    private static volatile String UNAVAILABLE_REASON = "";

    public static String unavailableReason() {
        return UNAVAILABLE_REASON;
    }

    /**
     * 扫描本地 {@code versions/} 目录（Rust 并行 + 进程内缓存）。
     *
     * @return {@code {"ok":true,"elapsedMs":N,"installed":[...],"incomplete":[...]}}；
     *         原生库不可用时返回 {@code null}
     */
    public static String scanVersions(String gameDir) {
        if (!AVAILABLE || gameDir == null || gameDir.isEmpty()) {
            return null;
        }
        try {
            return nativeScanVersions(gameDir);
        } catch (LinkageError e) {
            UNAVAILABLE_REASON = String.valueOf(e.getMessage());
            return null;
        }
    }

    /**
     * 批量下载（模组 / 加载器运行库 / 整合包）。
     *
     * <p>走与版本安装同一套 Rust 下载器：多连接分段、16–32 路并发、镜像回退、
     * 断点续传、严格 SHA-1 校验，比纯 Java 的 {@code HttpURLConnection} 快很多。
     *
     * @return {@code {"ok":true,"verified":N,"reused":N}}；原生库不可用时返回 null
     */
    public static String downloadBatch(String configJson, Callback callback) {
        if (!AVAILABLE || configJson == null || configJson.isEmpty()) {
            return null;
        }
        try {
            return nativeDownloadBatch(configJson, callback);
        } catch (LinkageError e) {
            UNAVAILABLE_REASON = String.valueOf(e.getMessage());
            return null;
        }
    }

    /** 拉取版本清单，返回 {@code {"ok":true,"versions":[...]}}。 */
    public static String manifest(String sourceJson, boolean includeSnapshots) {
        try {
            return nativeManifest(sourceJson, includeSnapshots);
        } catch (LinkageError e) {
            UNAVAILABLE_REASON = String.valueOf(e.getMessage());
            return null;
        }
    }

    /**
     * 内容搜索（Modrinth / CurseForge）。
     *
     * <p>这一层原本整个在 Java 侧（{@code mc/Modrinth.java} 与 {@code mc/CurseForge.java}
     * 里约两千行「拼 URL + 解析 JSON」）。它没有任何界面语义，因此迁到 Rust，
     * 与下载核心共用同一套 HTTP 客户端与 JSON 解析；Java 侧只保留一份等价实现
     * 作为**没有原生库时的回退路径**。
     *
     * @param requestJson {@code {"source","kind","query","loader","mc","sort","offset","limit"}}
     * @return 项目数组 JSON；原生库不可用或出任何差错时返回 {@code null}（调用方回退 Java）
     */
    public static String contentSearch(String requestJson) {
        if (!AVAILABLE || requestJson == null || requestJson.isEmpty()) {
            return null;
        }
        try {
            String result = nativeContentSearch(requestJson);
            return looksLikeRustList(result) ? result : null;
        } catch (LinkageError e) {
            UNAVAILABLE_REASON = String.valueOf(e.getMessage());
            return null;
        } catch (Throwable e) {
            return null;
        }
    }

    /**
     * 某个项目的文件列表（{@code contentSearch} 的配套）。
     *
     * @param requestJson {@code {"source","projectId","cfId","loader","mc"}}
     * @return 文件数组 JSON；原生库不可用时返回 {@code null}
     */
    public static String contentVersions(String requestJson) {
        if (!AVAILABLE || requestJson == null || requestJson.isEmpty()) {
            return null;
        }
        try {
            String result = nativeContentVersions(requestJson);
            return looksLikeRustList(result) ? result : null;
        } catch (LinkageError e) {
            UNAVAILABLE_REASON = String.valueOf(e.getMessage());
            return null;
        } catch (Throwable e) {
            return null;
        }
    }

    /**
     * 加载器版本目录（Fabric / Quilt / Forge / NeoForge）。
     *
     * @param requestJson {@code {"type","mode":"game|loader","mc","fabricMeta","neoforgeMaven","forgePromotions"}}
     * @return 字符串数组 JSON；原生库不可用时返回 {@code null}
     */
    public static String loaderVersions(String requestJson) {
        return callArray("loaderVersions", requestJson, false);
    }

    /** Modrinth 的游戏版本列表（无参数）。 */
    public static String gameVersions() {
        return callArray("gameVersions", null, true);
    }

    /** 按 SHA-1 反查版本。 */
    public static String versionByHash(String sha1) {
        return callArray("versionByHash", sha1, false);
    }

    /** 按 id / slug 取项目。 */
    public static String contentProject(String idOrSlug) {
        return callArray("contentProject", idOrSlug, false);
    }

    /** 按版本 ID 取单个版本。 */
    public static String contentVersion(String versionId) {
        return callArray("contentVersion", versionId, false);
    }

    /** 批量取项目，{@code idsJson} 是 JSON 数组字符串。 */
    public static String contentProjects(String idsJson) {
        return callArray("contentProjects", idsJson, false);
    }

    /**
     * 统一入口：把「取字符串 → 判断是否像 Rust 返回的东西 → 出错静默」这套
     * 逻辑收在一处，省得每个方法抄一遍 try/catch。
     */
    private static String callArray(String which, String argument, boolean noArgument) {
        if (!AVAILABLE) {
            return null;
        }
        if (!noArgument && (argument == null || argument.isEmpty())) {
            return null;
        }
        try {
            String result;
            switch (which) {
                case "loaderVersions":
                    result = nativeLoaderVersions(argument);
                    break;
                case "gameVersions":
                    result = nativeGameVersions();
                    break;
                case "versionByHash":
                    result = nativeVersionByHash(argument);
                    break;
                case "contentProject":
                    result = nativeContentProject(argument);
                    break;
                case "contentVersion":
                    result = nativeContentVersion(argument);
                    break;
                case "contentProjects":
                    result = nativeContentProjects(argument);
                    break;
                default:
                    return null;
            }
            return looksLikeRustList(result) ? result : null;
        } catch (LinkageError e) {
            UNAVAILABLE_REASON = String.valueOf(e.getMessage());
            return null;
        } catch (Throwable e) {
            return null;
        }
    }

    /**
     * 只有「JSON 数组」或「不是错误对象的 JSON」才算 Rust 真返回了东西。
     *
     * <p>旧版原生库没有这两个导出符号时，JNI 会抛 {@link UnsatisfiedLinkError}
     * （属于 LinkageError，上面已经接住）；这里再挡一层空串/垃圾返回值，
     * 保证调用方永远能安全回退到 Java 实现。
     */
    private static boolean looksLikeRustList(String result) {
        if (result == null) {
            return false;
        }
        String trimmed = result.trim();
        if (trimmed.startsWith("[")) {
            return true;
        }
        // 单个对象（项目/版本详情、版本目录）也合法；错误对象以 {"ok":false 开头
        return trimmed.startsWith("{") && !trimmed.startsWith("{\"ok\":false");
    }

    private static native String nativeContentSearch(String requestJson);

    private static native String nativeContentVersions(String requestJson);

    private static native String nativeLoaderVersions(String requestJson);

    private static native String nativeGameVersions();

    private static native String nativeVersionByHash(String sha1);

    private static native String nativeContentProject(String idOrSlug);

    private static native String nativeContentVersion(String versionId);

    private static native String nativeContentProjects(String idsJson);

    private static native String nativeInstall(String configJson, Callback callback);

    private static native String nativeManifest(String sourceJson, boolean includeSnapshots);

    private static native String nativeScanVersions(String gameDir);

    private static native String nativeDownloadBatch(String configJson, Callback callback);
}
