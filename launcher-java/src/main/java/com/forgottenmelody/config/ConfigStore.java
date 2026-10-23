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

    private static final String DIR_NAME = ".forgotten-melody";
    private static final String FILE_NAME = "mclauncher.cfg";

    private static final String SEC_LOGIN = "login";
    private static final String SEC_LAUNCHER = "launcher";
    private static final String SEC_VERSION_JAVA = "version_java";
    private static final String SEC_INSTANCE = "instance";

    private final File file;
    private final Map<String, Map<String, String>> sections = new LinkedHashMap<String, Map<String, String>>();

    public ConfigStore() {
        File dir = new File(System.getProperty("user.home"), DIR_NAME);
        this.file = new File(dir, FILE_NAME);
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
        BufferedWriter writer = null;
        try {
            writer = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8));
            for (Map.Entry<String, Map<String, String>> section : sections.entrySet()) {
                writer.write("[" + section.getKey() + "]");
                writer.newLine();
                for (Map.Entry<String, String> kv : section.getValue().entrySet()) {
                    writer.write(kv.getKey() + "=" + kv.getValue());
                    writer.newLine();
                }
                writer.newLine();
            }
            writer.flush();
        } catch (IOException ignored) {
            // 写配置失败不影响主流程。
        } finally {
            if (writer != null) {
                try {
                    writer.close();
                } catch (IOException ignored) {
                    // 忽略关闭异常。
                }
            }
        }
    }

    private String get(String section, String key, String def) {
        Map<String, String> m = sections.get(section);
        if (m == null) {
            return def;
        }
        String v = m.get(key);
        return v == null ? def : v;
    }

    private void put(String section, String key, String value) {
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
