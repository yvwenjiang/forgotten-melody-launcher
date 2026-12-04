/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import com.forgottenmelody.mc.LaunchScript;
import com.forgottenmelody.mc.MinecraftLauncher;

import java.io.File;
import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.List;

/**
 * 生成一个「最小可用」的 .bat 启动脚本，用于在真实 Windows cmd 里验证脚本语法/引号。
 *
 * <p>命令故意写成 {@code java -Xmx64M -cp "C:\some dir\a.jar" -version}：
 * 既能验证含空格路径的引号，又能让脚本真的跑起来（-version 会立刻输出并退出）。
 *
 * <p>用法：java -cp probe.jar;. BatScriptStub <out.bat> <java.exe>
 */
public final class BatScriptStub {
    public static void main(String[] args) throws Exception {
        File out = new File(args[0]);
        String java = args.length > 1 ? args[1] : "java.exe";
        List<String> cmd = new ArrayList<String>();
        cmd.add(java);
        cmd.add("-Xmx64M");
        cmd.add("-Ddemo.path=C:\\Program Files\\demo");
        cmd.add("-cp");
        cmd.add("C:\\some dir\\a.jar");
        cmd.add("-version");
        Class<?> preparedClass = Class.forName("com.forgottenmelody.mc.MinecraftLauncher$Prepared");
        Constructor<?> ctor = preparedClass.getDeclaredConstructors()[0];
        ctor.setAccessible(true);
        Object prepared = ctor.newInstance("stub-1.0", cmd, new File("C:\\n"), new File("C:\\a"));
        MinecraftLauncher.Config cfg = new MinecraftLauncher.Config();
        cfg.versionId = "stub-1.0";
        cfg.memoryMB = 1024;
        LaunchScript.Result result = LaunchScript.compose(
                (MinecraftLauncher.Prepared) prepared, cfg, LaunchScript.Kind.WINDOWS);
        LaunchScript.save(result.text, LaunchScript.Kind.WINDOWS, out);
        System.out.println("wrote " + out.getAbsolutePath() + " (" + result.text.length() + " chars)");
    }
}
