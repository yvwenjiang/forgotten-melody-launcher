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
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 「Java 经验库」：记录每个实例实际需要 / 实际可用过的 Java。
 *
 * <p>只靠版本 JSON 声明和 Minecraft 版本号推断并不够：
 * <ul>
 *   <li>整合包的模组可能要求更高的 Java（`fabric.mod.json` 的 {@code depends.java}）；</li>
 *   <li>某些加载器/整合包组合会在启动时才抛 {@code UnsupportedClassVersionError}，
 *       这时按日志里报错的 class 版本号反推需要的 Java，下次启动自动升级；</li>
 *   <li>同一台机器可能装了 8/17/21 多个 Java，记住「上次用哪个 Java 成功跑起来了」
 *       可以让选择稳定，不会每次都在几个候选之间跳。</li>
 * </ul>
 *
 * <p>数据存于 {@code ~/.forgotten-melody/java-learn.json}，不写入 {@code .minecraft}。
 */
public final class JavaMemory {

    /** 版本 → 学到的最低 Java 主版本。 */
    private static final Map<String, Integer> REQUIRED = new LinkedHashMap<String, Integer>();
    /** 版本 → 上次成功启动用的 java 路径。 */
    private static final Map<String, String> GOOD = new LinkedHashMap<String, String>();
    private static boolean loaded;

    /** 日志里的 {@code class file version 61.0}。 */
    private static final Pattern CLASS_VERSION = Pattern.compile("class file version (\\d+)");

    private JavaMemory() {
    }

    private static File file() {
        return new File(Paths.root(), "java-learn.json");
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
            Map<String, Object> root = Json.obj(Json.parse(new String(buf, StandardCharsets.UTF_8)));
            if (root == null) {
                return;
            }
            Map<String, Object> req = Json.obj(root.get("required"));
            if (req != null) {
                for (Map.Entry<String, Object> e : req.entrySet()) {
                    long v = Json.lng(e.getValue(), 0);
                    if (v > 0) {
                        REQUIRED.put(e.getKey(), (int) v);
                    }
                }
            }
            Map<String, Object> good = Json.obj(root.get("good"));
            if (good != null) {
                for (Map.Entry<String, Object> e : good.entrySet()) {
                    String v = Json.str(e.getValue(), "");
                    if (!v.isEmpty()) {
                        GOOD.put(e.getKey(), v);
                    }
                }
            }
        } catch (Exception ignored) {
            // 文件损坏按空处理
        }
    }

    private static void save() {
        Map<String, Object> root = new LinkedHashMap<String, Object>();
        root.put("required", new LinkedHashMap<String, Object>(REQUIRED));
        root.put("good", new LinkedHashMap<String, Object>(GOOD));
        File f = file();
        File parent = f.getParentFile();
        if (parent != null && !parent.isDirectory()) {
            parent.mkdirs();
        }
        try {
            com.forgottenmelody.util.Text.write(f, Json.stringify(root));
        } catch (Exception ignored) {
            // 保存失败不影响启动
        }
    }

    /** 学到的最低 Java 主版本（没有记录时返回 0）。 */
    public static synchronized int learnedRequired(String versionId) {
        load();
        Integer v = REQUIRED.get(key(versionId));
        return v == null ? 0 : v;
    }

    /** 记住该实例需要某个 Java 主版本（只升不降）。 */
    public static synchronized void requireJava(String versionId, int major) {
        if (versionId == null || major <= 0) {
            return;
        }
        load();
        String k = key(versionId);
        Integer old = REQUIRED.get(k);
        if (old != null && old >= major) {
            return;
        }
        REQUIRED.put(k, major);
        save();
    }

    /** 上次成功启动该实例用的 Java 路径。 */
    public static synchronized String lastGood(String versionId) {
        load();
        String path = GOOD.get(key(versionId));
        return path == null ? "" : path;
    }

    /** 记录「这个 Java 能把该实例跑起来」。 */
    public static synchronized void recordGood(String versionId, String javaPath) {
        if (versionId == null || javaPath == null || javaPath.trim().isEmpty()) {
            return;
        }
        load();
        String k = key(versionId);
        String path = javaPath.trim();
        if (path.equals(GOOD.get(k))) {
            return;
        }
        GOOD.put(k, path);
        save();
    }

    /** 清除该实例的经验（实例设置里「重新自动选择」）。 */
    public static synchronized void forget(String versionId) {
        load();
        String k = key(versionId);
        REQUIRED.remove(k);
        GOOD.remove(k);
        save();
    }

    /**
     * 从崩溃日志里学习：{@code UnsupportedClassVersionError} 会带上 class 文件版本
     * （52=Java 8、61=Java 17、65=Java 21），换算出要求的主版本并记录。
     *
     * @return 学到的主版本；没有相关信息返回 0
     */
    public static int learnFromLog(String versionId, String log) {
        if (versionId == null || log == null || log.isEmpty()) {
            return 0;
        }
        if (!log.contains("UnsupportedClassVersionError")) {
            return 0;
        }
        Matcher m = CLASS_VERSION.matcher(log);
        int best = 0;
        while (m.find()) {
            try {
                int classVersion = Integer.parseInt(m.group(1));
                int java = classVersion - 44;   // 52 -> 8, 61 -> 17
                if (java >= 6 && java <= 40) {
                    best = Math.max(best, java);
                }
            } catch (NumberFormatException ignored) {
                // 忽略
            }
        }
        if (best > 0) {
            requireJava(versionId, best);
        }
        return best;
    }

    /** 版本 ID 归一化：去掉「重复安装」后缀（-2 / -3），让经验共享。 */
    private static String key(String versionId) {
        if (versionId == null) {
            return "";
        }
        String id = versionId.trim();
        Matcher m = Pattern.compile("^(.*)-\\d+$").matcher(id);
        if (m.matches()) {
            // 只有形如 1.20.1-Forge-2 这种「版本号结尾」的副本才归一化，
            // 避免把 1.20.1-2 误判（它本身就是版本号）。
            String head = m.group(1);
            if (head.matches(".*[A-Za-z_].*") || head.matches(".*\\d+\\.\\d+.*")) {
                return head;
            }
        }
        return id;
    }

    /** 供界面/日志展示：当前已知的经验。 */
    public static synchronized List<String> describe(String versionId) {
        load();
        List<String> out = new ArrayList<String>();
        Integer req = REQUIRED.get(key(versionId));
        if (req != null) {
            out.add("经验库：该实例需要 Java " + req + " 或更高");
        }
        String good = GOOD.get(key(versionId));
        if (good != null && !good.isEmpty()) {
            out.add("经验库：上次成功使用的 Java = " + good);
        }
        return out;
    }
}
