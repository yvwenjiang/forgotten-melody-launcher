/*
 * 忘却的旋律启动器重制版 · 本地服务认证回归测试 — Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
 * 全文见项目根目录 LICENSE。
 *
 * 「只监听 127.0.0.1」不是访问控制——同机器上任何进程都能连进来。这一组测试守的是
 * 真正的门：令牌怎么生成、怎么比较、猜错会怎样、令牌文件谁能读。
 *
 *   java -cp build/classes:build/classes-test CoreAuthTest
 */

import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.core.CoreService;
import com.forgottenmelody.core.Engine;
import com.forgottenmelody.util.Secrets;

import java.io.DataInputStream;
import java.io.File;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

public final class CoreAuthTest {

    private static int pass;
    private static int fail;

    public static void main(String[] args) throws Exception {
        System.out.println("== 本地服务认证 ==");

        tokenGeneration();
        CoreService service = startService();
        try {
            tokenFileIsPrivate(service);
            unauthenticatedIsDenied(service);
            wrongTokenIsRejected(service);
            correctTokenWorks(service);
            bruteForceDropsConnection(service);
        } finally {
            service.stop();
        }

        System.out.println("通过 " + pass + " 项，失败 " + fail + " 项");
        System.exit(fail == 0 ? 0 : 1);
    }

    // ------------------------------------------------------------ 令牌本身

    private static void tokenGeneration() {
        String a = Secrets.newToken();
        String b = Secrets.newToken();
        check(a.length() >= Secrets.MIN_TOKEN_LENGTH, "令牌长度 ≥ 43（实际 " + a.length() + "）");
        check(!a.equals(b), "两次生成的令牌不同");
        check(a.matches("[A-Za-z0-9_-]+"), "令牌是 base64url（无 +/=）");
        check(Secrets.tokenEquals(a, a), "相同令牌比较为真");
        check(!Secrets.tokenEquals(a, b), "不同令牌比较为假");
        check(!Secrets.tokenEquals(a, null), "null 比较不会抛异常");
        check(!Secrets.looksValid("short"), "过短的令牌不被接受");
        check(Secrets.looksValid(a), "正常令牌被接受");
    }

    // ------------------------------------------------------------ 服务

    private static CoreService startService() throws Exception {
        File home = Files.createTempDirectory("core-auth").toFile();
        System.setProperty("user.home", home.getAbsolutePath());
        ConfigStore config = new ConfigStore();
        config.setGameDir(new File(home, ".minecraft").getAbsolutePath());
        config.setCoreServiceEnabled(true);
        // 关键：配置里故意不写令牌，验证"默认也必须有令牌"
        config.setCoreServiceToken("");
        Engine engine = new Engine(config);
        CoreService service = CoreService.startConfigured(engine, config);
        check(service.token().length() >= 43,
                "配置没有令牌时也会生成（长度 " + service.token().length() + "）");
        return service;
    }

    private static void tokenFileIsPrivate(CoreService service) throws Exception {
        File file = service.writeEndpointFile();
        check(file.isFile(), "端点文件已写入");
        String text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        check(text.contains(service.token()), "端点文件里带着令牌（客户端要读它）");
        check(!text.contains("\"token\":\"\"") , "端点文件里的令牌不是空串");

        Path path = file.toPath();
        if (!path.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            System.out.println("  --   本机无 POSIX 权限，跳过权限检查");
            return;
        }
        Set<PosixFilePermission> perms = Files.getPosixFilePermissions(path);
        check(!perms.contains(PosixFilePermission.GROUP_READ)
                        && !perms.contains(PosixFilePermission.OTHERS_READ),
                "端点文件不对同机其他用户可读（" + perms + "）");
    }

    // ------------------------------------------------------------ 会话

    private static void unauthenticatedIsDenied(CoreService service) throws Exception {
        Socket socket = connect(service);
        try {
            readFrame(socket);   // welcome
            String response = call(socket, "launch.launch", "{}");
            check(response.contains("-32010") || response.contains("尚未认证"),
                    "未认证调用 launch.launch 被拒绝");
        } finally {
            socket.close();
        }
    }

    private static void wrongTokenIsRejected(CoreService service) throws Exception {
        Socket socket = connect(service);
        try {
            readFrame(socket);
            String response = call(socket, "core.authenticate",
                    "{\"token\":\"" + randomJunk() + "\"}");
            check(response.contains("\"authenticated\":false"), "错误令牌不通过");
            check(response.contains("remaining"), "错误令牌会告知剩余尝试次数");
        } finally {
            socket.close();
        }
    }

    private static void correctTokenWorks(CoreService service) throws Exception {
        Socket socket = connect(service);
        try {
            readFrame(socket);
            String auth = call(socket, "core.authenticate",
                    "{\"token\":\"" + service.token() + "\"}");
            check(auth.contains("\"authenticated\":true"), "正确令牌通过");
            String ping = call(socket, "core.ping", null);
            check(ping.contains("\"pong\""), "认证后可以调用其它方法");
        } finally {
            socket.close();
        }
    }

    private static void bruteForceDropsConnection(CoreService service) throws Exception {
        Socket socket = connect(service);
        try {
            readFrame(socket);
            boolean closedByServer = false;
            for (int i = 0; i < 8; i++) {
                String response;
                try {
                    response = call(socket, "core.authenticate",
                            "{\"token\":\"" + randomJunk() + "\"}");
                } catch (Exception e) {
                    closedByServer = true;
                    break;
                }
                if (response == null) {
                    closedByServer = true;
                    break;
                }
            }
            check(closedByServer, "连续猜错后连接被服务端关闭");
        } finally {
            socket.close();
        }
    }

    // ------------------------------------------------------------ 工具

    private static Socket connect(CoreService service) throws Exception {
        Socket socket = new Socket("127.0.0.1", service.port());
        socket.setSoTimeout(8000);
        return socket;
    }

    private static String randomJunk() {
        return Secrets.newToken();
    }

    private static String call(Socket socket, String method, String params) throws Exception {
        Map<String, Object> request = new LinkedHashMap<String, Object>();
        request.put("jsonrpc", "2.0");
        request.put("id", Long.valueOf(System.nanoTime() % 100000));
        request.put("method", method);
        if (params != null) {
            request.put("params", com.forgottenmelody.util.Json.parse(params));
        }
        String json = com.forgottenmelody.util.Json.stringify(request);
        byte[] data = json.getBytes(StandardCharsets.UTF_8);
        OutputStream out = socket.getOutputStream();
        out.write(new byte[]{(byte) (data.length & 0xff), (byte) ((data.length >> 8) & 0xff),
                (byte) ((data.length >> 16) & 0xff), (byte) ((data.length >> 24) & 0xff)});
        out.write(data);
        out.flush();
        return readFrame(socket);
    }

    private static String readFrame(Socket socket) throws Exception {
        DataInputStream in = new DataInputStream(socket.getInputStream());
        int b0 = in.read();
        if (b0 < 0) {
            return null;
        }
        int len = b0 | (in.read() << 8) | (in.read() << 16) | (in.read() << 24);
        if (len <= 0 || len > 64 * 1024 * 1024) {
            return null;
        }
        byte[] data = new byte[len];
        in.readFully(data);
        return new String(data, StandardCharsets.UTF_8);
    }

    private static void check(boolean ok, String message) {
        if (ok) {
            pass++;
            System.out.println("  OK   " + message);
        } else {
            fail++;
            System.out.println("  FAIL " + message);
        }
    }
}
