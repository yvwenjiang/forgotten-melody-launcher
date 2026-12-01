/*
 * 忘却的旋律启动器重制版 — Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
 * 全文见项目根目录 LICENSE；第三方组件与原版素材的版权说明见 NOTICE。
 *
 * 本程序不含任何担保，甚至不含适销性或特定用途适用性的默示担保。
 */

import com.forgottenmelody.download.NativeCore;
import com.forgottenmelody.mc.DownloadSources;
import com.forgottenmelody.util.Json;

public final class NativeSmoke {
    public static void main(String[] args) {
        System.out.println("available=" + NativeCore.isAvailable());
        for (String id : new String[]{"bmclapi", "official"}) {
            long t = System.currentTimeMillis();
            String r = NativeCore.manifest(Json.stringify(DownloadSources.byId(id).toJson()), false);
            System.out.println(id + " elapsed=" + (System.currentTimeMillis() - t)
                    + " prefix=" + (r.length() > 120 ? r.substring(0, 120) : r));
        }
    }
}
