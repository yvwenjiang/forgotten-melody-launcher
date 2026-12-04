/*
 * 未尽之弦 · 数据目录覆盖 — Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
 * 全文见项目根目录 LICENSE。
 *
 * 测试/多开靠 -Dmelody.home=<目录> 或 FM_HOME 换掉数据根目录。这里验 -D 那条；
 * FM_HOME 只在 -D 没给时才读，逻辑同一行代码，子进程验证不划算。
 */
import com.forgottenmelody.mc.Paths;

public final class PathsTest {

    private static int failed = 0;

    private static void check(boolean ok, String label, String detail) {
        System.out.println((ok ? "  \u2713 " : "  \u2717 ") + label + (ok ? "" : "  ← " + detail));
        if (!ok) {
            failed++;
        }
    }

    public static void main(String[] args) {
        java.io.File temp = new java.io.File("/tmp/melody-home-test");
        deleteTree(temp);

        System.setProperty("melody.home", temp.getAbsolutePath());
        java.io.File root = Paths.root();
        check(root.getAbsolutePath().equals(temp.getAbsolutePath()),
                "-Dmelody.home 生效", root.getAbsolutePath());
        check(root.isDirectory(), "目录被创建出来", root.getPath());

        java.io.File nested = new java.io.File(temp, "cache");
        System.setProperty("melody.home", nested.getAbsolutePath());
        java.io.File second = Paths.root();
        check(second.getAbsolutePath().equals(nested.getAbsolutePath()),
                "换路径后立刻生效（不缓存旧值）", second.getAbsolutePath());
        check(new java.io.File(Paths.logs().getAbsolutePath()).getParentFile()
                        .getAbsolutePath().equals(nested.getAbsolutePath()),
                "子目录跟着根目录走", Paths.logs().getAbsolutePath());

        // 回归：配置与账号必须跟着 melody.home 走。
        // 早先这两个类自己拼 user.home，结果实例/缓存换了目录、配置和账号还在真实目录，
        // 「隔离测试」等于没隔离。
        com.forgottenmelody.config.ConfigStore config = new com.forgottenmelody.config.ConfigStore();
        config.setPluginSystemEnabled(true);
        config.save();
        java.io.File cfg = new java.io.File(nested, "mclauncher.cfg");
        check(cfg.isFile(), "配置文件落在新的数据目录", cfg.getPath());

        com.forgottenmelody.auth.AccountStore accounts = new com.forgottenmelody.auth.AccountStore();
        accounts.add(com.forgottenmelody.auth.Account.offline("Steve"));
        accounts.save();
        java.io.File accountFile = new java.io.File(nested, "accounts.json");
        check(accountFile.isFile(), "账号文件落在新的数据目录", accountFile.getPath());

        System.clearProperty("melody.home");
        java.io.File fallback = Paths.root();
        check(fallback.getAbsolutePath().equals(
                        new java.io.File(System.getProperty("user.home", "."), Paths.DIR_NAME)
                                .getAbsolutePath()),
                "没有覆盖时回到 ~/.forgotten-melody", fallback.getAbsolutePath());

        deleteTree(temp);
        System.out.println(failed == 0 ? "\n结果：全部通过 ✓" : "\n结果：失败 " + failed + " 项");
        System.exit(failed == 0 ? 0 : 1);
    }

    private static void deleteTree(java.io.File file) {
        java.io.File[] children = file.listFiles();
        if (children != null) {
            for (java.io.File child : children) {
                deleteTree(child);
            }
        }
        file.delete();
    }
}
