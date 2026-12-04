/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import com.forgottenmelody.plugin.PythonRuntime;

import java.io.File;
import java.lang.reflect.Method;
import java.nio.file.Files;

/**
 * Python 探测与自动安装的自测。
 *
 * <p>不联网：安装流程里的“下载”部分跳过，只验证 sha256、解压、探测、
 * 卸载这几段真正容易写错的地方（网络那一步由人工在 Windows 上验）。
 */
public class PythonRuntimeTest {

    private static int pass;
    private static int fail;

    public static void main(String[] args) throws Exception {
        System.setProperty("user.home", "/tmp/python-runtime-home");
        File root = PythonRuntime.installRoot();
        rmrf(root);

        // ---------------------------------------------------------------- 探测
        check(root.getPath().contains("python-runtime-home"), "安装目录在数据目录下");
        check(root.getPath().endsWith("runtime/python"), "安装目录是 runtime/python");
        check(PythonRuntime.works("python3"), "能识别 python3");
        check(!PythonRuntime.works("definitely-not-a-python-xyz"), "不存在的解释器判为不可用");
        check(!PythonRuntime.works(""), "空字符串判为不可用");
        check(!PythonRuntime.works(null), "null 判为不可用");
        String version = PythonRuntime.version("python3");
        check(version.toLowerCase().contains("python"), "版本号可读：" + version);
        String detected = PythonRuntime.resolve("");
        check(!detected.isEmpty(), "自动探测找到：" + detected);
        check(detected.equals(PythonRuntime.resolve("definitely-not-a-python-xyz")),
                "配置项无效时回退自动探测");
        check("/usr/bin/python3".equals(PythonRuntime.resolve("/usr/bin/python3")),
                "配置项有效时优先用配置");
        check(!PythonRuntime.installHint().isEmpty(), "安装提示非空：" + PythonRuntime.installHint());
        check(PythonRuntime.mirrors().size() >= 2, "至少两个下载源");
        check(PythonRuntime.mirrors().get(0).url.endsWith(".tar.gz"), "下载源是 tar.gz");
        check(PythonRuntime.mirrors().get(0).url.contains("python-build-standalone"),
                "下载源是 python-build-standalone");
        check(PythonRuntime.mirrors().get(0).url.contains("%2B"),
                "文件名里的 + 已转义（部分 CDN 会当成空格）");
        check(PythonRuntime.checksumUrl().endsWith(".sha256"), "校验文件地址带 .sha256");

        // ---------------------------------------------------------------- 解包
        File pkg = new File("/tmp/python-runtime-home/fake.tar.gz");
        pkg.getParentFile().mkdirs();
        makeFakePackage(pkg);
        Method sha256 = PythonRuntime.class.getDeclaredMethod("sha256", File.class);
        sha256.setAccessible(true);
        // 用固定内容验算法本身（空文件的 sha256 是公认值）
        File empty = new File(pkg.getParentFile(), "empty.bin");
        Files.write(empty.toPath(), new byte[0]);
        check("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855".equals(
                sha256.invoke(null, empty)), "sha256 算法正确（空文件）");
        String packageHash = (String) sha256.invoke(null, pkg);
        check(packageHash != null && packageHash.matches("[0-9a-f]{64}"), "包哈希是 64 位小写十六进制");
        check("".equals(sha256.invoke(null, new File("/tmp/definitely-missing"))),
                "文件不存在时 sha256 返回空串");

        root.mkdirs();
        Method extract = PythonRuntime.class.getDeclaredMethod("extract", File.class, File.class);
        extract.setAccessible(true);
        check((Boolean) extract.invoke(null, pkg, root), "tar 解压成功");
        check(new File(root, "cpython-3.12.7/python.exe").isFile(), "解压出 python.exe");

        // ---------------------------------------------------------------- Windows 路径查找
        String os = System.getProperty("os.name");
        System.setProperty("os.name", "Windows 10");
        try {
            Method bundled = PythonRuntime.class.getDeclaredMethod("bundledPython");
            bundled.setAccessible(true);
            Object found = bundled.invoke(null);
            check(found != null && ((File) found).getName().equals("python.exe"),
                    "能在两层目录里找到 python.exe：" + found);
            check(PythonRuntime.canAutoInstall(), "Windows 支持一键安装");
            check(PythonRuntime.works(((File) found).getAbsolutePath()), "works() 认可该解释器");
            check(PythonRuntime.status("").get("bundled").length() > 0, "status 报出便携版路径");
        } finally {
            System.setProperty("os.name", os);
        }
        check(!PythonRuntime.canAutoInstall(),
                "非 Windows 不支持一键安装（改用包管理器提示）");

        // ---------------------------------------------------------------- 卸载
        File outside = new File(System.getProperty("user.home"), "keep-me.txt");
        Files.write(outside.toPath(), "keep".getBytes("UTF-8"));
        PythonRuntime.uninstall();
        check(!root.isDirectory(), "uninstall 删掉安装目录");
        check(outside.isFile(), "uninstall 不碰目录外的东西");
        outside.delete();
        check(!PythonRuntime.uninstall(), "重复 uninstall 返回 false 而不是抛异常");

        System.out.println("\n通过 " + pass + " 项，失败 " + fail + " 项");
        System.exit(fail == 0 ? 0 : 1);
    }

    /** 造一个和 python-build-standalone 结构一样的最小包（只有一个假 python.exe）。 */
    private static void makeFakePackage(File target) throws Exception {
        File stage = new File(target.getParentFile(), "stage/cpython-3.12.7");
        stage.mkdirs();
        Files.write(new File(stage, "python.exe").toPath(),
                "#!/bin/sh\necho \"Python 3.12.7\"\n".getBytes("UTF-8"));
        new File(stage, "python.exe").setExecutable(true);
        Process tar = new ProcessBuilder("tar", "czf", target.getAbsolutePath(),
                "-C", new File(target.getParentFile(), "stage").getAbsolutePath(),
                "cpython-3.12.7").redirectErrorStream(true).start();
        tar.waitFor();
        rmrf(new File(target.getParentFile(), "stage"));
    }

    private static void rmrf(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    rmrf(child);
                }
            }
        }
        file.delete();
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
