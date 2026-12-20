/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody;

import java.io.File;
import java.io.InputStream;
import java.net.URL;
import java.security.CodeSource;
import java.security.ProtectionDomain;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.InflaterInputStream;

/**
 * 启动引导：从 {@code classes.bin} 中解出全部类，再用自定义类加载器运行 {@link Main}。
 *
 * <p>为什么需要它：单个 jar 里把 200 多个 class 分别 deflate 时，每个 class 的常量池
 * 都要各自压缩一遍（{@code java/lang/}、{@code com/forgottenmelody/} 之类字符串重复
 * 数百次）。把全部 class 拼成一条流再压缩，可以把启动器 JAR 从约 330 KB 压到约 190 KB，
 * 这对「总大小 1 MB 以内」的硬性目标很关键。
 *
 * <p>{@code classes.bin} 格式：重复的 {@code [u2 名称长度][名称 UTF-8][u4 数据长度][字节码]}。
 * Boot 本身、以及需要以子进程方式运行的 {@code mc.OptiFineHeadless} 仍以普通 class
 * 形式留在 jar 里。
 *
 * <h2>两个 JAR 的分工</h2>
 *
 * <ul>
 *   <li><b>launcher-core.jar</b>：业务（{@code auth/config/core/download/mc/plugin/util}）。
 *       带 {@code classes.bin}，可单独运行无界面模式（{@code --core-service}）。</li>
 *   <li><b>launcher-ui.jar</b>：界面（{@code ui}）。带 {@code ui-classes.bin}，
 *       清单里 {@code Class-Path: launcher-core.jar}。</li>
 *   <li><b>单文件 EXE</b>：两个 blob 打进同一个 jar，行为与拆分前一模一样。</li>
 *   <li><b>附加界面模块</b>：普通 JAR，由 {@code --ui-module} 挂到主类加载器之下，
 *       只含界面代码，业务仍由 core 的 {@code classes.bin} 提供。</li>
 * </ul>
 *
 * 因此 {@link #BLOBS} 是可选的：谁的 jar 里有就加载谁。core 单独跑时只解 core；
 * UI 场景两个都解；这也是为什么 UI 不在 core 里出现任何符号引用。
 */
public final class Boot {

    private Boot() {
    }

    public static void main(String[] args) throws Exception {
        ProtectionDomain domain = domain();
        PackedClassLoader loader = new PackedClassLoader(Boot.class.getClassLoader(), domain);
        // 没有 classes.bin（例如 Maven/femtojar 打包）时退回普通类加载。
        ClassLoader effective = loader.packedCount() > 0 ? loader : Boot.class.getClassLoader();
        Thread.currentThread().setContextClassLoader(effective);
        // 多进程下载的子进程入口：Boot --batch-worker <manifest.json>
        // （BatchWorker 在 classes.bin 里，必须用打包加载器加载才能看到 NativeCore）
        if (args.length >= 2 && "--batch-worker".equals(args[0])) {
            Class<?> worker = Class.forName("com.forgottenmelody.download.BatchWorker", true, effective);
            worker.getMethod("main", String[].class)
                    .invoke(null, (Object) new String[]{args[1]});
            return;
        }
        if (args.length >= 1 && "--install-plugin".equals(args[0])) {
            Class<?> installer = Class.forName("com.forgottenmelody.api.FacadePlugins", true, effective);
            installer.getMethod("main", String[].class).invoke(null,
                    (Object) java.util.Arrays.copyOfRange(args, 1, args.length));
            return;
        }
        // 无头模式：boot --core-service，只开本地 JSON-RPC 服务，不建窗口
        if (args.length >= 1 && "--core-service".equals(args[0])) {
            // 只按名字找 CoreService（proguard.pro 有 keep）；它自己 new ConfigStore
            Class<?> headless = Class.forName("com.forgottenmelody.core.CoreService", true, effective);
            // 把 --core-service 之后的参数原样传下去（host:port / :port / 纯端口），
            // 早先这里传的是空数组，命令行给的地址被静默丢弃，只能回落到配置里的端口。
            String[] rest = new String[args.length - 1];
            System.arraycopy(args, 1, rest, 0, rest.length);
            headless.getMethod("main", String[].class).invoke(null, (Object) rest);
            return;
        }
        // 内置网页界面：boot --web [--port N] [--no-open]
        // 直接在这里派发，而不是让它走「内置界面入口」——网页界面的启动路径越短越好。
        for (String arg : args) {
            if ("--web".equals(arg)) {
                String[] rest = new String[args.length - 1];
                int n = 0;
                for (String a2 : args) {
                    if (!"--web".equals(a2)) {
                        rest[n++] = a2;
                    }
                }
                Class<?> web = Class.forName("com.forgottenmelody.ui.voxel.VoxelMain", true, effective);
                web.getMethod("main", String[].class).invoke(null, (Object) rest);
                return;
            }
        }
        // 独立界面模块（ui-modules/ 下的额外 UI）：
        //   java -jar launcher-core.jar --ui-module rtml-tui.jar [模块参数...]
        // 模块 JAR 以普通 class 形式发布，由本方法用 URLClassLoader 挂到打包类加载器
        // 之下（父加载器负责 classes.bin 里的业务类），因此模块能直接 import core，
        // 又不需要把自己塞进 core / ui 的 blob。
        if (args.length >= 1 && "--ui-module".equals(args[0])) {
            if (args.length < 2) {
                System.err.println("用法：java -jar launcher-core.jar --ui-module <模块.jar> [参数...]");
                System.exit(2);
            }
            System.exit(runUiModule(new File(args[1]), effective,
                    java.util.Arrays.copyOfRange(args, 2, args.length)));
            return;
        }
        // 界面入口在 launcher-ui.jar 里。core 单独跑时这里找不到，
        // 必须给出「怎么用」而不是一句 ClassNotFoundException。
        Class<?> main;
        try {
            main = Class.forName(UI_MAIN, true, effective);
        } catch (ClassNotFoundException missing) {
            System.err.println("这是无界面（core）发行版，没有内置界面。");
            System.err.println("  · 只想用命令行本地服务：java -jar launcher-core.jar --core-service");
            System.err.println("  · 需要图形界面：把 launcher-ui.jar 与 launcher-core.jar 放在同一目录，");
            System.err.println("    然后运行 java -jar launcher-ui.jar，或直接用单文件 EXE。");
            System.err.println("  · 独立界面模块：java -jar launcher-core.jar --ui-module <模块.jar>");
            System.exit(2);
            return;
        }
        main.getMethod("main", String[].class).invoke(null, (Object) args);
    }

    /**
     * 运行一个独立界面模块。
     *
     * <p>模块 JAR 的清单里写标准 {@code Main-Class}；加载器以 {@code parent}（打包类加载器）
     * 为父，所以模块里的类能看到 {@code classes.bin} 里的业务类，反之业务类看不到模块
     * （方向与「core 不认识任何具体界面」的约定一致）。
     *
     * @return 进程退出码：0 正常；2 参数/文件错误；1 模块异常
     */
    private static int runUiModule(File jar, ClassLoader parent, String[] args) {
        if (jar == null || !jar.isFile()) {
            System.err.println("找不到界面模块：" + (jar == null ? "(null)" : jar.getPath()));
            System.err.println("用法：java -jar launcher-core.jar --ui-module <模块.jar> [参数...]");
            return 2;
        }
        String mainClass = mainClassOf(jar);
        if (mainClass.isEmpty()) {
            System.err.println("模块 JAR 缺少 Main-Class：" + jar.getName());
            return 2;
        }
        java.net.URLClassLoader moduleLoader;
        try {
            moduleLoader = new java.net.URLClassLoader(
                    new java.net.URL[]{jar.toURI().toURL()}, parent);
        } catch (Exception e) {
            System.err.println("无法加载界面模块 " + jar.getName() + "：" + e.getMessage());
            return 2;
        }
        Thread.currentThread().setContextClassLoader(moduleLoader);
        try {
            Class<?> main = Class.forName(mainClass, true, moduleLoader);
            main.getMethod("main", String[].class).invoke(null, (Object) args);
            return 0;
        } catch (java.lang.reflect.InvocationTargetException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            System.err.println("界面模块 " + jar.getName() + " 异常退出：" + cause);
            cause.printStackTrace(System.err);
            return 1;
        } catch (Throwable t) {
            System.err.println("无法启动界面模块 " + jar.getName() + "：" + t);
            return 1;
        } finally {
            Thread.currentThread().setContextClassLoader(parent);
            try {
                moduleLoader.close();
            } catch (Exception ignored) {
                // 关闭失败不影响进程退出。
            }
        }
    }

    /** 读模块 JAR 清单里的 Main-Class（读不到返回空串）。 */
    private static String mainClassOf(File jar) {
        java.util.jar.JarFile file = null;
        try {
            file = new java.util.jar.JarFile(jar);
            java.util.jar.Manifest manifest = file.getManifest();
            if (manifest == null) {
                return "";
            }
            String value = manifest.getMainAttributes().getValue("Main-Class");
            return value == null ? "" : value.trim();
        } catch (Exception e) {
            return "";
        } finally {
            if (file != null) {
                try {
                    file.close();
                } catch (Exception ignored) {
                    // 忽略。
                }
            }
        }
    }

    private static ProtectionDomain domain() {
        try {
            CodeSource source = Boot.class.getProtectionDomain().getCodeSource();
            if (source != null) {
                return new ProtectionDomain(source, null, Boot.class.getClassLoader(), null);
            }
        } catch (Throwable ignored) {
            // 回退到无 CodeSource 的域。
        }
        return Boot.class.getProtectionDomain();
    }

    /** 界面入口（在 launcher-ui.jar 里）。 */
    private static final String UI_MAIN = "com.forgottenmelody.ui.UiMain";

    /** 业务类数据条目（launcher-core.jar）。 */
    public static final String BLOB = "classes.bin";
    /** 界面类数据条目（launcher-ui.jar）。缺失表示这是无界面发行版。 */
    public static final String BLOB_UI = "ui-classes.bin";

    /**
     * 一次性把全部类读进内存（约 1 MB）再定义。
     *
     * <p>启动器是桌面程序，类加载一次即可，用内存换体积是合适的。
     */
    static final class PackedClassLoader extends ClassLoader {

        private final Map<String, byte[]> classes = new HashMap<String, byte[]>();
        private final ProtectionDomain domain;

        PackedClassLoader(ClassLoader parent, ProtectionDomain domain) {
            super(parent);
            this.domain = domain;
            load();
        }

        private void load() {
            loadBlob(BLOB);
            loadBlob(BLOB_UI);
        }

        /** 读一个 blob；不存在就跳过（无界面发行版没有 ui-classes.bin）。 */
        private void loadBlob(String blob) {
            InputStream raw = getParent().getResourceAsStream(blob);
            if (raw == null) {
                raw = Boot.class.getResourceAsStream("/" + blob);
            }
            if (raw == null) {
                return;
            }
            try {
                InflaterInputStream in = new InflaterInputStream(raw);
                java.io.DataInputStream data = new java.io.DataInputStream(in);
                while (true) {
                    int nameLen;
                    try {
                        nameLen = data.readUnsignedShort();
                    } catch (java.io.EOFException eof) {
                        break;
                    }
                    byte[] nameBytes = new byte[nameLen];
                    data.readFully(nameBytes);
                    String name = new String(nameBytes, "UTF-8");
                    int len = data.readInt();
                    byte[] bytes = new byte[len];
                    data.readFully(bytes);
                    classes.put(name, bytes);
                }
                data.close();
            } catch (Exception ignored) {
                // 读取失败时退回普通类加载（例如打包脚本未运行）。
            } finally {
                try {
                    raw.close();
                } catch (Exception ignored) {
                    // 忽略。
                }
            }
        }

        @Override
        protected Class<?> findClass(String name) throws ClassNotFoundException {
            byte[] bytes = classes.get(name);
            if (bytes == null) {
                throw new ClassNotFoundException(name);
            }
            return defineClass(name, bytes, 0, bytes.length, domain);
        }

        @Override
        protected URL findResource(String name) {
            return null;
        }

        /** 供诊断：已打包的类数量。 */
        int packedCount() {
            return classes.size();
        }

        /** 供诊断：已打包的类名列表。 */
        java.util.List<String> names() {
            return new java.util.ArrayList<String>(classes.keySet());
        }
    }

    /**
     * 诊断：把 classes.bin 里的每个类都定义一遍（不初始化），
     * 用于发布前确认打包没有漏类。返回成功定义的类数量。
     */
    public static int verifyAll() throws ClassNotFoundException {
        PackedClassLoader loader = new PackedClassLoader(Boot.class.getClassLoader(), domain());
        int ok = 0;
        for (String name : loader.names()) {
            Class<?> type = Class.forName(name, false, loader);
            if (type != null) {
                ok++;
            }
        }
        return ok;
    }

    /** 供诊断/工具使用：创建一个能加载打包类的类加载器。 */
    public static ClassLoader loader() {
        return new PackedClassLoader(Boot.class.getClassLoader(), domain());
    }

    /** 供诊断：打包脚本写入的类数量。 */
    public static int packedClasses() {
        PackedClassLoader loader = new PackedClassLoader(Boot.class.getClassLoader(), domain());
        return loader.packedCount();
    }

    /** 供诊断：jar 所在目录。 */
    public static File jarDirectory() {
        try {
            File code = new File(Boot.class.getProtectionDomain().getCodeSource()
                    .getLocation().toURI());
            return code.isDirectory() ? code : code.getParentFile();
        } catch (Throwable e) {
            return new File(".");
        }
    }
}
