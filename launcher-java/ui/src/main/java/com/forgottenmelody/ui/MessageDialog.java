/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.ui;

import javax.swing.BorderFactory;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import java.awt.BorderLayout;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Window;
import java.awt.event.KeyEvent;

/** 小尺寸提示窗：正文可滚动，避免超长服务端消息把窗口撑满屏幕。 */
public final class MessageDialog extends JDialog {

    private final JTextArea area;

    public MessageDialog(Window owner, String title, String message, boolean error) {
        super(owner, title, Dialog.ModalityType.APPLICATION_MODAL);
        JPanel root = new JPanel(new BorderLayout(0, 10));
        root.setBackground(Skin.CARD);
        root.setBorder(BorderFactory.createEmptyBorder(16, 18, 14, 18));

        JLabel head = Theme.label(title, Theme.font(Font.BOLD, 14f),
                error ? new java.awt.Color(0xB4, 0x45, 0x36) : Skin.TEXT);
        root.add(head, BorderLayout.NORTH);

        area = Skin.textArea(message == null ? "未知错误" : message, false);
        area.setRows(4);
        JScrollPane scroll = Skin.scroll(area);
        scroll.setPreferredSize(new Dimension(420, 132));
        scroll.setBorder(BorderFactory.createLineBorder(Skin.LINE));
        root.add(scroll, BorderLayout.CENTER);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        javax.swing.JButton ok = Skin.button("知道了", true);
        ok.addActionListener(e -> dispose());
        buttons.add(ok);
        root.add(buttons, BorderLayout.SOUTH);

        setContentPane(root);
        GlassDialog.wrap(this);
        getRootPane().registerKeyboardAction(e -> dispose(),
                javax.swing.KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                javax.swing.JComponent.WHEN_IN_FOCUSED_WINDOW);
        pack();
        setResizable(false);
        UiScale.fitToScreen(this, 360, 180);
    }

    /** 更新正文（后台分析完成后回填，例如本地 AI 结论）。 */
    public void setMessage(String text) {
        if (text == null) {
            return;
        }
        area.setText(text);
        area.setCaretPosition(0);
    }
}
