/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import com.forgottenmelody.mc.Compatibility;
import com.forgottenmelody.mc.JavaRuntime;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** 启动前预检：缺失运行库、LWJGL 原生库与继承链核心库冲突。 */
public final class PreflightTest {

    private static int pass;
    private static int fail;

    public static void main(String[] args) throws Exception {
        System.out.println("== 启动前预检 ==");
        libraryPreflight();
        System.out.println("通过 " + pass + " 项，失败 " + fail + " 项");
        System.exit(fail == 0 ? 0 : 1);
    }

    private static void libraryPreflight() throws Exception {
        Path dir = Files.createTempDirectory("fm-preflight");
        try {
            Path versions = dir.resolve("versions");
            Path base = versions.resolve("base");
            Path child = versions.resolve("child");
            Files.createDirectories(base);
            Files.createDirectories(child);
            String baseJson = "{\"id\":\"base\",\"type\":\"release\","
                    + "\"mainClass\":\"net.minecraft.client.main.Main\","
                    + "\"libraries\":["
                    + "{\"name\":\"org.ow2.asm:asm:9.5\",\"downloads\":{\"artifact\":{"
                    + "\"path\":\"org/ow2/asm/asm/9.5/asm-9.5.jar\",\"url\":\"https://example.invalid/a.jar\"}}},"
                    + "{\"name\":\"org.lwjgl:lwjgl:3.3.2\",\"downloads\":{\"artifact\":{"
                    + "\"path\":\"org/lwjgl/lwjgl/3.3.2/lwjgl-3.3.2.jar\",\"url\":\"https://example.invalid/b.jar\"}}},"
                    + "{\"name\":\"org.lwjgl:lwjgl:3.3.2:natives-linux\",\"downloads\":{\"artifact\":{"
                    + "\"path\":\"org/lwjgl/lwjgl/3.3.2/lwjgl-3.3.2-natives-linux.jar\","
                    + "\"url\":\"https://example.invalid/c.jar\"}}}"
                    + "]}";
            String childJson = "{\"id\":\"child\",\"type\":\"release\",\"inheritsFrom\":\"base\","
                    + "\"libraries\":[{\"name\":\"org.ow2.asm:asm:9.6\","
                    + "\"downloads\":{\"artifact\":{"
                    + "\"path\":\"org/ow2/asm/asm/9.6/asm-9.6.jar\","
                    + "\"url\":\"https://example.invalid/d.jar\"}}}]}";
            Files.write(base.resolve("base.json"), baseJson.getBytes(StandardCharsets.UTF_8));
            Files.write(child.resolve("child.json"), childJson.getBytes(StandardCharsets.UTF_8));
            Files.write(base.resolve("base.jar"), new byte[0]);

            Compatibility.Report report = Compatibility.check(
                    dir.toFile(), "child", JavaRuntime.current(), 2048);
            String text = report.text();
            check(text.contains("LWJGL/原生库文件缺失"), "缺失 LWJGL 原生库时给出提示");
            check(text.contains("运行库文件缺失"), "缺失运行库文件时给出提示");
            check(text.contains("继承链中存在多个版本的核心库")
                            && text.contains("org.ow2.asm:asm"),
                    "继承链中 ASM 多版本冲突被识别");
        } finally {
            deleteTree(dir);
        }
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

    private static void deleteTree(Path root) {
        try {
            Files.walk(root)
                    .sorted(java.util.Comparator.reverseOrder())
                    .forEach(p -> {
                        try {
                            Files.deleteIfExists(p);
                        } catch (Exception ignored) {
                            // 忽略清理失败
                        }
                    });
        } catch (Exception ignored) {
            // 同上
        }
    }
}
