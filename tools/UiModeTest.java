/*
 * 未尽之弦 · --ui retro|modern 参数解析 — Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
 * 全文见项目根目录 LICENSE。
 *
 * 2014 界面靠这一行参数进得去，所以单独盯一下：
 * 不认识的取值要忽略（不能把玩家卡在半开的窗口上），缺参数不能崩。
 */
package com.forgottenmelody.ui;

public final class UiModeTest {

    private static int failed = 0;

    private static void check(boolean ok, String label) {
        System.out.println((ok ? "  \u2713 " : "  \u2717 ") + label);
        if (!ok) {
            failed++;
        }
    }

    private static String parse(String... args) {
        UiMain.uiModeOverride = null;
        UiMain.readUiMode(args);
        return UiMain.uiModeOverride;
    }

    public static void main(String[] args) {
        check("retro".equals(parse("--ui", "retro")), "--ui retro → 2014 界面");
        check("modern".equals(parse("--ui", "modern")), "--ui modern → 现代界面");
        check("retro".equals(parse("--ui", "RETRO")), "大小写不敏感");
        check(parse("--ui", "1999") == null, "不认识的取值被忽略");
        check(parse("--ui") == null, "--ui 后面没参数不崩");
        check(parse() == null, "没有 --ui 时不覆盖配置");
        check("retro".equals(parse("--port", "8736", "--ui", "retro", "--no-open")),
                "夹杂其它参数也能找到");
        check(parse("--uix", "retro") == null, "不误认 --uix");
        System.out.println(failed == 0 ? "\n结果：全部通过 ✓" : "\n结果：失败 " + failed + " 项");
        System.exit(failed == 0 ? 0 : 1);
    }
}
