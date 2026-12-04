/*
 * 未尽之弦 · 内嵌网页的中文字体 — Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
 * 全文见项目根目录 LICENSE。
 *
 * 这里只测「找字体、生成 CSS」这段纯逻辑。真正证明方框被修好的是
 * scripts/web-font-probe.sh（要 JavaFX，跑得慢，单独一条线）。
 */
package com.forgottenmelody.ui.voxel;

import java.io.File;

public final class WebFontTest {

    private static int failed = 0;

    private static void check(boolean ok, String label, String detail) {
        System.out.println((ok ? "  \u2713 " : "  \u2717 ") + label + (ok ? "" : "  ← " + detail));
        if (!ok) {
            failed++;
        }
    }

    public static void main(String[] args) {
        File font = WebFonts.cjk();
        if (font == null) {
            // 极简系统（没装任何中文字体）走这里：不该崩，也不该假装有字体
            System.out.println("  - 本机没有中文字体文件，跳过字体相关断言（这是允许的情形）");
            check(WebFonts.css().contains("没找到中文字体"),
                    "没字体时 CSS 里写明原因（而不是注入一个假的 @font-face）",
                    WebFonts.css());
        } else {
            check(font.isFile() && font.canRead(), "找到可读的中文字体文件", font.getPath());
            check(font.length() > 100 * 1024, "字体文件像回事（>100 KB）",
                    (font.length() / 1024) + " KB");
            String css = WebFonts.css();
            check(css.contains("@font-face"), "CSS 里有 @font-face", css);
            check(css.contains("/font/cjk"), "CSS 指向 /font/cjk（由本地服务发文件）", css);
            check(css.contains("\"" + WebFonts.FAMILY + "\""), "字体族名与页面里的一致", css);
            check(!css.contains("format("), "不写 format()（.ttc 会被拒）", css);
        }

        // Content-Type：发成 text/plain 会让 WebKit 拒收
        check("font/collection".equals(WebFonts.contentType(new File("a.ttc"))), ".ttc → font/collection", "");
        check("font/collection".equals(WebFonts.contentType(new File("a.otc"))), ".otc → font/collection", "");
        check("font/otf".equals(WebFonts.contentType(new File("a.otf"))), ".otf → font/otf", "");
        check("font/ttf".equals(WebFonts.contentType(new File("a.ttf"))), ".ttf → font/ttf", "");

        // 缓存：连问两次必须是同一个文件（不然每刷新一次都可能换字体）
        File again = WebFonts.cjk();
        check(font == null ? again == null : font.equals(again), "重复调用返回同一份结果", "");

        System.out.println(failed == 0 ? "\n结果：全部通过 ✓" : "\n结果：失败 " + failed + " 项");
        System.exit(failed == 0 ? 0 : 1);
    }
}
