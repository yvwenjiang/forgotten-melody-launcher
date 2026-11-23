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
        // 无头模式：boot --core-service，只开本地 JSON-RPC 服务，不建窗口
        if (args.length >= 1 && "--core-service".equals(args[0])) {
            Class<?> headless = Class.forName("com.forgottenmelody.core.CoreService", true, effective);
            Class<?> storeClass = Class.forName("com.forgottenmelody.config.ConfigStore", true, effective);
            Object store = storeClass.getConstructor().newInstance();
            headless.getMethod("headless", storeClass).invoke(null, store);
            return;
        }
        Class<?> main = Class.forName("com.forgottenmelody.Main", true, effective);
        main.getMethod("main", String[].class).invoke(null, (Object) args);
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

    /** 由打包脚本写入的类数据条目。 */
    static final String BLOB = "/classes.bin";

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
            InputStream raw = getParent().getResourceAsStream(BLOB.substring(1));
            if (raw == null) {
                raw = Boot.class.getResourceAsStream(BLOB);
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
