/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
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
