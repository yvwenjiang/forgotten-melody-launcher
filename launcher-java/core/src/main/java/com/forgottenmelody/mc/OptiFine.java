/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.mc;

import com.forgottenmelody.download.FileDownloader;
import com.forgottenmelody.download.HttpUtil;
import com.forgottenmelody.util.Json;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * OptiFine（高清修复）安装。
 *
 * <p>OptiFine 官方安装器是一个 Swing 程序，但 jar 内 {@code optifine.Installer.doInstall(File)}
 * 是纯文件操作（不弹窗）。启动器通过 {@code OptiFineHeadless} 反射调用它，并显式传入游戏目录，
 * 因此可以安装到任意自定义目录，而不是 OptiFine 默认的 {@code ~/.minecraft}。
 *
 * <p>版本列表与安装包来自 BMCLAPI 的 OptiFine 镜像；这也是国内网络最稳定的公开入口。
 * 安装前会检查基础版本是否已下载，安装后校验 {@code versions/<id>/<id>.json} 是否生成。
 */
public final class OptiFine {

    public static final String MIRROR = "https://bmclapi2.bangbang93.com";

    /** 一条 OptiFine 发布记录。 */
    public static final class Release {
        public final String type;
        public final String patch;
        public final String filename;
        public final String forge;

        Release(String type, String patch, String filename, String forge) {
            this.type = type;
            this.patch = patch;
            this.filename = filename;
            this.forge = forge;
        }

        public boolean preview() {
            return filename.startsWith("preview_") || "pre".equalsIgnoreCase(patch);
        }

        /** 用于下拉框的标签，例如 {@code HD_U_G5}。 */
        public String label() {
            return type + "_" + patch + (preview() ? "（预览）" : "");
        }

        /** 安装器会生成的版本 ID 前缀。 */
        String versionId(String mcVersion) {
            return mcVersion + "-OptiFine_" + type + "_" + patch;
        }

        @Override
        public String toString() {
            return label();
        }
    }

    /** 安装结果。 */
    public static final class Result {
        public final String versionId;
        public final Release release;
        /** 同时安装加载器时使用的独立实例目录；纯 OptiFine 版本为 null。 */
        public File instanceDir;

        Result(String versionId, Release release) {
            this.versionId = versionId;
            this.release = release;
        }
    }

    private OptiFine() {
    }

    /** 拉取某个 Minecraft 版本可用的 OptiFine 列表（按镜像返回顺序，旧→新）。 */
    public static List<Release> releases(String mcVersion) throws IOException {
        String url = MIRROR + "/optifine/" + urlEncode(mcVersion);
        String text = HttpUtil.getString(url);
        List<Object> list = Json.list(Json.parse(text));
        List<Release> out = new ArrayList<Release>();
        if (list == null) {
            return out;
        }
        for (Object o : list) {
            Map<String, Object> m = Json.obj(o);
            if (m == null) {
                continue;
            }
            String type = Json.str(m.get("type"));
            String patch = Json.str(m.get("patch"));
            String filename = Json.str(m.get("filename"));
            if (type == null || patch == null || filename == null) {
                continue;
            }
            String forge = Json.str(m.get("forge"));
            out.add(new Release(type, patch, filename, forge == null ? "" : forge));
        }
        return out;
    }

    /** 最新稳定版；没有稳定版时退而取预览版。 */
    public static Release latestStable(List<Release> releases) {
        Release best = null;
        for (Release r : releases) {
            if (!r.preview()) {
                best = r;
            }
        }
        if (best == null && !releases.isEmpty()) {
            best = releases.get(releases.size() - 1);
        }
        return best;
    }

    /** 按下拉框标签查找发布记录。 */
    public static Release byLabel(List<Release> releases, String label) {
        if (label == null) {
            return null;
        }
        for (Release r : releases) {
            if (r.label().equals(label) || r.filename.equals(label)) {
                return r;
            }
        }
        return null;
    }

    /**
     * 同时安装「模组加载器 + OptiFine」。
     *
     * <p>OptiFine 的安装器只会针对原版版本生成 {@code <mc>-OptiFine_...}，
     * 无法和 Forge/Fabric 合并成同一个版本。业界通用做法是把 OptiFine 的 jar
     * 当作**模组**放进 {@code mods/}：Forge/NeoForge 会作为 coremod 加载；
     * Fabric/Quilt 需要额外安装 OptiFabric（本项目会自动从 Modrinth 补装）。
     *
     * <p>因此这里会：
     * <ol>
     *   <li>准备原版版本；</li>
     *   <li>安装所选加载器；</li>
     *   <li>新建独立实例目录，把 OptiFine jar（+ OptiFabric）放进其 {@code mods/}；</li>
     *   <li>生成继承加载器版本的版本 JSON，启动时 gameDir 指向实例目录。</li>
     * </ol>
     */
    public static Result installWithLoader(File gameDir, String mc, Release release,
                                           ModLoaders.Type loader, String loaderVersion,
                                           String javaPath, int segments, DownloadSource source,
                                           Listener l, HttpUtil.CancelCheck cancel) throws Exception {
        List<Release> releases = releases(mc);
        if (releases.isEmpty()) {
            throw new Exception("OptiFine 没有适配 Minecraft " + mc + " 的版本。");
        }
        Release rel = release == null ? latestStable(releases) : release;
        if (rel == null) {
            throw new Exception("OptiFine 没有可用的稳定版本。");
        }
        l.onLog("同时安装：" + (loader == null ? "原版" : loader.displayName)
                + " + OptiFine " + rel.label());
        // 记录安装前的版本集合：安装结束后把新增的「基版/加载器版本」隐藏，
        // 只留下最终的组合版本，避免列表里一次冒出三个版本。
        java.util.Set<String> before = Paths.versionIds(gameDir);

        // 1. 原版
        MinecraftLauncher.Config cfg = new MinecraftLauncher.Config();
        cfg.gameDir = gameDir;
        cfg.versionId = mc;
        cfg.versionType = "release";
        cfg.memoryMB = 2048;
        cfg.segments = Math.max(1, segments);
        cfg.javaPath = javaPath;
        cfg.source = source;
        MinecraftLauncher.prepare(cfg, new MinecraftLauncher.Listener() {
            @Override
            public void onLog(String line) {
                l.onLog(line);
            }

            @Override
            public void onStatus(String status) {
                l.onStatus(status);
            }

            @Override
            public void onProgress(long done, long total) {
                l.onProgress(done, total);
            }
        }, cancel);

        // 2. 加载器
        String baseId = mc;
        if (loader != null) {
            l.onStatus("正在安装 " + loader.displayName + " " + loaderVersion + " …");
            ModLoaders.Result loaderResult = ModLoaders.install(loader, mc, loaderVersion, gameDir,
                    javaPath, segments, new ModLoaders.Listener() {
                        @Override
                        public void onLog(String line) {
                            l.onLog(line);
                        }

                        @Override
                        public void onStatus(String status) {
                            l.onStatus(status);
                        }

                        @Override
                        public void onProgress(long done, long total) {
                            l.onProgress(done, total);
                        }
                    }, cancel, source);
            baseId = loaderResult.versionId;
        }

        // 3. 实例目录 + OptiFine jar
        String tag = loader == null ? "optifine" : loader.id + "-optifine";
        String versionId = (mc + "-" + tag + "-" + rel.type + "_" + rel.patch)
                .replaceAll("[^A-Za-z0-9._-]", "-");
        String uniqueId = Paths.uniqueId(new File(gameDir, "versions"), Paths.instances(), versionId);
        if (!uniqueId.equals(versionId)) {
            l.onLog("已存在同名的组合版本，自动改名为：" + uniqueId);
            versionId = uniqueId;
        }
        File instanceDir = new File(Paths.instances(), versionId);
        File modsDir = new File(instanceDir, "mods");
        if (!modsDir.isDirectory() && !modsDir.mkdirs()) {
            throw new IOException("无法创建实例目录：" + modsDir);
        }
        File installerDir = Paths.installers();
        if (!installerDir.isDirectory() && !installerDir.mkdirs()) {
            throw new IOException("无法创建目录：" + installerDir);
        }
        File jar = new File(installerDir, rel.filename);
        if (!jar.isFile() || jar.length() < 1024 * 1024) {
            download(rel, mc, jar, l, cancel);
        }
        File optifineMod = new File(modsDir, jar.getName());
        if (!optifineMod.isFile() || optifineMod.length() != jar.length()) {
            copyFile(jar, optifineMod);
        }
        l.onLog("OptiFine 已放入实例 mods：" + optifineMod.getName());

        // 4. Fabric/Quilt 需要 OptiFabric 才能加载 OptiFine
        if (loader == ModLoaders.Type.FABRIC || loader == ModLoaders.Type.QUILT) {
            try {
                Modrinth.Version optifabric = Modrinth.newestFor("optifabric",
                        loader == ModLoaders.Type.FABRIC ? "fabric" : "quilt", mc);
                if (optifabric == null) {
                    l.onLog("未找到适配 " + mc + " 的 OptiFabric；Fabric 下可能需要手动安装。");
                } else {
                    l.onStatus("正在安装 OptiFabric …");
                    File f = Modrinth.install(optifabric, modsDir, null, null, cancel);
                    l.onLog("已安装前置：" + f.getName());
                }
            } catch (Exception e) {
                l.onLog("OptiFabric 安装失败（可手动补装）：" + e.getMessage());
            }
        }

        // 5. 版本 JSON
        writeVersionJson(gameDir, versionId, baseId);
        Paths.writeVersionMeta(gameDir, versionId, "combo", mc, baseId);
        java.util.Set<String> after = Paths.versionIds(gameDir);
        for (String id : after) {
            if (id.equals(versionId) || before.contains(id)) {
                continue;
            }
            Paths.markIntermediate(gameDir, id);
            l.onLog("已隐藏中间版本（文件保留，供组合版本继承）：" + id);
        }
        Result result = new Result(versionId, rel);
        result.instanceDir = instanceDir;
        l.onStatus("已安装 " + versionId);
        l.onLog("组合版本已就绪：" + versionId + "（启动目录 " + instanceDir.getAbsolutePath() + "）");
        return result;
    }

    private static void writeVersionJson(File gameDir, String versionId, String parentId)
            throws IOException {
        File dir = new File(new File(gameDir, "versions"), versionId);
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("无法创建版本目录：" + dir);
        }
        java.util.Map<String, Object> m = new java.util.LinkedHashMap<String, Object>();
        m.put("id", versionId);
        m.put("inheritsFrom", parentId);
        m.put("type", "release");
        m.put("releaseTime", new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX")
                .format(new java.util.Date()));
        FileOutputStream out = new FileOutputStream(new File(dir, versionId + ".json"));
        try {
            out.write(Json.stringify(m).getBytes("UTF-8"));
        } finally {
            out.close();
        }
    }

    private static void copyFile(File from, File to) throws IOException {
        java.io.InputStream in = new java.io.FileInputStream(from);
        java.io.OutputStream out = new java.io.FileOutputStream(to);
        try {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
        } finally {
            in.close();
            out.close();
        }
    }

    /**
     * 安装 OptiFine。
     *
     * @param gameDir 游戏目录（基础版本必须已存在）
     * @param mc      基础 Minecraft 版本
     * @param release 要安装的 OptiFine 版本；null 表示最新稳定版
     */
    public static Result install(File gameDir, String mc, Release release, String javaPath,
                                 Listener l, HttpUtil.CancelCheck cancel) throws Exception {
        File baseJson = new File(new File(new File(gameDir, "versions"), mc), mc + ".json");
        if (!baseJson.isFile()) {
            throw new Exception("请先下载 Minecraft " + mc + " 基础版本，再安装 OptiFine。");
        }
        List<Release> releases = releases(mc);
        if (releases.isEmpty()) {
            throw new Exception("OptiFine 没有适配 Minecraft " + mc + " 的版本。");
        }
        Release rel = release == null ? latestStable(releases) : release;
        if (rel == null) {
            throw new Exception("OptiFine 没有可用的稳定版本。");
        }
        // 已装过同一个 OptiFine 版本：复制一份新版本，避免覆盖或重复下载。
        File versionDir = new File(new File(gameDir, "versions"), rel.versionId(mc));
        if (new File(versionDir, rel.versionId(mc) + ".json").isFile()) {
            String copyId = Paths.copyVersion(gameDir, rel.versionId(mc));
            l.onLog("OptiFine " + rel.label() + " 已存在，已复制为：" + copyId);
            return new Result(copyId, rel);
        }
        l.onStatus("正在下载 OptiFine " + rel.label() + " …");
        l.onLog("OptiFine：Minecraft " + mc + " / " + rel.label()
                + (rel.forge.isEmpty() ? "" : "（官方建议 " + rel.forge + "）"));

        File installerDir = Paths.installers();
        if (!installerDir.isDirectory() && !installerDir.mkdirs()) {
            throw new IOException("无法创建目录：" + installerDir);
        }
        File jar = new File(installerDir, rel.filename);
        if (!jar.isFile() || jar.length() < 1024 * 1024) {
            download(rel, mc, jar, l, cancel);
        } else {
            l.onLog("安装器已存在：" + jar.getName());
        }

        // 安装器可能要求 launcher_profiles.json；若原本没有，运行结束后删掉，
        // 避免在 .minecraft 里留下启动器自己生成的文件。
        boolean createdProfiles = false;
        try {
            createdProfiles = ModLoaders.ensureLauncherProfiles(gameDir);
        } catch (IOException ignored) {
            // 安装器自会提示。
        }
        String self = selfClasspath();
        if (self == null) {
            throw new Exception("无法定位启动器自身，不能运行 OptiFine 安装器。");
        }
        List<String> cmd = new ArrayList<String>();
        cmd.add(javaExecutable(javaPath, Compatibility.requiredJava(gameDir, mc), l));
        cmd.add("-cp");
        cmd.add(jar.getAbsolutePath() + File.pathSeparator + self);
        cmd.add("com.forgottenmelody.mc.OptiFineHeadless");
        cmd.add(gameDir.getAbsolutePath());

        l.onStatus("正在运行 OptiFine 安装器…");
        int code;
        try {
            code = run(cmd, gameDir, l, cancel);
        } finally {
            if (createdProfiles) {
                new File(gameDir, "launcher_profiles.json").delete();
            }
        }
        if (code != 0) {
            throw new Exception("OptiFine 安装器退出码 " + code + "，请查看日志获取原因。");
        }

        String id = findInstalled(gameDir, rel, mc, System.currentTimeMillis());
        if (id == null) {
            throw new Exception("OptiFine 安装器已结束，但没有生成版本目录，请查看日志。");
        }
        l.onStatus("已安装 OptiFine " + rel.label() + "（" + id + "）");
        l.onLog("OptiFine 版本已就绪：" + id);
        return new Result(id, rel);
    }

    private static void download(final Release rel, String mc, final File dest,
                                 final Listener l, final HttpUtil.CancelCheck cancel) throws IOException {
        String url = MIRROR + "/optifine/" + urlEncode(mc) + "/" + urlEncode(rel.type)
                + "/" + urlEncode(rel.patch);
        l.onLog("下载：" + url);
        HttpUtil.ProgressCallback pc = new HttpUtil.ProgressCallback() {
            @Override
            public void onProgress(long downloaded, long total) {
                l.onProgress(downloaded, total);
            }
        };
        try {
            HttpUtil.downloadToFile(url, dest, pc, cancel);
        } catch (IOException e) {
            // 兼容极少数只提供文件名路由的镜像。
            String alt = MIRROR + "/optifine/" + urlEncode(mc) + "/" + urlEncode(rel.filename);
            if (dest.isFile()) {
                dest.delete();
            }
            l.onLog("主下载地址失败（" + e.getMessage() + "），尝试备用地址");
            HttpUtil.downloadToFile(alt, dest, pc, cancel);
        }
    }

    private static int run(List<String> cmd, File gameDir, Listener l, HttpUtil.CancelCheck cancel)
            throws Exception {
        File installersDir = Paths.installers();
        ProcessBuilder pb = new ProcessBuilder(cmd);
        // 同 Forge：安装器的临时日志落到缓存目录，不污染 .minecraft。
        File workDir = installersDir;
        pb.directory(workDir != null && workDir.isDirectory() ? workDir : gameDir);
        pb.redirectErrorStream(true);
        final Process p = pb.start();
        Thread reader = new Thread(new Runnable() {
            @Override
            public void run() {
                java.io.InputStream in = p.getInputStream();
                try {
                    com.forgottenmelody.util.Text.pumpLines(in,
                            new com.forgottenmelody.util.Text.LineSink() {
                                @Override
                                public void line(String text) {
                                    if (!text.trim().isEmpty()) {
                                        l.onLog("[optifine] " + text);
                                    }
                                }
                            });
                } catch (IOException ignored) {
                    // 进程结束时流关闭是正常情况。
                } finally {
                    try {
                        in.close();
                    } catch (IOException ignored) {
                        // 忽略。
                    }
                }
            }
        }, "optifine-installer-log");
        reader.setDaemon(true);
        reader.start();

        long deadline = System.currentTimeMillis() + 5 * 60 * 1000L;
        while (System.currentTimeMillis() < deadline) {
            if (cancel != null && cancel.isCancelled()) {
                p.destroy();
                throw new IOException("已取消安装");
            }
            if (p.waitFor(200, TimeUnit.MILLISECONDS)) {
                reader.join(2000);
                return p.exitValue();
            }
        }
        p.destroyForcibly();
        throw new IOException("OptiFine 安装器超时（5 分钟）。");
    }

    private static String findInstalled(File gameDir, Release rel, String mc, long started) {
        File versions = new File(gameDir, "versions");
        String expected = rel.versionId(mc);
        File expectedDir = new File(versions, expected);
        if (new File(expectedDir, expected + ".json").isFile()) {
            return expected;
        }
        File[] dirs = versions.listFiles();
        if (dirs == null) {
            return null;
        }
        File newest = null;
        for (File d : dirs) {
            String n = d.getName().toLowerCase();
            if (!n.contains("optifine") || !new File(d, d.getName() + ".json").isFile()) {
                continue;
            }
            if (d.lastModified() + 120000L < started) {
                continue;
            }
            if (newest == null || d.lastModified() > newest.lastModified()) {
                newest = d;
            }
        }
        return newest == null ? null : newest.getName();
    }

    private static String selfClasspath() {
        try {
            java.security.CodeSource cs = OptiFine.class.getProtectionDomain().getCodeSource();
            if (cs == null || cs.getLocation() == null) {
                return null;
            }
            return new File(cs.getLocation().toURI()).getAbsolutePath();
        } catch (Exception e) {
            return null;
        }
    }

    private static String javaExecutable(String configured, int required, Listener l) {
        JavaRuntime rt = JavaRuntime.forVersion(configured, required);
        if (rt == null) {
            rt = JavaRuntime.current();
        }
        if (rt == null) {
            l.onLog("未找到 Java，使用启动器进程的 java");
            return "java";
        }
        return rt.path;
    }

    private static String urlEncode(String s) {
        try {
            return java.net.URLEncoder.encode(s == null ? "" : s, "UTF-8").replace("+", "%20");
        } catch (Exception e) {
            return s == null ? "" : s;
        }
    }

    /** 与 {@link ModLoaders.Listener} 相同的回调，避免 UI 层依赖具体实现。 */
    public interface Listener {
        void onLog(String line);

        void onStatus(String status);

        void onProgress(long downloaded, long total);
    }
}
