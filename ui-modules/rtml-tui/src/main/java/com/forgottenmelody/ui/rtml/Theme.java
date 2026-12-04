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

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * RTML 界面配色。
 *
 * <p>上游 RTML（{@code https://github.com/MEKCCK/RTML}）的视觉语言来自
 * ratatui-themekit：默认 gruvbox，支持 dracula / nord / catppuccin / tokyo-night /
 * terminal 等内置主题，以及 {@code config/theme/*.toml} 自定义覆盖。本模块把这套
 * 配色原样搬到 ANSI 真彩色上，配置文件路径换成启动器自己的目录：
 *
 * <pre>
 *   ~/.forgotten-melody/rtml-theme.toml
 *   theme = "gruvbox"          # 内置主题名
 *   border_style = "rounded"   # rounded|plain|double|thick
 *   [custom]
 *   accent = { Rgb = [249, 115, 22] }
 *   text = "White"
 * </pre>
 *
 * <p>颜色用 {@code 0xRRGGBB} 表示，{@code -1} 表示交给终端默认色。
 */
final class Theme {

    int background = -1;
    int surface = -1;
    int border = -1;
    int accent = -1;
    int accentDim = -1;
    int text = -1;
    int textDim = -1;
    int textBright = -1;
    int success = -1;
    int error = -1;
    int warning = -1;
    int info = -1;

    /** rounded / plain / double / thick。 */
    String borderStyle = "rounded";

    /** 纯文本模式（CI 快照、日志重定向）：不输出任何 ANSI 颜色。 */
    final boolean colorless;

    private Theme(boolean colorless) {
        this.colorless = colorless;
    }

    int accent() {
        return colorless ? -1 : accent;
    }

    int border() {
        return colorless ? -1 : border;
    }

    int surface() {
        return colorless ? -1 : surface;
    }

    int background() {
        return colorless ? -1 : background;
    }

    int text() {
        return colorless ? -1 : text;
    }

    int textDim() {
        return colorless ? -1 : textDim;
    }

    int textBright() {
        return colorless ? -1 : textBright;
    }

    int success() {
        return colorless ? -1 : success;
    }

    int error() {
        return colorless ? -1 : error;
    }

    int warning() {
        return colorless ? -1 : warning;
    }

    int info() {
        return colorless ? -1 : info;
    }

    // ------------------------------------------------------------------ 内置主题

    static Theme load(File override, boolean colorless) {
        Theme theme = new Theme(colorless);
        theme.apply("gruvbox");
        if (override != null && override.isFile()) {
            theme.parse(override);
        } else {
            theme.parse(defaultConfigFile());
        }
        return theme;
    }

    /** 按名字取内置主题（设置里切换主题用）。 */
    static Theme of(String id, boolean colorless) {
        Theme theme = new Theme(colorless);
        theme.apply(id);
        return theme;
    }

    private static File defaultConfigFile() {
        return new File(new File(System.getProperty("user.home", "."), ".forgotten-melody"),
                "rtml-theme.toml");
    }

    private void apply(String id) {
        String key = id == null ? "gruvbox" : id.trim().toLowerCase(java.util.Locale.ROOT);
        if (key.endsWith(".toml")) {
            key = key.substring(0, key.length() - 5);
        }
        if ("dracula".equals(key)) {
            set(0x282A36, 0x44475A, 0x6272A4, 0xFF79C6, 0xBD93F9,
                    0xF8F8F2, 0x6272A4, 0xFFFFFF, 0x50FA7B, 0xFF5555, 0xF1FA8C, 0x8BE9FD);
        } else if ("nord".equals(key)) {
            set(0x2E3440, 0x3B4252, 0x4C566A, 0x88C0D0, 0x5E81AC,
                    0xD8DEE9, 0x81A1C1, 0xECEFF4, 0xA3BE8C, 0xBF616A, 0xEBCB8B, 0x81A1C1);
        } else if ("catppuccin".equals(key) || "catppuccin-mocha".equals(key)) {
            set(0x1E1E2E, 0x313244, 0x45475A, 0xF5C2E7, 0xCBA6F7,
                    0xCDD6F4, 0x7F849C, 0xF5E0DC, 0xA6E3A1, 0xF38BA8, 0xF9E2AF, 0x89DCEB);
        } else if ("tokyo-night".equals(key) || "tokyonight".equals(key)) {
            set(0x1A1B26, 0x24283B, 0x414868, 0x7AA2F7, 0xBB9AF7,
                    0xC0CAF5, 0x565F89, 0xFFFFFF, 0x9ECE6A, 0xF7768E, 0xE0AF68, 0x7DCFFF);
        } else if ("one-dark".equals(key) || "onedark".equals(key)) {
            set(0x282C34, 0x2C313A, 0x3E4451, 0x61AFEF, 0xC678DD,
                    0xABB2BF, 0x5C6370, 0xFFFFFF, 0x98C379, 0xE06C75, 0xE5C07B, 0x56B6C2);
        } else if ("solarized".equals(key)) {
            set(0x002B36, 0x073642, 0x586E75, 0x268BD2, 0x2AA198,
                    0x839496, 0x586E75, 0xFDF6E3, 0x859900, 0xDC322F, 0xB58900, 0x2AA198);
        } else if ("rose-pine".equals(key) || "rosepine".equals(key)) {
            set(0x191724, 0x1F1D2E, 0x403D52, 0xEBBCBA, 0xC4A7E7,
                    0xE0DEF4, 0x6E6A86, 0xFFFFFF, 0x9CCFD8, 0xEB6F92, 0xF6C177, 0x31748F);
        } else if ("terminal".equals(key)) {
            set(-1, -1, -1, 0x7FC7FF, 0x5C9BD6,
                    -1, 0x888888, 0xFFFFFF, 0x5FD75F, 0xFF5F5F, 0xFFD75F, 0x5FD7D7);
        } else {
            // gruvbox dark（RTML 默认）
            set(0x282828, 0x3C3836, 0x504945, 0xFE8019, 0xD65D0E,
                    0xEBDBB2, 0xA89984, 0xFBF1C7, 0xB8BB26, 0xFB4934, 0xFABD2F, 0x83A598);
        }
    }

    private void set(int bg, int surface, int border, int accent, int accentDim,
                     int text, int textDim, int textBright,
                     int success, int error, int warning, int info) {
        this.background = bg;
        this.surface = surface;
        this.border = border;
        this.accent = accent;
        this.accentDim = accentDim;
        this.text = text;
        this.textDim = textDim;
        this.textBright = textBright;
        this.success = success;
        this.error = error;
        this.warning = warning;
        this.info = info;
    }

    // ------------------------------------------------------------------ 解析

    private void parse(File file) {
        String content = com.forgottenmelody.util.Text.readOrNull(file);
        if (content == null) {
            return;
        }
        String section = "";
        for (String raw : content.split("\r?\n")) {
            String line = stripComment(raw).trim();
            if (line.isEmpty()) {
                continue;
            }
            if (line.startsWith("[") && line.endsWith("]")) {
                section = line.substring(1, line.length() - 1).trim().toLowerCase(java.util.Locale.ROOT);
                continue;
            }
            int eq = line.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String key = line.substring(0, eq).trim().toLowerCase(java.util.Locale.ROOT);
            String value = line.substring(eq + 1).trim();
            if (section.isEmpty()) {
                if ("theme".equals(key)) {
                    apply(unquote(value));
                } else if ("border_style".equals(key)) {
                    String style = unquote(value).toLowerCase(java.util.Locale.ROOT);
                    if ("plain".equals(style) || "double".equals(style) || "thick".equals(style)
                            || "rounded".equals(style)) {
                        borderStyle = style;
                    }
                }
            } else if ("custom".equals(section)) {
                Integer color = color(value);
                if (color != null) {
                    applyOverride(key, color.intValue());
                }
            }
        }
    }

    private void applyOverride(String key, int color) {
        if ("accent".equals(key)) {
            accent = color;
        } else if ("accent_dim".equals(key)) {
            accentDim = color;
        } else if ("text".equals(key)) {
            text = color;
        } else if ("text_dim".equals(key)) {
            textDim = color;
        } else if ("text_bright".equals(key)) {
            textBright = color;
        } else if ("success".equals(key)) {
            success = color;
        } else if ("error".equals(key)) {
            error = color;
        } else if ("warning".equals(key)) {
            warning = color;
        } else if ("info".equals(key)) {
            info = color;
        } else if ("border".equals(key)) {
            border = color;
        } else if ("surface".equals(key)) {
            surface = color;
        } else if ("background".equals(key)) {
            background = color;
        }
    }

    private static String stripComment(String line) {
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                quoted = !quoted;
            } else if (c == '#' && !quoted) {
                return line.substring(0, i);
            }
        }
        return line;
    }

    private static String unquote(String value) {
        String v = value.trim();
        if (v.length() >= 2 && v.charAt(0) == '"' && v.charAt(v.length() - 1) == '"') {
            return v.substring(1, v.length() - 1);
        }
        if (v.length() >= 2 && v.charAt(0) == '\'' && v.charAt(v.length() - 1) == '\'') {
            return v.substring(1, v.length() - 1);
        }
        return v;
    }

    /** 解析 {@code { Rgb = [r, g, b] }} 或 {@code "Red"} / {@code "DarkGray"}。 */
    static Integer color(String value) {
        String v = value.trim();
        if (v.startsWith("{")) {
            int open = v.indexOf('[');
            int close = v.indexOf(']');
            if (open > 0 && close > open) {
                String[] parts = v.substring(open + 1, close).split(",");
                if (parts.length >= 3) {
                    try {
                        int r = clamp(Integer.parseInt(parts[0].trim()));
                        int g = clamp(Integer.parseInt(parts[1].trim()));
                        int b = clamp(Integer.parseInt(parts[2].trim()));
                        return Integer.valueOf((r << 16) | (g << 8) | b);
                    } catch (NumberFormatException ignored) {
                        return null;
                    }
                }
            }
            return null;
        }
        String name = unquote(v).toLowerCase(java.util.Locale.ROOT);
        Map<String, Integer> named = NAMED;
        return named.get(name);
    }

    private static int clamp(int value) {
        return value < 0 ? 0 : (value > 255 ? 255 : value);
    }

    private static final Map<String, Integer> NAMED = new LinkedHashMap<String, Integer>();

    static {
        NAMED.put("black", Integer.valueOf(0x000000));
        NAMED.put("red", Integer.valueOf(0xE06C75));
        NAMED.put("green", Integer.valueOf(0x98C379));
        NAMED.put("yellow", Integer.valueOf(0xE5C07B));
        NAMED.put("blue", Integer.valueOf(0x61AFEF));
        NAMED.put("magenta", Integer.valueOf(0xC678DD));
        NAMED.put("cyan", Integer.valueOf(0x56B6C2));
        NAMED.put("gray", Integer.valueOf(0x808080));
        NAMED.put("grey", Integer.valueOf(0x808080));
        NAMED.put("darkgray", Integer.valueOf(0x4B5263));
        NAMED.put("darkgrey", Integer.valueOf(0x4B5263));
        NAMED.put("lightred", Integer.valueOf(0xFF6B6B));
        NAMED.put("lightgreen", Integer.valueOf(0xB8E994));
        NAMED.put("lightyellow", Integer.valueOf(0xFFE08A));
        NAMED.put("lightblue", Integer.valueOf(0x82AAFF));
        NAMED.put("lightmagenta", Integer.valueOf(0xE39FF6));
        NAMED.put("lightcyan", Integer.valueOf(0x8BE9FD));
        NAMED.put("white", Integer.valueOf(0xFFFFFF));
    }
}
