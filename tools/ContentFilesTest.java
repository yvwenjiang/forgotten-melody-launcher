/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import com.forgottenmelody.api.Facade;
import com.forgottenmelody.config.ConfigStore;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 内容文件列表（已安装的模组/材质包/光影/存档/截图）的契约测试。
 *
 * <p>要盯的是一个**真实出现过的 bug**：网页和 TUI 都传 {@code kind=resourcepack} /
 * {@code kind=shader}（单数），而 {@code FacadeContent.files()} 早先只认
 * {@code resourcepacks} / {@code shaderpacks}（复数）——结果是「已安装的材质包/光影」
 * 永远是空列表、计数永远是 0，两个界面都受影响，只是没人报。
 *
 * <p>所以这里对**每一种写法**都断言同一结果：单数、复数、大小写混写、带空格。
 */
public final class ContentFilesTest {

    private static int pass = 0;
    private static int fail = 0;

    public static void main(String[] args) throws Exception {
        File home = new File("/tmp/content-files-test");
        deleteTree(home);
        home.mkdirs();
        System.setProperty("melody.home", home.getAbsolutePath());

        ConfigStore config = new ConfigStore();
        config.setGameDir(home.getAbsolutePath());
        config.setIsolation("off");
        config.setVersion("1.20.1");
        config.save();     // 不落盘的话 Facade 会读到旧的 gameDir（会写进真实 ~/.minecraft）

        String id = "1.20.1";
        Facade facade = Facade.get();
        File instance = facade.instanceDir(id);
        if (!instance.getAbsolutePath().startsWith(home.getAbsolutePath())) {
            // 兜底：宁可跳过，也不许往玩家真实的 .minecraft 里写测试文件
            skip("实例目录没落在临时目录（" + instance + "），跳过以免污染真实游戏目录");
            return;
        }

        // 造一份「已经装了东西」的实例
        write(new File(instance, "resourcepacks/清爽材质.zip"));
        write(new File(instance, "resourcepacks/另一个.zip"));
        write(new File(instance, "shaderpacks/光影 v2.zip"));
        write(new File(instance, "shaderpacks/光影 v2.zip.disabled"));
        write(new File(instance, "screenshots/2025-01-01_12.00.00.png"));
        new File(instance, "saves/我的世界").mkdirs();
        write(new File(instance, "saves/我的世界/level.dat"));
        new File(instance, "saves/空目录").mkdirs();

        // 1) 单数 / 复数 / 大小写 / 带空格 都得到同一个结果
        String[] packSpellings = {"resourcepack", "resourcepacks", "ResourcePack",
                "resourcepacks ", "RESOURCEPACKS"};
        int packCount = -1;
        StringBuilder detail = new StringBuilder();
        for (String spelling : packSpellings) {
            int count = facade.content.files(id, spelling).size();
            if (packCount < 0) {
                packCount = count;
            }
            if (count != packCount) {
                detail.append(spelling).append('=').append(count).append(' ');
            }
        }
        check(packCount == 2, "资源包列表数对（2 个）", String.valueOf(packCount));
        check(detail.length() == 0, "资源包各种写法结果一致", detail.toString());

        String[] shaderSpellings = {"shader", "shaders", "shaderpack", "shaderpacks", "Shaders"};
        int shaderCount = -1;
        StringBuilder shaderDetail = new StringBuilder();
        for (String spelling : shaderSpellings) {
            int count = facade.content.files(id, spelling).size();
            if (shaderCount < 0) {
                shaderCount = count;
            }
            if (count != shaderCount) {
                shaderDetail.append(spelling).append('=').append(count).append(' ');
            }
        }
        check(shaderCount == 2, "光影列表数对（2 个，含一个 .disabled）",
                String.valueOf(shaderCount));
        check(shaderDetail.length() == 0, "光影各种写法结果一致", shaderDetail.toString());

        // 2) 被禁用的光影要标出来（游戏就是靠 .disabled 后缀认的）
        int disabled = 0;
        for (Object raw : facade.content.files(id, "shader")) {
            Object flag = ((java.util.Map<?, ?>) raw).get("enabled");
            if (Boolean.FALSE.equals(flag)) {
                disabled++;
            }
        }
        check(disabled == 1, "被禁用的光影标成 enabled=false", String.valueOf(disabled));

        // 3) 存档：目录都列出，但带不带 level.dat 要标出来（没 level.dat 多半是没复制完）
        int worlds = facade.content.files(id, "world").size();
        int valid = 0;
        for (Object raw : facade.content.files(id, "world")) {
            if (Boolean.TRUE.equals(((java.util.Map<?, ?>) raw).get("valid"))) {
                valid++;
            }
        }
        check(worlds == 2, "存档目录都列出来（含没复制完的）", String.valueOf(worlds));
        check(valid == 1, "带 level.dat 的标成 valid=true", String.valueOf(valid));
        check(facade.content.files(id, "saves").size() == worlds, "saves 是 world 的别名");

        // 4) 截图
        check(facade.content.files(id, "screenshot").size() == 1, "截图列表数对");

        // 5) 计数与列表一致（这两个早先各走各的写法，一个复数一个单数）
        java.util.Map<String, Object> counts = facade.content.counts(id);
        check(num(counts.get("resourcepack")) == 2 && num(counts.get("shader")) == 2
                        && num(counts.get("world")) == 2 && num(counts.get("screenshot")) == 1,
                "计数与列表一致", counts.toString());

        // 6) 删除：单数写法也能删，且不许跳出目录
        boolean deleted = facade.content.deleteFile(id, "resourcepack", "清爽材质.zip");
        check(deleted && !new File(instance, "resourcepacks/清爽材质.zip").exists(),
                "按单数写法能删资源包");
        check(!facade.content.deleteFile(id, "resourcepack", "../instance.json"),
                "删除挡住路径穿越");
        check(!facade.content.deleteFile(id, "nonsense", "x.zip"),
                "不认识的种类直接拒绝");

        deleteTree(home);
        System.out.println();
        System.out.println("结果：通过 " + pass + " 项，失败 " + fail + " 项");
        if (fail > 0) {
            System.exit(1);
        }
    }

    // ------------------------------------------------------------------ 小工具

    private static void check(boolean ok, String label) {
        check(ok, label, "");
    }

    private static void check(boolean ok, String label, String detail) {
        if (ok) {
            pass++;
            System.out.println("  OK   " + label);
        } else {
            fail++;
            System.out.println("  FAIL " + label + (detail.isEmpty() ? "" : "  ← " + detail));
        }
    }

    private static void skip(String why) {
        System.out.println("  --   跳过：" + why);
    }

    private static long num(Object value) {
        return value instanceof Number ? ((Number) value).longValue() : -1;
    }

    private static void write(File file) throws Exception {
        file.getParentFile().mkdirs();
        Files.write(file.toPath(), "test".getBytes(StandardCharsets.UTF_8));
    }

    private static void deleteTree(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        try {
            Files.walk(file.toPath()).sorted(java.util.Comparator.reverseOrder())
                    .forEach((path) -> {
                        try {
                            Files.deleteIfExists(path);
                        } catch (Exception ignored) {
                            // 删不掉就算了
                        }
                    });
        } catch (Exception ignored) {
            // 同上
        }
    }
}
