/*
 * 未尽之弦 · 内嵌网页窗口的可用性判定 — Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
 * 全文见项目根目录 LICENSE。
 *
 * 这里只测「找不到 JavaFX 时能不能干净地降级」——真的把网页渲染出来需要
 * JavaFX（约 50 MB），不随发行包分发，所以那部分只能人工跑：
 *   ./scripts/get-openjfx.sh && java -jar launcher-ui.jar --web
 */
package com.forgottenmelody.ui.voxel;

import java.io.File;
import java.io.FileOutputStream;

public final class WebWindowTest {

    private static int failed = 0;

    private static void check(boolean ok, String label) {
        System.out.println((ok ? "  ✓ " : "  ✗ ") + label);
        if (!ok) {
            failed++;
        }
    }

    public static void main(String[] args) throws Exception {
        // 用独立的 user.home，避免测试机的真实环境干扰
        File home = new File("/tmp/webwindow-home");
        deleteTree(home);
        home.mkdirs();
        System.setProperty("user.home", home.getAbsolutePath());

        File dir = WebWindow.runtimeDir();
        check(dir.getAbsolutePath().equals(
                        new File(home, ".forgotten-melody/javafx").getAbsolutePath()),
                "运行时目录是 ~/.forgotten-melody/javafx");
        check(!dir.isDirectory(), "目录不存在时…");
        check(WebWindow.javaFxLoader() == null, "…判定为没有 JavaFX");

        // 目录存在但没有任何 jar
        dir.mkdirs();
        check(WebWindow.javaFxLoader() == null, "空目录也判定为没有 JavaFX");

        // 目录里有 jar，但不是 JavaFX（缺 javafx.* 类）
        File fake = new File(dir, "javafx-web-21.0.2-linux.jar");
        FileOutputStream out = new FileOutputStream(fake);
        out.write(new byte[]{'P', 'K', 3, 4});
        out.close();
        check(WebWindow.javaFxLoader() == null, "jar 里没有 JavaFX 类时也判定为不可用");

        // 没有 JavaFX 时 open() 必须返回 false（不能弹出半成品窗口）
        check(!WebWindow.open("http://127.0.0.1:1/", "测试", 800, 600),
                "没有 JavaFX 时 open() 返回 false（调用方回落到浏览器）");

        deleteTree(home);
        System.out.println(failed == 0 ? "\n结果：全部通过 ✓" : "\n结果：失败 " + failed + " 项");
        System.exit(failed == 0 ? 0 : 1);
    }

    private static void deleteTree(File file) {
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteTree(child);
            }
        }
        file.delete();
    }
}
