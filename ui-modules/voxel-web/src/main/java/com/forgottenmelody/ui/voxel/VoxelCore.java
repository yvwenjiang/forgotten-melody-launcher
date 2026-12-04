/*
 * SPDX-License-Identifier: MIT
 * Copyright (C) 2025 yvwenjiang 及贡献者
 * Copyright (c) 2026 FlashyBow2077（Voxel Launcher 原作者）
 *
 * 本文件属于「网页界面」部分，以MIT发布，全文见 LICENSES/MIT.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

/*
 * voxel-web —— 第四批：内核已经有的那些接口（状态、实例、账号、Java、启动、模组）。
 */
package com.forgottenmelody.ui.voxel;

import com.forgottenmelody.api.Facade;
import com.forgottenmelody.api.Task;
import com.forgottenmelody.auth.Account;
import com.forgottenmelody.mc.DownloadSource;
import com.forgottenmelody.mc.DownloadSources;
import com.forgottenmelody.mc.JavaRuntime;
import com.forgottenmelody.mc.Modpack;
import com.forgottenmelody.mc.Paths;
import com.forgottenmelody.util.Json;
import com.forgottenmelody.util.Platform;
import com.sun.net.httpserver.HttpExchange;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 上游网页界面里「内核本来就有能力」的那批接口。
 *
 * <p>这一批没有新数据源，全是在 {@link Facade} 上做一次字段对齐：上游用
 * {@code {ok:true,data:...}}，我们的内核对象字段名不同。所以这里只做**翻译**，
 * 不做业务——业务逻辑改内核一处就够，别在两处各写一半。
 */
final class VoxelCore {

    private VoxelCore() {
    }

    // ------------------------------------------------------------------ GET

    static boolean get(HttpExchange exchange, String ep, Map<String, String> query)
            throws IOException {
        if ("state".equals(ep)) {
            VoxelCompat.ok(exchange, state());
            return true;
        }
        if ("installed".equals(ep)) {
            VoxelCompat.ok(exchange, instances());
            return true;
        }
        if ("current".equals(ep)) {
            VoxelCompat.ok(exchange, current());
            return true;
        }
        if ("counts".equals(ep)) {
            VoxelCompat.ok(exchange, counts(value(query, "instanceId", "")));
            return true;
        }
        if ("versions".equals(ep)) {
            VoxelCompat.ok(exchange, releases("1".equals(query.get("snapshots"))
                    || "true".equals(query.get("snapshots"))));
            return true;
        }
        if ("loaders".equals(ep)) {
            VoxelCompat.ok(exchange, loaders());
            return true;
        }
        if ("loader_versions".equals(ep)) {
            VoxelCompat.ok(exchange, loaderVersions(value(query, "type", "fabric"),
                    value(query, "mc", "")));
            return true;
        }
        if ("java".equals(ep)) {
            VoxelCompat.ok(exchange, javaList(true));
            return true;
        }
        if ("java_available".equals(ep)) {
            VoxelCompat.ok(exchange, javaAvailable());
            return true;
        }
        if ("tasks".equals(ep)) {
            VoxelCompat.ok(exchange, tasks());
            return true;
        }
        if ("running".equals(ep)) {
            VoxelCompat.ok(exchange, running());
            return true;
        }
        if ("settings".equals(ep)) {
            VoxelCompat.ok(exchange, Facade.get().settings());
            return true;
        }
        if ("instance_dir".equals(ep)) {
            VoxelCompat.ok(exchange, instanceDir(value(query, "instanceId", "")));
            return true;
        }
        if ("data_dir".equals(ep)) {
            File root = Paths.root();
            Map<String, Object> out = new LinkedHashMap<String, Object>();
            out.put("home", root.getAbsolutePath());
            out.put("gameDir", Facade.get().gameDir().getAbsolutePath());
            out.put("instances", Paths.instances().getAbsolutePath());
            out.put("logs", Paths.logs().getAbsolutePath());
            out.put("cache", Paths.cache().getAbsolutePath());
            VoxelCompat.ok(exchange, out);
            return true;
        }
        if ("free_space".equals(ep)) {
            File target = Paths.root();
            Map<String, Object> out = new LinkedHashMap<String, Object>();
            out.put("path", target.getAbsolutePath());
            out.put("free", Long.valueOf(target.getUsableSpace()));
            out.put("total", Long.valueOf(target.getTotalSpace()));
            out.put("usable", Long.valueOf(target.getUsableSpace()));
            VoxelCompat.ok(exchange, out);
            return true;
        }
        if ("lan_ip".equals(ep)) {
            VoxelCompat.ok(exchange, lanIp());
            return true;
        }
        if ("sources".equals(ep)) {
            VoxelCompat.ok(exchange, sources());
            return true;
        }
        if ("game_log".equals(ep)) {
            VoxelCompat.ok(exchange, gameLog());
            return true;
        }
        if ("preflight".equals(ep)) {
            VoxelCompat.ok(exchange, preflight(value(query, "instanceId", "")));
            return true;
        }
        if ("dependencies".equals(ep)) {
            VoxelCompat.ok(exchange, dependencies(value(query, "instanceId", "")));
            return true;
        }
        if ("pack_peek".equals(ep)) {
            VoxelCompat.ok(exchange, packPeek(value(query, "path", "")));
            return true;
        }
        if ("scan_games".equals(ep) || "scan_folder".equals(ep)) {
            VoxelCompat.ok(exchange, foreignInstances(value(query, "dir", "")));
            return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ POST

    static boolean post(HttpExchange exchange, String ep, Map<String, Object> body)
            throws IOException {
        if ("set_current".equals(ep)) {
            String id = Json.str(body.get("id"), Json.str(body.get("instanceId"), ""));
            Facade.get().select(id);
            VoxelCompat.ok(exchange, current());
            return true;
        }
        if ("settings".equals(ep)) {
            Facade.get().saveSettings(body);
            VoxelCompat.ok(exchange, Facade.get().settings());
            return true;
        }
        if ("launch".equals(ep)) {
            String id = Json.str(body.get("id"), Json.str(body.get("instanceId"), ""));
            boolean force = Json.bool(body.get("force"), false);
            Map<String, Object> check = Facade.get().checkLaunch(
                    id.isEmpty() ? Facade.get().selectedId() : id);
            Object blocked = check.get("blocked");
            if (Boolean.TRUE.equals(blocked) && !force) {
                // 上游也一样：先把问题摆出来，玩家点「仍然启动」才强来
                VoxelCompat.ok(exchange, check);
                return true;
            }
            Facade.get().launch(id.isEmpty() ? null : id, force);
            VoxelCompat.ok(exchange, running());
            return true;
        }
        if ("stop".equals(ep)) {
            Facade.get().stop();
            VoxelCompat.ok(exchange, running());
            return true;
        }
        if ("instance/delete".equals(ep)) {
            String id = Json.str(body.get("id"), Json.str(body.get("instanceId"), ""));
            VoxelCompat.ok(exchange, map("deleted", Boolean.valueOf(
                    Facade.get().install.deleteVersion(id))));
            return true;
        }
        if ("instance/update".equals(ep)) {
            String id = Json.str(body.get("id"), Json.str(body.get("instanceId"), ""));
            Facade.get().saveInstanceSettings(id, body);
            VoxelCompat.ok(exchange, Facade.get().instanceSettings(id));
            return true;
        }
        if ("account/ms/start".equals(ep)) {
            Facade.get().startMicrosoftLogin();
            VoxelCompat.ok(exchange, Facade.get().microsoftStatus());
            return true;
        }
        if ("account/ms/poll".equals(ep)) {
            VoxelCompat.ok(exchange, Facade.get().microsoftStatus());
            return true;
        }
        if ("account/offline".equals(ep)) {
            String name = Json.str(body.get("name"), Json.str(body.get("username"), ""));
            Account account = Facade.get().addOffline(name);
            VoxelCompat.ok(exchange, Facade.accountJson(account));
            return true;
        }
        if ("account/remove".equals(ep)) {
            boolean removed = Facade.get().removeAccount(Json.str(body.get("type"), "offline"),
                    Json.str(body.get("name"), ""));
            VoxelCompat.ok(exchange, map("removed", Boolean.valueOf(removed),
                    "accounts", Facade.get().accountsJson()));
            return true;
        }
        if ("account/switch".equals(ep)) {
            boolean switched = Facade.get().selectAccount(Json.str(body.get("type"), "offline"),
                    Json.str(body.get("name"), ""));
            VoxelCompat.ok(exchange, map("switched", Boolean.valueOf(switched),
                    "account", Facade.accountJson(Facade.get().selectedAccount())));
            return true;
        }
        if ("account/rename".equals(ep) || "account/refresh".equals(ep)) {
            // 离线账号改名＝换一个 UUID，存档里的玩家数据会整体对不上；刷令牌要先有账号类型
            // 对应的一套逻辑（微软/外置），内核目前只在登录时刷。这两条老实说明，不假装成功。
            VoxelCompat.ok(exchange, map("ok", Boolean.FALSE,
                    "reason", "account/rename".equals(ep)
                            ? "离线账号改名会换 UUID，存档里的玩家数据会对不上：请新增账号再切换"
                            : "令牌在登录/启动时会自动刷新，这里不需要手动刷"));
            return true;
        }
        if ("java_scan".equals(ep)) {
            JavaRuntime.clearCache();
            VoxelCompat.ok(exchange, javaList(true));
            return true;
        }
        if ("java_add".equals(ep)) {
            String path = Json.str(body.get("path"), "");
            JavaRuntime runtime = JavaRuntime.probe(path);
            if (runtime == null || runtime.major <= 0) {
                VoxelCompat.ok(exchange, map("ok", Boolean.FALSE,
                        "reason", "这个路径不是可用的 Java：" + path));
                return true;
            }
            Map<String, Object> settings = new LinkedHashMap<String, Object>();
            settings.put("javaPath", runtime.path);
            Facade.get().saveSettings(settings);
            VoxelCompat.ok(exchange, javaList(false));
            return true;
        }
        if ("java_download".equals(ep)) {
            int major = (int) Json.num(body.get("major"), 17);
            VoxelCompat.ok(exchange, taskJson(Facade.get().downloadJava(major)));
            return true;
        }
        if ("java_remove".equals(ep)) {
            int major = (int) Json.num(body.get("major"), 17);
            VoxelCompat.ok(exchange, taskJson(Facade.get().deleteJava(major)));
            return true;
        }
        if ("mod/toggle".equals(ep)) {
            String id = Json.str(body.get("instanceId"), Facade.get().selectedId());
            String file = Json.str(body.get("file"), Json.str(body.get("name"), ""));
            boolean enabled = Facade.get().content.toggleMod(id, file);
            VoxelCompat.ok(exchange, map("file", file, "enabled", Boolean.valueOf(enabled)));
            return true;
        }
        if ("mod/bulk_toggle".equals(ep)) {
            String id = Json.str(body.get("instanceId"), Facade.get().selectedId());
            boolean enable = Json.bool(body.get("enable"), true);
            List<Object> files = Json.list(body.get("files"));
            int changed = 0;
            for (Object raw : files == null ? new ArrayList<Object>() : files) {
                String file = String.valueOf(raw);
                boolean now = Facade.get().content.toggleMod(id, file);
                if (now != enable) {
                    now = Facade.get().content.toggleMod(id, file);   // 再翻一次回到目标状态
                }
                if (now == enable) {
                    changed++;
                }
            }
            VoxelCompat.ok(exchange, map("changed", Integer.valueOf(changed),
                    "enable", Boolean.valueOf(enable)));
            return true;
        }
        if ("mod/delete".equals(ep)) {
            String id = Json.str(body.get("instanceId"), Facade.get().selectedId());
            String file = Json.str(body.get("file"), Json.str(body.get("name"), ""));
            VoxelCompat.ok(exchange, map("deleted",
                    Boolean.valueOf(Facade.get().content.deleteMod(id, file))));
            return true;
        }
        if ("open_folder".equals(ep)) {
            String what = Json.str(body.get("what"), "instance");
            String id = Json.str(body.get("instanceId"), Facade.get().selectedId());
            VoxelCompat.ok(exchange, map("result", Facade.get().open(what, id)));
            return true;
        }
        if ("open_url".equals(ep)) {
            String url = Json.str(body.get("url"), "");
            if (!url.startsWith("https://") && !url.startsWith("http://127.0.0.1")) {
                VoxelCompat.ok(exchange, map("ok", Boolean.FALSE,
                        "reason", "只允许 https（外链）或本机 http://127.0.0.1"));
                return true;
            }
            VoxelCompat.ok(exchange, map("opened", Boolean.valueOf(Platform.openUrl(url))));
            return true;
        }
        if ("import_resource".equals(ep)) {
            String id = Json.str(body.get("instanceId"), Facade.get().selectedId());
            String path = Json.str(body.get("path"), "");
            String kind = Json.str(body.get("kind"), "mod");
            VoxelCompat.ok(exchange, taskJson(Facade.get().content.installLocal(id, path, kind)));
            return true;
        }
        if ("import_folder".equals(ep)) {
            VoxelCompat.ok(exchange, importFolder(body));
            return true;
        }
        if ("import_pack_path".equals(ep)) {
            Map<String, Object> params = new LinkedHashMap<String, Object>();
            params.put("id", Json.str(body.get("instanceId"), Facade.get().selectedId()));
            params.put("path", Json.str(body.get("path"), ""));
            params.put("title", Json.str(body.get("name"), "本地整合包"));
            VoxelCompat.ok(exchange, taskJson(Facade.get().content.installModpack(params)));
            return true;
        }
        if ("import_versions".equals(ep)) {
            String id = Json.str(body.get("id"), "");
            String dir = Json.str(body.get("dir"), "");
            VoxelCompat.ok(exchange, taskJson(Facade.get().install.importForeign(id, dir)));
            return true;
        }
        if ("repair".equals(ep)) {
            String id = Json.str(body.get("id"), Json.str(body.get("instanceId"),
                    Facade.get().selectedId()));
            boolean deep = Json.bool(body.get("deep"), false);
            VoxelCompat.ok(exchange, taskJson(Facade.get().install.repair(id, deep)));
            return true;
        }
        if ("pack_peek".equals(ep)) {
            VoxelCompat.ok(exchange, packPeek(Json.str(body.get("path"), "")));
            return true;
        }
        if ("dependencies".equals(ep)) {
            String id = Json.str(body.get("instanceId"), Facade.get().selectedId());
            VoxelCompat.ok(exchange, taskJson(Facade.get().content.completeDependencies(id)));
            return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ 各块

    private static Map<String, Object> state() {
        Map<String, Object> raw = Facade.get().state();
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        // 上游首页要的字段（名字对齐它，值全来自内核同一处）
        out.put("accounts", raw.get("accounts"));
        out.put("account", raw.get("account"));
        out.put("instances", raw.get("instances"));
        out.put("current", raw.get("selectedId"));
        out.put("settings", raw.get("settings"));
        out.put("java", javaList(false));
        out.put("tasks", tasks());
        out.put("running", raw.get("running"));
        out.put("microsoft", raw.get("microsoft"));
        out.put("gameDir", raw.get("gameDir"));
        out.put("dataDir", Paths.root().getAbsolutePath());
        out.put("version", raw.get("version"));
        out.put("channel", raw.get("channel"));
        out.put("status", raw.get("status"));
        out.put("online", Boolean.valueOf(!Platform.isHeadless()));
        out.put("state", raw);        // 原样再给一份：上游缺字段时页面还能拿到
        return out;
    }

    private static List<Object> instances() {
        List<Object> out = new ArrayList<Object>();
        for (Facade.Entry entry : Facade.get().entries()) {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("id", entry.id);
            m.put("name", entry.id);
            m.put("label", entry.label());
            m.put("mcVersion", entry.mcVersion);
            m.put("loader", entry.loader);
            m.put("kind", entry.kind);
            m.put("releaseTime", entry.releaseTime);
            m.put("javaMajor", Integer.valueOf(entry.javaMajor));
            m.put("mods", Integer.valueOf(entry.mods));
            m.put("size", Long.valueOf(entry.size));
            m.put("incomplete", Boolean.valueOf(entry.incomplete));
            m.put("intermediate", Boolean.valueOf(entry.intermediate));
            m.put("dir", entry.dir == null ? "" : entry.dir.getAbsolutePath());
            m.put("current", Boolean.valueOf(entry.id.equals(Facade.get().selectedId())));
            out.add(m);
        }
        return out;
    }

    private static Object current() {
        String id = Facade.get().selectedId();
        Facade.Entry entry = Facade.get().entry(id);
        if (entry == null) {
            return null;
        }
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("id", entry.id);
        m.put("name", entry.id);
        m.put("mcVersion", entry.mcVersion);
        m.put("loader", entry.loader);
        m.put("dir", entry.dir == null ? "" : entry.dir.getAbsolutePath());
        m.put("javaMajor", Integer.valueOf(entry.javaMajor));
        m.put("settings", Facade.get().instanceSettings(entry.id));
        return m;
    }

    private static Map<String, Object> counts(String id) {
        String use = id == null || id.trim().isEmpty() ? Facade.get().selectedId() : id;
        Map<String, Object> counts = Facade.get().content.counts(use);
        counts.put("instanceId", use);
        return counts;
    }

    private static List<Object> releases(boolean snapshots) {
        return Facade.get().install.remoteVersions(snapshots);
    }

    /** 加载器版本列表缓存：类型 → 版本（拉一次能撑十分钟，别每刷新页面就打一遍外网）。 */
    private static final Map<String, List<Object>> LOADER_CACHE =
            new java.util.concurrent.ConcurrentHashMap<String, List<Object>>();
    private static final Map<String, Long> LOADER_AT =
            new java.util.concurrent.ConcurrentHashMap<String, Long>();
    private static final long LOADER_TTL_MS = 10 * 60 * 1000L;
    private static final String[] LOADER_TYPES = {"fabric", "forge", "neoforge", "quilt"};

    /**
     * 加载器列表：**立刻返回**，版本列表由后台线程补。
     *
     * <p>为什么不在这里直接等：forge/neoforge 的版本要打 maven，某些网络里根本连不上
     * （比如 maven.neoforged.net），同步等就是让整个首页卡十几秒。列表本身（有哪几种加载器）
     * 是固定的，先给出去；详情用户点了某个加载器再问 {@code loader_versions}。
     */
    private static List<Object> loaders() {
        List<Object> out = new ArrayList<Object>();
        for (final String type : LOADER_TYPES) {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("id", type);
            m.put("name", type);
            List<Object> cached = LOADER_CACHE.get(type);
            Long at = LOADER_AT.get(type);
            boolean fresh = cached != null && at != null
                    && System.currentTimeMillis() - at < LOADER_TTL_MS;
            m.put("versions", cached == null ? new ArrayList<Object>() : cached);
            m.put("count", Integer.valueOf(cached == null ? 0 : cached.size()));
            m.put("ok", Boolean.valueOf(fresh));
            m.put("cached", Boolean.valueOf(cached != null));
            if (!fresh) {
                m.put("pending", Boolean.TRUE);
                warmLoader(type);
            }
            out.add(m);
        }
        return out;
    }

    /** 后台把某个加载器的版本列表拉进缓存（同一个类型同时只跑一个）。 */
    private static void warmLoader(final String type) {
        final Long started = LOADER_AT.get(type);
        if (started != null && System.currentTimeMillis() - started < 60_000L) {
            return;                          // 一分钟内试过了，别反复打
        }
        LOADER_AT.put(type, Long.valueOf(System.currentTimeMillis()));
        Thread worker = new Thread(new Runnable() {
            public void run() {
                try {
                    List<Object> versions = Facade.get().install.loaderInfo(type);
                    LOADER_CACHE.put(type, versions);
                    LOADER_AT.put(type, Long.valueOf(System.currentTimeMillis()));
                } catch (Throwable ignored) {
                    // 源不可达：保持「待补」，界面显示的是上一次的结果或「暂时取不到」
                    LOADER_AT.put(type, Long.valueOf(System.currentTimeMillis()));
                }
            }
        }, "voxel-loaders-" + type);
        worker.setDaemon(true);
        worker.start();
    }

    private static List<Object> loaderVersions(String type, String mc) {
        if (mc == null || mc.trim().isEmpty()) {
            throw new IllegalArgumentException("要先选 Minecraft 版本");
        }
        return Facade.get().install.loaderVersions(type, mc);
    }

    private static List<Object> javaList(boolean detect) {
        List<Object> out = new ArrayList<Object>();
        for (Object raw : Facade.get().javaList(detect)) {
            Map<String, Object> source = Json.obj(raw);
            Map<String, Object> m = new LinkedHashMap<String, Object>(source);
            // 上游字段名：path / version / major / source
            m.put("version", Json.str(source.get("version"), ""));
            m.put("major", Integer.valueOf((int) Json.num(source.get("major"), 0)));
            out.add(m);
        }
        return out;
    }

    private static List<Object> javaAvailable() {
        List<Object> out = new ArrayList<Object>();
        int[][] majors = {{8, 0}, {11, 0}, {17, 1}, {21, 1}};
        for (int[] item : majors) {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("major", Integer.valueOf(item[0]));
            m.put("label", "Java " + item[0]);
            m.put("lts", Boolean.valueOf(item[1] == 1));
            m.put("vendor", "Adoptium");
            out.add(m);
        }
        return out;
    }

    private static List<Object> tasks() {
        List<Object> out = new ArrayList<Object>();
        Map<String, Object> snapshot = Facade.get().task.snapshot();
        if (snapshot != null && !snapshot.isEmpty()) {
            out.add(snapshot);
        }
        return out;
    }

    private static Map<String, Object> running() {
        Map<String, Object> raw = Facade.get().launchState();
        Map<String, Object> m = new LinkedHashMap<String, Object>(raw);
        m.put("running", Boolean.valueOf(Facade.get().running()));
        m.put("id", Facade.get().runningId());
        m.put("error", Facade.get().launchError());
        return m;
    }

    private static Map<String, Object> instanceDir(String id) {
        String use = id == null || id.trim().isEmpty() ? Facade.get().selectedId() : id;
        File dir = Facade.get().instanceDir(use);
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("instanceId", use);
        m.put("path", dir.getAbsolutePath());
        m.put("exists", Boolean.valueOf(dir.isDirectory()));
        return m;
    }

    /** 局域网 IP：联机时要把这个地址报给朋友。 */
    private static Map<String, Object> lanIp() {
        String ip = "";
        try {
            java.util.Enumeration<java.net.NetworkInterface> interfaces =
                    java.net.NetworkInterface.getNetworkInterfaces();
            while (interfaces.hasMoreElements()) {
                java.net.NetworkInterface face = interfaces.nextElement();
                if (!face.isUp() || face.isLoopback()) {
                    continue;
                }
                java.util.Enumeration<java.net.InetAddress> addresses = face.getInetAddresses();
                while (addresses.hasMoreElements()) {
                    java.net.InetAddress address = addresses.nextElement();
                    if (address instanceof java.net.Inet4Address && !address.isLoopbackAddress()) {
                        String candidate = address.getHostAddress();
                        if (candidate != null && !candidate.startsWith("169.254.")) {
                            ip = candidate;
                            break;
                        }
                    }
                }
                if (!ip.isEmpty()) {
                    break;
                }
            }
        } catch (Exception ignored) {
            // 拿不到就算了，页面会显示「未检测到」
        }
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("ip", ip);
        m.put("found", Boolean.valueOf(!ip.isEmpty()));
        return m;
    }

    private static List<Object> sources() {
        List<Object> out = new ArrayList<Object>();
        for (DownloadSource source : DownloadSources.selectable()) {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("id", source.id);
            m.put("name", source.name);
            m.put("official", Boolean.valueOf(source.id.startsWith("official")));
            out.add(m);
        }
        return out;
    }

    private static Map<String, Object> gameLog() {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        File file = com.forgottenmelody.mc.MinecraftLauncher.gameLogFile();
        m.put("file", file.getAbsolutePath());
        m.put("lines", Facade.get().logTail(400));
        m.put("running", Boolean.valueOf(Facade.get().running()));
        return m;
    }

    private static Map<String, Object> preflight(String id) {
        String use = id == null || id.trim().isEmpty() ? Facade.get().selectedId() : id;
        Map<String, Object> check = Facade.get().checkLaunch(use);
        check.put("instanceId", use);
        return check;
    }

    private static List<Object> dependencies(String id) {
        String use = id == null || id.trim().isEmpty() ? Facade.get().selectedId() : id;
        List<Object> out = new ArrayList<Object>();
        for (Object raw : Facade.get().content.mods(use)) {
            Map<String, Object> mod = Json.obj(raw);
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("file", Json.str(mod.get("file"), ""));
            m.put("name", Json.str(mod.get("name"), ""));
            out.add(m);
        }
        return out;
    }

    private static List<Object> foreignInstances(String filter) {
        String needle = filter == null ? "" : filter.trim();
        List<Object> out = new ArrayList<Object>();
        for (Object raw : Facade.get().install.foreignInstances()) {
            Map<String, Object> item = Json.obj(raw);
            String dir = Json.str(item.get("dir"), "");
            if (!needle.isEmpty() && !dir.startsWith(needle)) {
                continue;
            }
            out.add(item);
        }
        return out;
    }

    private static Map<String, Object> importFolder(Map<String, Object> body) {
        String dir = Json.str(body.get("path"), "").trim();
        if (dir.isEmpty() || !new File(dir).isDirectory()) {
            throw new IllegalArgumentException("目录不存在：" + dir);
        }
        String id = Json.str(body.get("instanceId"), Facade.get().selectedId());
        File[] files = new File(dir).listFiles();
        List<Object> jars = new ArrayList<Object>();
        if (files != null) {
            for (File file : files) {
                if (file.isFile() && file.getName().toLowerCase().endsWith(".jar")) {
                    jars.add(file.getAbsolutePath());
                }
            }
        }
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("found", Integer.valueOf(jars.size()));
        out.put("instanceId", id);
        out.put("files", jars);
        // 只列出来，不动手：一次导一整个目录风险太大，让玩家勾完再 import_resource
        out.put("note", "已列出目录里的 jar；选定哪些后再调 import_resource");
        return out;
    }

    private static Map<String, Object> packPeek(String path) {
        if (path == null || path.trim().isEmpty()) {
            throw new IllegalArgumentException("缺少整合包路径");
        }
        File file = new File(path.trim());
        if (!file.isFile()) {
            throw new IllegalArgumentException("文件不存在");
        }
        try {
            Modpack.Result info = Modpack.describe(file);
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("path", file.getAbsolutePath());
            m.put("name", info.packName);
            m.put("version", info.packVersion);
            m.put("mcVersion", info.mcVersion);
            m.put("loader", info.loaderName);
            m.put("files", Integer.valueOf(info.files));
            m.put("bytes", Long.valueOf(info.bytes));
            m.put("format", info.format);
            m.put("summary", info.summary());
            return m;
        } catch (IOException e) {
            throw new IllegalStateException("读整合包失败：" + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ 小工具

    private static Map<String, Object> taskJson(Task task) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("kind", task.kind());
        m.put("title", task.title());
        m.put("state", task.isRunning() ? "running" : "done");
        m.put("done", Long.valueOf(task.done()));
        m.put("total", Long.valueOf(task.total()));
        return m;
    }

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            out.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return out;
    }

    private static String value(Map<String, String> query, String key, String fallback) {
        String found = query.get(key);
        return found == null || found.trim().isEmpty() ? fallback : found.trim();
    }
}
