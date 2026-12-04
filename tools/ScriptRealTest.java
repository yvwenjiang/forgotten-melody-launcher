/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import com.forgottenmelody.auth.Account;
import com.forgottenmelody.mc.LaunchScript;
import com.forgottenmelody.mc.MinecraftLauncher;

import java.io.File;

/**
 * 端到端：对真实已安装版本调用 prepare() 并生成 .bat / .sh，打印概要。
 *
 * 用法：java -cp classes:. ScriptRealTest <gameDir> <versionId> [outDir]
 */
public final class ScriptRealTest {
    private static String firstMatch(String text, String needle, boolean skipEcho) {
        for (String line : text.split("\r?\n")) {
            if (line.contains(needle) && (!skipEcho || !line.contains("echo"))) {
                return line;
            }
        }
        return "?";
    }

    public static void main(String[] args) throws Exception {
        File gameDir = new File(args[0]);
        String version = args[1];
        File outDir = new File(args.length > 2 ? args[2] : "/tmp");
        MinecraftLauncher.Config cfg = new MinecraftLauncher.Config();
        cfg.gameDir = gameDir;
        cfg.versionId = version;
        cfg.memoryMB = 2048;
        cfg.segments = 4;
        cfg.auth = Account.offline("ScriptTester").toAuthResult();
        final StringBuilder lastStatus = new StringBuilder();
        MinecraftLauncher.Prepared prepared = MinecraftLauncher.prepare(cfg, new MinecraftLauncher.Listener() {
            @Override
            public void onLog(String line) {
                if (line.contains("版本已就绪") || line.contains("类路径")) {
                    System.out.println("[log] " + line);
                }
            }

            @Override
            public void onStatus(String status) {
                lastStatus.setLength(0);
                lastStatus.append(status);
            }

            @Override
            public void onProgress(long done, long total) {
                // 忽略
            }
        }, null);
        int cpIndex = -1;
        for (int i = 0; i < prepared.command.size(); i++) {
            if ("-cp".equals(prepared.command.get(i))) {
                cpIndex = i;
            }
        }
        String cp = cpIndex > 0 ? prepared.command.get(cpIndex + 1) : "";
        System.out.println("args=" + (prepared.command.size() - 1)
                + " classpathEntries=" + (cp.isEmpty() ? 0 : cp.split(File.pathSeparator).length)
                + " classpathChars=" + cp.length());
        LaunchScript.Result win = LaunchScript.compose(prepared, cfg, LaunchScript.Kind.WINDOWS);
        LaunchScript.Result unix = LaunchScript.compose(prepared, cfg, LaunchScript.Kind.UNIX);
        File bat = LaunchScript.save(win.text, LaunchScript.Kind.WINDOWS,
                new File(outDir, "launch-" + version + ".bat"));
        File sh = LaunchScript.save(unix.text, LaunchScript.Kind.UNIX,
                new File(outDir, "launch-" + version + ".sh"));
        System.out.println("bat=" + bat.getAbsolutePath() + " (" + win.text.length() + " chars)"
                + " pathingJar=" + (win.pathingJar == null ? "no" : win.pathingJar.getName()));
        System.out.println("sh=" + sh.getAbsolutePath() + " (" + unix.text.length() + " chars)"
                + " executable=" + sh.canExecute());
        System.out.println("shHeader=" + unix.text.split("\n")[0]);
        System.out.println("batExec=" + firstMatch(win.text, "%JAVA%", true));
        System.out.println("shExec=" + firstMatch(unix.text, "exec ", false));
    }
}
