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

import com.forgottenmelody.config.ConfigStore;

/**
 * RTML 终端界面的入口。
 *
 * <p>可以用两种方式启动：
 * <pre>
 *   java -cp launcher-core.jar:rtml-tui.jar com.forgottenmelody.ui.rtml.RtmlMain
 *   java -jar launcher-core.jar --ui-module rtml-tui.jar [参数]
 *   java -jar rtml-tui.jar            # 清单里带 Class-Path: launcher-core.jar
 * </pre>
 *
 * <p>这个模块不依赖 launcher-ui.jar，也不含任何 Swing/AWT 代码。
 */
public final class RtmlMain {

    private RtmlMain() {
    }

    public static void main(String[] args) {
        boolean plain = false;
        boolean snapshot = false;
        int width = 0;
        int height = 0;
        String themeName = null;
        String viewName = null;
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            if ("--plain".equals(arg) || "--no-color".equals(arg)) {
                plain = true;
            } else if ("--snapshot".equals(arg)) {
                snapshot = true;
                plain = true;
            } else if ("--view".equals(arg) && i + 1 < args.length) {
                viewName = args[++i];
            } else if ("--width".equals(arg) && i + 1 < args.length) {
                width = parseInt(args[++i], 0);
            } else if ("--height".equals(arg) && i + 1 < args.length) {
                height = parseInt(args[++i], 0);
            } else if ("--theme".equals(arg) && i + 1 < args.length) {
                themeName = args[++i];
            } else if ("--help".equals(arg) || "-h".equals(arg)) {
                usage();
                return;
            } else if ("--version".equals(arg)) {
                System.out.println("rtml-tui " + com.forgottenmelody.mc.MinecraftLauncher.LAUNCHER_VERSION);
                return;
            }
        }
        ConfigStore config = new ConfigStore();
        Data data = new Data(config);
        try {
            data.reload();
        } catch (Throwable t) {
            data.setStatus("扫描版本失败：" + t.getMessage());
        }
        Terminal terminal = new Terminal(plain);
        App app = new App(data, terminal, plain);
        if (themeName != null) {
            app.setTheme(themeName);
        }
        if (viewName != null) {
            app.setView(viewName);
        }
        if (plain && !snapshot) {
            // 纯文本模式没法读按键，渲染一帧就退出，方便 `--plain > ui.txt`
            snapshot = true;
        }
        if (snapshot) {
            app.snapshotOnce(width > 0 ? width : 110, height > 0 ? height : 36);
            return;
        }
        app.run();
    }

    private static int parseInt(String value, int fallback) {
        try {
            return Integer.parseInt(value.trim());
        } catch (Exception e) {
            return fallback;
        }
    }

    private static void usage() {
        System.out.println("RTML TUI —— 未尽之弦（Unfinished Strings）的终端界面（独立模块）");
        System.out.println();
        System.out.println("用法： java -jar launcher-core.jar --ui-module rtml-tui.jar [选项]");
        System.out.println();
        System.out.println("  --theme <名字>   gruvbox|dracula|nord|catppuccin|tokyo-night|");
        System.out.println("                   one-dark|solarized|rose-pine|terminal");
        System.out.println("  --plain          不输出 ANSI 颜色，渲染一帧后退出");
        System.out.println("  --snapshot       渲染一帧纯文本后退出（--width/--height 指定尺寸）");
        System.out.println("  --view <页面>    home|versions|content|accounts|settings|logs|help");
        System.out.println("  --width  <列>    快照宽度（默认 110）");
        System.out.println("  --height <行>    快照高度（默认 36）");
        System.out.println("  --help           显示本帮助");
        System.out.println();
        System.out.println("界面按键：1-5 切换页面，↑↓ 选择，Enter 执行，f 启动，");
        System.out.println("          x 结束游戏，r 刷新，d 打开实例目录，t 换主题，q 退出。");
        System.out.println("配色也可以用 ~/.forgotten-melody/rtml-theme.toml 固定（见主题源码注释）。");
    }
}
