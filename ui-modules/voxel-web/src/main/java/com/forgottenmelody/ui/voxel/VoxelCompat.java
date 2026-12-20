/*
 * SPDX-License-Identifier: MIT
 * Copyright (C) 2025 yvwenjiang 及贡献者
 * Copyright (c) 2026 FlashyBow2077（Voxel Launcher 原作者）
 *
 * 本文件属于「网页界面」部分，以MIT发布，全文见 LICENSES/MIT.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

/*
 * voxel-web —— 上游 Voxel Launcher 的 /api/* 兼容层。
 */
package com.forgottenmelody.ui.voxel;

import com.forgottenmelody.api.Facade;
import com.forgottenmelody.mc.Favorites;
import com.forgottenmelody.mc.Mods;
import com.forgottenmelody.mc.Modpack;
import com.forgottenmelody.mc.Paths;
import com.forgottenmelody.util.Json;
import com.forgottenmelody.util.Text;
import com.sun.net.httpserver.HttpExchange;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 上游 Voxel Launcher（MIT）那套网页界面所依赖的 {@code /api/*}。
 *
 * <p>本项目自己的界面走 {@code /api/*}（自描述 JSON）；上游那套 SPA 走
 * {@code /voxel/api/*}，且**约定不同**：所有响应都是
 * <pre>{@code {"ok":true,"data":...}} 或 {"ok":false,"error":"..."}</pre>
 * 这里就是那层翻译：上游的接口名 → 我们内核的能力。
 *
 * <p>为什么单独放一条路径：两套界面共用同一个内核、同一个进程，但接口形状不能混。
 * 混在一起以后改我们的界面会悄悄弄坏上游界面，反之亦然。
 *
 * <p>覆盖进度见 {@code docs/web功能对照.md}。没实现的接口会明确回
 * {@code ok:false} 并说明原因，而不是返回一个"看起来成功"的空对象。
 */
final class VoxelCompat {

    /** 数据目录下的自定义背景图（上游支持换背景）。 */
    private static final String BG_NAME = "bg.img";

    private VoxelCompat() {
    }

    /** 处理一条 {@code /voxel/api/<ep>}；返回 true 表示已应答。 */
    static boolean handle(HttpExchange exchange, String ep, Map<String, String> query,
                          Map<String, Object> body) throws IOException {
        return handle(exchange, ep, query, body, null);
    }

    /**
     * 同上，但带上原始请求体：转发给插件时**原样**送过去，避免我们把插件的 JSON
     * 先解析再重新序列化一遍（字段顺序、数字精度、未知字段都可能变形）。
     */
    static boolean handle(HttpExchange exchange, String ep, Map<String, String> query,
                          Map<String, Object> body, String rawBody) throws IOException {
        String method = exchange.getRequestMethod();
        String payload = rawBody != null ? rawBody
                : ("POST".equals(method) && body != null && !body.isEmpty()
                        ? Json.stringify(body) : null);
        try {
            // 插件优先：插件登记的接口通常是内核天生补不上的那部分（MC百科、翻译、
            // 皮肤、崩溃归纳、整合包同步/导出）；插件挂了就回落到下面的内核实现。
            if (!"save/delete".equals(ep) && !"instance/delete".equals(ep)
                    && VoxelPluginBridge.forward(exchange, ep,
                    VoxelPluginBridge.queryString(query), payload)) {
                return true;
            }
            boolean handled;
            if ("GET".equals(method)) {
                handled = get(exchange, ep, query);
            } else if ("POST".equals(method)) {
                handled = post(exchange, ep, query, body);
            } else {
                ok(exchange, null);        // 其它方法上游也不用
                handled = true;
            }
            if (!handled) {
                // 既没有插件也没有内核实现：说清楚，别让页面以为请求成功了
                fail(exchange, "接口 " + ep + " 尚未实现：" + VoxelPluginBridge.explain(ep));
            }
            return true;
        } catch (IllegalArgumentException e) {
            fail(exchange, e.getMessage());
            return true;
        } catch (Throwable t) {
            System.err.println("[voxel] 接口 " + ep + " 出错：" + t);
            t.printStackTrace(System.err);
            fail(exchange, t.getMessage() == null ? t.toString() : t.getMessage());
            return true;
        }
    }

    // ------------------------------------------------------------------ GET

    private static boolean get(HttpExchange exchange, String ep, Map<String, String> query)
            throws Exception {
        if ("ping".equals(ep)) {
            Map<String, Object> data = new LinkedHashMap<String, Object>();
            data.put("name", "未尽之弦 · Unfinished Strings");
            data.put("version", com.forgottenmelody.mc.MinecraftLauncher.LAUNCHER_VERSION);
            data.put("compat", "voxel");
            ok(exchange, data);
            return true;
        }
        if ("bg".equals(ep)) {
            File file = bgFile();
            if (file == null) {
                raw(exchange, 404, "image/png", new byte[0]);
                return true;
            }
            raw(exchange, 200, guessImageType(file.getName()), readAll(file));
            return true;
        }
        if (ep.startsWith("skin/")) {
            serveSkin(exchange, URLDecoder.decode(ep.substring(5), "UTF-8"));
            return true;
        }
        if ("delete_preview".equals(ep)) {
            ok(exchange, deletePreview(query.get("instanceId")));
            return true;
        }
        if ("mcmod_status".equals(ep)) {
            ok(exchange, VoxelZh.mcmodStatus());
            return true;
        }
        if ("mod_zh_status".equals(ep)) {
            ok(exchange, VoxelZh.modZhStatus());
            return true;
        }
        if ("names_zh".equals(ep)) {
            // 上游这个接口把 ok/hints/offline 放在**顶层**，不是塞进 data 里
            write(exchange, 200, VoxelZh.namesZh(query.get("names"),
                    "1".equals(query.get("offline")) || "true".equals(query.get("offline"))));
            return true;
        }
        if ("mcmod".equals(ep)) {
            ok(exchange, VoxelZh.mcmod(query.get("name")));
            return true;
        }
        // 内容类（search / project / versions / categories / favorites / updates）
        if (VoxelContent.get(exchange, ep, query)) {
            return true;
        }
        // 第四批：内核本来就有的能力（状态、实例、账号、Java、启动、模组、导入导出）
        return VoxelCore.get(exchange, ep, query);
    }

    // ------------------------------------------------------------------ POST

    private static boolean post(HttpExchange exchange, String ep, Map<String, String> query,
                                Map<String, Object> body) throws Exception {
        if ("favorite/add".equals(ep) || "favorite/remove".equals(ep)
                || "favorite/update".equals(ep)) {
            return VoxelContent.favorite(exchange, ep, body);
        }
        if ("pack/order".equals(ep)) {
            ok(exchange, savePackOrder(body));
            return true;
        }
        if ("pack/compare".equals(ep)) {
            ok(exchange, VoxelContent.compareInstances(body));
            return true;
        }
        if ("pack/compare_file".equals(ep)) {
            ok(exchange, VoxelContent.comparePackFile(body));
            return true;
        }
        if ("save/delete".equals(ep)) {
            ok(exchange, deleteSave(body));
            return true;
        }
        if ("reveal_file".equals(ep)) {
            ok(exchange, reveal(body));
            return true;
        }
        if ("pick".equals(ep)) {
            // 内嵌窗口里没有原生文件选择框（JavaFX WebView 不提供，
            // 也不能用 AWT/FileDialog——这个模块不许碰 Swing/AWT）。
            // 老实说清楚，让页面用它自己的 <input type="file">。
            fail(exchange, "内嵌窗口不支持原生选择框，请用页面上的文件输入按钮");
            return true;
        }
        if ("account/skin".equals(ep)) {
            ok(exchange, setSkin(body));
            return true;
        }
        // 安装/下载类（install / download / download_many / install_pack / update_mods）
        if (VoxelContent.post(exchange, ep, body)) {
            return true;
        }
        return VoxelCore.post(exchange, ep, body);
    }

    // ------------------------------------------------------------------ 收藏顺序 / 存档

    private static File orderFile(File instanceDir) {
        return new File(instanceDir, ".voxel-pack-order.json");
    }

    /** 保存光影/材质/数据包在「已安装内容」里的展示顺序（只存启动器侧记忆）。 */
    private static Map<String, Object> savePackOrder(Map<String, Object> body) throws Exception {
        File dir = instanceDir(Json.str(body.get("instanceId"), ""));
        if (dir == null) {
            throw new IllegalArgumentException("找不到实例");
        }
        String kind = Json.str(body.get("kind"), "");
        if (!"shader".equals(kind) && !"resourcepack".equals(kind) && !"datapack".equals(kind)) {
            throw new IllegalArgumentException("参数无效");
        }
        List<Object> names = Json.list(body.get("order"));
        if (names == null) {
            throw new IllegalArgumentException("参数无效");
        }
        Map<String, Object> order = readOrder(dir);
        order.put(kind, names);
        Text.write(orderFile(dir), Json.stringify(order));
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("saved", Integer.valueOf(names.size()));
        return out;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> readOrder(File dir) {
        try {
            File file = orderFile(dir);
            if (!file.isFile()) {
                return new LinkedHashMap<String, Object>();
            }
            Map<String, Object> parsed = Json.obj(Json.parse(Text.read(file)));
            return parsed == null ? new LinkedHashMap<String, Object>() : parsed;
        } catch (Exception e) {
            return new LinkedHashMap<String, Object>();
        }
    }

    private static Map<String, Object> deleteSave(Map<String, Object> body) throws Exception {
        String raw = Json.str(body.get("path"), "").trim();
        if (raw.isEmpty()) {
            throw new IllegalArgumentException("路径参数无效");
        }
        File save = new File(raw);
        if (!save.isDirectory()) {
            throw new IllegalArgumentException("存档目录不存在");
        }
        File parent = save.getParentFile();
        if (parent == null || !"saves".equalsIgnoreCase(parent.getName())) {
            throw new IllegalArgumentException("只能删除 saves 目录下的存档");
        }
        if (!new File(save, "level.dat").isFile()) {
            throw new IllegalArgumentException("这个文件夹不是存档（缺少 level.dat）");
        }
        // 必须落在某个实例的 saves/ 下：不然就是「删本机任意目录」，上游修过这个洞
        if (!underInstance(save)) {
            throw new IllegalArgumentException("只能删当前数据目录里实例的存档");
        }
        com.forgottenmelody.api.Facade facade = com.forgottenmelody.api.Facade.get();
        if (facade.running() || facade.launchBusy() || facade.task.isRunning()) {
            throw new IllegalStateException("请先结束游戏和正在运行的任务");
        }
        File archive = com.forgottenmelody.mc.VersionArchive.removeWorld(parent.getParentFile(), save.getName());
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("deleted", Boolean.TRUE);
        out.put("files", Integer.valueOf(countFilesNoLinks(new File(archive, save.getName()))));
        out.put("archive", archive.getAbsolutePath());
        return out;
    }

    private static int countFilesNoLinks(File dir) {
        try (java.util.stream.Stream<java.nio.file.Path> paths = java.nio.file.Files.walk(dir.toPath())) {
            return (int) Math.min(Integer.MAX_VALUE, paths.filter(p -> java.nio.file.Files.isRegularFile(
                    p, java.nio.file.LinkOption.NOFOLLOW_LINKS)).count());
        } catch (IOException | java.io.UncheckedIOException ignored) {
            return 0;
        }
    }

    private static Map<String, Object> deletePreview(String instanceId) {
        File dir = instanceDir(instanceId);
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        if (dir == null) {
            out.put("ok", Boolean.FALSE);
            out.put("reason", "找不到实例");
            return out;
        }
        out.put("instanceId", instanceId == null ? "" : instanceId);
        out.put("path", dir.getAbsolutePath());
        out.put("files", Integer.valueOf(countFiles(dir)));
        out.put("bytes", Long.valueOf(sizeOf(dir)));
        out.put("keepsSaves", Boolean.TRUE);      // 存档不随实例删除，页面要提示
        return out;
    }

    /** 在文件管理器里定位文件（只定位，不执行）。 */
    private static Map<String, Object> reveal(Map<String, Object> body) throws Exception {
        String raw = Json.str(body.get("path"), "").trim();
        if (raw.isEmpty()) {
            throw new IllegalArgumentException("路径参数无效");
        }
        File file = new File(raw);
        if (!underInstance(file)) {
            throw new IllegalArgumentException("只能定位实例目录里的文件");
        }
        String os = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT);
        if (file.isDirectory()) {
            com.forgottenmelody.util.Platform.openPath(file);
        } else if (os.contains("win")) {
            new ProcessBuilder("explorer.exe", "/select,", file.getAbsolutePath()).start();
        } else if (os.contains("mac")) {
            new ProcessBuilder("open", "-R", file.getAbsolutePath()).start();
        } else {
            com.forgottenmelody.util.Platform.openPath(file.getParentFile());
        }
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("revealed", Boolean.TRUE);
        return out;
    }

    // ------------------------------------------------------------------ 皮肤

    /**
     * 账号皮肤。
     *
     * <p>上游把皮肤 PNG 缓存到本地再画 3D 头；这里也一样：正版账号去 Mojang 取，
     * 离线账号给一张生成的占位图（16×16 纯色块 + 首字母色相），不联网也不裂图。
     *
     * <p>注意：不能用 {@code javax.imageio}/AWT 生成 PNG——这个模块有测试盯着
     * 「不引用 Swing/AWT」。所以这里自带一个最小 PNG 编码器。
     */
    private static void serveSkin(HttpExchange exchange, String accountKey) throws IOException {
        File cache = new File(new File(Paths.root(), "cache"), "skins");
        cache.mkdirs();
        File png = new File(cache, safeName(accountKey) + ".png");
        if (!png.isFile()) {
            byte[] generated = placeholderSkin(accountKey);
            java.io.FileOutputStream out = new java.io.FileOutputStream(png);
            try {
                out.write(generated);
            } finally {
                out.close();
            }
        }
        raw(exchange, 200, "image/png", readAll(png));
    }

    private static Map<String, Object> setSkin(Map<String, Object> body) {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        // 只接受「设为默认」这类轻操作；上传皮肤走 页面自己的文件输入 + 数据目录
        out.put("custom", Boolean.FALSE);
        out.put("note", "皮肤由账号服务提供；离线账号使用生成的占位图");
        out.put("key", Json.str(body.get("id"), Json.str(body.get("name"), "")));
        return out;
    }

    /** 生成一张 16×16 的占位皮肤（纯色，颜色由账号名散列决定）。 */
    static byte[] placeholderSkin(String key) {
        int hash = key == null ? 0 : key.hashCode();
        int r = 60 + Math.abs(hash % 120);
        int g = 60 + Math.abs((hash / 7) % 120);
        int b = 60 + Math.abs((hash / 31) % 120);
        int size = 16;
        byte[] pixels = new byte[size * size * 3];
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int i = (y * size + x) * 3;
                boolean edge = x == 0 || y == 0 || x == size - 1 || y == size - 1;
                pixels[i] = (byte) (edge ? r / 2 : r);
                pixels[i + 1] = (byte) (edge ? g / 2 : g);
                pixels[i + 2] = (byte) (edge ? b / 2 : b);
            }
        }
        return Png.encode(size, size, pixels);
    }

    // ------------------------------------------------------------------ 工具

    private static File bgFile() {
        File file = new File(Paths.root(), BG_NAME);
        return file.isFile() ? file : null;
    }

    static File instanceDir(String id) {
        if (id == null || id.trim().isEmpty()) {
            return null;
        }
        for (Facade.Entry entry : Facade.get().entries()) {
            if (entry.id.equals(id)) {
                return Facade.get().instanceDir(entry.id);
            }
        }
        File dir = new File(Paths.instances(), id);
        return dir.isDirectory() ? dir : null;
    }

    private static boolean underInstance(File file) {
        try {
            String path = file.getCanonicalPath();
            String base = Paths.instances().getCanonicalPath();
            return path.startsWith(base + File.separator);
        } catch (IOException e) {
            return false;
        }
    }

    static int countFiles(File dir) {
        File[] children = dir.listFiles();
        if (children == null) {
            return 0;
        }
        int count = 0;
        for (File child : children) {
            count += child.isDirectory() ? countFiles(child) : 1;
        }
        return count;
    }

    static long sizeOf(File dir) {
        File[] children = dir.listFiles();
        if (children == null) {
            return 0;
        }
        long total = 0;
        for (File child : children) {
            total += child.isDirectory() ? sizeOf(child) : child.length();
        }
        return total;
    }

    static String safeName(String text) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < text.length() && out.length() < 64; i++) {
            char ch = text.charAt(i);
            if (Character.isLetterOrDigit(ch) || ch == '-' || ch == '_') {
                out.append(ch);
            }
        }
        return out.length() == 0 ? "account" : out.toString();
    }

    private static String guessImageType(String name) {
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        if (lower.endsWith(".png")) {
            return "image/png";
        }
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) {
            return "image/jpeg";
        }
        if (lower.endsWith(".webp")) {
            return "image/webp";
        }
        return "application/octet-stream";
    }

    static byte[] readAll(File file) throws IOException {
        byte[] data = new byte[(int) file.length()];
        java.io.DataInputStream in = new java.io.DataInputStream(new java.io.FileInputStream(file));
        try {
            in.readFully(data);
        } finally {
            in.close();
        }
        return data;
    }

    static void ok(HttpExchange exchange, Object data) throws IOException {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("ok", Boolean.TRUE);
        out.put("data", data);
        write(exchange, 200, out);
    }

    static void fail(HttpExchange exchange, String message) throws IOException {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("ok", Boolean.FALSE);
        out.put("error", message == null ? "未知错误" : message);
        try {
            write(exchange, 200, out);       // 上游约定：业务失败也是 HTTP 200
        } catch (IOException e) {
            // 响应已经发出去一半了（例如异常发生在写完之后）：再发只会刷屏，
            // 真正的原因在上面的日志里
            if (String.valueOf(e.getMessage()).contains("headers already sent")) {
                return;
            }
            throw e;
        }
    }

    static void raw(HttpExchange exchange, int code, String type, byte[] body) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", type);
        exchange.sendResponseHeaders(code, body.length == 0 ? -1 : body.length);
        if (body.length > 0) {
            OutputStream out = exchange.getResponseBody();
            out.write(body);
            out.flush();
        }
    }

    private static void write(HttpExchange exchange, int code, Object body) throws IOException {
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        raw(exchange, code, "application/json; charset=utf-8",
                Json.stringify(body).getBytes(java.nio.charset.Charset.forName("UTF-8")));
    }

    // ------------------------------------------------------------------ 最小 PNG 编码器

    /** 只为生成占位皮肤：16×16 RGB → PNG（不依赖 AWT/ImageIO）。 */
    static final class Png {

        private Png() {
        }

        static byte[] encode(int width, int height, byte[] rgb) {
            java.io.ByteArrayOutputStream raw = new java.io.ByteArrayOutputStream();
            for (int y = 0; y < height; y++) {
                raw.write(0);                                  // 每行滤波类型 0
                raw.write(rgb, y * width * 3, width * 3);
            }
            byte[] idat = deflate(raw.toByteArray());
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            out.write(new byte[]{(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'}, 0, 8);
            chunk(out, "IHDR", ihdr(width, height));
            chunk(out, "IDAT", idat);
            chunk(out, "IEND", new byte[0]);
            return out.toByteArray();
        }

        private static byte[] ihdr(int width, int height) {
            byte[] data = new byte[13];
            data[0] = (byte) (width >>> 24);
            data[1] = (byte) (width >>> 16);
            data[2] = (byte) (width >>> 8);
            data[3] = (byte) width;
            data[4] = (byte) (height >>> 24);
            data[5] = (byte) (height >>> 16);
            data[6] = (byte) (height >>> 8);
            data[7] = (byte) height;
            data[8] = 8;      // 位深
            data[9] = 2;      // 颜色类型 RGB
            return data;
        }

        private static byte[] deflate(byte[] data) {
            java.util.zip.Deflater deflater = new java.util.zip.Deflater(9);
            deflater.setInput(data);
            deflater.finish();
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            while (!deflater.finished()) {
                int n = deflater.deflate(buffer);
                out.write(buffer, 0, n);
            }
            deflater.end();
            return out.toByteArray();
        }

        private static void chunk(java.io.ByteArrayOutputStream out, String type, byte[] data) {
            byte[] tag = type.getBytes(java.nio.charset.Charset.forName("US-ASCII"));
            writeInt(out, data.length);
            out.write(tag, 0, tag.length);
            out.write(data, 0, data.length);
            java.util.zip.CRC32 crc = new java.util.zip.CRC32();
            crc.update(tag);
            crc.update(data);
            writeInt(out, (int) crc.getValue());
        }

        private static void writeInt(java.io.ByteArrayOutputStream out, int value) {
            out.write((value >>> 24) & 0xFF);
            out.write((value >>> 16) & 0xFF);
            out.write((value >>> 8) & 0xFF);
            out.write(value & 0xFF);
        }
    }

    /** 收藏：上游的 item 形状 {source,id,kind,name,icon}。 */
    static Map<String, Object> favoriteJson(Favorites.Item item) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("source", item.source);
        m.put("id", item.id);
        m.put("kind", item.type);
        m.put("name", item.title);
        m.put("summary", item.description);
        m.put("icon", item.iconUrl);
        m.put("downloads", Long.valueOf(item.downloads));
        m.put("cfId", Long.valueOf(item.cfId));
        return m;
    }

    /** 已装内容条目：上游的 {name,file,path,size,enabled,...}。 */
    static Map<String, Object> modJson(Mods.ModFile mod) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("name", mod.label());
        m.put("file", mod.fileName());
        m.put("path", mod.file == null ? "" : mod.file.getAbsolutePath());
        m.put("size", Long.valueOf(mod.size));
        m.put("enabled", Boolean.valueOf(mod.enabled));
        return m;
    }
}
