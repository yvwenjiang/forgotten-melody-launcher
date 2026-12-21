/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.plugin;

import com.forgottenmelody.core.Capabilities;
import com.forgottenmelody.util.Json;
import com.forgottenmelody.util.Text;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 插件清单 {@code plugin.json}（白皮书 5.2）。
 *
 * <p>只解析启动器真正用得到的字段：id / name / version / core_api_version /
 * capabilities / entry / ui。校验失败时 {@link #problem} 里会带人能看懂的原因，
 * UI 直接把这句话显示出来，不用让玩家去猜。
 */
public final class PluginManifest {

    /** 宿主的核心 API 版本（插件用它判断兼容性）。 */
    public static final String CORE_API = "1.0.0";

    public String id = "";
    public String name = "";
    public String version = "0.0.0";
    public String coreApiVersion = ">=1.0.0 <2.0.0";
    /** 插件语言：python（默认）或 java（进程内插件）。 */
    public String language = "python";
    /** Java 插件入口类；其他语言为空。 */
    public String mainClass = "";
    public String entry = "main.py";
    public String uiType = "none";
    public String windowTitle = "";
    public boolean uiSdk;
    public final Set<String> capabilities = new LinkedHashSet<String>();
    public String description = "";
    /** 解析失败原因；null 表示清单合法。 */
    public String problem;

    public static PluginManifest load(File file) {
        PluginManifest manifest = new PluginManifest();
        try {
            Map<String, Object> root = Json.obj(Json.parse(Text.read(file)));
            if (root == null) {
                manifest.problem = "plugin.json 不是 JSON 对象";
                return manifest;
            }
            manifest.id = Json.str(root.get("id"), "").trim();
            manifest.name = Json.str(root.get("name"), manifest.id);
            manifest.version = Json.str(root.get("version"), "0.0.0");
            manifest.coreApiVersion = Json.str(root.get("core_api_version"), ">=1.0.0 <2.0.0");
            manifest.language = Json.str(root.get("language"), "python").trim()
                    .toLowerCase(java.util.Locale.ROOT);
            manifest.mainClass = Json.str(root.get("main_class"), "").trim();
            manifest.entry = Json.str(root.get("entry"),
                    "java".equals(manifest.language) ? "plugin.jar" : "main.py");
            manifest.description = Json.str(root.get("description"), "");
            manifest.uiSdk = Json.list(root.get("sdk_modules")) != null
                    && Json.list(root.get("sdk_modules")).contains("plugin_ui");
            Map<String, Object> ui = Json.obj(root.get("ui"));
            if (ui != null) {
                manifest.uiType = Json.str(ui.get("type"), "none");
                manifest.windowTitle = Json.str(ui.get("window_title"), "");
            }
            for (Object item : Json.list(root.get("capabilities"))) {
                String capability = String.valueOf(item);
                if (Capabilities.known().contains(capability)) {
                    manifest.capabilities.add(capability);
                } else {
                    // 未知能力直接忽略，别让插件因为拼错一个字段就完全跑不起来
                    manifest.problem = null;
                }
            }
            manifest.validate(file.getParentFile());
        } catch (Exception e) {
            manifest.problem = "读取 plugin.json 失败：" + e.getMessage();
        }
        return manifest;
    }

    private void validate(File dir) {
        if (id.isEmpty()) {
            problem = "缺少 id";
            return;
        }
        if (!id.matches("[a-z0-9][a-z0-9._-]{1,63}")) {
            problem = "id 只能用小写字母、数字、点、下划线、连字符（2-64 位）：" + id;
            return;
        }
        if (!versionMatches(CORE_API)) {
            problem = "插件要求核心 " + coreApiVersion + "，当前是 " + CORE_API;
            return;
        }
        if (!"python".equals(language) && !"java".equals(language)) {
            problem = "不支持的语言：" + language;
            return;
        }
        if (entry.contains("..") || entry.startsWith("/") || entry.contains("\\")) {
            problem = "entry 不允许跳出插件目录：" + entry;
            return;
        }
        if ("java".equals(language)) {
            if (!entry.toLowerCase(java.util.Locale.ROOT).endsWith(".jar")) {
                problem = "Java 插件的 entry 必须是 .jar：" + entry;
                return;
            }
            if (mainClass.isEmpty()
                    || !mainClass.matches("[A-Za-z_$][A-Za-z0-9_$.]*")) {
                problem = "Java 插件缺少有效的 main_class";
                return;
            }
        }
        if (dir != null && !new File(dir, entry).isFile()) {
            problem = "入口文件不存在：" + entry;
        }
    }

    public boolean javaPlugin() {
        return "java".equals(language);
    }

    // ---------------------------------------------------------------- 版本区间

    /**
     * 判断核心版本是否满足 {@code core_api_version} 区间。
     *
     * <p>支持的写法（够用且好懂）：{@code >=1.0.0 <2.0.0}、{@code ^1.2.0}、
     * {@code ~1.2.0}、{@code 1.0.0}、{@code >=1.2}。
     */
    public boolean versionMatches(String coreVersion) {
        return matches(coreApiVersion, coreVersion);
    }

    public static boolean matches(String range, String version) {
        if (range == null || range.trim().isEmpty()) {
            return true;
        }
        int[] current = parse(version);
        String text = range.trim();
        if (text.startsWith("^")) {
            int[] base = parse(text.substring(1));
            return compare(current, base) >= 0 && current[0] == base[0];
        }
        if (text.startsWith("~")) {
            int[] base = parse(text.substring(1));
            return compare(current, base) >= 0 && current[0] == base[0] && current[1] == base[1];
        }
        boolean any = false;
        for (String part : text.split("[,\\s]+")) {
            String token = part.trim();
            if (token.isEmpty()) {
                continue;
            }
            if (token.startsWith(">=")) {
                any = true;
                if (compare(current, parse(token.substring(2))) < 0) {
                    return false;
                }
            } else if (token.startsWith("<=")) {
                any = true;
                if (compare(current, parse(token.substring(2))) > 0) {
                    return false;
                }
            } else if (token.startsWith(">")) {
                any = true;
                if (compare(current, parse(token.substring(1))) <= 0) {
                    return false;
                }
            } else if (token.startsWith("<")) {
                any = true;
                if (compare(current, parse(token.substring(1))) >= 0) {
                    return false;
                }
            } else {
                any = true;
                if (compare(current, parse(token)) != 0) {
                    return false;
                }
            }
        }
        return true;
    }

    static int[] parse(String version) {
        int[] out = new int[]{0, 0, 0};
        if (version == null) {
            return out;
        }
        String[] parts = version.trim().split("\\.");
        for (int i = 0; i < 3 && i < parts.length; i++) {
            try {
                out[i] = Integer.parseInt(parts[i].replaceAll("[^0-9].*$", ""));
            } catch (Exception ignored) {
                out[i] = 0;
            }
        }
        return out;
    }

    static int compare(int[] a, int[] b) {
        for (int i = 0; i < 3; i++) {
            if (a[i] != b[i]) {
                return a[i] < b[i] ? -1 : 1;
            }
        }
        return 0;
    }

    /** UI 上显示用：能力清单。 */
    public List<String> capabilityList() {
        List<String> out = new ArrayList<String>(capabilities);
        java.util.Collections.sort(out);
        return out;
    }

    public boolean valid() {
        return problem == null;
    }
}
