/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.mc;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.jar.Attributes;
import java.util.jar.Manifest;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 启动脚本生成：把一次真实启动的命令行（Java + JVM 参数 + 主类 + 游戏参数）
 * 固化成 {@code .bat} / {@code .sh}，脱离启动器也能直接进游戏。
 *
 * <p>「更智能」的地方：
 * <ul>
 *   <li>命令完全来自 {@link MinecraftLauncher#prepare}——与启动器实际用的参数一致
 *       （继承链合并、natives、authlib-injector、新版/旧版参数都算过）；</li>
 *   <li>脚本里写**多个 Java 候选**（当前选中的 → JAVA_HOME → PATH），
 *       换机器/换 Java 后脚本仍可用；</li>
 *   <li>类路径过长（Windows 命令行 8191 字符限制）时自动生成 **pathing jar**
 *       （只含 {@code Class-Path} 清单的 1 KB jar），把上千个库压成一个 `-cp` 参数；</li>
 *   <li>Windows 脚本用 UTF-8 + {@code chcp 65001}、CRLF 换行，并转义 {@code %}；
 *       Unix 脚本按 POSIX 单引号转义，自动加可执行位；</li>
 *   <li>头部注释写明版本、加载器、Java、内存、令牌过期提醒。</li>
 * </ul>
 */
public final class LaunchScript {

    /** 脚本类型。 */
    public enum Kind {
        WINDOWS("@echo off", ".bat"),
        UNIX("#!/usr/bin/env bash", ".sh");

        public final String shebang;
        public final String suffix;

        Kind(String shebang, String suffix) {
            this.shebang = shebang;
            this.suffix = suffix;
        }

        @Override
        public String toString() {
            return this == WINDOWS ? "Windows（.bat）" : "Linux / macOS（.sh）";
        }
    }

    /** 生成结果。 */
    public static final class Result {
        public final Kind kind;
        public final String text;
        public final File pathingJar;

        Result(Kind kind, String text, File pathingJar) {
            this.kind = kind;
            this.text = text;
            this.pathingJar = pathingJar;
        }
    }

    /** Windows 命令行上限约 8191；留出余量。 */
    private static final int WIN_CMD_LIMIT = 7000;

    private LaunchScript() {
    }

    /** 由已准备好的启动参数生成脚本内容（不写文件）。 */
    public static Result compose(MinecraftLauncher.Prepared prepared, MinecraftLauncher.Config cfg,
                                 Kind kind) throws IOException {
        if (prepared == null || prepared.command == null || prepared.command.isEmpty()) {
            throw new IOException("启动命令为空，无法生成脚本");
        }
        List<String> cmd = new ArrayList<String>(prepared.command);
        File pathing = null;
        int cpIndex = indexOfClasspath(cmd);
        if (cpIndex > 0) {
            String classpath = cmd.get(cpIndex + 1);
            boolean tooLong = kind == Kind.WINDOWS && classpath.length() > WIN_CMD_LIMIT;
            if (tooLong) {
                pathing = writePathingJar(classpath, cfg.versionId);
                cmd.set(cpIndex + 1, pathing.getAbsolutePath());
            }
        }
        String text = kind == Kind.WINDOWS
                ? windows(cmd, cfg, pathing)
                : unix(cmd, cfg, pathing);
        return new Result(kind, text, pathing);
    }

    /** 写文件，返回实际写入的文件。 */
    public static File save(String text, Kind kind, File target) throws IOException {
        File parent = target.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs() && !parent.isDirectory()) {
            throw new IOException("无法创建目录：" + parent);
        }
        OutputStream out = new FileOutputStream(target);
        try {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        } finally {
            out.close();
        }
        if (kind == Kind.UNIX) {
            target.setExecutable(true, false);
        }
        return target;
    }

    /** 默认文件名：游戏目录下「启动-<版本>.bat / .sh」。 */
    public static File defaultTarget(File gameDir, String versionId, Kind kind) {
        String name = ("启动-" + (versionId == null ? "game" : versionId)).replaceAll("[\\\\/:*?\"<>|]", "_");
        return new File(gameDir, name + kind.suffix);
    }

    // ---------------------------------------------------------------- 平台脚本

    private static String windows(List<String> cmd, MinecraftLauncher.Config cfg, File pathing) {
        StringBuilder sb = new StringBuilder();
        sb.append("@echo off\r\n");
        sb.append("chcp 65001 >nul\r\n");
        sb.append("setlocal EnableExtensions\r\n");
        for (String line : header(cfg, pathing)) {
            sb.append("rem ").append(line.replace("\r", "").replace("\n", " ")).append("\r\n");
        }
        sb.append("cd /d \"%~dp0\"\r\n");
        sb.append("\r\nrem ---- 选择 Java：优先用生成脚本时选中的版本，其次 JAVA_HOME / PATH ----\r\n");
        sb.append("set \"JAVA=\"\r\n");
        sb.append("for %%J in (");
        List<String> candidates = javaCandidates(cmd.get(0));
        for (int i = 0; i < candidates.size(); i++) {
            if (i > 0) {
                sb.append(' ');
            }
            sb.append('"').append(escapeWin(candidates.get(i))).append('"');
        }
        sb.append(") do if not defined JAVA if exist \"%%~fJ\" set \"JAVA=%%~fJ\"\r\n");
        sb.append("if not defined JAVA for %%J in (java.exe) do set \"JAVA=%%~$PATH:J\"\r\n");
        sb.append("if not defined JAVA (\r\n");
        sb.append("  echo [错误] 找不到 Java，请安装 Java ")
                .append(requiredHint(cfg)).append("，或在启动器「启动设置」里指定。\r\n");
        sb.append("  pause\r\n");
        sb.append("  exit /b 1\r\n");
        sb.append(")\r\n");
        sb.append("echo 使用 Java: \"%JAVA%\"\r\n");
        sb.append("\r\n");
        // 命令行：用 %JAVA% 取代硬编码的 java 路径
        sb.append('"').append("%JAVA%").append('"');
        for (int i = 1; i < cmd.size(); i++) {
            sb.append(' ').append(quoteWin(cmd.get(i)));
        }
        sb.append("\r\n");
        sb.append("if errorlevel 1 (\r\n  echo.\r\n  echo [提示] 游戏异常退出（代码 %errorlevel%）。\r\n")
                .append("  pause\r\n)\r\n");
        sb.append("endlocal\r\n");
        return sb.toString();
    }

    private static String unix(List<String> cmd, MinecraftLauncher.Config cfg, File pathing) {
        StringBuilder sb = new StringBuilder();
        sb.append("#!/usr/bin/env bash\n");
        for (String line : header(cfg, pathing)) {
            sb.append("# ").append(line.replace("\n", " ")).append("\n");
        }
        sb.append("cd \"$(dirname \"$0\")\"\n");
        sb.append("\n# ---- 选择 Java：优先用生成脚本时选中的版本，其次 JAVA_HOME / PATH ----\n");
        sb.append("JAVA=\"\"\n");
        sb.append("for c in \\\n");
        for (String candidate : javaCandidates(cmd.get(0))) {
            sb.append("  ").append(quoteUnix(candidate)).append(" \\\n");
        }
        sb.append("  ; do\n");
        sb.append("  if [ -z \"$JAVA\" ] && [ -x \"$c\" ]; then JAVA=\"$c\"; fi\n");
        sb.append("done\n");
        sb.append("if [ -z \"$JAVA\" ] && [ -n \"${JAVA_HOME:-}\" ] && [ -x \"$JAVA_HOME/bin/java\" ]; then\n");
        sb.append("  JAVA=\"$JAVA_HOME/bin/java\"\n");
        sb.append("fi\n");
        sb.append("if [ -z \"$JAVA\" ]; then JAVA=\"$(command -v java || true)\"; fi\n");
        sb.append("if [ -z \"$JAVA\" ]; then\n");
        sb.append("  echo \"[错误] 找不到 Java，需要 Java ")
                .append(requiredHint(cfg)).append(" 或更高；也可以设置 JAVA_HOME。\" >&2\n");
        sb.append("  exit 1\n");
        sb.append("fi\n");
        sb.append("echo \"使用 Java: $JAVA\"\n");
        sb.append("\n");
        sb.append("exec \"$JAVA\"");
        for (int i = 1; i < cmd.size(); i++) {
            sb.append(' ').append(quoteUnix(cmd.get(i)));
        }
        sb.append("\n");
        return sb.toString();
    }

    /** 头部注释。 */
    private static List<String> header(MinecraftLauncher.Config cfg, File pathing) {
        List<String> lines = new ArrayList<String>();
        String time = new SimpleDateFormat("yyyy-MM-dd HH:mm").format(new Date());
        lines.add("忘却的旋律启动器 · 自动生成的启动脚本（v" + version() + "，" + time + "）");
        lines.add("版本：" + (cfg.versionId == null ? "" : cfg.versionId)
                + "　内存：" + cfg.memoryMB + " MB");
        if (cfg.instanceDir != null) {
            lines.add("实例目录：" + cfg.instanceDir.getAbsolutePath());
        }
        if (pathing != null) {
            lines.add("类路径很长，已改用 pathing jar：" + pathing.getAbsolutePath());
        }
        if (cfg.auth != null && "msa".equals(cfg.auth.userType)) {
            lines.add("注意：正版（微软）访问令牌通常 24 小时后失效；过期后请用启动器重新登录，"
                    + "或把下面的 --accessToken 换成新的令牌。");
        }
        if (cfg.authlibServer != null && !cfg.authlibServer.isEmpty()) {
            lines.add("外置登录：" + cfg.authlibServer + "（authlib-injector 已写入 -javaagent 参数）");
        }
        lines.add("生成器说明：命令与启动器完全一致，可直接双击运行；换机器时若 Java 路径不同，"
                + "脚本会自动尝试 JAVA_HOME 与 PATH。");
        return lines;
    }

    /** 该版本需要的最低 Java（写进脚本的报错提示里）。 */
    private static String requiredHint(MinecraftLauncher.Config cfg) {
        int required = 0;
        try {
            required = JavaPlan.forInstance(cfg.gameDir, cfg.versionId).required;
        } catch (Throwable ignored) {
            required = 0;
        }
        return String.valueOf(Math.max(8, required));
    }

    // ---------------------------------------------------------------- 路径 / 引号

    /** Java 候选（具体路径）：当前选中的、同目录的 java/javaw、启动器自己的 JVM。 */
    public static List<String> javaCandidates(String chosen) {
        List<String> out = new ArrayList<String>();
        if (chosen != null && !chosen.trim().isEmpty()) {
            File exe = new File(chosen.trim());
            out.add(exe.getAbsolutePath());
            File parent = exe.getParentFile();
            if (parent != null) {
                File other = new File(parent, exe.getName().toLowerCase(java.util.Locale.ROOT)
                        .endsWith(".exe") ? "javaw.exe" : "javaw");
                if (other.isFile()) {
                    out.add(other.getAbsolutePath());
                }
            }
        }
        String home = System.getProperty("java.home", "");
        if (!home.isEmpty()) {
            File exe = new File(new File(home, "bin"), osName());
            if (!out.contains(exe.getAbsolutePath())) {
                out.add(exe.getAbsolutePath());
            }
        }
        return out;
    }

    private static String osName() {
        return MinecraftLauncher.isWindows() ? "java.exe" : "java";
    }

    /** 找到 {@code -cp} / {@code -classpath} 参数位置。 */
    private static int indexOfClasspath(List<String> cmd) {
        for (int i = 0; i < cmd.size() - 1; i++) {
            String a = cmd.get(i);
            if ("-cp".equals(a) || "-classpath".equals(a) || "--class-path".equals(a)) {
                return i;
            }
        }
        return -1;
    }

    /**
     * 生成 pathing jar：MANIFEST 的 {@code Class-Path} 列出全部 jar（绝对 file: URL），
     * 这样命令行里只需要一个 {@code -cp pathing.jar}，绕开 Windows 8191 字符限制。
     */
    public static File writePathingJar(String classpath, String versionId) throws IOException {
        String sep = File.pathSeparator;
        String[] parts = classpath.split(java.util.regex.Pattern.quote(sep));
        StringBuilder list = new StringBuilder();
        for (String part : parts) {
            if (part == null || part.trim().isEmpty()) {
                continue;
            }
            if (list.length() > 0) {
                list.append(' ');
            }
            list.append(new File(part.trim()).toURI().toASCIIString());
        }
        Manifest manifest = new Manifest();
        Attributes attrs = manifest.getMainAttributes();
        attrs.put(Attributes.Name.MANIFEST_VERSION, "1.0");
        attrs.putValue("Class-Path", list.toString());
        attrs.putValue("Created-By", "ForgottenMelodyLauncher");
        File dir = new File(Paths.cache(), "launchscripts");
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
            throw new IOException("无法创建目录：" + dir);
        }
        String name = "classpath-" + (versionId == null ? "game" : versionId)
                .replaceAll("[\\\\/:*?\"<>|]", "_") + ".jar";
        File jar = new File(dir, name);
        ZipOutputStream out = new ZipOutputStream(new FileOutputStream(jar));
        try {
            out.putNextEntry(new ZipEntry("META-INF/MANIFEST.MF"));
            manifest.write(out);
            out.closeEntry();
        } finally {
            out.close();
        }
        return jar;
    }

    /** Windows 参数引号：含空格/特殊字符时用双引号，并转义 {@code %}。 */
    public static String quoteWin(String arg) {
        String escaped = arg.replace("%", "%%").replace("\"", "\\\"");
        boolean needQuote = escaped.isEmpty() || escaped.matches(".*[\\s;&|<>^\"].*");
        return needQuote ? "\"" + escaped + "\"" : escaped;
    }

    /** Unix 参数引号：POSIX 单引号，内部单引号用 {@code '\''}。 */
    public static String quoteUnix(String arg) {
        if (arg == null || arg.isEmpty()) {
            return "''";
        }
        if (arg.matches("[A-Za-z0-9_./:=@%+,-]+")) {
            return arg;
        }
        return "'" + arg.replace("'", "'\\''") + "'";
    }

    private static String escapeWin(String path) {
        return path.replace("%", "%%");
    }

    private static String version() {
        // 只认一个来源，避免启动脚本里的版本号和界面/包名打架
        return MinecraftLauncher.LAUNCHER_VERSION;
    }
}
