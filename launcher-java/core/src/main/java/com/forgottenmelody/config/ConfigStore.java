/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.config;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 配置读写：还原原版 {@code \mclauncher.cfg} 的 Windows INI 格式
 * （原版通过 GetPrivateProfileStringA/WritePrivateProfileStringA 读写）。
 *
 * <p>重制版保存在 {@code ~/.forgotten-melody/mclauncher.cfg}，段落与键名保持
 * INI 语义，可直接被文本编辑器查看/修改。不存储密码。
 */
public final class ConfigStore {

    private static final String FILE_NAME = "mclauncher.cfg";

    private static final String SEC_LOGIN = "login";
    private static final String SEC_LAUNCHER = "launcher";
    private static final String SEC_VERSION_JAVA = "version_java";
    private static final String SEC_INSTANCE = "instance";

    private final File file;
    private final Map<String, Map<String, String>> sections = new LinkedHashMap<String, Map<String, String>>();

    public ConfigStore() {
        // 必须走 Paths.root()：-Dmelody.home / FM_HOME 换数据目录时，
        // 配置文件也要跟着走。早先直接拼 user.home，结果「实例/缓存换了地方，
        // 配置和账号还留在真实目录」——隔离测试等于没隔离。
        this.file = new File(com.forgottenmelody.mc.Paths.root(), FILE_NAME);
        load();
    }

    private void load() {
        if (!file.isFile()) {
            return;
        }
        // 老版本/其他启动器写出的配置可能是 GBK，Text.read 会先试 UTF-8 再退回本地编码。
        String text = com.forgottenmelody.util.Text.readOrNull(file);
        if (text == null) {
            return;
        }
        {
            String section = "";
            for (String line : text.split("\r?\n")) {
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith(";") || trimmed.startsWith("#")) {
                    continue;
                }
                if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
                    section = trimmed.substring(1, trimmed.length() - 1).trim();
                    if (!sections.containsKey(section)) {
                        sections.put(section, new LinkedHashMap<String, String>());
                    }
                    continue;
                }
                int eq = trimmed.indexOf('=');
                if (eq > 0 && !section.isEmpty()) {
                    String key = trimmed.substring(0, eq).trim();
                    String value = trimmed.substring(eq + 1).trim();
                    sections.get(section).put(key, value);
                }
            }
        }
    }

    public synchronized void save() {
        File dir = file.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) {
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Map<String, String>> section : sections.entrySet()) {
            sb.append('[').append(section.getKey()).append("]\n");
            for (Map.Entry<String, String> kv : section.getValue().entrySet()) {
                sb.append(kv.getKey()).append('=').append(kv.getValue()).append('\n');
            }
            sb.append('\n');
        }
        try {
            // 原子写：写一半断电也不会把配置文件写坏
            com.forgottenmelody.util.Text.write(file, sb.toString());
        } catch (IOException ignored) {
            // 写配置失败不影响主流程。
        }
    }

    private synchronized String get(String section, String key, String def) {
        Map<String, String> m = sections.get(section);
        if (m == null) {
            return def;
        }
        String v = m.get(key);
        return v == null ? def : v;
    }

    private synchronized void put(String section, String key, String value) {
        Map<String, String> m = sections.get(section);
        if (m == null) {
            m = new LinkedHashMap<String, String>();
            sections.put(section, m);
        }
        m.put(key, value == null ? "" : value);
    }

    // ---- 登录 ----

    public String getUsername() {
        return get(SEC_LOGIN, "username", "");
    }

    public void setUsername(String username) {
        put(SEC_LOGIN, "username", username == null ? "" : username.trim());
    }

    // ---- 启动器 ----

    public String getGameDir() {
        return get(SEC_LAUNCHER, "game_dir", "");
    }

    public void setGameDir(String dir) {
        put(SEC_LAUNCHER, "game_dir", dir == null ? "" : dir);
    }

    public String getJavaPath() {
        return get(SEC_LAUNCHER, "java_path", "");
    }

    public void setJavaPath(String path) {
        put(SEC_LAUNCHER, "java_path", path == null ? "" : path);
    }

    public int getMemoryMb() {
        String v = get(SEC_LAUNCHER, "memory_mb", "1024");
        try {
            return Math.max(256, Math.min(16384, Integer.parseInt(v)));
        } catch (NumberFormatException e) {
            return 1024;
        }
    }

    public void setMemoryMb(int mb) {
        put(SEC_LAUNCHER, "memory_mb", String.valueOf(Math.max(256, Math.min(16384, mb))));
    }

    public String getVersion() {
        return get(SEC_LAUNCHER, "version", "");
    }

    public void setVersion(String version) {
        put(SEC_LAUNCHER, "version", version == null ? "" : version);
    }

    public String getVersionType() {
        return get(SEC_LAUNCHER, "version_type", "游戏版本");
    }

    public void setVersionType(String type) {
        put(SEC_LAUNCHER, "version_type", type == null ? "游戏版本" : type);
    }

    public int getSegmentCount() {
        String v = get(SEC_LAUNCHER, "segments", "4");
        try {
            return Math.max(1, Math.min(32, Integer.parseInt(v)));
        } catch (NumberFormatException e) {
            return 4;
        }
    }

    public void setSegmentCount(int n) {
        put(SEC_LAUNCHER, "segments", String.valueOf(Math.max(1, Math.min(32, n))));
    }

    /** 下载源 ID（见 {@code DownloadSources}），默认 official。 */
    public String getDownloadSource() {
        return get(SEC_LAUNCHER, "download_source", "official");
    }

    public void setDownloadSource(String id) {
        put(SEC_LAUNCHER, "download_source", id == null ? "official" : id);
    }

    /** 自动把英文简介翻译成中文（默认开启）。 */
    /** 自定义镜像根地址（download_source=custom 时生效）。 */
    public String getCustomSource() {
        return get(SEC_LAUNCHER, "custom_source", "");
    }

    public void setCustomSource(String url) {
        put(SEC_LAUNCHER, "custom_source", url == null ? "" : url.trim());
    }

    /**
     * 复用目录：下载前先在这些目录（通常是已有的 .minecraft）里找同名文件，
     * 命中且校验通过就直接复制/硬链接，不再联网下载。多个目录用 ; 或换行分隔。
     */
    public java.util.List<java.io.File> getReuseDirs() {
        String raw = get(SEC_LAUNCHER, "reuse_dirs", "");
        java.util.List<java.io.File> out = new java.util.ArrayList<java.io.File>();
        if (raw == null || raw.trim().isEmpty()) {
            return out;
        }
        for (String part : raw.split("[;\\n]")) {
            String path = part.trim();
            if (!path.isEmpty()) {
                out.add(new java.io.File(path));
            }
        }
        return out;
    }

    public String getReuseDirsText() {
        return get(SEC_LAUNCHER, "reuse_dirs", "");
    }

    public void setReuseDirsText(String text) {
        put(SEC_LAUNCHER, "reuse_dirs", text == null ? "" : text.trim());
    }

    /** 实验：多进程下载（整合包几百个文件时把负载分给 2–4 个子进程）。 */
    public boolean getMultiProcess() {
        return "true".equalsIgnoreCase(get(SEC_LAUNCHER, "multi_process", "false"));
    }

    public void setMultiProcess(boolean value) {
        put(SEC_LAUNCHER, "multi_process", value ? "true" : "false");
    }

    /** 实验：下载源自动替换（失败/限速时在官方与 BMCLAPI 之间自动切换并重试）。 */
    public boolean getAutoReplaceSource() {
        return "true".equalsIgnoreCase(get(SEC_LAUNCHER, "auto_replace_source", "false"));
    }

    public void setAutoReplaceSource(boolean value) {
        put(SEC_LAUNCHER, "auto_replace_source", value ? "true" : "false");
    }

    /** 实验室：开启隔离时按模组声明的 MC 版本自动分流到各版本目录（默认关闭）。 */
    public boolean getModSort() {
        return "true".equalsIgnoreCase(get(SEC_LAUNCHER, "mod_sort", "false"));
    }

    public void setModSort(boolean value) {
        put(SEC_LAUNCHER, "mod_sort", value ? "true" : "false");
    }

    /** 实验室：日志辅助识别并自动归类未知模组（默认关闭）。 */
    public boolean getModTriage() {
        return "true".equalsIgnoreCase(get(SEC_LAUNCHER, "mod_triage", "false"));
    }

    public void setModTriage(boolean value) {
        put(SEC_LAUNCHER, "mod_triage", value ? "true" : "false");
    }

    /** 实验室：复用文件时用硬链接代替复制（默认关闭 = 一律复制）。 */
    public boolean getHardlinkReuse() {
        return "true".equalsIgnoreCase(get(SEC_LAUNCHER, "hardlink_reuse", "false"));
    }

    public void setHardlinkReuse(boolean value) {
        put(SEC_LAUNCHER, "hardlink_reuse", value ? "true" : "false");
    }

    /** 严格校验：已存在的文件也重新算 SHA-1（默认开启）。 */
    public boolean getStrictVerify() {
        return !"false".equalsIgnoreCase(get(SEC_LAUNCHER, "strict_verify", "true"));
    }

    public void setStrictVerify(boolean value) {
        put(SEC_LAUNCHER, "strict_verify", value ? "true" : "false");
    }

    /**
     * 启动时是否也做严格（SHA-1）校验。默认关闭：启动前对几百 MB 资源算一遍哈希
     * 会多花数秒；下载/安装/校验修复始终使用 {@link #getStrictVerify()}。
     */
    public boolean getVerifyOnLaunch() {
        return "true".equalsIgnoreCase(get(SEC_LAUNCHER, "verify_on_launch", "false"));
    }

    public void setVerifyOnLaunch(boolean value) {
        put(SEC_LAUNCHER, "verify_on_launch", value ? "true" : "false");
    }

    /** 解析当前生效的下载源（支持 official / bmclapi / auto / custom）。 */
    public com.forgottenmelody.mc.DownloadSource source() {
        return com.forgottenmelody.mc.DownloadSources.resolve(getDownloadSource(), getCustomSource());
    }

    public boolean getAutoTranslate() {
        return !"false".equalsIgnoreCase(get(SEC_LAUNCHER, "auto_translate", "true"));
    }

    public void setAutoTranslate(boolean value) {
        put(SEC_LAUNCHER, "auto_translate", value ? "true" : "false");
    }

    /** 启动前自动把游戏语言设为简体中文（默认开启）。 */
    public boolean getAutoChinese() {
        return !"false".equalsIgnoreCase(get(SEC_LAUNCHER, "auto_chinese", "true"));
    }

    public void setAutoChinese(boolean value) {
        put(SEC_LAUNCHER, "auto_chinese", value ? "true" : "false");
    }

    /** 界面模式：modern（默认）/ retro（2014 复刻界面）。 */
    public String getUiMode() {
        String value = get(SEC_LAUNCHER, "ui_mode", "modern");
        return "retro".equalsIgnoreCase(value == null ? "" : value.trim()) ? "retro" : "modern";
    }

    public void setUiMode(String mode) {
        put(SEC_LAUNCHER, "ui_mode", mode == null || mode.trim().isEmpty() ? "modern" : mode.trim());
    }

    /** 版本隔离模式：full（默认）/ version / off。 */
    public String getIsolation() {
        String value = get(SEC_LAUNCHER, "isolation", "full");
        return value == null || value.trim().isEmpty() ? "full" : value.trim();
    }

    public void setIsolation(String mode) {
        put(SEC_LAUNCHER, "isolation", mode == null || mode.trim().isEmpty() ? "full" : mode.trim());
    }

    /** 界面缩放：空/auto 表示自动探测，或 1 / 1.25 / 1.5 / 2。 */
    public String getUiScale() {
        return get(SEC_LAUNCHER, "ui_scale", "");
    }

    public void setUiScale(String scale) {
        put(SEC_LAUNCHER, "ui_scale", scale == null ? "" : scale.trim());
    }

    /** CurseForge API Key（仅安装 CurseForge 整合包时需要）。 */
    public String getCurseForgeKey() {
        return get(SEC_LAUNCHER, "curseforge_api_key", "");
    }

    /** CurseForge 加速地址（可选）：如 {@code https://cf-api.example/v1}，留空用官方。 */
    // ---------------------------------------------------------------- 核心服务 / 插件系统
    //
    // 两项都是「附加模块」开关（白皮书第 6 章），默认关闭，玩家在设置里手动打开。

    /** 本地无头服务（JSON-RPC over 127.0.0.1），供非 JVM 语言调用核心。 */
    public boolean getCoreServiceEnabled() {
        return "true".equals(get(SEC_LAUNCHER, "core_service_enabled", "false"));
    }

    public void setCoreServiceEnabled(boolean value) {
        put(SEC_LAUNCHER, "core_service_enabled", value ? "true" : "false");
    }

    /** 服务端口：0 = 自动分配。 */
    public int getCoreServicePort() {
        try {
            return Integer.parseInt(get(SEC_LAUNCHER, "core_service_port", "0").trim());
        } catch (Exception e) {
            return 0;
        }
    }

    public void setCoreServicePort(int port) {
        put(SEC_LAUNCHER, "core_service_port", String.valueOf(port));
    }

    public String getCoreServiceBind() {
        return get(SEC_LAUNCHER, "core_service_bind", "127.0.0.1");
    }

    public void setCoreServiceBind(String bind) {
        put(SEC_LAUNCHER, "core_service_bind", bind == null ? "127.0.0.1" : bind.trim());
    }

    /** 访问令牌：空 = 本机免认证（仍然只监听回环地址）。 */
    public String getCoreServiceToken() {
        return get(SEC_LAUNCHER, "core_service_token", "");
    }

    public void setCoreServiceToken(String token) {
        put(SEC_LAUNCHER, "core_service_token", token == null ? "" : token.trim());
    }

    /** Python 插件系统。 */
    public boolean getPluginSystemEnabled() {
        return "true".equals(get(SEC_LAUNCHER, "plugin_system_enabled", "false"));
    }

    public void setPluginSystemEnabled(boolean value) {
        put(SEC_LAUNCHER, "plugin_system_enabled", value ? "true" : "false");
    }

    /** 插件目录（相对启动器数据目录）。 */
    public String getPluginDir() {
        return get(SEC_LAUNCHER, "plugin_system_dir", "plugins");
    }

    public void setPluginDir(String dir) {
        put(SEC_LAUNCHER, "plugin_system_dir", dir == null || dir.trim().isEmpty() ? "plugins" : dir.trim());
    }

    /** Python 解释器；空 = 自动探测 python3 / python。 */
    public String getPythonPath() {
        return get(SEC_LAUNCHER, "plugin_system_python", "");
    }

    public void setPythonPath(String path) {
        put(SEC_LAUNCHER, "plugin_system_python", path == null ? "" : path.trim());
    }

    /** 插件商店自动扫描的插件库仓库（GitHub 仓库地址、owner/repo 或 ZIP 地址）。 */
    public String getPluginStoreRepo() {
        return get(SEC_LAUNCHER, "plugin_store_repo",
                "https://github.com/yvwenjiang/forgotten-melody-plugins");
    }

    public void setPluginStoreRepo(String repo) {
        put(SEC_LAUNCHER, "plugin_store_repo", repo == null ? "" : repo.trim());
    }

    /** 插件库分支，默认 main。 */
    public String getPluginStoreBranch() {
        return get(SEC_LAUNCHER, "plugin_store_branch", "main");
    }

    public void setPluginStoreBranch(String branch) {
        put(SEC_LAUNCHER, "plugin_store_branch",
                branch == null || branch.trim().isEmpty() ? "main" : branch.trim());
    }

    /** 插件库/下载镜像前缀，多个用逗号分隔；留空使用内置镜像列表，填 none 只用官方源。 */
    public String getPluginStoreMirrors() {
        return get(SEC_LAUNCHER, "plugin_store_mirrors", "");
    }

    public void setPluginStoreMirrors(String mirrors) {
        put(SEC_LAUNCHER, "plugin_store_mirrors", mirrors == null ? "" : mirrors.trim());
    }

    public String getCurseForgeBase() {
        return get(SEC_LAUNCHER, "curseforge_base", "");
    }

    public void setCurseForgeBase(String base) {
        put(SEC_LAUNCHER, "curseforge_base", base == null ? "" : base.trim());
    }

    public void setCurseForgeKey(String key) {
        put(SEC_LAUNCHER, "curseforge_api_key", key == null ? "" : key.trim());
    }

    // ---- 每个版本单独指定 Java ----

    /** 某个版本指定的 Java；空表示跟随启动设置。 */
    public String getJavaForVersion(String versionId) {
        return get(SEC_VERSION_JAVA, key(versionId), "");
    }

    /** 为单个版本保存 Java 路径；传入空字符串表示恢复“跟随启动设置”。 */
    public void setJavaForVersion(String versionId, String path) {
        put(SEC_VERSION_JAVA, key(versionId), path == null ? "" : path.trim());
    }

    // ---- 整合包实例目录 ----

    /** 某个版本使用的实例目录；空表示直接使用游戏目录。 */
    /** 每实例额外 JVM 参数（GTNH 之类需要 -XX:+UseG1GC、-Xmx4G 的整合包）。 */
    public String getInstanceJvmArgs(String versionId) {
        if (versionId == null || versionId.trim().isEmpty()) {
            return "";
        }
        return get("instance_jvm", versionId.trim(), "");
    }

    public void setInstanceJvmArgs(String versionId, String args) {
        if (versionId == null || versionId.trim().isEmpty()) {
            return;
        }
        put("instance_jvm", versionId.trim(), args == null ? "" : args.trim());
    }

    /** 每实例额外游戏参数（-Dfml.ignoreInvalidMinecraftCertificates=true 之类）。 */
    public String getInstanceGameArgs(String versionId) {
        if (versionId == null || versionId.trim().isEmpty()) {
            return "";
        }
        return get("instance_game", versionId.trim(), "");
    }

    public void setInstanceGameArgs(String versionId, String args) {
        if (versionId == null || versionId.trim().isEmpty()) {
            return;
        }
        put("instance_game", versionId.trim(), args == null ? "" : args.trim());
    }

    public String getInstanceDir(String versionId) {
        return get(SEC_INSTANCE, key(versionId), "");
    }

    public void setInstanceDir(String versionId, String dir) {
        put(SEC_INSTANCE, key(versionId), dir == null ? "" : dir.trim());
    }

    /** 删除某个版本的实例映射（删除版本时调用）。 */
    public void clearInstanceDir(String versionId) {
        Map<String, String> m = sections.get(SEC_INSTANCE);
        if (m != null) {
            m.remove(key(versionId));
        }
    }

    private static String key(String versionId) {
        String key = versionId == null ? "" : versionId.trim();
        return key.replace('\r', '_').replace('\n', '_').replace('=', '_');
    }
}
