/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.util;

import java.io.InputStream;
import java.util.Properties;

/**
 * 发行构建的元信息（版本、构建日期、提交号、发行标识）。
 *
 * <p>这些东西从构建时生成的 {@code META-INF/build-info.properties} 里读，
 * 不是编译期常量。为什么单独抽出来：
 *
 * <ol>
 *   <li><b>发行物要能被追溯</b>：玩家发来一个 EXE，我们要能立刻回答「这是哪次构建、
 *       哪个提交、什么渠道」，而不是靠猜文件名；</li>
 *   <li><b>作者与项目标识不能只挂在外层文件名上</b>：文件名会被重命名、被网盘改、
 *       被安装器改写。把标识写进每个发行物<em>内部</em>（JAR 清单 + 这个属性文件 +
 *       EXE 版本信息 + 包元数据），重命名也丢不掉；</li>
 *   <li><b>不能污染版本常量</b>：{@code MinecraftLauncher.LAUNCHER_VERSION} 是协议级
 *       的版本，构建日期之类的易变信息不该混进去。</li>
 * </ol>
 *
 * <p>构建脚本（{@code scripts/build.sh}）会在打包前往 resources 的
 * {@code META-INF/} 写一份；没有这个文件时（开发期直接 {@code javac} 的类目录）
 * 所有方法返回空串，界面不会显示「null」。
 */
public final class BuildInfo {

    /** 属性文件在类路径上的位置。 */
    private static final String RESOURCE = "/META-INF/build-info.properties";

    private static final Properties INFO = load();

    private BuildInfo() {
    }

    /** 构建时间（ISO-8601，空串表示开发版）。 */
    public static String buildTime() {
        return get("build.time");
    }

    /** 源码提交号（可含 {@code -dirty} 后缀）。 */
    public static String gitCommit() {
        return get("build.commit");
    }

    /** 发行渠道：{@code release} / {@code beta} / {@code dev}。 */
    public static String channel() {
        return get("build.channel");
    }

    /** 界面形态：{@code swing} / {@code tui} / {@code web} / {@code core}。 */
    public static String flavor() {
        return get("build.flavor");
    }

    /** 目标平台标识，如 {@code linux-x86_64}、{@code windows-x86_64}。 */
    public static String platform() {
        return get("build.platform");
    }

    /** 项目标识（写进发行物内部，重命名文件名也丢不掉）。 */
    public static String project() {
        String value = get("build.project");
        return value.isEmpty() ? "unfinished-strings" : value;
    }

    /** 作者/维护者标识，用于 EXE 版本信息与包元数据。 */
    public static String author() {
        String value = get("build.author");
        return value.isEmpty() ? "yvwenjiang" : value;
    }

    /**
     * 一行摘要，给日志用。开发版（没有属性文件）返回空串，调用方据此决定是否追加。
     */
    public static String describe() {
        String commit = gitCommit();
        String flavor = flavor();
        if (commit.isEmpty() && flavor.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        if (!flavor.isEmpty()) {
            out.append(flavor).append(' ');
        }
        if (!commit.isEmpty()) {
            out.append(commit);
        }
        String time = buildTime();
        if (!time.isEmpty()) {
            out.append(out.length() == 0 ? "" : " · ").append(time);
        }
        return out.toString().trim();
    }

    private static String get(String key) {
        String value = INFO.getProperty(key);
        return value == null ? "" : value.trim();
    }

    private static Properties load() {
        Properties properties = new Properties();
        InputStream in = null;
        try {
            in = BuildInfo.class.getResourceAsStream(RESOURCE);
            if (in != null) {
                properties.load(in);
            }
        } catch (Throwable ignored) {
            // 开发期没有这个文件是正常的
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (Exception ignored) {
                    // 忽略
                }
            }
        }
        return properties;
    }
}
