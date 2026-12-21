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

import com.forgottenmelody.auth.Account;
import com.forgottenmelody.mc.DownloadSource;
import com.forgottenmelody.mc.DownloadSources;
import com.forgottenmelody.mc.Isolation;
import com.forgottenmelody.mc.MinecraftLauncher;
import com.forgottenmelody.mc.Mods;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * RTML 风格终端界面。
 *
 * <p>布局照搬上游 RTML：左侧实例栏、右侧「标题栏 + 内容区」、底部账号/状态栏、
 * 浮层提示；配色走 ratatui-themekit 的内置主题；动效在终端里退化为
 * 「只重绘变化的单元格」（{@link Screen#render}）。业务全部来自 launcher-core，
 * 因此这个模块只需要 launcher-core.jar 就能跑。
 */
final class App {

    private static final String[] THEMES = {
            "gruvbox", "dracula", "nord", "catppuccin", "tokyo-night",
            "one-dark", "solarized", "rose-pine", "terminal"
    };

    private enum View {
        HOME("启动"), VERSIONS("版本"), CONTENT("内容"), ACCOUNTS("账号"),
        SETTINGS("设置"), PLUGINS("插件管理与商店"), PLUGIN_UI("插件界面"), LOGS("日志"), HELP("帮助");

        final String label;

        View(String label) {
            this.label = label;
        }
    }

    private final Data data;
    private final Terminal terminal;
    private final boolean colorless;
    private Theme theme;
    private String themeName = "gruvbox";
    private Screen screen;
    private int width = 100;
    private int height = 34;

    private View view = View.HOME;
    private int cursor;
    private int listScroll;
    private int contentTab;
    /** 帮助页滚动位置（键位表比一屏长，早先下半截被静默切掉）。 */
    private int helpScroll;
    private int contentCursor;
    private int contentScroll;
    private int settingsCursor;
    private int pluginCursor;
    private boolean pluginStore;
    private boolean pluginSystemEnabled;
    private String pluginDirectory = "";
    private List<Object> pluginRows = java.util.Collections.emptyList();
    private List<Map<String, Object>> pluginUiRows = java.util.Collections.emptyList();
    private int pluginUiCursor;
    private String pluginUiText = "";
    private volatile String pluginResult;
    private boolean pluginBusy;
    private Runnable pluginAction;
    private int logScroll;
    private String selectedId = "";

    private String toast = "";
    private long toastUntil;
    private boolean quitConfirm;

    /** 浏览面板（在线安装 / 版本向导）；null 表示没打开。 */
    private Browse browse;

    private String overlay;
    private String overlayTitle = "";
    private String overlayLabel = "";
    private String overlayValue = "";
    private int overlayAction;
    private String archiveTarget = "";

    // 主区域几何（drawBody 里算，各视图共用）
    private int contentX;
    private int contentY;
    private int contentW;
    private int contentH;

    App(Data data, Terminal terminal, boolean colorless) {
        this.data = data;
        this.terminal = terminal;
        this.colorless = colorless;
        this.theme = Theme.load(null, colorless);
        this.themeName = "gruvbox";
    }

    // ------------------------------------------------------------------ 主循环

    void run() {
        terminal.start();
        try {
            while (true) {
                draw();
                String key = terminal.readKey(200);
                if (key == null) {
                    tick();
                    continue;
                }
                handle(key);
                if (!isRunning()) {
                    break;
                }
            }
        } finally {
            terminal.stop();
        }
    }

    private boolean alive = true;

    private boolean isRunning() {
        return alive;
    }

    private void tick() {
        String result = pluginResult;
        if (result != null) {
            pluginResult = null;
            pluginBusy = false;
            if (view == View.PLUGINS) refreshPlugins();
            toast(result);
        }
        if (toastUntil > 0 && System.currentTimeMillis() > toastUntil) {
            toastUntil = 0;
            toast = "";
        }
    }

    private void toast(String text) {
        toast = text;
        toastUntil = System.currentTimeMillis() + 2600;
    }

    // ------------------------------------------------------------------ 绘制

    private void draw() {
        int[] size = terminal.size();
        if (size[0] != width || size[1] != height || screen == null) {
            width = size[0];
            height = size[1];
            terminal.write("\u001b[2J");
            screen = new Screen(theme, width, height);
        }
        screen.clear(theme.background());
        drawHeader();
        drawBody();
        drawBottom();
        if (toastUntil > 0 && !toast.isEmpty()) {
            drawToast();
        }
        if (browse != null) {
            drawBrowse();
        }
        if (overlay != null) {
            drawOverlay();
        }
        if (quitConfirm) {
            drawQuit();
        }
        if (terminal.plain()) {
            screen.dump(terminal);
        } else {
            screen.render(terminal);
        }
        terminal.flush();
    }

    /** 只画一帧（CI 快照 / 重定向）：不进入交互循环。 */
    void snapshotOnce(int w, int h) {
        terminal.forceSize(w, h);
        width = w;
        height = h;
        screen = new Screen(theme, width, height);
        draw();
    }

    void setTheme(String name) {
        if (name == null || name.trim().isEmpty()) {
            return;
        }
        themeName = name.trim();
        theme = Theme.of(themeName, colorless);
        screen = null;
    }

    /** 快照用：切换初始页面（home/versions/content/accounts/settings/logs/help）。 */
    void setView(String name) {
        if (name == null) {
            return;
        }
        String key = name.trim().toLowerCase(java.util.Locale.ROOT);
        for (View candidate : View.values()) {
            if (candidate.name().toLowerCase(java.util.Locale.ROOT).equals(key)) {
                view = candidate;
                if (view == View.PLUGINS) refreshPlugins();
                return;
            }
        }
    }

    private void drawHeader() {
        screen.fill(0, 0, width, 1, theme.surface());
        String brand = " ♪ 未尽之弦 ";
        int x = screen.text(1, 0, brand, width - 4, new Screen.Style(theme.accent(), theme.surface(), true));
        String version = "RTML TUI · " + MinecraftLauncher.LAUNCHER_VERSION
                + " " + MinecraftLauncher.LAUNCHER_CHANNEL;
        x = screen.text(x, 0, version, Math.max(0, width - x - 30), new Screen.Style(theme.textDim(), theme.surface()));

        Account account = data.account();
        String who = "● " + account.name + "  " + typeLabel(account);
        int whoW = Screen.width(who);
        int mem = data.config.getMemoryMb();
        String memory = "内存 " + mem + " / " + data.totalMemoryMb() + " MB ";
        int memW = Screen.width(memory);
        int right = width - 2;
        if (right - memW > x + 4) {
            screen.text(right - memW + 1, 0, memory, memW + 1,
                    new Screen.Style(theme.textDim(), theme.surface()));
            right -= memW + 2;
        }
        if (right - whoW > x + 2) {
            screen.text(right - whoW + 1, 0, who, whoW + 1,
                    new Screen.Style(theme.textBright(), theme.surface()));
        }
    }

    private void drawBody() {
        int top = 1;
        int bodyH = Math.max(0, height - 3);
        if (bodyH < 4) {
            return;
        }
        int sideW = Math.min(36, Math.max(22, width * 22 / 100));
        if (width < 58) {
            sideW = Math.max(16, width / 3);
        }
        int mainX = sideW + 1;
        int mainW = width - mainX;
        if (mainW < 10) {
            return;
        }
        drawSidebar(0, top, sideW, bodyH);
        // 右侧标题栏 + 内容区
        String title = viewTitle();
        String subtitle = viewSubtitle();
        int boxW = mainW;
        screen.box(mainX, top, boxW, 3, null,
                new Screen.Style(theme.border(), theme.background()));
        screen.text(mainX + 2, top + 1, title, Math.max(4, boxW - 4),
                new Screen.Style(theme.accent(), theme.background(), true));
        int subW = Screen.width(subtitle);
        if (subW + Screen.width(title) + 6 < boxW) {
            int sx = mainX + boxW - subW - 2;
            screen.text(sx, top + 1, subtitle, subW,
                    new Screen.Style(theme.textDim(), theme.background()));
        }

        int contentTop = top + 3;
        int contentHeight = bodyH - 3;
        contentX = mainX + 2;
        contentY = contentTop + 1;
        contentW = boxW - 4;
        contentH = Math.max(0, contentHeight - 2);
        screen.box(mainX, contentTop, boxW, contentHeight, null,
                new Screen.Style(theme.border(), theme.background()));
        if (contentH <= 0 || contentW <= 0) {
            return;
        }
        switch (view) {
            case HOME:
                drawHome();
                break;
            case VERSIONS:
                drawVersions();
                break;
            case CONTENT:
                drawContent();
                break;
            case ACCOUNTS:
                drawAccounts();
                break;
            case PLUGINS:
                drawPlugins();
                break;
            case PLUGIN_UI:
                drawPluginUi();
                break;
            case SETTINGS:
                drawSettings();
                break;
            case LOGS:
                drawLogs();
                break;
            default:
                drawHelp();
                break;
        }
    }

    private void drawSidebar(int x, int y, int w, int h) {
        int count = data.instances.size();
        screen.box(x, y, w, h, "实例 · " + count,
                new Screen.Style(theme.border(), theme.background()));
        int rowH = h >= 12 ? 2 : 1;
        int capacity = Math.max(1, (h - 2) / rowH);
        clampCursor();
        if (cursor < listScroll) {
            listScroll = cursor;
        } else if (cursor >= listScroll + capacity) {
            listScroll = cursor - capacity + 1;
        }
        if (listScroll < 0) {
            listScroll = 0;
        }
        int maxScroll = Math.max(0, count - capacity);
        if (listScroll > maxScroll) {
            listScroll = maxScroll;
        }
        int inner = w - 2;
        int row = y + 1;
        for (int i = listScroll; i < Math.min(count, listScroll + capacity); i++) {
            Data.Entry entry = data.instances.get(i);
            boolean active = i == cursor;
            boolean current = entry.id.equals(selectedId);
            int fg = active ? theme.accent() : current ? theme.textBright() : theme.text();
            if (active) {
                screen.fill(x + 1, row, inner, rowH, theme.surface());
            }
            String marker = active ? "▸ " : current ? "▪ " : "  ";
            int tx = x + 1;
            screen.text(tx, row, marker + Screen.clip(entry.id, inner - 2), inner,
                    new Screen.Style(fg, active ? theme.surface() : theme.background(),
                            active || current));
            if (rowH == 2) {
                String meta = "  " + loaderLabel(entry.loader) + " · "
                        + (entry.incomplete ? "未装完" : entry.mods + " 模组");
                int metaFg = entry.incomplete ? theme.error() : theme.textDim();
                screen.text(tx, row + 1, Screen.clip(meta, inner - 1),
                        inner, new Screen.Style(metaFg, active ? theme.surface() : theme.background()));
            }
            row += rowH;
        }
        if (count == 0) {
            screen.text(x + 2, y + 2, "没有本地版本", inner - 1,
                    new Screen.Style(theme.textDim(), theme.background()));
        }
    }

    private void drawHome() {
        Data.Entry entry = selected();
        int x = contentX;
        int y = contentY;
        int w = contentW;
        Account account = data.account();
        if (entry == null) {
            textAt(x, y, "还没有安装任何版本", w, theme.textBright(), true);
            textAt(x, y + 2, "按 i 安装一个版本，", w, theme.textDim(), false);
            textAt(x, y + 3, "或把设置里的游戏目录指向已有的 .minecraft。", w, theme.textDim(), false);
            return;
        }
        String title = Screen.clip(entry.id, w);
        screen.text(x, y, title, w,
                new Screen.Style(theme.textBright(), theme.background(), true));
        String line = loaderLabel(entry.loader) + " · Minecraft " + (entry.mcVersion.isEmpty() ? entry.id : entry.mcVersion)
                + " · " + javaLabel(entry);
        textAt(x, y + 1, line, w, theme.textDim(), false);

        int row = y + 3;
        row = kv(x, row, w, "加载器", loaderLabel(entry.loader));
        row = kv(x, row, w, "游戏版本", entry.mcVersion.isEmpty() ? entry.id : entry.mcVersion);
        row = kv(x, row, w, "实例目录", entry.incomplete ? "（未完成安装）" : data.instanceDir(entry).getAbsolutePath());
        row = kv(x, row, w, "版本隔离", Isolation.label(data.config.getIsolation()));
        row = kv(x, row, w, "模组", entry.mods + " 个已启用/禁用文件");
        row = kv(x, row, w, "账号", account.name + "（" + typeLabel(account) + "）");

        row = Math.max(row + 1, y + contentH / 2);
        if (row + 2 <= y + contentH) {
            String label = entry.incomplete ? " 需要先校验/修复 " : " Enter 启动游戏   g 生成脚本 ";
            int bw = Screen.width(label) + 2;
            int bg = entry.incomplete ? theme.error() : theme.accent();
            screen.fill(x, row, Math.min(bw, w), 1, bg);
            screen.text(x + 1, row, label, Math.min(bw, w) - 1,
                    new Screen.Style(theme.background(), bg, true));
            screen.text(x + Math.min(bw, w) + 2, row, "d 打开实例目录",
                    Math.max(0, w - Math.min(bw, w) - 2),
                    new Screen.Style(theme.textDim(), theme.background()));
            row += 2;
        }
        if (row < y + contentH) {
            textAt(x, row, "最近日志", w, theme.textDim(), true);
            row++;
        }
        String[] tail = data.logTail(4).split("\r?\n");
        for (int i = 0; i < tail.length && row < y + contentH; i++, row++) {
            textAt(x, row, tail[i], w, theme.textDim(), false);
        }
    }

    private void drawVersions() {
        int x = contentX;
        int y = contentY;
        int w = contentW;
        int listH = contentH - 2;
        if (listH <= 0) {
            return;
        }
        int nameW = Math.max(12, w * 38 / 100);
        int loaderW = Math.max(8, w * 16 / 100);
        int mcW = Math.max(8, w * 16 / 100);
        // 表头
        screen.fill(x, y, w, 1, theme.surface());
        screen.text(x + 1, y, "版本", nameW, new Screen.Style(theme.textDim(), theme.surface(), true));
        screen.text(x + 1 + nameW, y, "加载器", loaderW, new Screen.Style(theme.textDim(), theme.surface(), true));
        screen.text(x + 1 + nameW + loaderW, y, "MC", mcW, new Screen.Style(theme.textDim(), theme.surface(), true));
        int sizeX = x + 1 + nameW + loaderW + mcW;
        screen.text(sizeX, y, "Java / 模组 / 状态", Math.max(0, w - (sizeX - x)),
                new Screen.Style(theme.textDim(), theme.surface(), true));

        clampCursor();
        int capacity = listH - 1;
        if (cursor < listScroll) {
            listScroll = cursor;
        } else if (cursor >= listScroll + capacity) {
            listScroll = cursor - capacity + 1;
        }
        int row = y + 1;
        for (int i = listScroll; i < Math.min(data.instances.size(), listScroll + capacity); i++) {
            Data.Entry entry = data.instances.get(i);
            boolean active = i == cursor;
            int bg = active ? theme.surface() : theme.background();
            if (active) {
                screen.fill(x, row, w, 1, bg);
            }
            int fg = active ? theme.accent() : theme.text();
            screen.text(x + 1, row, (active ? "▸ " : "  ") + Screen.clip(entry.id, nameW - 3), nameW,
                    new Screen.Style(fg, bg, active));
            screen.text(x + 1 + nameW, row, Screen.clip(loaderLabel(entry.loader), loaderW - 1), loaderW,
                    new Screen.Style(active ? fg : theme.textDim(), bg));
            screen.text(x + 1 + nameW + loaderW, row,
                    entry.incomplete ? "-" : Screen.clip(entry.mcVersion, mcW - 1), mcW,
                    new Screen.Style(active ? fg : theme.textDim(), bg));
            String status = entry.incomplete ? "未完成安装"
                    : (entry.javaMajor > 0 ? "Java " + entry.javaMajor : "Java ?")
                    + " · " + entry.mods + " 模组";
            screen.text(sizeX, row, Screen.clip(status, Math.max(0, w - (sizeX - x))),
                    Math.max(0, w - (sizeX - x)),
                    new Screen.Style(entry.incomplete ? theme.error() : theme.textDim(), bg));
            row++;
        }
    }

    private void drawContent() {
        int x = contentX;
        int y = contentY;
        int w = contentW;
        Data.Entry entry = selected();
        if (entry == null) {
            textAt(x, y, "没有选中版本", w, theme.textDim(), false);
            return;
        }
        java.util.Map<String, Integer> counts = data.counts(entry);
        String[] tabs = {
                "模组 " + counts.get("mod"),
                "资源包 " + counts.get("resourcepack"),
                "光影 " + counts.get("shader"),
                "存档 " + counts.get("world"),
                "截图 " + counts.get("screenshot"),
                "整合包"
        };
        int tx = x;
        for (int i = 0; i < tabs.length; i++) {
            boolean active = i == contentTab;
            String text = (active ? " " : " ") + tabs[i] + (active ? " " : " ");
            int tw = Screen.width(text);
            int fg = active ? theme.background() : theme.textDim();
            int bg = active ? theme.accent() : theme.background();
            screen.fill(tx, y, tw, 1, bg);
            screen.text(tx, y, text, tw, new Screen.Style(fg, bg, active));
            tx += tw + 1;
            if (tx >= x + w) {
                break;
            }
        }
        String path = data.instanceDir(entry).getAbsolutePath();
        textAt(x, y + 1, path, w, theme.textDim(), false);

        int listTop = y + 2;
        int listH = contentH - 2;
        if (listH <= 0) {
            return;
        }
        if (contentTab != 0) {
            List<Map<String, Object>> files = data.files(entry, contentTab);
            if (files.isEmpty()) {
                if (contentTab == 5) {
                    // 整合包不是「实例目录里的文件」：装完会变成一个**新实例**，
                    // 所以这一页只放安装入口，不列文件。
                    textAt(x, listTop, "整合包会安装成一个新实例，装完自动切过去", w,
                            theme.text(), false);
                    textAt(x, listTop + 1, "里面列出的模组会一并下载，不必再手动补依赖", w,
                            theme.textDim(), false);
                    textAt(x, listTop + 3, "s 在线搜索整合包（Modrinth / CurseForge）", w,
                            theme.textDim(), false);
                    textAt(x, listTop + 4, "k 安装本地 .zip / .mrpack · p 看已安装实例", w,
                            theme.textDim(), false);
                    return;
                }
                textAt(x, listTop + 1, "这个分类还没有文件", w, theme.textDim(), false);
                textAt(x, listTop + 2, "s 在线搜索安装 · k 安装本地文件 · d 打开目录 · Delete 删除",
                        w, theme.textDim(), false);
                return;
            }
            if (contentCursor >= files.size()) {
                contentCursor = files.size() - 1;
            }
            int cap = listH - 1;
            if (contentCursor < contentScroll) {
                contentScroll = contentCursor;
            } else if (contentCursor >= contentScroll + cap) {
                contentScroll = contentCursor - cap + 1;
            }
            int row = listTop;
            for (int i = contentScroll; i < Math.min(files.size(), contentScroll + cap); i++) {
                Map<String, Object> f = files.get(i);
                boolean active = i == contentCursor;
                int bg = active ? theme.surface() : theme.background();
                if (active) {
                    screen.fill(x, row, w, 1, bg);
                }
                String name = String.valueOf(f.get("name"));
                Object size = f.get("size");
                long bytes = size instanceof Number ? ((Number) size).longValue() : 0L;
                String kind = contentTab == 3 ? "存档" : contentTab == 4 ? "截图" : "文件";
                screen.text(x + 1, row, kind, 5, new Screen.Style(theme.textDim(), bg));
                int nameW = Math.max(8, w - 20);
                screen.text(x + 7, row, Screen.clip(name, nameW), nameW,
                        new Screen.Style(active ? theme.accent() : theme.text(), bg, active));
                screen.text(x + w - 12, row, Screen.clip(formatSize(bytes), 11), 12,
                        new Screen.Style(theme.textDim(), bg));
                row++;
            }
            return;
        }
        List<Mods.ModFile> mods = data.mods(entry);
        if (mods.isEmpty()) {
            textAt(x, listTop + 1, "这个实例还没有模组", w, theme.textDim(), false);
            textAt(x, listTop + 2, "把 .jar 放进 " + Mods.modsDir(data.instanceDir(entry), false).getAbsolutePath(),
                    w, theme.textDim(), false);
            return;
        }
        if (contentCursor >= mods.size()) {
            contentCursor = mods.size() - 1;
        }
        int capacity = listH - 1;
        if (contentCursor < contentScroll) {
            contentScroll = contentCursor;
        } else if (contentCursor >= contentScroll + capacity) {
            contentScroll = contentCursor - capacity + 1;
        }
        int row = listTop;
        for (int i = contentScroll; i < Math.min(mods.size(), contentScroll + capacity); i++) {
            Mods.ModFile mod = mods.get(i);
            boolean active = i == contentCursor;
            int bg = active ? theme.surface() : theme.background();
            if (active) {
                screen.fill(x, row, w, 1, bg);
            }
            String flag = mod.enabled ? "[✓]" : "[ ]";
            int fg = mod.enabled ? (active ? theme.accent() : theme.text()) : theme.textDim();
            screen.text(x + 1, row, flag, 4, new Screen.Style(mod.enabled ? theme.success() : theme.textDim(), bg));
            int nameW = Math.max(8, w - 18);
            screen.text(x + 5, row, Screen.clip(mod.label(), nameW), nameW, new Screen.Style(fg, bg, active));
            String loader = mod.loader == null ? "" : mod.loader;
            screen.text(x + w - 12, row, Screen.clip(loader, 11), 12,
                    new Screen.Style(theme.textDim(), bg));
            row++;
        }
    }

    private void deleteContent(Data.Entry entry) {
        if (contentTab == 0) {
            List<Mods.ModFile> mods = data.mods(entry);
            if (mods.isEmpty()) {
                toast("没有可删除的模组");
                return;
            }
            if (contentCursor >= mods.size()) {
                contentCursor = mods.size() - 1;
            }
            Mods.ModFile mod = mods.get(contentCursor);
            if (data.deleteContent(entry, 0, mod.fileName())) {
                entry.mods = data.countMods(data.instanceDir(entry), false);
                toast("已删除模组 " + mod.label());
            }
            return;
        }
        List<Map<String, Object>> files = data.files(entry, contentTab);
        if (files.isEmpty()) {
            toast("没有可删除的文件");
            return;
        }
        if (contentCursor >= files.size()) {
            contentCursor = files.size() - 1;
        }
        Map<String, Object> file = files.get(contentCursor);
        String name = String.valueOf(file.get("name"));
        if (data.deleteContent(entry, contentTab, name)) {
            toast("已删除 " + name);
        }
    }

    private static String formatSize(long bytes) {
        if (bytes >= 1024L * 1024L * 1024L) {
            return String.format(java.util.Locale.ROOT, "%.1f GB", bytes / 1073741824.0);
        }
        if (bytes >= 1024L * 1024L) {
            return String.format(java.util.Locale.ROOT, "%.1f MB", bytes / 1048576.0);
        }
        if (bytes >= 1024L) {
            return Math.round(bytes / 1024.0) + " KB";
        }
        return bytes + " B";
    }

    private static String tabKey(int tab) {
        switch (tab) {
            case 1:
                return "resourcepack";
            case 2:
                return "shader";
            case 3:
                return "world";
            default:
                return "screenshot";
        }
    }

    private void drawAccounts() {
        int x = contentX;
        int y = contentY;
        int w = contentW;
        List<Account> accounts = data.accounts.all();
        Account selected = data.accounts.selected();
        if (accounts.isEmpty()) {
            textAt(x, y, "还没有账号", w, theme.textBright(), true);
            textAt(x, y + 2, "按 n 建离线账号；按 w 微软正版登录；按 e 外置登录。", w, theme.textDim(), false);
            return;
        }
        if (settingsCursor >= accounts.size()) {
            settingsCursor = accounts.size() - 1;
        }
        int row = y;
        for (int i = 0; i < accounts.size() && row < y + contentH; i++, row++) {
            Account account = accounts.get(i);
            boolean active = i == settingsCursor;
            boolean current = selected != null && selected.sameIdentity(account);
            int bg = active ? theme.surface() : theme.background();
            if (active) {
                screen.fill(x, row, w, 1, bg);
            }
            screen.text(x + 1, row, current ? "● " : "○ ", 4,
                    new Screen.Style(current ? theme.success() : theme.textDim(), bg));
            screen.text(x + 3, row, account.name, Math.max(10, w / 2),
                    new Screen.Style(active ? theme.accent() : theme.text(), bg, active));
            screen.text(x + 3 + Math.max(10, w / 2), row, typeLabel(account), 12,
                    new Screen.Style(theme.textDim(), bg));
            String id = account.uuid == null ? "" : account.uuid;
            if (id.length() > 8) {
                id = id.substring(0, 8);
            }
            screen.text(x + w - 10, row, id, 9, new Screen.Style(theme.textDim(), bg));
        }
        String hint = data.microsoftHint();
        if (hint.isEmpty()) {
            hint = "Enter 设为当前 · n 离线 · e 外置登录 · w 微软正版 · x 删除";
        }
        textAt(x, y + contentH - 1, hint, w, theme.textDim(), false);
    }

    private void refreshPlugins() {
        if (pluginBusy) return;
        try {
            Map<String, Object> installed = data.facade.plugins.installed();
            pluginSystemEnabled = Boolean.TRUE.equals(installed.get("enabled"));
            pluginDirectory = com.forgottenmelody.util.Json.str(installed.get("directory"));
            pluginRows = pluginStore ? data.facade.plugins.catalog()
                    : com.forgottenmelody.util.Json.list(installed.get("items"));
            pluginCursor = Math.max(0, Math.min(pluginCursor, pluginRows.size() - 1));
        } catch (Exception e) {
            pluginRows = java.util.Collections.emptyList();
            toast(Data.shortMessage(e));
        }
    }

    private void refreshPluginUi() {
        pluginUiRows = com.forgottenmelody.api.FacadePlugins.uiItems("tui");
        pluginUiCursor = Math.max(0, Math.min(pluginUiCursor, pluginUiRows.size() - 1));
    }

    private void drawPluginUi() {
        int x = contentX + 2, y = contentY + 1, w = Math.max(1, contentW - 4);
        textAt(x, y, "插件界面", w, theme.accent(), true);
        textAt(x, y + 1, "Enter 打开页面或执行按钮 · r 刷新 · Esc 返回", w, theme.text(), false);
        if (!pluginUiText.isEmpty()) {
            String[] lines = pluginUiText.split("\\n", -1);
            for (int i = 0; i < lines.length && y + 3 + i < contentY + contentH; i++)
                textAt(x, y + 3 + i, lines[i], w, theme.textBright(), false);
        } else {
            int capacity = Math.max(0, contentH - 5);
            int first = Math.max(0, pluginUiCursor - Math.max(0, capacity - 1));
            for (int i = first; i < Math.min(first + capacity, pluginUiRows.size()); i++) {
                Map<String, Object> item = pluginUiRows.get(i);
                String label = item.get("plugin") + " · " + item.get("title");
                textAt(x, y + 3 + i - first, (i == pluginUiCursor ? "> " : "  ") + label,
                        w, i == pluginUiCursor ? theme.accent() : theme.text(), i == pluginUiCursor);
            }
            if (pluginUiRows.isEmpty()) textAt(x, y + 3, "没有已注册的插件界面", w, theme.textDim(), false);
        }
    }

    private void pluginUiKey(String key) {
        if ("esc".equals(key)) { view = View.PLUGINS; pluginUiText = ""; return; }
        if ("r".equals(key)) { refreshPluginUi(); return; }
        if ("up".equals(key)) pluginUiCursor = Math.max(0, pluginUiCursor - 1);
        else if ("down".equals(key)) pluginUiCursor = Math.max(0, Math.min(pluginUiRows.size() - 1, pluginUiCursor + 1));
        else if ("enter".equals(key) && !pluginUiRows.isEmpty()) {
            Map<String, Object> item = pluginUiRows.get(pluginUiCursor);
            if ("page".equals(item.get("type"))) pluginUiText = String.valueOf(item.get("text"));
            else {
                boolean sent = com.forgottenmelody.api.FacadePlugins.activateUi("tui",
                        String.valueOf(item.get("plugin")), String.valueOf(item.get("id")));
                toast(sent ? "已发送给插件" : "插件操作已失效或正在忙");
            }
        }
    }

    private void drawPlugins() {
        int x = contentX + 2, y = contentY + 1, w = Math.max(1, contentW - 4);
        textAt(x, y, pluginStore ? "插件商店" : "已安装 · 系统" + (pluginSystemEnabled ? "启用" : "停用"), w, theme.accent(), true);
        textAt(x, y + 1, "Tab 切换 · Enter " + (pluginStore ? "安装" : "启用/禁用") + " · Delete 卸载", w, theme.text(), false);
        textAt(x, y + 2, "s 切换系统 · i 本地安装 · u 插件界面 · r 刷新", w, theme.text(), false);
        textAt(x, y + 3, pluginBusy ? "正在处理…" : "仅启用可信插件：Java 插件与启动器同 JVM，不是沙箱。", w, theme.textDim(), false);
        if (!pluginStore && !pluginDirectory.isEmpty()) {
            textAt(x, y + 4, "扫描目录：" + pluginDirectory, w, theme.textDim(), false);
        }
        int capacity = Math.max(0, contentH - 7);
        int first = Math.max(0, pluginCursor - Math.max(0, capacity - 1));
        for (int i = first; i < Math.min(first + capacity, pluginRows.size()); i++) {
            Map<String, Object> item = com.forgottenmelody.util.Json.obj(pluginRows.get(i));
            String state = pluginStore ? "" : Boolean.TRUE.equals(item.get("disabled")) ? " · 禁用" : " · " + item.get("state");
            String lang = "java".equals(item.get("language")) ? " [Java]" : "";
            textAt(x, y + 5 + i - first, (i == pluginCursor ? "> " : "  ") + item.get("name") + " · " + item.get("version") + lang + state,
                    w, i == pluginCursor ? theme.accent() : theme.text(), i == pluginCursor);
        }
    }

    private interface PluginOperation { void run() throws Exception; }

    private void runPluginAction(PluginOperation operation) {
        if (pluginBusy) return;
        pluginBusy = true;
        Thread worker = new Thread(() -> {
            try {
                operation.run();
                pluginResult = "插件操作完成";
            } catch (Exception e) {
                pluginResult = "插件操作失败：" + Data.shortMessage(e);
            }
        }, "tui-plugin-action");
        worker.start();
    }

    private void confirmPlugin(String title, PluginOperation action) {
        pluginAction = () -> runPluginAction(action);
        openInput(16, title, "输入 yes 确认，Esc 取消", "");
    }

    private void pluginKey(String key) {
        if ("esc".equals(key)) { view = View.HOME; return; }
        if (pluginBusy) return;
        if ("tab".equals(key) || "left".equals(key) || "right".equals(key)) {
            pluginStore = !pluginStore;
            pluginCursor = 0;
            refreshPlugins();
        } else if ("u".equals(key)) {
            view = View.PLUGIN_UI;
            pluginUiText = "";
            refreshPluginUi();
        } else if ("r".equals(key)) refreshPlugins();
        else if ("up".equals(key)) pluginCursor = Math.max(0, pluginCursor - 1);
        else if ("down".equals(key)) pluginCursor = Math.max(0, Math.min(pluginRows.size() - 1, pluginCursor + 1));
        else if ("i".equals(key)) openInput(15, "安装本地插件（默认禁用）", "ZIP 或插件目录路径", "");
        else if ("s".equals(key)) {
            boolean enable = !pluginSystemEnabled;
            confirmPlugin(enable ? "启动已启用的插件（以当前用户权限运行）" : "停用插件系统",
                    () -> data.facade.plugins.setSystemEnabled(enable));
        } else if (!pluginRows.isEmpty()) {
            Map<String, Object> item = com.forgottenmelody.util.Json.obj(pluginRows.get(pluginCursor));
            String id = String.valueOf(item.get("id"));
            if ("enter".equals(key)) {
                if (pluginStore) runPluginAction(() -> data.facade.plugins.installFromCatalog(id));
                else if (Boolean.TRUE.equals(item.get("disabled")))
                    confirmPlugin("启用 " + id + "（以当前用户权限运行）", () -> data.facade.plugins.setEnabled(id, true));
                else runPluginAction(() -> data.facade.plugins.setEnabled(id, false));
            } else if (!pluginStore && "delete".equals(key)) {
                confirmPlugin("卸载 " + id, () -> data.facade.plugins.uninstall(id));
            }
        }
    }

    private void drawSettings() {
        int x = contentX;
        int y = contentY;
        int w = contentW;
        String[][] rows = settingsRows();
        int row = y;
        for (int i = 0; i < rows.length && row < y + contentH; i++, row++) {
            boolean active = i == settingsCursor;
            int bg = active ? theme.surface() : theme.background();
            if (active) {
                screen.fill(x, row, w, 1, bg);
            }
            screen.text(x + 1, row, rows[i][0], Math.max(10, w * 30 / 100),
                    new Screen.Style(active ? theme.accent() : theme.textDim(), bg, active));
            int valueX = x + 2 + Math.max(10, w * 30 / 100);
            int valueW = Math.max(8, w - (Math.max(10, w * 30 / 100) + 3));
            screen.text(valueX, row, Screen.clip(rows[i][1], valueW), valueW,
                    new Screen.Style(active ? theme.textBright() : theme.text(), bg));
        }
        if (y + contentH - 1 >= row) {
            textAt(x, y + contentH - 1, "Enter 修改 · ←/→ 调整 · 也可以编辑 ~/.forgotten-melody/mclauncher.cfg",
                    w, theme.textDim(), false);
        }
    }

    private String[][] settingsRows() {
        String java = data.config.getJavaPath();
        String source = DownloadSources.resolve(data.config.getDownloadSource(),
                data.config.getCustomSource()).name;
        return new String[][]{
                {"用户内存", data.config.getMemoryMb() + " MB（物理内存 " + data.totalMemoryMb() + " MB）"},
                {"Java 路径", java == null || java.isEmpty() ? "自动（当前 JVM）" : java},
                {"游戏目录", data.gameDir.getAbsolutePath()},
                {"版本隔离", Isolation.label(data.config.getIsolation())},
                {"下载源", source},
                {"自动设为中文", data.config.getAutoChinese() ? "开" : "关"},
                {"启动前严格校验", data.config.getStrictVerify() ? "开" : "关"},
                {"主题", themeName},
                {"打开游戏目录", "Enter"},
                {"查看最新日志", "Enter"}
        };
    }

    private void drawLogs() {
        int x = contentX;
        int y = contentY;
        int w = contentW;
        int lines = Math.max(1, contentH - 1);
        String tail = data.logTail(4000);
        // 没有日志时 logTail 返回一句占位提示；别把它算成「1 行」
        boolean hasLog = tail != null && !tail.isEmpty()
                && !tail.startsWith("（还没有游戏日志）");
        String[] split = hasLog ? tail.split("\r?\n", -1) : new String[0];
        int maxScroll = Math.max(0, split.length - lines);
        if (logScroll > maxScroll) {
            logScroll = maxScroll;
        }
        if (logScroll < 0) {
            logScroll = 0;
        }
        int row = y;
        if (!hasLog) {
            textAt(x, row, tail == null || tail.isEmpty() ? "（没有日志）" : tail, w, theme.textDim(), false);
        }
        for (int i = logScroll; i < split.length && row < y + lines; i++, row++) {
            String text = split[i];
            int fg = text.contains("ERROR") || text.contains("Exception") ? theme.error()
                    : text.contains("WARN") ? theme.warning() : theme.textDim();
            textAt(x, row, text, w, fg, false);
        }
        textAt(x, y + contentH - 1, "↑/↓ 滚动 · r 重新读取 · e 导出诊断包 · a 诊断 · 共 "
                        + split.length + " 行",
                w, theme.textDim(), false);
    }

    private void drawHelp() {
        int x = contentX;
        int y = contentY;
        int w = contentW;
        String[][] keys = {
                {"1 - 5", "启动 / 版本 / 内容 / 账号 / 设置"},
                {"l / ?", "日志 / 帮助（日志页 a 诊断 / e 导出诊断包）"},
                {"↑ ↓", "在实例、模组、账号、设置之间移动"},
                {"Enter", "执行当前项（启动 / 切换 / 编辑）"},
                {"← →", "内容页切换分类；设置页调整数值"},
                {"f", "启动选中的版本"},
                {"n / i", "版本页：安装向导 / 一行写 MC|加载器|版本|OptiFine"},
                {"v / p", "校验 / 自动修复选中版本"},
                {"m / g", "重命名实例 / 生成启动脚本"},
                {"j / Delete", "导入外部实例 / 删除版本（版本页）"},
                {"M", "安装本地整合包（新实例）"},
                {"s / k / c", "内容页：在线搜索 / 本地安装 / 补依赖"},
                {"n / s / m", "搜索结果：更多 / 排序 / 换源"},
                {"Delete", "内容页：删除选中模组或文件"},
                {"e / w", "账号页：外置登录 / 微软正版登录"},
                {"J", "设置页：下载 Java"},
                {"x", "结束正在运行的游戏（账号页为删除）"},
                {"r", "重新扫描本地版本"},
                {"d / o", "打开实例目录 / 游戏目录"},
                {"n", "其它页：新建离线账号"},
                {"t", "切换配色主题"},
                {"q", "退出（再按一次确认）"}
        };
        // 一屏放不下就滚动，别静默截断：早先 22 行只画得下前 12 行，「翻页/换源/换排序」
        // 这些提示正好在后半截里——帮助页看不见它们，等于没帮助。
        int labelW = 14;
        int visible = Math.max(1, contentH - (keys.length > contentH ? 1 : 0));
        int maxScroll = Math.max(0, keys.length - visible);
        if (helpScroll > maxScroll) {
            helpScroll = maxScroll;
        }
        if (helpScroll < 0) {
            helpScroll = 0;
        }
        for (int i = helpScroll; i < keys.length && i < helpScroll + visible; i++) {
            int row = y + (i - helpScroll);
            screen.text(x, row, keys[i][0], labelW,
                    new Screen.Style(theme.accent(), theme.background(), true));
            screen.text(x + labelW, row, keys[i][1], Math.max(0, w - labelW),
                    new Screen.Style(theme.text(), theme.background()));
        }
        if (maxScroll > 0) {
            String more = " ↑/↓ 滚动（" + (helpScroll + 1) + "-"
                    + Math.min(keys.length, helpScroll + visible) + " / " + keys.length + "）";
            screen.text(x, y + contentH - 1, more, Math.max(0, w),
                    new Screen.Style(theme.textDim(), theme.background()));
        }
    }

    private void drawBottom() {
        int statusRow = height - 2;
        if (statusRow < 1) {
            return;
        }
        screen.fill(0, statusRow, width, 1, theme.surface());
        screen.text(1, statusRow, " " + view.label + " ", Screen.width(view.label) + 3,
                new Screen.Style(theme.background(), theme.accent(), true));
        String status = data.status();
        int sx = 1 + Screen.width(view.label) + 3;
        long total = data.progressTotal();
        long done = data.progressDone();
        int statusX = sx;
        if (total > 0 && done <= total) {
            int barW = Math.min(30, Math.max(10, width / 4));
            int ratio = (int) Math.min(100, done * 100 / total);
            int filled = barW * ratio / 100;
            StringBuilder bar = new StringBuilder();
            for (int i = 0; i < barW; i++) {
                bar.append(i < filled ? '█' : '░');
            }
            screen.text(sx, statusRow, bar.toString(), barW, new Screen.Style(theme.accent(), theme.surface()));
            status = status + "  " + ratio + "%";
            statusX = sx + barW + 1;
        }
        screen.text(statusX, statusRow, " " + status, Math.max(4, width - statusX - 2),
                new Screen.Style(theme.text(), theme.surface()));
        if (data.running()) {
            String run = "● 运行中 " + data.runningId() + " ";
            int rw = Screen.width(run);
            if (width - rw > sx) {
                screen.text(width - rw - 1, statusRow, run, rw,
                        new Screen.Style(theme.success(), theme.surface(), true));
            }
        }

        int hintRow = height - 1;
        screen.fill(0, hintRow, width, 1, theme.background());
        String hint = " 1 启动 · 2 版本 · 3 内容 · 4 账号 · 5 设置 · 6 插件 · l 日志 · ? 帮助 · q 退出";
        screen.text(0, hintRow, hint, Math.max(0, width - 18),
                new Screen.Style(theme.textDim(), theme.background()));
        String right = "RTML · " + themeName + " ";
        int rw = Screen.width(right);
        if (width > rw + 2) {
            screen.text(width - rw, hintRow, right, rw,
                    new Screen.Style(theme.textDim(), theme.background()));
        }
    }

    private void drawToast() {
        int w = Math.min(width - 4, Screen.width(toast) + 4);
        int x = Math.max(1, (width - w) / 2);
        int y = Math.max(1, height - 4);
        screen.fill(x, y, w, 1, theme.surface());
        screen.text(x + 2, y, toast, w - 3,
                new Screen.Style(theme.warning(), theme.surface(), true));
    }

    private void drawOverlay() {
        int w = Math.min(64, Math.max(30, width - 8));
        int h = 7;
        int x = Math.max(1, (width - w) / 2);
        int y = Math.max(1, (height - h) / 2);
        screen.fill(x, y, w, h, theme.surface());
        screen.box(x, y, w, h, overlayTitle,
                new Screen.Style(theme.accent(), theme.surface()));
        screen.text(x + 2, y + 2, overlayLabel, w - 4,
                new Screen.Style(theme.textDim(), theme.surface()));
        screen.text(x + 2, y + 3, overlayValue, w - 4,
                new Screen.Style(theme.textBright(), theme.surface(), true));
        int caret = x + 2 + Screen.width(overlayValue);
        if (caret < x + w - 2) {
            screen.text(caret, y + 3, "▏", 1, new Screen.Style(theme.accent(), theme.surface()));
        }
        screen.text(x + 2, y + 5, "Enter 保存 · Esc 取消", w - 4,
                new Screen.Style(theme.textDim(), theme.surface()));
    }

    private void drawQuit() {
        int w = Math.min(50, Math.max(24, width - 8));
        int h = 5;
        int x = Math.max(1, (width - w) / 2);
        int y = Math.max(1, (height - h) / 2);
        screen.fill(x, y, w, h, theme.surface());
        screen.box(x, y, w, h, "退出",
                new Screen.Style(theme.error(), theme.surface()));
        screen.text(x + 2, y + 2, "再按 q 退出，Esc 取消（x 结束游戏）", w - 4,
                new Screen.Style(theme.textBright(), theme.surface()));
    }

    // ------------------------------------------------------------ 浏览面板

    /** 打开「在线安装内容」面板：先问关键词，回车后进搜索结果。 */
    private void openBrowse(String query) {
        String type = contentTab == 1 ? "resourcepack" : contentTab == 2 ? "shader"
                : contentTab == 5 ? "modpack" : "mod";
        browse = new Browse(Browse.Mode.CONTENT, type, "modrinth");
        browse.search(data, query == null ? "" : query.trim());
    }

    /** 打开「安装游戏版本」向导。 */
    private void openVersionBrowse() {
        browse = new Browse(Browse.Mode.VERSION, "mod", "modrinth");
        browse.loadVersions(data);
    }

    private void drawBrowse() {
        Browse panel = browse;
        if (panel == null) {
            return;
        }
        int w = Math.min(width - 4, Math.max(56, width - 10));
        int h = Math.min(height - 4, Math.max(12, height - 6));
        int x = Math.max(1, (width - w) / 2);
        int y = Math.max(1, (height - h) / 2);
        screen.fill(x, y, w, h, theme.surface());
        screen.box(x, y, w, h, panel.title(), new Screen.Style(theme.accent(), theme.surface()));

        // 未选版本时，安装内容无处可去，先说清楚
        Data.Entry entry = selected();
        if (panel.mode == Browse.Mode.CONTENT && entry == null) {
            screen.text(x + 2, y + 2, "先选一个版本，内容要装进它的实例目录", w - 4,
                    new Screen.Style(theme.warning(), theme.surface()));
            screen.text(x + 2, y + h - 2, "Esc 关闭", w - 4,
                    new Screen.Style(theme.textDim(), theme.surface()));
            return;
        }

        List<Map<String, Object>> items = panel.snapshotItems();
        int listTop = y + 2;
        int listH = h - 5;
        int capacity = Math.max(1, listH);
        int cursor = Math.max(0, Math.min(panel.cursor, Math.max(0, items.size() - 1)));
        if (cursor < panel.scroll) {
            panel.scroll = cursor;
        } else if (cursor >= panel.scroll + capacity) {
            panel.scroll = cursor - capacity + 1;
        }
        if (items.isEmpty()) {
            screen.text(x + 2, listTop + 1, panel.status, w - 4,
                    new Screen.Style(panel.failed ? theme.error() : theme.textDim(), theme.surface()));
        }
        for (int i = panel.scroll; i < Math.min(items.size(), panel.scroll + capacity); i++) {
            Map<String, Object> item = items.get(i);
            boolean active = i == cursor;
            int bg = active ? theme.background() : theme.surface();
            int row = listTop + (i - panel.scroll);
            if (active) {
                screen.fill(x + 1, row, w - 2, 1, bg);
            }
            String title = panelTitleOf(panel, item);
            String meta = panelMetaOf(panel, item);
            int metaW = Math.min(34, Math.max(12, w / 3));
            int titleW = Math.max(8, w - metaW - 4);
            screen.text(x + 2, row, Screen.clip(title, titleW), titleW,
                    new Screen.Style(active ? theme.accent() : theme.text(), bg, active));
            screen.text(x + w - metaW - 2, row, Screen.clip(meta, metaW - 1), metaW - 1,
                    new Screen.Style(theme.textDim(), bg));
        }
        String line = panel.status;
        screen.text(x + 2, y + h - 3, Screen.clip(line, w - 4), w - 4,
                new Screen.Style(panel.failed ? theme.error() : theme.textDim(), theme.surface()));
        screen.text(x + 2, y + h - 2, Screen.clip(panel.hints(), w - 4), w - 4,
                new Screen.Style(theme.textDim(), theme.surface()));
    }

    private String panelTitleOf(Browse panel, Map<String, Object> item) {
        if (panel.mode == Browse.Mode.VERSION) {
            if (panel.stage == 1) {
                return Browse.loaderLabel(String.valueOf(item.get("id")));
            }
            Object label = item.get("label");
            if (label != null && !String.valueOf(label).isEmpty()) {
                return String.valueOf(label);
            }
            return String.valueOf(item.get("id"));
        }
        if (panel.stage == 1) {
            Object name = item.get("name");
            if (name == null || String.valueOf(name).isEmpty()) {
                name = item.get("versionNumber");
            }
            if (name == null || String.valueOf(name).isEmpty()) {
                name = item.get("fileName");
            }
            return String.valueOf(name);
        }
        return String.valueOf(item.get("title"));
    }

    private String panelMetaOf(Browse panel, Map<String, Object> item) {
        if (panel.mode == Browse.Mode.VERSION) {
            if (panel.stage == 1) {
                return panel.stage == 1 && "vanilla".equals(String.valueOf(item.get("id")))
                        ? "不需要加载器" : "";
            }
            if (panel.stage == 2) {
                return Browse.str(item.get("id")).isEmpty() ? "推荐" : "";
            }
            Object type = item.get("type");
            return type == null ? "" : String.valueOf(type);
        }
        if (panel.stage == 1) {
            long size = Browse.num(item.get("size"));
            String games = String.valueOf(item.get("gameVersions"));
            if (games == null || "null".equals(games)) {
                games = "";
            }
            return (size > 0 ? formatSize(size) + " · " : "") + Screen.clip(games, 20);
        }
        long downloads = Browse.num(item.get("downloads"));
        String src = String.valueOf(item.get("source"));
        // 内核在搜索结果里标了 installed（装过的项目），终端里也标一下，
        // 免得玩家在一个装过的项目上反复点 Enter
        String installed = Boolean.TRUE.equals(item.get("installed")) ? "✓已装 · " : "";
        return installed + (src == null || "null".equals(src) ? "" : src) + " · "
                + downloadCount(downloads);
    }

    private static String downloadCount(long n) {
        if (n >= 1000000L) {
            return (n / 1000000L) + "M 下载";
        }
        if (n >= 1000L) {
            return (n / 1000L) + "k 下载";
        }
        return n + " 下载";
    }

    /** 浏览面板里的按键：j/k 移动、Enter 下一步、Esc 回退、m 换源、t 快照。 */
    private void browseKey(String key) {
        Browse panel = browse;
        if (panel == null) {
            return;
        }
        if ("esc".equals(key)) {
            if (panel.mode == Browse.Mode.CONTENT && panel.stage == 1) {
                panel.backToSearch();
                return;
            }
            if (panel.mode == Browse.Mode.VERSION && panel.stage > 0) {
                panel.stage = panel.stage - 1;
                panel.cursor = 0;
                panel.scroll = 0;
                if (panel.stage == 0) {
                    panel.loadVersions(data);
                }
                return;
            }
            browse = null;
            return;
        }
        if (panel.loading) {
            return;
        }
        List<Map<String, Object>> items = panel.snapshotItems();
        if ("up".equals(key) || "k".equals(key)) {
            panel.cursor = Math.max(0, panel.cursor - 1);
        } else if ("down".equals(key) || "j".equals(key)) {
            panel.cursor = Math.min(Math.max(0, items.size() - 1), panel.cursor + 1);
        } else if ("pgup".equals(key)) {
            panel.cursor = Math.max(0, panel.cursor - 8);
        } else if ("pgdn".equals(key)) {
            panel.cursor = Math.min(Math.max(0, items.size() - 1), panel.cursor + 8);
        } else if ("home".equals(key)) {
            panel.cursor = 0;
        } else if ("end".equals(key)) {
            panel.cursor = Math.max(0, items.size() - 1);
        } else if ("n".equals(key) && panel.mode == Browse.Mode.CONTENT && panel.stage == 0) {
            panel.more(data);
        } else if ("s".equals(key) && panel.mode == Browse.Mode.CONTENT && panel.stage == 0) {
            panel.cycleSort();
            panel.search(data, panel.lastQuery);
            toast("排序：" + Browse.sortLabel(panel.sortIndex));
        } else if ("m".equals(key) && panel.mode == Browse.Mode.CONTENT && panel.stage == 0) {
            panel.toggleSource();
            panel.search(data, panel.lastQuery);
        } else if ("t".equals(key) && panel.mode == Browse.Mode.VERSION && panel.stage == 0) {
            panel.snapshots = !panel.snapshots;
            panel.loadVersions(data);
        } else if ("r".equals(key) && panel.mode == Browse.Mode.VERSION) {
            panel.loadVersions(data);
        } else if ("enter".equals(key)) {
            Map<String, Object> item = panel.current(items);
            if (item == null) {
                return;
            }
            if (panel.mode == Browse.Mode.CONTENT) {
                if (panel.stage == 0) {
                    panel.openFiles(data, item);
                } else {
                    toast(panel.install(data, item));
                    browse = null;
                    if (contentTab != 5) {
                        data.reload();
                    }
                }
                return;
            }
            if (panel.stage == 0) {
                panel.mc = String.valueOf(item.get("id"));
                panel.stage = 1;
                panel.cursor = 0;
                panel.scroll = 0;
                List<Map<String, Object>> loaders = new ArrayList<Map<String, Object>>();
                for (int i = 0; i < Browse.loaderCount(); i++) {
                    Map<String, Object> m = new LinkedHashMap<String, Object>();
                    m.put("id", Browse.loaderAt(i));
                    loaders.add(m);
                }
                synchronized (panel.items) {
                    panel.items.clear();
                    panel.items.addAll(loaders);
                }
                panel.status = panel.mc + " 可选加载器";
            } else if (panel.stage == 1) {
                panel.loader = String.valueOf(item.get("id"));
                if ("vanilla".equals(panel.loader)) {
                    data.install(panel.mc, "vanilla", "", "");
                    toast("已开始安装 " + panel.mc + "（原版）");
                    browse = null;
                } else {
                    panel.loadLoaderVersions(data);
                }
            } else {
                panel.loaderVersion = Browse.str(item.get("id"));
                data.install(panel.mc, panel.loader, panel.loaderVersion, "");
                toast("已开始安装 " + panel.mc + " · " + Browse.loaderLabel(panel.loader));
                browse = null;
            }
        }
    }

    // ------------------------------------------------------------------ 输入

    private void handle(String key) {
        tick();
        if (overlay != null) {
            handleOverlay(key);
            return;
        }
        if (browse != null) {
            browseKey(key);
            return;
        }
        if (quitConfirm) {
            if ("q".equals(key) || "y".equals(key) || "enter".equals(key)) {
                alive = false;
            } else {
                quitConfirm = false;
            }
            return;
        }
        if ("?".equals(key) || "h".equals(key)) {
            view = View.HELP;
            helpScroll = 0;
            return;
        }
        if (view == View.HELP && ("up".equals(key) || "k".equals(key))) {
            helpScroll = Math.max(0, helpScroll - 1);
            return;
        }
        if (view == View.HELP && ("down".equals(key) || "j".equals(key))) {
            helpScroll++;
            return;
        }
        if ("q".equals(key)) {
            quitConfirm = true;
            return;
        }
        if ("1".equals(key)) {
            view = View.HOME;
            return;
        }
        if ("2".equals(key)) {
            view = View.VERSIONS;
            return;
        }
        if ("3".equals(key)) {
            view = View.CONTENT;
            return;
        }
        if ("4".equals(key)) {
            view = View.ACCOUNTS;
            return;
        }
        if ("6".equals(key)) {
            view = View.PLUGINS;
            refreshPlugins();
            return;
        }
        if (view == View.PLUGIN_UI) {
            pluginUiKey(key);
            return;
        }
        if (view == View.PLUGINS && !"q".equals(key)) {
            pluginKey(key);
            return;
        }
        if ("5".equals(key)) {
            view = View.SETTINGS;
            return;
        }
        if ("l".equals(key)) {
            view = View.LOGS;
            logScroll = Integer.MAX_VALUE;
            return;
        }
        if ("r".equals(key)) {
            if (view == View.LOGS) {
                logScroll = Integer.MAX_VALUE;
                toast("已重新读取日志");
            } else {
                data.reload();
                clampCursor();
                toast("已刷新： " + data.instances.size() + " 个版本");
            }
            return;
        }
        if ("f".equals(key)) {
            launchSelected();
            return;
        }
        if ("x".equals(key)) {
            if (data.running()) {
                data.stop();
            } else if (view == View.ACCOUNTS) {
                deleteAccount();
            } else {
                toast("当前没有正在运行的游戏");
            }
            return;
        }
        if ("d".equals(key)) {
            Data.Entry entry = selected();
            if (entry != null) {
                if (view == View.CONTENT && contentTab > 0) {
                    data.openContentDir(entry, contentTab);
                } else {
                    data.openInstanceDir(entry);
                }
                toast("已打开 " + data.instanceDir(entry).getAbsolutePath());
            }
            return;
        }
        if ("o".equals(key)) {
            data.openGameDir();
            toast("已打开 " + data.gameDir.getAbsolutePath());
            return;
        }
        if ("t".equals(key)) {
            cycleTheme();
            return;
        }
        if ("n".equals(key)) {
            // 版本页里 n 是「新建版本向导」，别被全局的「新建离线账号」抢走。
            if (view == View.VERSIONS) {
                openVersionBrowse();
                return;
            }
            openInput(1, "新建离线账号", "玩家名", data.config.getUsername());
            return;
        }
        if ("i".equals(key)) {
            openInput(5, "安装新版本", "MC|加载器|加载器版本|OptiFine版本",
                    "1.20.1|vanilla||");
            return;
        }
        if ("v".equals(key)) {
            Data.Entry entry = selected();
            if (entry == null) {
                toast("没有选中版本");
            } else {
                data.verify(entry.id, false);
                toast("正在校验 " + entry.id);
            }
            return;
        }
        if ("p".equals(key)) {
            Data.Entry entry = selected();
            if (entry == null) {
                toast("没有选中版本");
            } else {
                data.repair(entry.id, true);
                toast("正在修复 " + entry.id);
            }
            return;
        }
        if ("m".equals(key)) {
            Data.Entry entry = selected();
            if (entry == null) {
                toast("没有选中版本");
            } else {
                openInput(6, "重命名实例", "新名称", entry.id);
            }
            return;
        }
        if ("g".equals(key)) {
            Data.Entry entry = selected();
            if (entry == null) {
                toast("没有选中版本");
            } else {
                openInput(7, "生成启动脚本", "unix 或 windows", "unix");
            }
            return;
        }
        if ("j".equals(key)) {
            openInput(8, "导入外部实例", "实例目录（含版本 JSON）", "");
            return;
        }
        if ("M".equals(key)) {
            openInput(13, "安装本地整合包", "整合包 .zip / .mrpack 路径", "");
            return;
        }
        if ("delete".equals(key)) {
            Data.Entry entry = selected();
            if (entry == null) {
                toast("没有选中版本");
            } else if (view == View.CONTENT) {
                deleteContent(entry);
            } else if (view == View.VERSIONS) {
                openInput(14, "归档版本 " + entry.id, "输入版本 ID 确认（保留存档）", "");
                archiveTarget = entry.id;
            } else {
                toast("请到版本页或内容页再按 Delete");
            }
            return;
        }
        if ("s".equals(key) && view == View.CONTENT) {
            if (contentTab == 3 || contentTab == 4) {
                toast("存档和截图不能在线下载");
                return;
            }
            String noun = contentTab == 1 ? "资源包" : contentTab == 2 ? "光影"
                    : contentTab == 5 ? "整合包" : "模组";
            openInput(9, "搜索" + noun, "关键词（回车搜索，可留空看热门）", "");
            return;
        }
        if ("k".equals(key) && view == View.CONTENT) {
            openInput(10, "安装本地内容", "文件路径", "");
            return;
        }
        if ("c".equals(key) && view == View.CONTENT) {
            data.completeDependencies();
            toast("正在补全模组依赖");
            return;
        }
        if ("e".equals(key) && view == View.ACCOUNTS) {
            openInput(11, "外置登录", "服务器|用户名|密码", "https://| | ");
            return;
        }
        if ("w".equals(key) && view == View.ACCOUNTS) {
            data.startMicrosoft();
            toast("已开始微软登录，按 l 查看状态");
            return;
        }
        if ("a".equals(key) && view == View.LOGS) {
            Data.Entry entry = selected();
            if (entry != null) {
                java.util.Map<String, Object> report = data.diagnose(entry.id);
                toast(String.valueOf(report.get("summary")));
            }
            return;
        }
        if ("e".equals(key) && view == View.LOGS) {
            Data.Entry entry = selected();
            java.util.Map<String, Object> result = data.exportDiagnostics(
                    entry == null ? "" : entry.id);
            if (Boolean.TRUE.equals(result.get("ok"))) {
                toast("诊断包已导出：" + result.get("file"));
            } else {
                toast("导出失败：" + result.get("message"));
            }
            return;
        }
        if ("J".equals(key) && view == View.SETTINGS) {
            openInput(12, "下载 Java", "主版本（8/17/21）", "21");
            return;
        }
        if ("esc".equals(key)) {
            view = View.HOME;
            return;
        }
        switch (view) {
            case HOME:
            case VERSIONS:
                moveInstanceKey(key);
                break;
            case CONTENT:
                contentKey(key);
                break;
            case ACCOUNTS:
                accountKey(key);
                break;
            case SETTINGS:
                settingsKey(key);
                break;
            case LOGS:
                logKey(key);
                break;
            default:
                break;
        }
    }

    private void moveInstanceKey(String key) {
        if ("up".equals(key)) {
            moveCursor(-1);
        } else if ("down".equals(key)) {
            moveCursor(1);
        } else if ("pgup".equals(key)) {
            moveCursor(-8);
        } else if ("pgdn".equals(key)) {
            moveCursor(8);
        } else if ("home".equals(key)) {
            moveCursor(-Integer.MAX_VALUE / 2);
        } else if ("end".equals(key)) {
            moveCursor(Integer.MAX_VALUE / 2);
        } else if ("enter".equals(key)) {
            if (view == View.HOME) {
                launchSelected();
            } else {
                view = View.CONTENT;
                contentCursor = 0;
            }
        }
    }

    private void contentKey(String key) {
        if ("left".equals(key)) {
            contentTab = Math.max(0, contentTab - 1);
        } else if ("right".equals(key)) {
            contentTab = Math.min(5, contentTab + 1);
        } else if ("up".equals(key)) {
            contentCursor = Math.max(0, contentCursor - 1);
        } else if ("down".equals(key)) {
            contentCursor++;
        } else if ("pgup".equals(key)) {
            contentCursor = Math.max(0, contentCursor - 8);
        } else if ("pgdn".equals(key)) {
            contentCursor += 8;
        } else if ("enter".equals(key) || " ".equals(key)) {
            toggleMod();
        } else if ("tab".equals(key)) {
            contentTab = (contentTab + 1) % 6;
        }
    }

    private void accountKey(String key) {
        List<Account> accounts = data.accounts.all();
        if (accounts.isEmpty()) {
            return;
        }
        if ("up".equals(key)) {
            settingsCursor = Math.max(0, settingsCursor - 1);
        } else if ("down".equals(key)) {
            settingsCursor = Math.min(accounts.size() - 1, settingsCursor + 1);
        } else if ("enter".equals(key)) {
            data.selectAccount(accounts.get(settingsCursor));
            toast("当前账号：" + accounts.get(settingsCursor).name);
        }
    }

    private void settingsKey(String key) {
        int rows = 10;
        if ("up".equals(key)) {
            settingsCursor = Math.max(0, settingsCursor - 1);
        } else if ("down".equals(key)) {
            settingsCursor = Math.min(rows - 1, settingsCursor + 1);
        } else if ("left".equals(key) || "right".equals(key)) {
            int delta = "left".equals(key) ? -1 : 1;
            adjustSetting(settingsCursor, delta);
        } else if ("enter".equals(key)) {
            activateSetting();
        }
    }

    private void logKey(String key) {
        if ("up".equals(key)) {
            logScroll = Math.max(0, logScroll - 1);
        } else if ("down".equals(key)) {
            logScroll += 1;
        } else if ("pgup".equals(key)) {
            logScroll = Math.max(0, logScroll - 20);
        } else if ("pgdn".equals(key)) {
            logScroll += 20;
        } else if ("home".equals(key)) {
            logScroll = 0;
        } else if ("end".equals(key)) {
            logScroll = Integer.MAX_VALUE;
        }
    }

    private void handleOverlay(String key) {
        if ("esc".equals(key)) {
            overlay = null;
            return;
        }
        if ("enter".equals(key)) {
            commitOverlay();
            return;
        }
        if ("backspace".equals(key)) {
            if (!overlayValue.isEmpty()) {
                overlayValue = overlayValue.substring(0, overlayValue.length() - 1);
            }
            return;
        }
        if (key.length() == 1) {
            char c = key.charAt(0);
            if (c >= 32 && c != 127) {
                overlayValue = overlayValue + c;
            }
        } else if (key.length() > 1 && key.charAt(0) >= 0x80) {
            overlayValue = overlayValue + key;   // 中文输入
        }
    }

    // ------------------------------------------------------------------ 动作

    private Data.Entry selected() {
        return data.selected(selectedId);
    }

    private void clampCursor() {
        int count = data.instances.size();
        if (count == 0) {
            cursor = 0;
            selectedId = "";
            return;
        }
        if (cursor < 0) {
            cursor = 0;
        }
        if (cursor >= count) {
            cursor = count - 1;
        }
        selectedId = data.instances.get(cursor).id;
    }

    private void moveCursor(int delta) {
        cursor += delta;
        clampCursor();
    }

    private void launchSelected() {
        Data.Entry entry = selected();
        if (entry == null) {
            toast("没有可启动的版本");
            return;
        }
        if (entry.incomplete) {
            toast("这个版本没装完：按 v 校验 / p 自动修复");
            return;
        }
        data.launch(entry);
        toast("正在启动 " + entry.id);
    }

    private void toggleMod() {
        Data.Entry entry = selected();
        if (entry == null) {
            return;
        }
        List<Mods.ModFile> mods = data.mods(entry);
        if (contentCursor < 0 || contentCursor >= mods.size()) {
            return;
        }
        Mods.ModFile mod = mods.get(contentCursor);
        boolean now = data.toggleMod(entry, mod);
        entry.mods = data.countMods(data.instanceDir(entry), false);
        toast((now ? "已启用 " : "已禁用 ") + mod.label());
    }

    private void deleteAccount() {
        List<Account> accounts = data.accounts.all();
        if (accounts.isEmpty()) {
            return;
        }
        if (settingsCursor >= accounts.size()) {
            settingsCursor = accounts.size() - 1;
        }
        Account account = accounts.get(settingsCursor);
        data.deleteAccount(account);
        settingsCursor = Math.max(0, settingsCursor - 1);
    }

    private void adjustSetting(int row, int delta) {
        if (row == 0) {
            int memory = data.config.getMemoryMb() + delta * 256;
            int total = data.totalMemoryMb();
            if (memory < 512) {
                memory = 512;
            }
            if (memory > total) {
                memory = total;
            }
            data.setMemory(memory);
            return;
        }
        if (row == 3) {
            String[] modes = {Isolation.FULL, Isolation.VERSION, Isolation.OFF};
            int index = 0;
            for (int i = 0; i < modes.length; i++) {
                if (modes[i].equals(Isolation.normalize(data.config.getIsolation()))) {
                    index = i;
                }
            }
            index = (index + delta + modes.length) % modes.length;
            data.setIsolation(modes[index]);
            toast("版本隔离：" + Isolation.label(modes[index]));
            return;
        }
        if (row == 4) {
            List<String> ids = new ArrayList<String>();
            for (DownloadSource source : DownloadSources.selectable()) {
                ids.add(source.id);
            }
            int index = Math.max(0, ids.indexOf(data.config.getDownloadSource()));
            index = (index + delta + ids.size()) % ids.size();
            data.setSource(ids.get(index));
            toast("下载源：" + DownloadSources.resolve(ids.get(index), "").name);
            return;
        }
        if (row == 5) {
            data.config.setAutoChinese(!data.config.getAutoChinese());
            data.config.save();
            return;
        }
        if (row == 6) {
            data.config.setStrictVerify(!data.config.getStrictVerify());
            data.config.save();
            return;
        }
        if (row == 7) {
            cycleTheme();
        }
    }

    private void activateSetting() {
        switch (settingsCursor) {
            case 0:
                openInput(2, "用户内存", "MB（512 - " + data.totalMemoryMb() + "）",
                        String.valueOf(data.config.getMemoryMb()));
                break;
            case 1:
                openInput(3, "Java 路径", "留空表示自动", data.config.getJavaPath());
                break;
            case 2:
                openInput(4, "游戏目录", ".minecraft 所在目录", data.gameDir.getAbsolutePath());
                break;
            case 3:
            case 4:
            case 5:
            case 6:
            case 7:
                adjustSetting(settingsCursor, 1);
                break;
            case 8:
                data.openGameDir();
                break;
            default:
                view = View.LOGS;
                logScroll = Integer.MAX_VALUE;
                break;
        }
    }

    private void cycleTheme() {
        int index = 0;
        for (int i = 0; i < THEMES.length; i++) {
            if (THEMES[i].equals(themeName)) {
                index = i;
            }
        }
        themeName = THEMES[(index + 1) % THEMES.length];
        theme = Theme.of(themeName, colorless);
        screen = null;   // 换配色后整屏重绘
        toast("主题：" + themeName);
    }

    private void openInput(int action, String title, String label, String value) {
        overlayAction = action;
        overlayTitle = title;
        overlayLabel = label;
        overlayValue = value == null ? "" : value;
        overlay = "input";
    }

    private void commitOverlay() {
        String value = overlayValue.trim();
        overlay = null;
        switch (overlayAction) {
            case 15:
                if (!value.isEmpty()) runPluginAction(() -> data.facade.plugins.installLocal(new java.io.File(value)));
                break;
            case 16:
                Runnable action = pluginAction;
                pluginAction = null;
                if ("yes".equals(value) && action != null) action.run();
                break;
            case 1:
                if (value.isEmpty()) {
                    toast("玩家名不能为空");
                    return;
                }
                data.addOffline(value);
                toast("已创建离线账号 " + value);
                break;
            case 2:
                try {
                    int memory = Integer.parseInt(value.replaceAll("[^0-9]", ""));
                    int total = data.totalMemoryMb();
                    memory = Math.max(512, Math.min(memory, total));
                    data.setMemory(memory);
                    toast("内存：" + memory + " MB");
                } catch (NumberFormatException e) {
                    toast("请输入数字");
                }
                break;
            case 3:
                data.setJava(value);
                toast(value.isEmpty() ? "Java 路径：自动" : "Java 路径已更新");
                break;
            case 5: {
                String[] parts = value.split("\\|", -1);
                if (parts.length < 1 || parts[0].trim().isEmpty()) {
                    toast("请填写 Minecraft 版本");
                    return;
                }
                String mc = parts[0].trim();
                String loader = parts.length > 1 ? parts[1].trim() : "vanilla";
                String lv = parts.length > 2 ? parts[2].trim() : "";
                String of = parts.length > 3 ? parts[3].trim() : "";
                data.install(mc, loader, lv, of);
                toast("已开始安装 " + mc);
                break;
            }
            case 6: {
                Data.Entry entry = selected();
                if (entry != null && !value.isEmpty()) {
                    data.renameVersion(entry.id, value);
                    toast("正在重命名 " + entry.id);
                }
                break;
            }
            case 7:
                data.script(selected() == null ? "" : selected().id,
                        "windows".equalsIgnoreCase(value) ? "windows" : "unix");
                toast("正在生成启动脚本");
                break;
            case 8:
                if (!value.isEmpty()) {
                    data.importForeign(value);
                    toast("正在导入 " + value);
                }
                break;
            case 9:
                // 不再「搜到第一项就闷头装」：打开面板，让玩家自己挑项目和文件。
                openBrowse(value);
                return;
            case 10:
                if (!value.isEmpty()) {
                    data.installLocal(value, contentTab);
                    toast("正在安装 " + value);
                }
                break;
            case 11: {
                String[] parts = value.split("\\|", -1);
                if (parts.length < 2) {
                    toast("格式：服务器|用户名|密码");
                    return;
                }
                data.authlib(parts[0].trim(), parts[1].trim(),
                        parts.length > 2 ? parts[2] : "");
                toast(data.status());
                break;
            }
            case 12:
                try {
                    data.downloadJava(Integer.parseInt(value.replaceAll("[^0-9]", "")));
                    toast("正在下载 Java " + value);
                } catch (Exception e) {
                    toast("请输入主版本号");
                }
                break;
            case 14:
                if (archiveTarget.equals(value)) toast(data.archiveVersion(archiveTarget));
                else toast("未归档：版本 ID 不符");
                break;
            case 13:
                if (!value.isEmpty()) {
                    data.installModpack(value);
                    toast("正在安装整合包 " + value);
                }
                break;
            default:
                data.setGameDir(value);
                toast("游戏目录已更新");
                break;
        }
    }

    // ------------------------------------------------------------------ 小工具

    private String viewTitle() {
        switch (view) {
            case HOME:
                return "启动";
            case VERSIONS:
                return "版本列表";
            case CONTENT:
                return "内容管理";
            case ACCOUNTS:
                return "账号";
            case PLUGINS:
                return "插件管理与商店";
            case SETTINGS:
                return "设置";
            case LOGS:
                return "游戏日志";
            default:
                return "键盘帮助";
        }
    }

    private String viewSubtitle() {
        Data.Entry entry = selected();
        switch (view) {
            case HOME:
                return entry == null ? "无版本" : entry.id;
            case VERSIONS:
                return data.instances.size() + " 个版本 · " + data.scanSource;
            case CONTENT:
                return entry == null ? "" : entry.id;
            case ACCOUNTS:
                return data.accounts.all().size() + " 个账号";
            case SETTINGS:
                return "配置文件 ~/.forgotten-melody/mclauncher.cfg";
            case LOGS:
                return MinecraftLauncher.gameLogFile().getAbsolutePath();
            default:
                return "按 Esc 返回";
        }
    }

    private static String loaderLabel(String loader) {
        if (loader == null || loader.isEmpty() || "vanilla".equals(loader)) {
            return "原版";
        }
        if ("neoforge".equals(loader)) {
            return "NeoForge";
        }
        if ("forge".equals(loader)) {
            return "Forge";
        }
        if ("fabric".equals(loader)) {
            return "Fabric";
        }
        if ("quilt".equals(loader)) {
            return "Quilt";
        }
        return loader;
    }

    private static String javaLabel(Data.Entry entry) {
        return entry.javaMajor > 0 ? "Java " + entry.javaMajor : "Java 未探测";
    }

    private static String typeLabel(Account account) {
        if (account == null) {
            return "离线";
        }
        switch (account.type) {
            case MICROSOFT:
                return "正版";
            case AUTHLIB:
                return "外置";
            default:
                return "离线";
        }
    }

    private void textAt(int x, int y, String text, int w, int fg, boolean bold) {
        if (y < contentY || y >= contentY + contentH) {
            return;
        }
        screen.text(x, y, text, w, new Screen.Style(fg, theme.background(), bold));
    }

    private int kv(int x, int y, int w, String key, String value) {
        if (y >= contentY + contentH) {
            return y;
        }
        int keyW = Math.min(12, Math.max(6, w / 5));
        screen.text(x, y, key, keyW, new Screen.Style(theme.textDim(), theme.background()));
        screen.text(x + keyW, y, Screen.clip(value, Math.max(0, w - keyW)), Math.max(0, w - keyW),
                new Screen.Style(theme.text(), theme.background()));
        return y + 1;
    }
}
