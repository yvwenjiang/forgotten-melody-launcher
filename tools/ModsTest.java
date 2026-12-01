/*
 * 忘却的旋律启动器重制版 — Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
 * 全文见项目根目录 LICENSE；第三方组件与原版素材的版权说明见 NOTICE。
 *
 * 本程序不含任何担保，甚至不含适销性或特定用途适用性的默示担保。
 */

import com.forgottenmelody.mc.*;
import java.io.File;
import java.util.List;

public final class ModsTest {
    public static void main(String[] args) throws Exception {
        String mode = args.length > 0 ? args[0] : "download";
        if ("download".equals(mode)) {
            List<Modrinth.Project> hits = Modrinth.search("sodium", "fabric", "1.20.1", 5);
            System.out.println("search=" + hits.size());
            for (Modrinth.Project p : hits) {
                System.out.println("  " + p.slug + " | " + p.title + " | " + p.downloads + " | " + p.description);
            }
            if (hits.isEmpty()) return;
            Modrinth.Project p = hits.get(0);
            List<Modrinth.Version> versions = Modrinth.versions(p.slug, "fabric", "1.20.1");
            System.out.println("versions=" + versions.size());
            Modrinth.Version v = Modrinth.newest(versions);
            System.out.println("pick=" + v.versionNumber + " file=" + v.fileName + " size=" + v.size);
            File dir = new File(args[1]);
            File file = Modrinth.install(v, dir, null, null, null);
            System.out.println("installed=" + file + " len=" + file.length());
            List<Mods.ModFile> mods = Mods.list(dir);
            for (Mods.ModFile m : mods) {
                System.out.println("  mod: " + m.name + " | " + m.version + " | " + m.loader
                        + " | enabled=" + m.enabled + " | " + m.fileName());
            }
            Mods.ModFile m = mods.get(0);
            System.out.println("disable=" + Mods.setEnabled(m, false) + " -> " + m.file.getName());
            System.out.println("list after disable=" + Mods.list(dir).get(0).enabled);
            System.out.println("enable=" + Mods.setEnabled(m, true) + " -> " + m.file.getName());
            System.out.println("delete=" + Mods.delete(m) + " exists=" + m.file.exists());
        } else if ("inspect".equals(mode)) {
            for (Mods.ModFile m : Mods.list(new File(args[1]))) {
                System.out.println(m.label() + " | " + m.loader + " | " + m.fileName()
                        + " | " + m.description);
            }
        }
    }
}
