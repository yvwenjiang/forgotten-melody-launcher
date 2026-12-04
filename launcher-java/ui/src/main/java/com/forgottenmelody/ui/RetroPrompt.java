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
import javax.swing.JTextArea;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Window;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.Optional;

/** 2014 界面专用的深色小提示框（不引入第三方 UI 库）。 */
final class RetroPrompt extends JDialog {

    private Boolean answer;

    private RetroPrompt(Window owner, String title, String message) {
        super(owner, title, Dialog.ModalityType.APPLICATION_MODAL);
        JPanel root = new JPanel(new BorderLayout(0, 12));
        root.setBackground(new Color(0x1B, 0x1F, 0x2A));
        root.setBorder(BorderFactory.createEmptyBorder(16, 18, 14, 18));

        JLabel head = new JLabel(title);
        head.setFont(Theme.font(Font.BOLD, 16f));
        head.setForeground(new Color(0xF3, 0xF4, 0xF6));
        root.add(head, BorderLayout.NORTH);

        JTextArea body = new JTextArea(message);
        body.setEditable(false);
        body.setLineWrap(true);
        body.setWrapStyleWord(true);
        body.setOpaque(false);
        body.setFont(Theme.font(Font.PLAIN, 12f));
        body.setForeground(new Color(0xD4, 0xD8, 0xE0));
        root.add(body, BorderLayout.CENTER);

        JButton no = Skin.button("否", false);
        no.addActionListener(e -> {
            answer = Boolean.FALSE;
            dispose();
        });
        JButton yes = Skin.button("是", true);
        yes.addActionListener(e -> {
            answer = Boolean.TRUE;
            dispose();
        });
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        buttons.add(no);
        buttons.add(yes);
        root.add(buttons, BorderLayout.SOUTH);

        setContentPane(root);
        pack();
        UiScale.fitToScreen(this, 420, getHeight());
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                answer = null;
            }
        });
    }

    static Optional<Boolean> ask(Window owner, String title, String message) {
        RetroPrompt prompt = new RetroPrompt(owner, title, message);
        prompt.setVisible(true);
        return Optional.ofNullable(prompt.answer);
    }
}
