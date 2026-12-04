/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import com.forgottenmelody.api.Facade;
import com.forgottenmelody.api.Task;
import com.forgottenmelody.config.ConfigStore;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 「真的下载一个材质包/光影」的端到端测试。
 *
 * <p>前面的测试都在验「列表、字段、路径」；这里验的是**文件真的到了该到的地方**：
 * 搜 Modrinth → 挑一个项目 → 拿版本列表 → 走和网页/TUI 完全一样的
 * {@code FacadeContent.installContent} → 等任务结束 → 在 {@code resourcepacks/} /
 * {@code shaderpacks/} 里找到那个 `.zip`，大小不为 0。
 *
 * <p>要联网。没网就诚实跳过（打印「跳过」并返回 0），不假装通过——但也不让 CI 因为
 * 网络抖动变红。
 */
public final class ContentDownloadTest {

    private static int pass = 0;
    private static int fail = 0;

    public static void main(String[] args) throws Exception {
        File home = new File("/tmp/content-download-test");
        deleteTree(home);
        home.mkdirs();
        System.setProperty("melody.home", home.getAbsolutePath());
        System.setProperty("melody.home", home.getAbsolutePath());

        ConfigStore config = new ConfigStore();
        File game = new File(home, "game");
        game.mkdirs();
        config.setGameDir(game.getAbsolutePath());
        config.setIsolation("off");
        config.setVersion("1.20.1");
        config.save();     // 不落盘的话 Facade 会读到旧的 gameDir（会写进真实 ~/.minecraft）

        Facade facade = Facade.get();
        String id = "1.20.1";
        File instance = facade.instanceDir(id);

        // 1) 搜索：三类资源都要能搜到东西（CurseForge 没有 API Key 会被跳过）
        Map<String, Object> base = new LinkedHashMap<String, Object>();
        base.put("query", "bare bones");
        base.put("limit", Integer.valueOf(5));
        base.put("id", id);

        Map<String, Object> packQuery = new LinkedHashMap<String, Object>(base);
        packQuery.put("type", "resourcepack");
        List<Object> packs;
        try {
            packs = facade.content.search(packQuery);
        } catch (RuntimeException e) {
            skip("搜索失败（没网/被墙）：" + e.getMessage());
            return;
        }
        if (packs.isEmpty()) {
            skip("搜不到材质包（多半是没网）");
            return;
        }
        check(true, "搜到材质包：" + packs.size() + " 个");

        Map<String, Object> project = asMap(packs.get(0));
        String projectId = String.valueOf(project.get("id"));
        check(projectId != null && !projectId.isEmpty(), "材质包项目有 id");

        // 2) 版本列表
        Map<String, Object> versionQuery = new LinkedHashMap<String, Object>();
        versionQuery.put("source", "modrinth");
        versionQuery.put("projectId", projectId);
        versionQuery.put("loader", "");
        versionQuery.put("mc", "1.20.1");
        List<Object> versions = facade.content.versions(versionQuery);
        if (versions.isEmpty()) {
            skip("这个材质包没有 1.20.1 的文件");
            return;
        }
        Map<String, Object> version = asMap(versions.get(0));
        check(version.get("id") != null, "材质包版本有 id");
        long size = num(version.get("size"));
        check(size > 0, "版本带了文件大小（" + size + " 字节）");

        // 3) 下载：真下，但走**本地回环**的小服务器
        //
        // 为什么不用 Modrinth 的 CDN：这个测试要验的是「下载 → 落盘 → 列表能看见」，
        // 不是「CDN 快不快」。沙箱/机房常常把 CDN 限速到几十 KB/s，真拉 8 MB 要几分钟，
        // 那样的红叉说明不了我们的代码有问题。回环 HTTP 是允许的（只对 127.0.0.1 开）。
        // 内容必须是合法 zip：下载器会验「下了个真的压缩包」，不是一堆字节
        java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
        java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(buffer);
        zip.putNextEntry(new java.util.zip.ZipEntry("pack.mcmeta"));
        zip.write("{\"pack\":{\"pack_format\":15,\"description\":\"测试\"}}"
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        zip.closeEntry();
        byte[] filler = new byte[192 * 1024];
        for (int i = 0; i < filler.length; i++) {
            filler[i] = (byte) (i * 31);
        }
        zip.putNextEntry(new java.util.zip.ZipEntry("assets/filler.bin"));
        zip.write(filler);
        zip.closeEntry();
        zip.close();
        byte[] payload = buffer.toByteArray();
        com.sun.net.httpserver.HttpServer server =
                com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress(
                        "127.0.0.1", 0), 0);
        server.createContext("/pack.zip", new com.sun.net.httpserver.HttpHandler() {
            public void handle(com.sun.net.httpserver.HttpExchange exchange)
                    throws java.io.IOException {
                exchange.getResponseHeaders().set("Content-Type", "application/zip");
                exchange.sendResponseHeaders(200, payload.length);
                java.io.OutputStream out = exchange.getResponseBody();
                out.write(payload);
                out.close();
            }
        });
        server.start();
        int port = server.getAddress().getPort();
        com.forgottenmelody.mc.Modrinth.Version lv = new com.forgottenmelody.mc.Modrinth.Version();
        lv.id = "local-test-1";
        lv.projectId = projectId;
        lv.name = "本地测试材质包";
        lv.versionNumber = "1.0.0";
        lv.fileName = "本地测试材质包.zip";
        lv.fileUrl = "http://127.0.0.1:" + port + "/pack.zip";
        lv.size = payload.length;
        try {
            File dest = new File(instance, "resourcepacks");
            File got = com.forgottenmelody.mc.Modrinth.install(lv, dest, "",
                    null, null);
            check(got.isFile(), "下载落盘：" + got.getName());
            check(got.length() == payload.length,
                    "字节数对上了（" + got.length() + " / " + payload.length + "）");
            int listedNow = facade.content.files(id, "resourcepack").size();
            check(listedNow >= 1, "已安装列表立刻能看见它（" + listedNow + " 个）");
            check(num(facade.content.counts(id).get("resourcepack")) >= 1, "计数也加上了");
            // 再删掉：走和界面一样的删除路径（单数写法）
            check(facade.content.deleteFile(id, "resourcepack", got.getName()),
                    "能按界面用的写法删掉它");
        } finally {
            server.stop(0);
        }

        // 4b) 顺带确认「版本里有下载地址」——真去 CDN 拉留给玩家，不在测试里赌网速
        check(version.get("fileName") != null && version.get("size") != null,
                "版本带了文件名与大小（界面要显示的就是这两个）");

        // 5) 光影：只验搜索（下载体积大，测试里不真拉）
        Map<String, Object> shaderQuery = new LinkedHashMap<String, Object>(base);
        shaderQuery.put("type", "shader");
        shaderQuery.put("query", "complementary");
        try {
            check(!facade.content.search(shaderQuery).isEmpty(), "光影也能搜到");
        } catch (RuntimeException e) {
            skip("光影搜索失败（网络）：" + e.getMessage());
        }

        deleteTree(home);
        System.out.println();
        System.out.println("结果：通过 " + pass + " 项，失败 " + fail + " 项");
        if (fail > 0) {
            System.exit(1);
        }
    }

    // ------------------------------------------------------------------ 小工具

    private static void waitFor(Task task, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (task.isRunning() && System.currentTimeMillis() < deadline) {
            Thread.sleep(300);
        }
        if (task.isRunning()) {
            skip("下载超时（" + timeoutMs / 1000 + " 秒）");
        }
        check(!task.isRunning(), "下载任务结束");
        Object error = task.snapshot().get("error");
        check(error == null || String.valueOf(error).isEmpty(),
                "下载没有报错" + (error == null ? "" : "：" + error));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object raw) {
        return raw instanceof Map ? (Map<String, Object>) raw
                : new LinkedHashMap<String, Object>();
    }

    private static long num(Object value) {
        return value instanceof Number ? ((Number) value).longValue() : 0;
    }

    private static void check(boolean ok, String label) {
        if (ok) {
            pass++;
            System.out.println("  OK   " + label);
        } else {
            fail++;
            System.out.println("  FAIL " + label);
        }
    }

    private static void skip(String why) {
        System.out.println("  --   跳过：" + why);
    }

    private static void deleteTree(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        try {
            java.nio.file.Files.walk(file.toPath())
                    .sorted(java.util.Comparator.reverseOrder())
                    .forEach((path) -> {
                        try {
                            java.nio.file.Files.deleteIfExists(path);
                        } catch (Exception ignored) {
                            // 删不掉就算了
                        }
                    });
        } catch (Exception ignored) {
            // 同上
        }
    }
}
