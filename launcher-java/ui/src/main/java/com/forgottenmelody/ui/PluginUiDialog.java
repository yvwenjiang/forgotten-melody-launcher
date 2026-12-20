/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 */
package com.forgottenmelody.ui;

import com.forgottenmelody.api.FacadePlugins;
import javax.swing.*;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.Window;
import java.util.Map;

/** Shared Swing renderer, with separate targets for modern and 2014. */
final class PluginUiDialog {
    private PluginUiDialog() {}

    static void open(Window owner, String target) {
        JDialog dialog = new JDialog(owner, "插件界面", java.awt.Dialog.ModalityType.APPLICATION_MODAL);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        JPanel rows = new JPanel();
        rows.setLayout(new BoxLayout(rows, BoxLayout.Y_AXIS));
        JScrollPane scroll = new JScrollPane(rows);
        scroll.setPreferredSize(new Dimension(480, 320));
        JLabel status = new JLabel(" ");
        JButton refresh = new JButton("刷新");
        Runnable load = () -> {
            rows.removeAll();
            for (Map<String, Object> item : FacadePlugins.uiItems(target)) {
                String plugin = (String) item.get("plugin");
                String id = (String) item.get("id");
                String title = (String) item.get("title");
                JButton entry = new JButton(plugin + " · " + title);
                entry.addActionListener(e -> {
                    if ("page".equals(item.get("type"))) {
                        JTextArea body = new JTextArea((String) item.get("text"), 12, 45);
                        body.setEditable(false);
                        body.setLineWrap(true);
                        body.setWrapStyleWord(true);
                        body.setCaretPosition(0);
                        JOptionPane.showMessageDialog(dialog, new JScrollPane(body), title,
                                JOptionPane.PLAIN_MESSAGE);
                    } else {
                        status.setText(FacadePlugins.activateUi(target, plugin, id)
                                ? "已发送给插件" : "插件已停用或正在忙，请刷新后重试");
                    }
                });
                rows.add(entry);
            }
            if (rows.getComponentCount() == 0) rows.add(new JLabel("没有已注册的插件界面"));
            rows.revalidate();
            rows.repaint();
            status.setText(" ");
        };
        refresh.addActionListener(e -> load.run());
        dialog.add(refresh, BorderLayout.NORTH);
        dialog.add(scroll, BorderLayout.CENTER);
        dialog.add(status, BorderLayout.SOUTH);
        load.run();
        dialog.pack();
        UiScale.fitToScreen(dialog, 520, 420);
        dialog.setLocationRelativeTo(owner);
        dialog.setVisible(true);
    }
}
