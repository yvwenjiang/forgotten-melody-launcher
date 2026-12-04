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

/** 浅色卡片风格的是/否确认框。 */
public final class ConfirmDialog extends JDialog {

    private boolean confirmed;

    private ConfirmDialog(Window owner, String title, String message, String confirmText) {
        super(owner, title, Dialog.ModalityType.APPLICATION_MODAL);
        JPanel root = new JPanel(new BorderLayout(0, 10));
        root.setBackground(Skin.CARD);
        root.setBorder(BorderFactory.createEmptyBorder(16, 18, 14, 18));

        JLabel head = Theme.label(title, Theme.font(Font.BOLD, 14f), Skin.TEXT);
        root.add(head, BorderLayout.NORTH);

        JTextArea area = Skin.textArea(message == null ? "" : message, false);
        area.setRows(3);
        JScrollPane scroll = Skin.scroll(area);
        scroll.setPreferredSize(new Dimension(400, 96));
        scroll.setBorder(BorderFactory.createLineBorder(Skin.LINE));
        root.add(scroll, BorderLayout.CENTER);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        JButton cancel = Skin.button("取消", false);
        cancel.addActionListener(e -> dispose());
        JButton ok = Skin.button(confirmText == null || confirmText.isEmpty() ? "确定" : confirmText, true);
        ok.addActionListener(e -> {
            confirmed = true;
            dispose();
        });
        buttons.add(cancel);
        buttons.add(ok);
        root.add(buttons, BorderLayout.SOUTH);

        setContentPane(root);
        getRootPane().registerKeyboardAction(e -> dispose(),
                javax.swing.KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                javax.swing.JComponent.WHEN_IN_FOCUSED_WINDOW);
        pack();
        setResizable(false);
        UiScale.fitToScreen(this, 360, 180);
    }

    public static boolean ask(Window owner, String title, String message, String confirmText) {
        ConfirmDialog dialog = new ConfirmDialog(owner, title, message, confirmText);
        dialog.setVisible(true);
        return dialog.confirmed;
    }
}
