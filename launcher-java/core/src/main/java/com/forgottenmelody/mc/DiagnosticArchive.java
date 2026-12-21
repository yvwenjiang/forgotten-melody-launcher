/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.mc;

import com.forgottenmelody.util.BuildInfo;
import com.forgottenmelody.util.Json;
import com.forgottenmelody.util.LogSanitizer;
import com.forgottenmelody.util.Platform;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 一键诊断包：把排障需要的日志、退出信息和环境摘要压缩成一个 ZIP。
 *
 * <p>只收集白名单里的文件（启动器捕获的游戏日志、实例 logs、最近崩溃报告和
 * hs_err 日志），所有文本在写入前都经过 {@link LogSanitizer} 脱敏，并把用户主目录
 * 替换成 {@code ~}。账号文件、启动器配置和命令行令牌不会进入压缩包。
 */
public final class DiagnosticArchive {

    /** 单条日志最多保留末尾字节数。 */
    private static final int MAX_LOG_BYTES = 512 * 1024;
    private static final int MAX_CRASH_BYTES = 256 * 1024;
    private static final int MAX_CRASH_FILES = 2;
    private static final Pattern EXIT_CODE = Pattern.compile(
            "=====\\s*退出码\\s+(-?\\d+)\\s*=====");

    private DiagnosticArchive() {
    }

    /** 导出结果。 */
    public static final class Result {
        public File file;
        public long bytes;
        public int files;
        public String createdAt = "";
        public int exitCode = Integer.MIN_VALUE;

        public Map<String, Object> toMap() {
            Map<String, Object> out = new LinkedHashMap<String, Object>();
            out.put("file", file == null ? "" : file.getAbsolutePath());
            out.put("bytes", Long.valueOf(bytes));
            out.put("files", Integer.valueOf(files));
            out.put("createdAt", createdAt);
            if (exitCode != Integer.MIN_VALUE) {
                out.put("exitCode", Integer.valueOf(exitCode));
            }
            return out;
        }
    }

    /** 使用默认诊断目录 {@code ~/.forgotten-melody/diagnostics} 导出。 */
    public static Result export(File gameDir, File instanceDir, String versionId, int exitCode)
            throws IOException {
        return export(new File(Paths.root(), "diagnostics"), gameDir, instanceDir,
                versionId, exitCode);
    }

    /**
     * 导出诊断包。
     *
     * @param outputDir   目标目录，为 null 时使用默认诊断目录
     * @param gameDir     游戏根目录
     * @param instanceDir 当前实例目录（可为 null）
     * @param versionId   当前版本 ID
     * @param exitCode    本次退出码；未知时传 {@link Integer#MIN_VALUE}，会尝试从日志解析
     */
    public static Result export(File outputDir, File gameDir, File instanceDir,
                                String versionId, int exitCode) throws IOException {
        if (outputDir == null) {
            outputDir = new File(Paths.root(), "diagnostics");
        }
        if (!outputDir.isDirectory() && !outputDir.mkdirs() && !outputDir.isDirectory()) {
            throw new IOException("无法创建诊断目录：" + outputDir);
        }

        Map<String, String> entries = new LinkedHashMap<String, String>();
        String gameLog = readSanitized(MinecraftLauncher.gameLogFile(), MAX_LOG_BYTES);
        if (gameLog != null) {
            entries.put("logs/mclauncher-game.log", gameLog);
        }
        int resolvedExit = exitCode != Integer.MIN_VALUE ? exitCode : parseExitCode(gameLog);

        File active = instanceDir != null ? instanceDir : gameDir;
        if (active != null) {
            String latest = readSanitized(new File(new File(active, "logs"), "latest.log"),
                    MAX_LOG_BYTES);
            if (latest != null) {
                entries.put("logs/latest.log", latest);
            }
            String debug = readSanitized(new File(new File(active, "logs"), "debug.log"),
                    MAX_LOG_BYTES);
            if (debug != null) {
                entries.put("logs/debug.log", debug);
            }
            addCrashReports(active, entries);
            addHsErr(active, "logs/hs_err.log", entries);
        }
        if (gameDir != null && (active == null || !active.equals(gameDir))) {
            addCrashReports(gameDir, entries);
            addHsErr(gameDir, "logs/hs_err-game.log", entries);
        }

        String combinedLog = joinLogs(entries);
        List<LogAnalyzer.Finding> findings = LogAnalyzer.analyze(combinedLog);
        String rootCause = LogAnalyzer.rootCauseLine(combinedLog);
        List<String> ruleHits = LogAnalyzer.hitIds(findings);

        String diagnosis = buildDiagnosis(versionId, resolvedExit, findings, rootCause, ruleHits);
        entries.put("diagnosis.txt", diagnosis);

        String createdAt = Instant.now().toString();
        Map<String, Object> manifest = buildManifest(versionId, active, resolvedExit,
                findings, rootCause, ruleHits, entries, createdAt);
        entries.put("manifest.json", Json.stringify(manifest));

        String stamp = createdAt.replace("-", "").replace(":", "")
                .replace("T", "-").replace("Z", "");
        if (stamp.length() > 19) {
            stamp = stamp.substring(0, 19);
        }
        File target = uniqueFile(outputDir, "diagnostics-" + stamp + ".zip");
        File temp = new File(target.getAbsolutePath() + ".tmp");
        try {
            writeZip(temp, entries);
            replaceAtomically(temp, target);
        } catch (IOException e) {
            temp.delete();
            throw e;
        }

        Result result = new Result();
        result.file = target;
        result.bytes = target.length();
        result.files = entries.size();
        result.createdAt = createdAt;
        result.exitCode = resolvedExit;
        return result;
    }

    private static void addCrashReports(File dir, Map<String, String> entries) {
        File crashDir = new File(dir, "crash-reports");
        File[] files = crashDir.listFiles();
        if (files == null || files.length == 0) {
            return;
        }
        List<File> sorted = new ArrayList<File>(Arrays.asList(files));
        Collections.sort(sorted, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return Long.compare(b.lastModified(), a.lastModified());
            }
        });
        int count = 0;
        for (File file : sorted) {
            if (count >= MAX_CRASH_FILES) {
                break;
            }
            if (!file.isFile()) {
                continue;
            }
            String text = readSanitized(file, MAX_CRASH_BYTES);
            if (text == null) {
                continue;
            }
            count++;
            String safeName = file.getName().replaceAll("[^A-Za-z0-9._-]", "_");
            if (safeName.isEmpty() || safeName.startsWith(".")) {
                safeName = "crash-" + count + ".txt";
            }
            entries.put("logs/crash-reports/" + count + "-" + safeName, text);
        }
    }

    private static void addHsErr(File dir, String entryName, Map<String, String> entries) {
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        File newest = null;
        for (File file : files) {
            if (!file.isFile() || !file.getName().startsWith("hs_err_pid")) {
                continue;
            }
            if (newest == null || file.lastModified() > newest.lastModified()) {
                newest = file;
            }
        }
        if (newest == null) {
            return;
        }
        String text = readSanitized(newest, MAX_CRASH_BYTES);
        if (text != null) {
            entries.put(entryName, text);
        }
    }

    private static String readSanitized(File file, int maxBytes) {
        if (file == null || !file.isFile()) {
            return null;
        }
        String text;
        try {
            text = MinecraftLauncher.readTail(file, maxBytes);
        } catch (RuntimeException e) {
            return null;
        }
        if (text == null || text.isEmpty()) {
            return null;
        }
        String safe = LogSanitizer.sanitize(text);
        String home = System.getProperty("user.home", "");
        if (!home.isEmpty()) {
            safe = safe.replace(home, "~");
            String escaped = home.replace("\\", "\\\\");
            if (!escaped.equals(home)) {
                safe = safe.replace(escaped, "~");
            }
            String forward = home.replace("\\", "/");
            if (!forward.equals(home)) {
                safe = safe.replace(forward, "~");
            }
        }
        if (file.length() > maxBytes) {
            safe = "== 日志过大，仅保留末尾 " + maxBytes + " 字节 ==\n" + safe;
        }
        return safe;
    }

    private static String joinLogs(Map<String, String> entries) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : entries.entrySet()) {
            if (!e.getKey().startsWith("logs/")) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(e.getValue());
        }
        return sb.toString();
    }

    private static int parseExitCode(String gameLog) {
        if (gameLog == null || gameLog.isEmpty()) {
            return Integer.MIN_VALUE;
        }
        Matcher matcher = EXIT_CODE.matcher(gameLog);
        int code = Integer.MIN_VALUE;
        while (matcher.find()) {
            try {
                code = Integer.parseInt(matcher.group(1));
            } catch (NumberFormatException ignored) {
                // 忽略坏标记
            }
        }
        return code;
    }

    private static String buildDiagnosis(String versionId, int exitCode,
                                         List<LogAnalyzer.Finding> findings,
                                         String rootCause, List<String> ruleHits) {
        StringBuilder sb = new StringBuilder();
        sb.append("未尽之弦诊断报告\n");
        sb.append("版本：").append(versionId == null || versionId.isEmpty() ? "（未选择）" : versionId)
                .append('\n');
        if (exitCode != Integer.MIN_VALUE) {
            sb.append("退出码：").append(exitCode).append('\n');
        } else {
            sb.append("退出码：未知（日志中未找到退出码记录）\n");
        }
        if (!ruleHits.isEmpty()) {
            sb.append("命中规则：").append(ruleHits).append('\n');
        }
        sb.append('\n');
        sb.append(LogAnalyzer.report(findings, rootCause));
        sb.append('\n');
        return sb.toString();
    }

    private static Map<String, Object> buildManifest(String versionId, File active,
                                                     int exitCode,
                                                     List<LogAnalyzer.Finding> findings,
                                                     String rootCause, List<String> ruleHits,
                                                     Map<String, String> entries,
                                                     String createdAt) {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("schema", "forgotten-melody-diagnostics/1");
        out.put("createdAt", createdAt);

        Map<String, Object> launcher = new LinkedHashMap<String, Object>();
        launcher.put("version", MinecraftLauncher.LAUNCHER_VERSION);
        launcher.put("uiVersion", MinecraftLauncher.LAUNCHER_UI_VERSION);
        launcher.put("channel", MinecraftLauncher.LAUNCHER_CHANNEL);
        launcher.put("build", BuildInfo.describe());
        out.put("launcher", launcher);

        Map<String, Object> runtime = new LinkedHashMap<String, Object>();
        runtime.put("javaVersion", System.getProperty("java.version", ""));
        runtime.put("javaVendor", System.getProperty("java.vendor", ""));
        runtime.put("os", Platform.isWindows() ? "windows" : Platform.isMac() ? "macos" : "linux");
        runtime.put("osName", System.getProperty("os.name", ""));
        runtime.put("osArch", System.getProperty("os.arch", ""));
        runtime.put("osVersion", System.getProperty("os.version", ""));
        out.put("runtime", runtime);

        Map<String, Object> instance = new LinkedHashMap<String, Object>();
        instance.put("versionId", versionId == null ? "" : versionId);
        if (active != null) {
            instance.put("instanceDir", displayPath(active));
            File modsDir = new File(active, "mods");
            File[] mods = modsDir.listFiles();
            List<Object> names = new ArrayList<Object>();
            if (mods != null) {
                List<File> sorted = new ArrayList<File>(Arrays.asList(mods));
                Collections.sort(sorted, new Comparator<File>() {
                    @Override
                    public int compare(File a, File b) {
                        return a.getName().compareToIgnoreCase(b.getName());
                    }
                });
                for (File mod : sorted) {
                    if (mod.isFile() && names.size() < 200) {
                        names.add(mod.getName());
                    }
                }
            }
            instance.put("mods", names);
        }
        out.put("instance", instance);

        Map<String, Object> launch = new LinkedHashMap<String, Object>();
        if (exitCode != Integer.MIN_VALUE) {
            launch.put("exitCode", Integer.valueOf(exitCode));
        } else {
            launch.put("exitCode", null);
        }
        launch.put("rootCause", rootCause == null ? "" : rootCause);
        launch.put("ruleHits", new ArrayList<Object>(ruleHits));
        List<Object> itemList = new ArrayList<Object>();
        for (LogAnalyzer.Finding f : findings) {
            Map<String, Object> item = new LinkedHashMap<String, Object>();
            item.put("id", f.id);
            item.put("title", f.title);
            item.put("detail", f.detail);
            item.put("suggestion", f.suggestion);
            itemList.add(item);
        }
        launch.put("findings", itemList);
        out.put("launch", launch);

        List<Object> fileList = new ArrayList<Object>();
        for (Map.Entry<String, String> e : entries.entrySet()) {
            Map<String, Object> file = new LinkedHashMap<String, Object>();
            file.put("name", e.getKey());
            file.put("bytes", Integer.valueOf(e.getValue().getBytes(StandardCharsets.UTF_8).length));
            fileList.add(file);
        }
        out.put("files", fileList);
        return out;
    }

    private static String displayPath(File file) {
        String path = file.getAbsolutePath();
        String home = System.getProperty("user.home", "");
        if (!home.isEmpty() && path.startsWith(home)) {
            return "~" + path.substring(home.length());
        }
        return path;
    }

    private static File uniqueFile(File dir, String name) {
        File file = new File(dir, name);
        int index = 2;
        while (file.exists()) {
            String base = name.endsWith(".zip") ? name.substring(0, name.length() - 4) : name;
            file = new File(dir, base + "-" + index + ".zip");
            index++;
        }
        return file;
    }

    private static void writeZip(File target, Map<String, String> entries) throws IOException {
        ZipOutputStream out = new ZipOutputStream(new FileOutputStream(target),
                StandardCharsets.UTF_8);
        try {
            for (Map.Entry<String, String> entry : entries.entrySet()) {
                ZipEntry zipEntry = new ZipEntry(entry.getKey());
                zipEntry.setTime(0L);
                out.putNextEntry(zipEntry);
                out.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
        } finally {
            out.close();
        }
    }

    private static void replaceAtomically(File temp, File target) throws IOException {
        try {
            Files.move(temp.toPath(), target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException atomicFailure) {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
