/*
 * 忘却的旋律启动器重制版 · 网络安全回归测试 — Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
 * 全文见项目根目录 LICENSE。
 *
 * 这些都是「出事之前看不出问题、出事之后再补就晚了」的项，所以每一条都要能
 * 离线跑、失败会红：
 *
 *   1. 明文 HTTP 一律拒绝，只有回环地址放行；
 *   2. HTTPS → HTTP 的重定向必须被拦下（最常见的一击）；
 *   3. 账号文件（存 accessToken）在磁盘上必须是 0600；
 *   4. 整合包解压不能把文件写到目标目录之外（zip-slip）。
 *
 *   java -cp build/classes:build/classes-test NetworkSecurityTest
 */

import com.forgottenmelody.auth.AccountStore;
import com.forgottenmelody.download.HttpUtil;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

public final class NetworkSecurityTest {

    private static int pass;
    private static int fail;

    public static void main(String[] args) throws Exception {
        System.out.println("== 网络安全与本地秘密 ==");

        schemePolicy();
        redirectPolicy();
        accountFilePermissions();
        zipSlipIsBlocked();

        System.out.println("通过 " + pass + " 项，失败 " + fail + " 项");
        System.exit(fail == 0 ? 0 : 1);
    }

    // ------------------------------------------------------------ 1. 协议策略

    private static void schemePolicy() throws Exception {
        Method allowed = HttpUtil.class.getDeclaredMethod("schemeAllowed", String.class);
        allowed.setAccessible(true);
        check(Boolean.TRUE.equals(allowed.invoke(null, "https://api.modrinth.com/v2/search")),
                "HTTPS 允许");
        check(Boolean.FALSE.equals(allowed.invoke(null, "http://api.modrinth.com/v2/search")),
                "公网 HTTP 拒绝");
        check(Boolean.TRUE.equals(allowed.invoke(null, "http://127.0.0.1:8080/x")),
                "回环 HTTP 放行（本地调试）");
        check(Boolean.TRUE.equals(allowed.invoke(null, "http://localhost/x")),
                "localhost 放行");
        check(Boolean.FALSE.equals(allowed.invoke(null, "ftp://example.com/x")),
                "非 HTTP 协议拒绝");
        check(Boolean.FALSE.equals(allowed.invoke(null, "")), "空地址拒绝");
    }

    // ------------------------------------------------------------ 2. 重定向策略

    private static void redirectPolicy() throws Exception {
        Method resolve = HttpUtil.class.getDeclaredMethod("resolveRedirect", String.class, String.class);
        resolve.setAccessible(true);

        check("https://b.com/y".equals(resolve.invoke(null, "https://a.com/x", "https://b.com/y")),
                "HTTPS → HTTPS 重定向允许（哪怕是别的主机）");

        Object downgrade = resolve.invoke(null, "https://a.com/x", "http://a.com/y");
        check(downgrade == null, "HTTPS → HTTP 降级被拒绝");

        Object publicHttp = resolve.invoke(null, "http://a.com/x", "http://b.com/y");
        check(publicHttp == null, "公网明文重定向被拒绝");

        check("https://a.com/v1/x".equals(resolve.invoke(null, "https://a.com/dir/file", "/v1/x")),
                "相对路径重定向按原协议解析");

        Object local = resolve.invoke(null, "https://a.com/x", "http://127.0.0.1:9000/y");
        // 从 HTTPS 跳到回环明文同样算降级：不因为"本地"就放行
        check(local == null, "HTTPS → 回环 HTTP 也算降级，拒绝");
    }

    // ------------------------------------------------------------ 3. 账号文件权限

    private static void accountFilePermissions() throws Exception {
        Path dir = Files.createTempDirectory("fm-acct");
        String home = System.getProperty("user.home");
        try {
            // AccountStore 走 user.home，测试里临时改掉，避免碰到真实账号
            System.setProperty("user.home", dir.toString());
            AccountStore store = new AccountStore();
            store.save();
            File file = dir.resolve(".forgotten-melody/accounts.json").toFile();
            check(file.isFile(), "账号文件已写入");

            Path path = file.toPath();
            if (!path.getFileSystem().supportedFileAttributeViews().contains("posix")) {
                System.out.println("  --   本机文件系统无 POSIX 权限，跳过权限检查");
                return;
            }
            Set<PosixFilePermission> perms = Files.getPosixFilePermissions(path);
            check(!perms.contains(PosixFilePermission.GROUP_READ)
                            && !perms.contains(PosixFilePermission.OTHERS_READ)
                            && !perms.contains(PosixFilePermission.GROUP_WRITE)
                            && !perms.contains(PosixFilePermission.OTHERS_WRITE),
                    "账号文件不对同机其他用户可读（" + perms + "）");
        } finally {
            System.setProperty("user.home", home);
            deleteTree(dir);
        }
    }

    // ------------------------------------------------------------ 4. zip-slip

    private static void zipSlipIsBlocked() throws Exception {
        Path dir = Files.createTempDirectory("fm-zip");
        try {
            Path zipPath = dir.resolve("evil.zip");
            try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zipPath))) {
                // 正常条目
                out.putNextEntry(new ZipEntry("overrides/mods/ok.txt"));
                out.write("ok".getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
                // 穿越条目
                out.putNextEntry(new ZipEntry("overrides/../../escaped.txt"));
                out.write("bad".getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
                // 绝对路径条目
                out.putNextEntry(new ZipEntry("overrides//tmp/absolute.txt"));
                out.write("bad".getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }

            File dest = dir.resolve("instance").toFile();
            check(dest.mkdirs(), "实例目录已创建");

            Class<?> modpack = Class.forName("com.forgottenmelody.mc.Modpack");
            Class<?> listener = Class.forName("com.forgottenmelody.mc.Modpack$Listener");
            Method extract = modpack.getDeclaredMethod(
                    "extractPrefix", ZipFile.class, String.class, File.class, listener);
            extract.setAccessible(true);
            ZipFile zip = new ZipFile(zipPath.toFile());
            int count;
            try {
                count = ((Integer) extract.invoke(null, zip, "overrides/", dest, null)).intValue();
            } finally {
                zip.close();
            }

            check(new File(dest, "mods/ok.txt").isFile(), "正常条目被解出（" + count + " 个）");
            check(!new File(dir.toFile(), "escaped.txt").exists(), "穿越条目没有写到上级目录");
            check(!new File("/tmp/absolute.txt").exists(), "绝对路径条目没有写到 /tmp");
            check(count == 1, "只解出 1 个合法条目（实际 " + count + "）");
        } finally {
            deleteTree(dir);
        }
    }

    // ------------------------------------------------------------ 工具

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
                            // 临时目录清理失败无所谓
                        }
                    });
        } catch (Exception ignored) {
            // 同上
        }
    }
}
