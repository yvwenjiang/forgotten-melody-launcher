/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.mc.BulkDownload;
import com.forgottenmelody.mc.FileOps;
import com.forgottenmelody.mc.InstallRecord;
import com.forgottenmelody.mc.Isolation;
import com.forgottenmelody.mc.Modpack;
import com.forgottenmelody.mc.InstanceLayout;
import com.forgottenmelody.mc.InstanceScanner;
import com.forgottenmelody.mc.ModLogTriage;
import com.forgottenmelody.mc.ModSorter;
import com.forgottenmelody.mc.Mods;
import com.forgottenmelody.util.Digest;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 安全性实测（玩家目录 / 存档防损坏）：
 *
 * <p>把「已实装功能 + 实验室功能」逐项在沙盘目录里跑一遍，每个操作后校验：
 * <ul>
 *   <li>操作前存在的**每个文件内容（SHA-1）都仍然在磁盘上**（允许被移动到别处）；</li>
 *   <li>存档 <code>saves/&lt;world&gt;/level.dat</code>、<code>region/*.mca</code>、
 *       <code>options.txt</code>、<code>servers.dat</code> 内容不得改变；</li>
 *   <li>不得静默删除玩家的 mods / 存档 / 资源包；</li>
 *   <li>重复执行整理/归类是幂等的。</li>
 * </ul>
 *
 * <p>运行：{@code java -Duser.home=/tmp/safety/home -cp <classes>:<tools> SafetyTest}
 */
public final class SafetyTest {

    private static int pass;
    private static int fail;
    private static File root;

    public static void main(String[] args) throws Exception {
        File home = new File(System.getProperty("user.home", "/tmp/safety/home"));
        if (!home.getAbsolutePath().contains("/tmp/")) {
            System.out.println("请用 -Duser.home=/tmp/... 运行，避免动到真实数据");
            System.exit(2);
        }
        root = new File(System.getProperty("java.io.tmpdir"), "safety-work");
        deleteTree(root);
        root.mkdirs();
        ConfigStore config = new ConfigStore();

        scenario("S1 已玩很久的游戏目录 + 开启隔离后整理", new Body() {
            public void run() throws Exception {
                s1(config);
            }
        });
        scenario("S2 重命名实例文件夹（普通 / 整合包）", new Body() {
            public void run() throws Exception {
                s2(config);
            }
        });
        scenario("S3 导入 Prism / CurseForge / Modrinth / 官方实例", new Body() {
            public void run() throws Exception {
                s3(config);
            }
        });
        scenario("S4 模组启用禁用（中文 / 空格 / 深层 / 0 字节）", new Body() {
            public void run() throws Exception {
                s4(config);
            }
        });
        scenario("S5 日志辅助归类（实验）", new Body() {
            public void run() throws Exception {
                s5(config);
            }
        });
        scenario("S6 硬链接实验室开关（默认复制）", new Body() {
            public void run() throws Exception {
                s6();
            }
        });
        scenario("S7 跨实例复用（只复 SHA-1 一致的）", new Body() {
            public void run() throws Exception {
                s7();
            }
        });
        scenario("S8 隔离三模式来回切换", new Body() {
            public void run() throws Exception {
                s8(config);
            }
        });
        scenario("S9 实例扫描不会读坏 / 移动任何文件", new Body() {
            public void run() throws Exception {
                s9();
            }
        });
        scenario("S10 复杂整合包安装（60 文件 + overrides 覆盖存档/配置）", new Body() {
            public void run() throws Exception {
                s10(config);
            }
        });
        scenario("S11 安装后损坏文件自动修复（不碰玩家存档）", new Body() {
            public void run() throws Exception {
                s11(config);
            }
        });

        scenario("S13 未隔离的共享 mods 开启隔离后按版本分流（实验）", new Body() {
            public void run() throws Exception {
                s13(config);
            }
        });
        scenario("S14 模组隔离模式：默认复制存档，实验室开关才建链接", new Body() {
            public void run() throws Exception {
                s14(config);
            }
        });

        if ("1".equals(System.getenv("SAFETY_REAL_PACK"))) {
            scenario("S12 真实整合包（Zombie Invade 100 Days）安装/修复安全性", new Body() {
                public void run() throws Exception {
                    s12(config);
                }
            });
        } else {
            System.out.println("\n(S12 真实整合包测试默认跳过，设置 SAFETY_REAL_PACK=1 开启)");
        }

        System.out.println("\n==== 结果：通过 " + pass + " 项，失败 " + fail + " 项 ====");
        // 场景里起过本地 HTTP 服务（非守护线程池），不显式退出 JVM 会一直挂着
        System.exit(fail > 0 ? 1 : 0);
    }

    interface Body {
        void run() throws Exception;
    }

    private static void scenario(String name, Body body) {
        String only = System.getenv("SAFETY_ONLY");
        if (only != null && !only.isEmpty() && !name.contains(only)) {
            System.out.println("\n--- " + name + " （已跳过，SAFETY_ONLY=" + only + "）");
            return;
        }
        System.out.println("\n--- " + name + " ---");
        long start = System.currentTimeMillis();
        try {
            body.run();
        } catch (Throwable t) {
            fail++;
            System.out.println("  FAIL 异常：" + t);
            t.printStackTrace(System.out);
        } finally {
            System.out.println("  （耗时 " + (System.currentTimeMillis() - start) + " ms）");
        }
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

    // ---------------------------------------------------------------- 场景

    /** 一个「玩了很久」的游戏目录：模组、配置、存档、资源包、光影、日志、截图。 */
    private static File makePlayedGame(String name) throws Exception {
        File game = new File(root, name);
        write(new File(game, "mods/sodium-0.5.8.jar"), 4096, 11);
        write(new File(game, "mods/未命名的模组.jar"), 2048, 12);
        write(new File(game, "mods/broken-0byte.jar"), 0, 0);
        write(new File(game, "mods/jei.jar.disabled"), 1024, 13);
        write(new File(game, "config/create-common.toml"), 512, 14);
        write(new File(game, "defaultconfigs/pack.toml"), 256, 15);
        write(new File(game, "options.txt"), 300, 16);
        write(new File(game, "servers.dat"), 128, 17);
        write(new File(game, "resourcepacks/原版增强.zip"), 8192, 18);
        write(new File(game, "shaderpacks/光影 BSL.zip"), 16384, 19);
        write(new File(game, "saves/我的世界/level.dat"), 4096, 20);
        write(new File(game, "saves/我的世界/region/r.0.0.mca"), 65536, 21);
        write(new File(game, "saves/我的世界/playerdata/steve.dat"), 1024, 22);
        write(new File(game, "screenshots/2024-01-01_12.00.00.png"), 4096, 23);
        write(new File(game, "logs/latest.log"), 2048, 24);
        write(new File(game, "logs/debug.log"), 4096, 25);
        return game;
    }

    private static void s1(ConfigStore config) throws Exception {
        File game = makePlayedGame("s1");
        File verDir = new File(game, "versions/1.20.1");
        write(new File(verDir, "1.20.1.json"), 1024, 30);
        write(new File(verDir, "1.20.1.jar"), 4096, 31);
        write(new File(verDir, "mods/模组A.jar"), 1024, 32);
        write(new File(verDir, "saves/实例存档/level.dat"), 2048, 33);
        write(new File(verDir, ".minecraft/mods/嵌套.jar"), 1024, 34);

        Map<String, String> before = snapshot(game);
        List<InstanceLayout.Problem> problems = InstanceLayout.analyze(game, "1.20.1", "full", "");
        check(problems.size() >= 3, "诊断出混乱布局：" + problems.size() + " 项");
        int moved = InstanceLayout.fix(problems, null);
        check(moved > 0, "整理执行：" + moved + " 项");
        assertNoDataLoss("S1 整理", before, game);
        check(new File(verDir, "mods/模组A.jar").isFile(), "实例原有模组没被覆盖");
        check(new File(verDir, "mods/sodium-0.5.8.jar").isFile(), "根目录模组搬进实例");
        check(new File(verDir, "mods/嵌套.jar").isFile(), "嵌套 .minecraft 的模组被拍平");
        check(new File(verDir, "saves/我的世界/level.dat").isFile(), "根目录存档随迁且可读");
        check(new File(verDir, "1.20.1.json").isFile() && new File(verDir, "1.20.1.jar").isFile(),
                "版本 JSON / client jar 没被搬走");
        check("same".equals(sameAs(new File(verDir, "saves/我的世界/level.dat"), 20)),
                "存档 level.dat 内容与原始一致");
        int again = InstanceLayout.organize(game, "1.20.1", "full", "", null);
        check(again == 0, "重复整理幂等（第二次 0 项）");
        assertNoDataLoss("S1 二次整理", before, game);
    }

    private static void s2(ConfigStore config) throws Exception {
        File game = makePlayedGame("s2");
        File verDir = new File(game, "versions/1.20.1");
        write(new File(verDir, "1.20.1.json"), 1024, 40);
        write(new File(verDir, "1.20.1.jar"), 4096, 41);
        write(new File(verDir, "mods/模组A.jar"), 1024, 42);
        write(new File(verDir, "saves/实例存档/level.dat"), 2048, 43);
        config.setIsolation("full");
        config.setVersion("1.20.1");
        config.save();

        Map<String, String> before = snapshotAll(game);
        File renamed = InstanceLayout.rename(game, "1.20.1", "我的整合 100 天", config, null);
        check(renamed != null && renamed.isDirectory(), "重命名成功");
        check(new File(verDir, "1.20.1.json").isFile() && new File(verDir, "1.20.1.jar").isFile(),
                "版本 JSON / jar 留在 versions/1.20.1");
        check(renamed != null && new File(renamed, "mods/模组A.jar").isFile()
                && new File(renamed, "saves/实例存档/level.dat").isFile(), "模组与存档一起搬到新目录");
        assertNoDataLoss("S2 重命名", before, game);
        File active = InstanceLayout.activeDir(game, "1.20.1", config.getIsolation(),
                config.getInstanceDir("1.20.1"));
        check(renamed != null && active.getAbsolutePath().equals(renamed.getAbsolutePath()),
                "启动解析到新实例目录");
        check(InstanceLayout.rename(game, "1.20.1", "", config, null) == null, "空名字被拒绝");
        File conflict = InstanceLayout.rename(game, "1.20.1", "我的整合 100 天", config, null);
        check(conflict != null, "同名重命名为空操作，不丢文件");
        assertNoDataLoss("S2 边界", before, game);
    }

    private static void s3(ConfigStore config) throws Exception {
        File game = makePlayedGame("s3");
        File target = new File(game, "instances/target");
        write(new File(target, "mods/已有模组.jar"), 999, 50);
        write(new File(target, "mods/sodium-0.5.8.jar"), 4096, 11);
        write(new File(target, "options.txt"), 111, 51);
        write(new File(target, "saves/我的世界/level.dat"), 4096, 52);

        File prism = new File(root, "s3-launchers/PrismLauncher/instances/CoolPack");
        write(new File(prism, "instance.cfg"), 64, 53);
        write(new File(prism, "mmc-pack.json"), 128, 54);
        write(new File(prism, ".minecraft/mods/prism-模组.jar"), 2048, 55);
        write(new File(prism, ".minecraft/config/prism.toml"), 128, 56);
        write(new File(prism, ".minecraft/options.txt"), 222, 57);
        File cf = new File(root, "s3-launchers/curseforge/Instances/Forging");
        write(new File(cf, "minecraftinstance.json"), 256, 58);
        write(new File(cf, "mods/cf-模组.jar"), 3072, 59);
        write(new File(cf, "config/cf.toml"), 64, 60);
        write(new File(cf, "saves/CF 存档/level.dat"), 8192, 61);
        File mr = new File(root, "s3-launchers/ModrinthApp/profiles/Hyper");
        write(new File(mr, "profile.json"), 128, 62);
        write(new File(mr, "mods/mr-模组.jar"), 4096, 63);
        File official = new File(root, "s3-launchers/.minecraft/versions/1.20.1-forge-47.4.10");
        write(new File(official, "mods/of-模组.jar"), 1024, 64);
        write(new File(official, "config/of.toml"), 32, 65);

        Map<String, String> beforeTarget = snapshot(target);
        int[] prismResult = com.forgottenmelody.ui.InstanceImportDialog.importInstance(new File(prism, ".minecraft"), target);
        int[] cfResult = com.forgottenmelody.ui.InstanceImportDialog.importInstance(cf, target);
        int[] mrResult = com.forgottenmelody.ui.InstanceImportDialog.importInstance(mr, target);
        int[] ofResult = com.forgottenmelody.ui.InstanceImportDialog.importInstance(official, target);
        check(prismResult[2] == 0 && cfResult[2] == 0 && mrResult[2] == 0 && ofResult[2] == 0,
                "四个启动器实例导入无失败项");
        check(sameMap(beforeTarget, snapshot(target)),
                "目标实例原有文件一字节未变（含存档 / options.txt）");
        check(new File(target, "mods/prism-模组.jar").isFile()
                && new File(target, "mods/cf-模组.jar").isFile()
                && new File(target, "mods/mr-模组.jar").isFile()
                && new File(target, "mods/of-模组.jar").isFile(), "四份模组都导入成功");
        check(new File(target, "saves/CF 存档/level.dat").isFile(), "CurseForge 实例的存档也带过来了");
        check(new File(prism, ".minecraft/mods/prism-模组.jar").isFile()
                && new File(cf, "mods/cf-模组.jar").isFile(), "来源实例文件仍在（复制而非移动）");
    }

    private static void s4(ConfigStore config) throws Exception {
        File game = makePlayedGame("s4");
        File mods = new File(game, "mods");
        write(new File(mods, "子目录/嵌套模组.jar"), 512, 70);
        write(new File(mods, "带 空格 的模组 v1.2.3.jar"), 512, 71);
        write(new File(mods, "UPPER-CASE.JAR"), 512, 72);
        Map<String, String> before = snapshot(game);

        List<Mods.ModFile> list = Mods.list(mods);
        check(list.size() >= 6, "能列出 " + list.size() + " 个模组（含深层 / 特殊命名）");
        Mods.ModFile target = null;
        for (Mods.ModFile mod : list) {
            if (mod.enabled && mod.fileName().contains("空格")) {
                target = mod;
            }
        }
        check(target != null, "找到带空格文件名的模组");
        if (target != null) {
            String original = target.fileName();
            check(Mods.setEnabled(target, false), "禁用模组（改名 .disabled）");
            check(new File(mods, original + ".disabled").isFile(), ".disabled 文件已生成");
            assertNoDataLoss("S4 禁用", before, game);
            check(Mods.setEnabled(target, true) && new File(mods, target.fileName()).isFile(),
                    "重新启用成功");
            assertNoDataLoss("S4 启用", before, game);
        }
        check(new File(mods, "broken-0byte.jar").isFile(), "0 字节模组文件不会被静默删除");
        check(new File(game, "saves/我的世界/level.dat").isFile(), "存档未受影响");
    }

    private static void s5(ConfigStore config) throws Exception {
        File game = makePlayedGame("s5");
        File instance = new File(game, "versions/1.20.1");
        File mods = new File(instance, "mods");
        makeJar(new File(mods, "sodium-0.5.8.jar"), "sodium");
        write(new File(mods, "mystery.jar"), 1024, 80);
        write(new File(mods, "crasher.jar"), 1024, 81);
        makeJar(new File(mods, "ok-mod.jar"), "okmod");
        write(new File(instance, "saves/我的世界/level.dat"), 4096, 20);
        write(new File(instance, "options.txt"), 300, 16);
        writeText(new File(instance, "logs/latest.log"),
                "[10:00:00] [main/INFO]: Loading 4 mods:\n"
                        + "[10:00:01] [main/WARN] [mixin/]: Error loading mixin config"
                        + " mysterycore.mixins.json (from /mods/mystery.jar)\n"
                        + "[10:00:02] [main/INFO]: sodium 0.5.8\n");
        writeText(new File(instance, "crash-reports/crash-2024-05-01_10.00.00-client.txt"),
                "---- Minecraft Crash Report ----\n"
                        + "Description: Ticking entity\n"
                        + "Mod File: /mods/crasher.jar\n"
                        + "Mod ID: crasher\n"
                        + "Caused by: java.lang.NullPointerException\n"
                        + "Suspect: crasher\n");

        Map<String, String> before = snapshot(instance);
        List<ModLogTriage.Entry> entries = ModLogTriage.analyze(instance, game, null);
        check(entries.size() == 4, "分析出 4 个模组");
        String summary = ModLogTriage.summary(entries);
        check(summary.contains("崩溃嫌疑 1") && summary.contains("日志识别 1")
                && summary.contains("已识别 2"), "归类统计正确：" + summary);
        int moved = ModLogTriage.organize(entries, mods, null);
        check(moved == 1, "只移动崩溃嫌疑（moved=" + moved + "）");
        check(new File(mods, ModLogTriage.SUSPECT_DIR + "/crasher.jar").isFile(), "crasher 进 _崩溃嫌疑");
        check(new File(mods, "mystery.jar").isFile(), "日志可识别的 mystery 留在 mods/");
        check(new File(mods, "sodium-0.5.8.jar").isFile() && new File(mods, "ok-mod.jar").isFile(),
                "正常模组不动");
        assertNoDataLoss("S5 归类", before, instance);
        check(new File(instance, "saves/我的世界/level.dat").isFile()
                && new File(instance, "options.txt").isFile(), "存档 / 配置零改动");
        int again = ModLogTriage.organize(ModLogTriage.analyze(instance, game, null), mods, null);
        check(again == 0, "二次归类幂等");
    }

    private static void s6() throws Exception {
        File dir = new File(root, "s6");
        File a = new File(dir, "a.jar");
        write(a, 1024, 90);
        FileOps.setHardlink(false);
        File b = new File(dir, "b.jar");
        FileOps.place(a, b);
        writeText(b, "changed");
        check(a.length() == 1024 && !"changed".equals(readText(a)),
                "默认复制：改副本不影响原文件（玩家最怕的串改）");
        assertNoDataLoss("S6 复制", snapshot(dir), dir);
        FileOps.setHardlink(true);
        File c = new File(dir, "c.jar");
        FileOps.place(a, c);
        writeText(c, "linked");
        check("linked".equals(readText(a)), "实验室开关打开后才是硬链接");
        FileOps.setHardlink(false);
        check(!FileOps.isHardlink(), "开关可关回");
    }

    private static void s7() throws Exception {
        File target = new File(com.forgottenmelody.mc.Paths.instances(), "pack");
        write(new File(target, "mods/keep-me.jar"), 512, 91);
        write(new File(target, "mods/need-me.jar"), 512, 92);
        write(new File(target, "saves/我的世界/level.dat"), 4096, 20);
        File sibling = new File(com.forgottenmelody.mc.Paths.instances(), "pack-old");
        write(new File(sibling, "mods/need-me.jar"), 512, 92);
        write(new File(sibling, "mods/keep-me.jar"), 512, 93);
        write(new File(sibling, "saves/旧存档/level.dat"), 1024, 94);

        new File(target, "mods/need-me.jar").delete();
        List<BulkDownload.Item> items = new ArrayList<BulkDownload.Item>();
        items.add(new BulkDownload.Item("http://127.0.0.1:1/never",
                new File(target, "mods/need-me.jar"), 512,
                Digest.sha1(new File(sibling, "mods/need-me.jar"))));
        items.add(new BulkDownload.Item("http://127.0.0.1:1/never",
                new File(target, "mods/keep-me.jar"), 512,
                Digest.sha1(new File(sibling, "mods/keep-me.jar"))));
        int reused = InstanceScanner.reuseInto(items, null);
        check(reused == 1, "只复用 SHA-1 一致的文件（reused=" + reused + "）");
        check(new File(target, "mods/need-me.jar").isFile(), "缺失文件被补上");
        String keep = Digest.sha1(new File(target, "mods/keep-me.jar"));
        String siblingKeep = Digest.sha1(new File(sibling, "mods/keep-me.jar"));
        check(keep != null && siblingKeep != null && !keep.equals(siblingKeep),
                "内容不同的同名文件没被硬套（keep-me 仍是目标自己的版本）");
        check(new File(target, "saves/我的世界/level.dat").isFile(), "存档不受影响");
    }

    private static void s8(ConfigStore config) throws Exception {
        File game = makePlayedGame("s8");
        File verDir = new File(game, "versions/1.20.1");
        write(new File(verDir, "1.20.1.json"), 1024, 100);
        write(new File(verDir, "1.20.1.jar"), 4096, 101);
        config.setIsolation("full");
        config.save();
        Map<String, String> before = snapshot(game);
        String levelHash = Digest.sha1(new File(game, "saves/我的世界/level.dat"));

        String mapped = new ConfigStore().getInstanceDir("1.20.1");
        for (String mode : new String[]{"off", "version", "full", "off", "full"}) {
            int done = InstanceLayout.organize(game, "1.20.1", mode, mapped, null);
            File active = InstanceLayout.activeDir(game, "1.20.1", mode, mapped);
            boolean inInstance = new File(active, "saves/我的世界/level.dat").isFile();
            boolean atRoot = new File(game, "saves/我的世界/level.dat").isFile();
            check(inInstance || atRoot, "切到 " + mode + " 后存档仍可访问（整理 " + done + " 项）");
            assertNoDataLoss("S8 " + mode, before, game);
        }
        File level = new File(game, "saves/我的世界/level.dat");
        if (!level.isFile()) {
            level = new File(InstanceLayout.activeDir(game, "1.20.1", "full", mapped),
                    "saves/我的世界/level.dat");
        }
        check(level.isFile() && levelHash != null && levelHash.equals(Digest.sha1(level)),
                "存档 level.dat 内容全程未变");
        check(new File(verDir, "1.20.1.json").isFile(), "版本 JSON 全程未移动");
    }

    private static void s9() throws Exception {
        File game = makePlayedGame("s9");
        File prism = new File(System.getProperty("user.home"),
                ".local/share/PrismLauncher/instances/Pack");
        write(new File(prism, "instance.cfg"), 32, 110);
        write(new File(prism, "mmc-pack.json"), 64, 111);
        write(new File(prism, ".minecraft/mods/x.jar"), 256, 112);
        Map<String, String> beforeGame = snapshot(game);
        Map<String, String> beforePrism = snapshot(prism);
        java.util.List<InstanceScanner.Found> found = InstanceScanner.scan(8000L, null);
        check(found.size() >= 2, "扫描出实例（" + found.size() + " 个）");
        boolean prismFound = false;
        for (InstanceScanner.Found item : found) {
            if (item.dir.getAbsolutePath().equals(prism.getAbsolutePath() + "/.minecraft")
                    || item.dir.getAbsolutePath().equals(prism.getAbsolutePath())) {
                prismFound = true;
            }
        }
        check(prismFound, "Prism 实例被识别（含 .minecraft 子目录）");
        check(sameMap(beforeGame, snapshot(game)) && sameMap(beforePrism, snapshot(prism)),
                "扫描过程不修改任何文件");
        int indexed = InstanceScanner.indexedMods();
        check(indexed > 0, "模组索引建立（" + indexed + " 项）");
        check(sameMap(beforeGame, snapshot(game)), "建索引后文件依然未变");
    }

    // ---------------------------------------------------------------- 工具

    private static void assertNoDataLoss(String tag, Map<String, String> before, File dir) {
        Map<String, String> after = snapshotAll(dir);
        Map<String, Integer> need = new LinkedHashMap<String, Integer>();
        for (String hash : before.values()) {
            Integer c = need.get(hash);
            need.put(hash, c == null ? 1 : c + 1);
        }
        for (Map.Entry<String, Integer> entry : need.entrySet()) {
            int count = 0;
            for (String hash : after.values()) {
                if (hash.equals(entry.getKey())) {
                    count++;
                }
            }
            if (count < entry.getValue()) {
                StringBuilder paths = new StringBuilder();
                for (Map.Entry<String, String> b : before.entrySet()) {
                    if (b.getValue().equals(entry.getKey())) {
                        paths.append(b.getKey()).append(' ');
                    }
                }
                check(false, tag + "：内容丢失 " + entry.getKey().substring(0, 8)
                        + "（原 " + entry.getValue() + " 份，现 " + count + " 份）：" + paths);
                return;
            }
        }
        check(true, tag + "：原有 " + before.size() + " 个文件内容全部存留");
    }

    private static String sameAs(File file, int seed) throws Exception {
        int size = (int) file.length();
        byte[] expected = new byte[size];
        for (int i = 0; i < size; i++) {
            expected[i] = (byte) ((seed * 31 + i) & 0xFF);
        }
        return java.util.Arrays.equals(expected, Files.readAllBytes(file.toPath())) ? "same" : "diff";
    }

    /** 快照：游戏目录 + 启动器自己的 instances 目录（重命名会把数据搬过去）。 */
    private static Map<String, String> snapshot(File... dirs) {
        Map<String, String> map = new LinkedHashMap<String, String>();
        for (File dir : dirs) {
            if (dir != null && dir.isDirectory()) {
                collect(dir, dir, map);
            }
        }
        return map;
    }

    private static Map<String, String> snapshotAll(File game) {
        return snapshot(game, com.forgottenmelody.mc.Paths.instances());
    }

    private static void collect(File base, File dir, Map<String, String> map) {
        File[] children = dir.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            if (child.isDirectory()) {
                collect(base, child, map);
            } else {
                String hash = Digest.sha1(child);
                if (hash != null) {
                    map.put(child.getAbsolutePath().substring(base.getAbsolutePath().length() + 1), hash);
                }
            }
        }
    }

    /** 找出第一个「内容被改动/删除」的路径，用于失败时定位。 */
    private static String firstDifference(Map<String, String> before, Map<String, String> after) {
        for (Map.Entry<String, String> entry : before.entrySet()) {
            String other = after.get(entry.getKey());
            if (other == null) {
                return entry.getKey() + " (消失)";
            }
            if (!other.equals(entry.getValue())) {
                return entry.getKey() + " (内容变化)";
            }
        }
        return null;
    }

    private static boolean sameMap(Map<String, String> a, Map<String, String> b) {
        for (Map.Entry<String, String> entry : a.entrySet()) {
            String other = b.get(entry.getKey());
            if (other == null || !other.equals(entry.getValue())) {
                return false;
            }
        }
        return true;
    }

    /** 安静的安装日志回调。 */
    private static final Modpack.Listener QUIET = new Modpack.Listener() {
        public void onLog(String line) {
        }

        public void onStatus(String status) {
        }

        public void onProgress(long done, long total) {
        }
    };

    // ------------------------------------------------- S10 / S11：整合包安装与修复

    /** 沙盘游戏目录：真实 libraries/assets 用符号链接，版本目录复制，再叠加玩家数据。 */
    private static File makePlayedWithMinecraft(String name) throws Exception {
        File game = makePlayedGame(name);
        File real = new File(System.getProperty("user.home"), ".minecraft");
        if (!real.isDirectory()) {
            real = new File("/home/yvwenjiang/.minecraft");
        }
        for (String shared : new String[]{"libraries", "assets"}) {
            File source = new File(real, shared);
            File target = new File(game, shared);
            if (source.isDirectory() && !target.exists()) {
                try {
                    Files.createSymbolicLink(target.toPath(), source.toPath());
                } catch (Exception e) {
                    // 符号链接不可用时跳过（prepare 会重新下载，测试会慢一些）
                }
            }
        }
        for (String ver : new String[]{"1.20.1", "1.20.1-forge-47.4.10"}) {
            File source = new File(new File(real, "versions"), ver);
            if (source.isDirectory()) {
                copyTree(source, new File(new File(game, "versions"), ver));
            }
        }
        return game;
    }

    private static void copyTree(File from, File to) throws Exception {
        if (from.isDirectory()) {
            File[] children = from.listFiles();
            if (children != null) {
                for (File child : children) {
                    copyTree(child, new File(to, child.getName()));
                }
            }
            return;
        }
        if (!from.isFile()) {
            return;
        }
        File parent = to.getParentFile();
        if (parent != null) {
            parent.mkdirs();
        }
        Files.copy(from.toPath(), to.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }

    /** 造一个 Modrinth 整合包（60 个文件 + overrides），文件由本地 HTTP 服务提供。 */
    private static File buildMrpack(int port, int fileCount, File work) throws Exception {
        return buildMrpack(port, fileCount, work, "Complex Safety Pack", "complex-pack.mrpack");
    }

    private static File buildMrpack(int port, int fileCount, File work, String packName,
                                    String fileName) throws Exception {
        File packDir = new File(work, "pack-src");
        StringBuilder files = new StringBuilder();
        for (int i = 0; i < fileCount; i++) {
            String name = "mod-" + i + ".jar";
            File body = new File(packDir, name);
            write(body, 1024 + i * 17, 200 + i);
            String hash = Digest.sha1(body);
            files.append(i == 0 ? "" : ",").append("{\"path\":\"mods/").append(name)
                    .append("\",\"hashes\":{\"sha1\":\"").append(hash)
                    .append("\"},\"downloads\":[\"http://127.0.0.1:").append(port).append("/")
                    .append(name).append("\"],\"fileSize\":").append(body.length()).append('}');
        }
        File pack = new File(work, fileName);
        java.util.zip.ZipOutputStream out = new java.util.zip.ZipOutputStream(
                Files.newOutputStream(pack.toPath()));
        try {
            out.putNextEntry(new java.util.zip.ZipEntry("modrinth.index.json"));
            out.write(("{\"formatVersion\":1,\"game\":\"minecraft\",\"versionId\":\"1.0.0\","
                    + "\"name\":\"" + packName + "\",\"files\":[" + files + "],"
                    + "\"dependencies\":{\"minecraft\":\"1.20.1\",\"forge\":\"47.4.10\"}}")
                    .getBytes("UTF-8"));
            out.closeEntry();
            out.putNextEntry(new java.util.zip.ZipEntry("overrides/config/pack-config.toml"));
            out.write("[pack]\nname=\"complex\"\n".getBytes("UTF-8"));
            out.closeEntry();
            out.putNextEntry(new java.util.zip.ZipEntry(
                    "overrides/config/模组 配置/中文配置.toml"));
            out.write("[zh]\nvalue=1\n".getBytes("UTF-8"));
            out.closeEntry();
            out.putNextEntry(new java.util.zip.ZipEntry("overrides/resourcepacks/pack-rp.zip"));
            out.write(new byte[2048]);
            out.closeEntry();
            out.putNextEntry(new java.util.zip.ZipEntry("overrides/saves/测试存档/level.dat"));
            out.write(new byte[4096]);
            out.closeEntry();
            out.putNextEntry(new java.util.zip.ZipEntry("overrides/options.txt"));
            out.write("lang:zh_CN\n".getBytes("UTF-8"));
            out.closeEntry();
        } finally {
            out.close();
        }
        return pack;
    }

    private static com.sun.net.httpserver.HttpServer startServer(File dir) throws Exception {
        com.sun.net.httpserver.HttpServer server = com.sun.net.httpserver.HttpServer.create(
                new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            File file = new File(dir, exchange.getRequestURI().getPath().substring(1));
            if (!file.isFile()) {
                exchange.sendResponseHeaders(404, -1);
                exchange.close();
                return;
            }
            byte[] data = Files.readAllBytes(file.toPath());
            exchange.sendResponseHeaders(200, data.length);
            exchange.getResponseBody().write(data);
            exchange.close();
        });
        server.setExecutor(java.util.concurrent.Executors.newFixedThreadPool(4));
        server.start();
        return server;
    }

    private static void s10(ConfigStore config) throws Exception {
        File game = makePlayedWithMinecraft("s10");
        File work = new File(root, "s10-pack");
        work.mkdirs();
        File serveDir = new File(work, "pack-src");
        int[] portBox = {0};
        com.sun.net.httpserver.HttpServer server = null;
        Map<String, String> before = snapshot(game);
        try {
            // 先占位一个服务根目录，拿到端口后再生成真正的文件与 index
            serveDir.mkdirs();
            server = com.sun.net.httpserver.HttpServer.create(
                    new java.net.InetSocketAddress("127.0.0.1", 0), 0);
            final File serve = serveDir;
            server.createContext("/", exchange -> {
                File file = new File(serve, exchange.getRequestURI().getPath().substring(1));
                if (!file.isFile()) {
                    exchange.sendResponseHeaders(404, -1);
                    exchange.close();
                    return;
                }
                byte[] data = Files.readAllBytes(file.toPath());
                exchange.sendResponseHeaders(200, data.length);
                exchange.getResponseBody().write(data);
                exchange.close();
            });
            server.setExecutor(java.util.concurrent.Executors.newFixedThreadPool(8));
            server.start();
            int port = server.getAddress().getPort();
            File pack = buildMrpack(port, 60, work);
            Modpack.Result result = Modpack.install(pack, game, "", 4,
                    com.forgottenmelody.mc.DownloadSources.OFFICIAL, QUIET, null);
            check(result != null && result.instanceDir != null && result.instanceDir.isDirectory(),
                    "整合包装到独立实例：" + (result == null ? "null" : result.packId));
            int mods = result == null ? 0 : new File(result.instanceDir, "mods").list().length;
            check(mods == 60, "60 个模组全部就位（实际 " + mods + "）");
            check(new File(result.instanceDir, "config/模组 配置/中文配置.toml").isFile(),
                    "overrides 里的中文/空格路径配置被正确解压");
            check(new File(result.instanceDir, "saves/测试存档/level.dat").isFile(),
                    "overrides 里的存档被解压到实例");
            InstallRecord record = InstallRecord.read(game, result.packId);
            check(record != null && record.damaged(result.instanceDir).isEmpty(),
                    "安装记录完整、damaged=0");
            String diff = firstDifference(playerData(before), playerData(snapshot(game)));
            check(diff == null, "玩家原有的 mods / saves / options / 资源包一个字节都没变"
                    + (diff == null ? "" : "（变了：" + diff + "）"));
            check(new File(game, "saves/我的世界/level.dat").isFile()
                    && "same".equals(sameAs(new File(game, "saves/我的世界/level.dat"), 20)),
                    "玩家自己的存档内容未变");

            // 已完整安装过再装一次：必须是一份**新的、独立的副本**（不共享、不链接）
            Map<String, String> afterFirst = snapshot(result.instanceDir);
            Modpack.Result second = Modpack.install(pack, game, "", 4,
                    com.forgottenmelody.mc.DownloadSources.OFFICIAL, QUIET, null);
            check(!second.packId.equals(result.packId),
                    "相同版本再装一次是新的实例（" + result.packId + " → " + second.packId + "）");
            check(sameMap(afterFirst, snapshot(result.instanceDir)),
                    "旧实例的文件一个都没被改动");
            int secondMods = new File(second.instanceDir, "mods").list().length;
            check(secondMods == 60, "新实例是完整副本（" + secondMods + " 个模组）");
            check(!samePath(result.instanceDir, second.instanceDir),
                    "两个实例是不同的目录");
            check(stillCopied(new File(second.instanceDir, "mods"),
                            new File(result.instanceDir, "mods")),
                    "新实例的模组是独立副本（不是硬链接/符号链接）");
        } finally {
            if (server != null) {
                server.stop(0);
            }
        }
    }

    private static void s11(ConfigStore config) throws Exception {
        File game = makePlayedWithMinecraft("s11");
        File work = new File(root, "s11-pack");
        work.mkdirs();
        File serveDir = new File(work, "pack-src");
        serveDir.mkdirs();
        com.sun.net.httpserver.HttpServer server = null;
        try {
            server = startServer(serveDir);
            int port = server.getAddress().getPort();
            File pack = buildMrpack(port, 12, work, "Repair Safety Pack", "repair-pack.mrpack");
            Modpack.Result result = Modpack.install(pack, game, "", 4,
                    com.forgottenmelody.mc.DownloadSources.OFFICIAL, QUIET, null);
            InstallRecord record = InstallRecord.read(game, result.packId);
            check(record != null && !record.files.isEmpty(), "安装记录里有逐文件 SHA-1");
            Map<String, String> gameBefore = snapshot(game);
            Map<String, String> instanceBefore = snapshot(result.instanceDir);

            // 破坏：删 3 个模组 + 改坏 1 个配置（模拟磁盘/杀毒软件搞坏文件）
            List<String> removed = new ArrayList<String>();
            int count = 0;
            for (InstallRecord.Entry entry : record.files) {
                if (entry.path.startsWith("mods/") && count < 3) {
                    new File(result.instanceDir, entry.path).delete();
                    removed.add(entry.path);
                    count++;
                }
            }
            writeText(new File(result.instanceDir, "config/pack-config.toml"), "corrupted");
            check(!record.damaged(result.instanceDir).isEmpty(), "损坏能被检测出来（"
                    + record.damaged(result.instanceDir).size() + " 个）");

            com.forgottenmelody.mc.MinecraftLauncher.Config cfg =
                    new com.forgottenmelody.mc.MinecraftLauncher.Config();
            cfg.gameDir = game;
            cfg.versionId = result.packId;
            cfg.instanceDir = result.instanceDir;
            cfg.source = com.forgottenmelody.mc.DownloadSources.OFFICIAL;
            cfg.segments = 4;
            final StringBuilder log = new StringBuilder();
            com.forgottenmelody.mc.AutoRepair.Report report = com.forgottenmelody.mc.AutoRepair.run(
                    cfg, config, result.packId, new com.forgottenmelody.mc.AutoRepair.Listener() {
                        public void onStatus(String text) {
                        }

                        public void onProgress(long done, long total) {
                        }

                        public void onLog(String line) {
                            log.append(line).append('\n');
                        }
                    }, null);
            System.out.println("---- 修复日志 ----");
            for (String line : log.toString().split("\n")) {
                if (line.contains("整合包") || line.contains("损坏") || line.contains("恢复")
                        || line.contains("下载") || line.contains("记录") || line.contains("缺")) {
                    System.out.println("  | " + line);
                }
            }
            System.out.println("  report: " + report.summary());
            System.out.println("  steps:\n" + report.text());
            for (InstallRecord.Entry entry : InstallRecord.read(game, result.packId)
                    .damaged(result.instanceDir)) {
                System.out.println("  damaged: " + entry.path + " url=" + entry.url);
            }
            InstallRecord after = InstallRecord.read(game, result.packId);
            check(after != null && after.damaged(result.instanceDir).isEmpty(),
                    "修复后 damaged=0");
            boolean restored = true;
            for (String path : removed) {
                if (!new File(result.instanceDir, path).isFile()) {
                    restored = false;
                }
            }
            check(restored, "被删掉的 " + removed.size() + " 个模组都补回来了");
            check("same".equals(sameAs(new File(game, "saves/我的世界/level.dat"), 20)),
                    "修复过程没动玩家存档");
            check(sameMap(instanceBefore.keySet().stream().collect(
                            java.util.stream.Collectors.toMap(k -> k, instanceBefore::get, (a, b) -> b,
                                    LinkedHashMap::new)).entrySet().stream()
                            .filter(e -> e.getKey().startsWith("saves/"))
                            .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey,
                                    Map.Entry::getValue, (a, b) -> b, LinkedHashMap::new)),
                    filtered(snapshot(result.instanceDir), "saves/")),
                    "实例内 overrides 存档修复后依然一致");
            check(sameMap(filtered(gameBefore, "saves/"), filtered(snapshot(game), "saves/")),
                    "游戏根目录存档修复后依然一致");
        } finally {
            if (server != null) {
                server.stop(0);
            }
        }
    }

    /** 只保留「玩家数据」路径（版本/加载器元数据由启动器自己维护，不算玩家数据）。 */
    private static Map<String, String> playerData(Map<String, String> map) {
        Map<String, String> out = new LinkedHashMap<String, String>();
        String[] prefixes = {"mods/", "config/", "saves/", "resourcepacks/", "shaderpacks/",
                "defaultconfigs/", "screenshots/", "options.txt", "servers.dat", "datapacks/"};
        for (Map.Entry<String, String> entry : map.entrySet()) {
            for (String prefix : prefixes) {
                if (entry.getKey().startsWith(prefix)) {
                    out.put(entry.getKey(), entry.getValue());
                    break;
                }
            }
        }
        return out;
    }

    /** S13：共享 mods 里有多个 MC 版本的模组，开隔离后各回各家。 */
    private static void s13(ConfigStore config) throws Exception {
        File game = makePlayedGame("s13");
        for (String v : new String[]{"1.20.1", "1.20.1-forge-47.4.10", "1.19.2"}) {
            write(new File(new File(game, "versions/" + v), v + ".json"), 64, 120);
        }
        File mods = new File(game, "mods");
        makeModJar(new File(mods, "fabric-1201.jar"), "fabric.mod.json",
                "{\"id\":\"foo\",\"depends\":{\"minecraft\":\"1.20.1\"}}");
        makeModJar(new File(mods, "forge-1201.jar"), "META-INF/mods.toml",
                "[[dependencies.foo]]\nmodId=\"minecraft\"\nversionRange=\"[1.20.1,1.21)\"\n");
        makeModJar(new File(mods, "by-name-1.19.2-x.jar"), "readme.txt", "no meta");
        makeModJar(new File(mods, "mystery.jar"), "readme.txt", "nothing");
        Map<String, String> before = snapshotAll(game);
        System.out.println("  分流计划：" + ModSorter.summary(ModSorter.plan(game, mods)));
        int organized = InstanceLayout.organize(game, "1.20.1", "full", "", true, null);
        // 1.20.1 可能被重命名过（S2 写过 [instance] 映射），所以按实际实例目录断言
        File v1201 = ModSorter.targetDir(game, "1.20.1");
        File vForge = ModSorter.targetDir(game, "1.20.1-forge-47.4.10");
        File v1192 = ModSorter.targetDir(game, "1.19.2");
        // 只装了一个加载器版本（forge）时，loader 不匹配的 1.20.1 模组跟随它（Forge+Connector 场景）
        check(new File(vForge, "mods/fabric-1201.jar").isFile()
                        || new File(v1201, "mods/fabric-1201.jar").isFile(),
                "fabric 1.20.1 模组进了 1.20.1 的某个实例（" + vForge.getName() + "）");
        check(new File(vForge, "mods/forge-1201.jar").isFile(),
                "forge 1.20.1 模组进 forge 版本");
        check(new File(v1192, "mods/by-name-1.19.2-x.jar").isFile(),
                "文件名带 1.19.2 的模组进 1.19.2");
        check(new File(mods, "mystery.jar").isFile()
                        || new File(v1201, "mods/mystery.jar").isFile(),
                "无法判断的模组没有被乱搬（留在共享目录或当前实例）");
        assertNoDataLoss("S13 分流", before, game);
        check(new File(game, "versions/1.20.1/saves/我的世界/level.dat").isFile()
                || new File(game, "saves/我的世界/level.dat").isFile(), "存档仍可访问");
    }

    /** S14：模组隔离模式默认复制存档；只有实验室开关才建链接。 */
    private static void s14(ConfigStore config) throws Exception {
        File game = makePlayedGame("s14");
        write(new File(new File(game, "versions/1.20.1"), "1.20.1.json"), 64, 121);
        FileOps.setHardlink(false);
        File instance = Isolation.resolve(game, "1.20.1", "", "version");
        File localSaves = new File(instance, "saves/我的世界/level.dat");
        check(localSaves.isFile(), "模组隔离模式把存档复制进实例");
        check(!isLink(new File(instance, "saves")), "默认不是符号链接/目录联接");
        check("same".equals(sameAs(localSaves, 20)), "复制出来的存档内容一致");
        check(new File(game, "saves/我的世界/level.dat").isFile(), "原存档还在");
        assertNoDataLoss("S14 复制存档", snapshot(game), game);

        // 实验室开关打开后才会用链接
        File game2 = makePlayedGame("s14-link");
        write(new File(new File(game2, "versions/1.20.1"), "1.20.1.json"), 64, 122);
        FileOps.setHardlink(true);
        File instance2 = Isolation.resolve(game2, "1.20.1", "", "version");
        check(isLink(new File(instance2, "saves")), "实验室开关打开后才建立目录链接");
        FileOps.setHardlink(false);
    }

    private static boolean isLink(File file) {
        try {
            return Files.isSymbolicLink(file.toPath())
                    || Files.readAttributes(file.toPath(), java.nio.file.attribute.BasicFileAttributes.class)
                    .isOther();
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean samePath(File a, File b) {
        try {
            return a.getCanonicalPath().equals(b.getCanonicalPath());
        } catch (Exception e) {
            return a.getAbsolutePath().equals(b.getAbsolutePath());
        }
    }

    /** 两个目录里的同名文件是否是独立副本（不是硬链接/符号链接）。 */
    private static boolean stillCopied(File modsA, File modsB) {
        File[] files = modsA.listFiles();
        if (files == null || files.length == 0) {
            return false;
        }
        for (File file : files) {
            File other = new File(modsB, file.getName());
            if (!other.isFile()) {
                continue;
            }
            try {
                Object a = Files.getAttribute(file.toPath(), "unix:nlink");
                Object b = Files.getAttribute(other.toPath(), "unix:nlink");
                if (a != null && b != null && !String.valueOf(a).equals(String.valueOf(b))) {
                    return false;
                }
                if (String.valueOf(a).equals("1") && String.valueOf(b).equals("1")) {
                    return true;
                }
            } catch (Exception e) {
                return !isLink(file);
            }
        }
        return !isLink(files[0]);
    }

    /** 造一个带指定元数据条目的模组 jar。 */
    private static void makeModJar(File jar, String entry, String content) throws Exception {
        File parent = jar.getParentFile();
        if (parent != null) {
            parent.mkdirs();
        }
        java.util.zip.ZipOutputStream out = new java.util.zip.ZipOutputStream(
                Files.newOutputStream(jar.toPath()));
        try {
            out.putNextEntry(new java.util.zip.ZipEntry(entry));
            out.write(content.getBytes("UTF-8"));
            out.closeEntry();
            out.putNextEntry(new java.util.zip.ZipEntry("data.bin"));
            out.write(new byte[256]);
            out.closeEntry();
        } finally {
            out.close();
        }
    }

    /** S12：真实 129 文件 Forge 整合包，验证「玩家数据零改动 + 可修复」。 */
    private static void s12(ConfigStore config) throws Exception {
        File pack = null;
        File cacheDir = new File(System.getProperty("user.home"),
                ".forgotten-melody/cache/packs");
        File real = new File("/home/yvwenjiang/.forgotten-melody/cache/packs");
        for (File dir : new File[]{cacheDir, real}) {
            File[] files = dir.listFiles();
            if (files == null) {
                continue;
            }
            for (File file : files) {
                if (file.getName().contains("zombie-invade") && file.getName().endsWith(".mrpack")) {
                    pack = file;
                }
            }
        }
        if (pack == null) {
            System.out.println("  跳过：本机没有 zombie-invade 整合包缓存");
            return;
        }
        File game = makePlayedWithMinecraft("s12");
        Map<String, String> before = playerData(snapshot(game));
        System.out.println("  使用真实整合包：" + pack.getName() + "（" + (pack.length() / 1024 / 1024) + " MB）");
        Modpack.Result result = null;
        try {
            result = Modpack.install(pack, game, "", 4,
                    com.forgottenmelody.mc.DownloadSources.OFFICIAL, new Modpack.Listener() {
                        public void onLog(String line) {
                        }

                        public void onStatus(String status) {
                            System.out.println("    · " + status);
                        }

                        public void onProgress(long done, long total) {
                        }
                    }, null);
        } catch (Exception e) {
            System.out.println("  安装未完成（网络原因）：" + e.getMessage());
        }
        check(firstDifference(before, playerData(snapshot(game))) == null,
                "真实整合包安装过程没有改动玩家的 mods / saves / options / 资源包");
        check(noPartFiles(game), "安装结束（成功或失败）都没有残留 .part 临时文件");
        if (result != null && result.instanceDir != null) {
            int mods = new File(result.instanceDir, "mods").list().length;
            check(mods >= 100, "真实整合包模组数量合理（" + mods + " 个）");
            InstallRecord record = InstallRecord.read(game, result.packId);
            check(record != null && record.damaged(result.instanceDir).isEmpty(),
                    "真实整合包安装记录完好 damaged=0");
            // 破坏 5 个模组，走修复
            List<String> removed = new ArrayList<String>();
            int count = 0;
            for (InstallRecord.Entry entry : record.files) {
                if (entry.path.startsWith("mods/") && count < 5) {
                    new File(result.instanceDir, entry.path).delete();
                    removed.add(entry.path);
                    count++;
                }
            }
            com.forgottenmelody.mc.MinecraftLauncher.Config cfg =
                    new com.forgottenmelody.mc.MinecraftLauncher.Config();
            cfg.gameDir = game;
            cfg.versionId = result.packId;
            cfg.instanceDir = result.instanceDir;
            cfg.source = com.forgottenmelody.mc.DownloadSources.OFFICIAL;
            cfg.segments = 4;
            com.forgottenmelody.mc.AutoRepair.run(cfg, config, result.packId,
                    new com.forgottenmelody.mc.AutoRepair.Listener() {
                        public void onStatus(String text) {
                        }

                        public void onProgress(long done, long total) {
                        }

                        public void onLog(String line) {
                        }
                    }, null);
            InstallRecord after = InstallRecord.read(game, result.packId);
            check(after != null && after.damaged(result.instanceDir).isEmpty(),
                    "真实整合包修复后 damaged=0");
            boolean restored = true;
            for (String path : removed) {
                if (!new File(result.instanceDir, path).isFile()) {
                    restored = false;
                    System.out.println("    未恢复：" + path);
                }
            }
            check(restored, "真实整合包删掉的模组全部恢复");
            check(firstDifference(before, playerData(snapshot(game))) == null,
                    "修复后玩家数据依然零改动");
        }
    }

    private static boolean noPartFiles(File dir) {
        File[] children = dir.listFiles();
        if (children == null) {
            return true;
        }
        for (File child : children) {
            if (child.isDirectory()) {
                if (!child.getName().equals("libraries") && !child.getName().equals("assets")
                        && !noPartFiles(child)) {
                    return false;
                }
            } else if (child.getName().endsWith(".part")) {
                System.out.println("    残留临时文件：" + child.getAbsolutePath());
                return false;
            }
        }
        return true;
    }

    private static Map<String, String> filtered(Map<String, String> map, String prefix) {
        Map<String, String> out = new LinkedHashMap<String, String>();
        for (Map.Entry<String, String> entry : map.entrySet()) {
            if (entry.getKey().startsWith(prefix)) {
                out.put(entry.getKey(), entry.getValue());
            }
        }
        return out;
    }

    /** 生成一个内容合法的模组 jar（带 fabric.mod.json，能被识别）。 */
    private static void makeJar(File jar, String id) throws Exception {
        File parent = jar.getParentFile();
        if (parent != null) {
            parent.mkdirs();
        }
        java.util.zip.ZipOutputStream out = new java.util.zip.ZipOutputStream(
                Files.newOutputStream(jar.toPath()));
        try {
            out.putNextEntry(new java.util.zip.ZipEntry("fabric.mod.json"));
            out.write(("{\"id\":\"" + id + "\",\"name\":\"" + id
                    + "\",\"version\":\"1.0.0\"}").getBytes("UTF-8"));
            out.closeEntry();
            out.putNextEntry(new java.util.zip.ZipEntry("data.bin"));
            out.write(new byte[512]);
            out.closeEntry();
        } finally {
            out.close();
        }
    }

    private static void write(File file, int size, int seed) throws Exception {
        File parent = file.getParentFile();
        if (parent != null) {
            parent.mkdirs();
        }
        byte[] data = new byte[size];
        for (int i = 0; i < size; i++) {
            data[i] = (byte) ((seed * 31 + i) & 0xFF);
        }
        Files.write(file.toPath(), data);
    }

    private static void writeText(File file, String text) throws Exception {
        File parent = file.getParentFile();
        if (parent != null) {
            parent.mkdirs();
        }
        Files.write(file.toPath(), text.getBytes("UTF-8"));
    }

    private static String readText(File file) {
        try {
            return new String(Files.readAllBytes(file.toPath()), "UTF-8");
        } catch (Exception e) {
            return "";
        }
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
