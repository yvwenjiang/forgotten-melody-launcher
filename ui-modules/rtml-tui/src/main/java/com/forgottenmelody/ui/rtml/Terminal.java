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
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;

/**
 * 终端适配层。
 *
 * <p>RTML 上游用 crossterm 进 raw 模式、读按键、量尺寸。Java 8 没有标准 API，
 * 这里按平台退回到最可靠的办法：
 * <ul>
 *   <li>POSIX：{@code stty -echo -icanon min 1 time 0} 进 raw，{@code stty size} 量尺寸；</li>
 *   <li>Windows：尽力用 PowerShell 打开 VT 处理（否则 ANSI 会显示成乱码），
 *       输入退化为「行模式」——单字母命令仍然可用，方向键不可用；</li>
 *   <li>{@code --plain}：完全不碰终端，用于 CI 快照与重定向输出。</li>
 * </ul>
 */
final class Terminal {

    static final boolean WINDOWS = System.getProperty("os.name", "")
            .toLowerCase(java.util.Locale.ROOT).contains("win");

    private final boolean plain;
    private final InputStream in = System.in;
    private final OutputStream out = System.out;
    private final Charset charset = Charset.forName("UTF-8");
    private String savedStty;
    private boolean started;
    private long lastSizeAt;
    private int cachedWidth = 100;
    private int cachedHeight = 34;

    Terminal(boolean plain) {
        this.plain = plain;
    }

    boolean plain() {
        return plain;
    }

    void start() {
        if (started || plain) {
            return;
        }
        started = true;
        if (!WINDOWS) {
            savedStty = exec("stty -g < /dev/tty");
            exec("stty -echo -icanon min 1 time 0 < /dev/tty");
        } else {
            enableWindowsAnsi();
        }
        // 备用屏 + 隐藏光标 + 清屏
        write("\u001b[?1049h\u001b[?25l\u001b[2J\u001b[H");
    }

    void stop() {
        if (plain) {
            return;
        }
        write("\u001b[0m\u001b[?25h\u001b[?1049l");
        flush();
        if (!WINDOWS) {
            if (savedStty != null && !savedStty.isEmpty()) {
                exec("stty " + savedStty + " < /dev/tty");
            } else {
                exec("stty sane < /dev/tty");
            }
        }
        started = false;
    }

    void write(String text) {
        try {
            out.write(text.getBytes(charset));
        } catch (IOException ignored) {
            // 终端断开（SSH 掉线）时不再重试。
        }
    }

    void flush() {
        try {
            out.flush();
        } catch (IOException ignored) {
            // 忽略。
        }
    }

    // ------------------------------------------------------------------ 尺寸

    int[] size() {
        if (plain) {
            return new int[]{cachedWidth, cachedHeight};
        }
        long now = System.currentTimeMillis();
        if (now - lastSizeAt < 800) {
            return new int[]{cachedWidth, cachedHeight};
        }
        lastSizeAt = now;
        int width = 0;
        int height = 0;
        String envCols = System.getenv("COLUMNS");
        String envLines = System.getenv("LINES");
        // 非 Windows：stty size 最准（窗口缩放后也能拿到新值）
        if (!WINDOWS) {
            String size = exec("stty size < /dev/tty");
            if (size != null) {
                String[] parts = size.trim().split("\\s+");
                if (parts.length == 2) {
                    try {
                        height = Integer.parseInt(parts[0]);
                        width = Integer.parseInt(parts[1]);
                    } catch (NumberFormatException ignored) {
                        // 落到环境变量
                    }
                }
            }
        }
        if (width <= 0) {
            width = parseInt(envCols, 0);
        }
        if (height <= 0) {
            height = parseInt(envLines, 0);
        }
        if (width <= 0) {
            width = WINDOWS ? 100 : 100;
        }
        if (height <= 0) {
            height = WINDOWS ? 30 : 34;
        }
        cachedWidth = Math.max(40, width);
        cachedHeight = Math.max(16, height);
        return new int[]{cachedWidth, cachedHeight};
    }

    void forceSize(int width, int height) {
        cachedWidth = Math.max(20, width);
        cachedHeight = Math.max(10, height);
    }

    private static int parseInt(String value, int fallback) {
        if (value == null || value.trim().isEmpty()) {
            return fallback;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private String exec(String command) {
        try {
            ProcessBuilder builder = WINDOWS
                    ? new ProcessBuilder("cmd", "/c", command)
                    : new ProcessBuilder("sh", "-c", command);
            builder.redirectErrorStream(true);
            File sink = new File(WINDOWS ? "NUL" : "/dev/null");
            builder.redirectError(ProcessBuilder.Redirect.to(sink));
            Process process = builder.start();
            java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
            InputStream stream = process.getInputStream();
            byte[] chunk = new byte[256];
            int read;
            while ((read = stream.read(chunk)) > 0) {
                buffer.write(chunk, 0, read);
            }
            process.waitFor();
            return new String(buffer.toByteArray(), charset).trim();
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ 读键

    /**
     * 阻塞 / 半阻塞地读一个键。
     *
     * @param timeoutMs 超时；0 表示一直等
     * @return 键名（{@code up/down/left/right/enter/esc/tab/backspace/pgup/pgdn/home/end}）
     *         或单个字符；超时返回 {@code null}
     */
    String readKey(int timeoutMs) {
        if (plain) {
            return null;
        }
        try {
            long deadline = timeoutMs <= 0 ? Long.MAX_VALUE : System.currentTimeMillis() + timeoutMs;
            int first;
            do {
                if (in.available() > 0) {
                    first = in.read();
                    break;
                }
                if (System.currentTimeMillis() >= deadline) {
                    return null;
                }
                Thread.sleep(15);
            } while (true);

            if (first < 0) {
                return "eof";
            }
            if (first == 27) {
                return readEscape();
            }
            if (first == '\r' || first == '\n') {
                return "enter";
            }
            if (first == '\t') {
                return "tab";
            }
            if (first == 127 || first == 8) {
                return "backspace";
            }
            if (first == 3) {
                return "ctrl-c";
            }
            // UTF-8 多字节（中文等）：补齐后再解码
            if ((first & 0x80) != 0) {
                int need = first >= 0xF0 ? 3 : first >= 0xE0 ? 2 : 1;
                byte[] bytes = new byte[need + 1];
                bytes[0] = (byte) first;
                for (int i = 1; i <= need; i++) {
                    if (in.available() <= 0) {
                        Thread.sleep(5);
                    }
                    bytes[i] = (byte) in.read();
                }
                return new String(bytes, charset);
            }
            return String.valueOf((char) first);
        } catch (Exception e) {
            return "eof";
        }
    }

    private String readEscape() throws Exception {
        // 只等很短的时间，避免单独按 Esc 时卡住
        long deadline = System.currentTimeMillis() + 60;
        while (in.available() <= 0) {
            if (System.currentTimeMillis() > deadline) {
                return "esc";
            }
            Thread.sleep(5);
        }
        int second = in.read();
        if (second != '[' && second != 'O' && second != 0xE0) {
            return "esc";
        }
        StringBuilder seq = new StringBuilder();
        while (in.available() > 0) {
            int c = in.read();
            seq.append((char) c);
            if (Character.isLetter((char) c) || c == '~') {
                break;
            }
        }
        String s = seq.toString();
        if (s.endsWith("A")) {
            return "up";
        }
        if (s.endsWith("B")) {
            return "down";
        }
        if (s.endsWith("C")) {
            return "right";
        }
        if (s.endsWith("D")) {
            return "left";
        }
        if (s.endsWith("H") || s.equals("1~") || s.equals("7~")) {
            return "home";
        }
        if (s.endsWith("F") || s.equals("4~") || s.equals("8~")) {
            return "end";
        }
        if (s.equals("5~")) {
            return "pgup";
        }
        if (s.equals("6~")) {
            return "pgdn";
        }
        if (s.equals("3~")) {
            return "delete";
        }
        if (s.equals("2~")) {
            return "insert";
        }
        return "esc";
    }

    /**
     * Windows：用 PowerShell 调 kernel32 打开 VT 处理。
     *
     * <p>控制台模式是屏幕缓冲区的属性，子进程改完父进程同样生效；失败时（旧版
     * Windows / PowerShell 被策略禁用）只是 ANSI 颜色失效，界面仍可操作。
     */
    private void enableWindowsAnsi() {
        String script = "Add-Type -Namespace W -Name C -MemberDefinition '"
                + "[DllImport(\\\"kernel32.dll\\\")] public static extern IntPtr GetStdHandle(int n);"
                + "[DllImport(\\\"kernel32.dll\\\")] public static extern bool GetConsoleMode(IntPtr h, out uint m);"
                + "[DllImport(\\\"kernel32.dll\\\")] public static extern bool SetConsoleMode(IntPtr h, uint m);';"
                + "$h=0; $m=0; [W.C]::GetConsoleMode(0,[ref]$m) | Out-Null;"
                + "$o=0; [W.C]::GetConsoleMode([W.C]::GetStdHandle(-11),[ref]$o) | Out-Null;"
                + "[W.C]::SetConsoleMode([W.C]::GetStdHandle(-11), $o -bor 4) | Out-Null;";
        exec("powershell -NoProfile -ExecutionPolicy Bypass -Command \"" + script + "\"");
    }
}
