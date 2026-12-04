/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.mc;

import java.util.Locale;

/**
 * 简介文本清洗：把 CurseForge 的 **HTML** 与 Modrinth 的 **Markdown** 统一成
 * 适合 Swing 文本框显示的中文友好的纯文本。
 *
 * <p>修的问题：
 * <ul>
 *   <li>HTML 里的 {@code &amp;lt;} / {@code &#39;} / {@code &#x27;} 等实体原样露出；</li>
 *   <li>{@code <li>} 变成长长一行、{@code <h2>} 和正文粘在一起；</li>
 *   <li>{@code <script>/<style>} 的代码内容被当成正文；</li>
 *   <li>Markdown 的 {@code ## 标题}、{@code **粗体**}、{@code | 表格 |}、{@code ---} 分隔线、
 *       代码围栏 {@code ```} 全部原样显示；</li>
 *   <li>连续空行太多、行尾多余空格。</li>
 * </ul>
 */
public final class TextFormat {

    private TextFormat() {
    }

    /** 自动判断 HTML / Markdown 并清洗。 */
    public static String clean(String text) {
        if (text == null) {
            return "";
        }
        String value = text;
        if (looksLikeHtml(value)) {
            value = html(value);
        }
        value = markdown(value);
        return tidy(value);
    }

    static boolean looksLikeHtml(String text) {
        if (text == null) {
            return false;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        return lower.contains("<p>") || lower.contains("<br") || lower.contains("<div")
                || lower.contains("<ul") || lower.contains("<li") || lower.contains("<h1")
                || lower.contains("<h2") || lower.contains("<h3") || lower.contains("<img")
                || lower.contains("<strong") || lower.contains("<em") || lower.contains("<a href");
    }

    // ---------------------------------------------------------------- HTML

    /** HTML → 纯文本。 */
    public static String html(String html) {
        if (html == null) {
            return "";
        }
        String text = html;
        // 整段丢弃的标签（含内容）
        text = text.replaceAll("(?is)<script[^>]*>.*?</script>", " ");
        text = text.replaceAll("(?is)<style[^>]*>.*?</style>", " ");
        text = text.replaceAll("(?is)<head[^>]*>.*?</head>", " ");
        text = text.replaceAll("(?is)<!--.*?-->", " ");
        // 图片：用 alt 文本代替，没 alt 就丢掉
        text = text.replaceAll("(?is)<img[^>]*alt\\s*=\\s*\"([^\"]*)\"[^>]*>", " $1 ");
        text = text.replaceAll("(?is)<img[^>]*>", " ");
        // 代码块保留内容
        text = text.replaceAll("(?is)<pre[^>]*>", "\n");
        text = text.replaceAll("(?is)</pre>", "\n");
        // 结构标签 → 换行 / 项目符号
        text = text.replaceAll("(?is)<br\\s*/?>", "\n");
        text = text.replaceAll("(?is)</(p|div|section|article|tr|table|blockquote)>", "\n");
        text = text.replaceAll("(?is)<(p|div|section|article|tr|table|blockquote)[^>]*>", "\n");
        text = text.replaceAll("(?is)<li[^>]*>", "\n· ");
        text = text.replaceAll("(?is)</li>", "");
        text = text.replaceAll("(?is)<(h[1-6])[^>]*>", "\n\n");
        text = text.replaceAll("(?is)</h[1-6]>", "\n");
        text = text.replaceAll("(?is)<td[^>]*>", " | ");
        text = text.replaceAll("(?is)<th[^>]*>", " | ");
        text = text.replaceAll("(?is)</t[dh]>", " ");
        text = text.replaceAll("(?is)<hr[^>]*>", "\n---\n");
        // 其余标签直接去掉
        text = text.replaceAll("(?s)<[^>]+>", "");
        return entities(text);
    }

    /** HTML 实体（含数字实体）→ 字符。 */
    public static String entities(String text) {
        if (text == null) {
            return "";
        }
        String value = text.replace("&nbsp;", " ").replace("&amp;", "&")
                .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
                .replace("&apos;", "'").replace("&hellip;", "…").replace("&mdash;", "—")
                .replace("&ndash;", "–").replace("&middot;", "·").replace("&times;", "×")
                .replace("&laquo;", "«").replace("&raquo;", "»").replace("&copy;", "©")
                .replace("&reg;", "®").replace("&trade;", "™").replace("&deg;", "°")
                .replace("&bull;", "·").replace("&rsquo;", "’").replace("&lsquo;", "‘")
                .replace("&ldquo;", "“").replace("&rdquo;", "”");
        // 十进制实体
        java.util.regex.Matcher dec = java.util.regex.Pattern
                .compile("&#(\\d{1,6});").matcher(value);
        StringBuffer sb = new StringBuffer();
        while (dec.find()) {
            int code = Integer.parseInt(dec.group(1));
            dec.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(
                    code > 0 && code <= 0x10FFFF ? new String(Character.toChars(code)) : ""));
        }
        dec.appendTail(sb);
        value = sb.toString();
        // 十六进制实体
        java.util.regex.Matcher hex = java.util.regex.Pattern
                .compile("&#[xX]([0-9a-fA-F]{1,6});").matcher(value);
        sb = new StringBuffer();
        while (hex.find()) {
            int code = Integer.parseInt(hex.group(1), 16);
            hex.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(
                    code > 0 && code <= 0x10FFFF ? new String(Character.toChars(code)) : ""));
        }
        hex.appendTail(sb);
        return sb.toString();
    }

    // ---------------------------------------------------------------- Markdown

    /** Markdown → 纯文本。 */
    public static String markdown(String text) {
        if (text == null) {
            return "";
        }
        String value = text;
        // 代码围栏：保留里面的内容（去掉 ``` 行）
        value = value.replaceAll("(?m)^\\s*```.*$", "");
        value = value.replaceAll("(?m)^\\s*~~~.*$", "");
        // 图片 / 链接
        value = value.replaceAll("!\\[([^\\]]*)\\]\\([^)]*\\)", "$1");
        value = value.replaceAll("\\[([^\\]]*)\\]\\([^)]*\\)", "$1");
        // 引用 / 标题 / 分隔线 / 任务列表
        value = value.replaceAll("(?m)^[ \\t]{0,3}>[ \\t]?", "");
        value = value.replaceAll("(?m)^[ \\t]{0,3}#{1,6}[ \\t]*", "");
        value = value.replaceAll("(?m)^[ \\t]{0,3}([-*_])[ \\t]*\\1[ \\t]*\\1[-*_ \\t]*$", "");
        value = value.replaceAll("(?m)^[ \\t]*[-*+][ \\t]+\\[[ xX]\\][ \\t]+", "· ");
        // 表格对齐行（|---|---|）
        value = value.replaceAll("(?m)^[ \\t]*\\|?[ \\t]*:?-{2,}:?[ \\t]*(\\|[ \\t]*:?-{2,}:?[ \\t]*)*\\|?[ \\t]*$", "");
        // 表格分隔符 → 空格
        value = value.replaceAll("(?m)^[ \\t]*\\|(.+)\\|[ \\t]*$", " $1 ");
        value = value.replace("|", " ");
        // 强调 / 行内代码 / 删除线
        value = value.replaceAll("\\*\\*\\*([^*]+)\\*\\*\\*", "$1");
        value = value.replaceAll("\\*\\*([^*]+)\\*\\*", "$1");
        value = value.replaceAll("__([^_]+)__", "$1");
        value = value.replaceAll("(?<!\\w)\\*([^*\\n]+)\\*(?!\\w)", "$1");
        value = value.replaceAll("(?<!\\w)_([^_\\n]+)_(?!\\w)", "$1");
        value = value.replaceAll("~~([^~]+)~~", "$1");
        value = value.replaceAll("`([^`\\n]*)`", "$1");
        // 列表符号统一
        value = value.replaceAll("(?m)^[ \\t]*[-*+][ \\t]+", "· ");
        value = value.replaceAll("(?m)^[ \\t]*(\\d+)[.)][ \\t]+", "$1. ");
        // 转义字符
        value = value.replaceAll("\\\\([\\\\`*_{}\\[\\]()#+\\-.!|])", "$1");
        return entities(value);
    }

    // ---------------------------------------------------------------- 收尾

    /** 去掉行尾空格、压缩空行、去掉开头结尾空白。 */
    public static String tidy(String text) {
        if (text == null) {
            return "";
        }
        String value = text.replace("\r\n", "\n").replace('\r', '\n');
        value = value.replace('\u00a0', ' ').replace('\u200b', ' ');
        value = value.replaceAll("(?m)[ \\t]+$", "");
        value = value.replaceAll("(?m)^[ \\t]+", "");
        value = value.replaceAll("\n{3,}", "\n\n");
        value = value.replaceAll("[ \\t]{2,}", " ");
        return value.trim();
    }

    /** 给列表用的单行摘要（去掉换行、截断）。 */
    public static String oneLine(String text, int maxLength) {
        String value = tidy(clean(text)).replace('\n', ' ');
        value = value.replaceAll("\\s{2,}", " ");
        if (maxLength > 0 && value.length() > maxLength) {
            value = value.substring(0, maxLength) + "…";
        }
        return value;
    }
}
