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

import java.util.Arrays;

/**
 * 字符画布 + ANSI 渲染。
 *
 * <p>RTML 用 ratatui 的立即模式：每帧重建整块缓冲区，再把有变化的单元格刷到终端。
 * 这里做同样的事，只是缓冲区自己维护。中文按两列宽处理（否则边框会错位），
 * 宽字符占两格：第一格存字符，第二格存空串作为「续格」。
 */
final class Screen {

    private final Theme theme;
    int width;
    int height;

    private String[] chars;
    private int[] fg;
    private int[] bg;
    private byte[] flags;   // bit0 = bold, bit1 = 宽字符续格

    private String[] oldChars;
    private int[] oldFg;
    private int[] oldBg;
    private byte[] oldFlags;

    private static final int BOLD = 1;
    private static final int CONT = 2;

    Screen(Theme theme, int width, int height) {
        this.theme = theme;
        resize(width, height);
    }

    void resize(int width, int height) {
        this.width = Math.max(1, width);
        this.height = Math.max(1, height);
        int size = this.width * this.height;
        chars = new String[size];
        fg = new int[size];
        bg = new int[size];
        flags = new byte[size];
        oldChars = new String[size];
        oldFg = new int[size];
        oldBg = new int[size];
        oldFlags = new byte[size];
        Arrays.fill(oldChars, "");
        Arrays.fill(oldFg, -2);
        Arrays.fill(oldBg, -2);
        clear(theme.background());
    }

    /** 一帧的内容样式（值对象，短命）。 */
    static final class Style {
        final int fg;
        final int bg;
        final boolean bold;

        Style(int fg, int bg) {
            this(fg, bg, false);
        }

        Style(int fg, int bg, boolean bold) {
            this.fg = fg;
            this.bg = bg;
            this.bold = bold;
        }

        Style text(Theme theme) {
            return new Style(theme.text(), bg, bold);
        }

        Style dim(Theme theme) {
            return new Style(theme.textDim(), bg, bold);
        }

        Style bold() {
            return new Style(fg, bg, true);
        }
    }

    void clear(int background) {
        Arrays.fill(chars, " ");
        Arrays.fill(fg, -1);
        Arrays.fill(bg, background);
        Arrays.fill(flags, (byte) 0);
    }

    private int index(int x, int y) {
        return y * width + x;
    }

    private boolean inside(int x, int y) {
        return x >= 0 && y >= 0 && x < width && y < height;
    }

    /** 清掉某个位置（连同它可能牵连的宽字符另一半）。 */
    private void erase(int x, int y, int background) {
        int i = index(x, y);
        if ((flags[i] & CONT) != 0 && x > 0) {
            // 这是宽字符的右半：把左半也清掉，避免留一个孤立的半边字。
            int left = i - 1;
            chars[left] = " ";
            flags[left] = 0;
        } else if (x + 1 < width && (flags[i + 1] & CONT) != 0) {
            int right = i + 1;
            chars[right] = " ";
            flags[right] = 0;
        }
        chars[i] = " ";
        fg[i] = -1;
        bg[i] = background;
        flags[i] = 0;
    }

    private void put(int x, int y, String ch, int color, int background, boolean bold, boolean cont) {
        if (!inside(x, y)) {
            return;
        }
        int i = index(x, y);
        if (chars[i] == null || !chars[i].equals(ch) || fg[i] != color || bg[i] != background
                || (flags[i] & BOLD) != (bold ? BOLD : 0) || (flags[i] & CONT) != (cont ? CONT : 0)) {
            chars[i] = ch;
            fg[i] = color;
            bg[i] = background;
            int f = 0;
            if (bold) {
                f |= BOLD;
            }
            if (cont) {
                f |= CONT;
            }
            flags[i] = (byte) f;
        }
    }

    /** 字符显示宽度：0 = 组合符，2 = 东亚宽字符 / emoji。 */
    static int charWidth(int cp) {
        if (cp == 0) {
            return 0;
        }
        if (cp < 32) {
            return 0;
        }
        if ((cp >= 0x0300 && cp <= 0x036F) || (cp >= 0x1AB0 && cp <= 0x1AFF)
                || (cp >= 0x1DC0 && cp <= 0x1DFF) || (cp >= 0x20D0 && cp <= 0x20FF)
                || (cp >= 0xFE20 && cp <= 0xFE2F) || (cp >= 0x200B && cp <= 0x200F)
                || cp == 0xFEFF) {
            return 0;
        }
        if ((cp >= 0x1100 && cp <= 0x115F) || (cp >= 0x2E80 && cp <= 0xA4CF)
                || (cp >= 0xAC00 && cp <= 0xD7A3) || (cp >= 0xF900 && cp <= 0xFAFF)
                || (cp >= 0xFE10 && cp <= 0xFE19) || (cp >= 0xFE30 && cp <= 0xFE6F)
                || (cp >= 0xFF00 && cp <= 0xFF60) || (cp >= 0xFFE0 && cp <= 0xFFE6)
                || (cp >= 0x1F300 && cp <= 0x1F64F) || (cp >= 0x1F900 && cp <= 0x1F9FF)
                || (cp >= 0x20000 && cp <= 0x3FFFD)) {
            return 2;
        }
        return 1;
    }

    static int width(String text) {
        if (text == null) {
            return 0;
        }
        int total = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            total += charWidth(cp);
            i += Character.charCount(cp);
        }
        return total;
    }

    /** 按显示宽度截断，超长时用 {@code …} 收尾。 */
    static String clip(String text, int max) {
        if (text == null) {
            return "";
        }
        if (max <= 0) {
            return "";
        }
        if (width(text) <= max) {
            return text;
        }
        StringBuilder out = new StringBuilder();
        int used = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            int w = charWidth(cp);
            if (used + w > max - 1) {
                break;
            }
            out.appendCodePoint(cp);
            used += w;
            i += Character.charCount(cp);
        }
        out.append('…');
        return out.toString();
    }

    /** 忽略 ANSI 转义之外的控制字符（避免把终端搞乱）。 */
    private static String sanitize(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            if (cp == '\t') {
                out.append("    ");
            } else if (cp >= 32 || cp == 0) {
                out.appendCodePoint(cp);
            }
            i += Character.charCount(cp);
        }
        return out.toString();
    }

    /** 写一段文本，返回结束的 x（已考虑宽字符）。 */
    int text(int x, int y, String text, int maxWidth, Style style) {
        String clean = sanitize(text);
        int end = x + maxWidth;
        int cx = x;
        for (int i = 0; i < clean.length(); ) {
            int cp = clean.codePointAt(i);
            i += Character.charCount(cp);
            int w = charWidth(cp);
            if (w == 0) {
                continue;
            }
            if (cx + w > end) {
                break;
            }
            String ch = new String(Character.toChars(cp));
            erase(cx, y, style.bg);
            put(cx, y, ch, style.fg, style.bg, style.bold, false);
            if (w == 2) {
                if (cx + 1 < end) {
                    erase(cx + 1, y, style.bg);
                    put(cx + 1, y, "", style.fg, style.bg, style.bold, true);
                }
            }
            cx += w;
        }
        return cx;
    }

    /** 带对齐的文本（0 左、1 居中、2 右）。 */
    void textAlign(int x, int y, int width, String text, Style style, int align) {
        String value = clip(text, width);
        int padding = Math.max(0, width - width(value));
        int start = align == 1 ? x + padding / 2 : align == 2 ? x + padding : x;
        text(start, y, value, width, style);
    }

    void fill(int x, int y, int w, int h, int color) {
        for (int row = 0; row < h; row++) {
            for (int col = 0; col < w; col++) {
                if (inside(x + col, y + row)) {
                    int i = index(x + col, y + row);
                    chars[i] = " ";
                    fg[i] = -1;
                    bg[i] = color;
                    flags[i] = 0;
                }
            }
        }
    }

    /** 画一个带标题的框。 */
    void box(int x, int y, int w, int h, String title, Style style) {
        if (w < 2 || h < 2) {
            return;
        }
        String[] set = corners(theme.borderStyle);
        // 先铺底色（框内不额外铺，保持终端背景）
        int right = x + w - 1;
        int bottom = y + h - 1;
        for (int col = 1; col < w - 1; col++) {
            put(x + col, y, set[0], style.fg, style.bg, false, false);
            put(x + col, bottom, set[0], style.fg, style.bg, false, false);
        }
        for (int row = 1; row < h - 1; row++) {
            put(x, y + row, set[1], style.fg, style.bg, false, false);
            put(right, y + row, set[1], style.fg, style.bg, false, false);
        }
        put(x, y, set[2], style.fg, style.bg, false, false);
        put(right, y, set[3], style.fg, style.bg, false, false);
        put(x, bottom, set[4], style.fg, style.bg, false, false);
        put(right, bottom, set[5], style.fg, style.bg, false, false);
        if (title != null && !title.isEmpty() && w > 4) {
            // 标题两侧留一个空格，仿 ratatui 的 Block::title
            text(x + 2, y, " " + title + " ", w - 4, style);
        }
    }

    /** 纯文本导出：给 CI 快照和重定向用的，不带 ANSI 颜色。 */
    void dump(Terminal terminal) {
        StringBuilder out = new StringBuilder(width * height + height);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int i = index(x, y);
                if ((flags[i] & CONT) != 0) {
                    continue;
                }
                String ch = chars[i];
                out.append(ch == null || ch.isEmpty() ? ' ' : ch);
            }
            out.append('\n');
        }
        terminal.write(out.toString());
        terminal.flush();
    }

    /** 把一帧刷到终端；只输出与上一帧有变化的单元格。 */
    void render(Terminal terminal) {
        StringBuilder out = new StringBuilder(width * height * 4);
        out.append("\u001b[H");
        int lastFg = -2;
        int lastBg = -2;
        boolean lastBold = false;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int i = index(x, y);
                if ((flags[i] & CONT) != 0) {
                    continue;   // 宽字符右半：前一个字符已经占了这一列
                }
                boolean changed = !equals(oldChars[i], chars[i]) || oldFg[i] != fg[i]
                        || oldBg[i] != bg[i] || oldFlags[i] != flags[i];
                if (!changed) {
                    continue;
                }
                // 只有真发生变化的单元格才移动光标，减少闪烁
                out.append("\u001b[").append(y + 1).append(';').append(x + 1).append('H');
                int styleFg = fg[i];
                int styleBg = bg[i];
                boolean bold = (flags[i] & BOLD) != 0;
                if (styleBg != lastBg) {
                    out.append(bg(styleBg));
                    lastBg = styleBg;
                }
                if (styleFg != lastFg || bold != lastBold) {
                    out.append(fg(styleFg, bold));
                    lastFg = styleFg;
                    lastBold = bold;
                }
                String ch = chars[i];
                out.append(ch == null || ch.isEmpty() ? " " : ch);
            }
            // 行尾统一清到行末，防止旧内容残留
            out.append("\u001b[0m");
            lastFg = -2;
            lastBg = -2;
            lastBold = false;
        }
        out.append("\u001b[0m");
        terminal.write(out.toString());
        // 交换缓冲区
        String[] tc = oldChars;
        oldChars = chars;
        chars = tc;
        int[] tf = oldFg;
        oldFg = fg;
        fg = tf;
        int[] tb = oldBg;
        oldBg = bg;
        bg = tb;
        byte[] tfl = oldFlags;
        oldFlags = flags;
        flags = tfl;
        // 新缓冲区先和旧内容保持一致，下一帧只画增量
        System.arraycopy(oldChars, 0, chars, 0, chars.length);
        System.arraycopy(oldFg, 0, fg, 0, fg.length);
        System.arraycopy(oldBg, 0, bg, 0, bg.length);
        System.arraycopy(oldFlags, 0, flags, 0, flags.length);
    }

    private static boolean equals(String a, String b) {
        return a == null ? b == null || b.isEmpty() : a.equals(b);
    }

    private String fg(int color, boolean bold) {
        StringBuilder sb = new StringBuilder();
        if (bold) {
            sb.append("\u001b[1m");
        } else {
            sb.append("\u001b[22m");
        }
        if (color < 0) {
            sb.append("\u001b[39m");
        } else {
            sb.append("\u001b[38;2;").append((color >> 16) & 0xFF).append(';')
                    .append((color >> 8) & 0xFF).append(';').append(color & 0xFF).append('m');
        }
        return sb.toString();
    }

    private String bg(int color) {
        if (color < 0) {
            return "\u001b[49m";
        }
        return "\u001b[48;2;" + ((color >> 16) & 0xFF) + ';' + ((color >> 8) & 0xFF) + ';'
                + (color & 0xFF) + 'm';
    }

    /** 边框字符表：横、竖、四角、左下、右下（RTML 的 rounded/plain/double/thick）。 */
    private static String[] corners(String style) {
        if ("plain".equals(style)) {
            return new String[]{"─", "│", "┌", "┐", "└", "┘"};
        }
        if ("double".equals(style)) {
            return new String[]{"═", "║", "╔", "╗", "╚", "╝"};
        }
        if ("thick".equals(style)) {
            return new String[]{"━", "┃", "┏", "┓", "┗", "┛"};
        }
        return new String[]{"─", "│", "╭", "╮", "╰", "╯"};
    }
}
