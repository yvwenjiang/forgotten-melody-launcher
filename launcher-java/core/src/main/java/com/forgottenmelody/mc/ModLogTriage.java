/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.mc;

import com.forgottenmelody.util.Text;

import java.io.File;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 实验功能：**用实例日志给「不知道是谁」的模组文件归类**。
 *
 * <p>很多整合包里会混进改了名、或者元数据损坏/缺失的 jar（`mods/1.jar`、
 * `mods/a (1).jar`、被重新打包过的客户端模组），启动器读不出它是谁。
 * 这时日志里往往有线索：
 *
 * <ul>
 *   <li>{@code logs/latest.log} / {@code debug.log} 里出现该文件名，
 *       同一行或邻近几行带有 {@code xxx.mixins.json}、{@code [xxx/]} 等 modid；</li>
 *   <li>{@code crash-reports/*.txt} 把某个 jar 点名（崩溃嫌疑）。</li>
 * </ul>
 *
 * <p>归类结果分四档：已识别（jar 自带元数据）、日志识别、未识别、崩溃嫌疑。
 * 「自动归类」只把**未识别 / 崩溃嫌疑**的 jar 挪进 {@code mods/_未识别}、
 * {@code mods/_崩溃嫌疑} 子目录（不删除，随时可以挪回来）。
 */
public final class ModLogTriage {

    /** 归类结果。 */
    public static final int KNOWN = 0;
    public static final int FROM_LOG = 1;
    public static final int UNKNOWN = 2;
    public static final int SUSPECT = 3;

    public static final String UNKNOWN_DIR = "_未识别";
    public static final String SUSPECT_DIR = "_崩溃嫌疑";

    /** 日志读取上限：5 MB（只看尾部，够用且快）。 */
    private static final long LOG_LIMIT = 5L * 1024 * 1024;
    private static final int CRASH_DEPTH = 3;

    /** 日志回调。 */
    public interface Listener {
        void log(String message);
    }

    /** 一个待归类的模组文件。 */
    public static final class Entry {
        public File jar;
        public String fileName = "";
        /** jar 元数据里的名字（可能为空）。 */
        public String name = "";
        /** 推断出的 modid（可能为空）。 */
        public String modId = "";
        /** 归类依据说明。 */
        public String note = "";
        public int category = UNKNOWN;

        public String categoryLabel() {
            switch (category) {
                case KNOWN:
                    return "已识别";
                case FROM_LOG:
                    return "日志识别";
                case SUSPECT:
                    return "崩溃嫌疑";
                default:
                    return "未识别";
            }
        }

        @Override
        public String toString() {
            StringBuilder sb = new StringBuilder(fileName);
            if (!modId.isEmpty()) {
                sb.append("  ·  ").append(modId);
            } else if (!name.isEmpty()) {
                sb.append("  ·  ").append(name);
            }
            sb.append("  ·  ").append(categoryLabel());
            if (!note.isEmpty()) {
                sb.append("  ·  ").append(note);
            }
            return sb.toString();
        }
    }

    private ModLogTriage() {
    }

    /**
     * 分析实例里的模组文件，尽量从日志里找出「这是谁」。
     *
     * @param instanceDir 实例目录（含 mods/、logs/）
     * @param gameDir     游戏根目录（实例=根目录时两者相同）
     */
    public static List<Entry> analyze(File instanceDir, File gameDir, Listener listener) {
        List<Entry> entries = new ArrayList<Entry>();
        File modsDir = new File(instanceDir, "mods");
        File[] jars = modsDir.listFiles();
        if (jars == null) {
            return entries;
        }
        String logs = readLogs(instanceDir, gameDir, false);
        String crashes = readLogs(instanceDir, gameDir, true);
        List<Entry> unknown = new ArrayList<Entry>();
        for (File jar : jars) {
            if (!jar.isFile() || !jar.getName().toLowerCase(Locale.ROOT).endsWith(".jar")) {
                continue;
            }
            Entry entry = new Entry();
            entry.jar = jar;
            entry.fileName = jar.getName();
            Dependencies.Declared declared = Dependencies.read(jar);
            if (declared != null && !declared.provides.isEmpty()) {
                entry.modId = first(declared.provides);
                entry.name = declared.mods.isEmpty() ? entry.modId : first(declared.mods.values());
                entry.category = KNOWN;
                entry.note = "jar 元数据";
            } else {
                entry.modId = guessFromFileName(jar.getName());
                entry.category = UNKNOWN;
                entry.note = "元数据缺失";
                unknown.add(entry);
            }
            entries.add(entry);
        }
        if (unknown.isEmpty() || (logs.isEmpty() && crashes.isEmpty())) {
            return entries;
        }
        for (Entry entry : unknown) {
            String hit = findModId(logs, entry.fileName);
            if (hit.isEmpty()) {
                hit = findModId(crashes, entry.fileName);
            }
            if (!hit.isEmpty()) {
                entry.modId = hit;
                entry.category = FROM_LOG;
                entry.note = "日志中出现 " + entry.fileName;
            }
            if (mentionsCrash(crashes, entry.fileName)
                    || (!entry.modId.isEmpty() && mentionsCrash(crashes, entry.modId))) {
                entry.category = SUSPECT;
                entry.note = "崩溃报告点名";
            }
        }
        if (listener != null) {
            int unknownCount = 0;
            for (Entry entry : entries) {
                if (entry.category == UNKNOWN || entry.category == SUSPECT) {
                    unknownCount++;
                }
            }
            listener.log("模组归类完成：共 " + entries.size() + " 个，待归类 " + unknownCount + " 个");
        }
        return entries;
    }

    /**
     * 把「未识别 / 崩溃嫌疑」的模组挪进分类子目录。
     *
     * @return 移动的文件数
     */
    public static int organize(List<Entry> entries, File modsDir, Listener listener) {
        int moved = 0;
        for (Entry entry : entries) {
            if (entry.category != UNKNOWN && entry.category != SUSPECT) {
                continue;
            }
            if (entry.jar == null || !entry.jar.isFile()) {
                continue;
            }
            String folder = entry.category == SUSPECT ? SUSPECT_DIR : UNKNOWN_DIR;
            File target = new File(new File(modsDir, folder), entry.fileName);
            if (target.exists()) {
                target = new File(new File(modsDir, folder),
                        System.currentTimeMillis() + "-" + entry.fileName);
            }
            if (FileOps.move(entry.jar, target)) {
                moved++;
                if (listener != null) {
                    listener.log("已归类：" + entry.fileName + " -> " + folder + "/");
                }
            }
        }
        if (listener != null) {
            listener.log(moved == 0 ? "没有需要归类的模组文件" : "归类完成：移动 " + moved + " 个文件"
                    + "（放回 mods/ 根目录即可恢复）");
        }
        return moved;
    }

    /** 汇总一行，用于界面提示。 */
    public static String summary(List<Entry> entries) {
        int known = 0;
        int fromLog = 0;
        int unknown = 0;
        int suspect = 0;
        for (Entry entry : entries) {
            switch (entry.category) {
                case KNOWN:
                    known++;
                    break;
                case FROM_LOG:
                    fromLog++;
                    break;
                case SUSPECT:
                    suspect++;
                    break;
                default:
                    unknown++;
                    break;
            }
        }
        return "共 " + entries.size() + " 个：已识别 " + known + "，日志识别 " + fromLog
                + "，未识别 " + unknown + "，崩溃嫌疑 " + suspect;
    }

    // ------------------------------------------------------------ 日志解析

    /** 日志里找 modid：优先 xxx.mixins.json，其次 [xxx/] 之类的标记。 */
    static String findModId(String logs, String fileName) {
        String lower = logs.toLowerCase(Locale.ROOT);
        String key = fileName.toLowerCase(Locale.ROOT);
        int from = 0;
        while (true) {
            int index = lower.indexOf(key, from);
            if (index < 0) {
                return "";
            }
            int start = Math.max(0, index - 400);
            int end = Math.min(logs.length(), index + key.length() + 400);
            String window = logs.substring(start, end);
            String id = mixinId(window);
            if (id.isEmpty()) {
                id = modIdLine(window);
            }
            if (id.isEmpty()) {
                id = bracketId(window);
            }
            if (!id.isEmpty()) {
                return id;
            }
            from = index + key.length();
        }
    }

    /** 从 {@code xxx.mixins.json} / {@code mixin.xxx.json} 里取 xxx。 */
    static String mixinId(String window) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("([a-z][a-z0-9_]{2,30})(?:\\.[a-z0-9_]+)?\\.mixins?\\.json")
                .matcher(window.toLowerCase(Locale.ROOT));
        if (m.find()) {
            return m.group(1);
        }
        return "";
    }

    /** 崩溃报告格式：{@code Mod File: /mods/x.jar} 紧跟着 {@code Mod ID: yyy}。 */
    static String modIdLine(String window) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("mod id:\\s*([a-z][a-z0-9_]{1,40})")
                .matcher(window.toLowerCase(Locale.ROOT));
        if (m.find()) {
            return m.group(1);
        }
        return "";
    }

    /** 从 {@code [modid/]} / {@code [modid] } 里取 modid。 */
    static String bracketId(String window) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("\\[([a-z][a-z0-9_]{2,30})/")
                .matcher(window.toLowerCase(Locale.ROOT));
        if (m.find()) {
            String id = m.group(1);
            if (!id.equals("main") && !id.equals("minecraft") && !id.equals("forge")
                    && !id.equals("neoforge") && !id.equals("fabric") && !id.equals("thread")
                    && !id.equals("worker") && !id.equals("render")) {
                return id;
            }
        }
        return "";
    }

    /** 日志里是否有崩溃/异常段落提到它。 */
    static boolean mentionsCrash(String logs, String token) {
        if (token.isEmpty()) {
            return false;
        }
        String lower = logs.toLowerCase(Locale.ROOT);
        String key = token.toLowerCase(Locale.ROOT);
        int from = 0;
        while (true) {
            int index = lower.indexOf(key, from);
            if (index < 0) {
                return false;
            }
            int start = Math.max(0, index - 600);
            int end = Math.min(logs.length(), index + key.length() + 600);
            String window = lower.substring(start, end);
            if (window.contains("caused by") || window.contains("crash report")
                    || window.contains("exception") || window.contains("mixin apply failed")
                    || window.contains("failed to load") || window.contains("suspect")) {
                return true;
            }
            from = index + key.length();
        }
    }

    /** 读取实例（及游戏根目录）的日志尾部；{@code crashes=true} 时读崩溃报告。 */
    static String readLogs(File instanceDir, File gameDir, boolean crashes) {
        StringBuilder sb = new StringBuilder();
        if (crashes) {
            File[] dirs = {new File(instanceDir, "crash-reports"),
                    gameDir == null ? null : new File(gameDir, "crash-reports")};
            for (File dir : dirs) {
                if (dir == null || !dir.isDirectory()) {
                    continue;
                }
                File[] reports = dir.listFiles();
                if (reports == null) {
                    continue;
                }
                int count = 0;
                for (File report : reports) {
                    if (!report.isFile() || count >= 12) {
                        continue;
                    }
                    appendTail(sb, report, 1024L * 1024);
                    count++;
                }
            }
            return sb.toString();
        }
        List<File> files = new ArrayList<File>();
        files.add(new File(new File(instanceDir, "logs"), "latest.log"));
        files.add(new File(new File(instanceDir, "logs"), "debug.log"));
        if (gameDir != null && !samePath(gameDir, instanceDir)) {
            files.add(new File(new File(gameDir, "logs"), "latest.log"));
            files.add(new File(new File(gameDir, "logs"), "debug.log"));
        }
        for (File file : files) {
            appendTail(sb, file, LOG_LIMIT);
        }
        return sb.toString();
    }

    private static void appendTail(StringBuilder sb, File file, long limit) {
        if (file == null || !file.isFile()) {
            return;
        }
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(file, "r");
            long length = raf.length();
            long start = Math.max(0, length - limit);
            raf.seek(start);
            byte[] buffer = new byte[(int) Math.min(limit, length - start)];
            int read = 0;
            while (read < buffer.length) {
                int n = raf.read(buffer, read, buffer.length - read);
                if (n < 0) {
                    break;
                }
                read += n;
            }
            sb.append(Text.decode(buffer));
            sb.append('\n');
        } catch (Exception ignored) {
            // 读不到日志就跳过
        } finally {
            if (raf != null) {
                try {
                    raf.close();
                } catch (Exception ignored) {
                    // 忽略
                }
            }
        }
    }

    /** 文件名兜底：去掉版本号与常见后缀，得到可读的 modid。 */
    public static String guessFromFileName(String fileName) {
        String name = fileName == null ? "" : fileName;
        if (name.toLowerCase(Locale.ROOT).endsWith(".jar")) {
            name = name.substring(0, name.length() - 4);
        }
        name = name.replaceAll("\\(\\d+\\)", "");
        name = name.replaceAll("(?i)[-_](?:1\\.\\d{1,2}(?:\\.\\d{1,2})?)(?:[-_].*)?$", "");
        name = name.replaceAll("(?i)[-_](?:forge|fabric|neoforge|quilt)(?:[-_].*)?$", "");
        name = name.replaceAll("[-_]v?\\d+(?:\\.\\d+)*(?:[-+].*)?$", "");
        name = name.replaceAll("[^A-Za-z0-9_\\-]+", "_");
        name = name.replaceAll("^_+|_+$", "");
        return name.toLowerCase(Locale.ROOT);
    }

    private static String first(java.util.Collection<String> values) {
        for (String value : values) {
            if (value != null && !value.trim().isEmpty()) {
                return value.trim();
            }
        }
        return "";
    }

    private static boolean samePath(File a, File b) {
        try {
            return a.getCanonicalPath().equals(b.getCanonicalPath());
        } catch (Exception e) {
            return a.getAbsolutePath().equals(b.getAbsolutePath());
        }
    }
}
