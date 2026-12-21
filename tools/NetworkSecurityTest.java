/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import com.forgottenmelody.auth.AccountStore;
import com.forgottenmelody.download.HttpUtil;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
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
        microsoftRefreshTokenPersistence();
        diagnosticSecretsAreRedacted();
        digestAlgorithms();
        httpRangeResume();
        diagnosticArchiveIsRedacted();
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

    // ------------------------------------------------------------ 4. OAuth refresh token

    private static void microsoftRefreshTokenPersistence() throws Exception {
        Path dir = Files.createTempDirectory("fm-oauth");
        String home = System.getProperty("user.home");
        try {
            System.setProperty("user.home", dir.toString());
            AccountStore store = new AccountStore();
            com.forgottenmelody.auth.AuthResult result =
                    com.forgottenmelody.auth.AuthResult.empty("OAuthPlayer");
            result.microsoftRefreshToken = "oauth-refresh-secret";
            result.clientId = "client-guid";
            com.forgottenmelody.auth.Account microsoft =
                    com.forgottenmelody.auth.Account.microsoft(result);
            store.add(microsoft);
            com.forgottenmelody.auth.Account offline =
                    com.forgottenmelody.auth.Account.offline("OfflinePlayer");
            store.add(offline);

            AccountStore loaded = new AccountStore();
            com.forgottenmelody.auth.Account loadedMicrosoft = null;
            com.forgottenmelody.auth.Account loadedOffline = null;
            for (com.forgottenmelody.auth.Account account : loaded.all()) {
                if (account.type == com.forgottenmelody.auth.Account.Type.MICROSOFT) loadedMicrosoft = account;
                if (account.type == com.forgottenmelody.auth.Account.Type.OFFLINE) loadedOffline = account;
            }
            check(loadedMicrosoft != null
                            && "oauth-refresh-secret".equals(loadedMicrosoft.microsoftRefreshToken),
                    "微软 refresh token 在账号文件中持久化并可读取");
            check(loadedOffline != null && loadedOffline.microsoftRefreshToken.isEmpty(),
                    "离线账号不继承微软 refresh token");
            check(loadedMicrosoft != null && "oauth-refresh-secret".equals(
                            loadedMicrosoft.toAuthResult().microsoftRefreshToken),
                    "微软令牌随账号刷新结果回传");
            java.util.Map<String, Object> publicAccount =
                    com.forgottenmelody.api.Facade.accountJson(loadedMicrosoft);
            check(!publicAccount.containsKey("token") && !publicAccount.containsKey("refreshToken")
                            && !publicAccount.containsKey("microsoftRefreshToken"),
                    "账号展示 JSON 不暴露访问令牌或刷新令牌");
            try (java.util.stream.Stream<Path> paths = Files.list(
                    dir.resolve(".forgotten-melody"))) {
                check(!paths.anyMatch(p -> p.getFileName().toString().contains("private-tmp")),
                        "私密原子写入完成后不遗留临时文件");
            }
            if (Files.getFileStore(dir).supportsFileAttributeView("posix")) {
                check(Files.getPosixFilePermissions(dir.resolve(".forgotten-melody/accounts.json"))
                                .equals(java.util.EnumSet.of(PosixFilePermission.OWNER_READ,
                                        PosixFilePermission.OWNER_WRITE)),
                        "账号文件权限严格为 0600");
                check(Files.getPosixFilePermissions(dir.resolve(".forgotten-melody"))
                                .equals(java.util.EnumSet.of(PosixFilePermission.OWNER_READ,
                                        PosixFilePermission.OWNER_WRITE,
                                        PosixFilePermission.OWNER_EXECUTE)),
                        "账号目录权限严格为 0700");
            }
        } finally {
            System.setProperty("user.home", home);
            deleteTree(dir);
        }
    }

    // ------------------------------------------------------------ 5. diagnostic redaction

    private static void diagnosticSecretsAreRedacted() {
        String raw = "Authorization: Bearer abcdefghijklmnop\nrefresh_token=refresh-secret-value\n"
                + "--accessToken command-secret-value";
        String safe = com.forgottenmelody.util.LogSanitizer.sanitize(raw);
        check(!safe.contains("abcdefghijklmnop") && !safe.contains("refresh-secret-value")
                        && !safe.contains("command-secret-value"),
                "日志脱敏器移除 Bearer、OAuth 字段和启动参数凭据");
        String digest = com.forgottenmelody.mc.LogAnalyzer.digest(
                "java.lang.IllegalStateException: refresh_token=refresh-secret-value");
        check(!digest.contains("refresh-secret-value") && digest.contains("[REDACTED]"),
                "诊断摘要先脱敏再分析");
    }

    // ------------------------------------------------------------ 6. digest algorithms

    private static void digestAlgorithms() throws Exception {
        Path file = Files.createTempFile("fm-digest", ".bin");
        try {
            Files.write(file, "abc".getBytes(StandardCharsets.UTF_8));
            File target = file.toFile();
            check("a9993e364706816aba3e25717850c26c9cd0d89d".equals(
                            com.forgottenmelody.util.Digest.sha1(target)),
                    "SHA-1 校验结果正确");
            check("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad".equals(
                            com.forgottenmelody.util.Digest.sha256(target)),
                    "SHA-256 校验结果正确");
            check(com.forgottenmelody.util.Digest.sha256Matches(target,
                            "BA7816BF8F01CFEA414140DE5DAE2223B00361A396177A9CB410FF61F20015AD"),
                    "SHA-256 大小写不敏感匹配");
        } finally {
            Files.deleteIfExists(file);
        }
    }

    // ------------------------------------------------------------ 7. HTTP Range resume

    private static void httpRangeResume() throws Exception {
        final byte[] full = "abcdefghij".getBytes(StandardCharsets.UTF_8);
        final ServerSocket server = new ServerSocket(0, 1,
                java.net.InetAddress.getByName("127.0.0.1"));
        final String[] range = {""};
        Thread worker = new Thread(new Runnable() {
            @Override public void run() {
                try (Socket socket = server.accept()) {
                    socket.setSoTimeout(3000);
                    java.io.BufferedReader reader = new java.io.BufferedReader(
                            new java.io.InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
                    StringBuilder request = new StringBuilder();
                    String line;
                    while ((line = reader.readLine()) != null && !line.isEmpty()) {
                        request.append(line).append('\n');
                    }
                    for (String header : request.toString().split("\\r?\\n")) {
                        if (header.toLowerCase(java.util.Locale.ROOT).startsWith("range:")) range[0] = header;
                    }
                    byte[] rest = java.util.Arrays.copyOfRange(full, 3, full.length);
                    OutputStream out = socket.getOutputStream();
                    out.write(("HTTP/1.1 206 Partial Content\r\nContent-Range: bytes 3-9/10\r\n"
                            + "Content-Length: 7\r\nConnection: close\r\n\r\n")
                            .getBytes(StandardCharsets.US_ASCII));
                    out.write(rest);
                    out.flush();
                } catch (Exception ignored) { }
            }
        }, "range-resume-test");
        worker.setDaemon(true);
        worker.start();
        Path dir = Files.createTempDirectory("fm-range");
        try {
            File dest = dir.resolve("payload.bin").toFile();
            Files.write(dir.resolve("payload.bin.part"), "abc".getBytes(StandardCharsets.UTF_8));
            com.forgottenmelody.download.HttpUtil.downloadToFile(
                    "http://127.0.0.1:" + server.getLocalPort() + "/payload", dest, null, null);
            check("range: bytes=3-".equals(range[0].toLowerCase(java.util.Locale.ROOT)),
                    "断点续传从 .part 已有字节位置发起 Range 请求");
            check(java.util.Arrays.equals(full, Files.readAllBytes(dest.toPath())),
                    "Range 响应拼接后完整替换正式文件");
            check(!Files.exists(dir.resolve("payload.bin.part")),
                    "完成后移除断点临时文件");
        } finally {
            server.close();
            deleteTree(dir);
        }
    }

    // ------------------------------------------------------------ 8. diagnostic archive

    private static void diagnosticArchiveIsRedacted() throws Exception {
        Path home = Files.createTempDirectory("fm-diag");
        String oldHome = System.getProperty("user.home");
        String oldMelody = System.getProperty("melody.home");
        try {
            Path root = home.resolve(".forgotten-melody");
            System.setProperty("user.home", home.toString());
            System.setProperty("melody.home", root.toString());
            Path logs = root.resolve("logs");
            Files.createDirectories(logs);
            String launcherLog = "===== 启动 Sun Jan 01 00:00:00 UTC 2025 =====\n"
                    + "java -Dfoo=bar --accessToken launch-secret --refreshToken refresh-secret\n"
                    + "Authorization: Bearer bearer-secret\n"
                    + "password=hunter2\n"
                    + "access_token=access-secret\n"
                    + "Caused by: java.lang.OutOfMemoryError: Java heap space\n"
                    + "===== \u9000\u51fa\u7801 42 =====\n";
            Files.write(logs.resolve("mclauncher-game.log"),
                    launcherLog.getBytes(StandardCharsets.UTF_8));

            Path game = home.resolve("game");
            Path instance = game.resolve("versions/test");
            Files.createDirectories(instance.resolve("logs"));
            Files.createDirectories(instance.resolve("crash-reports"));
            Files.createDirectories(instance.resolve("mods"));
            Files.write(instance.resolve("logs/latest.log"),
                    ("latest log token=latest-secret at " + home + "\n")
                            .getBytes(StandardCharsets.UTF_8));
            Files.write(instance.resolve("crash-reports/crash-test.txt"),
                    ("crash refresh_token=crash-secret at " + instance + "\n")
                            .getBytes(StandardCharsets.UTF_8));
            Files.write(instance.resolve("hs_err_pid123.log"),
                    ("SIGSEGV secret=hs-secret at " + instance + "\n")
                            .getBytes(StandardCharsets.UTF_8));
            Files.write(instance.resolve("mods/example-mod.jar"), new byte[]{1, 2, 3});

            File outDir = home.resolve("diag-out").toFile();
            com.forgottenmelody.mc.DiagnosticArchive.Result result =
                    com.forgottenmelody.mc.DiagnosticArchive.export(
                            outDir, game.toFile(), instance.toFile(), "test", Integer.MIN_VALUE);
            check(result.file.isFile() && result.bytes > 0, "诊断包 ZIP 已生成");

            boolean safeNames = true;
            boolean noSecrets = true;
            boolean noHome = true;
            boolean hasGameLog = false;
            boolean hasLatest = false;
            boolean hasCrash = false;
            boolean hasHsErr = false;
            boolean hasDiagnosis = false;
            String manifestText = "";
            String diagnosisText = "";
            try (ZipFile zip = new ZipFile(result.file)) {
                java.util.Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry entry = entries.nextElement();
                    String name = entry.getName();
                    if (name.contains("..") || name.startsWith("/") || name.contains("\\")) {
                        safeNames = false;
                    }
                    if ("logs/mclauncher-game.log".equals(name)) hasGameLog = true;
                    if ("logs/latest.log".equals(name)) hasLatest = true;
                    if (name.startsWith("logs/crash-reports/")) hasCrash = true;
                    if ("logs/hs_err.log".equals(name)) hasHsErr = true;
                    if ("diagnosis.txt".equals(name)) hasDiagnosis = true;
                    try (InputStream in = zip.getInputStream(entry)) {
                        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
                        byte[] buf = new byte[8192];
                        int n;
                        while ((n = in.read(buf)) > 0) bytes.write(buf, 0, n);
                        String text = new String(bytes.toByteArray(), StandardCharsets.UTF_8);
                        for (String secret : new String[]{"launch-secret", "refresh-secret",
                                "bearer-secret", "hunter2", "access-secret", "latest-secret",
                                "crash-secret", "hs-secret"}) {
                            if (text.contains(secret)) noSecrets = false;
                        }
                        if (text.contains(home.toString())) noHome = false;
                        if ("manifest.json".equals(name)) manifestText = text;
                        if ("diagnosis.txt".equals(name)) diagnosisText = text;
                    }
                }
            }
            check(safeNames, "诊断包条目名无路径穿越");
            check(hasGameLog && hasLatest && hasCrash && hasHsErr && hasDiagnosis,
                    "诊断包包含日志、崩溃报告、hs_err 与诊断报告");
            check(noSecrets, "诊断包已移除令牌、密码与 OAuth 秘密");
            check(noHome, "诊断包已隐藏用户主目录路径");
            check(diagnosisText.contains("42") && diagnosisText.contains("\u5185\u5b58\u4e0d\u8db3"),
                    "诊断报告包含退出码与规则结论");
            java.util.Map<String, Object> manifest = com.forgottenmelody.util.Json.obj(
                    com.forgottenmelody.util.Json.parse(manifestText));
            java.util.Map<String, Object> launch = manifest == null ? null
                    : com.forgottenmelody.util.Json.obj(manifest.get("launch"));
            java.util.Map<String, Object> inst = manifest == null ? null
                    : com.forgottenmelody.util.Json.obj(manifest.get("instance"));
            check(launch != null && com.forgottenmelody.util.Json.num(launch.get("exitCode"), -1) == 42,
                    "清单记录了显式退出码 42");
            check(inst != null && String.valueOf(inst.get("mods")).contains("example-mod.jar"),
                    "清单记录了实例模组文件名");
        } finally {
            System.setProperty("user.home", oldHome == null ? "" : oldHome);
            if (oldMelody == null) System.clearProperty("melody.home");
            else System.setProperty("melody.home", oldMelody);
            deleteTree(home);
        }
    }

    // ------------------------------------------------------------ 9. zip-slip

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
