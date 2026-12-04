/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.mc;

/**
 * 不兼容的 JVM 参数清理。
 *
 * <p>玩家的启动参数往往来自旧整合包说明（GTNH / RLCraft 教程）或从别人的启动脚本里抄来，
 * 里面经常混着两类东西：
 *
 * <ul>
 *   <li>根本没装：{@code -javaagent:xxx.jar} 指向的 jar 不在机器上 → JVM 直接起不来；</li>
 *   <li>位置错了：{@code -Dxxx=true} 是 <b>游戏参数</b>，却被写进了 JVM 参数框，
 *       JVM 会把它当成启动类名前面的「主类」吃掉，
 *       于是游戏看到的参数序列从 {@code --userProperties} 开始错位，
 *       launcherwrapper 把 {@code --userProperties} 当成了它前面那个选项的值
 *       （典型报错：{@code Missing required option(s) ['userProperties']}）。</li>
 * </ul>
 *
 * <p>这里把参数分成「能用的 JVM 参数」「应该挪到游戏参数里的 -D」「必须丢掉的」三堆，
 * 并对 1.7.10 一类的老版本删掉新版才有的 GC 参数。
 */
public final class JvmArgs {

    /**
     * 明确会让本次启动失败、且玩家几乎不会是「有意为之」的参数。
     *
     * <p>判据刻意保守：只丢<b>本机一定不存在或无意义</b>的东西。
     * 玩家手写的 {@code -XX:+UseG1GC} 这类不能被删——某些 Java 8 构建没有 G1，
     * 删掉它反而让玩家该有的优化消失；真不支持时 JVM 会报
     * {@code Unrecognized VM option}，由 {@code LogAnalyzer} 给出可读结论。
     */
    private static final String[] DROP_PREFIXES = {
            "-javaagent:", "-agentpath:", "-Xbootclasspath:",
    };

    /** 这些前缀若指向本机不存在的文件，则丢弃。 */
    private static final String[] FILE_PREFIXES = {
            "-javaagent:", "-agentpath:", "-Xbootclasspath:", "-agentlib:",
    };

    private static final String[] GAME_OPTIONS = {
            "fml.ignoreInvalidMinecraftCertificates", "fml.ignorePatchDiscrepancies",
            "fml.skipConflictingMods", "forge.forceNoModBook", "mixin.debug",
            "mixin.env.disableRefMap", "log4j2.formatMsgNoLookups",
    };

    private JvmArgs() {
    }

    /** 清理结果。 */
    public static final class Result {
        /** 可用的 JVM 参数（空格分隔）。 */
        public String jvm = "";
        /** 需要挪到游戏参数里的 -D 项（空格分隔）。 */
        public String game = "";
        /** 被丢弃的参数及原因（可直接展示给玩家）。 */
        public final java.util.List<String> dropped = new java.util.ArrayList<String>();

        public boolean changed() {
            return !dropped.isEmpty() || !game.isEmpty();
        }

        public String describe() {
            StringBuilder sb = new StringBuilder();
            for (String item : dropped) {
                sb.append(item).append('\n');
            }
            if (!game.isEmpty()) {
                sb.append("已挪到游戏参数：").append(game).append('\n');
            }
            return sb.toString().trim();
        }
    }

    /**
     * 清理一组 JVM 参数。
     *
     * @param raw        玩家填写的参数
     * @param mcVersion  Minecraft 版本（如 {@code 1.7.10}），用于判断 GC 参数是否可用
     */
    public static Result sanitize(String raw, String mcVersion) {
        Result result = new Result();
        if (raw == null || raw.trim().isEmpty()) {
            return result;
        }
        boolean legacy = lessThan(mcVersion, 1, 9);
        StringBuilder jvm = new StringBuilder();
        StringBuilder game = new StringBuilder();
        for (String token : split(raw)) {
            boolean keep = true;
            String missingFile = missingFileOf(token);
            if (missingFile != null) {
                keep = false;
                result.dropped.add("已移除参数：" + token + "（本机没有这个文件：" + missingFile + "）");
            }
            if (keep) {
                for (String prefix : DROP_PREFIXES) {
                    if (token.startsWith(prefix)) {
                        keep = false;
                        result.dropped.add("已移除参数：" + token + "（会阻止游戏启动）");
                        break;
                    }
                }
            }
            if (keep && legacy && token.startsWith("-XX:") && !legacySafe(token)) {
                keep = false;
                result.dropped.add("已移除 Java 9+ 才有的参数：" + token
                        + "（Minecraft " + mcVersion + " 一般用 Java 8）");
            }
            // -D 开头的项可能是 JVM 系统属性，也可能是游戏自己的选项。
            // GAME_OPTIONS 里的（Forge 的 fml.* 等）必须挪到游戏参数，
            // 在 JVM 参数里它们对游戏无效（不同 JVM 实例），玩家会以为设置了却没生效。
            if (keep && token.startsWith("-D") && isGameOption(token)) {
                keep = false;
                if (game.indexOf(token) < 0) {
                    game.append(token).append(' ');
                }
                continue;
            }
            if (keep && !isJvmOption(token)) {
                keep = false;
                result.dropped.add("已移除无法识别的参数：" + token);
            }
            if (keep) {
                jvm.append(token).append(' ');
            }
        }
        result.jvm = jvm.toString().trim();
        result.game = game.toString().trim();
        return result;
    }

    /** 参数指向的文件不存在时返回该路径，否则返回 null。 */
    static String missingFileOf(String token) {
        for (String prefix : FILE_PREFIXES) {
            if (token.startsWith(prefix)) {
                String path = token.substring(prefix.length());
                // -agentlib:foo / -Xrunjdwp 里是库名或选项，不是路径，交给 JVM
                if (path.isEmpty() || path.indexOf('/') < 0 && path.indexOf('\\') < 0) {
                    return null;
                }
                java.io.File file = new java.io.File(path);
                return file.exists() ? null : path;
            }
        }
        return null;
    }

    /** 拆参数：支持双引号包裹（路径带空格）。 */
    static java.util.List<String> split(String raw) {
        java.util.List<String> out = new java.util.ArrayList<String>();
        StringBuilder current = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '"') {
                quoted = !quoted;
                continue;
            }
            if (!quoted && Character.isWhitespace(c)) {
                if (current.length() > 0) {
                    out.add(current.toString());
                    current.setLength(0);
                }
                continue;
            }
            current.append(c);
        }
        if (current.length() > 0) {
            out.add(current.toString());
        }
        return out;
    }

    /** 是否是 {@link #GAME_OPTIONS} 里列出的游戏选项（{@code -Dfml.xxx=...}）。 */
    public static boolean isGameOption(String token) {
        if (token == null || !token.startsWith("-D")) {
            return false;
        }
        String body = token.substring(2);
        for (String option : GAME_OPTIONS) {
            if (body.startsWith(option)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isJvmOption(String token) {
        if (token.length() < 2 || token.charAt(0) != '-') {
            return false;
        }
        // -X / -XX / -D / -cp / -server / -verbose… 都是 JVM 参数；
        // 但 "C:\Program Files\..." 这种被整段塞进来的路径不是。
        return !token.startsWith("-\\\\") && !token.matches("^-?[A-Za-z]:.*");
    }

    /**
     * Java 8 上是否可用。
     *
     * <p>默认认为是可用的：只有「Java 9 才引入」的选项才返回 false，
     * 避免把玩家正确的参数误删。
     */
    private static boolean legacySafe(String token) {
        String t = token.toLowerCase(java.util.Locale.ROOT);
        if (t.startsWith("-xx:+usezgc") || t.startsWith("-xx:+useshenandoahgc")
                || t.startsWith("-xx:+useserialgcpercpu") || t.startsWith("-xx:maxrampercentage")
                || t.startsWith("-xx:initialrampercentage") || t.startsWith("-xx:minrampercentage")
                || t.startsWith("-xx:+alwayspretouchallpages")
                || t.startsWith("-xx:+exitOnOutOfMemoryError".toLowerCase(java.util.Locale.ROOT))
                || t.startsWith("-xx:+crashOnOutOfMemoryError".toLowerCase(java.util.Locale.ROOT))) {
            return false;
        }
        if (t.startsWith("-xx:maxmetaspace")
                || t.startsWith("-xx:+useg1gc") || t.startsWith("-xx:+useparallelgc")
                || t.startsWith("-xx:+usegc")
                || t.startsWith("-xx:maxgcpausemillis") || t.startsWith("-xx:gctimeratio")
                || t.startsWith("-xx:+disableexplicitgc") || t.startsWith("-xx:+unlockexperimentalvmoptions")
                || t.startsWith("-xx:+perfdisable")
                || t.startsWith("-xx:+usecompressedoops") || t.startsWith("-xx:-usecompressedoops")
                || t.startsWith("-xx:+usestringdedup")
                || t.startsWith("-xx:newratio") || t.startsWith("-xx:survivorratio")
                || t.startsWith("-xx:+usefastaccessormethods")
                || t.startsWith("-xx:tieredcompilation") || t.startsWith("-xx:+optimizestringconcat")) {
            return true;
        }
        // 其它 -XX: 一律保留：Java 8u60 之后提供的 G1 调优、CMS 参数都在这条路径上，
        // 误删会真实降低性能。真不认识时 JVM 会报 Unrecognized VM option，
        // LogAnalyzer 的 jvm.unrecognized-option 规则会给出可读结论与修复建议。
        return true;
    }

    /** 当前参数里是否把某个 -D 选项写在了 JVM 参数里（游戏参数里没有）。 */
    public static boolean misplacedGameOption(String jvmArgs, String gameArgs, String option) {
        String jvm = jvmArgs == null ? "" : jvmArgs;
        String game = gameArgs == null ? "" : gameArgs;
        boolean inJvm = false;
        for (String token : split(jvm)) {
            if (token.startsWith("-D" + option)) {
                inJvm = true;
                break;
            }
        }
        for (String token : split(game)) {
            if (token.startsWith("-D" + option)) {
                return false;
            }
        }
        return inJvm;
    }

    /** 常见需要挪到游戏参数的选项（供 UI 提示）。 */
    public static String[] gameOptions() {
        return GAME_OPTIONS.clone();
    }

    static boolean lessThan(String version, int major, int minor) {
        if (version == null || version.trim().isEmpty()) {
            return false;
        }
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("^(\\d+)(?:\\.(\\d+))?").matcher(version.trim());
        if (!m.find()) {
            return false;
        }
        int mj = Integer.parseInt(m.group(1));
        int mn = m.group(2) == null ? 0 : Integer.parseInt(m.group(2));
        return mj < major || (mj == major && mn < minor);
    }
}
