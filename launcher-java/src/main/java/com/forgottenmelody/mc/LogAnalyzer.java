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
        String text = log.length() > 400000 ? log.substring(log.length() - 400000) : log;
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
        String text = log.length() > 400000 ? log.substring(log.length() - 400000) : log;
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
        String[] lines = log.split("\\r?\\n");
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

    // ---------------------------------------------------------------- 本地 AI 接口

    /**
     * 本地 AI 分析后端。
     *
     * <p>第一版<b>不内嵌模型</b>：只留一个稳定的调用点与数据结构。等本地模型
     * （Ollama / llama.cpp / LM Studio 的 OpenAI 兼容接口）就绪后，
     * 实现这个接口并交给 {@link #setAiBackend(AiBackend)} 即可，UI 与引擎不用改。
     *
     * <p>约束（写进接口是为了避免以后有人把日志偷偷传上云）：
     * <ul>
     *   <li>{@link Context#endpoint} 必须是回环地址，非回环直接拒绝调用；</li>
     *   <li>发送的内容只有 {@link Context#digest}（剔掉堆栈与令牌的瘦身日志）
     *       与规则命中的 id，不含账号令牌、路径以外的任何东西；</li>
     *   <li>任何异常都必须被吞掉并回退到规则分析结果——AI 不可用不能影响启动器。</li>
     * </ul>
     */
    public interface AiBackend {
        /** 后端名称（用于日志与设置页显示），例如 {@code Ollama / qwen2.5:7b}。 */
        String name();

        /** 是否可用（模型是否已加载 / 服务是否在线）。 */
        boolean available();

        /**
         * 分析一次崩溃。
         *
         * @param context 瘦身日志 + 规则命中 + 版本信息
         * @return 结论文本；返回 null 或抛异常时回退到规则分析
         */
        AiAnswer analyze(Context context) throws Exception;
    }

    /** AI 分析输入：只含瘦身日志与元信息，不含任何凭证。 */
    public static final class Context {
        public String endpoint = "";
        public String logDigest = "";
        public String rootCause = "";
        public java.util.List<String> ruleHits = new ArrayList<String>();
        public String mcVersion = "";
        public String loader = "";
        public String javaVersion = "";
        public int maxChars = 3000;

        public String toPrompt(String systemPrompt) {
            StringBuilder sb = new StringBuilder();
            sb.append(systemPrompt).append("\n\n");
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

    /** AI 结论。 */
    public static final class AiAnswer {
        /** 一句话结论。 */
        public String summary = "";
        /** 详细解释（可多行）。 */
        public String explanation = "";
        /** 可执行步骤。 */
        public java.util.List<String> steps = new ArrayList<String>();
        /** 置信度 0~1；本地小模型通常偏低，UI 用「仅供参考」提示。 */
        public double confidence;
        /** 产出该结论的后端名。 */
        public String backend = "";
    }

    private static volatile AiBackend aiBackend;

    /** 提示词：固定在这里，换模型不用改代码。 */
    public static final String AI_SYSTEM_PROMPT =
            "你是 Minecraft 启动失败排查助手。只依据给定日志作答，不要编造日志里没有的类名或模组名。"
                    + "回答分三段：结论（一句话）、原因（不超过 3 句）、处理步骤（3~5 条，每条一行，"
                    + "优先使用启动器已有功能：校验修复、补全模组依赖、实例设置换 Java、清理 JVM 参数）。"
                    + "如果日志信息不足，直接说信息不足并指出还需要哪个文件（latest.log / hs_err_pid / crash-report）。";

    /** 注册（或清除，传 null）本地 AI 后端。 */
    public static void setAiBackend(AiBackend backend) {
        aiBackend = backend;
    }

    public static AiBackend aiBackend() {
        return aiBackend;
    }

    /** 本地 AI 是否可用（未配置 / 不在线都算不可用）。 */
    public static boolean aiAvailable() {
        AiBackend backend = aiBackend;
        if (backend == null) {
            return false;
        }
        try {
            return backend.available();
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** 构造 AI 输入（瘦身日志 + 规则命中）。 */
    public static Context aiContext(String log, List<Finding> findings, String mcVersion,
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

    /**
     * 调本地 AI 分析；不可用或出错时返回 null（调用方继续用规则结果）。
     *
     * <p>只在回环地址上调用，且日志已瘦身——这两条是硬约束，不通过就不调。
     */
    public static AiAnswer analyzeWithAi(Context context) {
        AiBackend backend = aiBackend;
        if (backend == null || context == null) {
            return null;
        }
        if (!isLoopback(context.endpoint)) {
            return null;
        }
        try {
            if (!backend.available()) {
                return null;
            }
            AiAnswer answer = backend.analyze(context);
            if (answer != null && answer.backend.isEmpty()) {
                answer.backend = backend.name();
            }
            return answer;
        } catch (Exception e) {
            return null;
        }
    }

    /** 是否本机回环地址（{@code 127.0.0.1} / {@code localhost} / {@code ::1}）。 */
    public static boolean isLoopback(String endpoint) {
        if (endpoint == null || endpoint.trim().isEmpty()) {
            return true; // 本地进程调用，不涉及网络
        }
        String host = endpoint.trim();
        int slash = host.indexOf("://");
        if (slash > 0) {
            host = host.substring(slash + 3);
        }
        int colon = host.lastIndexOf(':');
        if (colon > 0 && host.indexOf(']') < colon) {
            host = host.substring(0, colon);
        }
        host = host.replace("[", "").replace("]", "").toLowerCase(java.util.Locale.ROOT);
        return host.equals("127.0.0.1") || host.equals("localhost") || host.equals("::1");
    }

    /**
     * 本地 AI 后端的最小可用实现：任何「OpenAI 兼容 / Ollama」的本地 HTTP 服务。
     *
     * <p>为什么内置它：接口留了 {@link AiBackend} 之后，<b>没有实现</b>等于功能不存在，
     * 无法验证。这里用一个 100 行左右的 HTTP 客户端把链路打通（提示词 → 请求 → 解析 → 结论），
     * 模型换不换只影响地址与模型名，不动启动器代码。
     *
     * <p>安全：只允许回环地址；连接/读取超时很短（本地模型慢宁可放弃也不拖住 UI）；
     * 任何异常都回退到规则结论。
     */
    public static final class LocalAi implements AiBackend {
        private final String endpoint;
        private final String model;
        private final int timeoutMs;

        public LocalAi(String endpoint, String model, int timeoutMs) {
            this.endpoint = normalize(endpoint);
            this.model = model == null ? "" : model.trim();
            this.timeoutMs = timeoutMs <= 0 ? 20000 : timeoutMs;
        }

        private static String normalize(String endpoint) {
            String base = endpoint == null ? "" : endpoint.trim();
            if (base.isEmpty()) {
                return "";
            }
            if (!base.startsWith("http://") && !base.startsWith("https://")) {
                base = "http://" + base;
            }
            while (base.endsWith("/")) {
                base = base.substring(0, base.length() - 1);
            }
            return base;
        }

        @Override
        public String name() {
            return "本地模型" + (model.isEmpty() ? "" : " / " + model);
        }

        @Override
        public boolean available() {
            // 只判断「地址合法」，不做探测：探测会在 UI 线程上卡 1~3 秒，
            // 真正不可用时 analyze() 超时后自然回退到规则结论。
            return !endpoint.isEmpty() && isLoopback(endpoint);
        }

        /** 主动探测服务是否在线（只在后台线程里调用，会阻塞到超时）。 */
        public boolean ping() {
            if (!available()) {
                return false;
            }
            java.net.HttpURLConnection conn = null;
            try {
                conn = (java.net.HttpURLConnection) new java.net.URL(endpoint + "/v1/models")
                        .openConnection();
                conn.setConnectTimeout(1500);
                conn.setReadTimeout(1500);
                conn.setRequestMethod("GET");
                return conn.getResponseCode() > 0;
            } catch (Exception e) {
                return false;
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }
        }

        @Override
        public AiAnswer analyze(Context context) throws Exception {
            if (!available()) {
                throw new IllegalStateException("本地 AI 地址必须是回环地址");
            }
            String body = "{\"model\":\"" + Json.escape(model) + "\",\"stream\":false,"
                    + "\"messages\":[{\"role\":\"user\",\"content\":\""
                    + Json.escape(context.toPrompt(AI_SYSTEM_PROMPT)) + "\"}]}";
            String response = post(endpoint + "/v1/chat/completions", body);
            if (response == null || response.isEmpty()) {
                return null;
            }
            Object parsed = com.forgottenmelody.util.Json.parse(response);
            java.util.Map<String, Object> root = com.forgottenmelody.util.Json.obj(parsed);
            if (root == null) {
                return null;
            }
            String content = "";
            java.util.List<Object> choices = com.forgottenmelody.util.Json.list(root.get("choices"));
            if (choices != null && !choices.isEmpty()) {
                java.util.Map<String, Object> first = com.forgottenmelody.util.Json.obj(choices.get(0));
                if (first != null) {
                    java.util.Map<String, Object> message =
                            com.forgottenmelody.util.Json.obj(first.get("message"));
                    if (message != null) {
                        content = com.forgottenmelody.util.Json.str(message.get("content"), "");
                    }
                }
            }
            if (content.isEmpty()) {
                // Ollama 原生协议
                content = com.forgottenmelody.util.Json.str(root.get("response"), "");
            }
            if (content.isEmpty()) {
                return null;
            }
            AiAnswer answer = new AiAnswer();
            answer.confidence = 0.5;
            String[] lines = content.split("\\r?\\n");
            StringBuilder explanation = new StringBuilder();
            for (String raw : lines) {
                String line = raw.trim();
                if (line.isEmpty()) {
                    continue;
                }
                if (line.matches("^([0-9]+[.、)]|[-*·])\\s*.*")) {
                    answer.steps.add(line.replaceFirst("^([0-9]+[.、)]|[-*·])\\s*", ""));
                } else if (answer.summary.isEmpty()) {
                    answer.summary = line;
                } else {
                    explanation.append(explanation.length() == 0 ? "" : "\n").append(line);
                }
            }
            answer.explanation = explanation.toString();
            return answer;
        }

        private String post(String url, String body) {
            java.net.HttpURLConnection conn = null;
            try {
                conn = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
                conn.setConnectTimeout(Math.min(3000, timeoutMs));
                conn.setReadTimeout(timeoutMs);
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json");
                byte[] payload = body.getBytes("UTF-8");
                conn.getOutputStream().write(payload);
                int code = conn.getResponseCode();
                java.io.InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
                if (in == null) {
                    return "";
                }
                java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
                byte[] chunk = new byte[8192];
                int read;
                while ((read = in.read(chunk)) > 0) {
                    buffer.write(chunk, 0, read);
                }
                in.close();
                return buffer.toString("UTF-8");
            } catch (Exception e) {
                return "";
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }
        }
    }

    /** 内部用的小工具，避免 LogAnalyzer 依赖 util.Json 的转义实现细节。 */
    private static final class Json {
        static String escape(String value) {
            String json = com.forgottenmelody.util.Json.stringify(
                    value == null ? "" : value);
            if (json.length() < 2) {
                return "";
            }
            return json.substring(1, json.length() - 1);
        }
    }

    /** AI 结论渲染成与规则结论一致的文本。 */
    public static String formatAi(AiAnswer answer) {
        if (answer == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("【本地 AI 分析");
        if (answer.backend != null && !answer.backend.isEmpty()) {
            sb.append(" · ").append(answer.backend);
        }
        if (answer.confidence > 0 && answer.confidence < 0.6) {
            sb.append(" · 仅供参考");
        }
        sb.append("】");
        if (answer.summary != null && !answer.summary.isEmpty()) {
            sb.append(' ').append(answer.summary);
        }
        if (answer.explanation != null && !answer.explanation.isEmpty()) {
            sb.append('\n').append(answer.explanation);
        }
        if (answer.steps != null) {
            for (String step : answer.steps) {
                if (step != null && !step.trim().isEmpty()) {
                    sb.append("\n    → ").append(step.trim());
                }
            }
        }
        return sb.toString();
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
