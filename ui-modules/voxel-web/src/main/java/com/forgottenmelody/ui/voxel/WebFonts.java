/*
 * SPDX-License-Identifier: MIT
 * Copyright (C) 2025 yvwenjiang 及贡献者
 * Copyright (c) 2026 FlashyBow2077（Voxel Launcher 原作者）
 *
 * 本文件属于「网页界面」部分，以MIT发布，全文见 LICENSES/MIT.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

/*
 * voxel-web —— 内嵌窗口里中文变「方框」的修复。
 */
package com.forgottenmelody.ui.voxel;

import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 给内嵌网页界面找一个能画中文的字体文件，用 {@code @font-face} 喂给 WebView。
 *
 * <p><b>为什么非要这么绕：</b>JavaFX WebView 里，CSS 写 {@code font-family: "Noto Sans CJK SC"}
 * 也没用——文字按字体族去 Prism 的字体工厂查，查到的是一个「逻辑字体」，
 * 真正画字时拿不到汉字字形，于是每个字都变成同一个空心方框（豆腐块）。
 * 但同一个字体文件，只要用 {@code @font-face src: url(...)} 交给 WebKit 自己加载，
 * 汉字就能正常画出来（这一点是实测确认的，见 tools/WebFontProbe.java）。
 *
 * <p>所以做法是：启动时在系统里找一个中文字体文件 → 由本地 HTTP 服务把文件本身发出去 →
 * 页面里注入 {@code @font-face} → 字体栈里把它放在最后（拉丁字母仍用系统原生字体，
 * 逐字回退会把汉字交给它）。
 *
 * <p>找不到字体时返回空 CSS，页面就是原来的样子（该方框还是方框）——不假装修好了。
 */
final class WebFonts {

    /** 页面里用的字体族名；不要含空格以外的特殊字符，省得转义。 */
    static final String FAMILY = "Melody CJK";

    private static File cached;
    private static boolean looked;

    private WebFonts() {
    }

    /** 找一个覆盖中文的字体文件；没有就返回 null。 */
    static synchronized File cjk() {
        if (!looked) {
            looked = true;
            cached = discover();
            if (cached != null) {
                System.out.println("[web] 中文字体：" + cached.getPath()
                        + "（" + (cached.length() / 1024) + " KB）");
            } else {
                System.out.println("[web] 没找到中文字体文件；内嵌窗口里的汉字可能显示为方框。"
                        + " 装一个中文字体（如 fonts-noto-cjk）即可。");
            }
        }
        return cached;
    }

    /** 注入页面的 CSS；没有可用字体时返回空串。 */
    static String css() {
        if (cjk() == null) {
            return "/* 本机没找到中文字体，跳过 @font-face */\n";
        }
        // 不写 format()：有的系统字体是 .ttc 集合，写了 format('truetype') 反而会被拒。
        return "@font-face{font-family:\"" + FAMILY + "\";src:url(\"/font/cjk\");font-display:swap}\n";
    }

    /** 字体文件的 Content-Type（WebKit 不看也认，但别发成 text/plain）。 */
    static String contentType(File file) {
        String name = file.getName().toLowerCase(java.util.Locale.ROOT);
        if (name.endsWith(".ttc") || name.endsWith(".otc")) {
            return "font/collection";
        }
        if (name.endsWith(".otf")) {
            return "font/otf";
        }
        return "font/ttf";
    }

    private static File discover() {
        List<File> candidates = new ArrayList<File>();
        for (String path : knownPaths()) {
            File file = new File(path);
            if (file.isFile() && file.length() > 0) {
                candidates.add(file);
            }
        }
        if (candidates.isEmpty()) {
            candidates.addAll(fontconfig());
        }
        if (candidates.isEmpty()) {
            return null;
        }
        // 优先单面字体（.ttf/.otf，加载快、体积小），其次才用集合（.ttc）
        File best = null;
        for (File file : candidates) {
            if (best == null || score(file) < score(best)) {
                best = file;
            }
        }
        return best;
    }

    /** 越小越好；单面字体比集合更优。 */
    private static long score(File file) {
        String name = file.getName().toLowerCase(java.util.Locale.ROOT);
        long bonus = (name.endsWith(".ttf") || name.endsWith(".otf")) ? 0 : 1L << 32;
        return bonus + file.length();
    }

    private static List<String> knownPaths() {
        String os = System.getProperty("os.name", "");
        String lower = os.toLowerCase(java.util.Locale.ROOT);
        List<String> paths = new ArrayList<String>();
        if (lower.contains("win")) {
            String fonts = System.getenv("WINDIR") == null
                    ? "C:\\Windows\\Fonts" : System.getenv("WINDIR") + "\\Fonts";
            paths.addAll(Arrays.asList(fonts + "\\msyh.ttc", fonts + "\\msyh.ttf",
                    fonts + "\\Deng.ttf", fonts + "\\simhei.ttf", fonts + "\\simsun.ttc",
                    fonts + "\\msyhl.ttc"));
        } else if (lower.contains("mac")) {
            paths.addAll(Arrays.asList("/System/Library/Fonts/PingFang.ttc",
                    "/System/Library/Fonts/Hiragino Sans GB.ttc",
                    "/System/Library/Fonts/STHeiti Light.ttc",
                    "/Library/Fonts/Arial Unicode.ttf"));
        } else {
            paths.addAll(Arrays.asList(
                    "/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc",
                    "/usr/share/fonts/truetype/wqy/wqy-microhei.ttc",
                    "/usr/share/fonts/truetype/wqy/wqy-zenhei.ttc",
                    "/usr/share/fonts/noto-cjk/NotoSansCJK-Regular.ttc",
                    "/usr/share/fonts/google-noto-cjk/NotoSansCJK-Regular.ttc",
                    "/usr/share/fonts/truetype/droid/DroidSansFallbackFull.ttf",
                    "/usr/share/fonts/truetype/arphic/uming.ttc"));
        }
        return paths;
    }

    /** 用 fontconfig 问一次「谁负责中文」——装了但不在常见路径时靠它。 */
    private static List<File> fontconfig() {
        List<File> files = new ArrayList<File>();
        for (String query : new String[]{"sans-serif:lang=zh", "sans-serif"}) {
            for (String path : runFcMatch(query)) {
                File file = new File(path);
                if (file.isFile() && !files.contains(file)) {
                    files.add(file);
                }
            }
            if (!files.isEmpty()) {
                break;
            }
        }
        return files;
    }

    private static List<String> runFcMatch(String query) {
        List<String> out = new ArrayList<String>();
        Process process = null;
        try {
            process = new ProcessBuilder("fc-match", "-f", "%{file}\n", query)
                    .redirectErrorStream(true).start();
            InputStream stream = process.getInputStream();
            java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
            byte[] chunk = new byte[512];
            int n;
            long deadline = System.currentTimeMillis() + 3000;
            while ((n = stream.read(chunk)) > 0 && System.currentTimeMillis() < deadline) {
                buffer.write(chunk, 0, n);
            }
            for (String line : new String(buffer.toByteArray(), "UTF-8").split("\n")) {
                if (line.trim().endsWith(".ttc") || line.trim().endsWith(".ttf")
                        || line.trim().endsWith(".otf") || line.trim().endsWith(".otc")) {
                    out.add(line.trim());
                }
            }
        } catch (Throwable ignored) {
            // Windows/macOS 没有 fc-match：上面的固定路径已经覆盖了
        } finally {
            if (process != null) {
                process.destroy();
            }
        }
        return out;
    }
}
