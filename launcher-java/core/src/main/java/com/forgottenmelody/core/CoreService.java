/*
 * 忘却的旋律启动器重制版 — Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
 * 全文见项目根目录 LICENSE；第三方组件与原版素材的版权说明见 NOTICE。
 *
 * 本程序不含任何担保，甚至不含适销性或特定用途适用性的默示担保。
 */

package com.forgottenmelody.core;

import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.util.Json;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 本地无头服务（白皮书第 4 章）。
 *
 * <p>在 {@code 127.0.0.1} 上开一个 Socket，用「4 字节小端长度 + UTF-8 JSON-RPC 2.0」收发，
 * Python / Node / Rust / C# 想调用启动器核心时不必碰 JVM，直接连过来就行。
 *
 * <p>安全边界：
 * <ul>
 *   <li>只绑回环地址，外部机器连不上；</li>
 *   <li>可选令牌（设置里可生成）：第一次请求必须 {@code core.authenticate} 才会放行其它方法；</li>
 *   <li>每个连接一个 {@link Dispatcher}，事件只推给订阅过的连接。</li>
 * </ul>
 */
public final class CoreService {

    /** 每帧最大字节数（与 {@link Frames#MAX_FRAME} 一致）。 */
    private final Engine engine;
    private final ServerSocket server;
    private final int port;
    private final String token;
    private final List<Session> sessions = new CopyOnWriteArrayList<Session>();
    private final Set<Dispatcher> subscribed = ConcurrentHashMap.<Dispatcher>newKeySet();
    private volatile boolean running = true;
    private Thread acceptThread;

    private CoreService(Engine engine, ServerSocket server, String token) {
        this.engine = engine;
        this.server = server;
        this.port = server.getLocalPort();
        this.token = token == null ? "" : token.trim();
    }

    /**
     * 启动服务。
     *
     * @param port 0 = 自动分配端口
     * @param token 空串 = 不需要令牌（只允许本机连接）
     */
    public static CoreService start(Engine engine, String bind, int port, String token)
            throws IOException {
        InetAddress address = InetAddress.getByName(
                bind == null || bind.isEmpty() ? "127.0.0.1" : bind);
        if (!address.isLoopbackAddress()) {
            // 白皮书要求：不对外暴露。非回环地址直接拒绝。
            throw new IOException("核心服务只允许监听回环地址（127.0.0.1），已拒绝：" + bind);
        }
        ServerSocket server = new ServerSocket(port, 32, address);
        CoreService service = new CoreService(engine, server, token);
        service.bindPusher();
        service.acceptThread = new Thread(service.new AcceptLoop(), "core-service-accept");
        service.acceptThread.setDaemon(true);
        service.acceptThread.start();
        return service;
    }

    /** 从配置启动（设置里勾了「启用本地服务」才调用）。 */
    public static CoreService startConfigured(Engine engine, ConfigStore config) throws IOException {
        int port = config.getCoreServicePort();
        return start(engine, config.getCoreServiceBind(), port, config.getCoreServiceToken());
    }

    /** 绑定事件推送：把事件帧写回订阅者的连接。 */
    private void bindPusher() {
        engine.addPusher(new Engine.Pusher() {
            public void push(Dispatcher dispatcher, String frame) {
                for (Session session : sessions) {
                    if (session.dispatcher == dispatcher) {
                        session.send(frame);
                        return;
                    }
                }
            }
        });
    }

    public int port() {
        return port;
    }

    /** {@code 127.0.0.1:port}，写给插件/第三方客户端用。 */
    public String endpoint() {
        return "127.0.0.1:" + port;
    }

    /** 若配置了令牌，这里返回它（写入 token 文件，方便客户端读取）。 */
    public String token() {
        return token;
    }

    public boolean isRunning() {
        return running && !server.isClosed();
    }

    /** 当前连接数（UI 显示用）。 */
    public int connections() {
        return sessions.size();
    }

    public void stop() {
        running = false;
        for (Session session : new ArrayList<Session>(sessions)) {
            session.close();
        }
        try {
            server.close();
        } catch (IOException ignored) {
            // 关闭失败无所谓
        }
    }

    /** 把端点与令牌写到 {@code ~/.forgotten-melody/core-service.json}，供外部客户端发现。 */
    public File writeEndpointFile() {
        File file = new File(com.forgottenmelody.mc.Paths.root(), "core-service.json");
        try {
            Map<String, Object> info = new LinkedHashMap<String, Object>();
            info.put("endpoint", endpoint());
            info.put("port", port);
            info.put("token", token);
            info.put("pid", ProcessHandleCompat.pid());
            info.put("started", System.currentTimeMillis());
            com.forgottenmelody.util.Text.write(file, Json.stringify(info));
        } catch (Exception ignored) {
            // 写不了就只靠内存里的端点
        }
        return file;
    }

    // ---------------------------------------------------------------- 连接

    private final class AcceptLoop implements Runnable {
        public void run() {
            while (running) {
                try {
                    Socket socket = server.accept();
                    socket.setTcpNoDelay(true);
                    Session session = new Session(socket);
                    sessions.add(session);
                    Thread thread = new Thread(session, "core-service-client");
                    thread.setDaemon(true);
                    thread.start();
                } catch (IOException e) {
                    if (running) {
                        running = false;
                    }
                    return;
                }
            }
        }
    }

    /** 一个客户端连接。 */
    private final class Session implements Runnable {
        private final Socket socket;
        private final Dispatcher dispatcher;
        private OutputStream out;
        private volatile boolean closed;

        Session(Socket socket) {
            this.socket = socket;
            this.dispatcher = new Dispatcher("socket:" + socket.getPort(), null);
            engine.registerOn(dispatcher);
            engine.addListener(dispatcher);
            dispatcher.register("core.authenticate", new Dispatcher.Method() {
                public Object call(Map<String, Object> params) {
                    String provided = Json.str(params.get("token"), "");
                    dispatcher.setAuthenticated(token.isEmpty() || token.equals(provided));
                    Map<String, Object> result = new LinkedHashMap<String, Object>();
                    result.put("authenticated", dispatcher.authenticated());
                    return result;
                }
            });
        }

        void send(String frame) {
            try {
                OutputStream stream = out;
                if (stream != null && !closed) {
                    Frames.write(stream, frame);
                }
            } catch (IOException e) {
                close();
            }
        }

        void close() {
            closed = true;
            engine.removeListener(dispatcher);
            try {
                socket.close();
            } catch (IOException ignored) {
                // 忽略
            }
        }

        public void run() {
            try {
                InputStream in = new BufferedInputStream(socket.getInputStream());
                out = new BufferedOutputStream(socket.getOutputStream());
                Frames.write(out, Dispatcher.success(null, welcome()));
                while (!closed) {
                    String request = Frames.read(in);
                    if (request == null) {
                        break;
                    }
                    String response = dispatch(request);
                    if (response != null) {
                        Frames.write(out, response);
                    }
                }
            } catch (IOException ignored) {
                // 客户端断开
            } finally {
                close();
                sessions.remove(this);
            }
        }

        private Map<String, Object> welcome() {
            Map<String, Object> out = new LinkedHashMap<String, Object>();
            out.put("service", "forgotten-melody-core");
            out.put("protocol", 1);
            out.put("version", com.forgottenmelody.mc.MinecraftLauncher.LAUNCHER_VERSION);
            out.put("needsToken", !token.isEmpty());
            out.put("methods", methodNames());
            return out;
        }

        /**
         * 当前会话能调用的方法名。
         *
         * <p>必须<b>从 dispatcher 动态取</b>，不能写死：写死的列表在新增方法后会漏项，
         * 第三方插件看到的是过期清单，会以为功能不存在（diagnose.* 就是这样漏掉的）。
         */
        private List<String> methodNames() {
            List<String> names = new ArrayList<String>();
            for (String name : dispatcher.registered()) {
                if (dispatcher.allows(name)) {
                    names.add(name);
                }
            }
            return names;
        }

        private String dispatch(String request) {
            if (token.isEmpty() || dispatcher.authenticated()) {
                return dispatcher.handle(request);
            }
            // 需要令牌但还没认证：只放行 core.authenticate / core.ping
            Object id = null;
            String method = "";
            try {
                Map<String, Object> parsed = Json.obj(Json.parse(request));
                if (parsed != null) {
                    id = parsed.get("id");
                    method = Json.str(parsed.get("method"), "");
                }
            } catch (Exception ignored) {
                // 交给下面的错误
            }
            if ("core.authenticate".equals(method) || "core.ping".equals(method)) {
                return dispatcher.handle(request);
            }
            return Dispatcher.error(id, Dispatcher.CAPABILITY_DENIED,
                    "尚未认证：请先调用 core.authenticate（令牌见 core-service.json）");
        }
    }

    /**
     * 无头模式入口：{@code 忘却的旋律.exe --core-service}。
     *
     * <p>注意这里必须自己 new {@link ConfigStore}，不能让 Boot 用
     * {@code Class.forName("...ConfigStore")} 反射拿——混淆后类名会变。
     * Boot 只按名字找得到本类（proguard.pro 里有 keep）。
     */
    /**
     * 无头服务入口。{@code args[0]} 可给监听地址：
     * {@code 127.0.0.1:25580}、{@code :25580} 或纯端口 {@code 25580}；
     * 不给则用配置里的（默认只绑回环，端口 0 表示让系统分配）。
     */
    public static void main(String[] args) throws Exception {
        ConfigStore config = new ConfigStore();
        if (args != null && args.length > 0 && args[0] != null && !args[0].trim().isEmpty()) {
            String raw = args[0].trim();
            String host = raw;
            String portText = "";
            int colon = raw.lastIndexOf(':');
            if (colon >= 0) {
                host = raw.substring(0, colon);
                portText = raw.substring(colon + 1);
            } else if (raw.matches("\\d+")) {
                host = "";
                portText = raw;
            }
            if (host.isEmpty()) {
                host = config.getCoreServiceBind();
            }
            int port;
            try {
                port = Integer.parseInt(portText);
            } catch (NumberFormatException ignored) {
                port = config.getCoreServicePort();
            }
            if (port < 0 || port > 65535) {
                throw new IllegalArgumentException("端口超出范围：" + portText);
            }
            config.setCoreServiceBind(host);
            config.setCoreServicePort(port);
        }
        headless(config);
    }

    /** 无头模式最小入口：{@code boot --core-service} 用。 */
    public static void headless(ConfigStore config) throws Exception {
        Engine engine = new Engine(config);
        CoreService service = startConfigured(engine, config);
        File file = service.writeEndpointFile();
        System.out.println("忘却的旋律核心服务已启动：" + service.endpoint());
        System.out.println("端点信息：" + file.getAbsolutePath());
        if (!service.token().isEmpty()) {
            System.out.println("访问令牌：" + service.token());
        }
        System.out.println("按 Ctrl+C 结束。");
        Runtime.getRuntime().addShutdownHook(new Thread(new Runnable() {
            public void run() {
                service.stop();
            }
        }));
        while (service.isRunning()) {
            Thread.sleep(500);
        }
    }

    /** Java 8 没有 ProcessHandle：尽力而为地拿 pid。 */
    static final class ProcessHandleCompat {
        static long pid() {
            try {
                java.lang.reflect.Method method = Class.forName("java.lang.ProcessHandle")
                        .getMethod("current");
                Object handle = method.invoke(null);
                return (Long) handle.getClass().getMethod("pid").invoke(handle);
            } catch (Throwable e) {
                return -1;
            }
        }
    }

    /** 供测试：把字符串当 UTF-8 处理（避免平台默认编码差异）。 */
    static String utf8(byte[] data) {
        return new String(data, StandardCharsets.UTF_8);
    }
}
