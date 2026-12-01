/*
 * 忘却的旋律启动器重制版 — Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
 * 全文见项目根目录 LICENSE；第三方组件与原版素材的版权说明见 NOTICE。
 *
 * 本程序不含任何担保，甚至不含适销性或特定用途适用性的默示担保。
 */

import com.forgottenmelody.mc.DownloadSources;
import com.forgottenmelody.mc.VersionManifest;
import java.util.List;

public final class ManifestSmoke {
    public static void main(String[] args) throws Exception {
        for (String id : new String[]{"bmclapi", "official"}) {
            long t = System.currentTimeMillis();
            List<VersionManifest.Entry> list = VersionManifest.fetch(false, DownloadSources.byId(id));
            System.out.println(id + " count=" + list.size() + " first=" + list.get(0).id
                    + " elapsed=" + (System.currentTimeMillis() - t));
            System.out.println("  url=" + list.get(0).url);
        }
    }
}
