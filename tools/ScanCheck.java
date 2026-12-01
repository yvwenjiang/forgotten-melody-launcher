/*
 * 忘却的旋律启动器重制版 — Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
 * 全文见项目根目录 LICENSE；第三方组件与原版素材的版权说明见 NOTICE。
 *
 * 本程序不含任何担保，甚至不含适销性或特定用途适用性的默示担保。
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
