/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import com.forgottenmelody.mc.*;
import com.forgottenmelody.util.Digest;
import java.io.File;
import java.util.List;

public final class ModFeatureTest {
    static final Modrinth.Listener L = new Modrinth.Listener() {
        public void onLog(String s) { System.out.println("   [log] " + s); }
        public void onStatus(String s) { System.out.println("   [status] " + s); }
    };

    public static void main(String[] args) throws Exception {
        File dir = new File(args[0]);
        dir.mkdirs();
        // 1. 排序 + 分页
        List<Modrinth.Project> page1 = Modrinth.search("", "fabric", "1.20.1", Modrinth.Sort.DOWNLOADS, 5, 0);
        List<Modrinth.Project> page2 = Modrinth.search("", "fabric", "1.20.1", Modrinth.Sort.DOWNLOADS, 5, 5);
        System.out.println("sort+page: " + page1.size() + " + " + page2.size()
                + " first=" + page1.get(0).title + " second=" + page2.get(0).title);

        // 2. 依赖安装（iris 依赖 sodium）
        List<Modrinth.Version> iris = Modrinth.versions("iris", "fabric", "1.20.1");
        Modrinth.Version v = Modrinth.newest(iris);
        System.out.println("iris=" + v.versionNumber + " deps=" + v.dependencies.size());
        List<File> files = Modrinth.installWithDependencies(v, dir, "fabric", "1.20.1", L, null, null);
        for (File f : files) System.out.println("   installed " + f.getName());

        // 3. 更新检查：把 iris 换成旧版本
        List<Modrinth.Version> older = Modrinth.versions("iris", "fabric", "1.20.1");
        if (older.size() > 2) {
            Modrinth.Version old = older.get(older.size() - 1);
            File oldFile = Modrinth.install(old, dir, null, null, null);
            System.out.println("   downgraded to " + oldFile.getName());
            if (v != null && v.fileUrl != null) {
                new File(dir, v.fileName).delete();
            }
        }
        List<Mods.ModFile> mods = Mods.list(dir);
        for (Mods.ModFile m : mods) {
            System.out.println("   mod " + m.label() + " | " + m.loader + " | sha1=" + Digest.sha1(m.file).substring(0, 8));
        }
        List<Modrinth.Update> updates = Modrinth.checkUpdates(mods, "fabric", "1.20.1", L);
        System.out.println("updates=" + updates.size());
        for (Modrinth.Update u : updates) System.out.println("   " + u + " file=" + u.latest.fileName);
    }
}
