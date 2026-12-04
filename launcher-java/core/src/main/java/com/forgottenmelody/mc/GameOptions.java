/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.mc;

import com.forgottenmelody.util.Text;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 启动前自动把游戏语言设为简体中文。
 *
 * <p>Minecraft 把语言记在游戏目录的 {@code options.txt} 里：
 * <ul>
 *   <li>1.11 及以后：{@code lang:zh_cn}（小写）；</li>
 *   <li>1.10 及更早：{@code lang:zh_CN}（带大写国家码）；</li>
 * </ul>
 * 同时打开 {@code forceUnicodeFont:true}，避免部分系统缺字时显示方框。
 *
 * <p>文件不存在时会创建一个最小可用的 {@code options.txt}；已有的其它设置原样保留。
 */
public final class GameOptions {

    private GameOptions() {
    }

    /**
     * 写入中文语言设置。
     *
     * @param instanceDir 游戏实际运行目录（版本隔离/整合包实例目录）
     * @param versionId   版本 ID，用于判断新旧语言代码
     * @return 是否成功写入
     */
    public static boolean applyChinese(File instanceDir, String versionId) {
        if (instanceDir == null) {
            return false;
        }
        if (!instanceDir.isDirectory() && !instanceDir.mkdirs()) {
            return false;
        }
        File file = new File(instanceDir, "options.txt");
        String lang = languageCode(versionId);
        List<String> lines = new ArrayList<String>();
        boolean hasLang = false;
        boolean hasFont = false;
        if (file.isFile()) {
            String text = Text.readOrNull(file);
            if (text != null) {
                for (String line : text.split("\r?\n", -1)) {
                    String trimmed = line.trim();
                    if (trimmed.startsWith("lang:")) {
                        lines.add("lang:" + lang);
                        hasLang = true;
                    } else if (trimmed.startsWith("forceUnicodeFont:")) {
                        lines.add("forceUnicodeFont:true");
                        hasFont = true;
                    } else if (!trimmed.isEmpty()) {
                        lines.add(line);
                    }
                }
            }
        }
        if (!hasLang) {
            lines.add("lang:" + lang);
        }
        if (!hasFont) {
            lines.add("forceUnicodeFont:true");
        }
        try {
            Text.write(file, String.join("\n", lines) + "\n");
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** 语言代码：1.11+ 用小写 zh_cn，旧版本用 zh_CN。 */
    static String languageCode(String versionId) {
        String base = Compatibility.baseVersion(versionId);
        if (base == null) {
            base = versionId;
        }
        try {
            if (base != null && Compatibility.compareVersion(base, "1.11") >= 0) {
                return "zh_cn";
            }
        } catch (Exception ignored) {
            // 解析失败就按旧版处理
        }
        return "zh_CN";
    }
}
