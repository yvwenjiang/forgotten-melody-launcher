/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 * Copyright (C) MEKCCK 及 RTML 贡献者
 *
 * 本文件属于「终端界面」部分，以GNU 通用公共许可证第 3 版或更新版本（GPL-3.0-or-later）发布，全文见 LICENSES/GPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

/*
 * rtml-tui —— 忘却的旋律启动器的 RTML 风格终端界面（附加模块）。
 * 界面布局与主题参考 RTML（https://github.com/MEKCCK/RTML，GPL-3.0）。
 * 本文件按 GPL-3.0 分发，完整许可证见模块目录 COPYING。
 */
package com.forgottenmelody.ui.rtml;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 「浏览面板」的状态机：把「搜索 → 选项目 → 选文件 → 安装」和
 * 「选 MC 版本 → 选加载器 → 选加载器版本 → 安装」两条向导统一起来。
 *
 * <p>面板本身只做选择，真正的网络请求与安装全部经 {@link Data} 交给 core，
 * 与桌面界面走的是同一套 {@code Facade} 调用。终端界面没有浏览器，所以
 * 这里把「项目 → 文件」两级列表直接铺在屏幕上，用 j/k/Enter 走完。
 *
 * <p>耗时操作（搜索、拉版本列表）都在后台线程里跑，主循环继续画界面；
 * 共享字段用 {@code volatile} + 局部副本，避免绘制线程看到半成品。
 */
final class Browse {

    /** 内容浏览（模组/资源包/光影/整合包）还是版本安装向导。 */
    enum Mode { CONTENT, VERSION }

    private static final String[] LOADERS = {"vanilla", "fabric", "quilt", "forge", "neoforge"};
    private static final String[] LOADER_LABELS = {"原版（不加载器）", "Fabric", "Quilt", "Forge", "NeoForge"};

    final Mode mode;
    /** 0=搜索结果/版本列表，1=文件列表/加载器列表，2=加载器版本列表。 */
    volatile int stage;
    String type = "mod";
    String source = "modrinth";
    volatile String status = "正在读取…";
    /** 上次搜索的关键词：换源（m）后要原样再搜一次。 */
    volatile String lastQuery = "";
    volatile boolean loading = true;
    volatile boolean failed;
    /** 还能不能继续翻页（上次返回的条数达到一页上限就认为还有）。 */
    volatile boolean hasMore;
    /** 排序：0 相关度 1 下载量 2 收藏数 3 最新发布 4 最近更新。 */
    volatile int sortIndex;
    /** 一页多少条（内核上限 50，这里留点余量）。 */
    static final int PAGE_SIZE = 30;
    private static final String[] SORTS = {"relevance", "downloads", "follows", "newest", "updated"};
    private static final String[] SORT_LABELS = {"相关度", "下载量", "收藏数", "最新发布", "最近更新"};

    /** 当前阶段的可见条目（stage 0/1/2 共用，切阶段时整体替换）。 */
    final List<Map<String, Object>> items = new ArrayList<Map<String, Object>>();
    /** 选中的项目（stage 1 安装时要用它的 id/cfId/title）。 */
    Map<String, Object> project;
    private List<Map<String, Object>> searchItems;
    private String searchStatus;
    private int searchCursor;
    private int searchScroll;
    // 在 items 锁内更新；离开文件列表时让在途结果失效。
    private int filesRequest;

    int cursor;
    int scroll;

    // 版本向导的选择结果
    String mc = "";
    String loader = "vanilla";
    String loaderVersion = "";
    boolean snapshots;

    Browse(Mode mode, String type, String source) {
        this.mode = mode;
        this.type = type;
        this.source = source;
    }

    /** 内容类型 → 面板标题里的名词。 */
    static String typeLabel(String type) {
        String t = type == null ? "mod" : type.toLowerCase(Locale.ROOT);
        if ("resourcepack".equals(t)) {
            return "资源包";
        }
        if ("shader".equals(t)) {
            return "光影";
        }
        if ("modpack".equals(t)) {
            return "整合包";
        }
        return "模组";
    }

    static String sortId(int index) {
        return SORTS[Math.max(0, Math.min(SORTS.length - 1, index))];
    }

    static String sortLabel(int index) {
        return SORT_LABELS[Math.max(0, Math.min(SORT_LABELS.length - 1, index))];
    }

    static int sortCount() {
        return SORTS.length;
    }

    static String loaderLabel(String loader) {
        for (int i = 0; i < LOADERS.length; i++) {
            if (LOADERS[i].equals(loader)) {
                return LOADER_LABELS[i];
            }
        }
        return "原版";
    }

    static int loaderIndex(String loader) {
        for (int i = 0; i < LOADERS.length; i++) {
            if (LOADERS[i].equals(loader)) {
                return i;
            }
        }
        return 0;
    }

    static int loaderCount() {
        return LOADERS.length;
    }

    static String loaderAt(int index) {
        return LOADERS[Math.max(0, Math.min(LOADERS.length - 1, index))];
    }

    // ---------------------------------------------------------------- 内容浏览

    /** 后台搜索，结果写回 {@link #items}。 */
    void search(final Data data, final String query) {
        loading = true;
        failed = false;
        lastQuery = query == null ? "" : query;
        hasMore = false;
        status = "正在搜索" + typeLabel(type) + "：" + query + "（" + sortLabel(sortIndex) + "）";
        stage = 0;
        cursor = 0;
        scroll = 0;
        project = null;
        synchronized (items) {
            items.clear();
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    List<Map<String, Object>> found = data.searchContent(type, query, source,
                            sortIndex, 0, PAGE_SIZE);
                    synchronized (items) {
                        items.clear();
                        items.addAll(found);
                    }
                    hasMore = found.size() >= PAGE_SIZE;
                    status = found.isEmpty()
                            ? "没有找到" + typeLabel(type) + "（换个关键词，或按 m 换源 / s 换排序）"
                            : "找到 " + found.size() + " 个" + typeLabel(type) + " · " + source
                                    + " · " + sortLabel(sortIndex)
                                    + (hasMore ? " · n 加载更多" : "");
                } catch (Throwable error) {
                    failed = true;
                    status = "搜索失败：" + Data.shortMessage(error);
                } finally {
                    loading = false;
                }
            }
        }, "rtml-search").start();
    }

    /** 「加载更多」：追加下一页（不回顶部，光标留在原处）。 */
    void more(final Data data) {
        if (loading || !hasMore || mode != Mode.CONTENT || stage != 0) {
            return;
        }
        final int offset;
        synchronized (items) {
            offset = items.size();
        }
        loading = true;
        status = "正在加载更多" + typeLabel(type) + "（已有 " + offset + " 个）…";
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    List<Map<String, Object>> found = data.searchContent(type, lastQuery, source,
                            sortIndex, offset, PAGE_SIZE);
                    synchronized (items) {
                        items.addAll(found);
                    }
                    hasMore = found.size() >= PAGE_SIZE;
                    status = found.isEmpty()
                            ? "没有更多了（共 " + offset + " 个）"
                            : "已显示 " + (offset + found.size()) + " 个" + typeLabel(type)
                                    + (hasMore ? " · n 继续" : " · 到底了");
                } catch (Throwable error) {
                    status = "加载更多失败，按 n 重试：" + Data.shortMessage(error);
                } finally {
                    loading = false;
                }
            }
        }, "rtml-more").start();
    }

    /** 换排序：同一个关键词按新排序再搜一次。 */
    void cycleSort() {
        sortIndex = (sortIndex + 1) % SORTS.length;
    }

    /** 进入某个项目的文件列表（后台拉取）。 */
    void openFiles(final Data data, final Map<String, Object> picked) {
        final int request;
        synchronized (items) {
            request = ++filesRequest;
            searchItems = new ArrayList<Map<String, Object>>(items);
            searchStatus = status;
            searchCursor = cursor;
            searchScroll = scroll;
            project = picked;
            loading = true;
            failed = false;
            status = "正在读取 " + str(picked.get("title")) + " 的文件…";
            stage = 1;
            cursor = 0;
            scroll = 0;
            items.clear();
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final List<Map<String, Object>> files =
                            data.contentFiles(type, source, picked);
                    synchronized (items) {
                        if (request != filesRequest) return;
                        items.addAll(files);
                        status = files.isEmpty()
                                ? "没有匹配当前实例的文件（可能不支持这个游戏版本/加载器）"
                                : files.size() + " 个文件";
                    }
                } catch (Throwable error) {
                    synchronized (items) {
                        if (request != filesRequest) return;
                        failed = true;
                        status = "读取文件列表失败：" + Data.shortMessage(error);
                    }
                } finally {
                    synchronized (items) {
                        if (request == filesRequest) loading = false;
                    }
                }
            }
        }, "rtml-files").start();
    }

    void backToSearch() {
        synchronized (items) {
            filesRequest++;
            items.clear();
            if (searchItems != null) items.addAll(searchItems);
            searchItems = null;
            project = null;
            cursor = searchCursor;
            scroll = searchScroll;
            status = searchStatus;
            stage = 0;
            failed = false;
            loading = false;
        }
    }

    /** 从某个项目/文件发起安装。返回给用户看的一句话。 */
    String install(Data data, Map<String, Object> file) {
        final Map<String, Object> target = project == null ? new LinkedHashMap<String, Object>() : project;
        if ("modpack".equals(type)) {
            data.installModpackOnline(source, str(target.get("id")), str(file.get("id")),
                    num(file.get("cfFileId")), num(file.get("cfId")) > 0
                            ? num(file.get("cfId")) : num(target.get("cfId")), str(target.get("title")));
            return "正在安装整合包 " + str(target.get("title"));
        }
        data.installContent(type, source, target, file);
        return "正在安装 " + str(target.get("title"));
    }

    // ---------------------------------------------------------------- 版本向导

    /** 后台拉取远程版本列表。 */
    void loadVersions(final Data data) {
        loading = true;
        failed = false;
        stage = 0;
        cursor = 0;
        scroll = 0;
        status = "正在获取版本列表…";
        synchronized (items) {
            items.clear();
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    List<Map<String, Object>> list = data.remoteVersionList(snapshots);
                    synchronized (items) {
                        items.clear();
                        items.addAll(list);
                    }
                    status = list.size() + " 个可安装版本 · "
                            + (snapshots ? "含快照" : "仅正式版") + "（t 切换）";
                } catch (Throwable error) {
                    failed = true;
                    status = "获取版本列表失败：" + Data.shortMessage(error);
                } finally {
                    loading = false;
                }
            }
        }, "rtml-versions").start();
    }

    /** 后台拉取某个 MC 版本的加载器版本。 */
    void loadLoaderVersions(final Data data) {
        loading = true;
        failed = false;
        stage = 2;
        cursor = 0;
        scroll = 0;
        status = "正在查询 " + loader + " 的版本…";
        synchronized (items) {
            items.clear();
            items.add(autoEntry());
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    List<Map<String, Object>> list = data.loaderVersionList(loader, mc);
                    synchronized (items) {
                        items.clear();
                        items.add(autoEntry());
                        items.addAll(list);
                    }
                    status = loader + " · " + mc + "：" + list.size() + " 个版本（第 1 项为自动选择）";
                } catch (Throwable error) {
                    failed = true;
                    status = "查询加载器版本失败：" + Data.shortMessage(error);
                } finally {
                    loading = false;
                }
            }
        }, "rtml-loader-versions").start();
    }

    private static Map<String, Object> autoEntry() {
        Map<String, Object> auto = new LinkedHashMap<String, Object>();
        auto.put("id", "");
        auto.put("label", "自动选择（推荐）");
        return auto;
    }

    /** 当前条目在该阶段能否直接进入下一步。 */
    static String str(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    static long num(Object value) {
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        try {
            return Long.parseLong(str(value).trim());
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }

    /** 面板顶部标题。 */
    String title() {
        if (mode == Mode.VERSION) {
            switch (stage) {
                case 1:
                    return "安装版本 · " + mc + " · 选加载器";
                case 2:
                    return "安装版本 · " + mc + " · " + loader;
                default:
                    return "安装版本 · 选 Minecraft 版本";
            }
        }
        if (stage == 1) {
            return typeLabel(type) + " · " + str(project == null ? null : project.get("title")) + " · 选文件";
        }
        return "在线安装" + typeLabel(type) + " · " + source;
    }

    /** 底部按键提示。 */
    String hints() {
        if (loading) {
            return "正在加载…  Esc 返回";
        }
        if (mode == Mode.VERSION) {
            switch (stage) {
                case 0:
                    return "j/k 移动 · Enter 选版本 · t 正式版/快照 · r 刷新 · Esc 关闭";
                case 1:
                    return "j/k 选加载器 · Enter 下一步（原版直接安装）· Esc 返回版本";
                default:
                    return "j/k 选加载器版本 · Enter 开始安装 · Esc 返回加载器";
            }
        }
        if (stage == 1) {
            return "j/k 移动 · Enter 安装这个文件 · m 换源 · Esc 返回结果";
        }
        return loading ? "正在搜索…  Esc 关闭"
                : "j/k 移动 · Enter 看文件 · m 换源 · s 换排序 · n 加载更多 · Esc 关闭";
    }

    /** 一次性把状态列表拷出来（绘制时用，避免并发修改）。 */
    List<Map<String, Object>> snapshotItems() {
        synchronized (items) {
            return new ArrayList<Map<String, Object>>(items);
        }
    }

    /** 用户按 m 换源后可以重新搜索；调用方负责重新发起。 */
    void toggleSource() {
        source = "modrinth".equals(source) ? "curseforge" : "modrinth";
    }

    /** 当前光标条目（可能是 null）。 */
    Map<String, Object> current(List<Map<String, Object>> view) {
        if (view.isEmpty()) {
            return null;
        }
        return view.get(Math.max(0, Math.min(view.size() - 1, cursor)));
    }

    /** Facade 里内容类型名与 TUI 标签一致，这里只是防止拼错。 */
    static String facadeType(String type) {
        String t = type == null ? "mod" : type.toLowerCase(Locale.ROOT);
        if ("resourcepack".equals(t) || "shader".equals(t) || "modpack".equals(t)) {
            return t;
        }
        return "mod";
    }
}
