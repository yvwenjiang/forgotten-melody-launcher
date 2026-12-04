/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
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
