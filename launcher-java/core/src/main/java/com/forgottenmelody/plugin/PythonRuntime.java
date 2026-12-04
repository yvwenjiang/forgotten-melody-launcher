/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.plugin;

import com.forgottenmelody.download.FileDownloader;
import com.forgottenmelody.download.HttpUtil;
import com.forgottenmelody.mc.Paths;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Python 运行时的探测、下载与安装。
 *
 * <p>启动器<b>不捆绑</b> Python（体积预算 1 MB，解释器 15 MB 起步）。
 * 玩家机器上没有 Python 时，插件无法启动；这里提供一键安装：
 *
 * <ol>
 *   <li>先按 {@code python3 → python → py} 顺序探测，能用就不下载；</li>
 *   <li>Windows 走 <b>python-build-standalone</b>，下载单个 relocatable 包，
 *       解压到 {@code ~/.forgotten-melody/runtime/python/}，<b>不写注册表、不改 PATH</b>；</li>
 *   <li>Linux / macOS 只给命令提示，不自动装（发行版包管理器才管得对，
 *       而且我们不希望悄悄改动系统）。</li>
 * </ol>
 *
 * <p>整个过程中任何失败都只返回错误文案，绝不抛到调用方——
 * 没有 Python 时启动器本身必须照常可用。
 */
public final class PythonRuntime {

    private PythonRuntime() {
    }

    /** 安装根目录：{@code ~/.forgotten-melody/runtime/python}。 */
    public static File installRoot() {
        return new File(Paths.root(), "runtime/python");
    }

    /** Windows 便携版解出来的解释器路径；不存在返回 null。 */
    public static File bundledPython() {
        if (!isWindows()) {
            return null;
        }
        File[] candidates = {
                new File(installRoot(), "python.exe"),
                new File(installRoot(), "python/python.exe")
        };
        for (File candidate : candidates) {
            if (candidate.isFile()) {
                return candidate;
            }
        }
        // 解压后可能是 <name>/python.exe，扫一层
        File[] children = installRoot().listFiles();
        if (children != null) {
            for (File child : children) {
                File exe = new File(child, "python.exe");
                if (exe.isFile()) {
                    return exe;
                }
            }
        }
        return null;
    }

    /**
     * 找一个可用的 Python：先看启动器自己装的，再探测系统里的。
     *
     * @param configured 玩家在设置里指定的路径（可为空）
     * @return 可执行的解释器路径；找不到返回空串
     */
    public static String resolve(String configured) {
        if (configured != null && !configured.trim().isEmpty()) {
            String path = configured.trim();
            if (works(path)) {
                return path;
            }
        }
        File bundled = bundledPython();
        if (bundled != null && works(bundled.getAbsolutePath())) {
            return bundled.getAbsolutePath();
        }
        return PluginSystem.detectPython();
    }

    /** 这个解释器能不能用（跑一次 {@code --version}）。 */
    public static boolean works(String python) {
        if (python == null || python.trim().isEmpty()) {
            return false;
        }
        try {
            Process process = new ProcessBuilder(python.trim(), "--version")
                    .redirectErrorStream(true).start();
            byte[] buffer = new byte[256];
            int read = process.getInputStream().read(buffer);
            process.waitFor();
            String text = read > 0 ? new String(buffer, 0, read, "UTF-8") : "";
            return text.toLowerCase(Locale.ROOT).contains("python")
                    && process.exitValue() == 0;
        } catch (Exception ignored) {
            return false;
        }
    }

    /** 解释器版本字符串（如 {@code Python 3.12.4}）；失败返回空串。 */
    public static String version(String python) {
        if (python == null || python.trim().isEmpty()) {
            return "";
        }
        try {
            Process process = new ProcessBuilder(python.trim(), "--version")
                    .redirectErrorStream(true).start();
            byte[] buffer = new byte[256];
            int read = process.getInputStream().read(buffer);
            process.waitFor();
            return read > 0 ? new String(buffer, 0, read, "UTF-8").trim() : "";
        } catch (Exception ignored) {
            return "";
        }
    }

    /** 当前平台能不能一键安装（目前只有 Windows）。 */
    public static boolean canAutoInstall() {
        return isWindows();
    }

    /** 按平台给出「怎么装 Python」的一句话提示。 */
    public static String installHint() {
        if (isWindows()) {
            return "点「安装 Python」，启动器会下载便携版到 "
                    + installRoot().getAbsolutePath() + "（不写注册表、不改 PATH）";
        }
        if (isMac()) {
            return "brew install python3  （或用 python.org 的官方安装包）";
        }
        return "sudo apt install python3   /   sudo dnf install python3   /   sudo pacman -S python";
    }

    /** 可选的下载源（顺序即尝试顺序）。 */
    public static final class Mirror {
        public final String name;
        public final String url;

        Mirror(String name, String url) {
            this.name = name;
            this.url = url;
        }
    }

    /**
     * Windows 便携版候选下载地址。
     *
     * <p>用 python-build-standalone 的 {@code install_only} 包：解压即用、可重定位，
     * 不碰注册表。版本号集中在 {@link #PORTABLE_TAG}，升级只改一处。
     * 官方 GitHub 在国内常连不上，所以先试镜像再试官方。
     */
    public static List<Mirror> mirrors() {
        List<Mirror> out = new ArrayList<Mirror>();
        String file = PORTABLE_URL_FILE;
        // ghproxy 先试：国内直连 GitHub release 经常超时，且它支持断点/缓存
        out.add(new Mirror("ghproxy", GHPROXY + GITHUB_RELEASE + PORTABLE_TAG + "/" + file));
        out.add(new Mirror("GitHub", GITHUB_RELEASE + PORTABLE_TAG + "/" + file));
        return out;
    }

    /** 官方 .sha256 校验文件地址（只从 GitHub 取：校验值本身也要可信）。 */
    public static String checksumUrl() {
        return GITHUB_RELEASE + PORTABLE_TAG + "/" + PORTABLE_URL_FILE + ".sha256";
    }

    private static final String PORTABLE_TAG = "20241016";
    private static final String PORTABLE_FILE =
            "cpython-3.12.7+20241016-x86_64-pc-windows-msvc-install_only.tar.gz";
    /** 实际下载用：文件名里的 {@code +} 必须转义，某些 CDN 会当成空格。 */
    private static final String PORTABLE_URL_FILE =
            "cpython-3.12.7%2B20241016-x86_64-pc-windows-msvc-install_only.tar.gz";
    private static final String GITHUB_RELEASE =
            "https://github.com/astral-sh/python-build-standalone/releases/download/";
    private static final String GHPROXY = "https://ghproxy.net/";

    /** 安装结果。 */
    public static final class Result {
        /** 成功时为解释器路径。 */
        public String python = "";
        /** 人类可读的结果说明（成功或失败都填）。 */
        public String message = "";
        public boolean ok;
        /** 是否已通过官方 sha256 校验。false 表示校验值取不到，已降级安装。 */
        public boolean verified;
    }

    /**
     * 下载并安装 Windows 便携版 Python。
     *
     * <p>调用方必须在后台线程执行（会下载约 25 MB）。
     *
     * @param progress 进度回调（已下载字节, 总字节）；总字节未知时为 -1
     * @return 结果；失败时 {@code ok=false} 且 {@code message} 说明原因
     */
    public static Result install(HttpUtil.ProgressCallback progress) {
        Result result = new Result();
        if (!canAutoInstall()) {
            result.message = "当前系统请用包管理器安装：" + installHint();
            return result;
        }
        File root = installRoot();
        if (!root.isDirectory() && !root.mkdirs()) {
            result.message = "无法创建目录：" + root.getAbsolutePath();
            return result;
        }
        File archive = new File(root, PORTABLE_FILE);
        List<Mirror> mirrors = mirrors();
        String lastError = "";
        for (Mirror mirror : mirrors) {
            try {
                if (archive.isFile()) {
                    archive.delete();
                }
                FileDownloader.download(mirror.url, archive, 1, progress, null);
                if (archive.isFile() && archive.length() > 1024 * 1024) {
                    lastError = "";
                    break;
                }
                lastError = mirror.name + "：下载内容不完整";
            } catch (Exception e) {
                lastError = mirror.name + "：" + shortMessage(e);
            }
        }
        if (!lastError.isEmpty()) {
            deleteQuietly(archive);
            result.message = "下载失败（" + lastError + "）\n" + installHint();
            return result;
        }

        // 校验策略：
        //   拿得到官方 .sha256 → 必须一致，否则中止（防止镜像投毒）；
        //   拿不到（GitHub release 在部分网络下完全不可达）→ 继续安装，
        //   但在结果里明确写出「未校验」，让玩家自己决定要不要用。
        // 不能因为校验值取不到就一刀切失败：那样国内用户永远装不上。
        String expected = fetchChecksum();
        String actual = sha256(archive);
        if (!expected.isEmpty()) {
            if (!actual.isEmpty() && !actual.equalsIgnoreCase(expected)) {
                deleteQuietly(archive);
                result.message = "校验失败：下载到的文件与官方不一致（镜像可能被篡改或文件损坏）\n"
                        + "实际 " + actual + "\n应为 " + expected;
                return result;
            }
            result.verified = true;
        }

        // 解压：tar.gz 在 Java 8 里靠外部 tar（Windows 10 1803+ 自带 bsdtar）
        if (!extract(archive, root)) {
            result.message = "解压失败：系统没有可用的 tar 命令，请手动解开 "
                    + archive.getAbsolutePath() + " 到 " + root.getAbsolutePath();
            return result;
        }
        deleteQuietly(archive);

        File python = bundledPython();
        if (python == null || !works(python.getAbsolutePath())) {
            result.message = "解压完成但没找到可用的 python.exe，请检查 "
                    + root.getAbsolutePath();
            return result;
        }
        result.ok = true;
        result.python = python.getAbsolutePath();
        result.message = "已安装：" + version(result.python) + "（" + result.python + "）"
                + (result.verified ? "" : "\n注意：没取到官方校验值，本次未做完整性校验");
        return result;
    }

    /** 删除启动器自己装的 Python（只删我们创建的目录）。 */
    public static boolean uninstall() {
        File root = installRoot();
        if (!root.isDirectory()) {
            return false;
        }
        return deleteTree(root);
    }

    /** 取官方 sha256（只取第一段十六进制）；失败返回空串。 */
    static String fetchChecksum() {
        try {
            String text = HttpUtil.getStringWithUa(checksumUrl(), "Mozilla/5.0 (compatible; MelodyLauncher)");
            for (String token : text.trim().split("\\s+")) {
                if (token.matches("[0-9a-fA-F]{64}")) {
                    return token.toLowerCase(Locale.ROOT);
                }
            }
        } catch (Exception ignored) {
            // 网络问题 / 被墙
        }
        return "";
    }

    /** 文件 sha256（小写十六进制）；算不出来返回空串（退化为不校验）。 */
    static String sha256(File file) {
        java.io.InputStream in = null;
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            in = new java.io.FileInputStream(file);
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) > 0) {
                digest.update(buffer, 0, read);
            }
            StringBuilder sb = new StringBuilder();
            for (byte b : digest.digest()) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception ignored) {
            return "";
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (Exception ignored) {
                    // 忽略
                }
            }
        }
    }

    /** 用系统 tar 解压 tar.gz（JDK 8 没有 gzip+tar 组合 API）。 */
    private static boolean extract(File archive, File dest) {
        String[] commands = {
                "tar", "-xzf", archive.getAbsolutePath(), "-C", dest.getAbsolutePath()
        };
        try {
            Process process = new ProcessBuilder(commands).redirectErrorStream(true).start();
            byte[] sink = new byte[4096];
            while (process.getInputStream().read(sink) > 0) {
                // 丢弃输出，只为不阻塞
            }
            return process.waitFor() == 0;
        } catch (Exception ignored) {
            return false;
        }
    }

    private static boolean deleteTree(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteTree(child);
                }
            }
        }
        return file.delete();
    }

    private static void deleteQuietly(File file) {
        if (file != null && file.isFile()) {
            file.delete();
        }
    }

    private static String shortMessage(Exception e) {
        String text = e.getMessage();
        if (text == null || text.isEmpty()) {
            text = e.getClass().getSimpleName();
        }
        return text.length() > 120 ? text.substring(0, 120) + "…" : text;
    }

    /** 每次现读：测试会临时改 {@code os.name}，缓存住会算错。 */
    static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    private static boolean isMac() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("mac");
    }

    /** 探测结果摘要（UI 用）。 */
    public static Map<String, String> status(String configured) {
        Map<String, String> out = new LinkedHashMap<String, String>();
        String python = resolve(configured);
        out.put("found", python.isEmpty() ? "false" : "true");
        out.put("python", python);
        out.put("version", python.isEmpty() ? "" : version(python));
        File bundled = bundledPython();
        out.put("bundled", bundled == null ? "" : bundled.getAbsolutePath());
        out.put("canAutoInstall", canAutoInstall() ? "true" : "false");
        out.put("hint", installHint());
        out.put("installRoot", installRoot().getAbsolutePath());
        return out;
    }
}
