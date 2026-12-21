/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

/*
 * 忘却的旋律启动器 —— 附加界面模块（Web / TUI）共用的 headless 门面。
 *
 * <p>这个包只依赖 launcher-core 的公开业务 API，不引用 Swing/AWT，也不含任何
 * 界面代码。{@code ui-modules/voxel-web} 与 {@code ui-modules/rtml-tui} 都通过
 * 它访问版本、账号、安装、模组、Java、启动等能力，因此两个界面彼此独立，也不
 * 依赖原有的 launcher-ui.jar。
 */
package com.forgottenmelody.api;

import com.forgottenmelody.auth.Account;
import com.forgottenmelody.auth.AccountStore;
import com.forgottenmelody.auth.AuthResult;
import com.forgottenmelody.auth.AuthlibLogin;
import com.forgottenmelody.auth.MicrosoftAuth;
import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.download.HttpUtil;
import com.forgottenmelody.mc.AuthlibInjector;
import com.forgottenmelody.mc.Compatibility;
import com.forgottenmelody.mc.DownloadSource;
import com.forgottenmelody.mc.DiagnosticArchive;
import com.forgottenmelody.mc.DownloadSources;
import com.forgottenmelody.mc.Isolation;
import com.forgottenmelody.mc.JavaDownloader;
import com.forgottenmelody.mc.JavaPlan;
import com.forgottenmelody.mc.JavaRuntime;
import com.forgottenmelody.mc.LogAnalyzer;
import com.forgottenmelody.mc.MinecraftLauncher;
import com.forgottenmelody.mc.Mods;
import com.forgottenmelody.mc.Paths;
import com.forgottenmelody.util.Platform;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 两个附加界面的公共后端。
 *
 * <p>长期运行的状态（游戏进程、安装任务、微软登录）都保存在单例里；界面进程退出
 * 时随之结束。所有会联网的方法都只应在工作线程调用（Web 请求线程 / TUI 后台线程）。
 */
public final class Facade {

    private static final Facade INSTANCE = new Facade();

    public static Facade get() {
        return INSTANCE;
    }

    public final ConfigStore config;
    public final AccountStore accounts;
    public final Task task = new Task();
    public final FacadeInstall install;
    public final FacadeContent content;
    public final FacadePlugins plugins;

    private volatile File gameDir;
    private volatile String selectedId = "";
    private volatile String status = "就绪";
    private volatile String scanSource = "java";
    private volatile long scanMs;
    private final List<Entry> entries = new ArrayList<Entry>();
    private final List<Entry> incomplete = new ArrayList<Entry>();

    private volatile MinecraftLauncher.LaunchHandle handle;
    private volatile String launchStatus = "空闲";
    private volatile String launchError = "";
    private volatile boolean launchBusy;
    private volatile String runningId = "";
    private volatile String lastLaunchVersion = "";
    private volatile int lastExitCode = Integer.MIN_VALUE;

    private volatile boolean msRunning;
    private volatile String msStatus = "未开始";
    private volatile String msCode = "";
    private volatile String msUri = "";
    private volatile String msError = "";
    private volatile boolean msCancel;
    private volatile Thread msThread;

    private Facade() {
        config = new ConfigStore();
        accounts = new AccountStore();
        install = new FacadeInstall(this);
        content = new FacadeContent(this);
        plugins = new FacadePlugins(config);
        String configured = config.getGameDir();
        gameDir = configured == null || configured.trim().isEmpty()
                ? MinecraftLauncher.defaultGameDir() : new File(configured);
        selectedId = config.getVersion() == null ? "" : config.getVersion();
        refresh();
    }

    /** 本地版本（一个版本就是一个可启动实例）。 */
    public static final class Entry {
        public String id = "";
        public String kind = "release";
        public String loader = "vanilla";
        public String mcVersion = "";
        public String releaseTime = "";
        public int javaMajor;
        public long size;
        public boolean incomplete;
        public boolean intermediate;
        public int mods;
        public File dir;

        public String label() {
            StringBuilder sb = new StringBuilder(id);
            if (!"vanilla".equals(loader)) {
                sb.append(" · ").append(loader);
            }
            if (javaMajor > 0) {
                sb.append(" · Java ").append(javaMajor);
            }
            return sb.toString();
        }
    }

    // ------------------------------------------------------------------ 版本

    public synchronized void refresh() {
        MinecraftLauncher.VersionScan scan = MinecraftLauncher.scanVersionIndex(gameDir);
        scanSource = scan.source;
        scanMs = scan.elapsedMs;
        List<Entry> installed = new ArrayList<Entry>();
        List<Entry> broken = new ArrayList<Entry>();
        for (MinecraftLauncher.VersionEntry e : scan.installed) {
            installed.add(toEntry(e));
        }
        for (MinecraftLauncher.VersionEntry e : scan.incomplete) {
            broken.add(toEntry(e));
        }
        entries.clear();
        entries.addAll(installed);
        incomplete.clear();
        incomplete.addAll(broken);
        if (!entryIds().contains(selectedId)) {
            if (!entries.isEmpty()) {
                selectedId = entries.get(0).id;
            } else if (!incomplete.isEmpty()) {
                selectedId = incomplete.get(0).id;
            } else {
                selectedId = "";
            }
        }
        if (!entries.isEmpty()) {
            status = "就绪 · " + entries.size() + " 个版本"
                    + (incomplete.isEmpty() ? "" : " · " + incomplete.size() + " 个待修复");
        } else if (!incomplete.isEmpty()) {
            status = "有 " + incomplete.size() + " 个版本未完成安装";
        } else {
            status = "没有找到已安装版本";
        }
    }

    private Entry toEntry(MinecraftLauncher.VersionEntry e) {
        Entry entry = new Entry();
        entry.id = e.id;
        entry.kind = e.kind;
        entry.loader = e.loader;
        entry.javaMajor = e.javaMajor;
        entry.releaseTime = e.releaseTime;
        entry.size = e.size;
        entry.intermediate = e.intermediate;
        String[] meta = Paths.readVersionMeta(gameDir, e.id);
        entry.mcVersion = meta == null ? e.id : meta[1];
        entry.dir = instanceDir(entry.id);
        entry.mods = Mods.listFast(Mods.modsDir(entry.dir, false)).size();
        return entry;
    }

    private List<String> entryIds() {
        List<String> ids = new ArrayList<String>();
        for (Entry e : entries) {
            ids.add(e.id);
        }
        for (Entry e : incomplete) {
            ids.add(e.id);
        }
        return ids;
    }

    public synchronized List<Entry> entries() {
        List<Entry> all = new ArrayList<Entry>(entries);
        all.addAll(incomplete);
        return all;
    }

    public synchronized Entry entry(String id) {
        if (id == null || id.trim().isEmpty()) {
            id = selectedId;
        }
        for (Entry e : entries) {
            if (e.id.equals(id)) {
                return e;
            }
        }
        for (Entry e : incomplete) {
            if (e.id.equals(id)) {
                return e;
            }
        }
        return null;
    }

    public String selectedId() {
        return selectedId;
    }

    public synchronized void select(String id) {
        if (entry(id) == null) {
            throw new IllegalArgumentException("找不到版本：" + id);
        }
        selectedId = id;
        config.setVersion(id);
        config.save();
    }

    public File gameDir() {
        return gameDir;
    }

    public String scanSource() {
        return scanSource;
    }

    public long scanMs() {
        return scanMs;
    }

    public String status() {
        return status;
    }

    public void status(String text) {
        if (text != null && !text.isEmpty()) {
            status = text;
        }
    }

    public File instanceDir(String id) {
        Entry e = entry(id);
        String path = config.getInstanceDir(e == null ? id : e.id);
        return Isolation.resolve(gameDir, e == null ? id : e.id, path, config.getIsolation());
    }

    public int totalMemoryMb() {
        try {
            Object bean = Class.forName("java.lang.management.ManagementFactory")
                    .getMethod("getOperatingSystemMXBean").invoke(null);
            long total = ((Number) Class.forName("com.sun.management.OperatingSystemMXBean")
                    .getMethod("getTotalMemorySize").invoke(bean)).longValue();
            return (int) Math.max(512L, total / (1024L * 1024L));
        } catch (Throwable ignored) {
            return (int) Math.max(512L, Runtime.getRuntime().maxMemory() / (1024L * 1024L));
        }
    }

    // ------------------------------------------------------------------ 设置

    public Map<String, Object> settings() {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("gameDir", gameDir.getAbsolutePath());
        out.put("memoryMB", Integer.valueOf(config.getMemoryMb()));
        out.put("totalMemoryMB", Integer.valueOf(totalMemoryMb()));
        out.put("javaPath", config.getJavaPath());
        out.put("isolation", config.getIsolation());
        out.put("isolationLabel", Isolation.label(config.getIsolation()));
        out.put("source", sourceJson(config.source()));
        out.put("customSource", config.getCustomSource());
        out.put("versionType", config.getVersionType());
        out.put("segments", Integer.valueOf(config.getSegmentCount()));
        out.put("autoChinese", Boolean.valueOf(config.getAutoChinese()));
        out.put("autoTranslate", Boolean.valueOf(config.getAutoTranslate()));
        out.put("strictVerify", Boolean.valueOf(config.getStrictVerify()));
        out.put("verifyOnLaunch", Boolean.valueOf(config.getVerifyOnLaunch()));
        out.put("multiProcess", Boolean.valueOf(config.getMultiProcess()));
        out.put("autoReplaceSource", Boolean.valueOf(config.getAutoReplaceSource()));
        out.put("hardlinkReuse", Boolean.valueOf(config.getHardlinkReuse()));
        out.put("modSort", Boolean.valueOf(config.getModSort()));
        out.put("modTriage", Boolean.valueOf(config.getModTriage()));
        out.put("username", config.getUsername());
        out.put("version", config.getVersion());
        out.put("curseForgeBase", config.getCurseForgeBase());
        out.put("curseForgeKey", config.getCurseForgeKey());
        out.put("sources", sourceList());
        out.put("isolationModes", isolationList());
        return out;
    }

    public void saveSettings(Map<String, Object> body) {
        if (body == null) {
            return;
        }
        if (body.containsKey("memoryMB")) {
            int mb = (int) num(body.get("memoryMB"), config.getMemoryMb());
            config.setMemoryMb(Math.max(512, Math.min(mb, totalMemoryMb())));
        }
        if (body.containsKey("javaPath")) {
            config.setJavaPath(str(body.get("javaPath"), ""));
        }
        if (body.containsKey("username")) {
            String name = str(body.get("username"), "").trim();
            if (!name.isEmpty()) {
                config.setUsername(name);
            }
        }
        if (body.containsKey("isolation")) {
            config.setIsolation(Isolation.normalize(str(body.get("isolation"), Isolation.FULL)));
        }
        if (body.containsKey("source")) {
            String id = str(body.get("source"), "official");
            if (DownloadSources.byId(id) != null || DownloadSources.AUTO_ID.equals(id)
                    || DownloadSources.CUSTOM_ID.equals(id)) {
                config.setDownloadSource(id);
            }
        }
        if (body.containsKey("customSource")) {
            config.setCustomSource(str(body.get("customSource"), ""));
        }
        if (body.containsKey("versionType")) {
            config.setVersionType(str(body.get("versionType"), "release"));
        }
        if (body.containsKey("segments")) {
            config.setSegmentCount((int) num(body.get("segments"), config.getSegmentCount()));
        }
        if (body.containsKey("autoChinese")) {
            config.setAutoChinese(bool(body.get("autoChinese"), true));
        }
        if (body.containsKey("autoTranslate")) {
            config.setAutoTranslate(bool(body.get("autoTranslate"), true));
        }
        if (body.containsKey("strictVerify")) {
            config.setStrictVerify(bool(body.get("strictVerify"), true));
        }
        if (body.containsKey("verifyOnLaunch")) {
            config.setVerifyOnLaunch(bool(body.get("verifyOnLaunch"), false));
        }
        if (body.containsKey("multiProcess")) {
            config.setMultiProcess(bool(body.get("multiProcess"), true));
        }
        if (body.containsKey("autoReplaceSource")) {
            config.setAutoReplaceSource(bool(body.get("autoReplaceSource"), false));
        }
        if (body.containsKey("hardlinkReuse")) {
            config.setHardlinkReuse(bool(body.get("hardlinkReuse"), false));
        }
        if (body.containsKey("modSort")) {
            config.setModSort(bool(body.get("modSort"), false));
        }
        if (body.containsKey("modTriage")) {
            config.setModTriage(bool(body.get("modTriage"), false));
        }
        if (body.containsKey("curseForgeKey")) {
            config.setCurseForgeKey(str(body.get("curseForgeKey"), ""));
        }
        if (body.containsKey("curseForgeBase")) {
            config.setCurseForgeBase(str(body.get("curseForgeBase"), ""));
        }
        if (body.containsKey("gameDir")) {
            String dir = str(body.get("gameDir"), "").trim();
            if (!dir.isEmpty() && !new File(dir).getAbsoluteFile()
                    .equals(gameDir.getAbsoluteFile())) {
                gameDir = new File(dir).getAbsoluteFile();
                config.setGameDir(dir);
                refresh();
            }
        }
        config.save();
        MinecraftLauncher.setAutoReplaceSource(config.getAutoReplaceSource());
    }

    private static List<Object> sourceList() {
        List<Object> out = new ArrayList<Object>();
        for (DownloadSource s : DownloadSources.selectable()) {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("id", s.id);
            m.put("name", s.name);
            out.add(m);
        }
        Map<String, Object> auto = new LinkedHashMap<String, Object>();
        auto.put("id", DownloadSources.AUTO_ID);
        auto.put("name", "自动选择");
        out.add(auto);
        Map<String, Object> custom = new LinkedHashMap<String, Object>();
        custom.put("id", DownloadSources.CUSTOM_ID);
        custom.put("name", "自定义镜像");
        out.add(custom);
        return out;
    }

    private static List<Object> isolationList() {
        List<Object> out = new ArrayList<Object>();
        for (String id : new String[]{Isolation.OFF, Isolation.VERSION, Isolation.FULL}) {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("id", id);
            m.put("label", Isolation.label(id));
            out.add(m);
        }
        return out;
    }

    public Map<String, Object> instanceSettings(String id) {
        Entry e = entry(id);
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        String vid = e == null ? (id == null ? selectedId : id) : e.id;
        out.put("id", vid);
        out.put("javaPath", config.getJavaPath());
        out.put("javaForVersion", config.getJavaForVersion(vid));
        out.put("jvmArgs", config.getInstanceJvmArgs(vid));
        out.put("gameArgs", config.getInstanceGameArgs(vid));
        out.put("instancePath", config.getInstanceDir(vid));
        out.put("activeDir", instanceDir(vid).getAbsolutePath());
        out.put("isolation", config.getIsolation());
        out.put("isolationLabel", Isolation.label(config.getIsolation()));
        out.put("memoryMB", Integer.valueOf(config.getMemoryMb()));
        if (e != null) {
            out.put("loader", e.loader);
            out.put("mcVersion", e.mcVersion);
            out.put("incomplete", Boolean.valueOf(e.incomplete));
        }
        return out;
    }

    public void saveInstanceSettings(String id, Map<String, Object> body) {
        String vid = id == null || id.trim().isEmpty() ? selectedId : id.trim();
        if (body.containsKey("javaForVersion")) {
            config.setJavaForVersion(vid, str(body.get("javaForVersion"), ""));
        }
        if (body.containsKey("jvmArgs")) {
            config.setInstanceJvmArgs(vid, str(body.get("jvmArgs"), ""));
        }
        if (body.containsKey("gameArgs")) {
            config.setInstanceGameArgs(vid, str(body.get("gameArgs"), ""));
        }
        if (body.containsKey("instancePath")) {
            config.setInstanceDir(vid, str(body.get("instancePath"), ""));
        }
        config.save();
    }

    // ------------------------------------------------------------------ 账号

    public Account selectedAccount() {
        Account selected = accounts.selected();
        if (selected != null) {
            return selected;
        }
        String name = config.getUsername();
        if (name == null || name.trim().isEmpty()) {
            name = "Player";
        }
        return Account.offline(name);
    }

    public List<Account> accountList() {
        return accounts.all();
    }

    public synchronized Account addOffline(String name) {
        String trimmed = name == null ? "" : name.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("请填写玩家名");
        }
        Account account = Account.offline(trimmed);
        accounts.add(account);
        accounts.select(account);
        accounts.save();
        config.setUsername(trimmed);
        config.save();
        return account;
    }

    public synchronized boolean removeAccount(String type, String name) {
        for (Account a : accounts.all()) {
            if (typeOf(a).equals(type) && a.name.equals(name)) {
                accounts.remove(a);
                accounts.save();
                return true;
            }
        }
        return false;
    }

    public synchronized boolean selectAccount(String type, String name) {
        for (Account a : accounts.all()) {
            if (typeOf(a).equals(type) && a.name.equals(name)) {
                accounts.select(a);
                accounts.save();
                if (a.type == Account.Type.OFFLINE) {
                    config.setUsername(a.name);
                    config.save();
                }
                return true;
            }
        }
        return false;
    }

    /** 刷新微软账号会话，并原子更新账号仓库中的 access/refresh token。 */
    public synchronized Account refreshMicrosoftAccount(String name) throws Exception {
        Account current = null;
        for (Account account : accounts.all()) {
            if (account.type == Account.Type.MICROSOFT && account.name.equals(name)) {
                current = account;
                break;
            }
        }
        if (current == null) throw new IllegalArgumentException("找不到微软账号：" + name);
        final Account target = current;
        Account selectedBefore = accounts.selected();
        boolean wasSelected = selectedBefore != null && selectedBefore.sameIdentity(target);
        AuthResult refreshed = MicrosoftAuth.refresh(target.microsoftRefreshToken,
                target.clientId, null, new MicrosoftAuth.RefreshTokenListener() {
                    @Override public void onRefreshToken(String rotated) throws java.io.IOException {
                        target.microsoftRefreshToken = rotated;
                        accounts.updateOrThrow(target); // persist before Minecraft session exchange
                    }
                });
        Account replacement = Account.microsoft(refreshed);
        accounts.update(replacement);
        if (wasSelected) accounts.select(replacement);
        accounts.save();
        return replacement;
    }

    public synchronized Account loginAuthlib(String server, String username, String password)
            throws Exception {
        AuthResult result = AuthlibLogin.login(server, username, password);
        Account account = Account.authlib(result, result.authlibServer);
        accounts.add(account);
        accounts.select(account);
        accounts.save();
        return account;
    }

    public synchronized void startMicrosoftLogin() {
        if (msRunning) {
            return;
        }
        msRunning = true;
        msCancel = false;
        msError = "";
        msCode = "";
        msUri = "";
        msStatus = "正在获取设备码…";
        msThread = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    AuthResult result = MicrosoftAuth.authenticate(
                            new MicrosoftAuth.DeviceCodeListener() {
                                @Override
                                public void onDeviceCode(String userCode, String uri, String message) {
                                    msCode = userCode;
                                    msUri = uri;
                                    msStatus = "请在浏览器打开 " + uri + " 并输入代码 " + userCode;
                                }
                            },
                            new MicrosoftAuth.StepListener() {
                                @Override
                                public void onStep(String step, String detail) {
                                    msStatus = detail == null || detail.isEmpty() ? step : detail;
                                }
                            },
                            new MicrosoftAuth.CancelCheck() {
                                @Override
                                public boolean cancelled() {
                                    return msCancel;
                                }
                            });
                    Account account = Account.microsoft(result);
                    synchronized (Facade.this) {
                        accounts.add(account);
                        accounts.select(account);
                        accounts.save();
                    }
                    msStatus = "登录成功：" + result.playerName;
                } catch (Throwable t) {
                    msError = t.getMessage() == null ? t.toString() : t.getMessage();
                    msStatus = msCancel ? "已取消登录" : "登录失败：" + msError;
                } finally {
                    msRunning = false;
                }
            }
        }, "facade-microsoft-auth");
        msThread.setDaemon(true);
        msThread.start();
    }

    public void cancelMicrosoftLogin() {
        msCancel = true;
        msStatus = "正在取消登录…";
    }

    public Map<String, Object> microsoftStatus() {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("running", Boolean.valueOf(msRunning));
        out.put("status", msStatus);
        out.put("code", msCode);
        out.put("uri", msUri);
        out.put("error", msError);
        return out;
    }

    public synchronized List<Object> accountsJson() {
        List<Object> out = new ArrayList<Object>();
        for (Account a : accounts.all()) {
            out.add(accountJson(a));
        }
        return out;
    }

    public static Map<String, Object> accountJson(Account a) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        if (a == null) {
            return m;
        }
        m.put("type", typeOf(a));
        m.put("name", a.name);
        m.put("uuid", a.uuid);
        m.put("server", a.server == null ? "" : a.server);
        m.put("label", a.label());
        return m;
    }

    public static String typeOf(Account a) {
        return a == null ? "offline" : a.type.name().toLowerCase(Locale.ROOT);
    }

    // ------------------------------------------------------------------ Java

    public List<Object> javaList(boolean detect) {
        if (detect) {
            JavaRuntime.detectAllBlocking(15000L);
        }
        List<Object> out = new ArrayList<Object>();
        for (JavaRuntime rt : JavaRuntime.snapshot()) {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("path", rt.path);
            m.put("major", Integer.valueOf(rt.major));
            m.put("x64", Boolean.valueOf(rt.x64));
            m.put("vendor", rt.vendor);
            m.put("label", rt.label());
            out.add(m);
        }
        for (int major : JavaDownloader.catalog()) {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            File home = JavaDownloader.home(major);
            m.put("downloadMajor", Integer.valueOf(major));
            // 只有「真的已经下载好」的才给删除入口，否则界面上会出现一个删不掉的空条目
            m.put("downloaded", Boolean.valueOf(JavaDownloader.installed(major) != null));
            m.put("path", home.getAbsolutePath());
            m.put("major", Integer.valueOf(major));
            m.put("x64", Boolean.TRUE);
            m.put("vendor", "Temurin");
            m.put("label", "Java " + major + "（可由启动器下载）");
            out.add(m);
        }
        return out;
    }

    public Task downloadJava(int major) {
        final int target = major;
        return runTask("java", "下载 Java " + target, new TaskBody() {
            @Override
            public String run(Task t) throws Exception {
                File file = JavaDownloader.download(target, new JavaDownloader.Listener() {
                    @Override
                    public void onStatus(String text) {
                        task.status(text);
                    }

                    @Override
                    public void onProgress(long done, long total) {
                        task.progress(done, total);
                    }

                    @Override
                    public void onLog(String line) {
                        task.log(line);
                    }
                }, task.cancelCheck());
                config.setJavaPath(file.getAbsolutePath());
                config.save();
                JavaRuntime.clearCache();
                return file.getAbsolutePath();
            }
        });
    }

    public Task deleteJava(int major) {
        final int target = major;
        return runTask("java", "删除 Java " + target, new TaskBody() {
            @Override
            public String run(Task t) throws Exception {
                return JavaDownloader.remove(target) ? "已删除 Java " + target : "没有可删除的 Java " + target;
            }
        });
    }

    // ------------------------------------------------------------------ 启动

    public boolean running() {
        MinecraftLauncher.LaunchHandle h = handle;
        return h != null && h.isRunning();
    }

    public String runningId() {
        return runningId;
    }

    public String launchStatus() {
        return launchStatus;
    }

    public String launchError() {
        return launchError;
    }

    public boolean launchBusy() {
        return launchBusy;
    }

    public Map<String, Object> checkLaunch(String id) {
        Entry e = entry(id);
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        if (e == null) {
            out.put("ok", Boolean.FALSE);
            out.put("error", "找不到版本");
            return out;
        }
        JavaPlan plan = JavaPlan.forInstance(gameDir, e.id);
        String configured = config.getJavaForVersion(e.id);
        if (configured == null || configured.trim().isEmpty()) {
            configured = config.getJavaPath();
        }
        JavaRuntime java = plan.pick(configured);
        Compatibility.Report report = Compatibility.check(gameDir, e.id, java, config.getMemoryMb());
        out.put("ok", Boolean.valueOf(!report.hasError()));
        out.put("requiredJava", Integer.valueOf(plan.required));
        out.put("javaMajor", Integer.valueOf(java == null ? 0 : java.major));
        out.put("javaPath", java == null ? "" : java.path);
        out.put("javaVendor", java == null ? "" : java.vendor);
        out.put("summary", report.summary());
        out.put("report", report.text());
        out.put("hasError", Boolean.valueOf(report.hasError()));
        out.put("hasWarning", Boolean.valueOf(report.hasWarning()));
        out.put("overrideable", Boolean.valueOf(report.overrideable()));
        out.put("plan", plan.summary());
        return out;
    }

    public Map<String, Object> launchState() {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("id", runningId);
        out.put("active", Boolean.valueOf(running()));
        out.put("busy", Boolean.valueOf(launchBusy));
        out.put("status", launchStatus);
        out.put("error", launchError);
        if (lastExitCode != Integer.MIN_VALUE) {
            out.put("exitCode", Integer.valueOf(lastExitCode));
            out.put("lastVersionId", lastLaunchVersion);
        }
        out.put("done", Long.valueOf(0));
        out.put("total", Long.valueOf(0));
        return out;
    }

    /** 启动游戏（后台线程）；{@code force} 表示用户已知兼容性错误仍继续。 */
    public synchronized void launch(final String id, final boolean force) {
        final Entry e = entry(id);
        if (e == null) {
            launchError = "找不到版本：" + id;
            launchStatus = launchError;
            return;
        }
        if (e.incomplete) {
            launchError = "这个版本尚未安装完成，请先在版本页校验/修复。";
            launchStatus = launchError;
            return;
        }
        if (running() || launchBusy) {
            launchError = "游戏已在运行或正在启动";
            launchStatus = launchError;
            return;
        }
        launchBusy = true;
        launchError = "";
        launchStatus = "正在检查运行环境…";
        runningId = e.id;
        lastLaunchVersion = e.id;
        lastExitCode = Integer.MIN_VALUE;
        selectedId = e.id;
        config.setVersion(e.id);
        config.save();
        final Account account = selectedAccount();
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    JavaPlan plan = JavaPlan.forInstance(gameDir, e.id);
                    String configured = config.getJavaForVersion(e.id);
                    if (configured == null || configured.trim().isEmpty()) {
                        configured = config.getJavaPath();
                    }
                    if (configured == null || configured.trim().isEmpty()) {
                        JavaRuntime.detectAllBlocking(12000L);
                    }
                    JavaRuntime java = plan.pick(configured);
                    Compatibility.Report report =
                            Compatibility.check(gameDir, e.id, java, config.getMemoryMb());
                    if (plan.required > 0 && (java == null || java.major < plan.required)) {
                        throw new Exception("需要 Java " + plan.required
                                + (java == null ? "，当前没有可用 Java。" : "，当前只有 Java " + java.major + "。")
                                + " 请到「设置 / Java」页下载对应版本。");
                    }
                    if (report.hasError() && !force) {
                        throw new Exception(report.text()
                                + "\n\n可在启动页勾选「忽略兼容性错误」后重试，"
                                + "或先修复版本 / 调整 Java。");
                    }
                    String injector = "";
                    if (account.server != null && !account.server.trim().isEmpty()) {
                        injector = AuthlibInjector.ensure().getAbsolutePath();
                    }
                    MinecraftLauncher.Config cfg = new MinecraftLauncher.Config();
                    cfg.gameDir = gameDir;
                    cfg.instanceDir = instanceDir(e.id);
                    cfg.javaPath = java == null ? config.getJavaPath() : java.path;
                    cfg.java64 = java == null || java.x64;
                    cfg.autoChinese = config.getAutoChinese();
                    cfg.versionId = e.id;
                    cfg.versionType = config.getVersionType();
                    cfg.memoryMB = config.getMemoryMb();
                    cfg.segments = config.getSegmentCount();
                    cfg.auth = account.toAuthResult();
                    cfg.authlibServer = account.server == null ? "" : account.server;
                    if (!cfg.authlibServer.isEmpty()) {
                        cfg.authlibInjector = injector;
                    }
                    cfg.source = config.source();
                    cfg.reuseDirs = config.getReuseDirs();
                    cfg.strictVerify = config.getStrictVerify() && config.getVerifyOnLaunch();
                    cfg.extraJvmArgs = config.getInstanceJvmArgs(e.id);
                    cfg.extraGameArgs = config.getInstanceGameArgs(e.id);
                    cfg.mcVersion = e.mcVersion == null ? "" : e.mcVersion;
                    MinecraftLauncher.prependExtraJvmArgs(cfg);
                    launchStatus = "正在准备启动 " + e.id + " …";
                    MinecraftLauncher.LaunchHandle started = MinecraftLauncher.launch(cfg,
                            new MinecraftLauncher.Listener() {
                                @Override
                                public void onLog(String line) {
                                    task.log(line);
                                }

                                @Override
                                public void onStatus(String text) {
                                    launchStatus = text;
                                }

                                @Override
                                public void onProgress(long downloaded, long total) {
                                    // 启动页只显示状态；进度条由 status 文本中的下载器输出更新。
                                }
                            }, new HttpUtil.CancelCheck() {
                                @Override
                                public boolean isCancelled() {
                                    return false;
                                }
                            });
                    handle = started;
                    launchBusy = false;
                    launchStatus = "游戏运行中：" + e.id;
                    started.setExitListener(new MinecraftLauncher.LaunchHandle.ExitListener() {
                        @Override
                        public void onExit(int code, MinecraftLauncher.LaunchHandle which) {
                            handle = null;
                            runningId = "";
                            lastExitCode = code;
                            launchStatus = code == 0 ? "游戏已退出" : "游戏已退出（代码 " + code + "）";
                        }
                    });
                } catch (Throwable t) {
                    launchBusy = false;
                    launchError = t.getMessage() == null ? t.toString() : t.getMessage();
                    launchStatus = "启动失败：" + launchError;
                    handle = null;
                    runningId = "";
                }
            }
        }, "facade-launch");
        thread.setDaemon(true);
        thread.start();
    }

    public void stop() {
        final MinecraftLauncher.LaunchHandle h = handle;
        if (h == null) {
            return;
        }
        launchStatus = "正在结束游戏…";
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                h.stop();
            }
        }, "facade-stop");
        thread.setDaemon(true);
        thread.start();
    }

    // ------------------------------------------------------------------ 日志 / 目录

    public String logTail(int lines) {
        String text = MinecraftLauncher.readTail(MinecraftLauncher.gameLogFile(), 256 * 1024);
        if (text == null) {
            return "";
        }
        String[] all = text.split("\r?\n");
        int from = Math.max(0, all.length - Math.max(1, lines));
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < all.length; i++) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(all[i]);
        }
        return sb.toString();
    }

    public Map<String, Object> diagnose(String id) {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        String text = logTail(4000);
        List<LogAnalyzer.Finding> findings = LogAnalyzer.analyze(text);
        List<Object> list = new ArrayList<Object>();
        for (LogAnalyzer.Finding f : findings) {
            Map<String, Object> item = new LinkedHashMap<String, Object>();
            item.put("id", f.id);
            item.put("title", f.title);
            item.put("detail", f.detail);
            item.put("suggestion", f.suggestion);
            item.put("text", f.toString());
            list.add(item);
        }
        out.put("ok", Boolean.TRUE);
        out.put("findings", list);
        out.put("digest", LogAnalyzer.digest(text));
        out.put("rootCause", LogAnalyzer.rootCauseLine(text));
        out.put("logFile", MinecraftLauncher.gameLogFile().getAbsolutePath());
        out.put("id", id == null ? selectedId : id);
        return out;
    }

    /** 一键导出脱敏诊断包（日志、退出信息、环境摘要与规则结论）。 */
    public Map<String, Object> exportDiagnostics(String id) throws Exception {
        String version = id == null || id.trim().isEmpty() ? selectedId : id;
        int exit = version != null && version.equals(lastLaunchVersion)
                ? lastExitCode : Integer.MIN_VALUE;
        File active = version == null || version.trim().isEmpty()
                ? null : instanceDir(version);
        DiagnosticArchive.Result result = DiagnosticArchive.export(
                gameDir, active, version, exit);
        Map<String, Object> out = result.toMap();
        out.put("ok", Boolean.TRUE);
        out.put("versionId", version == null ? "" : version);
        return out;
    }

    public String open(String what, String id) {
        if ("game".equals(what)) {
            Platform.openPath(gameDir);
            return "已打开游戏目录";
        }
        if ("logs".equals(what)) {
            Platform.openPath(MinecraftLauncher.gameLogFile().getParentFile());
            return "已打开日志目录";
        }
        if ("instances".equals(what)) {
            Platform.openPath(Paths.instances());
            return "已打开实例根目录";
        }
        File dir = instanceDir(id);
        Platform.openPath(dir);
        return "已打开实例目录：" + dir.getAbsolutePath();
    }

    public Map<String, Object> state() {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("gameDir", gameDir.getAbsolutePath());
        out.put("scanSource", scanSource);
        out.put("scanMs", Long.valueOf(scanMs));
        out.put("status", status);
        out.put("selectedId", selectedId);
        out.put("settings", settings());
        List<Object> list = new ArrayList<Object>();
        for (Entry e : entries()) {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("id", e.id);
            m.put("kind", e.kind);
            m.put("loader", e.loader);
            m.put("mcVersion", e.mcVersion);
            m.put("releaseTime", e.releaseTime);
            m.put("javaMajor", Integer.valueOf(e.javaMajor));
            m.put("size", Long.valueOf(e.size));
            m.put("incomplete", Boolean.valueOf(e.incomplete));
            m.put("intermediate", Boolean.valueOf(e.intermediate));
            m.put("mods", Integer.valueOf(e.mods));
            m.put("dir", e.dir == null ? "" : e.dir.getAbsolutePath());
            list.add(m);
        }
        out.put("instances", list);
        out.put("account", accountJson(selectedAccount()));
        out.put("accounts", accountsJson());
        out.put("running", launchState());
        out.put("task", task.snapshot());
        out.put("microsoft", microsoftStatus());
        out.put("logFile", MinecraftLauncher.gameLogFile().getAbsolutePath());
        // 版本号给界面（含网页界面的「详情」）用：只有一个来源，不写死在页面里。
        out.put("version", MinecraftLauncher.LAUNCHER_VERSION);
        out.put("channel", MinecraftLauncher.LAUNCHER_CHANNEL);
        return out;
    }

    // ------------------------------------------------------------------ 任务

    /** 后台任务正文；返回结果摘要。 */
    public interface TaskBody {
        String run(Task task) throws Exception;
    }

    public Task runTask(final String kind, final String title, final TaskBody body) {
        synchronized (this) {
            if (task.isRunning()) {
                throw new IllegalStateException("已有任务在进行：" + task.title());
            }
            task.begin(kind, title);
        }
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String result = body.run(task);
                    if (task.isCancelled()) {
                        task.fail("已取消");
                    } else {
                        task.finish(result);
                    }
                } catch (Throwable t) {
                    task.fail(t.getMessage() == null ? t.toString() : t.getMessage());
                } finally {
                    try {
                        refresh();
                    } catch (Throwable ignored) {
                        // 刷新失败不覆盖任务结果。
                    }
                }
            }
        }, "facade-task-" + kind);
        thread.setDaemon(true);
        thread.start();
        return task;
    }

    // ------------------------------------------------------------------ JSON 小工具

    public static String str(Object value, String fallback) {
        return value == null ? fallback : String.valueOf(value);
    }

    public static long num(Object value, long fallback) {
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        try {
            return Long.parseLong(String.valueOf(value).trim());
        } catch (Exception e) {
            return fallback;
        }
    }

    public static boolean bool(Object value, boolean fallback) {
        if (value instanceof Boolean) {
            return ((Boolean) value).booleanValue();
        }
        if (value == null) {
            return fallback;
        }
        String s = String.valueOf(value).trim();
        return "true".equalsIgnoreCase(s) || "1".equals(s) || "yes".equalsIgnoreCase(s);
    }

    public static Map<String, Object> sourceJson(DownloadSource source) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("id", source == null ? "official" : source.id);
        m.put("name", source == null ? "官方源" : source.name);
        return m;
    }
}
