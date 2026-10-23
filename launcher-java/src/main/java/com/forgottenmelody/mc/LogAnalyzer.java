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
        public final String title;
        public final String detail;
        public final String suggestion;

        Finding(String title, String detail, String suggestion) {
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
        final Pattern pattern;
        final String title;
        final String detail;
        final String suggestion;

        Rule(String regex, String title, String detail, String suggestion) {
            this.pattern = Pattern.compile(regex, Pattern.CASE_INSENSITIVE);
            this.title = title;
            this.detail = detail;
            this.suggestion = suggestion;
        }
    }

    private static final Rule[] RULES = {
            new Rule("UnsupportedClassVersionError|class file version (\\d+)",
                    "Java 版本过低",
                    "游戏或模组要求的 Java 版本高于当前选择。",
                    "在「设置 → Java 运行时」选择更高版本，或在「版本管理 → 实例设置」为该版本单独指定 Java。"),
            new Rule("OutOfMemoryError",
                    "内存不足",
                    "JVM 堆内存耗尽，常见于大型整合包或分配过小。",
                    "在「启动设置」把内存提高到 4096 MB 以上；32 位 Java 最多 1024 MB，请改用 64 位 Java。"),
            new Rule("fabric-api|Fabric API|fabric_api",
                    "缺少 Fabric API",
                    "模组声明依赖 Fabric API，但 mods 目录中没有或版本过低。",
                    "打开「模组和整合包 → 已安装模组 → 补全依赖」，会自动补装 Fabric API。"),
            new Rule("Missing or unsupported mandatory dependencies|ModResolutionException|"
                            + "which is missing|requires .* of mod|Incompatible mod set",
                    "模组依赖缺失或冲突",
                    "Forge/Fabric 在解析模组时发现缺少必需前置或版本冲突。",
                    "用「模组和整合包 → 补全依赖」补齐前置；仍失败时按提示移除冲突模组。"),
            new Rule("duplicate .* classes found on classpath|duplicate ASM classes|"
                            + "Found duplicate classes|duplicate library",
                    "类路径存在重复的库",
                    "同一依赖的多个版本（常见 ASM / Mixin）同时出现在 classpath 上；"
                            + "Fabric 加载器会直接拒绝启动。",
                    "点「一键自动修复」会重新合并依赖并保留最高版本；"
                            + "若仍出现，请在实例 mods 中移除自带旧版 asm 的模组。"),
            new Rule("Mixin apply failed|MixinTransformerError|MixinApplyError|"
                            + "org\\.spongepowered\\.asm\\.mixin",
                    "模组与游戏版本不兼容",
                    "某个模组（或 OptiFine）注入失败，通常是版本不匹配。",
                    "核对模组支持的 Minecraft/加载器版本；OptiFine 与 Fabric 需要 OptiFabric。"),
            new Rule("NoSuchMethodError|NoSuchFieldError|AbstractMethodError",
                    "模组版本不匹配",
                    "调用了不存在的 API，常见于模组与加载器/游戏版本不一致。",
                    "更新相关模组或改用对应版本的模组文件。"),
            new Rule("Class path entries reference missing files|ClassNotFoundException: "
                            + "org\\.spongepowered\\.asm|NoClassDefFoundError: org/spongepowered", 
                    "运行库文件缺失（加载器未装全）",
                    "类路径上的 jar 实际不存在，常见于版本继承链（整合包 → 加载器 → 原版）"
                            + "下载中断或镜像 404。",
                    "在「版本管理 → 校验/修复」重新补齐；或重新启动一次让启动器重下缺失的运行库。"),
            new Rule("ClassNotFoundException: net\\.minecraft|NoClassDefFoundError: net/minecraft",
                    "客户端文件缺失或损坏",
                    "找不到游戏主类，客户端 jar 可能缺失/损坏。",
                    "在「版本管理 → 校验/修复」重新下载该版本。"),
            new Rule("NoClassDefFoundError: org/lwjgl|UnsatisfiedLinkError|"
                            + "java\\.lang\\.UnsatisfiedLinkError",
                    "运行库或原生库缺失",
                    "LWJGL/其他运行库不完整，或 natives 未解压。",
                    "在「版本管理 → 校验/修复」重新下载；并确认没有把 Java 位数弄混（64 位游戏需 64 位 Java）。"),
            new Rule("GLFW error|Failed to create window|Pixel format not accelerated|"
                            + "WGL: The driver does not appear|OpenGL.*(not supported|error)",
                    "显卡/OpenGL 初始化失败",
                    "创建游戏窗口失败，通常与显卡驱动或远程桌面/虚拟机有关。",
                    "更新显卡驱动；远程桌面环境可尝试关闭光影或改用本地会话。"),
            new Rule("EXCEPTION_ACCESS_VIOLATION|SIGSEGV|hs_err_pid",
                    "JVM 崩溃（原生层）",
                    "Java 进程异常终止，多由显卡驱动或混合 Java 位数引起。",
                    "更新驱动、换一个 Java 版本；把 hs_err_pid*.log 与 logs/latest.log 一起排查。"),
            new Rule("Address already in use|Failed to bind to port|BindException",
                    "端口被占用",
                    "局域网联机端口被其他程序占用。",
                    "关闭占用端口的程序，或重启游戏重试。"),
            new Rule("NullPointerException.*(Config|config)|Could not load (config|Config)",
                    "配置文件损坏",
                    "某个模组的配置文件无法解析。",
                    "删除 config 目录下对应模组的配置文件让其重新生成。"),
            new Rule("Duplicate mods|duplicate mod|Found duplicate",
                    "存在重复模组",
                    "mods 目录里同一个模组存在多个版本。",
                    "在「模组和整合包 → 已安装模组」里删除旧版本文件。"),
            new Rule("Could not find or load main class|Unable to access jarfile|"
                            + "Error: Could not find or load main class",
                    "启动参数或文件路径错误",
                    "Java 找不到主类或 jar 路径不对（常见于手动改过配置文件）。",
                    "在「版本管理 → 校验/修复」重新下载；并检查启动设置里的游戏目录是否包含中文/特殊字符。"),
            new Rule("java\\.lang\\.ClassCastException.*[Mm]ixin|Mixin.*ClassCastException",
                    "模组注入冲突",
                    "两个模组用 Mixin 改了同一个方法，彼此不兼容。",
                    "逐个禁用最近安装的模组定位冲突；OptiFine + Fabric 需要 OptiFabric。"),
            new Rule("Ticking entity|Ticking screen|Exception in server tick loop|"
                            + "The game crashed whilst (initializing|rendering|ticking)",
                    "模组运行期崩溃",
                    "游戏已经启动，但某个模组在实体/界面/渲染阶段抛异常。",
                    "查看崩溃报告里 \"Caused by\" 的模组名并更新或移除它；也可先禁用最近安装的模组。"),
            new Rule("AccessDeniedException|Permission denied|拒绝访问",
                    "文件权限不足",
                    "启动器/游戏没有权限写入游戏目录或 Java 目录。",
                    "把游戏目录放到有写权限的位置（避免 Program Files）；或把启动器与游戏目录放到同一用户目录。"),
            new Rule("org\\.lwjgl\\.LWJGLException|org\\.lwjgl\\.opengl\\.OpenGLException|"
                            + "OpenGL: 1282|GL_INVALID_OPERATION",
                    "OpenGL 调用失败",
                    "显卡驱动或 OpenGL 版本不满足要求（旧版 Minecraft 需要 OpenGL 2.1+）。",
                    "更新显卡驱动；集成显卡/虚拟机可尝试关闭光影或改用 1.12.2 之前的版本。"),
            new Rule("OutOfMemoryError: Metaspace|OutOfMemoryError: Compressed class space",
                    "元空间不足（大量模组）",
                    "模组数量太多，JVM 元空间耗尽。",
                    "增加内存分配，或在启动参数中加 -XX:MaxMetaspaceSize=512m（可在实例设置中单独配置）。"),
            new Rule("Failed to download|Checksum|SHA-1|HTTP 4\\d\\d|HTTP 5\\d\\d|timeout",
                    "下载失败",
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
            findings.add(new Finding(rule.title, detail, rule.suggestion));
            if (findings.size() >= 8) {
                break;
            }
        }
        return findings;
    }

    /** 从日志中提取最像「根因」的一行（异常类名 + 消息），作为补充信息。 */
    public static String rootCauseLine(String log) {
        if (log == null) {
            return "";
        }
        String[] lines = log.split("\\r?\\n");
        String fallback = "";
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
