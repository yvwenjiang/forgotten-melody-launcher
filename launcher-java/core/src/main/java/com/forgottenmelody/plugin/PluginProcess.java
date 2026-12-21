/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.plugin;

import com.forgottenmelody.core.Capabilities;
import com.forgottenmelody.core.Dispatcher;
import com.forgottenmelody.core.Engine;
import com.forgottenmelody.core.Frames;
import com.forgottenmelody.core.PluginStore;
import com.forgottenmelody.plugin.api.JavaPlugin;
import com.forgottenmelody.util.Json;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 一个 Python 插件进程或进程内 Java 插件（白皮书 5.4）。
 *
 * <p>Python 插件由宿主当子进程拉起来，双向都用 {@link Frames} 通信（stdin/stdout）：
 * <ul>
 *   <li>宿主 → 插件：{@code plugin.initialize}、{@code plugin.shutdown}、{@code event.emit}</li>
 *   <li>插件 → 宿主：任意被能力白名单允许的方法（{@code content.searchMods} 等），
 *       以及 {@code plugin.log} 日志</li>
 * </ul>
 *
 * <p>Python 进程隔离带来的是「插件崩了启动器不会跟着崩」：reader 线程读到 EOF 就把状态置为 STOPPED。
 * Java 插件则通过 {@code plugin.json} 的 {@code language=java} 在同一 JVM 中加载，
 * 与其他插件共享能力白名单、事件总线和跨界面 UI 注册。
 */
public final class PluginProcess {

    /** 插件状态。 */
    public enum State {
        /** 还没启动。 */
        IDLE,
        STARTING,
        RUNNING,
        STOPPED,
        /** 启动失败 / 崩溃。 */
        FAILED
    }

    private static final int LOG_LIMIT = 200;
    private static File sharedSdk;
    private static File sharedUiSdk;

    private static synchronized File sharedUiSdk() throws IOException {
        if (sharedUiSdk != null) return sharedUiSdk;
        java.nio.file.Path folder = java.nio.file.Files.createTempDirectory("melody-plugin-ui-sdk-");
        folder.toFile().deleteOnExit();
        java.nio.file.Path pkg = java.nio.file.Files.createDirectory(folder.resolve("melody"));
        pkg.toFile().deleteOnExit();
        for (String name : new String[]{"__init__.py", "plugin_ui.py"}) {
            try (InputStream in = PluginProcess.class.getResourceAsStream("/melody/" + name)) {
                if (in == null) throw new IOException("缺少 Python UI SDK：" + name);
                java.nio.file.Path file = pkg.resolve(name);
                file.toFile().deleteOnExit();
                java.nio.file.Files.copy(in, file);
            }
        }
        sharedUiSdk = folder.toFile();
        return sharedUiSdk;
    }

    private static synchronized File sharedSdk() throws IOException {
        if (sharedSdk != null) return sharedSdk;
        try (InputStream in = PluginProcess.class.getResourceAsStream("/melody/plugin_ipc.py")) {
            if (in == null) return null; // 兼容旧版发行包中的本地 SDK
            java.nio.file.Path folder = java.nio.file.Files.createTempDirectory("melody-python-sdk-");
            folder.toFile().deleteOnExit();
            java.nio.file.Path sdk = folder.resolve("plugin_ipc.py");
            sdk.toFile().deleteOnExit();
            java.nio.file.Files.copy(in, sdk);
            sharedSdk = folder.toFile();
            return sharedSdk;
        }
    }

    private final PluginManifest manifest;
    private final File dir;
    private final PluginStore store;
    private final Dispatcher dispatcher;
    private final PluginUiRegistry ui = new PluginUiRegistry();
    private final java.util.concurrent.ThreadPoolExecutor uiActions =
            new java.util.concurrent.ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
                    new java.util.concurrent.ArrayBlockingQueue<Runnable>(8), task -> {
                        Thread thread = new Thread(task, "plugin-ui-action");
                        thread.setDaemon(true);
                        return thread;
                    });
    private final List<String> log = java.util.Collections.synchronizedList(new ArrayList<String>());
    private final AtomicLong requestId = new AtomicLong(1);
    private final CountDownLatch initialized = new CountDownLatch(1);
    private volatile Engine engineRef;
    private volatile Process process;
    private volatile OutputStream out;
    private volatile State state = State.IDLE;
    private volatile String error = "";
    private volatile boolean stopping;
    private volatile JavaPlugin javaPlugin;
    private volatile JavaPluginContextImpl javaContext;
    private volatile URLClassLoader javaLoader;
    private volatile java.util.concurrent.ExecutorService javaEvents;
    /** 事件推送器（注册到 Engine，停止时摘掉）。 */
    private final Engine.Pusher pusher = new Engine.Pusher() {
        public void push(Dispatcher target, String frame) {
            if (target != dispatcher) {
                return;
            }
            if (manifest.javaPlugin()) {
                JavaPluginContextImpl ctx = javaContext;
                if (ctx != null) {
                    ctx.onFrame(frame);
                }
            } else {
                send(frame);
            }
        }
    };

    public PluginProcess(PluginManifest manifest, File dir) {
        this.manifest = manifest;
        this.dir = dir;
        this.store = new PluginStore(manifest.id);
        this.dispatcher = new Dispatcher(manifest.id, manifest.capabilities);
    }

    public PluginManifest manifest() {
        return manifest;
    }

    public File dir() {
        return dir;
    }

    public PluginStore store() {
        return store;
    }

    public State state() {
        return state;
    }

    public String error() {
        return error;
    }

    public boolean running() {
        return state == State.RUNNING;
    }

    public List<Map<String, Object>> uiItems(String target) {
        return running() && !stopping ? ui.list(target) : java.util.Collections.emptyList();
    }

    public boolean activateUi(String target, String id) {
        if (!running() || stopping || !ui.permitsButton(target, id)) return false;
        Map<String, Object> event = new LinkedHashMap<String, Object>();
        event.put("id", id);
        event.put("target", target);
        try {
            uiActions.execute(() -> {
                if (!running() || stopping || !ui.permitsButton(target, id)) return;
                if (manifest.javaPlugin()) {
                    JavaPluginContextImpl ctx = javaContext;
                    if (ctx != null) {
                        ctx.fireButton(target, id);
                    }
                } else {
                    send(Dispatcher.notification("plugin.ui.action", event));
                }
            });
            return true;
        } catch (java.util.concurrent.RejectedExecutionException e) {
            return false;
        }
    }

    /** 最近若干条日志（UI 展示）。 */
    public List<String> logLines() {
        synchronized (log) {
            return new ArrayList<String>(log);
        }
    }

    public void log(String line) {
        if (line == null) {
            return;
        }
        synchronized (log) {
            log.add(line);
            while (log.size() > LOG_LIMIT) {
                log.remove(0);
            }
        }
    }

    /**
     * 启动插件。
     *
     * @param python   Python 解释器路径
     * @param endpoint 核心服务端点（{@code 127.0.0.1:port}），可能为空
     */
    public void start(final Engine engine, String python, String endpoint) {
        if (state == State.RUNNING || state == State.STARTING) {
            return;
        }
        state = State.STARTING;
        error = "";
        stopping = false;
        engineRef = engine;
        if (manifest.javaPlugin()) {
            startJava(engine);
            return;
        }
        try {
            ProcessBuilder builder = new ProcessBuilder(python, manifest.entry);
            builder.directory(dir);
            Map<String, String> env = builder.environment();
            File sdk = sharedSdk();
            if (sdk != null) {
                String previous = env.get("PYTHONPATH");
                env.put("PYTHONPATH", sdk.getAbsolutePath()
                        + (previous == null || previous.isEmpty() ? "" : File.pathSeparator + previous));
                env.put("PYTHONDONTWRITEBYTECODE", "1");
            }
            if (manifest.uiSdk) {
                String previous = env.get("PYTHONPATH");
                env.put("PYTHONPATH", sharedUiSdk().getAbsolutePath()
                        + (previous == null || previous.isEmpty() ? "" : File.pathSeparator + previous));
                env.put("PYTHONDONTWRITEBYTECODE", "1");
            }
            env.put("MELODY_PLUGIN_ID", manifest.id);
            env.put("MELODY_PLUGIN_DIR", dir.getAbsolutePath());
            env.put("MELODY_DATA_DIR", store.dir().getAbsolutePath());
            env.put("MELODY_CAPABILITIES", join(manifest.capabilities));
            env.put("MELODY_ENDPOINT", endpoint == null ? "" : endpoint);
            // 核心服务现在始终要令牌；通过环境变量传而不是命令行——
            // 命令行参数在 ps/proc 里对所有本地用户可见。
            String coreToken = com.forgottenmelody.core.Bootstrap.coreToken();
            env.put("MELODY_TOKEN", coreToken == null ? "" : coreToken);
            env.put("MELODY_CORE_API", PluginManifest.CORE_API);
            env.put("PYTHONUNBUFFERED", "1");
            env.put("PYTHONIOENCODING", "utf-8");
            process = builder.start();
            InputStream stdout = new BufferedInputStream(process.getInputStream());
            InputStream stderr = new BufferedInputStream(process.getErrorStream());
            out = new BufferedOutputStream(process.getOutputStream());

            engine.registerOn(dispatcher, store);
            if (manifest.uiSdk) {
                dispatcher.register("plugin.ui.register", params -> ui.register(manifest.id, params));
                dispatcher.register("plugin.ui.unregister", params -> {
                    ui.remove(Json.str(params.get("id")));
                    return java.util.Collections.singletonMap("ok", true);
                });
            }
            engine.addListener(dispatcher);
            engine.addPusher(pusher);

            Thread reader = new Thread(new Reader(stdout, engine), "plugin-reader-" + manifest.id);
            reader.setDaemon(true);
            reader.start();
            Thread errors = new Thread(new ErrorReader(stderr), "plugin-stderr-" + manifest.id);
            errors.setDaemon(true);
            errors.start();

            sendRequest("plugin.initialize", initializeParams(endpoint));
            if (!initialized.await(30, TimeUnit.SECONDS)) {
                fail("初始化超时（30 秒）");
                return;
            }
            if (state == State.STARTING) {
                state = State.RUNNING;
            }
            log("已启动（PID " + pid() + "）");
        } catch (Exception e) {
            fail("启动失败：" + e.getMessage());
        }
    }

    /** 启动进程内 Java 插件。 */
    private void startJava(final Engine engine) {
        try {
            if (manifest.mainClass == null || manifest.mainClass.trim().isEmpty()) {
                throw new IOException("Java 插件缺少 main_class");
            }
            File base = dir.getCanonicalFile();
            File jar = new File(dir, manifest.entry).getCanonicalFile();
            if (!jar.isFile() || !jar.toPath().startsWith(base.toPath())) {
                throw new IOException("Java 插件入口 JAR 不存在或越界：" + manifest.entry);
            }
            URLClassLoader loader = new URLClassLoader(
                    new URL[]{jar.toURI().toURL()}, PluginProcess.class.getClassLoader());
            javaLoader = loader;
            Class<?> type = Class.forName(manifest.mainClass, true, loader);
            if (!JavaPlugin.class.isAssignableFrom(type)) {
                throw new IOException("main_class 未实现 JavaPlugin：" + manifest.mainClass);
            }
            Object instance = type.getDeclaredConstructor().newInstance();
            JavaPlugin plugin = (JavaPlugin) instance;

            engine.registerOn(dispatcher, store);
            engine.addListener(dispatcher);
            engine.addPusher(pusher);
            javaEvents = java.util.concurrent.Executors.newSingleThreadExecutor(task -> {
                Thread thread = new Thread(task, "plugin-java-" + manifest.id);
                thread.setDaemon(true);
                return thread;
            });
            JavaPluginContextImpl context = new JavaPluginContextImpl(
                    this, engine, dispatcher, ui, javaEvents);
            javaPlugin = plugin;
            javaContext = context;
            plugin.onLoad(context);
            if (state == State.STARTING) {
                state = State.RUNNING;
            }
            initialized.countDown();
            log("已启动（Java 进程内插件，主类 " + manifest.mainClass + "）");
        } catch (Throwable t) {
            String message = t.getMessage() == null ? t.toString() : t.getMessage();
            fail("Java 插件启动失败：" + message);
        }
    }

    private Map<String, Object> initializeParams(String endpoint) {
        Map<String, Object> params = new LinkedHashMap<String, Object>();
        params.put("pluginId", manifest.id);
        params.put("name", manifest.name);
        params.put("coreApi", PluginManifest.CORE_API);
        params.put("capabilities", new ArrayList<String>(manifest.capabilities));
        params.put("methods", Capabilities.expand(manifest.capabilities));
        params.put("dataDir", store.dir().getAbsolutePath());
        params.put("endpoint", endpoint == null ? "" : endpoint);
        params.put("uiType", manifest.uiType);
        return params;
    }

    private void fail(String message) {
        state = State.FAILED;
        error = message;
        log("错误：" + message);
        stop(1000);
    }

    /** 优雅关闭：发 shutdown，等 10 秒，再强杀。 */
    public void stop(long timeoutMs) {
        if (manifest.javaPlugin()) {
            stopJava();
            return;
        }
        stopping = true;
        uiActions.shutdownNow();
        try {
            if (process != null && process.isAlive()) {
                try {
                    sendRequestNoWait("plugin.shutdown", new LinkedHashMap<String, Object>());
                } catch (Exception ignored) {
                    // 管道已经断了
                }
                if (!process.waitFor(Math.max(200, timeoutMs), TimeUnit.MILLISECONDS)) {
                    process.destroy();
                    if (!process.waitFor(1500, TimeUnit.MILLISECONDS)) {
                        process.destroyForcibly();
                    }
                }
            }
        } catch (Exception ignored) {
            // 进程早就没了
        } finally {
            closeQuietly();
            if (state != State.FAILED) {
                state = State.STOPPED;
            }
            initialized.countDown();
            Engine engine = engineRef;
            if (engine != null) {
                engine.removePusher(pusher);
                engine.removeListener(dispatcher);
            }
            log("已停止");
        }
    }

    /** 停止进程内 Java 插件并释放类加载器。 */
    private void stopJava() {
        stopping = true;
        uiActions.shutdownNow();
        JavaPlugin plugin = javaPlugin;
        JavaPluginContextImpl context = javaContext;
        if (plugin != null) {
            try {
                plugin.onDisable();
            } catch (Throwable t) {
                log("Java 插件 onDisable 失败：" + t);
            }
        }
        if (context != null) {
            context.close();
        }
        Engine engine = engineRef;
        if (engine != null) {
            engine.removePusher(pusher);
            engine.removeListener(dispatcher);
        }
        java.util.concurrent.ExecutorService events = javaEvents;
        if (events != null) {
            events.shutdownNow();
        }
        URLClassLoader loader = javaLoader;
        if (loader != null) {
            try {
                loader.close();
            } catch (IOException ignored) {
                // 忽略
            }
        }
        javaPlugin = null;
        javaContext = null;
        javaLoader = null;
        javaEvents = null;
        process = null;
        out = null;
        ui.clear();
        if (state != State.FAILED) {
            state = State.STOPPED;
        }
        initialized.countDown();
        log("已停止");
    }

    private void closeQuietly() {
        try {
            if (out != null) {
                out.close();
            }
        } catch (Exception ignored) {
            // 忽略
        }
        out = null;
    }

    /** 子进程 PID：Java 9+ 走 {@code Process.pid()}，Java 8 反射读实现类的 pid 字段。 */
    long pid() {
        Process target = process;
        if (target == null) {
            return -1;
        }
        try {
            // Java 9+：Process.toHandle() → ProcessHandle.pid()（都是 public 接口方法）
            Class<?> handleType = Class.forName("java.lang.ProcessHandle");
            Object handle = Process.class.getMethod("toHandle").invoke(target);
            return ((Number) handleType.getMethod("pid").invoke(handle)).longValue();
        } catch (Throwable ignored) {
            // Java 8：退到字段
        }
        try {
            java.lang.reflect.Field field = target.getClass().getDeclaredField("pid");
            field.setAccessible(true);
            return ((Number) field.get(target)).longValue();
        } catch (Throwable ignored) {
            return -1;
        }
    }

    // ---------------------------------------------------------------- 收发

    private void send(String frame) {
        OutputStream stream = out;
        if (stream == null) {
            return;
        }
        try {
            Frames.write(stream, frame);
        } catch (IOException e) {
            if (!stopping) {
                fail("写入插件失败：" + e.getMessage());
            }
        }
    }

    private void sendRequestNoWait(String method, Map<String, Object> params) {
        Map<String, Object> request = new LinkedHashMap<String, Object>();
        request.put("jsonrpc", "2.0");
        request.put("id", requestId.getAndIncrement());
        request.put("method", method);
        request.put("params", params);
        send(Json.stringify(request));
    }

    private Object sendRequest(String method, Map<String, Object> params) {
        sendRequestNoWait(method, params);
        return null;
    }

    /** 插件 → 宿主：请求（有 id + method）或日志（无 id）。 */
    private String handleFromPlugin(String frame, Engine engine) {
        Map<String, Object> request;
        try {
            request = Json.obj(Json.parse(frame));
        } catch (Exception e) {
            return Dispatcher.error(null, -32700, "parse_error");
        }
        if (request == null) {
            return Dispatcher.error(null, -32700, "parse_error");
        }
        Object id = request.get("id");
        String method = Json.str(request.get("method"), "");
        if ("plugin.log".equals(method)) {
            Map<String, Object> params = Json.obj(request.get("params"));
            log(params == null ? "" : Json.str(params.get("message"), ""));
            return null;
        }
        if (id != null && method.isEmpty()) {
            // 插件对宿主请求的响应（initialize / shutdown）
            initialized.countDown();
            return null;
        }
        if (!"event.emit".equals(method)) {
            log("调用 " + method);
        }
        return dispatcher.handle(frame);
    }

    private final class Reader implements Runnable {
        private final InputStream in;
        private final Engine engine;

        Reader(InputStream in, Engine engine) {
            this.in = in;
            this.engine = engine;
        }

        public void run() {
            try {
                while (!stopping) {
                    String frame = Frames.read(in);
                    if (frame == null) {
                        break;
                    }
                    String response = handleFromPlugin(frame, engine);
                    if (response != null) {
                        send(response);
                    }
                }
            } catch (IOException ignored) {
                // 进程退出 / 管道关闭
            } finally {
                if (!stopping) {
                    state = State.FAILED;
                    error = "插件进程已退出";
                    log("进程退出（" + error + "）");
                }
                ui.clear();
                uiActions.shutdownNow();
                initialized.countDown();
            }
        }
    }

    private final class ErrorReader implements Runnable {
        private final InputStream in;

        ErrorReader(InputStream in) {
            this.in = in;
        }

        public void run() {
            try {
                byte[] buffer = new byte[4096];
                int read;
                while ((read = in.read(buffer)) > 0) {
                    String text = new String(buffer, 0, read, "UTF-8").trim();
                    if (!text.isEmpty()) {
                        for (String line : text.split("\n")) {
                            log("stderr: " + line);
                        }
                    }
                }
            } catch (IOException ignored) {
                // 进程退出
            }
        }
    }

    private static String join(java.util.Set<String> values) {
        StringBuilder sb = new StringBuilder();
        for (String value : values) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(value);
        }
        return sb.toString();
    }
}
