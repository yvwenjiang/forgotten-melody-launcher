/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.mc;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 启动失败 / 崩溃日志分析。
 *
 * <p>把 Minecraft、Forge/NeoForge、Fabric、LWJGL 与 JVM 的常见报错翻译成中文结论 +
 * 可操作建议（多数建议直接对应启动器内已有功能：校验修复、补全依赖、实例设置换 Java）。
 * 只做模式匹配，不上传任何日志。
 */
public final class LogAnalyzer {

    /** 一条分析结论。 */
    public static final class Finding {
        /** 规则标识（{@code launch.missing-user-properties} 之类），供自动修复与 AI 分析对齐。 */
        public final String id;
        public final String title;
        public final String detail;
        public final String suggestion;

        Finding(String id, String title, String detail, String suggestion) {
            this.id = id;
            this.title = title;
            this.detail = detail;
            this.suggestion = suggestion;
        }

        @Override
        public String toString() {
            StringBuilder sb = new StringBuilder("【").append(title).append("】");
            if (detail != null && !detail.isEmpty()) {
                sb.append(' ').append(detail);
            }
            if (suggestion != null && !suggestion.isEmpty()) {
                sb.append("\n    → ").append(suggestion);
            }
            return sb.toString();
        }
    }

    /** 规则：模式 + 结论。按顺序匹配，命中即加入结果。 */
    private static final class Rule {
        final String id;
        final Pattern pattern;
        final String title;
        final String detail;
        final String suggestion;

        Rule(String id, String regex, String title, String detail, String suggestion) {
            this.id = id;
            this.pattern = Pattern.compile(regex, Pattern.CASE_INSENSITIVE);
            this.title = title;
            this.detail = detail;
            this.suggestion = suggestion;
        }
    }

    private static final Rule[] RULES = {
            // ---- 本次实测日志（Forge 1.7.10 / Java 8u511）里出现的三类问题 ----
            new Rule("launch.missing-user-properties",
                    "MissingRequiredOptionException.*userProperties|Missing required option\\(s\\) \\['userProperties'\\]",
                    "游戏参数缺少 --userProperties",
                    "客户端解析参数时发现缺 --userProperties，直接退出。1.7.10/1.12.2 这类老版本"
                            + "和部分整合包对参数顺序很敏感。",
                    "启动器已在启动时自动补齐该参数；若仍报错，检查「版本设置 → JVM 参数」里是否"
                            + "混入了游戏参数（-Dxxx），新版启动器会自动纠正并把它们挪到游戏参数。"),
            new Rule("jvm.unrecognized-option",
                    "Unrecognized VM option|Error: Could not create the Java Virtual Machine|Unrecognized option",
                    "JVM 参数不被当前 Java 支持",
                    "自定义 JVM 参数里有当前 Java 版本不认识或缺少文件（-javaagent）的项，"
                            + "JVM 根本没起来。",
                    "打开「版本管理 → 实例设置」，清空或修正 JVM 参数；"
                            + "启动器会自动移除指向不存在文件的 -javaagent 和 Java 9+ 才有的 GC 参数。"),
            new Rule("launch.exit-trapped",
                    "FMLSecurityManager\\$ExitTrappedException|ExitTrappedException",
                    "游戏是被「拒绝退出」拦下来的",
                    "这不是根因：Forge 的 SecurityManager 拦截了 System.exit()，"
                            + "真正的原因在同一次启动里更早的那条异常。",
                    "看本次日志里第一条 Caused by（启动器会直接给出结论）；"
                            + "本次这类日志根因通常是 --userProperties 缺失或 JVM 参数写错。"),
            new Rule("jvm.security-manager-exit",
                    "SecurityManager.checkExit|WrappedPrintStream:println",
                    "Forge 安全钩子把退出变成了异常打印",
                    "老版本 Forge 会把关闭流程包装成异常，日志里因此多出一段堆栈，容易误判。",
                    "忽略这段堆栈，以「Unable to launch」下面的 Caused by 为准。"),
            new Rule("loader.forge-fingerprint",
                    "FML appears to be missing any signature data",
                    "Forge 签名校验提示（不影响启动）",
                    "这是 Forge 的 jar 签名提示，1.7.10 上很常见，本身不会导致崩溃。",
                    "可以忽略；如想彻底静音，可在游戏参数加 "
                            + "-Dfml.ignoreInvalidMinecraftCertificates=true 与 -Dfml.ignorePatchDiscrepancies=true。"),
            new Rule("java.too-old", "UnsupportedClassVersionError|class file version (\\d+)", "Java 版本过低",
                    "游戏或模组要求的 Java 版本高于当前选择。",
                    "在「设置 → Java 运行时」选择更高版本，或在「版本管理 → 实例设置」为该版本单独指定 Java。"),
            new Rule("jvm.out-of-memory", "OutOfMemoryError", "内存不足",
                    "JVM 堆内存耗尽，常见于大型整合包或分配过小。",
                    "在「启动设置」把内存提高到 4096 MB 以上；32 位 Java 最多 1024 MB，请改用 64 位 Java。"),
            new Rule("mod.fabric-api-missing", "fabric-api|Fabric API|fabric_api", "缺少 Fabric API",
                    "模组声明依赖 Fabric API，但 mods 目录中没有或版本过低。",
                    "打开「模组和整合包 → 已安装模组 → 补全依赖」，会自动补装 Fabric API。"),
            new Rule("mod.dependency", "Missing or unsupported mandatory dependencies|ModResolutionException|which is missing|requires .* of mod|Incompatible mod set",
                    "模组依赖缺失或冲突",
                    "Forge/Fabric 在解析模组时发现缺少必需前置或版本冲突。",
                    "用「模组和整合包 → 补全依赖」补齐前置；仍失败时按提示移除冲突模组。"),
            new Rule("loader.duplicate-library", "duplicate .* classes found on classpath|duplicate ASM classes|Found duplicate classes|duplicate library",
                    "类路径存在重复的库",
                    "同一依赖的多个版本（常见 ASM / Mixin）同时出现在 classpath 上；"
                            + "Fabric 加载器会直接拒绝启动。",
                    "点「一键自动修复」会重新合并依赖并保留最高版本；"
                            + "若仍出现，请在实例 mods 中移除自带旧版 asm 的模组。"),
            new Rule("mod.mixin-incompatible", "Mixin apply failed|MixinTransformerError|MixinApplyError|org\\.spongepowered\\.asm\\.mixin",
                    "模组与游戏版本不兼容",
                    "某个模组（或 OptiFine）注入失败，通常是版本不匹配。",
                    "核对模组支持的 Minecraft/加载器版本；OptiFine 与 Fabric 需要 OptiFabric。"),
            new Rule("mod.version-mismatch", "NoSuchMethodError|NoSuchFieldError|AbstractMethodError", "模组版本不匹配",
                    "调用了不存在的 API，常见于模组与加载器/游戏版本不一致。",
                    "更新相关模组或改用对应版本的模组文件。"),
            new Rule("loader.libraries-missing", "Class path entries reference missing files|ClassNotFoundException:org\\.spongepowered\\.asm|NoClassDefFoundError: org/spongepowered",
                    "运行库文件缺失（加载器未装全）",
                    "类路径上的 jar 实际不存在，常见于版本继承链（整合包 → 加载器 → 原版）"
                            + "下载中断或镜像 404。",
                    "在「版本管理 → 校验/修复」重新补齐；或重新启动一次让启动器重下缺失的运行库。"),
            new Rule("client.missing-or-corrupt", "ClassNotFoundException: net\\.minecraft|NoClassDefFoundError: net/minecraft", "客户端文件缺失或损坏",
                    "找不到游戏主类，客户端 jar 可能缺失/损坏。",
                    "在「版本管理 → 校验/修复」重新下载该版本。"),
            new Rule("loader.natives-missing", "NoClassDefFoundError: org/lwjgl|UnsatisfiedLinkError|java\\.lang\\.UnsatisfiedLinkError",
                    "运行库或原生库缺失",
                    "LWJGL/其他运行库不完整，或 natives 未解压。",
                    "在「版本管理 → 校验/修复」重新下载；并确认没有把 Java 位数弄混（64 位游戏需 64 位 Java）。"),
            new Rule("gl.openGL-context", "GLFW error|Failed to create window|Pixel format not accelerated|WGL: The driver does not appear|OpenGL.*(not supported|error)",
                    "显卡/OpenGL 初始化失败",
                    "创建游戏窗口失败，通常与显卡驱动或远程桌面/虚拟机有关。",
                    "更新显卡驱动；远程桌面环境可尝试关闭光影或改用本地会话。"),
            new Rule("jvm.native-crash", "EXCEPTION_ACCESS_VIOLATION|SIGSEGV|hs_err_pid", "JVM 崩溃（原生层）",
                    "Java 进程异常终止，多由显卡驱动或混合 Java 位数引起。",
                    "更新驱动、换一个 Java 版本；把 hs_err_pid*.log 与 logs/latest.log 一起排查。"),
            new Rule("net.port-in-use", "Address already in use|Failed to bind to port|BindException", "端口被占用",
                    "局域网联机端口被其他程序占用。",
                    "关闭占用端口的程序，或重启游戏重试。"),
            new Rule("mod.config-broken", "NullPointerException.*(Config|config)|Could not load (config|Config)", "配置文件损坏",
                    "某个模组的配置文件无法解析。",
                    "删除 config 目录下对应模组的配置文件让其重新生成。"),
            new Rule("mod.duplicate", "Duplicate mods|duplicate mod|Found duplicate", "存在重复模组",
                    "mods 目录里同一个模组存在多个版本。",
                    "在「模组和整合包 → 已安装模组」里删除旧版本文件。"),
            new Rule("launch.main-class", "Could not find or load main class|Unable to access jarfile|Error: Could not find or load main class",
                    "启动参数或文件路径错误",
                    "Java 找不到主类或 jar 路径不对（常见于手动改过配置文件）。",
                    "在「版本管理 → 校验/修复」重新下载；并检查启动设置里的游戏目录是否包含中文/特殊字符。"),
            new Rule("mod.mixin-conflict", "java\\.lang\\.ClassCastException.*[Mm]ixin|Mixin.*ClassCastException", "模组注入冲突",
                    "两个模组用 Mixin 改了同一个方法，彼此不兼容。",
                    "逐个禁用最近安装的模组定位冲突；OptiFine + Fabric 需要 OptiFabric。"),
            new Rule("game.runtime-crash", "Ticking entity|Ticking screen|Exception in server tick loop|The game crashed whilst (initializing|rendering|ticking)",
                    "模组运行期崩溃",
                    "游戏已经启动，但某个模组在实体/界面/渲染阶段抛异常。",
                    "查看崩溃报告里 \"Caused by\" 的模组名并更新或移除它；也可先禁用最近安装的模组。"),
            new Rule("fs.permission", "AccessDeniedException|Permission denied|拒绝访问", "文件权限不足",
                    "启动器/游戏没有权限写入游戏目录或 Java 目录。",
                    "把游戏目录放到有写权限的位置（避免 Program Files）；或把启动器与游戏目录放到同一用户目录。"),
            new Rule("gl.opengl-call", "org\\.lwjgl\\.LWJGLException|org\\.lwjgl\\.opengl\\.OpenGLException|OpenGL: 1282|GL_INVALID_OPERATION",
                    "OpenGL 调用失败",
                    "显卡驱动或 OpenGL 版本不满足要求（旧版 Minecraft 需要 OpenGL 2.1+）。",
                    "更新显卡驱动；集成显卡/虚拟机可尝试关闭光影或改用 1.12.2 之前的版本。"),
            new Rule("jvm.metaspace", "OutOfMemoryError: Metaspace|OutOfMemoryError: Compressed class space", "元空间不足（大量模组）",
                    "模组数量太多，JVM 元空间耗尽。",
                    "增加内存分配，或在启动参数中加 -XX:MaxMetaspaceSize=512m（可在实例设置中单独配置）。"),
            new Rule("net.download-failed", "Failed to download|Checksum|SHA-1|HTTP 4\\d\\d|HTTP 5\\d\\d|timeout", "下载失败",
                    "安装/启动过程中有文件下载失败或被校验拒绝。",
                    "换用 BMCLAPI 下载源后重试；必要时用「校验/修复」补齐文件。"),
    };

    private LogAnalyzer() {
    }

    /** 分析日志文本，返回命中的结论（可能为空）。 */
    public static List<Finding> analyze(String log) {
        List<Finding> findings = new ArrayList<Finding>();
        if (log == null || log.isEmpty()) {
            return findings;
        }
        String safeLog = com.forgottenmelody.util.LogSanitizer.sanitize(log);
        String text = safeLog.length() > 400000
                ? safeLog.substring(safeLog.length() - 400000) : safeLog;
        for (Rule rule : RULES) {
            Matcher m = rule.pattern.matcher(text);
            if (!m.find()) {
                continue;
            }
            String detail = rule.detail;
            if ("Java 版本过低".equals(rule.title) && m.groupCount() >= 1 && m.group(1) != null) {
                detail = detail + "（日志中的 class 版本：" + m.group(1) + "）";
            }
            findings.add(new Finding(rule.id, rule.title, detail, rule.suggestion));
            if (findings.size() >= 8) {
                break;
            }
        }
        return findings;
    }

    /** 命中的规则 id（顺序即优先级），供自动修复与本地 AI 分析使用。 */
    public static List<String> hitIds(List<Finding> findings) {
        List<String> ids = new ArrayList<String>();
        if (findings == null) {
            return ids;
        }
        for (Finding finding : findings) {
            if (finding.id != null && !ids.contains(finding.id)) {
                ids.add(finding.id);
            }
        }
        return ids;
    }

    /** 是否命中某条规则。 */
    public static boolean hit(String id, List<Finding> findings) {
        return hitIds(findings).contains(id);
    }

    /**
     * 为本地 AI 分析生成「瘦身版」日志：去掉堆栈帧、时间戳前缀，只留关键行。
     *
     * <p>本地小模型上下文有限，几千行堆栈会把它撑爆；这里压到 1~2 KB 左右，
     * 既保留 <b>Exception / Caused by / at 后的首个模组类</b>，也保留 Java、Forge、Minecraft 版本行。
     */
    public static String digest(String log) {
        if (log == null || log.isEmpty()) {
            return ", ";
        }
        String safeLog = com.forgottenmelody.util.LogSanitizer.sanitize(log);
        String text = safeLog.length() > 400000
                ? safeLog.substring(safeLog.length() - 400000) : safeLog;
        StringBuilder sb = new StringBuilder();
        String[] lines = text.split("\\r?\\n");
        int stackKept = 0;
        boolean tweakSeen = false;
        for (String raw : lines) {
            String line = stripTimestamp(raw.trim());
            if (line.isEmpty()) {
                continue;
            }
            if (line.startsWith("Loading tweak class") || line.startsWith("Calling tweak class")) {
                // 只留第一行 tweak，其余是噪声
                if (tweakSeen) {
                    continue;
                }
                tweakSeen = true;
            }
            boolean keep = line.contains("Exception") || line.contains("Error")
                    || line.startsWith("Caused by") || line.contains("Unable to launch")
                    || line.startsWith("Java is ") || line.contains("Forge Mod Loader version")
                    || line.startsWith("Loading tweak class") || line.contains("-- ")
                    || line.contains("Failed to") || line.contains("Could not")
                    || line.contains("Missing required option");
            if (!keep && line.startsWith("at ")) {
                // 只保留每个堆栈的前 3 帧，够定位模组类名
                if (stackKept < 24 && sb.length() < 1800) {
                    keep = true;
                    stackKept++;
                }
            } else if (!line.startsWith("at ")) {
                stackKept = 0;
            }
            if (!keep || sb.length() > 2000) {
                continue;
            }
            sb.append(line.length() > 300 ? line.substring(0, 300) + "…" : line).append('\n');
        }
        return sb.toString().trim();
    }

    /** 去掉 {@code [11:13:47] [main/INFO]: } 这样的前缀。 */
    private static String stripTimestamp(String line) {
        if (line.isEmpty() || line.charAt(0) != '[') {
            return line;
        }
        int level = line.indexOf("]: ");
        return level > 0 ? line.substring(level + 3) : line;
    }

    /** 从日志中提取最像「根因」的一行（异常类名 + 消息），作为补充信息。 */
    public static String rootCauseLine(String log) {
        if (log == null) {
            return ", ";
        }
        String[] lines = com.forgottenmelody.util.LogSanitizer.sanitize(log).split("\\r?\\n");
        String fallback = ", ";
        for (int i = lines.length - 1; i >= 0; i--) {
            String line = lines[i].trim();
            if (line.startsWith("Caused by:") || line.startsWith("java.")
                    || line.startsWith("net.minecraft") || line.startsWith("org.spongepowered")
                    || line.startsWith("net.fabricmc")) {
                if (line.contains("Exception") || line.contains("Error")) {
                    return line.length() > 220 ? line.substring(0, 220) + "…" : line;
                }
                if (fallback.isEmpty()) {
                    fallback = line;
                }
            }
        }
        return fallback;
    }

    // ---------------------------------------------------------------- 诊断上下文（给插件用）

    /**
     * 一次诊断的「可交付物」：规则命中 + 瘦身日志 + 版本信息。
     *
     * <p>启动器<b>不内嵌任何模型</b>，也不主动调用任何外部服务。
     * 这里只负责把「分析所需的最小信息」整理好，交给插件（本地 AI / 云端 AI / 人工工具都行）。
     * 插件通过 JSON-RPC 的 {@code diagnose.read} 能力拿到同样的数据结构。
     *
     * <p>瘦身规则见 {@link #digest(String)}：去掉时间戳、截断栈帧、只留异常与根因。
     * 令牌、密码不会出现在里面——所以插件即使把 digest 发给本地模型，
     * 泄露面也只有版本号、规则 id 和异常摘要。
     */
    public static final class Context {
        /** 瘦身后的日志（通常 1~3 KB），可直接作为模型输入。 */
        public String logDigest = "";
        /** 最可疑的一行（通常是 {@code Caused by}）。 */
        public String rootCause = "";
        /** 命中的规则 id，如 {@code launch.missing-user-properties}。 */
        public java.util.List<String> ruleHits = new ArrayList<String>();
        public String mcVersion = "";
        public String loader = "";
        public String javaVersion = "";

        /** 拼成一段给模型看的说明（启动器不调用，插件可自由改写）。 */
        public String toPrompt(String systemPrompt) {
            StringBuilder sb = new StringBuilder();
            if (systemPrompt != null && !systemPrompt.isEmpty()) {
                sb.append(systemPrompt).append("\n\n");
            }
            sb.append("【版本】Minecraft ").append(mcVersion).append(" / ").append(loader)
                    .append(" / Java ").append(javaVersion).append('\n');
            if (!ruleHits.isEmpty()) {
                sb.append("【规则已命中】").append(ruleHits).append('\n');
            }
            if (rootCause != null && !rootCause.isEmpty()) {
                sb.append("【最可疑一行】").append(rootCause).append('\n');
            }
            sb.append("【日志】\n").append(logDigest);
            return sb.toString();
        }
    }

    /** 构造诊断上下文（瘦身日志 + 规则命中 + 版本信息）。 */
    public static Context context(String log, List<Finding> findings, String mcVersion,
                                  String loader, String javaVersion) {
        Context context = new Context();
        context.logDigest = digest(log);
        context.rootCause = rootCauseLine(log);
        context.ruleHits = hitIds(findings);
        context.mcVersion = mcVersion == null ? "" : mcVersion;
        context.loader = loader == null ? "" : loader;
        context.javaVersion = javaVersion == null ? "" : javaVersion;
        return context;
    }

    /** 把结论整理成可直接放进对话框的文本。 */
    public static String report(List<Finding> findings, String rootCause) {
        if (findings == null || findings.isEmpty()) {
            return rootCause == null || rootCause.isEmpty()
                    ? "没有识别出已知问题模式。可以查看完整日志，或用「校验/修复」检查文件完整性。"
                    : "没有识别出已知问题模式。最可疑的一行：\n" + rootCause;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < findings.size(); i++) {
            if (i > 0) {
                sb.append('\n');
            }
            sb.append(findings.get(i));
        }
        if (rootCause != null && !rootCause.isEmpty()) {
            sb.append("\n\n最可疑的一行：\n").append(rootCause);
        }
        return sb.toString();
    }
}
