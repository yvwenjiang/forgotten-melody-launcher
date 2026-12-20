/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import com.forgottenmelody.mc.ContentIndex;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 「已安装」索引的契约测试。
 *
 * <p>界面上的一个绿色小标签，底下有三件事必须站得住：
 * <ol>
 *   <li><b>确凿记录</b>：从启动器装的，装完能查回来，换了源（Modrinth↔CurseForge）也认得；</li>
 *   <li><b>名字兜底</b>：玩家自己丢进 {@code mods/} 的，靠「项目 slug 出现在文件名里」认，
 *       但短 slug（{@code ae2} 之类）不许乱认；</li>
 *   <li><b>删了就忘</b>：文件删掉后标记必须消失，不能赖着走。</li>
 * </ol>
 *
 * <p>还有一条容易忽略的：索引必须存在**数据目录**里，不能写进游戏目录——
 * 那里属于玩家和游戏本体。
 */
public final class ContentIndexTest {

    private static int pass = 0;
    private static int fail = 0;

    public static void main(String[] args) throws Exception {
        File home = Files.createTempDirectory(Files.createDirectories(new File("build").toPath()),
                "content-index-test-").toFile();
        System.setProperty("melody.home", home.getAbsolutePath());
        ContentIndex.reload();

        String instance = "1.20.1-fabric";

        // 1) 装完登记 → 能查回来
        ContentIndex.record(instance, "modrinth", "AANobbMI", "mod", "Sodium",
                "sodium-fabric-0.5.8.jar", "abc123", "0.5.8");
        Map<String, Object> hit = ContentIndex.find(instance, "modrinth", "AANobbMI");
        check(hit != null, "登记后能查到");
        check(hit != null && "sodium-fabric-0.5.8.jar".equals(hit.get("file")),
                "记录里有文件名", String.valueOf(hit == null ? "" : hit.get("file")));

        // 2) 换源也认（同一项目 Modrinth ↔ CurseForge）
        check(ContentIndex.find(instance, "curseforge", "AANobbMI") != null,
                "换源后仍认得出是同一个项目");

        // 3) 别的实例不该看见
        check(ContentIndex.find("别的实例", "modrinth", "AANobbMI") == null,
                "别的实例查不到（索引按实例分开）");

        // 4) 搜索结果打标：有记录的用记录，没记录的按名字猜
        Set<String> installed = new LinkedHashSet<String>();
        installed.add("sodium-fabric-0.5.8.jar");
        installed.add("iris-mc1.20.1-1.7.0.jar");
        installed.add("Lithium-fabric-0.11.3.jar");
        List<Object> results = new ArrayList<Object>();
        results.add(project("AANobbMI", "sodium", "Sodium"));
        results.add(project("YL57xq9U", "iris", "Iris Shaders"));
        results.add(project("gvQqBUqZ", "lithium", "Lithium"));
        results.add(project("P7dR8mSH", "fabric-api", "Fabric API"));
        results.add(project("X8bWJ0Eo", "ae2", "Applied Energistics 2"));
        ContentIndex.annotate(instance, "modrinth", "mod", results, installed);

        check(Boolean.TRUE.equals(map(results.get(0)).get("installed")), "有记录的标成已安装");
        check("record".equals(map(results.get(0)).get("installedBy")),
                "有记录的优先用记录");
        check(Boolean.TRUE.equals(map(results.get(1)).get("installed")), "按文件名认出 iris");
        check("name".equals(map(results.get(1)).get("installedBy")), "认出 iris 是靠文件名");
        check(Boolean.TRUE.equals(map(results.get(2)).get("installed")), "按文件名认出 lithium");
        check("Lithium-fabric-0.11.3.jar".equals(map(results.get(2)).get("installedFile")),
                "兜底匹配返回真实文件名（包括大小写和标点）");
        check(Boolean.FALSE.equals(map(results.get(3)).get("installed")),
                "没装的（fabric-api）不会被误标");
        // 短 slug 不猜：ae2 只有 3 个字符，不能因为文件名里碰巧有这几个字母就标已装
        check(Boolean.FALSE.equals(map(results.get(4)).get("installed")),
                "短 slug（ae2）不靠名字猜，避免误标");

        // 用同一批结果重新打标：禁用不等于删除，手动删掉文件则不能保留旧标记。
        installed.remove("sodium-fabric-0.5.8.jar");
        installed.add("sodium-fabric-0.5.8.jar.disabled");
        ContentIndex.annotate(instance, "modrinth", "mod", results, installed);
        check("record".equals(map(results.get(0)).get("installedBy"))
                        && "sodium-fabric-0.5.8.jar.disabled".equals(map(results.get(0)).get("installedFile")),
                "已禁用的模组仍命中安装记录，并显示当前文件名");
        installed.remove("sodium-fabric-0.5.8.jar.disabled");
        ContentIndex.annotate(instance, "modrinth", "mod", results, installed);
        check(Boolean.FALSE.equals(map(results.get(0)).get("installed"))
                        && !map(results.get(0)).containsKey("installedBy")
                        && !map(results.get(0)).containsKey("installedFile"),
                "手动删掉文件后，重复打标会清理旧字段");
        check(ContentIndex.find(instance, "modrinth", "AANobbMI") != null,
                "搜索核对文件不会改写历史记录");

        // 同源记录优先，文件不存在时才退回仍存在的换源记录；其他分类不能命中记录。
        ContentIndex.record(instance, "curseforge", "AANobbMI", "mod", "Sodium",
                "alternate.jar", "v2", "0.5.8");
        installed.add("alternate.jar");
        installed.add("sodium-fabric-0.5.8.jar");
        ContentIndex.annotate(instance, "modrinth", "mod", results, installed);
        check("sodium-fabric-0.5.8.jar".equals(map(results.get(0)).get("installedFile")),
                "两个来源均有文件时优先同源记录");
        installed.remove("sodium-fabric-0.5.8.jar");
        ContentIndex.annotate(instance, "modrinth", "mod", results, installed);
        check("record".equals(map(results.get(0)).get("installedBy"))
                        && "alternate.jar".equals(map(results.get(0)).get("installedFile")),
                "同源文件不存在时仍能命中换源记录");
        ContentIndex.annotate(instance, "modrinth", "shader", results, installed);
        check(Boolean.FALSE.equals(map(results.get(0)).get("installed")), "不跨内容分类匹配记录");

        // 5) 启动器删除 → 记录一起消失（标记不能赖着）
        ContentIndex.forgetFile(instance, "alternate.jar");
        ContentIndex.forgetFile(instance, "sodium-fabric-0.5.8.jar");
        check(ContentIndex.find(instance, "modrinth", "AANobbMI") == null,
                "删掉文件后记录也清了");
        List<Object> again = new ArrayList<Object>();
        again.add(project("AANobbMI", "sodium", "Sodium"));
        ContentIndex.annotate(instance, "modrinth", "mod", again,
                new LinkedHashSet<String>());
        check(Boolean.FALSE.equals(map(again.get(0)).get("installed")),
                "清掉记录后不再标已安装");

        // 6) 落盘：重新从磁盘读一遍还在
        ContentIndex.record(instance, "modrinth", "P7dR8mSH", "mod", "Fabric API",
                "fabric-api-0.92.2.jar", "v1", "0.92.2");
        ContentIndex.reload();
        check(ContentIndex.find(instance, "modrinth", "P7dR8mSH") != null,
                "重启后（重新读盘）记录还在");

        // 7) 存的地方是数据目录，不是游戏目录
        File index = ContentIndex.file();
        check(index.getAbsolutePath().startsWith(home.getAbsolutePath()),
                "索引存在数据目录下：" + index.getAbsolutePath());
        check(index.isFile(), "索引文件真的写出来了");
        String json = new String(Files.readAllBytes(index.toPath()), StandardCharsets.UTF_8);
        check(json.contains("fabric-api-0.92.2.jar"), "索引内容可读（是明文 JSON）");

        // 8) 记录列表给界面/排错用
        List<Object> records = ContentIndex.list(instance);
        check(records.size() == 1, "能列出这台实例的全部记录");
        check(ContentIndex.list("空实例").isEmpty(), "空实例记录列表为空");
        if (records.size() == 1) {
            map(records.get(0)).put("file", "changed-by-list.jar");
            Map<String, Object> entry = ContentIndex.find(instance, "modrinth", "P7dR8mSH");
            check(entry != null && "fabric-api-0.92.2.jar".equals(entry.get("file"))
                            && !entry.containsKey("key"),
                    "列表返回独立记录，且不会将显示用 key 写入缓存");
            if (entry != null) {
                entry.put("file", "changed-by-find.jar");
            }
            check("fabric-api-0.92.2.jar".equals(map(ContentIndex.find(instance, "modrinth", "P7dR8mSH"))
                    .get("file")), "查询返回独立记录");
        }

        deleteTree(home);
        System.out.println();
        System.out.println("结果：通过 " + pass + " 项，失败 " + fail + " 项");
        if (fail > 0) {
            System.exit(1);
        }
    }

    // ------------------------------------------------------------------ 小工具

    private static Map<String, Object> project(String id, String slug, String title) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("id", id);
        m.put("slug", slug);
        m.put("title", title);
        return m;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object raw) {
        return raw instanceof Map ? (Map<String, Object>) raw
                : new LinkedHashMap<String, Object>();
    }

    private static void check(boolean ok, String label) {
        check(ok, label, "");
    }

    private static void check(boolean ok, String label, String detail) {
        if (ok) {
            pass++;
            System.out.println("  OK   " + label);
        } else {
            fail++;
            System.out.println("  FAIL " + label + (detail.isEmpty() ? "" : "  ← " + detail));
        }
    }

    private static void deleteTree(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        try (java.util.stream.Stream<java.nio.file.Path> paths = Files.walk(file.toPath())) {
            paths.sorted(java.util.Comparator.reverseOrder())
                    .forEach((path) -> {
                        try {
                            Files.deleteIfExists(path);
                        } catch (Exception ignored) {
                            // 删不掉就算了
                        }
                    });
        } catch (Exception ignored) {
            // 同上
        }
    }
}
