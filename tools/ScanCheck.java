/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import com.forgottenmelody.mc.MinecraftLauncher;

import java.io.File;

/** 打印指定游戏目录下扫描到的已安装版本。 */
public final class ScanCheck {
    public static void main(String[] args) {
        for (String id : MinecraftLauncher.scanLocalVersions(new File(args[0]))) {
            System.out.println(id);
        }
    }
}
