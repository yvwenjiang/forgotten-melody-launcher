/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import com.forgottenmelody.mc.CurseForge;
import com.forgottenmelody.mc.Dependencies;
import com.forgottenmelody.mc.Modrinth;
import com.forgottenmelody.mc.Mods;

import java.io.File;
import java.util.List;

/**
 * CurseForge 真实联网自检（默认跳过，设置 {@code CF_LIVE=1} 后运行）。
 *
 * <pre>
 *   CF_LIVE=1 java -Duser.home=/tmp/cf-live -cp &lt;classes&gt;:&lt;tools&gt; CurseForgeLiveTest [项目ID]
 * </pre>
 *
 * <p>验证三件事：
 * <ol>
 *   <li>没有 API Key 也能按项目 ID / 链接搜到项目（cfwidget）；</li>
 *   <li>文件列表按当前 MC 版本 + 加载器**过滤**（以前会拿到别的版本，装进游戏加载失败）；</li>
 *   <li>能真的下载到合法 jar 并读出加载器 / modid。</li>
 * </ol>
 */
public final class CurseForgeLiveTest {

    public static void main(String[] args) throws Exception {
        if (!"1".equals(System.getenv("CF_LIVE"))) {
            System.out.println("跳过（设置 CF_LIVE=1 才会联网测试）");
            return;
        }
        long projectId = args.length > 0 ? Long.parseLong(args[0]) : 238222L; // JEI
        String loader = args.length > 1 ? args[1] : "forge";
        String mc = args.length > 2 ? args[2] : "1.20.1";

        List<Modrinth.Project> found = CurseForge.search("", String.valueOf(projectId), loader, mc,
                "downloads", 0, 5);
        System.out.println("搜索：找到 " + found.size() + " 个"
                + (found.isEmpty() ? "" : " · " + found.get(0).title));
        if (found.isEmpty()) {
            System.out.println("FAIL 搜索为空");
            return;
        }
        List<Modrinth.Version> versions = CurseForge.files("", projectId, loader, mc);
        System.out.println("文件：" + versions.size() + " 个适配 " + mc + " / " + loader);
        int bad = 0;
        for (Modrinth.Version v : versions) {
            String gv = v.gameVersions == null ? "" : v.gameVersions;
            if (!gv.contains(mc) || !gv.toLowerCase().contains(loader)) {
                bad++;
            }
        }
        System.out.println(bad == 0 ? "OK   全部文件都是 " + mc + " / " + loader
                : "FAIL 有 " + bad + " 个文件版本不符");
        if (versions.isEmpty()) {
            return;
        }
        Modrinth.Version version = versions.get(0);
        File dir = new File(System.getProperty("java.io.tmpdir"), "cf-live");
        dir.mkdirs();
        File jar = CurseForge.download("", projectId, version.cfFileId, version.fileName,
                version.size, dir, null, null);
        Dependencies.Declared declared = Dependencies.read(jar);
        System.out.println("下载：" + jar.getName() + " " + jar.length() + " B"
                + " jar=" + Mods.looksLikeJar(jar)
                + " loader=" + (declared == null ? "?" : declared.loader)
                + " provides=" + (declared == null ? "?" : declared.provides));
    }
}
