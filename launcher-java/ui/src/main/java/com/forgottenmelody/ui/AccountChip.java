/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.ui;

import com.forgottenmelody.auth.Account;

import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;

/** 左下角账号卡片：头像 + 账号类型 + 玩家名 + 「管理」。 */
public final class AccountChip extends JPanel {

    private final JPanel head = new JPanel() {
        private BufferedImage image;

        @Override
        protected void paintComponent(Graphics g) {
            if (image == null) {
                image = Theme.avatar(AccountChip.this.name, 36);
            }
            Graphics2D g2 = Theme.create(g);
            g2.drawImage(image, 0, 0, getWidth(), getHeight(), null);
            g2.dispose();
        }

        {
            setPreferredSize(new Dimension(36, 36));
            setMinimumSize(new Dimension(36, 36));
        }
    };
    private final javax.swing.JLabel kind = Theme.label("游戏账户", 10f,
            new Color(0xD6, 0xCF, 0xC7));
    private final javax.swing.JLabel who = Theme.label("未添加账户", Theme.font(Font.BOLD, 15f), Color.WHITE);
    private final FlatButton manage = new FlatButton("管理", null, false);

    private Runnable action;
    private String name = "";

    public AccountChip() {
        super(new GridBagLayout());
        setOpaque(false);
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        setPreferredSize(new Dimension(272, 66));

        manage.setForeground(Theme.ACCENT);

        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(0, 0, 0, 0);
        c.gridx = 0;
        c.gridy = 0;
        c.gridheight = 2;
        c.insets = new Insets(0, 0, 0, 12);
        add(head, c);

        c.gridheight = 1;
        c.gridx = 1;
        c.gridy = 0;
        c.weightx = 0;
        c.anchor = GridBagConstraints.WEST;
        add(kind, c);

        c.gridx = 2;
        c.gridy = 0;
        c.gridheight = 2;
        c.weightx = 1;
        c.anchor = GridBagConstraints.EAST;
        c.insets = new Insets(0, 12, 0, 0);
        add(manage, c);

        c.gridx = 1;
        c.gridy = 1;
        c.gridheight = 1;
        c.weightx = 2;
        c.anchor = GridBagConstraints.WEST;
        c.insets = new Insets(2, 0, 0, 0);
        add(who, c);

        MouseAdapter open = new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (action != null) {
                    action.run();
                }
            }

            @Override
            public void mouseEntered(MouseEvent e) {
                setHover(true);
            }

            @Override
            public void mouseExited(MouseEvent e) {
                setHover(false);
            }
        };
        addMouseListener(open);
        head.addMouseListener(open);
        kind.addMouseListener(open);
        who.addMouseListener(open);
        manage.addActionListener(e -> {
            if (action != null) {
                action.run();
            }
        });
    }

    private boolean hover;

    private void setHover(boolean value) {
        hover = value;
        repaint();
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = Theme.create(g);
        int w = getWidth();
        int h = getHeight();
        g2.setColor(hover ? new Color(24, 19, 21, 195) : Theme.GLASS);
        g2.fillRoundRect(0, 0, w, h, 12, 12);
        g2.setColor(Theme.GLASS_BORDER);
        g2.drawRoundRect(0, 0, w - 1, h - 1, 12, 12);
        g2.dispose();
        super.paintComponent(g);
    }

    public void setOnManage(Runnable action) {
        this.action = action;
    }

    public void setAccount(Account account) {
        if (account == null) {
            name = "";
            kind.setText("游戏账户");
            who.setText("未添加账户");
            return;
        }
        name = account.name;
        if (account.type == Account.Type.MICROSOFT) {
            kind.setText("微软账户");
        } else if (account.type == Account.Type.AUTHLIB) {
            kind.setText("外置登录");
        } else {
            kind.setText("离线账户");
        }
        who.setText(account.name);
        head.repaint();
    }
}
