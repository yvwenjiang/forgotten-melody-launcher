/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import com.forgottenmelody.auth.AuthResult;
import com.forgottenmelody.auth.MicrosoftAuth;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Desktop;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.URI;
import java.nio.charset.StandardCharsets;

/**
 * 微软账号登录测试窗口（开发/诊断工具，不随启动器分发）。
 *
 * <p>点「开始微软登录」后会：
 * <ol>
 *   <li>向 login.live.com 申请设备码，把验证码和网址显示在窗口里；</li>
 *   <li>自动打开浏览器（打开失败可手动复制网址）；</li>
 *   <li>逐步输出 Xbox Live / XSTS / Minecraft / 档案 的结果，失败时停在出错的那一步；</li>
 *   <li>成功后把会话写入 {@code ~/.forgotten-melody/login-test.json}（权限 600），
 *       方便后续用真实账号验证启动流程。</li>
 * </ol>
 *
 * <p>编译运行：
 * <pre>
 * javac --release 8 -encoding UTF-8 -cp launcher.jar -d tools/out tools/LoginTestWindow.java
 * java -cp launcher.jar:tools/out LoginTestWindow
 * </pre>
 */
public final class LoginTestWindow extends JFrame {

    private final JLabel codeLabel = new JLabel("—");
    private final JTextField uriField = new JTextField(34);
    private final JButton startButton = new JButton("开始微软登录");
    private final JButton copyButton = new JButton("复制验证码");
    private final JButton openButton = new JButton("打开授权网页");
    private final JTextArea logArea = new JTextArea(14, 62);
    private final JLabel statusLabel = new JLabel("就绪");

    /** 启动时是否自动开始登录（--auto），便于无窗口交互时直接拿到验证码。 */
    private boolean autoStartField;

    public LoginTestWindow() {
        super("忘却的旋律启动器 · 微软账号登录测试");
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);

        JPanel root = new JPanel(new BorderLayout(8, 8));
        root.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        setContentPane(root);

        JPanel info = new JPanel(new GridBagLayout());
        info.setBorder(BorderFactory.createTitledBorder("登录信息"));
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(5, 6, 5, 6);
        c.fill = GridBagConstraints.HORIZONTAL;
        c.anchor = GridBagConstraints.WEST;

        c.gridx = 0;
        c.gridy = 0;
        c.weightx = 0;
        info.add(new JLabel("验证码:"), c);
        c.gridx = 1;
        c.weightx = 1;
        codeLabel.setFont(codeLabel.getFont().deriveFont(Font.BOLD, 26f));
        codeLabel.setForeground(new Color(0x0B5FA5));
        info.add(codeLabel, c);

        c.gridx = 0;
        c.gridy = 1;
        c.weightx = 0;
        info.add(new JLabel("授权网址:"), c);
        c.gridx = 1;
        c.weightx = 1;
        uriField.setEditable(false);
        info.add(uriField, c);

        c.gridx = 0;
        c.gridy = 2;
        c.gridwidth = 2;
        c.weightx = 1;
        c.anchor = GridBagConstraints.WEST;
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        buttons.add(startButton);
        buttons.add(copyButton);
        buttons.add(openButton);
        info.add(buttons, c);

        c.gridx = 0;
        c.gridy = 3;
        c.gridwidth = 2;
        statusLabel.setForeground(new Color(0x005500));
        info.add(statusLabel, c);
        root.add(info, BorderLayout.NORTH);

        logArea.setEditable(false);
        logArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        root.add(new JScrollPane(logArea), BorderLayout.CENTER);

        copyButton.setEnabled(false);
        openButton.setEnabled(false);
        startButton.addActionListener(e -> startLogin());
        copyButton.addActionListener(e -> copyCode());
        openButton.addActionListener(e -> openUri());

        setSize(new Dimension(760, 520));
        setLocationRelativeTo(null);
    }

    private void startLogin() {
        startButton.setEnabled(false);
        copyButton.setEnabled(false);
        openButton.setEnabled(false);
        codeLabel.setText("…");
        statusLabel.setForeground(new Color(0x0B5FA5));
        logArea.setText("");
        statusLabel.setText("正在申请验证码...");
        log("客户端 ID = " + MicrosoftAuth.CLIENT_ID
                + "（" + (MicrosoftAuth.usesAzureEndpoint() ? "Azure AD" : "Microsoft 账号") + " 端点）");

        Thread worker = new Thread(() -> {
            try {
                AuthResult result = MicrosoftAuth.authenticate(
                        (userCode, verificationUri, message) -> SwingUtilities.invokeLater(() -> {
                            codeLabel.setText(userCode);
                            uriField.setText(verificationUri);
                            copyButton.setEnabled(true);
                            openButton.setEnabled(true);
                            statusLabel.setText("请在浏览器中打开授权网址并输入验证码（15 分钟内有效）");
                            log("验证码: " + userCode);
                            log("授权网址: " + verificationUri);
                            if (message != null && !message.isEmpty()) {
                                log("服务端提示: " + oneLine(message));
                            }
                            openUri();
                        }),
                        (step, detail) -> SwingUtilities.invokeLater(() -> log("· " + step + "：" + detail)));

                final String token = result.accessToken;
                final String uuid = result.uuid;
                final String name = result.playerName;
                final File out = writeSession(result);
                SwingUtilities.invokeLater(() -> {
                    statusLabel.setForeground(new Color(0x005500));
                    statusLabel.setText("登录成功：" + name);
                    log("");
                    log("=== 登录成功 ===");
                    log("玩家名 : " + name);
                    log("UUID   : " + uuid);
                    log("令牌   : " + mask(token) + "（长度 " + token.length() + "）");
                    log("已写入 : " + out.getAbsolutePath() + "（权限 600，仅本机可读）");
                    log("");
                    log("可直接用该令牌启动 Minecraft（userType=msa）。");
                    startButton.setEnabled(true);
                });
            } catch (MicrosoftAuth.AuthException ex) {
                final String msg = ex.getMessage();
                SwingUtilities.invokeLater(() -> {
                    statusLabel.setForeground(new Color(0xB00020));
                    statusLabel.setText("登录失败：" + msg);
                    log("");
                    log("=== 登录失败 ===");
                    log(msg == null ? "(无消息)" : msg);
                    startButton.setEnabled(true);
                    codeLabel.setText("—");
                });
            }
        }, "ms-login-test");
        worker.setDaemon(true);
        worker.start();
    }

    private void copyCode() {
        String code = codeLabel.getText();
        if (code == null || code.isEmpty() || "—".equals(code)) {
            return;
        }
        Toolkit.getDefaultToolkit().getSystemClipboard()
                .setContents(new StringSelection(code), null);
        statusLabel.setText("验证码已复制，请粘贴到浏览器页面");
    }

    private void openUri() {
        String uri = uriField.getText();
        if (uri == null || uri.isEmpty()) {
            return;
        }
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(new URI(uri));
                log("已尝试在默认浏览器打开授权页面");
                return;
            }
        } catch (Exception ignored) {
            // 继续使用命令行方式。
        }
        for (String cmd : new String[]{"xdg-open", "open"}) {
            try {
                new ProcessBuilder(cmd, uri).start();
                log("已通过 " + cmd + " 打开授权页面");
                return;
            } catch (Exception ignored) {
                // 尝试下一个。
            }
        }
        log("无法自动打开浏览器，请手动复制上面的网址");
    }

    private void log(final String line) {
        // 同时输出到控制台，便于在无图形环境下排查。
        System.out.println("[login-test] " + line);
        logArea.append(line + "\n");
        logArea.setCaretPosition(logArea.getDocument().getLength());
    }

    /** 把会话写入 ~/.forgotten-melody/login-test.json，并尽量收紧文件权限。 */
    private static File writeSession(AuthResult r) {
        File dir = new File(System.getProperty("user.home"), ".forgotten-melody");
        if (!dir.isDirectory()) {
            dir.mkdirs();
        }
        File out = new File(dir, "login-test.json");
        Writer w = null;
        try {
            w = new OutputStreamWriter(new FileOutputStream(out), StandardCharsets.UTF_8);
            w.write("{\n");
            w.write("  \"playerName\": \"" + esc(r.playerName) + "\",\n");
            w.write("  \"uuid\": \"" + esc(r.uuid) + "\",\n");
            w.write("  \"userType\": \"" + esc(r.userType) + "\",\n");
            w.write("  \"accessToken\": \"" + esc(r.accessToken) + "\"\n");
            w.write("}\n");
            w.flush();
        } catch (Exception ignored) {
            // 写文件失败不影响窗口展示。
        } finally {
            if (w != null) {
                try {
                    w.close();
                } catch (Exception ignored) {
                    // 忽略。
                }
            }
        }
        try {
            // POSIX: 仅属主可读写。
            java.nio.file.Files.setPosixFilePermissions(out.toPath(),
                    java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
        } catch (Exception | LinkageError ignored) {
            // 非 POSIX 平台（Windows）忽略。
        }
        return out;
    }

    private static String mask(String token) {
        if (token == null || token.length() < 12) {
            return "****";
        }
        return token.substring(0, 6) + "…" + token.substring(token.length() - 4);
    }

    private static String esc(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String oneLine(String s) {
        String r = s.replace('\n', ' ').replace('\r', ' ').trim();
        return r.length() > 120 ? r.substring(0, 120) + "..." : r;
    }

    public static void main(String[] args) {
        final boolean auto = args.length > 0
                && ("--auto".equals(args[0]) || "-auto".equals(args[0]));
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception ignored) {
            // 使用默认外观。
        }
        SwingUtilities.invokeLater(() -> {
            LoginTestWindow w = new LoginTestWindow();
            w.setVisible(true);
            if (auto) {
                // 等窗口真正显示后再自动开始，确保验证码能立刻出现在界面上。
                w.autoStartField = true;
                javax.swing.Timer timer = new javax.swing.Timer(800, e -> {
                    if (w.autoStartField) {
                        w.autoStartField = false;
                        w.startLogin();
                    }
                });
                timer.setRepeats(false);
                timer.start();
            }
        });
    }
}
