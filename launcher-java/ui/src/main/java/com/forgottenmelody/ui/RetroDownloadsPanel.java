/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.ui;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;

/** 2014 界面里的「更新及下载」卡片：版本管理 / 模组与整合包 / 下载工具 / 运行日志。 */
final class RetroDownloadsPanel extends JPanel {

    private static final Color CARD_BG = new Color(0xF7, 0xF5, 0xF0);
    private static final Color TEXT = new Color(0x33, 0x30, 0x2C);
    private static final Color MUTED = new Color(0x74, 0x6E, 0x66);

    RetroDownloadsPanel(MainFrame modern, RetroFrame frame) {
        super(new BorderLayout(0, 12));
        setOpaque(true);
        setBackground(CARD_BG);
        setBorder(BorderFactory.createEmptyBorder(16, 20, 14, 20));
        setPreferredSize(new Dimension(700, 470));

        JLabel title = Theme.label("更新及下载", Theme.font(Font.BOLD, 18f), TEXT);
        JLabel subtitle = Theme.label("版本、加载器、整合包与工具都在这里", Theme.font(Font.PLAIN, 11f), MUTED);
        JPanel head = new JPanel(new BorderLayout(0, 2));
        head.setOpaque(false);
        head.add(title, BorderLayout.NORTH);
        head.add(subtitle, BorderLayout.CENTER);
        add(head, BorderLayout.NORTH);

        JPanel grid = new JPanel(new GridLayout(3, 2, 12, 12));
        grid.setOpaque(false);
        grid.add(action("版本管理与下载", "原版 / Fabric / Quilt / Forge / NeoForge",
                () -> {
                    frame.hideOverlay();
                    modern.openVersionsFromRetro();
                    frame.refreshVersions();
                }));
        grid.add(action("模组和整合包", "模组管理、Modrinth / CurseForge、.mrpack",
                () -> {
                    frame.hideOverlay();
                    modern.openModsFromRetro();
                }));
        grid.add(action("下载工具", "独立的分段下载测试与诊断",
                () -> {
                    frame.hideOverlay();
                    modern.openDownloadToolsFromRetro();
                }));
        grid.add(action("打开游戏目录", "查看 versions / mods / saves",
                () -> {
                    frame.hideOverlay();
                    modern.openGameDirFromRetro();
                }));
        grid.add(action("Java 运行时", "多版本 Java 下载 / 切换 / 删除",
                () -> {
                    frame.hideOverlay();
                    modern.openJavaManager();
                }));
        grid.add(action("生成启动脚本", "导出 .bat / .sh，双击直接进游戏",
                () -> {
                    frame.hideOverlay();
                    modern.openLaunchScriptFromRetro();
                }));
        add(grid, BorderLayout.CENTER);

        JButton close = Skin.button("返回", true);
        close.addActionListener(e -> frame.hideOverlay());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        buttons.add(close);
        add(buttons, BorderLayout.SOUTH);
    }

    private JPanel action(String title, String hint, Runnable action) {
        JPanel card = new JPanel(new BorderLayout(0, 2));
        card.setBackground(new Color(0xFF, 0xFF, 0xFF));
        card.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(new Color(0xD6, 0xD0, 0xC6)),
                BorderFactory.createEmptyBorder(10, 12, 8, 12)));
        card.add(Theme.label(title, Theme.font(Font.BOLD, 13f), TEXT), BorderLayout.NORTH);
        card.add(Theme.label("<html><body style='width:190px'>" + hint + "</body></html>",
                Theme.font(Font.PLAIN, 10.5f), MUTED), BorderLayout.CENTER);
        JButton go = Skin.button("打开", false);
        go.addActionListener(e -> action.run());
        JPanel bottom = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        bottom.setOpaque(false);
        bottom.add(go);
        card.add(bottom, BorderLayout.SOUTH);
        return card;
    }
}
