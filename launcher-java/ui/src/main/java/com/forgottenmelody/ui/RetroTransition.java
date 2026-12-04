/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.ui;

import javax.swing.JFrame;

/**
 * 「新版 ↔ 2014」界面切换入口。
 *
 * <p>动画只发生在右下角操作区（{@link ControlTransition}），背景图完全不动；
 * 确认框在动画 100% 结束后的回调里才弹出（对应 JavaFX 的
 * {@code transition.setOnFinished(...)}）。
 */
public final class RetroTransition {

    private RetroTransition() {
    }

    /** 新版 → 2014：动画结束 → 询问是否以后都留在 2014。 */
    public static void switchToRetro(final MainFrame modern) {
        final RetroFrame target = new RetroFrame(modern);
        ControlTransition.run(modern, target, new Runnable() {
            @Override
            public void run() {
                // 只有动画结束后才会走到这里
                target.askStayInRetro();
            }
        });
    }

    /** 2014 → 新版：同样只动画右下角操作区。 */
    public static void switchToModern(final RetroFrame retro) {
        final MainFrame modern = new MainFrame();
        ControlTransition.run(retro, modern, new Runnable() {
            @Override
            public void run() {
                retro.dispose();
                retro.modernController().shutdown();
                retro.modernController().dispose();
            }
        });
    }

    /** 供测试：当前可见的顶层窗口数量。 */
    static int visibleFrames() {
        int count = 0;
        for (java.awt.Window window : java.awt.Window.getWindows()) {
            if (window instanceof JFrame && window.isVisible()) {
                count++;
            }
        }
        return count;
    }
}
