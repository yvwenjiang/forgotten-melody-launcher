/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.InflaterInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 验证「UI 与业务分成两个 JAR」这条架构约束。
 *
 * <p>它检查的是<b>真正要发出去的那个文件</b>，不是源码：把两个 JAR 的
 * {@code classes.bin} / {@code ui-classes.bin} 解出来，逐类核对：
 *
 * <ol>
 *   <li>core 里没有任何 {@code com.forgottenmelody.ui} 类；</li>
 *   <li>core 里没有任何类引用 {@code javax/swing} 或 {@code java/awt}
 *       （否则它就不是真正的无界面模块）；</li>
 *   <li>ui 里没有任何非 ui 类（业务必须全在 core）；</li>
 *   <li>core + ui 的类集合 = 合并包里的类集合（没有漏打、没有重复）；</li>
 *   <li>ui jar 的清单里有 {@code Class-Path: launcher-core.jar}；</li>
 *   <li>Linux 的 JAR 里不含 Windows DLL（避免白背 186 KB）。</li>
 * </ol>
 *
 * <p>用法：{@code java SplitTest <linux-dist-dir>}，默认 {@code dist/linux}。
 */
public final class SplitTest {

    private static int pass;
    private static int fail;

    /** 业务包里不该出现的 java.desktop 类型前缀。 */
    private static final String[] DESKTOP_PREFIXES = {
            "javax/swing/", "java/awt/", "sun/awt/", "com/sun/java/swing/"
    };

    public static void main(String[] args) throws Exception {
        File dir = new File(args.length > 0 ? args[0] : "dist/linux");
        File core = new File(dir, "launcher-core.jar");
        File ui = new File(dir, "launcher-ui.jar");
        File merged = new File(dir, "launcher.jar");
        if (!core.isFile() || !ui.isFile()) {
            System.out.println("  SKIP 找不到 " + core + " / " + ui + "（先跑 scripts/build.sh）");
            System.exit(0);
        }

        Map<String, byte[]> coreBlob = readBlob(core, "classes.bin");
        Map<String, byte[]> uiBlob = readBlob(ui, "ui-classes.bin");
        check(!coreBlob.isEmpty(), "core jar 有 classes.bin（" + coreBlob.size() + " 个类）");
        check(!uiBlob.isEmpty(), "ui jar 有 ui-classes.bin（" + uiBlob.size() + " 个类）");

        // ---- 1) core 不含界面类 ----
        List<String> leaked = new ArrayList<String>();
        for (String name : coreBlob.keySet()) {
            if (name.startsWith("com.forgottenmelody.ui.")) {
                leaked.add(name);
            }
        }
        check(leaked.isEmpty(), "core 不含界面类" + (leaked.isEmpty() ? "" : "：" + leaked));

        // ---- 2) core 不引用 Swing / AWT ----
        List<String> desktop = new ArrayList<String>();
        for (Map.Entry<String, byte[]> entry : coreBlob.entrySet()) {
            String ref = firstDesktopRef(entry.getValue());
            if (ref != null) {
                desktop.add(entry.getKey() + " -> " + ref);
            }
        }
        check(desktop.isEmpty(), "core 不引用 Swing/AWT" + (desktop.isEmpty() ? "" : "：" + desktop));

        // ---- 3) ui 只含界面类 ----
        List<String> wrong = new ArrayList<String>();
        for (String name : uiBlob.keySet()) {
            if (!name.startsWith("com.forgottenmelody.ui.")) {
                wrong.add(name);
            }
        }
        check(wrong.isEmpty(), "ui 只含界面类" + (wrong.isEmpty() ? "" : "：" + wrong));

        // ---- 4) 界面确实依赖业务（否则拆了个寂寞） ----
        boolean dependsOnCore = false;
        for (byte[] bytes : uiBlob.values()) {
            if (containsAscii(bytes, "com/forgottenmelody/config/")
                    || containsAscii(bytes, "com/forgottenmelody/mc/")) {
                dependsOnCore = true;
                break;
            }
        }
        check(dependsOnCore, "ui 确实调用业务（说明分层是真的）");

        // ---- 5) 两份 blob 合起来 = 合并包 ----
        if (merged.isFile()) {
            Map<String, byte[]> all = readBlob(merged, "classes.bin");
            Map<String, byte[]> allUi = readBlob(merged, "ui-classes.bin");
            Set<String> union = new LinkedHashSet<String>(coreBlob.keySet());
            union.addAll(uiBlob.keySet());
            Set<String> mergedSet = new LinkedHashSet<String>(all.keySet());
            mergedSet.addAll(allUi.keySet());
            check(union.equals(mergedSet),
                    "core + ui 的类集合等于合并包（" + union.size() + " vs " + mergedSet.size() + "）");
        }

        // ---- 6) ui 清单带 Class-Path ----
        String manifest = readEntry(ui, "META-INF/MANIFEST.MF");
        check(manifest.contains("Class-Path: launcher-core.jar"),
                "ui jar 清单带 Class-Path: launcher-core.jar");
        check(manifest.contains("Main-Class: com.forgottenmelody.Boot"),
                "ui jar 入口是 Boot（由它在启动时装界面）");

        // ---- 7) 平台原生库不乱塞 ----
        check(!hasEntry(core, "native/mc_download.dll.deflate"),
                "Linux core jar 不含 Windows DLL");
        check(!hasEntry(ui, "native/"), "ui jar 不含原生库");

        // ---- 8) 附加界面模块（dist/modules/*.jar） ----
        checkModules(dir.getParentFile());

        System.out.println("\n通过 " + pass + " 项，失败 " + fail + " 项");
        System.exit(fail == 0 ? 0 : 1);
    }

    /**
     * 附加界面模块：必须是普通 class，不能夹带业务类或 Swing/AWT，
     * 清单里必须有 Main-Class。没有构建模块时跳过（不影响主 JAR 测试）。
     */
    private static void checkModules(File distDir) throws Exception {
        File modules = new File(distDir == null ? new File("dist") : distDir, "modules");
        File[] jars = modules.listFiles(new java.io.FileFilter() {
            @Override
            public boolean accept(File file) {
                return file.isFile() && file.getName().endsWith(".jar");
            }
        });
        if (jars == null || jars.length == 0) {
            System.out.println("  SKIP 没有 dist/modules/*.jar（可选产物）");
            return;
        }
        java.util.Arrays.sort(jars);
        for (File jar : jars) {
            String name = jar.getName();
            String manifest = readEntry(jar, "META-INF/MANIFEST.MF");
            check(manifest.contains("Main-Class: "), name + " 清单有 Main-Class");
            boolean hasCoreRef = false;
            boolean desktop = false;
            boolean copiedBusiness = false;
            ZipFile zip = new ZipFile(jar);
            try {
                java.util.Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry entry = entries.nextElement();
                    if (!entry.getName().endsWith(".class")) {
                        continue;
                    }
                    if (entry.getName().startsWith("com/forgottenmelody/mc/")
                            || entry.getName().startsWith("com/forgottenmelody/auth/")
                            || entry.getName().startsWith("com/forgottenmelody/config/")
                            || entry.getName().startsWith("com/forgottenmelody/api/")) {
                        copiedBusiness = true;
                    }
                    InputStream in = zip.getInputStream(entry);
                    ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                    byte[] chunk = new byte[4096];
                    int read;
                    while ((read = in.read(chunk)) > 0) {
                        buffer.write(chunk, 0, read);
                    }
                    in.close();
                    byte[] bytes = buffer.toByteArray();
                    if (firstDesktopRef(bytes) != null) {
                        desktop = true;
                    }
                    if (containsAscii(bytes, "com/forgottenmelody/mc/")
                            || containsAscii(bytes, "com/forgottenmelody/config/")
                            || containsAscii(bytes, "com/forgottenmelody/auth/")
                            || containsAscii(bytes, "com/forgottenmelody/api/")) {
                        hasCoreRef = true;
                    }
                }
            } finally {
                zip.close();
            }
            check(!desktop, name + " 不引用 Swing/AWT");
            check(!copiedBusiness, name + " 不夹带业务类（复用 launcher-core）");
            check(hasCoreRef, name + " 确实调用 launcher-core");
        }
    }

    /** 读 jar 里的某个 blob，解析成 类名 -> 字节码。 */
    private static Map<String, byte[]> readBlob(File jar, String entryName) throws Exception {
        Map<String, byte[]> out = new LinkedHashMap<String, byte[]>();
        ZipFile zip = new ZipFile(jar);
        try {
            ZipEntry entry = zip.getEntry(entryName);
            if (entry == null) {
                return out;
            }
            InputStream raw = zip.getInputStream(entry);
            java.io.DataInputStream data = new java.io.DataInputStream(
                    new InflaterInputStream(raw));
            while (true) {
                int nameLen;
                try {
                    nameLen = data.readUnsignedShort();
                } catch (java.io.EOFException eof) {
                    break;
                }
                byte[] nameBytes = new byte[nameLen];
                data.readFully(nameBytes);
                String name = new String(nameBytes, StandardCharsets.UTF_8);
                int len = data.readInt();
                byte[] bytes = new byte[len];
                data.readFully(bytes);
                out.put(name, bytes);
            }
            data.close();
        } finally {
            zip.close();
        }
        return out;
    }

    private static String readEntry(File jar, String name) throws Exception {
        ZipFile zip = new ZipFile(jar);
        try {
            ZipEntry entry = zip.getEntry(name);
            if (entry == null) {
                return "";
            }
            InputStream in = zip.getInputStream(entry);
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            int read;
            while ((read = in.read(chunk)) > 0) {
                buffer.write(chunk, 0, read);
            }
            in.close();
            return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            zip.close();
        }
    }

    private static boolean hasEntry(File jar, String prefix) throws Exception {
        ZipFile zip = new ZipFile(jar);
        try {
            java.util.Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                if (entries.nextElement().getName().startsWith(prefix)) {
                    return true;
                }
            }
            return false;
        } finally {
            zip.close();
        }
    }

    /**
     * 类文件常量池里是否出现 java.desktop 的类型。
     *
     * <p>不用完整解析常量池：直接找 ASCII 串就够判断了（类名在常量池里是
     * modified UTF-8 的明文），漏报风险极低但足以守住这条线。
     */
    private static String firstDesktopRef(byte[] classBytes) {
        for (String prefix : DESKTOP_PREFIXES) {
            if (containsAscii(classBytes, prefix)) {
                return prefix;
            }
        }
        return null;
    }

    private static boolean containsAscii(byte[] haystack, String needle) {
        byte[] pattern = needle.getBytes(StandardCharsets.UTF_8);
        outer:
        for (int i = 0; i <= haystack.length - pattern.length; i++) {
            for (int j = 0; j < pattern.length; j++) {
                if (haystack[i + j] != pattern[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    private static void check(boolean ok, String what) {
        if (ok) {
            pass++;
            System.out.println("  OK   " + what);
        } else {
            fail++;
            System.out.println("  FAIL " + what);
        }
    }
}
