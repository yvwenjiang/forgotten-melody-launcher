/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.ui;

import com.forgottenmelody.auth.Account;
import com.forgottenmelody.auth.AccountStore;
import com.forgottenmelody.auth.AuthResult;
import com.forgottenmelody.auth.MicrosoftAuth;

import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Desktop;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Window;
import java.awt.datatransfer.StringSelection;
import java.net.URI;
import java.util.concurrent.atomic.AtomicBoolean;

/** 账户管理：微软设备码登录、离线账号、删除与切换。 */
public final class AccountsDialog extends JDialog {

    private static final String LIST_VIEW = "list";
    private static final String DEVICE_VIEW = "device";
    private static final String OFFLINE_VIEW = "offline";
    private static final String AUTHLIB_VIEW = "authlib";

    private final AccountStore store;
    private final DefaultListModel<Account> model = new DefaultListModel<Account>();
    private final JList<Account> list = new JList<Account>(model);
    private final CardLayout cards = new CardLayout();
    private final JPanel right = new JPanel(cards);
    private final JLabel hint = Theme.label(" ", 11f, Skin.MUTED);
    private final JButton msButton = Skin.button("微软登录", true);
    private final JButton offlineButton = Skin.button("离线登录", false);
    private final JButton authlibButton = Skin.button("第三方登录", false);
    private final JButton removeButton = Skin.button("删除账号", false);
    private final JButton refreshButton = Skin.button("刷新微软登录", false);

    private final JLabel codeLabel = new JLabel(" ");
    private final JLabel uriLabel = new JLabel(" ");
    private final JLabel waitLabel = Theme.label("正在向 Microsoft 申请验证码…", 11f, Skin.MUTED);
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private volatile JButton cancelLogin;

    public AccountsDialog(Window owner, AccountStore store) {
        super(owner, "账户管理", Dialog.ModalityType.APPLICATION_MODAL);
        this.store = store;

        JPanel root = new JPanel(new BorderLayout(14, 10));
        root.setBackground(Skin.CARD);
        root.setBorder(BorderFactory.createEmptyBorder(16, 18, 14, 18));

        JLabel head = Skin.strong("账户", 16f);
        root.add(head, BorderLayout.NORTH);

        Skin.styleList(list);
        list.setCellRenderer(Skin.renderer());
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        JScrollPane scroll = new JScrollPane(list);
        scroll.setBorder(BorderFactory.createLineBorder(Skin.LINE));
        scroll.setPreferredSize(new Dimension(232, 258));
        root.add(scroll, BorderLayout.WEST);

        right.setOpaque(false);
        right.add(buildListPanel(), LIST_VIEW);
        right.add(buildDevicePanel(), DEVICE_VIEW);
        right.add(buildOfflinePanel(), OFFLINE_VIEW);
        right.add(buildAuthlibPanel(), AUTHLIB_VIEW);
        root.add(right, BorderLayout.CENTER);

        JPanel bottom = new JPanel(new BorderLayout());
        bottom.setOpaque(false);
        bottom.add(hint, BorderLayout.WEST);
        JPanel closeRow = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        closeRow.setOpaque(false);
        JButton close = Skin.button("关闭", false);
        close.addActionListener(e -> {
            cancelled.set(true);
            dispose();
        });
        closeRow.add(close);
        bottom.add(closeRow, BorderLayout.EAST);
        root.add(bottom, BorderLayout.SOUTH);

        setContentPane(root);
        GlassDialog.wrap(this);
        reload();
        if (model.isEmpty()) {
            showCard(OFFLINE_VIEW);
        } else {
            showCard(LIST_VIEW);
        }
        pack();
        UiScale.fitToScreen(this, 560, 400);
        list.addListSelectionListener(e -> {
            Account a = list.getSelectedValue();
            hint.setText(a == null ? " " : a.label());
            removeButton.setEnabled(a != null);
            refreshButton.setEnabled(a != null && a.type == Account.Type.MICROSOFT
                    && a.microsoftRefreshToken != null && !a.microsoftRefreshToken.isEmpty());
        });
        msButton.addActionListener(e -> startMicrosoftLogin());
        offlineButton.addActionListener(e -> showCard(OFFLINE_VIEW));
        authlibButton.addActionListener(e -> showCard(AUTHLIB_VIEW));
        removeButton.addActionListener(e -> removeSelected());
        refreshButton.addActionListener(e -> refreshSelectedMicrosoft());
    }

    // ---------------------------------------------------------------- 列表

    private JPanel buildListPanel() {
        JPanel p = new JPanel(new GridBagLayout());
        p.setOpaque(false);
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(0, 0, 8, 0);
        c.gridx = 0;
        c.gridy = 0;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        p.add(Skin.muted("选择要使用的账号，或添加新账号。", 11.5f), c);

        removeButton.setEnabled(false);
        c.gridy = 1;
        c.fill = GridBagConstraints.NONE;
        c.anchor = GridBagConstraints.WEST;
        JPanel row1 = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        row1.setOpaque(false);
        row1.add(removeButton);
        row1.add(refreshButton);
        p.add(row1, c);

        c.gridy = 2;
        c.weighty = 1;
        c.fill = GridBagConstraints.BOTH;
        p.add(new JPanel() {{ setOpaque(false); }}, c);

        JPanel actions = new JPanel(new java.awt.GridLayout(3, 1, 0, 8));
        actions.setOpaque(false);
        actions.add(msButton);
        actions.add(offlineButton);
        actions.add(authlibButton);
        c.gridy = 3;
        c.weighty = 0;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.insets = new Insets(0, 0, 6, 0);
        p.add(actions, c);

        c.gridy = 4;
        JLabel note = Skin.muted("<html>微软密码不会保存在启动器中；OAuth 令牌仅供当前用户使用，<br>可在账号列表中刷新登录会话。</html>", 10.5f);
        p.add(note, c);
        return p;
    }

    // ---------------------------------------------------------------- 微软设备码

    private JPanel buildDevicePanel() {
        JPanel p = new JPanel(new GridBagLayout());
        p.setOpaque(false);
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.insets = new Insets(3, 0, 3, 0);

        c.gridy = 0;
        p.add(Skin.strong("使用微软账号登录", 13f), c);
        c.gridy = 1;
        p.add(Skin.muted("打开下面的地址，输入验证码并完成授权。", 11.5f), c);

        c.gridy = 2;
        c.insets = new Insets(14, 0, 2, 0);
        p.add(Skin.muted("验证码", 10.5f), c);
        c.gridy = 3;
        c.insets = new Insets(0, 0, 6, 0);
        codeLabel.setFont(Theme.font(Font.BOLD, 32f));
        codeLabel.setForeground(Theme.ACCENT_DARK);
        p.add(codeLabel, c);

        c.gridy = 4;
        uriLabel.setFont(Theme.font(Font.PLAIN, 12f));
        uriLabel.setForeground(new Color(0x2F, 0x5D, 0x9E));
        p.add(uriLabel, c);

        c.gridy = 5;
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        buttons.setOpaque(false);
        JButton copy = Skin.button("复制验证码", false);
        copy.addActionListener(e -> {
            try {
                java.awt.Toolkit.getDefaultToolkit().getSystemClipboard()
                        .setContents(new StringSelection(codeLabel.getText()), null);
                copy.setText("已复制");
            } catch (Exception ignored) {
                // 剪贴板不可用时忽略。
            }
        });
        JButton open = Skin.button("打开授权页", false);
        open.addActionListener(e -> openBrowser(uriLabel.getText()));
        buttons.add(copy);
        buttons.add(open);
        p.add(buttons, c);

        c.gridy = 6;
        c.weighty = 1;
        c.insets = new Insets(10, 0, 0, 0);
        p.add(waitLabel, c);

        c.gridy = 7;
        c.weighty = 0;
        c.fill = GridBagConstraints.NONE;
        c.anchor = GridBagConstraints.WEST;
        cancelLogin = Skin.button("取消登录", false);
        cancelLogin.addActionListener(e -> {
            cancelled.set(true);
            waitLabel.setText("已取消登录");
            showCard(LIST_VIEW);
        });
        p.add(cancelLogin, c);
        return p;
    }

    private void startMicrosoftLogin() {
        cancelled.set(false);
        codeLabel.setText("…");
        uriLabel.setText(" ");
        waitLabel.setText("正在向 Microsoft 申请验证码…");
        showCard(DEVICE_VIEW);
        msButton.setEnabled(false);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final AuthResult result = MicrosoftAuth.authenticate(
                            new MicrosoftAuth.DeviceCodeListener() {
                                @Override
                                public void onDeviceCode(String userCode, String uri, String message) {
                                    final String code = userCode;
                                    final String link = uri;
                                    SwingUtilities.invokeLater(() -> {
                                        codeLabel.setText(code);
                                        uriLabel.setText(link);
                                        waitLabel.setText(message == null || message.isEmpty()
                                                ? "等待授权完成…" : message);
                                    });
                                }
                            }, null, new MicrosoftAuth.CancelCheck() {
                                @Override
                                public boolean cancelled() {
                                    return cancelled.get();
                                }
                            });
                    Account account = Account.microsoft(result);
                    store.add(account);
                    store.select(account);
                    SwingUtilities.invokeLater(() -> {
                        reload();
                                        hint.setText("登录成功：" + account.name);
                        showCard(LIST_VIEW);
                        msButton.setEnabled(true);
                    });
                } catch (final Exception ex) {
                    SwingUtilities.invokeLater(() -> {
                        msButton.setEnabled(true);
                        if (cancelled.get()) {
                            waitLabel.setText("已取消登录");
                            showCard(LIST_VIEW);
                            return;
                        }
                        showCard(LIST_VIEW);
                        new MessageDialog(AccountsDialog.this, "登录失败", ex.getMessage(), true)
                                .setVisible(true);
                    });
                }
            }
        }, "ms-login").start();
    }

    // ---------------------------------------------------------------- 离线

    private JPanel buildOfflinePanel() {
        JPanel p = new JPanel(new GridBagLayout());
        p.setOpaque(false);
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.insets = new Insets(3, 0, 3, 0);

        c.gridy = 0;
        p.add(Skin.strong("添加离线账号", 13f), c);
        c.gridy = 1;
        p.add(Skin.muted("离线账号不联网验证，适合单机与离线游戏。", 11.5f), c);

        c.gridy = 2;
        c.insets = new Insets(16, 0, 4, 0);
        p.add(Skin.muted("玩家名", 10.5f), c);
        final JTextField name = Skin.field("");
        c.gridy = 3;
        c.insets = new Insets(0, 0, 10, 0);
        p.add(name, c);

        c.gridy = 4;
        c.fill = GridBagConstraints.NONE;
        c.anchor = GridBagConstraints.WEST;
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        row.setOpaque(false);
        JButton add = Skin.button("添加并登录", true);
        JButton back = Skin.button("返回", false);
        add.addActionListener(e -> {
            String n = name.getText().trim();
            if (n.isEmpty()) {
                new MessageDialog(this, "提示", "玩家名不能为空。", false).setVisible(true);
                return;
            }
            if (!n.matches("[A-Za-z0-9_]{1,16}")) {
                new MessageDialog(this, "提示",
                        "玩家名只能包含字母、数字和下划线，长度 1–16。", false).setVisible(true);
                return;
            }
            Account account = Account.offline(n);
            store.add(account);
            store.select(account);
            name.setText("");
            reload();
            hint.setText("已登录离线账号：" + n);
            showCard(LIST_VIEW);
        });
        back.addActionListener(e -> showCard(LIST_VIEW));
        row.add(add);
        row.add(back);
        p.add(row, c);

        c.gridy = 5;
        c.weighty = 1;
        c.fill = GridBagConstraints.BOTH;
        p.add(new JPanel() {{ setOpaque(false); }}, c);
        return p;
    }

    // ---------------------------------------------------------------- 第三方（authlib-injector）

    private JPanel buildAuthlibPanel() {
        JPanel p = new JPanel(new GridBagLayout());
        p.setOpaque(false);
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.insets = new Insets(3, 0, 3, 0);

        c.gridy = 0;
        p.add(Skin.strong("第三方 / 外置登录", 13f), c);
        c.gridy = 1;
        p.add(Skin.muted("<html>支持 LittleSkin、Blessing Skin 等<br>兼容 authlib-injector 的服务器。</html>", 11f), c);

        c.gridy = 2;
        c.insets = new Insets(14, 0, 4, 0);
        p.add(Skin.muted("服务器地址", 10.5f), c);
        final JTextField server = Skin.field("https://littleskin.cn/api/yggdrasil");
        c.gridy = 3;
        c.insets = new Insets(0, 0, 8, 0);
        p.add(server, c);

        c.gridy = 4;
        c.insets = new Insets(0, 0, 4, 0);
        p.add(Skin.muted("邮箱 / 用户名", 10.5f), c);
        final JTextField user = Skin.field("");
        c.gridy = 5;
        c.insets = new Insets(0, 0, 8, 0);
        p.add(user, c);

        c.gridy = 6;
        c.insets = new Insets(0, 0, 4, 0);
        p.add(Skin.muted("密码", 10.5f), c);
        final javax.swing.JPasswordField pass = Skin.passwordField();
        c.gridy = 7;
        c.insets = new Insets(0, 0, 10, 0);
        p.add(pass, c);

        c.gridy = 8;
        c.fill = GridBagConstraints.NONE;
        c.anchor = GridBagConstraints.WEST;
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        row.setOpaque(false);
        final JButton login = Skin.button("登录", true);
        JButton back = Skin.button("返回", false);
        final JLabel state = Skin.muted("密码只用于本次登录，不会保存。", 10.5f);
        login.addActionListener(e -> {
            final String srv = server.getText().trim();
            final String name = user.getText().trim();
            final String pwd = new String(pass.getPassword());
            if (srv.isEmpty() || name.isEmpty() || pwd.isEmpty()) {
                state.setText("请填写服务器地址、用户名和密码。");
                return;
            }
            login.setEnabled(false);
            state.setText("正在登录…");
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        final com.forgottenmelody.auth.AuthResult result =
                                com.forgottenmelody.auth.AuthlibLogin.login(srv, name, pwd);
                        final Account account = Account.authlib(result,
                                com.forgottenmelody.auth.AuthlibLogin.normalize(srv));
                        SwingUtilities.invokeLater(new Runnable() {
                            @Override
                            public void run() {
                                store.add(account);
                                store.select(account);
                                pass.setText("");
                                reload();
                                hint.setText("已登录外置账号：" + account.name);
                                showCard(LIST_VIEW);
                            }
                        });
                    } catch (final Exception ex) {
                        SwingUtilities.invokeLater(new Runnable() {
                            @Override
                            public void run() {
                                login.setEnabled(true);
                                state.setText("登录失败");
                                new MessageDialog(AccountsDialog.this, "第三方登录失败",
                                        ex.getMessage(), true).setVisible(true);
                            }
                        });
                    }
                }
            }, "authlib-login").start();
        });
        back.addActionListener(e -> showCard(LIST_VIEW));
        row.add(login);
        row.add(back);
        row.add(state);
        p.add(row, c);

        c.gridy = 9;
        c.weighty = 1;
        c.fill = GridBagConstraints.BOTH;
        p.add(new JPanel() {{ setOpaque(false); }}, c);
        return p;
    }

    // ---------------------------------------------------------------- 其它

    private void reload() {
        Account selected = store.selected();
        model.clear();
        for (Account a : store.all()) {
            model.addElement(a);
        }
        if (selected != null && model.contains(selected)) {
            list.setSelectedValue(selected, true);
        } else if (!model.isEmpty()) {
            list.setSelectedIndex(0);
        }
        removeButton.setEnabled(!model.isEmpty());
        Account current = list.getSelectedValue();
        refreshButton.setEnabled(current != null && current.type == Account.Type.MICROSOFT
                && current.microsoftRefreshToken != null && !current.microsoftRefreshToken.isEmpty());
    }

    private void refreshSelectedMicrosoft() {
        final Account selected = list.getSelectedValue();
        if (selected == null || selected.type != Account.Type.MICROSOFT) return;
        refreshButton.setEnabled(false);
        hint.setText("正在安全刷新微软会话…");
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final Account refreshed = Account.microsoft(MicrosoftAuth.refresh(
                            selected.microsoftRefreshToken, selected.clientId, null,
                            new MicrosoftAuth.RefreshTokenListener() {
                                @Override public void onRefreshToken(String rotated)
                                        throws java.io.IOException {
                                    selected.microsoftRefreshToken = rotated;
                                    store.updateOrThrow(selected); // persist before XBL/XSTS
                                }
                            }));
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override public void run() {
                            store.update(refreshed);
                            store.select(refreshed);
                            reload();
                            hint.setText("微软会话已刷新：" + refreshed.name);
                        }
                    });
                } catch (final Exception ex) {
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override public void run() {
                            refreshButton.setEnabled(true);
                            hint.setText("刷新失败：" + ex.getMessage());
                        }
                    });
                }
            }
        }, "microsoft-token-refresh").start();
    }

    private void removeSelected() {
        Account a = list.getSelectedValue();
        if (a == null) {
            return;
        }
        store.remove(a);
        reload();
        hint.setText("已删除：" + a.name);
    }

    private void showCard(String name) {
        cards.show(right, name);
    }

    private static void openBrowser(String uri) {
        if (uri == null || uri.isEmpty() || " ".equals(uri)) {
            return;
        }
        try {
            if (Desktop.isDesktopSupported()
                    && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(new URI(uri));
                return;
            }
        } catch (Exception ignored) {
            // 回退命令行。
        }
        for (String cmd : new String[]{"xdg-open", "open"}) {
            try {
                new ProcessBuilder(cmd, uri).start();
                return;
            } catch (Exception ignored) {
                // 尝试下一个。
            }
        }
    }
}
