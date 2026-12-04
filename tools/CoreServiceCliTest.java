/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * {@code --core-service <host:port>} 的回归测试。
 *
 * <p>这条测试是为了锁住两个真实 bug：
 *
 * <ol>
 *   <li><b>Boot 把地址参数丢了</b>：{@code Boot.main} 反射调用
 *       {@code CoreService.main} 时传的是 {@code new String[0]}，命令行给的
 *       {@code 127.0.0.1:25580} 被静默丢弃，实际监听的是配置里的端口。文档写着
 *       能指定地址，实际不生效——这种「文档对、代码不对」的问题不跑真实进程发现不了。</li>
 *   <li><b>CoreService 完全不看参数</b>：即使参数传到了，它也只读配置。</li>
 * </ol>
 *
 * <p>测试方式：真的开一个子进程 {@code java -cp <classes> Boot --core-service 127.0.0.1:<随机端口>}，
 * 然后连上去发 {@code core.ping}，断言「连的是我指定的端口」且响应里的版本号正确。
 * 另外顺带验证 {@code :port} 和纯端口两种写法。
 *
 * <p>用法：{@code java CoreServiceCliTest <classes 目录>}，默认 {@code build/classes}。
 */
public final class CoreServiceCliTest {

    private static int pass;
    private static int fail;

    public static void main(String[] args) throws Exception {
        String classes = args.length > 0 ? args[0] : "build/classes";
        if (!new File(classes, "com/forgottenmelody/Boot.class").isFile()) {
            System.out.println("  SKIP 缺少编译产物：" + classes);
            System.exit(0);
        }
        File home = new File(System.getProperty("java.io.tmpdir"),
                "core-cli-" + System.nanoTime());
        home.mkdirs();
        try {
            check("127.0.0.1:PORT", "127.0.0.1:%d", classes, home, true);
            check(":PORT", ":%d", classes, home, true);
            check("PORT", "%d", classes, home, false);
        } finally {
            deleteTree(home);
        }
        System.out.println("\n通过 " + pass + " 项，失败 " + fail + " 项");
        System.exit(fail == 0 ? 0 : 1);
    }

    private static void check(String label, String format, String classes, File home,
                              boolean expectHost) throws Exception {
        int port = 24000 + (int) (System.nanoTime() % 3000);
        String address = String.format(Locale.ROOT, format, port);
        List<String> command = new ArrayList<String>();
        command.add(javaBinary());
        command.add("-Duser.home=" + home.getAbsolutePath());
        command.add("-cp");
        command.add(classes);
        command.add("com.forgottenmelody.Boot");
        command.add("--core-service");
        command.add(address);

        ProcessBuilder builder = new ProcessBuilder(command);
        builder.redirectErrorStream(true);
        builder.redirectOutput(new File(home, "svc-" + port + ".log"));
        Process process = builder.start();
        String reply = "";
        try {
            for (int i = 0; i < 60 && reply.isEmpty(); i++) {
                Thread.sleep(500);
                reply = ping(port);
            }
            ok(!reply.isEmpty(), label + "：能在命令行指定的端口上连上");
            if (!reply.isEmpty()) {
                ok(reply.contains("\"version\""), label + "：core.ping 返回 version 字段");
                ok(reply.contains("forgotten-melody-core"), label + "：service 名正确");
                ok(!reply.contains("accessToken"), label + "：响应里不含访问令牌");
            }
        } finally {
            process.destroy();
            if (!process.waitFor(10, java.util.concurrent.TimeUnit.SECONDS)) {
                process.destroyForcibly();
            }
        }
    }

    /** 发一帧 core.ping（4 字节小端长度 + UTF-8 JSON），返回响应文本。 */
    private static String ping(int port) {
        Socket socket = null;
        try {
            socket = new Socket();
            socket.connect(new InetSocketAddress("127.0.0.1", port), 1500);
            socket.setSoTimeout(4000);
            byte[] body = ("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"core.ping\",\"params\":{}}")
                    .getBytes(StandardCharsets.UTF_8);
            DataOutputStream out = new DataOutputStream(socket.getOutputStream());
            out.writeInt(Integer.reverseBytes(body.length));
            out.write(body);
            out.flush();
            DataInputStream in = new DataInputStream(socket.getInputStream());
            int length = Integer.reverseBytes(in.readInt());
            if (length <= 0 || length > 1 << 20) {
                return "";
            }
            byte[] buffer = new byte[length];
            in.readFully(buffer);
            return new String(buffer, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        } finally {
            if (socket != null) {
                try {
                    socket.close();
                } catch (Exception ignored) {
                    // 忽略
                }
            }
        }
    }

    private static String javaBinary() {
        String home = System.getProperty("java.home");
        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        File exe = new File(home, "bin/java" + (windows ? ".exe" : ""));
        return exe.isFile() ? exe.getAbsolutePath() : "java";
    }

    private static void deleteTree(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteTree(child);
            }
        }
        file.delete();
    }

    private static void ok(boolean condition, String what) {
        if (condition) {
            pass++;
            System.out.println("  OK   " + what);
        } else {
            fail++;
            System.out.println("  FAIL " + what);
        }
    }
}
