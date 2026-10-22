package com.forgottenmelody.mc;

import com.forgottenmelody.download.HttpUtil;
import com.forgottenmelody.util.Digest;
import com.forgottenmelody.util.Json;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Modrinth 整合包（{@code .mrpack}）安装。
 *
 * <p>{@code .mrpack} 本质是一个 zip：{@code modrinth.index.json} 描述 Minecraft 版本、
 * 加载器版本与需要下载的文件，{@code overrides/} 是需要覆盖到实例目录的配置/资源。
 *
 * <p>安装流程：
 * <ol>
 *   <li>解析 index，得到基础 Minecraft 版本与加载器（Fabric / Quilt / Forge / NeoForge）；</li>
 *   <li>下载基础版本（客户端、运行库、资源）；</li>
 *   <li>安装对应的加载器版本；</li>
 *   <li>新建整合包版本 {@code versions/<包名>-<版本>/}，以加载器版本为 {@code inheritsFrom}；</li>
 *   <li>把 index 里的文件下载到独立实例目录 {@code instances/<包名>-<版本>/}，
 *       并解压 overrides。</li>
 * </ol>
 *
 * <p>每个整合包使用独立实例目录，因此多个整合包的 {@code mods/} 与 {@code config/}
 * 互不干扰；启动时 {@code --gameDir} 指向该实例目录。
 *
 * <p>CurseForge 整合包（{@code manifest.json}）需要其私有 API 映射文件 ID 与 CDN 路径，
 * 本项目不内置该映射，因此会给出明确提示而不是安装出半成品。
 */
public final class Modpack {

    /** 安装结果。 */
    public static final class Result {
        public String packId;
        public String packName;
        public String packVersion;
        public String mcVersion;
        public String loaderName;
        public String loaderVersionId;
        public File instanceDir;
        public int files;
        public long bytes;

        public String summary() {
            return packName + " " + packVersion + "（" + mcVersion + " + " + loaderName + "，"
                    + files + " 个文件）";
        }
    }

    /** 进度回调。 */
    public interface Listener {
        void onLog(String line);

        void onStatus(String status);

        void onProgress(long done, long total);
    }

    private Modpack() {
    }

    /**
     * 安装 .mrpack。
     *
     * @param packFile 整合包文件
     * @param gameDir  启动器游戏目录（版本、运行库、资源都存放在这里）
     */
    public static Result install(File packFile, File gameDir, String javaPath, int segments,
                                 DownloadSource source, Listener l, HttpUtil.CancelCheck cancel)
            throws Exception {
        if (packFile == null || !packFile.isFile()) {
            throw new IOException("整合包文件不存在");
        }
        ZipFile zip = new ZipFile(packFile);
        try {
            String indexText = readText(zip, "modrinth.index.json");
            if (indexText == null) {
                if (readText(zip, "manifest.json") != null) {
                    throw new IOException("暂不支持 CurseForge 整合包（缺少文件 ID 到下载地址的映射）。"
                            + "请使用 Modrinth 的 .mrpack 整合包。");
                }
                throw new IOException("不是有效的整合包：缺少 modrinth.index.json");
            }
            Map<String, Object> index = Json.obj(Json.parse(indexText));
            if (index == null) {
                throw new IOException("modrinth.index.json 解析失败");
            }
            Result result = new Result();
            result.packName = Json.str(index.get("name"), "整合包");
            result.packVersion = Json.str(index.get("versionId"), "1.0");
            Map<String, Object> deps = Json.obj(index.get("dependencies"));
            if (deps == null) {
                throw new IOException("整合包缺少 dependencies");
            }
            result.mcVersion = Json.str(deps.get("minecraft"));
            if (result.mcVersion == null || result.mcVersion.isEmpty()) {
                throw new IOException("整合包没有声明 Minecraft 版本");
            }
            // 加载器：按依赖键判断
            String loaderKey = null;
            String loaderVersion = null;
            for (String key : new String[]{"fabric-loader", "quilt-loader", "forge", "neoforge"}) {
                String v = Json.str(deps.get(key));
                if (v != null && !v.isEmpty()) {
                    loaderKey = key;
                    loaderVersion = v;
                    break;
                }
            }
            ModLoaders.Type type = loaderType(loaderKey);
            result.loaderName = type == null ? "原版" : type.displayName;

            result.packId = packId(result.packName, result.packVersion);
            result.instanceDir = new File(new File(gameDir, "instances"), result.packId);
            if (!result.instanceDir.isDirectory() && !result.instanceDir.mkdirs()) {
                throw new IOException("无法创建实例目录：" + result.instanceDir);
            }
            log(l, "整合包：" + result.summary());
            log(l, "实例目录：" + result.instanceDir.getAbsolutePath());

            // 1. 基础版本
            status(l, "正在准备 Minecraft " + result.mcVersion + " …");
            MinecraftLauncher.Config cfg = new MinecraftLauncher.Config();
            cfg.gameDir = gameDir;
            cfg.versionId = result.mcVersion;
            cfg.versionType = "release";
            cfg.memoryMB = 2048;
            cfg.segments = Math.max(1, segments);
            cfg.javaPath = javaPath;
            cfg.source = source;
            MinecraftLauncher.prepare(cfg, new MinecraftLauncher.Listener() {
                @Override
                public void onLog(String line) {
                    log(l, line);
                }

                @Override
                public void onStatus(String status) {
                    status(l, status);
                }

                @Override
                public void onProgress(long done, long total) {
                    progress(l, done, total);
                }
            }, cancel);

            // 2. 加载器
            String baseVersionId = result.mcVersion;
            if (type != null) {
                status(l, "正在安装 " + type.displayName + " " + loaderVersion + " …");
                ModLoaders.Result loaderResult = ModLoaders.install(type, result.mcVersion,
                        loaderVersion == null ? "" : loaderVersion, gameDir, javaPath, segments,
                        new ModLoaders.Listener() {
                            @Override
                            public void onLog(String line) {
                                log(l, line);
                            }

                            @Override
                            public void onStatus(String status) {
                                status(l, status);
                            }

                            @Override
                            public void onProgress(long done, long total) {
                                progress(l, done, total);
                            }
                        }, cancel, source);
                baseVersionId = loaderResult.versionId;
            }
            result.loaderVersionId = baseVersionId;

            // 3. 整合包自身版本（继承加载器版本）
            writeVersionJson(gameDir, result.packId, baseVersionId);

            // 4. index 文件
            List<Object> files = Json.list(index.get("files"));
            if (files != null) {
                long total = files.size();
                long done = 0;
                for (Object o : files) {
                    if (cancelled(cancel)) {
                        throw new IOException("已取消安装");
                    }
                    done++;
                    Map<String, Object> fm = Json.obj(o);
                    if (fm == null) {
                        continue;
                    }
                    String path = Json.str(fm.get("path"), "");
                    if (path.isEmpty() || path.contains("..")) {
                        continue;
                    }
                    Map<String, Object> env = Json.obj(fm.get("env"));
                    if (env != null && "unsupported".equals(Json.str(env.get("client")))) {
                        continue;
                    }
                    List<Object> downloads = Json.list(fm.get("downloads"));
                    if (downloads == null || downloads.isEmpty()) {
                        continue;
                    }
                    String url = String.valueOf(downloads.get(0));
                    Map<String, Object> hashes = Json.obj(fm.get("hashes"));
                    String sha1 = hashes == null ? "" : Json.str(hashes.get("sha1"), "");
                    long size = Json.lng(fm.get("fileSize"), 0);
                    File dest = new File(result.instanceDir, path.replace('/', File.separatorChar));
                    downloadFile(url, dest, size, sha1, l, cancel);
                    result.files++;
                    result.bytes += dest.length();
                    progress(l, done, total);
                }
            }

            // 5. overrides
            status(l, "正在解压整合包配置…");
            int overrides = extractOverrides(zip, result.instanceDir);
            log(l, "已解压 overrides：" + overrides + " 个文件");

            status(l, "整合包安装完成：" + result.packId);
            log(l, "完成：" + result.summary() + "，版本 ID " + result.packId);
            return result;
        } finally {
            try {
                zip.close();
            } catch (IOException ignored) {
                // 忽略。
            }
        }
    }

    // ---------------------------------------------------------------- 内部实现

    /**
     * 整合包版本 ID：{@code <包名>-<版本>}，只保留 ASCII 字母数字与 {@code -}。
     *
     * <p>版本 ID 会出现在版本目录名、命令行 {@code --version} 与日志中，
     * 中文/空格在部分 Windows 代码页下会乱码或导致路径匹配失败，因此做纯 ASCII 化；
     * 中文包名仍保留在 {@code Result.packName} 里用于界面展示。
     */
    static String packId(String name, String version) {
        String base = ascii(name);
        String ver = ascii(version);
        String id = (base.isEmpty() ? "modpack" : base) + "-" + (ver.isEmpty() ? "1.0" : ver);
        if (id.length() > 64) {
            id = id.substring(0, 64);
        }
        return id.replaceAll("-+", "-").replaceAll("^-|-$", "");
    }

    private static String ascii(String text) {
        if (text == null) {
            return "";
        }
        String lower = text.toLowerCase();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) {
                sb.append(c);
            } else if (c == '-' || c == '_' || c == '.' || c == ' ') {
                sb.append('-');
            }
        }
        return sb.toString().replaceAll("-+", "-").replaceAll("^-|-$", "");
    }

    static ModLoaders.Type loaderType(String key) {
        if (key == null) {
            return null;
        }
        if ("fabric-loader".equals(key)) {
            return ModLoaders.Type.FABRIC;
        }
        if ("quilt-loader".equals(key)) {
            return ModLoaders.Type.QUILT;
        }
        if ("forge".equals(key)) {
            return ModLoaders.Type.FORGE;
        }
        if ("neoforge".equals(key)) {
            return ModLoaders.Type.NEOFORGE;
        }
        return null;
    }

    /** 写一个只含 inheritsFrom 的版本 JSON，使整合包可被正常启动。 */
    private static void writeVersionJson(File gameDir, String packId, String parentId)
            throws IOException {
        File dir = new File(new File(gameDir, "versions"), packId);
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("无法创建版本目录：" + dir);
        }
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("id", packId);
        m.put("inheritsFrom", parentId);
        m.put("type", "release");
        m.put("releaseTime", new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX")
                .format(new java.util.Date()));
        FileOutputStream out = new FileOutputStream(new File(dir, packId + ".json"));
        try {
            out.write(Json.stringify(m).getBytes("UTF-8"));
        } finally {
            out.close();
        }
    }

    private static void downloadFile(String url, File dest, long size, String sha1,
                                     Listener l, HttpUtil.CancelCheck cancel) throws IOException {
        if (dest.isFile() && (size <= 0 || dest.length() == size)
                && (sha1 == null || sha1.isEmpty() || Digest.sha1Matches(dest, sha1))) {
            return;
        }
        File parent = dest.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("无法创建目录：" + parent);
        }
        HttpUtil.downloadToFile(url, dest, null, cancel);
        if (size > 0 && dest.length() != size) {
            dest.delete();
            throw new IOException("文件大小不符：" + dest.getName());
        }
        if (sha1 != null && !sha1.isEmpty() && !Digest.sha1Matches(dest, sha1)) {
            dest.delete();
            throw new IOException("SHA-1 校验失败：" + dest.getName());
        }
    }

    private static int extractOverrides(ZipFile zip, File instanceDir) throws IOException {
        int count = 0;
        Enumeration<? extends ZipEntry> entries = zip.entries();
        while (entries.hasMoreElements()) {
            ZipEntry e = entries.nextElement();
            String name = e.getName();
            String prefix = null;
            if (name.startsWith("overrides/")) {
                prefix = "overrides/";
            } else if (name.startsWith("client-overrides/")) {
                prefix = "client-overrides/";
            }
            if (prefix == null || e.isDirectory()) {
                continue;
            }
            String rel = name.substring(prefix.length());
            if (rel.isEmpty() || rel.contains("..")) {
                continue;
            }
            File out = new File(instanceDir, rel.replace('/', File.separatorChar));
            File parent = out.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                continue;
            }
            InputStream in = zip.getInputStream(e);
            OutputStream os = new FileOutputStream(out);
            try {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) {
                    os.write(buf, 0, n);
                }
            } finally {
                os.close();
                in.close();
            }
            count++;
        }
        return count;
    }

    private static String readText(ZipFile zip, String name) {
        ZipEntry entry = zip.getEntry(name);
        if (entry == null) {
            return null;
        }
        InputStream in = null;
        try {
            in = zip.getInputStream(entry);
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), "UTF-8");
        } catch (Exception e) {
            return null;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) {
                    // 忽略。
                }
            }
        }
    }

    private static boolean cancelled(HttpUtil.CancelCheck cancel) {
        return cancel != null && cancel.isCancelled();
    }

    private static void log(Listener l, String line) {
        if (l != null) {
            l.onLog(line);
        }
    }

    private static void status(Listener l, String text) {
        if (l != null) {
            l.onStatus(text);
        }
    }

    private static void progress(Listener l, long done, long total) {
        if (l != null) {
            l.onProgress(done, total);
        }
    }

    /** 读取整合包基本信息，用于安装前预览（不下载任何内容）。 */
    public static Result describe(File packFile) throws IOException {
        ZipFile zip = new ZipFile(packFile);
        try {
            String text = readText(zip, "modrinth.index.json");
            if (text == null) {
                throw new IOException(readText(zip, "manifest.json") != null
                        ? "暂不支持 CurseForge 整合包，请使用 Modrinth .mrpack"
                        : "不是有效的整合包：缺少 modrinth.index.json");
            }
            Map<String, Object> index = Json.obj(Json.parse(text));
            if (index == null) {
                throw new IOException("modrinth.index.json 解析失败");
            }
            Result r = new Result();
            r.packName = Json.str(index.get("name"), "整合包");
            r.packVersion = Json.str(index.get("versionId"), "1.0");
            Map<String, Object> deps = Json.obj(index.get("dependencies"));
            r.mcVersion = deps == null ? "" : Json.str(deps.get("minecraft"), "");
            String key = null;
            if (deps != null) {
                for (String k : new String[]{"fabric-loader", "quilt-loader", "forge", "neoforge"}) {
                    String v = Json.str(deps.get(k));
                    if (v != null && !v.isEmpty()) {
                        key = k;
                        break;
                    }
                }
            }
            ModLoaders.Type type = loaderType(key);
            r.loaderName = type == null ? "原版" : type.displayName;
            List<Object> files = Json.list(index.get("files"));
            r.files = files == null ? 0 : files.size();
            r.packId = packId(r.packName, r.packVersion);
            return r;
        } finally {
            try {
                zip.close();
            } catch (IOException ignored) {
                // 忽略。
            }
        }
    }

    /** 供 UI 复用的取消标志。 */
    public static final class Cancel implements HttpUtil.CancelCheck {
        private volatile boolean cancelled;

        public void cancel() {
            cancelled = true;
        }

        @Override
        public boolean isCancelled() {
            return cancelled;
        }
    }
}
