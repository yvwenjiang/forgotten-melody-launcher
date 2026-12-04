/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.core.*;

import java.io.*;
import java.net.Socket;
import java.util.*;

/**
 * 核心服务端到端测试：真实 Socket 客户端 → JSON-RPC 2.0 → {@code mc/} 真实业务方法。
 *
 * <p>全部离线：只用到实例扫描、版本列表、插件数据目录与事件推送。
 */
public class CoreServiceTest {
    static int pass, fail;
    public static void main(String[] a) throws Exception {
        System.setProperty("user.home", "/tmp/core-e2e");
        new File("/tmp/core-e2e/.minecraft/versions/1.20.1-forge-47.4.10").mkdirs();
        new File("/tmp/core-e2e/.minecraft/versions/1.20.1-forge-47.4.10/mods").mkdirs();
        ConfigStore config = new ConfigStore();
        config.setGameDir("/tmp/core-e2e/.minecraft");
        config.setVersion("1.20.1-forge-47.4.10");
        config.setCoreServiceEnabled(true);
        Engine engine = new Engine(config);
        CoreService service = CoreService.startConfigured(engine, config);
        System.out.println("端点 " + service.endpoint() + " 端点文件 " + service.writeEndpointFile().getName());

        Socket socket = new Socket("127.0.0.1", service.port());
        DataInput raw = new DataInputStream(socket.getInputStream());
        OutputStream out = socket.getOutputStream();
        String welcome = readFrame(socket);
        check(welcome != null && welcome.contains("forgotten-melody-core"), "连接后收到欢迎报文");
        check(welcome != null && welcome.contains("\"needsToken\":true"),
                "欢迎报文声明必须认证");
        check(service.token().length() >= 43, "服务始终生成令牌（长度 " + service.token().length() + "）");

        // 没有令牌时应被拒绝（这是"只绑 127.0.0.1"之外的第二道门）
        String denied = call(socket, "instance.scan", "{}");
        check(denied.contains("-32010") || denied.contains("尚未认证"),
                "未认证调用被拒绝");

        String auth = call(socket, "core.authenticate",
                "{\"token\":\"" + service.token() + "\"}");
        check(auth.contains("\"authenticated\":true"), "凭令牌认证成功");

        check(call(socket, "core.ping", null).contains("\"pong\""), "core.ping 正常");
        String info = call(socket, "core.info", null);
        check(info.contains("gameDir") && info.contains("cacheDir"), "core.info 返回关键字段");
        String scan = call(socket, "instance.scan", "{\"budgetMs\":3000}");
        check(scan.contains("\"count\""), "instance.scan 有结果");
        String list = call(socket, "version.list", null);
        check(list.contains("1.20.1-forge-47.4.10"), "version.list 能看到已装版本");
        String layout = call(socket, "instance.layout", null);
        check(layout.contains("activeDir"), "instance.layout 返回实例目录");
        String got = call(socket, "instance.get", null);
        check(got.contains("instanceDir"), "instance.get 正常");
        String accounts = call(socket, "auth.listAccounts", null);
        check(accounts.contains("\"count\""), "auth.listAccounts 正常");

        // 插件数据
        call(socket, "plugin.data.write", "{\"key\":\"hello\",\"value\":{\"n\":42}}");
        String read = call(socket, "plugin.data.read", "{\"key\":\"hello\"}");
        check(read.contains("42"), "plugin.data 写入后能读回");

        // 未订阅时不会有事件；订阅后 emit 能收到推送
        call(socket, "event.subscribe", "{\"type\":\"install.progress\"}");
        engine.emit("install.progress", Collections.singletonMap("done", 5));
        String pushed = readFrame(socket);
        check(pushed != null && pushed.contains("event.emit") && pushed.contains("install.progress"),
                "订阅后收到事件推送");

        // 方法不存在 / 能力拒绝
        check(call(socket, "no.such.method", null).contains("-32601"), "未知方法回 -32601");
        service.stop();
        socket.close();
        System.out.println("\n通过 " + pass + " 项，失败 " + fail + " 项");
        System.exit(fail == 0 ? 0 : 1);
    }

    static String call(Socket socket, String method, String params) throws Exception {
        Map<String, Object> request = new LinkedHashMap<String, Object>();
        request.put("jsonrpc", "2.0");
        request.put("id", 7);
        request.put("method", method);
        if (params != null) request.put("params", com.forgottenmelody.util.Json.parse(params));
        writeFrame(socket, com.forgottenmelody.util.Json.stringify(request));
        return readFrame(socket);
    }

    static void writeFrame(Socket socket, String json) throws Exception {
        byte[] data = json.getBytes("UTF-8");
        DataOutputStream out = new DataOutputStream(socket.getOutputStream());
        out.writeInt(Integer.reverseBytes(data.length));
        out.write(data);
        out.flush();
    }

    static String readFrame(Socket socket) throws Exception {
        DataInputStream in = new DataInputStream(socket.getInputStream());
        int len = Integer.reverseBytes(in.readInt());
        byte[] data = new byte[len];
        in.readFully(data);
        return new String(data, "UTF-8");
    }

    static void check(boolean ok, String what) {
        if (ok) { pass++; System.out.println("  OK   " + what); }
        else { fail++; System.out.println("  FAIL " + what); }
    }
}
