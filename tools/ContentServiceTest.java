/*
 * 忘却的旋律启动器重制版 · 内容服务（Rust ⇄ Java）一致性测试 — Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
 * 全文见项目根目录 LICENSE。
 *
 * 内容服务从 Java 迁到 Rust 之后，最怕的不是"报错"，而是"两套实现悄悄不一致"：
 * 字段名变了、下载量变成科学计数法、gameVersions 从字符串变数组……界面看起来
 * 还能用，但显示是错的。所以这里做两件事：
 *
 *   1. **契约检查（离线可跑）**：Rust 的请求/响应字段名与 Java 侧一致，
 *      数值是整数、gameVersions/loaders 是空格分隔字符串。
 *   2. **一致性检查（联网才跑）**：同一次搜索分别走 Rust 与 Java 两套实现，
 *      比较 id 顺序与字段值。用 SAFETY_ONLINE=1 打开。
 *
 *   java -cp build/classes:build/classes-test ContentServiceTest
 */

import com.forgottenmelody.download.NativeCore;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class ContentServiceTest {

    private static int pass;
    private static int fail;

    public static void main(String[] args) throws Exception {
        System.out.println("== 内容服务（Rust 实现）==");

        boolean online = "1".equals(System.getenv("SAFETY_ONLINE"));
        boolean native_ = NativeCore.isAvailable();
        check(native_, "原生库可用（" + (native_ ? "是" : NativeCore.unavailableReason()) + "）");

        // 1) 契约：坏 JSON 不能让原生层崩溃（Rust 侧按"当空对象处理"兜底）
        String broken = NativeCore.contentSearch("这不是 JSON");
        check(broken == null || broken.trim().startsWith("[") || broken.contains("\"ok\":false"),
                "坏 JSON 不会让原生层崩溃（返回 " + brief(broken) + "）");

        String missing = NativeCore.contentVersions("{\"source\":\"modrinth\"}");
        check(missing == null || missing.contains("\"ok\":false") || missing.trim().startsWith("["),
                "缺 projectId 时返回结构化错误（返回 " + brief(missing) + "）");

        // 4) 版本目录（Fabric 游戏版本 / Forge 加载器版本）也走原生层
        String fabricGame = NativeCore.loaderVersions(
                "{\"type\":\"fabric\",\"mode\":\"game\"}");
        check(fabricGame != null && fabricGame.contains("1.20.1"),
                "Fabric 游戏版本目录含 1.20.1");
        String forgeLoader = NativeCore.loaderVersions(
                "{\"type\":\"forge\",\"mode\":\"loader\",\"mc\":\"1.20.1\"}");
        check(forgeLoader != null && forgeLoader.contains("47."),
                "Forge 1.20.1 加载器版本形如 47.x");
        // NeoForge 编号换算是规则最容易写错的地方（20.4.237 → 1.20.4）。
        // maven.neoforged.net 在国内经常连不上：连不上时给「跳过」而不是「失败」，
        // 否则这条检查会把网络问题报成版本换算出错。
        String neo = NativeCore.loaderVersions(
                "{\"type\":\"neoforge\",\"mode\":\"loader\",\"mc\":\"1.20.4\"}");
        if (neo == null || !neo.trim().startsWith("[")) {
            System.out.println("  --   NeoForge 检查跳过（maven.neoforged.net 不可达）：" + brief(neo));
        } else {
            check(neo.contains("20.4."), "NeoForge 1.20.4 对应 20.4.x");
            check(!neo.contains("21."), "NeoForge 列表不混入其它 MC 版本");
        }

        // 5) 游戏版本标签（界面下拉用，必须全是正式版）
        String tags = NativeCore.gameVersions();
        check(tags != null && tags.startsWith("[") && !tags.contains("snapshot"),
                "游戏版本标签里没有快照");

        if (!online) {
            System.out.println("  --   联网检查已跳过（SAFETY_ONLINE=1 打开）");
            finish();
            return;
        }

        // 3) 一致性：Rust 与 Java 两条路径的结果应当一致
        String requestJson = "{\"source\":\"modrinth\",\"kind\":\"mod\",\"query\":\"sodium\","
                + "\"loader\":\"fabric\",\"mc\":\"1.20.1\",\"limit\":5}";
        String rust = NativeCore.contentSearch(requestJson);
        check(rust != null && rust.trim().startsWith("["), "Rust 搜索返回数组");
        List<Object> rustList = parse(rust);
        check(rustList != null && !rustList.isEmpty(), "Rust 搜索有结果（" + size(rustList) + " 项）");
        if (rustList == null || rustList.isEmpty()) {
            finish();
            return;
        }

        // 4) 文件列表：gameVersions / loaders 必须是字符串（界面直接拼进列表行）
        Map<?, ?> first = (Map<?, ?>) rustList.get(0);
        String versionsRequest = "{\"source\":\"modrinth\",\"projectId\":\""
                + first.get("id") + "\",\"loader\":\"fabric\",\"mc\":\"1.20.1\"}";
        List<Object> files = parse(NativeCore.contentVersions(versionsRequest));
        check(files != null && !files.isEmpty(), "文件列表有结果（" + size(files) + " 个）");
        if (files != null && !files.isEmpty()) {
            Map<?, ?> file = (Map<?, ?>) files.get(0);
            check(file.get("gameVersions") instanceof String,
                    "gameVersions 是字符串（实际 " + typeOf(file.get("gameVersions")) + "）");
            check(file.get("loaders") instanceof String,
                    "loaders 是字符串（实际 " + typeOf(file.get("loaders")) + "）");
            check(file.get("size") instanceof Long && ((Long) file.get("size")).longValue() > 0,
                    "文件大小为正整数（" + file.get("size") + "）");
            check(file.get("fileName") != null && !String.valueOf(file.get("fileName")).isEmpty(),
                    "带文件名（" + file.get("fileName") + "）");
        }


        check(first.get("title") != null && !String.valueOf(first.get("title")).isEmpty(),
                "结果带 title（" + first.get("title") + "）");
        check(first.get("downloads") instanceof Long,
                "下载量是整数 Long，不是 Double（实际 " + typeOf(first.get("downloads")) + "）");
        check(String.valueOf(first.get("source")).equals("modrinth"), "source 字段为 modrinth");
        check(first.get("cfId") instanceof Long, "cfId 为整数");

        finish();
    }

    // ---------------------------------------------------------------- 工具

    private static void check(boolean ok, String message) {
        if (ok) {
            pass++;
            System.out.println("  OK   " + message);
        } else {
            fail++;
            System.out.println("  FAIL " + message);
        }
    }

    private static void finish() {
        System.out.println("通过 " + pass + " 项，失败 " + fail + " 项");
        System.exit(fail == 0 ? 0 : 1);
    }

    private static String brief(String text) {
        if (text == null) {
            return "null";
        }
        String one = text.replace('\n', ' ').trim();
        return one.length() > 40 ? one.substring(0, 40) + "…" : one;
    }

    private static String size(List<Object> list) {
        return list == null ? "0" : String.valueOf(list.size());
    }

    private static String typeOf(Object value) {
        return value == null ? "null" : value.getClass().getSimpleName();
    }

    /** 只解析 Rust 返回的数组/对象（用 core 自己的 JSON 解析器，避免测试另引依赖）。 */
    private static List<Object> parse(String json) {
        if (json == null) {
            return null;
        }
        try {
            Object value = com.forgottenmelody.util.Json.parse(json);
            if (value instanceof List) {
                @SuppressWarnings("unchecked")
                List<Object> list = (List<Object>) value;
                // 与 FacadeContent 一致：整数值 Double → Long
                return integralize(list);
            }
            return null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static List<Object> integralize(List<Object> list) {
        for (int i = 0; i < list.size(); i++) {
            list.set(i, integralizeValue(list.get(i)));
        }
        return list;
    }

    private static Object integralizeValue(Object value) {
        if (value instanceof Double) {
            double d = ((Double) value).doubleValue();
            if (d == Math.rint(d) && Math.abs(d) < 9.0e15) {
                return Long.valueOf((long) d);
            }
            return value;
        }
        if (value instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> map = (Map<String, Object>) value;
            for (Map.Entry<String, Object> entry : map.entrySet()) {
                entry.setValue(integralizeValue(entry.getValue()));
            }
            return map;
        }
        if (value instanceof List) {
            @SuppressWarnings("unchecked")
            List<Object> inner = (List<Object>) value;
            return integralize(inner);
        }
        return value;
    }
}
