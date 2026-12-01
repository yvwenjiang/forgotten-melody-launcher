import com.forgottenmelody.util.Json;
import com.forgottenmelody.mc.VersionInfo;
import com.forgottenmelody.auth.AuthResult;
import java.util.*;

public class LauncherTest {
    static int passed = 0;
    static void deleteTree(java.io.File file) {
        java.io.File[] children = file.listFiles();
        if (children != null) {
            for (java.io.File child : children) {
                deleteTree(child);
            }
        }
        file.delete();
    }

    static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAIL: " + msg);
        passed++;
        System.out.println("  OK: " + msg);
    }
    public static void main(String[] args) throws Exception {
        String uni = "\\" + "u4f60" + "\\" + "u597d"; // 字面量 \u4f60\u597d
        Object o = Json.parse("{\"a\":[1,2,3],\"b\":{\"c\":\"hi" + uni + "\"},\"d\":true,\"e\":null,\"f\":1.5}");
        Map<?,?> m = Json.obj(o);
        check(Json.list(m.get("a")).size() == 3, "JSON 数组");
        check("hi\u4f60\u597d".equals(Json.str(Json.obj(m.get("b")).get("c"))), "JSON Unicode 转义");
        check(Json.bool(m.get("d"), false), "JSON 布尔");
        check(m.get("e") == null, "JSON null");
        check(Json.num(m.get("f"), 0) == 1.5, "JSON 数字");

        String legacy = "{\"id\":\"1.8.9\",\"type\":\"release\",\"mainClass\":\"net.minecraft.client.main.Main\"," +
            "\"minecraftArguments\":\"--username ${auth_player_name} --uuid ${auth_uuid}\"," +
            "\"assetIndex\":{\"id\":\"1.8\",\"url\":\"http://x/index.json\",\"sha1\":\"abc\",\"size\":123}," +
            "\"downloads\":{\"client\":{\"url\":\"http://x/1.8.9.jar\",\"sha1\":\"def\",\"size\":456}}," +
            "\"libraries\":[{\"name\":\"org.lwjgl.lwjgl:lwjgl:2.9.1\"}," +
            "{\"name\":\"org.lwjgl.lwjgl:lwjgl:2.9.1\",\"natives\":{\"windows\":\"natives-windows\",\"linux\":\"natives-linux\"}}]}";
        VersionInfo vi = VersionInfo.parse(legacy);
        check("1.8.9".equals(vi.id), "旧版 id");
        check(vi.minecraftArguments.contains("${auth_player_name}"), "旧版参数字符串");
        check(vi.libraries.size() == 2, "旧版库数量");
        check(vi.libraries.get(0).natives.isEmpty(), "普通库无 natives");
        check("natives-linux".equals(vi.libraries.get(1).natives.get("linux")), "natives 分类器");
        check("1.8.9.jar".equals(vi.jarName), "客户端 jar 名");

        String modern = "{\"id\":\"1.20.1\",\"mainClass\":\"net.minecraft.client.main.Main\"," +
            "\"arguments\":{\"game\":[\"--username\",\"${auth_player_name}\"],\"jvm\":[\"-cp\",\"${classpath}\",\"-Djava.library.path=${natives_directory}\"]}," +
            "\"assetIndex\":{\"id\":\"5\",\"url\":\"http://x\",\"sha1\":\"x\",\"size\":1}," +
            "\"downloads\":{\"client\":{\"url\":\"http://x/1.20.1.jar\",\"sha1\":\"x\",\"size\":1}}," +
            "\"libraries\":[{\"name\":\"com.mojang:netty:1.6\",\"downloads\":{\"artifact\":{\"path\":\"com/mojang/netty/1.6/netty-1.6.jar\",\"url\":\"http://x/netty.jar\",\"sha1\":\"x\",\"size\":1}}}]}";
        VersionInfo vi2 = VersionInfo.parse(modern);
        check(vi2.jvmArguments.size() == 3, "新版 jvm 参数");
        check(vi2.gameArguments.size() == 2, "新版 game 参数");
        check("com/mojang/netty/1.6/netty-1.6.jar".equals(vi2.libraries.get(0).artifactPath), "构件 path");

        String forge = "{\"id\":\"1.7.10-Forge10.13.4.1614-1.7.10\",\"mainClass\":\"net.minecraft.launchwrapper.Launch\"," +
            "\"inheritsFrom\":\"1.7.10\",\"jar\":\"1.7.10-Forge10.13.4.1614-1.7.10.jar\"," +
            "\"libraries\":[{\"name\":\"net.minecraftforge:forge:1.7.10-10.13.4.1614-1.7.10\"}]}";
        VersionInfo forgeVi = VersionInfo.parse(forge);
        forgeVi.merge(vi);
        check(forgeVi.libraries.size() == 3, "Forge 合并库数量");
        check(forgeVi.libraries.get(0).name.startsWith("net.minecraftforge"), "Forge 库在前");
        check("net.minecraft.launchwrapper.Launch".equals(forgeVi.mainClass), "Forge mainClass 保留");

        Map<String,String> props = new LinkedHashMap<String,String>();
        props.put("textures", "eyJ0ZXh0dXJlcyI6e319");
        AuthResult ar = new AuthResult("tok", "client", "uuid", "Steve", "mojang", props);
        check(ar.userPropertiesJson().contains("textures"), "userProperties JSON");
        check("token:tok:uuid".equals(ar.legacySession()), "旧版会话格式");

        // ---- 更智能的 Java 选择（JavaPlan / JavaMemory） ----
        check(com.forgottenmelody.mc.JavaPlan.loaderJava("1.16.5-forge-36.2.34") == 8,
                "Forge 1.16.5 → Java 8");
        check(com.forgottenmelody.mc.JavaPlan.loaderJava("1.19.2-forge-43.2.0") == 17,
                "Forge 1.19.2 → Java 17");
        check(com.forgottenmelody.mc.JavaPlan.loaderJava("1.20.1-neoforge-47.1.3") == 17,
                "NeoForge 1.20.1 → Java 17");
        check(com.forgottenmelody.mc.JavaPlan.loaderJava("1.21-neoforge-21.0.1") == 21,
                "NeoForge 1.21 → Java 21");
        check(com.forgottenmelody.mc.JavaPlan.loaderJava("fabric-loader-0.15.0-1.20.1") == 0,
                "Fabric 交给版本 JSON 决定");
        check(com.forgottenmelody.mc.JavaPlan.javaFromMetadata(
                "{\"depends\":{\"minecraft\":\"1.20.1\",\"java\":\">=17\"}}") == 17,
                "fabric.mod.json depends.java >=17");
        check(com.forgottenmelody.mc.JavaPlan.javaFromMetadata(
                "{\"quilt_loader\":{\"depends\":{\"java\":\">=21 <23\"}}}") == 21,
                "quilt.mod.json depends.java >=21 <23");
        check(com.forgottenmelody.mc.JavaPlan.javaFromMetadata("{\"depends\":{}}") == 0,
                "没有 java 依赖时返回 0");
        check(com.forgottenmelody.mc.JavaPlan.majorFromRange("17") == 17, "java 范围纯数字");

        // JavaMemory：UnsupportedClassVersionError → 反推 Java 17 并记住
        String home = System.getProperty("user.home");
        java.io.File tmpHome = java.nio.file.Files.createTempDirectory("jm").toFile();
        System.setProperty("user.home", tmpHome.getAbsolutePath());
        try {
            int learned = com.forgottenmelody.mc.JavaMemory.learnFromLog("1.20.1-Forge",
                    "java.lang.UnsupportedClassVersionError: mod/Foo has been compiled by a more"
                            + " recent version (class file version 61.0)");
            check(learned == 17, "从 class 版本 61 学到 Java 17");
            check(com.forgottenmelody.mc.JavaMemory.learnedRequired("1.20.1-Forge") == 17,
                    "经验库记录了学到的主版本");
            check(com.forgottenmelody.mc.JavaMemory.learnFromLog("x", "OutOfMemoryError") == 0,
                    "无关日志不误判");
            com.forgottenmelody.mc.JavaMemory.recordGood("1.20.1-Forge", "C:/jdk17/bin/java.exe");
            check("C:/jdk17/bin/java.exe".equals(
                    com.forgottenmelody.mc.JavaMemory.lastGood("1.20.1-Forge")), "记录可用的 Java");
            check("C:/jdk17/bin/java.exe".equals(
                    com.forgottenmelody.mc.JavaMemory.lastGood("1.20.1-Forge-2")),
                    "重复安装副本共享经验");
            com.forgottenmelody.mc.JavaMemory.forget("1.20.1-Forge");
            check(com.forgottenmelody.mc.JavaMemory.learnedRequired("1.20.1-Forge") == 0,
                    "forget 清除经验");
        } finally {
            System.setProperty("user.home", home);
        }

        // ---- 启动脚本生成（引号 / 换行 / pathing jar） ----
        check("\"a b\"".equals(com.forgottenmelody.mc.LaunchScript.quoteWin("a b")),
                "Windows 参数含空格加引号");
        check("50%%".equals(com.forgottenmelody.mc.LaunchScript.quoteWin("50%")),
                "Windows 百分号转义");
        check("abc".equals(com.forgottenmelody.mc.LaunchScript.quoteWin("abc")),
                "Windows 简单参数不加引号");
        check("'a b'".equals(com.forgottenmelody.mc.LaunchScript.quoteUnix("a b")),
                "Unix 参数含空格加单引号");
        check("'a'\\''b'".equals(com.forgottenmelody.mc.LaunchScript.quoteUnix("a'b")),
                "Unix 单引号转义");
        check("-Xmx1G".equals(com.forgottenmelody.mc.LaunchScript.quoteUnix("-Xmx1G")),
                "Unix 普通参数原样");
        java.io.File jar = com.forgottenmelody.mc.LaunchScript.writePathingJar(
                "/tmp/a.jar" + java.io.File.pathSeparator + "/tmp/b c.jar", "test");
        check(jar.isFile() && jar.length() > 0, "pathing jar 生成");
        java.util.jar.JarFile jf = new java.util.jar.JarFile(jar);
        String cp = jf.getManifest().getMainAttributes().getValue("Class-Path");
        jf.close();
        check(cp != null && cp.contains("a.jar") && cp.contains("b%20c.jar"),
                "pathing jar 的 Class-Path 含 URL 转义");
        jar.delete();

        // ---- 启动脚本：长类路径自动 pathing jar + 平台特性 ----
        java.util.List<String> cmd = new ArrayList<String>();
        cmd.add("/usr/lib/jvm/jdk17/bin/java");
        cmd.add("-Xmx4096M");
        cmd.add("-cp");
        StringBuilder longCp = new StringBuilder();
        for (int i = 0; i < 300; i++) {
            if (i > 0) {
                longCp.append(java.io.File.pathSeparator);
            }
            longCp.append("/tmp/libs/very-long-library-name-").append(i).append(".jar");
        }
        cmd.add(longCp.toString());
        cmd.add("net.minecraft.client.main.Main");
        cmd.add("--username");
        cmd.add("Steve Jobs");
        cmd.add("--gameDir");
        cmd.add("/tmp/mc 中文");
        Class<?> preparedClass = Class.forName("com.forgottenmelody.mc.MinecraftLauncher$Prepared");
        java.lang.reflect.Constructor<?> ctor = preparedClass.getDeclaredConstructors()[0];
        ctor.setAccessible(true);
        Object prepared = ctor.newInstance("1.20.1", cmd, new java.io.File("/tmp/n"),
                new java.io.File("/tmp/a"));
        com.forgottenmelody.mc.MinecraftLauncher.Config cfg = new com.forgottenmelody.mc.MinecraftLauncher.Config();
        cfg.versionId = "1.20.1";
        cfg.memoryMB = 4096;
        com.forgottenmelody.mc.LaunchScript.Result win = com.forgottenmelody.mc.LaunchScript.compose(
                (com.forgottenmelody.mc.MinecraftLauncher.Prepared) (Object) prepared, cfg,
                com.forgottenmelody.mc.LaunchScript.Kind.WINDOWS);
        check(win.pathingJar != null && win.pathingJar.isFile(),
                "超长类路径生成 pathing jar");
        check(win.text.startsWith("@echo off\r\n"), "bat 以 @echo off 开头");
        check(win.text.contains("chcp 65001"), "bat 设置 UTF-8 代码页");
        check(win.text.contains("%JAVA%"), "bat 通过 %JAVA% 调用 Java");
        check(win.text.contains("\"Steve Jobs\""), "bat 给含空格参数加引号");
        check(!win.text.replace("\r\n", "").contains("\n"), "bat 只有 CRLF 换行");
        check(win.text.contains("--gameDir") && win.text.contains("/tmp/mc 中文"),
                "bat 保留中文路径参数");
        win.pathingJar.delete();
        com.forgottenmelody.mc.LaunchScript.Result unix = com.forgottenmelody.mc.LaunchScript.compose(
                (com.forgottenmelody.mc.MinecraftLauncher.Prepared) (Object) prepared, cfg,
                com.forgottenmelody.mc.LaunchScript.Kind.UNIX);
        check(unix.text.startsWith("#!/usr/bin/env bash\n"), "sh 以 shebang 开头");
        check(!unix.text.contains("\r"), "sh 不含 CR（否则 bash 报错）");
        check(unix.text.contains("exec \"$JAVA\""), "sh 用 exec \"$JAVA\"");
        check(unix.text.contains("JAVA_HOME"), "sh 支持 JAVA_HOME 回退");
        check(unix.pathingJar == null, "Unix 不需要 pathing jar");

        // ---- 版本类型 / 愚人节 / 远古版 ----
        check(com.forgottenmelody.mc.VersionManifest.isAprilFools("15w14a"), "15w14a 是愚人节版");
        check(com.forgottenmelody.mc.VersionManifest.isAprilFools("24w14potato"), "24w14potato 是愚人节版");
        check(!com.forgottenmelody.mc.VersionManifest.isAprilFools("1.20.1"), "正式版不是愚人节版");
        check("远古版".equals(com.forgottenmelody.mc.VersionManifest.kindLabel("b1.7.3", "old_beta")),
                "old_beta 归类为远古版");
        check("愚人节".equals(com.forgottenmelody.mc.VersionManifest.kindLabel("15w14a", "snapshot")),
                "愚人节快照单独归类");
        check("快照".equals(com.forgottenmelody.mc.VersionManifest.kindLabel("25w01a", "snapshot")),
                "普通快照归类");

        // ---- GTNH 等大型整合包的推荐参数 ----
        com.forgottenmelody.mc.PackTuning.Recommendation gtnh =
                com.forgottenmelody.mc.PackTuning.match("GT-New-Horizons-2.6.0", "GTNH");
        check(gtnh != null && gtnh.memoryMb >= 4096, "GTNH 推荐内存 >= 4G");
        check(gtnh != null && gtnh.jvmArgs.contains("UseG1GC"), "GTNH 推荐 G1GC");
        check(com.forgottenmelody.mc.PackTuning.match("atm10", "All the Mods 10") != null,
                "All the Mods 有推荐");
        check(com.forgottenmelody.mc.PackTuning.match("whatever", "Some Pack") == null,
                "未知整合包不瞎写参数");
        String tuneHome = System.getProperty("user.home");
        java.io.File tuneDir = java.nio.file.Files.createTempDirectory("tune").toFile();
        System.setProperty("user.home", tuneDir.getAbsolutePath());
        try {
            com.forgottenmelody.config.ConfigStore cfgStore =
                    new com.forgottenmelody.config.ConfigStore();
            cfgStore.setMemoryMb(1024);
            java.util.List<String> notes = com.forgottenmelody.mc.PackTuning.apply(
                    cfgStore, "gtnh-1", "GT-New-Horizons", "GTNH");
            check(cfgStore.getMemoryMb() >= 4096, "应用推荐后内存被提升");
            check(cfgStore.getInstanceJvmArgs("gtnh-1").contains("UseG1GC"), "推荐 JVM 参数落盘");
            check(!notes.isEmpty(), "推荐会返回说明文字");
        } finally {
            System.setProperty("user.home", tuneHome);
        }

        // ---- 自定义加载器（Cleanroom / LiteLoader / RFB） ----
        check(com.forgottenmelody.mc.Compatibility.baseVersion("1.7.10-Cleanroom-0.2.4")
                .equals("1.7.10"), "Cleanroom 版本原始版本号解析");
        check(com.forgottenmelody.mc.JavaPlan.loaderJava("1.7.10-Cleanroom-0.2.4") == 8,
                "Cleanroom 需要 Java 8");
        check(com.forgottenmelody.mc.JavaPlan.loaderJava("1.7.10-LiteLoader1.12.2") == 8,
                "LiteLoader 需要 Java 8");

        // ---- 镜像池与自动切换 ----
        java.util.List<String> forgeCands = com.forgottenmelody.mc.Mirrors.forgeInstallerCandidates(
                "1.8.9", "11.15.1.2318", com.forgottenmelody.mc.DownloadSources.OFFICIAL);
        boolean hasLegacyCoord = false;
        boolean hasModernCoord = false;
        boolean hasBmcl = false;
        for (String u : forgeCands) {
            if (u.contains("forge/1.8.9-11.15.1.2318-1.8.9/forge-1.8.9-11.15.1.2318-1.8.9-installer.jar")) {
                hasLegacyCoord = true;
            }
            if (u.contains("forge/1.8.9-11.15.1.2318/forge-1.8.9-11.15.1.2318-installer.jar")) {
                hasModernCoord = true;
            }
            if (u.startsWith("https://bmclapi2.bangbang93.com/")) {
                hasBmcl = true;
            }
        }
        check(hasLegacyCoord, "Forge 旧版坐标 <mc>-<loader>-<mc> 在候选里");
        check(hasModernCoord, "Forge 现代坐标 <mc>-<loader> 也在候选里");
        check(hasBmcl, "Forge 安装器候选包含 BMCLAPI 镜像");
        check(forgeCands.size() >= 5, "Forge 安装器至少 5 个候选（官方/镜像/旧版入口）");

        java.util.List<String> libCands = com.forgottenmelody.mc.Mirrors.candidates(
                "https://libraries.minecraft.net/com/google/guava/guava/17.0/guava-17.0.jar");
        check(libCands.get(0).startsWith("https://libraries.minecraft.net/"), "默认官方优先");
        boolean hasCentral = false;
        for (String u : libCands) {
            if (u.startsWith("https://repo1.maven.org/maven2/")) {
                hasCentral = true;
            }
        }
        check(hasCentral, "Mojang libraries 兜底包含 Maven Central");
        // 429 之后该镜像应排到后面
        com.forgottenmelody.mc.Mirrors.recordFailure(
                "https://bmclapi2.bangbang93.com/maven/a.jar", "HTTP 429：限流");
        java.util.List<String> after = com.forgottenmelody.mc.Mirrors.candidates(
                "https://libraries.minecraft.net/com/google/guava/guava/17.0/guava-17.0.jar");
        int bmclIndex = -1;
        for (int i = 0; i < after.size(); i++) {
            if (after.get(i).startsWith("https://bmclapi2.bangbang93.com/")) {
                bmclIndex = i;
            }
        }
        check(bmclIndex < 0 || bmclIndex == after.size() - 1, "429 后镜像被降级到最后");
        check(com.forgottenmelody.mc.Mirrors.describe().contains("COOLDOWN"), "健康度记录可见");

        // ---- 依赖解析：Forge / NeoForge 的 mods.toml 必须能读出自身 ID ----
        java.io.File tmpMods = java.nio.file.Files.createTempDirectory("dep").toFile();
        java.io.File forgeJar = new java.io.File(tmpMods, "forge-mod.jar");
        try (java.util.zip.ZipOutputStream z = new java.util.zip.ZipOutputStream(
                new java.io.FileOutputStream(forgeJar))) {
            z.putNextEntry(new java.util.zip.ZipEntry("META-INF/mods.toml"));
            z.write(("modLoader=\"javafml\"\nloaderVersion=\"[47,)\"\nlicense=\"MIT\"\n"
                    + "[[mods]]\nmodId=\"demo_forge\"\nversion=\"1.0.0\"\n"
                    + "[[dependencies.demo_forge]]\n    modId=\"forge\"\n    mandatory=true\n"
                    + "[[dependencies.demo_forge]]\n    modId=\"curios\"\n    mandatory=true\n")
                    .getBytes("UTF-8"));
            z.closeEntry();
            z.putNextEntry(new java.util.zip.ZipEntry("META-INF/MANIFEST.MF"));
            z.write("Manifest-Version: 1.0\n".getBytes("UTF-8"));
            z.closeEntry();
        }
        com.forgottenmelody.mc.Dependencies.Declared forgeDecl =
                com.forgottenmelody.mc.Dependencies.read(forgeJar);
        check("Forge".equals(forgeDecl.loader), "mods.toml 识别为 Forge");
        check(forgeDecl.provides.contains("demo_forge"),
                "mods.toml 的 [[mods]] modId 计入 provides（关键修复）");
        check(forgeDecl.mods.containsKey("curios"), "mods.toml 依赖列出 curios");
        check(!forgeDecl.mods.containsKey("forge"), "加载器自身依赖被过滤");

        java.io.File neoJar = new java.io.File(tmpMods, "neo-mod.jar");
        try (java.util.zip.ZipOutputStream z = new java.util.zip.ZipOutputStream(
                new java.io.FileOutputStream(neoJar))) {
            z.putNextEntry(new java.util.zip.ZipEntry("META-INF/neoforge.mods.toml"));
            z.write(("modLoader=\"javafml\"\n[[mods]]\nmodId=\"demo_neo\"\nversion=\"1.0\"\n"
                    + "[[dependencies.demo_neo]]\n    modId=\"neoforge\"\n    mandatory=true\n")
                    .getBytes("UTF-8"));
            z.closeEntry();
        }
        com.forgottenmelody.mc.Dependencies.Declared neoDecl =
                com.forgottenmelody.mc.Dependencies.read(neoJar);
        check("NeoForge".equals(neoDecl.loader), "neoforge.mods.toml 识别为 NeoForge");
        check(neoDecl.provides.contains("demo_neo"), "NeoForge 模组 ID 计入 provides");

        // ---- 加载器版本目录探测：三套命名 + 不串版本 ----
        java.io.File vdir = java.nio.file.Files.createTempDirectory("ver").toFile();
        try {
            for (String id : new String[]{"1.7.10-Forge10.13.4.1614-1.7.10",
                    "1.20.1-forge-47.2.0", "neoforge-21.1.80"}) {
                java.io.File d = new java.io.File(new java.io.File(vdir, "versions"), id);
                d.mkdirs();
                java.nio.file.Files.write(new java.io.File(d, id + ".json").toPath(),
                        ("{\"id\":\"" + id + "\",\"inheritsFrom\":\""
                                + (id.startsWith("neoforge") ? "1.21.1" : id.substring(0, id.indexOf('-')))
                                + "\"}").getBytes("UTF-8"));
            }
            java.lang.reflect.Method detect = com.forgottenmelody.mc.ModLoaders.class
                    .getDeclaredMethod("detectInstalledVersion", java.io.File.class,
                            String.class, String.class, String.class);
            detect.setAccessible(true);
            check("1.7.10-Forge10.13.4.1614-1.7.10".equals(detect.invoke(null, vdir, "forge",
                    "1.7.10", "10.13.4.1614")), "旧版 Forge 大写命名能被探测到");
            check("1.20.1-forge-47.2.0".equals(detect.invoke(null, vdir, "forge",
                    "1.20.1", "47.2.0")), "现代 Forge 命名能被探测到");
            check("neoforge-21.1.80".equals(detect.invoke(null, vdir, "neoforge",
                    "1.21.1", "21.1.80")), "NeoForge 命名能被探测到");
            check(detect.invoke(null, vdir, "forge", "1.21.1", "52.0.0") == null,
                    "未安装的 Forge 版本不会误选其它版本");
        } finally {
            // 清理
        }

        // ---- 整合包/加载器版本不拥有自己的客户端 jar（校验必须认继承） ----
        java.io.File chainDir = java.nio.file.Files.createTempDirectory("chain").toFile();
        java.io.File vdir2 = new java.io.File(chainDir, "versions");
        java.io.File vanilla = new java.io.File(vdir2, "1.20.1");
        vanilla.mkdirs();
        byte[] fakeJar = new byte[4096];
        for (int i = 0; i < fakeJar.length; i++) {
            fakeJar[i] = (byte) (i * 31);
        }
        java.nio.file.Files.write(new java.io.File(vanilla, "1.20.1.jar").toPath(), fakeJar);
        String fakeSha = com.forgottenmelody.util.Digest.sha1(new java.io.File(vanilla, "1.20.1.jar"));
        java.nio.file.Files.write(new java.io.File(vanilla, "1.20.1.json").toPath(),
                ("{\"id\":\"1.20.1\",\"type\":\"release\",\"mainClass\":\"a.B\","
                        + "\"downloads\":{\"client\":{\"url\":\"https://x/c.jar\","
                        + "\"sha1\":\"" + fakeSha + "\",\"size\":" + fakeJar.length + "}},"
                        + "\"assetIndex\":{\"id\":\"5\",\"url\":\"https://x\",\"sha1\":\"x\",\"size\":1},"
                        + "\"libraries\":[]}").getBytes("UTF-8"));
        java.io.File forgeVer = new java.io.File(vdir2, "1.20.1-forge-47.4.10");
        forgeVer.mkdirs();
        java.nio.file.Files.write(new java.io.File(forgeVer, "1.20.1-forge-47.4.10.json").toPath(),
                "{\"id\":\"1.20.1-forge-47.4.10\",\"inheritsFrom\":\"1.20.1\",\"type\":\"release\"}"
                        .getBytes("UTF-8"));
        java.io.File pack = new java.io.File(vdir2, "zombie-invade-100-days-2-3-2");
        pack.mkdirs();
        java.nio.file.Files.write(new java.io.File(pack, "zombie-invade-100-days-2-3-2.json").toPath(),
                ("{\"id\":\"zombie-invade-100-days-2-3-2\","
                        + "\"inheritsFrom\":\"1.20.1-forge-47.4.10\",\"type\":\"release\"}")
                        .getBytes("UTF-8"));
        VersionInfo mergedChain = VersionInfo.parse(new String(java.nio.file.Files.readAllBytes(
                new java.io.File(pack, "zombie-invade-100-days-2-3-2.json").toPath()), "UTF-8"));
        mergedChain.merge(VersionInfo.parse(new String(java.nio.file.Files.readAllBytes(
                new java.io.File(forgeVer, "1.20.1-forge-47.4.10.json").toPath()), "UTF-8")));
        mergedChain.merge(VersionInfo.parse(new String(java.nio.file.Files.readAllBytes(
                new java.io.File(vanilla, "1.20.1.json").toPath()), "UTF-8")));
        check("1.20.1.jar".equals(mergedChain.jarName),
                "继承客户端时 jar 名字跟随父版本（不是 <子id>.jar）");
        com.forgottenmelody.mc.VersionIntegrity.Report chainReport =
                com.forgottenmelody.mc.VersionIntegrity.check(chainDir,
                        "zombie-invade-100-days-2-3-2", false, null);
        boolean clientJarFalsePositive = false;
        for (com.forgottenmelody.mc.VersionIntegrity.Problem p : chainReport.problems) {
            if ("客户端 jar".equals(p.kind)) {
                clientJarFalsePositive = true;
            }
        }
        check(!clientJarFalsePositive,
                "整合包 → Forge → 原版 链不误报客户端 jar 缺失");
        java.io.File vanillaJar = new java.io.File(vanilla, "1.20.1.jar");
        vanillaJar.delete();
        com.forgottenmelody.mc.VersionIntegrity.Report brokenChain =
                com.forgottenmelody.mc.VersionIntegrity.check(chainDir,
                        "zombie-invade-100-days-2-3-2", false, null);
        java.io.File reported = null;
        for (com.forgottenmelody.mc.VersionIntegrity.Problem p : brokenChain.problems) {
            if ("客户端 jar".equals(p.kind)) {
                reported = p.file;
            }
        }
        check(reported != null && reported.getName().equals("1.20.1.jar"),
                "删掉原版 jar 后问题指向原版 jar（而不是整合包目录里的假 jar）");

        // ---- 安装记录（验证文件）：记录装了什么 + 修补时只补坏掉的文件 ----
        java.io.File recHome = System.getProperty("user.home") != null
                ? new java.io.File(System.getProperty("user.home")) : null;
        java.io.File recGame = java.nio.file.Files.createTempDirectory("rec").toFile();
        java.io.File recVer = new java.io.File(new java.io.File(recGame, "versions"),
                "demo-pack-1-0");
        recVer.mkdirs();
        java.io.File packInst = new java.io.File(com.forgottenmelody.mc.Paths.instances(),
                "demo-pack-1-0");
        new java.io.File(packInst, "mods").mkdirs();
        java.io.File modFile = new java.io.File(new java.io.File(packInst, "mods"), "a.jar");
        java.nio.file.Files.write(modFile.toPath(), new byte[]{1, 2, 3, 4});
        com.forgottenmelody.mc.InstallRecord record =
                com.forgottenmelody.mc.InstallRecord.create("demo-pack-1-0", "pack", "1.20.1");
        record.loaderType = "forge";
        record.loaderVersion = "47.2.0";
        record.loaderId = "1.20.1-forge-47.2.0";
        record.packName = "Demo Pack";
        record.packVersion = "1.0";
        record.packSha1 = "abc";
        record.addFile(packInst, modFile, "mods/a.jar");
        check(record.save(recGame), "安装记录写盘成功");
        com.forgottenmelody.mc.InstallRecord loaded =
                com.forgottenmelody.mc.InstallRecord.read(recGame, "demo-pack-1-0");
        check(loaded != null, "安装记录可读回");
        check(loaded != null && "pack".equals(loaded.kind) && "1.20.1".equals(loaded.mc),
                "记录里有安装类型与 MC 版本");
        check(loaded != null && "forge".equals(loaded.loaderType)
                && "47.2.0".equals(loaded.loaderVersion), "记录里有加载器类型与版本");
        check(loaded != null && "mods/a.jar".equals(loaded.files.get(0).path)
                && loaded.files.get(0).sha1 != null && loaded.files.get(0).sha1.length() == 40,
                "记录里有逐文件 SHA-1");
        check(loaded != null && loaded.damaged(packInst).isEmpty(), "完好时 damaged 为空");
        java.nio.file.Files.write(modFile.toPath(), new byte[]{9, 9});
        check(loaded != null && loaded.damaged(packInst).size() == 1, "文件被改坏后能被发现");
        java.io.File cachedPack = new java.io.File(recGame, "demo.mrpack");
        java.nio.file.Files.write(cachedPack.toPath(), "PK\u0003\u0004".getBytes("ISO-8859-1"));
        String cachePath = com.forgottenmelody.mc.InstallRecord.cachePack(cachedPack, "demo-pack-1-0");
        check(cachePath != null && !cachePath.isEmpty() && new java.io.File(cachePath).isFile(),
                "原始整合包会缓存到启动器目录（供离线修补）");

        // ---- 实验开关 & 自动替换下载源 ----
        String expHome = System.getProperty("user.home");
        java.io.File expDir = java.nio.file.Files.createTempDirectory("exp").toFile();
        System.setProperty("user.home", expDir.getAbsolutePath());
        try {
            com.forgottenmelody.config.ConfigStore cfgStore =
                    new com.forgottenmelody.config.ConfigStore();
            check(!cfgStore.getMultiProcess(), "多进程下载默认关闭（需手动开启）");
            check(!cfgStore.getAutoReplaceSource(), "自动替换下载源默认关闭（需手动开启）");
            cfgStore.setMultiProcess(true);
            cfgStore.setAutoReplaceSource(true);
            cfgStore.save();
            com.forgottenmelody.config.ConfigStore reloaded =
                    new com.forgottenmelody.config.ConfigStore();
            check(reloaded.getMultiProcess(), "多进程开关可持久化");
            check(reloaded.getAutoReplaceSource(), "自动替换下载源开关可持久化");
        } finally {
            System.setProperty("user.home", expHome);
        }
        check(com.forgottenmelody.mc.DownloadSources.alternate(
                com.forgottenmelody.mc.DownloadSources.OFFICIAL)
                == com.forgottenmelody.mc.DownloadSources.BMCLAPI, "官方源可自动切到 BMCLAPI");
        check(com.forgottenmelody.mc.DownloadSources.alternate(
                com.forgottenmelody.mc.DownloadSources.BMCLAPI)
                == com.forgottenmelody.mc.DownloadSources.OFFICIAL, "BMCLAPI 可自动切回官方源");

        // ---- 下载进度：不回退、能到 100%（多进程/回退链路的常见 bug） ----
        final java.util.List<Long> seen = new java.util.ArrayList<Long>();
        final java.util.List<Long> totals = new java.util.ArrayList<Long>();
        com.forgottenmelody.mc.BulkDownload.ProgressGate gate =
                new com.forgottenmelody.mc.BulkDownload.ProgressGate(
                        new com.forgottenmelody.download.HttpUtil.ProgressCallback() {
                            @Override
                            public void onProgress(long done, long total) {
                                seen.add(done);
                                totals.add(total);
                            }
                        });
        long[] sequence = {5, 3, 12, 12, 40, 25, 80};
        for (long value : sequence) {
            gate.onProgress(value, 100);
        }
        gate.finish(100);
        boolean monotonic = true;
        long prevValue = -1;
        for (long value : seen) {
            if (value < prevValue) {
                monotonic = false;
            }
            prevValue = value;
        }
        check(monotonic, "进度回调单调不回退");
        check(!seen.isEmpty() && seen.get(seen.size() - 1) == 100,
                "结束时进度一定是满值");
        check(!totals.isEmpty() && totals.get(totals.size() - 1) == 100, "结束时报满总进度");

        // ---- 整合包安装：实例归属 / 去重后缀 ----
        check("zombie-invade-100-days".equals(com.forgottenmelody.mc.Modpack.baseIdOf(
                "zombie-invade-100-days-2-3")), "实例 ID 能剥掉重复安装后缀 -2/-3");
        check("1.20.1-forge-47.4.10".equals(com.forgottenmelody.mc.Modpack.baseIdOf(
                "1.20.1-forge-47.4.10")), "没有后缀时保持原样");

        // ---- 深层实例扫描 + 跨启动器复用 ----
        java.io.File probe = new java.io.File(System.getProperty("java.io.tmpdir"),
                "scan-probe-" + System.nanoTime());
        java.io.File probeMods = new java.io.File(probe, "mods");
        probeMods.mkdirs();
        new java.io.File(probe, "config").mkdirs();
        for (int i = 0; i < 3; i++) {
            java.nio.file.Files.write(new java.io.File(probeMods, "p" + i + ".jar").toPath(),
                    new byte[]{(byte) i, 1, 2, 3});
        }
        com.forgottenmelody.mc.InstanceScanner.Found scanned =
                com.forgottenmelody.mc.InstanceScanner.inspect(probe);
        check(scanned != null && scanned.mods == 3, "能识别「有 mods/config 的游戏目录」实例");
        check(com.forgottenmelody.mc.InstanceScanner.inspect(probeMods) == null,
                "mods 子目录不会被误判为实例");
        java.io.File mergeTarget = new java.io.File(probe, "target");
        new java.io.File(mergeTarget, "mods").mkdirs();
        java.nio.file.Files.write(new java.io.File(mergeTarget, "mods/p0.jar").toPath(),
                "keep".getBytes("UTF-8"));
        int[] merged = com.forgottenmelody.ui.InstanceImportDialog.importInstance(probe, mergeTarget);
        check(merged[0] == 2 && merged[1] == 1 && merged[2] == 0,
                "导入实例：复制缺失文件并跳过已存在（得到 " + merged[0] + "/" + merged[1] + "/" + merged[2] + "）");
        check("keep".equals(new String(java.nio.file.Files.readAllBytes(
                        new java.io.File(mergeTarget, "mods/p0.jar").toPath()), "UTF-8")),
                "导入实例不会覆盖用户已有文件");
        deleteTree(probe);

        // ---- 文件夹整理 / 隔离切换 / 重命名实例 ----
        java.io.File layoutRoot = new java.io.File(System.getProperty("java.io.tmpdir"),
                "layout-probe-" + System.nanoTime());
        java.io.File rootMods = new java.io.File(layoutRoot, "mods");
        rootMods.mkdirs();
        java.nio.file.Files.write(new java.io.File(rootMods, "a.jar").toPath(), new byte[]{1, 2, 3});
        new java.io.File(layoutRoot, "versions/1.20.1").mkdirs();
        java.util.List<com.forgottenmelody.mc.InstanceLayout.Problem> problems =
                com.forgottenmelody.mc.InstanceLayout.analyze(layoutRoot, "1.20.1", "full", "");
        check(problems.size() == 1, "隔离开启但根目录有 mods 时能诊断出来");
        int organized = com.forgottenmelody.mc.InstanceLayout.organize(layoutRoot, "1.20.1", "full", "", null);
        check(organized == 1 && new java.io.File(layoutRoot, "versions/1.20.1/mods/a.jar").isFile()
                        && !rootMods.exists(),
                "整理后 mods 进入实例目录（隔离=完全）");
        int back = com.forgottenmelody.mc.InstanceLayout.organize(layoutRoot, "1.20.1", "off", "", null);
        check(back == 1 && new java.io.File(layoutRoot, "mods/a.jar").isFile(),
                "关闭隔离后再整理，mods 回到游戏根目录");
        check("我的实例 2".equals(com.forgottenmelody.mc.InstanceLayout.sanitize("我的实例 2")),
                "实例名允许中文与空格");
        check(com.forgottenmelody.mc.InstanceLayout.sanitize("a<b>|c").indexOf('<') < 0,
                "实例名会剔除非法字符");
        // 默认复制（不硬链接）
        java.io.File copySrc = new java.io.File(layoutRoot, "src.jar");
        java.io.File copyDst = new java.io.File(layoutRoot, "dst.jar");
        java.nio.file.Files.write(copySrc.toPath(), new byte[]{9, 9, 9, 9});
        com.forgottenmelody.mc.FileOps.setHardlink(false);
        com.forgottenmelody.mc.FileOps.place(copySrc, copyDst);
        Object links = java.nio.file.Files.getAttribute(copySrc.toPath(), "unix:nlink");
        check(copyDst.isFile() && copyDst.length() == 4 && String.valueOf(links).equals("1"),
                "默认是复制文件（不是硬链接）");
        deleteTree(layoutRoot);

        // ---- 打开目录应该打开「当前实例」 ----
        java.io.File openRoot = new java.io.File(System.getProperty("java.io.tmpdir"),
                "opendir-probe-" + System.nanoTime());
        java.io.File fullInstance = com.forgottenmelody.mc.InstanceLayout.activeDir(openRoot,
                "1.20.1", "full", "");
        check(fullInstance.getAbsolutePath().equals(
                        new java.io.File(openRoot, "versions/1.20.1").getAbsolutePath()),
                "完全隔离时「打开目录」指向 versions/<id>");
        java.io.File packInstance = com.forgottenmelody.mc.InstanceLayout.activeDir(openRoot,
                "some-pack", "full", "instances/some-pack");
        check(packInstance.getAbsolutePath().equals(
                        new java.io.File(openRoot, "instances/some-pack").getAbsolutePath()),
                "整合包实例「打开目录」指向它自己的实例目录");
        java.io.File sharedDir = com.forgottenmelody.mc.InstanceLayout.activeDir(openRoot,
                "1.20.1", "off", "");
        check(sharedDir.getAbsolutePath().equals(openRoot.getAbsolutePath()),
                "关闭隔离时「打开目录」指向游戏根目录");
        deleteTree(openRoot);

        // ---- 日志辅助模组归类（实验） ----
        check("create".equals(com.forgottenmelody.mc.ModLogTriage.guessFromFileName(
                        "create-1.20.1-0.5.1.f.jar")),
                "文件名兜底能剥掉 MC 版本与模组版本");
        check("ae2".equals(com.forgottenmelody.mc.ModLogTriage.guessFromFileName(
                        "ae2-15.2.1-forge.jar")),
                "文件名兜底不会把 ae2 里的 2 当版本号");
        java.io.File triageRoot = new java.io.File(System.getProperty("java.io.tmpdir"),
                "triage-probe-" + System.nanoTime());
        java.io.File triageMods = new java.io.File(triageRoot, "mods");
        triageMods.mkdirs();
        new java.io.File(triageRoot, "logs").mkdirs();
        java.nio.file.Files.write(new java.io.File(triageMods, "mystery.jar").toPath(),
                new byte[]{1, 2, 3});
        java.nio.file.Files.write(new java.io.File(triageRoot, "logs/latest.log").toPath(),
                "[main/INFO]: x\n".getBytes("UTF-8"));
        java.util.List<com.forgottenmelody.mc.ModLogTriage.Entry> triage =
                com.forgottenmelody.mc.ModLogTriage.analyze(triageRoot, triageRoot, null);
        check(triage.size() == 1 && triage.get(0).category == com.forgottenmelody.mc.ModLogTriage.UNKNOWN,
                "没有元数据也没有日志线索的 jar 归为「未识别」");
        int triageMoved = com.forgottenmelody.mc.ModLogTriage.organize(triage, triageMods, null);
        check(triageMoved == 1 && new java.io.File(triageMods,
                        com.forgottenmelody.mc.ModLogTriage.UNKNOWN_DIR + "/mystery.jar").isFile(),
                "归类会把未识别 jar 挪进 mods/" + com.forgottenmelody.mc.ModLogTriage.UNKNOWN_DIR);
        deleteTree(triageRoot);

        // ---- 按版本分流模组（实验） ----
        check(com.forgottenmelody.mc.ModSorter.matchesMc("1.20.1-forge-47.4.10", "1.20.1"),
                "1.20.1-forge-47.4.10 属于 1.20.1");
        check(com.forgottenmelody.mc.ModSorter.matchesMc("fabric-loader-0.15.11-1.20.1", "1.20.1"),
                "fabric-loader-…-1.20.1 属于 1.20.1");
        check(!com.forgottenmelody.mc.ModSorter.matchesMc("1.20.10", "1.20.1"),
                "1.20.10 不会被当成 1.20.1");
        check("1.20.1".equals(com.forgottenmelody.mc.ModSorter.versionFromRange("[1.20.1,1.21)")),
                "版本范围 [1.20.1,1.21) 解析为 1.20.1");
        check("1.12.2".equals(com.forgottenmelody.mc.ModSorter.versionFromRange("(1.12.2)")),
                "版本范围 (1.12.2) 解析为 1.12.2");
        check("1.19.2".equals(com.forgottenmelody.mc.ModSorter.guessFromPath("1.19.2/x.jar", "x.jar")),
                "mods/1.19.2/ 子目录能判断版本");
        check("1.20.1".equals(com.forgottenmelody.mc.ModSorter.guessFromPath(
                        "create-1.20.1-0.5.1.f.jar", "create-1.20.1-0.5.1.f.jar")),
                "文件名里的 1.20.1 能判断版本");
        check("1.20.1-forge-47.4.10".equals(com.forgottenmelody.mc.ModSorter.matchVersion(
                        java.util.Arrays.asList("1.20.1", "1.20.1-forge-47.4.10"), "1.20.1", "forge",
                        "x.jar")),
                "forge 模组优先进入 forge 版本");
        check("1.20.1-forge-47.4.10".equals(com.forgottenmelody.mc.ModSorter.matchVersion(
                        java.util.Arrays.asList("1.20.1", "1.20.1-forge-47.4.10"), "1.20.1", "fabric",
                        "x.jar")),
                "没有 fabric 版本、只有一个加载器版本时跟随它（Connector 场景）");
        check("1.20.1".equals(com.forgottenmelody.mc.ModSorter.matchVersion(
                        java.util.Arrays.asList("1.20.1", "1.20.1-forge-47.4.10"), "1.20.1", "",
                        "x.jar")),
                "加载器未知时进入原版 1.20.1");
        // 版本范围解析：不能把补丁级开放下界 / 区间 猜成某个具体版本
        check("1.20.1".equals(com.forgottenmelody.mc.ModSorter.specFromRange("[1.20.1]").version),
                "精确区间 [1.20.1] 解析为 1.20.1");
        check(com.forgottenmelody.mc.ModSorter.specFromRange(">=1.19.3").version.isEmpty(),
                ">=1.19.3（开放上界）不硬猜版本");
        check(com.forgottenmelody.mc.ModSorter.specFromRange(">=1.20").prefix,
                ">=1.20 按 1.20.x 前缀匹配");
        // 文件名：+ 后面的才是 MC 版本；区间/多候选不猜
        check("1.20.1".equals(com.forgottenmelody.mc.ModSorter.guessFromPath(
                        "fabric-api-0.92.12+1.20.1.jar", "fabric-api-0.92.12+1.20.1.jar")),
                "文件名 + 后面的版本是 MC 版本");
        check(com.forgottenmelody.mc.ModSorter.guessFromPath(
                        "IMBlocker-5.4.6-forge+1.17-1.20.4.jar",
                        "IMBlocker-5.4.6-forge+1.17-1.20.4.jar").isEmpty(),
                "文件名里是版本区间时不猜");
        check("1.20.1".equals(com.forgottenmelody.mc.ModSorter.guessFromPath(
                        "TerraBlender-forge-1.20.1-3.0.1.11.jar",
                        "TerraBlender-forge-1.20.1-3.0.1.11.jar")),
                "不会把 3.0.1.11 里的 1.11 当 MC 版本");

        // ---- 本轮 bug 排查的回归检查 ----
        java.io.File cfgDir = new java.io.File(System.getProperty("java.io.tmpdir"),
                "atomic-probe-" + System.nanoTime());
        cfgDir.mkdirs();
        java.io.File cfgFile = new java.io.File(cfgDir, "mclauncher.cfg");
        com.forgottenmelody.util.Text.write(cfgFile, "[a]\nx=1\n");
        com.forgottenmelody.util.Text.write(cfgFile, "[a]\nx=2\n");
        check("[a]\nx=2\n".equals(new String(java.nio.file.Files.readAllBytes(cfgFile.toPath()),
                        "UTF-8")), "配置文件是原子写（覆盖后内容完整）");
        check(!new java.io.File(cfgDir, "mclauncher.cfg.tmp").exists(), "原子写不残留 .tmp");
        // 复制中途失败不会留下 .part / 残缺文件
        java.io.File src = new java.io.File(cfgDir, "src.bin");
        java.nio.file.Files.write(src.toPath(), new byte[]{1, 2, 3, 4});
        java.io.File dst = new java.io.File(cfgDir, "dst.bin");
        com.forgottenmelody.mc.FileOps.copyFile(src, dst);
        check(dst.length() == 4 && !new java.io.File(cfgDir, "dst.bin.part").exists(),
                "复制文件不留 .part 残留");
        deleteTree(cfgDir);
        // 版本列表顺序确定（TreeSet）
        java.io.File vg = new java.io.File(System.getProperty("java.io.tmpdir"),
                "vers-probe-" + System.nanoTime());
        for (String v : new String[]{"1.20.1", "1.12.2", "1.19.2"}) {
            new java.io.File(vg, "versions/" + v).mkdirs();
        }
        java.util.List<String> ids = new java.util.ArrayList<String>(
                com.forgottenmelody.mc.Paths.versionIds(vg));
        check(ids.get(0).equals("1.12.2") && ids.get(2).equals("1.20.1"),
                "版本列表按名字排序（结果稳定）");
        deleteTree(vg);
        // 关闭隔离时不能「重命名实例」把整个游戏目录搬走
        java.io.File offGame = new java.io.File(System.getProperty("java.io.tmpdir"),
                "rename-guard-" + System.nanoTime());
        new java.io.File(offGame, "mods").mkdirs();
        new java.io.File(offGame, "saves").mkdirs();
        java.nio.file.Files.write(new java.io.File(offGame, "options.txt").toPath(),
                "lang:zh_CN".getBytes("UTF-8"));
        com.forgottenmelody.config.ConfigStore offCfg = new com.forgottenmelody.config.ConfigStore();
        offCfg.setIsolation("off");
        java.io.File renameResult = com.forgottenmelody.mc.InstanceLayout.rename(offGame, "1.20.1",
                "危险改名", offCfg, null);
        check(renameResult == null && new java.io.File(offGame, "mods").isDirectory()
                        && new java.io.File(offGame, "saves").isDirectory(),
                "关闭隔离时拒绝重命名实例（不会搬走整个游戏目录）");
        deleteTree(offGame);

        // ---- CurseForge 下载修复（无 Key 也能装 + 版本过滤） ----
        check(com.forgottenmelody.mc.CurseForge.matchesGameVersions(
                        java.util.Arrays.asList((Object) "1.20.1", (Object) "Forge"),
                        "forge", "1.20.1"),
                "CF 文件的 gameVersions 能匹配 1.20.1 / Forge");
        check(!com.forgottenmelody.mc.CurseForge.matchesGameVersions(
                        java.util.Arrays.asList((Object) "1.12.2", (Object) "Forge"),
                        "forge", "1.20.1"),
                "CF 1.12.2 的文件不会被当成 1.20.1（下载错版本的根因）");
        check(!com.forgottenmelody.mc.CurseForge.matchesGameVersions(
                        java.util.Arrays.asList((Object) "1.20.1", (Object) "Fabric"),
                        "forge", "1.20.1"),
                "CF Fabric 文件不会被装进 Forge 版本");
        check(com.forgottenmelody.mc.CurseForge.matchesGameVersions(
                        java.util.Collections.<Object>emptyList(), "forge", "1.20.1"),
                "没有 gameVersions 信息的文件不误杀");
        check("https://mediafilez.forgecdn.net/files/9298/209/jei-1.20.1-forge-15.74.0.229.jar"
                        .equals(com.forgottenmelody.mc.CurseForge.cdnUrl(9298209,
                                "jei-1.20.1-forge-15.74.0.229.jar")),
                "CF CDN 地址规则正确（fileId → a/b/文件名）");
        check("https://edge.forgecdn.net/files/9298/209/x.jar"
                        .equals(com.forgottenmelody.mc.CurseForge.cdnUrlEdge(9298209, "x.jar")),
                "CF 备用 CDN（edge）地址正确");
        check(com.forgottenmelody.mc.CurseForge.looksLikeFileUrl(
                        "https://mediafilez.forgecdn.net/files/1/2/a.jar"),
                "可信下载地址识别：forgecdn 的 jar");
        check(!com.forgottenmelody.mc.CurseForge.looksLikeFileUrl(
                        "https://api.curse.tools/v1/cf/mods/1/files/2"),
                "接口地址不会被当成下载文件（防止缓存里塞坏链接）");

        // ---- 简介格式 / 推荐 / 分页 ----
        String html = "<p>Hello &amp; welcome</p><ul><li>A &#39;b&#39;</li><li>C</li></ul><script>x</script>";
        String cleaned = com.forgottenmelody.mc.TextFormat.clean(html);
        check(cleaned.contains("Hello & welcome") && cleaned.contains("· A 'b'")
                        && !cleaned.contains("<") && !cleaned.contains("script"),
                "HTML 简介：实体 / 列表 / script 都清干净");
        String md = "# T\n\n**Bold** `code`\n\n| a | b |\n|---|---|\n| 1 | 2 |\n\n---";
        String mdText = com.forgottenmelody.mc.TextFormat.clean(md);
        check(mdText.contains("T") && mdText.contains("Bold code") && mdText.contains("1 2")
                        && !mdText.contains("**") && !mdText.contains("|---"),
                "Markdown 简介：标题/强调/表格/分隔线都清干净");
        check(com.forgottenmelody.mc.TextFormat.entities("&#x4e2d;&#25991;").equals("中文"),
                "十六进制与十进制 HTML 实体都能还原");
        check(com.forgottenmelody.mc.Recommendations.slugsFor("shader").contains("bsl-shaders"),
                "光影推荐清单包含 BSL");
        check(!com.forgottenmelody.mc.Recommendations.slugsFor("modpack").isEmpty(),
                "整合包推荐清单非空");
        java.util.List<com.forgottenmelody.mc.Modrinth.Project> curated = new java.util.ArrayList<com.forgottenmelody.mc.Modrinth.Project>();
        com.forgottenmelody.mc.Modrinth.Project p1 = new com.forgottenmelody.mc.Modrinth.Project();
        p1.slug = "sodium";
        p1.source = "modrinth";
        curated.add(p1);
        java.util.List<com.forgottenmelody.mc.Modrinth.Project> live = new java.util.ArrayList<com.forgottenmelody.mc.Modrinth.Project>();
        com.forgottenmelody.mc.Modrinth.Project dup = new com.forgottenmelody.mc.Modrinth.Project();
        dup.slug = "sodium";
        dup.source = "modrinth";
        live.add(dup);
        com.forgottenmelody.mc.Modrinth.Project p2 = new com.forgottenmelody.mc.Modrinth.Project();
        p2.slug = "jei";
        p2.source = "modrinth";
        live.add(p2);
        java.util.List<com.forgottenmelody.mc.Modrinth.Project> recommended =
                com.forgottenmelody.mc.Recommendations.merge(curated, live, 0);
        check(recommended.size() == 2 && recommended.get(0).slug.equals("sodium"),
                "推荐合并：精选在前、按 slug 去重");

        // ---- 翻译切块 / 缓存（修「只翻一半」） ----
        StringBuilder longText = new StringBuilder();
        for (int i = 0; i < 200; i++) {
            longText.append("Sentence ").append(i)
                    .append(" talks about rendering performance and mod compatibility. ");
        }
        java.util.List<String> chunks = com.forgottenmelody.mc.Translator.split(
                longText.toString(), 360, 500);
        StringBuilder joined = new StringBuilder();
        for (String chunk : chunks) {
            joined.append(chunk);
        }
        check(longText.toString().replaceAll("\\s+", "")
                        .equals(joined.toString().replaceAll("\\s+", "")),
                "长简介切块不丢字（" + longText.length() + " 字符 / " + chunks.size() + " 块）");
        check(chunks.size() > 8, "长简介不再被截断成 8 块（" + chunks.size() + " 块）");
        check(com.forgottenmelody.mc.Translator.splitChunk("short text").size() == 1,
                "短文本只有一块");
        java.util.List<String> bullet = com.forgottenmelody.mc.Translator.splitChunk(
                "- one\n- two\n- three");
        check(bullet.size() >= 1 && bullet.get(0).contains("one"),
                "多行文本能被切开且保留内容");
        check(com.forgottenmelody.mc.Translator.isMostlyChinese("这是一个中文简介，不需要翻译。"),
                "中文简介不会被再翻译");
        check(com.forgottenmelody.mc.Translator.toChinese("   ") == null, "空文本不翻译");

        // ---- 翻页状态机（修「翻页只更新一半 / 页 2 又回到页 1」） ----
        com.forgottenmelody.mc.Pager pager = new com.forgottenmelody.mc.Pager(20);
        pager.reset(true);
        check(pager.page() == 0 && pager.offset() == 0 && !pager.canPrev(),
                "翻页初始状态：第 1 页、没有上一页");
        pager.onResult(20);
        check(pager.canNext(), "返回满一页时「下一页」可用");
        int pageAfter = pager.turn(1);
        check(pageAfter == 1 && pager.offset() == 20, "翻到第 2 页，偏移量 20");
        check(pager.isRecommend(), "翻页保持「推荐」模式（不会变成关键词搜索）");
        pager.onResult(5);
        check(!pager.canNext(), "第 2 页不足一页时没有下一页");
        int stayed = pager.turn(1);
        check(stayed == 1, "没有下一页时点「下一页」页码不变");
        pager.reset(false);
        check(pager.page() == 0 && pager.offset() == 0 && !pager.isRecommend(),
                "重新搜索回到第 1 页并切到关键词模式");
        pager.onResult(20);
        pager.turn(1);
        pager.onResult(0);
        check(pager.recoverFromEmpty() && pager.page() == 0,
                "翻到空页会自动退回上一页");
        check(!pager.recoverFromEmpty(), "已经在第 1 页时不会继续退回");
        check(pager.label().equals("第 1 页"), "页码文案正确");

        // ---- CurseForge 通道：MCIM 镜像 + HMCL 公共 Key ----
        java.util.List<String> bases = com.forgottenmelody.mc.CurseForge.bases("");
        check(bases.get(0).contains("api.curseforge.com"),
                "CF 元数据首选官方 API（快且能拿简介）");
        check(bases.contains(com.forgottenmelody.mc.CurseForge.MCIM),
                "CF 通道里包含 MCIM 镜像");
        check(com.forgottenmelody.mc.CurseForge.mcimFileUrl(9749863L, "jei.jar")
                        .equals("https://mod.mcimirror.top/files/9749/863/jei.jar"),
                "MCIM 文件镜像直链格式：/files/<id/1000>/<id%1000>/<名字>");
        java.util.List<String> cand = com.forgottenmelody.mc.CurseForge
                .downloadCandidates(9749863L, "jei.jar", "https://edge.forgecdn.net/files/9749/863/jei.jar");
        check(cand.get(0).startsWith("https://mod.mcimirror.top/files/"),
                "下载源首选 MCIM 镜像（国内直连）");
        check(cand.contains("https://mediafilez.forgecdn.net/files/9749/863/jei.jar"),
                "候选里保留 forgecdn 直链");
        check(com.forgottenmelody.mc.CurseForge.downloadCandidates(9749863L, "jei.jar", null).size() == 3,
                "同名地址自动去重（MCIM + mediafilez + edge）");
        java.util.List<String> legacyUrls = com.forgottenmelody.mc.CurseForge.candidatesForStoredUrl(
                "https://edge.forgecdn.net/files/9749/863/jei.jar");
        check(legacyUrls.contains("https://mod.mcimirror.top/files/9749/863/jei.jar"),
                "老安装记录（edge 地址）修补时自动补 MCIM 镜像");
        check(com.forgottenmelody.mc.CurseForge.effectiveKey("").equals(
                        com.forgottenmelody.mc.CurseForge.HMCL_KEY),
                "未配置时使用内置 HMCL 公共 Key");
        check(com.forgottenmelody.mc.CurseForge.effectiveKey("-").isEmpty(),
                "设置里填「-」可禁用内置 Key");
        check(com.forgottenmelody.mc.CurseForge.effectiveKey("my-key").equals("my-key"),
                "玩家自己的 Key 优先");
        check(!com.forgottenmelody.mc.CurseForge.keyAllowed(
                        com.forgottenmelody.mc.CurseForge.MCIM,
                        com.forgottenmelody.mc.CurseForge.HMCL_KEY),
                "内置 Key 不发给第三方镜像");
        check(com.forgottenmelody.mc.CurseForge.keyAllowed(
                        com.forgottenmelody.mc.CurseForge.API,
                        com.forgottenmelody.mc.CurseForge.HMCL_KEY),
                "内置 Key 只发给官方 API");

        // ---- 附加模块：帧协议 / 能力白名单 / 插件清单 / JSON-RPC 分发 ----
        java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
        com.forgottenmelody.core.Frames.write(buffer, "{\"jsonrpc\":\"2.0\",\"id\":1}");
        String frame = com.forgottenmelody.core.Frames.read(
                new java.io.ByteArrayInputStream(buffer.toByteArray()));
        check(frame != null && frame.contains("jsonrpc"),
                "帧协议：4 字节长度前缀 + JSON 往返一致");
        check(com.forgottenmelody.core.Frames.read(
                        new java.io.ByteArrayInputStream(new byte[0])) == null,
                "帧协议：空流返回 null（插件进程正常退出）");
        java.io.ByteArrayOutputStream huge = new java.io.ByteArrayOutputStream();
        huge.write(0xFF); huge.write(0xFF); huge.write(0xFF); huge.write(0x7F);
        boolean rejected = false;
        try {
            com.forgottenmelody.core.Frames.read(new java.io.ByteArrayInputStream(huge.toByteArray()));
        } catch (java.io.IOException e) {
            rejected = true;
        }
        check(rejected, "帧协议：超过 16 MB 的帧被拒绝");

        java.util.Set<String> caps = new java.util.HashSet<String>();
        caps.add("content.search");
        check(com.forgottenmelody.core.Capabilities.allows(caps, "content.searchMods"),
                "能力白名单：content.search 允许搜索");
        check(!com.forgottenmelody.core.Capabilities.allows(caps, "content.installMod"),
                "能力白名单：未声明 content.install 时禁止安装");
        check(com.forgottenmelody.core.Capabilities.methodsOf("instance.read").contains("instance.scan"),
                "能力白名单：instance.read 含 instance.scan");
        check(com.forgottenmelody.core.Capabilities.expand(caps).contains("content.searchModpacks"),
                "能力白名单：展开后包含同能力的方法");

        check(com.forgottenmelody.plugin.PluginManifest.matches(">=1.0.0 <2.0.0", "1.0.0"),
                "插件清单：区间 >=1.0.0 <2.0.0 接受 1.0.0");
        check(!com.forgottenmelody.plugin.PluginManifest.matches(">=1.0.0 <2.0.0", "2.1.0"),
                "插件清单：2.1.0 不满足区间");
        check(com.forgottenmelody.plugin.PluginManifest.matches("^1.2.0", "1.9.9"),
                "插件清单：^1.2.0 接受 1.9.9");
        check(!com.forgottenmelody.plugin.PluginManifest.matches("^1.2.0", "2.0.0"),
                "插件清单：^1.2.0 拒绝 2.0.0");
        check(com.forgottenmelody.plugin.PluginManifest.matches("~1.2.0", "1.2.7"),
                "插件清单：~1.2.0 接受 1.2.7");
        check(!com.forgottenmelody.plugin.PluginManifest.matches("~1.2.0", "1.3.0"),
                "插件清单：~1.2.0 拒绝 1.3.0");

        check(com.forgottenmelody.core.PluginStore.safe("../../etc/passwd")
                        .indexOf('/') < 0, "插件数据：key 不能跳出数据目录");
        check(com.forgottenmelody.core.PluginStore.safe("settings").equals("settings"),
                "插件数据：正常 key 保持原样");

        com.forgottenmelody.core.Dispatcher dispatcher =
                new com.forgottenmelody.core.Dispatcher("test", caps);
        dispatcher.register("content.searchMods", new com.forgottenmelody.core.Dispatcher.Method() {
            public Object call(java.util.Map<String, Object> params) {
                return params;
            }
        });
        String ok = dispatcher.handle("{\"jsonrpc\":\"2.0\",\"id\":3,"
                + "\"method\":\"content.searchMods\",\"params\":{\"query\":\"jei\"}}");
        check(ok != null && ok.contains("\"id\":3") && ok.contains("jei"),
                "JSON-RPC：调用成功并原样返回 id");
        String denied = dispatcher.handle("{\"jsonrpc\":\"2.0\",\"id\":4,"
                + "\"method\":\"launch.launch\"}");
        check(denied.contains("-32010"), "JSON-RPC：越权调用回 capability_denied");
        String restricted = dispatcher.handle("{\"jsonrpc\":\"2.0\",\"id\":6,"
                + "\"method\":\"nope\"}");
        check(restricted.contains("-32010"), "JSON-RPC：受限会话连未知方法也只回 capability_denied");
        com.forgottenmelody.core.Dispatcher full =
                new com.forgottenmelody.core.Dispatcher("ui", null);
        full.register("core.ping", new com.forgottenmelody.core.Dispatcher.Method() {
            public Object call(java.util.Map<String, Object> params) {
                return java.util.Collections.singletonMap("pong", true);
            }
        });
        String missing = full.handle("{\"jsonrpc\":\"2.0\",\"id\":5,"
                + "\"method\":\"nope\"}");
        check(missing.contains("-32601"), "JSON-RPC：全权会话里未知方法回 method_not_found");
        String notify = dispatcher.handle("{\"jsonrpc\":\"2.0\","
                + "\"method\":\"content.searchMods\"}");
        check(notify == null, "JSON-RPC：通知（无 id）不回响应");

        // ---------------- 报错分析：JvmArgs 清理 + LogAnalyzer 规则 id + 本地 AI 接口

        com.forgottenmelody.mc.JvmArgs.Result r1 = com.forgottenmelody.mc.JvmArgs.sanitize(
                "-javaagent:/nope/agent.jar -XX:+UseG1GC -Xmx4G", "1.7.10");
        check(r1.jvm.contains("-Xmx4G") && !r1.jvm.contains("javaagent"),
                "JvmArgs：丢弃指向不存在文件的 -javaagent");
        check(r1.dropped.size() == 1 && r1.dropped.get(0).contains("没有这个文件"),
                "JvmArgs：只丢缺文件的 -javaagent，不误删玩家手写的 GC 参数");
        check(!r1.describe().isEmpty(), "JvmArgs：丢弃原因可读");
        com.forgottenmelody.mc.JvmArgs.Result r2 = com.forgottenmelody.mc.JvmArgs.sanitize(
                "-Dfml.ignoreInvalidMinecraftCertificates=true -Xmx2G", "1.7.10");
        check(r2.game.contains("ignoreInvalidMinecraftCertificates"),
                "JvmArgs：把 -D 游戏选项从 JVM 参数挪到游戏参数");
        check(!r2.jvm.contains("ignoreInvalidMinecraftCertificates"),
                "JvmArgs：挪走后不再留在 JVM 参数里");
        com.forgottenmelody.mc.JvmArgs.Result r3 = com.forgottenmelody.mc.JvmArgs.sanitize(
                "-XX:+UseG1GC", "1.20.1");
        check(r3.jvm.contains("UseG1GC"), "JvmArgs：新版本保留 G1 参数");

        String crashLog = "Caused by: joptsimple.MissingRequiredOptionException:"
                + " Missing required option(s) ['userProperties']\n"
                + "Exception in thread \"main\" java.lang.OutOfMemoryError: Java heap space";
        java.util.List<com.forgottenmelody.mc.LogAnalyzer.Finding> findings =
                com.forgottenmelody.mc.LogAnalyzer.analyze(crashLog);
        java.util.List<String> diagIds = com.forgottenmelody.mc.LogAnalyzer.hitIds(findings);
        check(diagIds.contains("launch.missing-user-properties"),
                "LogAnalyzer：识别出缺少 --userProperties");
        check(diagIds.contains("jvm.out-of-memory"), "LogAnalyzer：识别出内存不足");
        check(com.forgottenmelody.mc.LogAnalyzer.hit("jvm.out-of-memory", findings),
                "LogAnalyzer：可按 id 查询命中");
        String digest = com.forgottenmelody.mc.LogAnalyzer.digest(crashLog);
        check(digest.contains("MissingRequiredOptionException") && digest.length() < 3000,
                "LogAnalyzer：digest 保留根因且足够短（" + digest.length() + " 字）");

        check(com.forgottenmelody.mc.LogAnalyzer.isLoopback("http://127.0.0.1:11434"),
                "AI：回环地址被接受");
        check(!com.forgottenmelody.mc.LogAnalyzer.isLoopback("http://10.0.0.5:11434"),
                "AI：非回环地址被拒绝");
        check(com.forgottenmelody.mc.LogAnalyzer.analyzeWithAi(null) == null,
                "AI：未配置后端时返回 null（回退规则分析）");
        com.forgottenmelody.mc.LogAnalyzer.Context ctx = com.forgottenmelody.mc.LogAnalyzer
                .aiContext(crashLog, findings, "1.7.10", "Forge", "1.8.0_511");
        String prompt = ctx.toPrompt(com.forgottenmelody.mc.LogAnalyzer.AI_SYSTEM_PROMPT);
        check(prompt.contains("1.7.10") && prompt.contains("MissingRequiredOptionException"),
                "AI：提示词带上版本与根因");
        final boolean[] called = new boolean[1];
        com.forgottenmelody.mc.LogAnalyzer.setAiBackend(
                new com.forgottenmelody.mc.LogAnalyzer.AiBackend() {
                    public String name() { return "test"; }
                    public boolean available() { return true; }
                    public com.forgottenmelody.mc.LogAnalyzer.AiAnswer analyze(
                            com.forgottenmelody.mc.LogAnalyzer.Context c) {
                        called[0] = true;
                        com.forgottenmelody.mc.LogAnalyzer.AiAnswer a =
                                new com.forgottenmelody.mc.LogAnalyzer.AiAnswer();
                        a.summary = "缺少 --userProperties";
                        return a;
                    }
                });
        com.forgottenmelody.mc.LogAnalyzer.AiAnswer answer =
                com.forgottenmelody.mc.LogAnalyzer.analyzeWithAi(ctx);
        check(answer != null && called[0] && "test".equals(answer.backend),
                "AI：后端可用时返回结论并标注后端名");
        check(com.forgottenmelody.mc.LogAnalyzer.formatAi(answer).contains("本地 AI 分析"),
                "AI：结论带「本地 AI 分析」标识");
        ctx.endpoint = "http://8.8.8.8:11434";
        called[0] = false;
        check(com.forgottenmelody.mc.LogAnalyzer.analyzeWithAi(ctx) == null && !called[0],
                "AI：非回环地址根本不会调用后端");
        com.forgottenmelody.mc.LogAnalyzer.setAiBackend(null);

        com.forgottenmelody.config.ConfigStore argConfig =
                new com.forgottenmelody.config.ConfigStore();
        argConfig.setInstanceGameArgs("1.7.10", "-Dfoo=bar");
        check("-Dfoo=bar".equals(argConfig.getInstanceGameArgs("1.7.10"))
                        && "".equals(argConfig.getInstanceGameArgs("1.20.1")),
                "ConfigStore：游戏参数按实例隔离");
        argConfig.setAiEndpoint("http://127.0.0.1:11434");
        argConfig.setAiModel("qwen2.5:7b");
        check("http://127.0.0.1:11434".equals(argConfig.getAiEndpoint())
                        && "qwen2.5:7b".equals(argConfig.getAiModel()),
                "ConfigStore：本地 AI 地址与模型可持久化");

        System.out.println("\n全部通过：" + passed + " 项");
    }
}
