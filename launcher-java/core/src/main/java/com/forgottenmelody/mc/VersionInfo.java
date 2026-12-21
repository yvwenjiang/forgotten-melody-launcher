/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.mc;

import com.forgottenmelody.util.Json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 单个 Minecraft 版本 JSON（Mojang / Forge）的解析结果。
 *
 * <p>覆盖三种形态：
 * <ul>
 *   <li>1.6–1.12 的 {@code minecraftArguments} 字符串参数；</li>
 *   <li>1.13+ 的 {@code arguments}（game/jvm 条件参数）；</li>
 *   <li>Forge 的 {@code inheritsFrom}（合并父版本）。</li>
 * </ul>
 */
public final class VersionInfo {

    public String id;
    public String type;
    public String mainClass;
    public String minecraftArguments;        // 旧版字符串参数
    public List<Object> jvmArguments;        // 新版 arguments.jvm
    public List<Object> gameArguments;       // 新版 arguments.game
    public String assetIndexId;
    public String assetIndexUrl;
    public String assetIndexSha1;
    public String assetIndexSha256;
    public long assetIndexSize;
    public String clientUrl;
    public String clientSha1;
    public String clientSha256;
    public long clientSize;
    public String jarName;                   // 客户端 jar 文件名
    public String inheritsFrom;
    public int javaMajor;                    // version JSON 的 javaVersion.majorVersion（0=未声明）
    public final List<Library> libraries = new ArrayList<Library>();

    /** 依赖库：规则、构件下载与本地库（natives）信息。 */
    public static final class Library {
        public String name;
        public String customBaseUrl;         // Forge 私有仓库根
        public String artifactUrl;
        public String artifactPath;
        public String artifactSha1;
        public String artifactSha256;
        public long artifactSize;
        public final Map<String, String> natives = new LinkedHashMap<String, String>();   // os -> classifier key
        public final Map<String, Download> classifiers = new LinkedHashMap<String, Download>();
        public final List<Rule> rules = new ArrayList<Rule>();

        /** group:artifact[:classifier]，用于跨版本去重（忽略版本号）。 */
        String dedupeKey() {
            String[] parts = name == null ? new String[0] : name.split(":");
            if (parts.length < 2) {
                return name == null ? "" : name;
            }
            StringBuilder sb = new StringBuilder(parts[0]).append(':').append(parts[1]);
            if (parts.length >= 4) {
                sb.append(':').append(parts[3]);
            }
            if (!natives.isEmpty()) {
                sb.append("|native");
            }
            return sb.toString();
        }

        String artifactVersion() {
            String[] parts = name == null ? new String[0] : name.split(":");
            return parts.length >= 3 ? parts[2] : "";
        }
    }

    /** 构件下载描述（path/url/sha1/size）。 */
    public static final class Download {
        public String path;
        public String url;
        public String sha1;
        public String sha256;
        public long size;
    }

    /** 平台规则：allow/disallow + os 名 / 架构（可选）。 */
    public static final class Rule {
        public boolean allow;
        public String osName;
        public String arch;
    }

    public static VersionInfo parse(String json) {
        Object root = Json.parse(json);
        Map<String, Object> m = Json.obj(root);
        if (m == null) {
            throw new IllegalArgumentException("版本 JSON 格式错误");
        }
        return new VersionInfo(m);
    }

    private VersionInfo(Map<String, Object> m) {
        id = Json.str(m.get("id"), "");
        type = Json.str(m.get("type"), "release");
        mainClass = Json.str(m.get("mainClass"));
        minecraftArguments = Json.str(m.get("minecraftArguments"));
        inheritsFrom = Json.str(m.get("inheritsFrom"));

        Map<String, Object> javaVersion = Json.obj(m.get("javaVersion"));
        if (javaVersion != null) {
            javaMajor = (int) Json.lng(javaVersion.get("majorVersion"), 0);
        }

        Map<String, Object> arguments = Json.obj(m.get("arguments"));
        if (arguments != null) {
            jvmArguments = Json.list(arguments.get("jvm"));
            gameArguments = Json.list(arguments.get("game"));
        }

        Map<String, Object> assetIndex = Json.obj(m.get("assetIndex"));
        if (assetIndex != null) {
            assetIndexId = Json.str(assetIndex.get("id"), "legacy");
            assetIndexUrl = Json.str(assetIndex.get("url"));
            assetIndexSha1 = Json.str(assetIndex.get("sha1"));
            assetIndexSha256 = Json.str(assetIndex.get("sha256"));
            assetIndexSize = Json.lng(assetIndex.get("size"), 0);
        }

        Map<String, Object> downloads = Json.obj(m.get("downloads"));
        Map<String, Object> client = downloads == null ? null : Json.obj(downloads.get("client"));
        if (client != null) {
            clientUrl = Json.str(client.get("url"));
            clientSha1 = Json.str(client.get("sha1"));
            clientSha256 = Json.str(client.get("sha256"));
            clientSize = Json.lng(client.get("size"), 0);
        }
        // Forge 用 jar 字段命名客户端 jar；否则以版本 ID 命名。
        jarName = Json.str(m.get("jar"), id + ".jar");

        List<Object> libList = Json.list(m.get("libraries"));
        if (libList != null) {
            for (Object o : libList) {
                Library lib = parseLibrary(o);
                if (lib != null) {
                    libraries.add(lib);
                }
            }
            dedupeLibraries(libraries);
        }
    }

    /**
     * 同一 group:artifact 只保留版本最高的一个。
     *
     * <p>Fabric 加载器会检查类路径上是否有重复的 ASM 等库，一旦同时出现
     * {@code asm:9.6} 与 {@code asm:9.10.1} 就直接报
     * {@code duplicate ASM classes found on classpath}。
     */
    static void dedupeLibraries(List<Library> list) {
        java.util.Map<String, Integer> index = new java.util.LinkedHashMap<String, Integer>();
        for (int i = 0; i < list.size(); i++) {
            Library lib = list.get(i);
            String key = lib.dedupeKey();
            Integer at = index.get(key);
            if (at == null) {
                index.put(key, i);
                continue;
            }
            Library existing = list.get(at);
            if (compareVersion(lib.artifactVersion(), existing.artifactVersion()) > 0) {
                list.set(at, lib);
            }
            list.remove(i);
            i--;
        }
    }

    /** 数字段版本比较（1.2.3 / 9.10.1 / 20240101）。 */
    static int compareVersion(String a, String b) {
        String[] as = (a == null ? "" : a).split("[.\\-_+]");
        String[] bs = (b == null ? "" : b).split("[.\\-_+]");
        int n = Math.max(as.length, bs.length);
        for (int i = 0; i < n; i++) {
            int av = i < as.length ? number(as[i]) : 0;
            int bv = i < bs.length ? number(bs[i]) : 0;
            if (av != bv) {
                return av < bv ? -1 : 1;
            }
        }
        return 0;
    }

    private static int number(String s) {
        int end = 0;
        while (end < s.length() && Character.isDigit(s.charAt(end))) {
            end++;
        }
        try {
            return end == 0 ? 0 : Integer.parseInt(s.substring(0, end));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * 合并启动参数：子在前、父在后；jvm 参数里 {@code -cp}/{@code ${classpath}}/
     * {@code -Djava.library.path} 若子版本已给出则不再重复。
     */
    private static List<Object> mergeArguments(List<Object> child, List<Object> parent, boolean jvm) {
        List<Object> out = new ArrayList<Object>();
        if (child != null) {
            out.addAll(child);
        }
        if (parent == null) {
            return out.size() == 0 ? null : out;
        }
        boolean hasClasspath = containsArgument(child, "-cp") || containsArgument(child, "${classpath}");
        boolean hasLibraryPath = containsPrefix(child, "-Djava.library.path");
        for (Object o : parent) {
            if (jvm && o instanceof String) {
                String a = (String) o;
                if (("-cp".equals(a) || "${classpath}".equals(a)) && hasClasspath) {
                    continue;
                }
                if (a.startsWith("-Djava.library.path") && hasLibraryPath) {
                    continue;
                }
            }
            out.add(o);
        }
        return out;
    }

    private static boolean containsArgument(List<Object> args, String value) {
        if (args == null) {
            return false;
        }
        for (Object o : args) {
            if (value.equals(o)) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsPrefix(List<Object> args, String prefix) {
        if (args == null) {
            return false;
        }
        for (Object o : args) {
            if (o instanceof String && ((String) o).startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private static Library parseLibrary(Object o) {
        Map<String, Object> m = Json.obj(o);
        if (m == null) {
            return null;
        }
        Library lib = new Library();
        lib.name = Json.str(m.get("name"), "");
        lib.customBaseUrl = Json.str(m.get("url"));

        Map<String, Object> downloads = Json.obj(m.get("downloads"));
        if (downloads != null) {
            Map<String, Object> artifact = Json.obj(downloads.get("artifact"));
            if (artifact != null) {
                lib.artifactUrl = Json.str(artifact.get("url"));
                lib.artifactPath = Json.str(artifact.get("path"));
                lib.artifactSha1 = Json.str(artifact.get("sha1"));
                lib.artifactSha256 = Json.str(artifact.get("sha256"));
                lib.artifactSize = Json.lng(artifact.get("size"), 0);
            }
            Map<String, Object> classifiers = Json.obj(downloads.get("classifiers"));
            if (classifiers != null) {
                for (Map.Entry<String, Object> e : classifiers.entrySet()) {
                    Map<String, Object> d = Json.obj(e.getValue());
                    if (d != null) {
                        Download dl = new Download();
                        dl.path = Json.str(d.get("path"));
                        dl.url = Json.str(d.get("url"));
                        dl.sha1 = Json.str(d.get("sha1"));
                        dl.sha256 = Json.str(d.get("sha256"));
                        dl.size = Json.lng(d.get("size"), 0);
                        lib.classifiers.put(e.getKey(), dl);
                    }
                }
            }
        }

        Map<String, Object> natives = Json.obj(m.get("natives"));
        if (natives != null) {
            for (Map.Entry<String, Object> e : natives.entrySet()) {
                lib.natives.put(e.getKey(), Json.str(e.getValue()));
            }
        }

        List<Object> rules = Json.list(m.get("rules"));
        if (rules != null) {
            for (Object r : rules) {
                Map<String, Object> rule = Json.obj(r);
                if (rule == null) {
                    continue;
                }
                Rule parsed = new Rule();
                parsed.allow = "allow".equals(Json.str(rule.get("action"), "allow"));
                Map<String, Object> os = Json.obj(rule.get("os"));
                if (os != null) {
                    parsed.osName = Json.str(os.get("name"));
                    parsed.arch = Json.str(os.get("arch"));
                }
                lib.rules.add(parsed);
            }
        }
        return lib;
    }

    /**
     * 合并父版本（Forge inheritsFrom）：子库在前、父库在后（去重），
     * 子版本缺失的 mainClass/参数/资源索引/客户端构件从父版本继承。
     */
    public void merge(VersionInfo parent) {
        if (parent == null) {
            return;
        }
        if (mainClass == null) {
            mainClass = parent.mainClass;
        }
        if (minecraftArguments == null && jvmArguments == null && gameArguments == null) {
            minecraftArguments = parent.minecraftArguments;
            jvmArguments = parent.jvmArguments;
            gameArguments = parent.gameArguments;
        } else if (jvmArguments != null || gameArguments != null) {
            // 新式参数：官方继承规则是「子参数在前，父参数补齐」。
            // 只带 jvm 参数的版本（Fabric/Quilt/Forge 1.17+）必须补齐父版本的
            // -cp / -Djava.library.path，否则类路径为空无法启动。
            String parentLegacy = parent.minecraftArguments;
            List<Object> parentGame = parent.gameArguments;
            if (parentGame == null && parentLegacy != null) {
                parentGame = new ArrayList<Object>();
                for (String a : parentLegacy.trim().split("\\s+")) {
                    if (!a.isEmpty()) {
                        parentGame.add(a);
                    }
                }
                if (minecraftArguments != null) {
                    minecraftArguments = null;   // 子版本的旧式参数已并入 game
                    List<Object> own = new ArrayList<Object>();
                    for (String a : parentLegacy.trim().split("\\s+")) {
                        if (!a.isEmpty()) {
                            own.add(a);
                        }
                    }
                    gameArguments = mergeArguments(gameArguments, own, false);
                }
            }
            jvmArguments = mergeArguments(jvmArguments, parent.jvmArguments, true);
            gameArguments = mergeArguments(gameArguments, parentGame, false);
            if (minecraftArguments != null) {
                minecraftArguments = parentLegacy;
            }
        }
        if (assetIndexId == null) {
            assetIndexId = parent.assetIndexId;
            assetIndexUrl = parent.assetIndexUrl;
            assetIndexSha1 = parent.assetIndexSha1;
            assetIndexSha256 = parent.assetIndexSha256;
            assetIndexSize = parent.assetIndexSize;
        }
        if (clientUrl == null) {
            clientUrl = parent.clientUrl;
            clientSha1 = parent.clientSha1;
            clientSha256 = parent.clientSha256;
            clientSize = parent.clientSize;
            // 继承父版本的客户端时，jar 名字也要跟着父版本走：
            // Forge/整合包通常没有自己的 jar，实际用的是基础版本（如 1.20.1.jar）。
            // 以前这里写成「子版本 id + .jar」，导致完整性校验误报客户端 jar 缺失，
            // 并让某些路径去下载一个根本不存在的 <子版本>.jar。
            jarName = parent.jarName == null || parent.jarName.isEmpty()
                    ? id + ".jar" : parent.jarName;
        }
        // 库：子在前（launchwrapper 必须最先），父在后；同一 group:artifact
        // 只保留版本最高的一个（否则 Fabric 会因重复 ASM/Mixin 拒绝启动）。
        List<Library> merged = new ArrayList<Library>(libraries);
        for (Library pl : parent.libraries) {
            int found = -1;
            for (int i = 0; i < merged.size(); i++) {
                if (merged.get(i).dedupeKey().equals(pl.dedupeKey())) {
                    found = i;
                    break;
                }
            }
            if (found < 0) {
                merged.add(pl);
            } else if (compareVersion(pl.artifactVersion(),
                    merged.get(found).artifactVersion()) > 0) {
                merged.set(found, pl);
            }
        }
        dedupeLibraries(merged);
        libraries.clear();
        libraries.addAll(merged);
    }
}
