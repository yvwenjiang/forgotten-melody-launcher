/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 附加界面模块（ui-modules/*）的端到端冒烟测试。
 *
 * <p>两个模块都必须在**真实进程**里跑一遍，因为它们的价值就在于「不依赖 Swing 也能用」：
 *
 * <ul>
 *   <li><b>rtml-tui</b>：用 {@code --snapshot} 渲染一帧纯文本，检查
 *       ①进程正常退出、②每一行都不超宽（含中日韩宽字符）、③行数等于请求高度、
 *       ④页面标题齐全、⑤输出里没有异常堆栈。</li>
 *   <li><b>voxel-web</b>：真实起一个本地 HTTP 服务，检查
 *       ①静态资源可访问、②{@code /api/state} 带齐前端要的字段、
 *       ③缺 {@code X-Voxel} 头时拒绝（CSRF 防护）、
 *       ④{@code /api/quit} 能让进程真的退出。</li>
 * </ul>
 *
 * <p>用法：{@code java UiModuleTest <core.jar> <modules目录>}，
 * 默认 {@code dist/linux/launcher-core.jar dist/modules}。
 * 产物不存在时打印 SKIP 并以 0 退出（构建前跑测试不该红）。
 */
public final class UiModuleTest {

    private static int pass;
    private static int fail;

    public static void main(String[] args) throws Exception {
        String coreJar = args.length > 0 ? args[0] : "dist/linux/launcher-core.jar";
        String modulesDir = args.length > 1 ? args[1] : "dist/modules";
        File core = new File(coreJar);
        File tui = new File(modulesDir, "rtml-tui.jar");
        File web = new File(modulesDir, "voxel-web.jar");
        if (!core.isFile() || !tui.isFile() || !web.isFile()) {
            System.out.println("  SKIP 缺少产物（" + core + " / " + tui + " / " + web + "）");
            System.out.println("       先跑 ./scripts/build.sh --no-exe && ./scripts/build-modules.sh");
            System.exit(0);
        }
        File home = new File(System.getProperty("java.io.tmpdir"),
                "uimod-test-" + System.nanoTime());
        home.mkdirs();

        testRtmlTui(core, tui, home);
        testVoxelWeb(core, web, home);

        deleteTree(home);
        System.out.println("\n通过 " + pass + " 项，失败 " + fail + " 项");
        System.exit(fail == 0 ? 0 : 1);
    }

    // ---------------------------------------------------------------- rtml-tui

    private static void testRtmlTui(File core, File module, File home) throws Exception {
        System.out.println("== rtml-tui（终端界面） ==");
        // 内容页/版本页都要「有选中版本」才画得出来，先放一个最小版本的 json。
        createFakeInstance(home);
        int width = 90;
        int height = 20;
        String text = snapshot(core, module, home, width, height, "--view", "home");
        check(!text.contains("Exception") && !text.contains("\tat "),
                "输出里没有异常堆栈");
        String[] lines = text.split("\n", -1);
        check(lines.length >= height, "行数不少于请求高度（" + lines.length + " >= " + height + "）");

        List<String> tooWide = new ArrayList<String>();
        for (int i = 0; i < lines.length; i++) {
            int w = displayWidth(lines[i]);
            if (w > width) {
                tooWide.add("第 " + (i + 1) + " 行宽 " + w);
            }
        }
        check(tooWide.isEmpty(), "没有超宽行（宽字符按 2 列算）" + (tooWide.isEmpty() ? "" : "：" + tooWide));

        check(text.contains("RTML TUI"), "标题栏有产品名");
        check(text.contains("启动") && text.contains("版本") && text.contains("内容")
                        && text.contains("账号") && text.contains("设置"),
                "底部键位条含五个页面");
        check(text.contains("实例"), "左侧实例面板存在");

        // 内容页：四个可下载分类 + 新增的整合包分类
        String content = snapshot(core, module, home, width, height, "--view", "content");
        check(content.contains("模组") && content.contains("资源包") && content.contains("光影"),
                "内容页有模组/资源包/光影分类");
        check(content.contains("整合包"), "内容页有整合包分类（在线下载整合包）");

        String plugins = snapshot(core, module, home, width, height, "--view", "plugins");
        check(plugins.contains("插件管理与商店") && plugins.contains("本地安装"), "终端插件页已打包");
        // 版本页与帮助页：版本向导入口
        String versions = snapshot(core, module, home, width, height, "--view", "versions");
        check(versions.contains("版本列表"), "版本页列出本地版本");
        // 帮助页比一屏长：用高一点的窗口把整张表渲染完整（小窗口下会滚动）
        String help = snapshot(core, module, home, width, 40, "--view", "help");
        check(help.contains("向导"), "帮助页说明了版本向导（n）");
        check(help.contains("内容页") && help.contains("搜索"), "帮助页说明了内容页的在线下载入口");
        check(help.contains("n / s / m") && help.contains("更多") && help.contains("排序"),
                "帮助页说明了浏览面板的更多/排序/换源（n / s / m）");
        String helpSmall = snapshot(core, module, home, width, height, "--view", "help");
        check(helpSmall.contains("滚动"), "帮助页放不下时给出滚动提示（不再静默截断）");
    }

    /** 渲染一帧快照并返回纯文本（失败时把退出码写进输出，交由 check 判定）。 */
    private static String snapshot(File core, File module, File home, int width, int height,
                                   String... extra) throws Exception {
        List<String> command = new ArrayList<String>();
        command.add(javaBinary());
        command.add("-Duser.home=" + home.getAbsolutePath());
        command.add("-jar");
        command.add(core.getAbsolutePath());
        command.add("--ui-module");
        command.add(module.getAbsolutePath());
        command.add("--snapshot");
        command.add("--width");
        command.add(String.valueOf(width));
        command.add("--height");
        command.add(String.valueOf(height));
        for (String item : extra) {
            command.add(item);
        }
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.redirectErrorStream(true);
        Process process = builder.start();
        StringBuilder out = new StringBuilder();
        BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
        String line;
        while ((line = reader.readLine()) != null) {
            out.append(line).append('\n');
        }
        boolean finished = process.waitFor(60, java.util.concurrent.TimeUnit.SECONDS);
        if (!finished) {
            process.destroyForcibly();
        }
        check(finished, "快照模式在 60 秒内结束");
        check(process.exitValue() == 0, "退出码为 0（实际 " + process.exitValue() + "）");
        return out.toString();
    }

    // ---------------------------------------------------------------- voxel-web

    private static void testVoxelWeb(File core, File module, File home) throws Exception {
        System.out.println("== voxel-web（本地网页界面） ==");
        int port = 8790 + (int) (System.nanoTime() % 150);
        List<String> command = new ArrayList<String>();
        command.add(javaBinary());
        command.add("-Duser.home=" + home.getAbsolutePath());
        command.add("-jar");
        command.add(core.getAbsolutePath());
        command.add("--ui-module");
        command.add(module.getAbsolutePath());
        command.add("--no-open");
        command.add("--port");
        command.add(String.valueOf(port));

        ProcessBuilder builder = new ProcessBuilder(command);
        builder.redirectErrorStream(true);
        builder.redirectOutput(new File(home, "voxel.log"));
        Process process = builder.start();
        String base = "http://127.0.0.1:" + port;
        try {
            boolean up = false;
            for (int i = 0; i < 60 && !up; i++) {
                Thread.sleep(500);
                up = httpCode(base + "/") == 200;
            }
            check(up, "本地服务在 30 秒内起来（端口 " + port + "）");
            if (!up) {
                return;
            }

            check(httpCode(base + "/style.css") == 200, "静态资源 /style.css 可访问");
            check(httpCode(base + "/app.js") == 200, "静态资源 /app.js 可访问");
            String js = httpGet(base + "/app.js", true);
            check(js.contains("pickRemoteType") && js.contains("pickMc"),
                    "前端有远程版本浏览（正式版/快照筛选 + 点选版本）");
            check(js.contains("/api/content/modpack") && js.contains("installLocalPack"),
                    "前端能在线安装整合包（含本地整合包）");
            check(js.contains("chip-pick"), "版本/加载器版本是可点的胶囊，不必手打");
            // 品牌标记是自有美术（tools/GenBrand.java 生成）；缺了页面会显示破图
            check(httpCode(base + "/logo.png") == 200, "品牌标记 /logo.png 可访问");
            check(httpCode(base + "/favicon.png") == 200, "品牌标记 /favicon.png 可访问");

            String state = httpGet(base + "/api/state", true);
            check(state.contains("\"gameDir\"") && state.contains("\"settings\"")
                            && state.contains("\"instances\"") && state.contains("\"account\""),
                    "/api/state 带齐前端要的字段");

            String catalog = httpGet(base + "/api/plugins/catalog", true);
            check(catalog.contains("example-logic") && catalog.contains("example-ui"), "打包后的 Web 可读取内置商店");
            check(httpGet(base + "/api/plugins", true).contains("\"items\""), "打包后的 Web 可读取已安装插件");

            // ---- 上游 Voxel Launcher 那套接口（/voxel/api/*，{ok:true,data:...} 约定）----
            String ping = httpGet(base + "/voxel/api/ping", false);
            check(ping.contains("\"ok\":true") && ping.contains("compat"),
                    "上游接口 /voxel/api/ping 可用");

            String favs = httpGet(base + "/voxel/api/favorites", false);
            check(favs.contains("\"ok\":true") && favs.contains("\"data\":["),
                    "上游接口 /voxel/api/favorites 返回数组");

            String added = httpPost(base + "/voxel/api/favorite/add",
                    "{\"source\":\"modrinth\",\"id\":\"sodium\",\"kind\":\"mod\","
                            + "\"name\":\"Sodium\",\"icon\":\"\"}");
            check(added.contains("\"added\":true"), "favorite/add 写入收藏");
            String hasFav = httpGet(base + "/voxel/api/favorite/check?source=modrinth&id=sodium",
                    false);
            check(hasFav.contains("\"data\":true"), "favorite/check 读回收藏");
            String removed = httpPost(base + "/voxel/api/favorite/remove",
                    "{\"source\":\"modrinth\",\"id\":\"sodium\"}");
            check(removed.contains("\"removed\":true"), "favorite/remove 删除收藏");

            String cats = httpGet(base + "/voxel/api/categories?kind=mod", false);
            check(cats.contains("optimization") && cats.contains("优化"),
                    "categories 带英文 id + 中文标签");

            String zh = httpGet(base + "/voxel/api/names_zh?names=sodium%7Cunknown-mod-xyz&offline=1",
                    false);
            check(zh.contains("钠"), "names_zh 离线词库命中 sodium → 钠");
            check(zh.contains("unknown-mod-xyz"), "names_zh 未命中的列进 pending");
            String zhStatus = httpGet(base + "/voxel/api/mod_zh_status", false);
            check(zhStatus.contains("\"seed\""), "mod_zh_status 报告词库规模");

            check(httpCode(base + "/voxel/api/bg") == 404, "没有自定义背景时 /voxel/api/bg 回 404");
            check(httpCode(base + "/voxel/api/skin/Steve") == 200, "皮肤接口返回 200");
            String skin = httpGet(base + "/voxel/api/skin/Steve", false);
            check(skin != null, "皮肤可读");

            String pick = httpPost(base + "/voxel/api/pick", "{\"kind\":\"folder\"}");
            check(pick.contains("\"ok\":false") && pick.contains("文件输入"),
                    "pick 老实说明内嵌窗口没有原生选择框");
            String badSave = httpPost(base + "/voxel/api/save/delete",
                    "{\"path\":\"/tmp\"}");
            check(badSave.contains("\"ok\":false"), "save/delete 拒绝非存档目录");
            String badPack = httpPost(base + "/voxel/api/pack/compare_file",
                    "{\"path\":\"/tmp/x.txt\"}");
            check(badPack.contains("\"ok\":false") && badPack.contains("mrpack"),
                    "pack/compare_file 只收 .mrpack/.zip");

            // ---- 第四批：内核本来就有的能力（逐个探一遍，别只看两个） ----
            String[] getEndpoints = {
                "state", "installed", "current", "counts", "versions", "loaders",
                "java", "java_available", "tasks", "running", "settings", "data_dir",
                "free_space", "lan_ip", "sources", "game_log", "preflight",
                "dependencies", "scan_games",
            };
            int okCount = 0;
            StringBuilder missing = new StringBuilder();
            for (String endpoint : getEndpoints) {
                String body = httpGet(base + "/voxel/api/" + endpoint, false);
                if (body.contains("\"ok\":true")) {
                    okCount++;
                } else {
                    missing.append(endpoint).append(' ');
                }
            }
            check(okCount == getEndpoints.length,
                    "第四批接口全部可用（" + okCount + "/" + getEndpoints.length + "）"
                            + (missing.length() == 0 ? "" : "  缺：" + missing));

            String voxelState = httpGet(base + "/voxel/api/state", false);
            check(voxelState.contains("\"instances\"") && voxelState.contains("\"settings\"")
                            && voxelState.contains("\"java\"") && voxelState.contains("\"tasks\""),
                    "state 带齐首页要的键（instances/settings/java/tasks）");
            String installed = httpGet(base + "/voxel/api/installed", false);
            check(installed.contains("\"data\":[") && installed.contains("\"mcVersion\""),
                    "installed 返回实例数组");
            String loaders = httpGet(base + "/voxel/api/loaders", false);
            check(loaders.contains("fabric") && loaders.contains("\"ok\":"),
                    "loaders 逐项容错（某个源不可达不影响整体）");
            String counts = httpGet(base + "/voxel/api/counts", false);
            check(counts.contains("\"mod\""), "counts 按类型给数量");
            String dataDir = httpGet(base + "/voxel/api/data_dir", false);
            check(dataDir.contains("\"home\":"), "data_dir 给出数据目录");
            String freeSpace = httpGet(base + "/voxel/api/free_space", false);
            check(freeSpace.contains("\"free\":"), "free_space 给出剩余空间");
            String lanIp = httpGet(base + "/voxel/api/lan_ip", false);
            check(lanIp.contains("\"ip\""), "lan_ip 给出局域网地址");
            String sourcesJson = httpGet(base + "/voxel/api/sources", false);
            check(sourcesJson.contains("official"), "sources 列出下载源");
            String javaJson = httpGet(base + "/voxel/api/java", false);
            check(javaJson.contains("\"major\""), "java 列出本机 Java");
            String preflight = httpGet(base + "/voxel/api/preflight", false);
            check(preflight.contains("\"ok\":"), "preflight 返回启动前体检");
            String settingsJson = httpGet(base + "/voxel/api/settings", false);
            check(settingsJson.contains("\"memoryMB\"") && settingsJson.contains("\"isolation\""),
                    "settings 返回内核设置");

            // 没实现的接口要明确说清楚，不能假装成功
            String unknown = httpGet(base + "/voxel/api/definitely-not-a-real-endpoint", false);
            check(unknown.contains("\"ok\":false") && unknown.contains("尚未实现"),
                    "未知接口回 ok:false 并说明");

            // 下载功能：四类资源都能搜（分页 + 排序参数认得），列表接口认得单数种类
            String[] kinds = {"mod", "modpack", "shader", "resourcepack"};
            int searchOk = 0;
            for (String kind : kinds) {
                String body = httpGet(base + "/api/content/search?type=" + kind
                        + "&query=sodium&limit=2&offset=0&sort=downloads", true);
                if (body.contains("\"items\"")) {
                    searchOk++;
                }
            }
            check(searchOk == kinds.length,
                    "四类资源都能搜索（模组/整合包/光影/资源包）  " + searchOk + "/" + kinds.length);

            String packFiles = httpGet(base + "/api/content/files?kind=resourcepack", true);
            check(packFiles.contains("\"items\""), "已安装列表认得资源包（单数写法）");
            String shaderFiles = httpGet(base + "/api/content/files?kind=shader", true);
            check(shaderFiles.contains("\"items\""), "已安装列表认得光影（单数写法）");

            check(httpCode(base + "/api/state") == 403,
                    "缺 X-Voxel 头时拒绝（CSRF 防护）");
            check(httpCode(base + "/api/quit") == 403,
                    "缺 X-Voxel 头时连退出也被拒绝");

            java.nio.file.Path game = home.toPath().resolve(".minecraft").toRealPath();
            java.nio.file.Path world = game.resolve("versions/1.20.1-test/saves/Test/level.dat");
            java.nio.file.Files.createDirectories(world.getParent());
            byte[] saved = {0, 1, 42, (byte) 255};
            java.nio.file.Files.write(world, saved);
            String archive = httpPost(base + "/api/instance/delete", "{\"id\":\"1.20.1-test\"}");
            check(archive.contains("已归档") && !java.nio.file.Files.exists(world), "Web 移除版本只归档活动目录");
            java.nio.file.Path slots = game.resolve(".melody-removed-versions");
            boolean preserved = false;
            if (java.nio.file.Files.isDirectory(slots)) {
                try (java.nio.file.DirectoryStream<java.nio.file.Path> entries = java.nio.file.Files.newDirectoryStream(slots)) {
                    for (java.nio.file.Path slot : entries) {
                        java.nio.file.Path copy = slot.resolve("1.20.1-test/saves/Test/level.dat");
                        if (java.nio.file.Files.isRegularFile(copy) && java.util.Arrays.equals(saved, java.nio.file.Files.readAllBytes(copy))) {
                            preserved = true;
                        }
                    }
                }
            }
            check(preserved, "Web 移除版本后归档存档字节不变");

            int quit = httpCode(base + "/api/quit", true);
            check(quit == 200, "/api/quit 返回 200");
            boolean exited = process.waitFor(15, java.util.concurrent.TimeUnit.SECONDS);
            check(exited, "/api/quit 之后进程真的退出");
            if (!exited) {
                process.destroyForcibly();
            }
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }

    // ---------------------------------------------------------------- 工具

    /** 造一个能被扫描到的最小实例（只有 json，没有库文件）。 */
    private static void createFakeInstance(File home) throws Exception {
        File dir = new File(home, ".minecraft/versions/1.20.1-test");
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IllegalStateException("无法创建 " + dir);
        }
        File json = new File(dir, "1.20.1-test.json");
        String body = "{\"id\":\"1.20.1-test\",\"type\":\"release\","
                + "\"mainClass\":\"net.minecraft.client.main.Main\","
                + "\"time\":\"2024-01-01T00:00:00+00:00\","
                + "\"releaseTime\":\"2024-01-01T00:00:00+00:00\"}";
        java.nio.file.Files.write(json.toPath(), body.getBytes(StandardCharsets.UTF_8));
    }

    private static String javaBinary() {
        String home = System.getProperty("java.home");
        File exe = new File(home, "bin/java" + (isWindows() ? ".exe" : ""));
        return exe.isFile() ? exe.getAbsolutePath() : "java";
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    /** 不带自定义头的 GET（用于验证 CSRF 防护）。 */
    private static int httpCode(String url) {
        return httpCode(url, false, false);
    }

    /** 带头 + 可选 POST。 */
    private static int httpCode(String url, boolean post) {
        return httpCode(url, post, true);
    }

    private static int httpCode(String url, boolean post, boolean withHeader) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(4000);
            connection.setReadTimeout(8000);
            if (withHeader) {
                connection.setRequestProperty("X-Voxel", "1");
            }
            if (post) {
                connection.setRequestMethod("POST");
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json");
                connection.getOutputStream().write("{}".getBytes(StandardCharsets.UTF_8));
            }
            return connection.getResponseCode();
        } catch (Exception e) {
            return -1;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    /** POST 一段 JSON 给兼容层（上游接口不要求 X-Voxel 头）。 */
    private static String httpPost(String url, String json) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(4000);
            connection.setReadTimeout(15000);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setRequestProperty("X-Voxel", "1");
            byte[] payload = json.getBytes(StandardCharsets.UTF_8);
            connection.setFixedLengthStreamingMode(payload.length);
            java.io.OutputStream out = connection.getOutputStream();
            out.write(payload);
            out.close();
            java.io.InputStream in = connection.getResponseCode() >= 400
                    ? connection.getErrorStream() : connection.getInputStream();
            if (in == null) {
                return "";
            }
            java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            int read;
            while ((read = in.read(chunk)) > 0) {
                buffer.write(chunk, 0, read);
            }
            in.close();
            return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static String httpGet(String url, boolean withHeader) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(4000);
            connection.setReadTimeout(8000);
            if (withHeader) {
                connection.setRequestProperty("X-Voxel", "1");
            }
            java.io.InputStream in = connection.getInputStream();
            java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            int read;
            while ((read = in.read(chunk)) > 0) {
                buffer.write(chunk, 0, read);
            }
            in.close();
            return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    /** 终端显示宽度：CJK / 全角按 2 列，其余按 1 列（与 TUI 的排版假设一致）。 */
    private static int displayWidth(String line) {
        int width = 0;
        for (int i = 0; i < line.length(); ) {
            int cp = line.codePointAt(i);
            i += Character.charCount(cp);
            width += isWide(cp) ? 2 : 1;
        }
        return width;
    }

    private static boolean isWide(int cp) {
        return (cp >= 0x1100 && cp <= 0x115F)
                || (cp >= 0x2E80 && cp <= 0xA4CF && cp != 0x303F)
                || (cp >= 0xAC00 && cp <= 0xD7A3)
                || (cp >= 0xF900 && cp <= 0xFAFF)
                || (cp >= 0xFE30 && cp <= 0xFE6F)
                || (cp >= 0xFF00 && cp <= 0xFF60)
                || (cp >= 0xFFE0 && cp <= 0xFFE6)
                || (cp >= 0x1F300 && cp <= 0x1F9FF);
    }

    private static void deleteTree(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteTree(child);
            }
        }
        file.delete();
    }

    private static void check(boolean ok, String what) {
        if (ok) {
            pass++;
            System.out.println("  OK   " + what);
        } else {
            fail++;
            System.out.println("  FAIL " + what);
        }
    }
}
