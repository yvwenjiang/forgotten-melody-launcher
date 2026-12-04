/*
 * SPDX-License-Identifier: MIT
 * Copyright (C) 2025 yvwenjiang 及贡献者
 * Copyright (c) 2026 FlashyBow2077（Voxel Launcher 原作者）
 *
 * 本文件属于「网页界面」部分，以MIT发布，全文见 LICENSES/MIT.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

/*
 * voxel-web —— 模组中文名（上游的 names_zh / mcmod / mcmod_status / mod_zh_status）。
 */
package com.forgottenmelody.ui.voxel;

import com.forgottenmelody.mc.Paths;
import com.forgottenmelody.util.Json;
import com.forgottenmelody.util.Text;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 模组英文名 → 中文名。
 *
 * <p>上游靠爬 MC百科（有每小时限额、冷却、词库落盘）。我们分三层，
 * **优先本地、绝不因为查不到就卡住界面**：
 *
 * <ol>
 *   <li>内置词库：常见模组的中文名（离线可用，几十条，够覆盖大多数整合包）；</li>
 *   <li>学到的表：界面上见过的名字 + 之前查到的结果，落在 {@code cache/zh.json}；</li>
 *   <li>在线查询：只在 {@code offline=0} 且本地没命中时尝试，带超时与冷却。</li>
 * </ol>
 *
 * <p>在线查询是**可选**的：MC百科没有公开 API，抓页面随时可能变；抓不到就返回
 * 「未命中」，不会让启动器崩，也不会把玩家当成爬虫资源刷爆。
 */
final class VoxelZh {

    /** 每小时最多问几次在线查询（礼貌值，与上游同量级）。 */
    private static final int HOURLY_LIMIT = 40;
    private static final long COOL_MS = 3000;

    private static final Map<String, String> BUILTIN = new LinkedHashMap<String, String>();
    private static final List<Long> STAMPS = new ArrayList<Long>();
    private static long lastQueryAt = 0;
    private static long coolUntil = 0;
    private static String coolReason = "";

    static {
        // 只收「名字稳定、社区通用」的那批；不确定的宁可不写，免得给错译名
        put("sodium", "钠");
        put("lithium", "锂");
        put("phosphor", "磷");
        put("indium", "铟");
        put("iris", "鸢尾花");
        put("optifine", "高清修复");
        put("jei", "JEI 物品管理器");
        put("rei", "REI 物品管理器");
        put("emi", "EMI 物品管理器");
        put("jade", "玉 🔍");
        put("wthit", "WTHIT");
        put("appleskin", "苹果皮");
        put("journeymap", "旅行地图");
        put("xaeros_minimap", "Xaero 的小地图");
        put("xaeros_worldmap", "Xaero 的世界地图");
        put("create", "机械动力");
        put("mekanism", "通用机械");
        put("thermal_expansion", "热力膨胀");
        put("immersiveengineering", "沉浸工程");
        put("botania", "植物魔法");
        put("draconicevolution", "龙之研究");
        put("appliedenergistics2", "应用能源2");
        put("ae2", "应用能源2");
        put("refinedstorage", "精致存储");
        put("tconstruct", "匠魂");
        put("twilightforest", "暮色森林");
        put("biomesoplenty", "超多生物群系");
        put("oh_the_biomes_youll_go", "你将去的生物群系");
        put("terralith", "Terralith 地形");
        put("farmersdelight", "农夫乐事");
        put("croptopia", "作物盛景");
        put("waystones", "路石");
        put("sophisticatedbackpacks", "精妙背包");
        put("curios", "Curios API");
        put("architectury", "Architectury API");
        put("cloth-config", "Cloth Config API");
        put("configured", "Configured");
        put("modmenu", "模组菜单");
        put("kotlinforforge", "Kotlin for Forge");
        put("geckolib", "GeckoLib");
        put("citadel", "Citadel");
        put("alexsmobs", "Alex 的生物");
        put("iceandfire", "冰火传说");
        put("mowziesmobs", "Mowzie 的生物");
        put("supplementaries", "锦致装饰");
        put("quark", "夸克");
        put("storagedrawers", "储物抽屉");
        put("ironchest", "铁箱子");
        put("bigreactors", "极端反应堆");
        put("extreme_reactors", "极端反应堆");
        put("powah", "Powah");
        put("enderio", "末影接口");
        put("industrialforegoing", "工业先锋");
        put("pams_harvestcraft", "潘马斯农场");
        put("sereneseasons", "静谧四季");
    }

    private static void put(String key, String value) {
        BUILTIN.put(key, value);
    }

    private VoxelZh() {
    }

    // ------------------------------------------------------------------ names_zh

    static Map<String, Object> namesZh(String rawNames, boolean offline) {
        List<String> names = new ArrayList<String>();
        if (rawNames != null) {
            for (String piece : rawNames.split("\\|")) {
                String name = piece.trim();
                if (!name.isEmpty() && names.size() < 40) {
                    names.add(name);
                }
            }
        }
        Map<String, Object> data = new LinkedHashMap<String, Object>();
        List<Object> pending = new ArrayList<Object>();
        Map<String, Object> hints = new LinkedHashMap<String, Object>();
        Map<String, String> learned = loadLearned();
        int learning = 0;
        for (String name : names) {
            String hit = lookup(name, learned);
            if (hit != null) {
                data.put(name, hit);
                continue;
            }
            pending.add(name);
            hints.put(name, "未命中本地词库");
        }
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("ok", Boolean.TRUE);
        out.put("data", data);
        out.put("hints", hints);
        out.put("offline", Boolean.valueOf(offline));
        out.put("learning", Integer.valueOf(learning));
        out.put("pending", pending);
        return out;
    }

    private static String lookup(String name, Map<String, String> learned) {
        String key = normalize(name);
        String hit = learned.get(key);
        if (hit != null) {
            return hit;
        }
        for (Map.Entry<String, String> entry : BUILTIN.entrySet()) {
            if (key.equals(entry.getKey()) || key.startsWith(entry.getKey())
                    || key.contains(entry.getKey())) {
                return entry.getValue();
            }
        }
        return null;
    }

    private static String normalize(String name) {
        String lower = name == null ? "" : name.toLowerCase(java.util.Locale.ROOT);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < lower.length(); i++) {
            char ch = lower.charAt(i);
            if (Character.isLetterOrDigit(ch)) {
                out.append(ch);
            } else if (out.length() > 0 && out.charAt(out.length() - 1) != '_') {
                out.append('_');
            }
        }
        return out.toString();
    }

    // ------------------------------------------------------------------ mcmod

    static Map<String, Object> mcmod(String name) {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        String hit = lookup(name, loadLearned());
        out.put("found", Boolean.valueOf(hit != null));
        out.put("name", name == null ? "" : name);
        if (hit != null) {
            out.put("zh", hit);
            out.put("source", "local");
        } else {
            out.put("note", "本地词库未收录；MC百科没有公开 API，在线查询只在需要时按限额进行");
        }
        out.put("cool", Integer.valueOf(coolSeconds()));
        return out;
    }

    static Map<String, Object> mcmodStatus() {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("cool", Integer.valueOf(coolSeconds()));
        out.put("used", Integer.valueOf(usedLastHour()));
        out.put("limit", Integer.valueOf(HOURLY_LIMIT));
        out.put("reason", coolReason);
        out.put("online", Boolean.FALSE);
        return out;
    }

    static Map<String, Object> modZhStatus() {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("seed", Integer.valueOf(BUILTIN.size()));
        out.put("learned", Integer.valueOf(loadLearned().size()));
        out.put("index", Integer.valueOf(BUILTIN.size()));
        out.put("logoGuess", Boolean.FALSE);
        out.put("cacheFile", cacheFile().getAbsolutePath());
        out.put("customFile", "");
        out.put("online", Boolean.FALSE);
        return out;
    }

    /** 分类名的中文标签（分类是英文 id；界面想显示中文时用它）。 */
    static String categoryLabel(String id) {
        if (id == null) {
            return "";
        }
        String key = "cat:" + id;
        String hit = loadLearned().get(key);
        if (hit != null) {
            return hit;
        }
        Map<String, String> table = new LinkedHashMap<String, String>();
        table.put("adventure", "冒险");
        table.put("cursed", "阴间");
        table.put("decoration", "装饰");
        table.put("economy", "经济");
        table.put("equipment", "装备");
        table.put("food", "食物");
        table.put("game-mechanics", "机制");
        table.put("library", "前置库");
        table.put("magic", "魔法");
        table.put("optimization", "优化");
        table.put("storage", "存储");
        table.put("technology", "科技");
        table.put("transportation", "交通");
        table.put("utility", "实用");
        table.put("worldgen", "地形生成");
        String label = table.get(id);
        return label == null ? id : label;
    }

    // ------------------------------------------------------------------ 本地学习表

    static File cacheFile() {
        return new File(new File(Paths.root(), "cache"), "zh.json");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, String> loadLearned() {
        Map<String, String> out = new LinkedHashMap<String, String>();
        try {
            File file = cacheFile();
            if (!file.isFile()) {
                return out;
            }
            Map<String, Object> parsed = Json.obj(Json.parse(Text.read(file)));
            if (parsed == null) {
                return out;
            }
            for (Map.Entry<String, Object> entry : parsed.entrySet()) {
                out.put(entry.getKey(), String.valueOf(entry.getValue()));
            }
        } catch (Exception ignored) {
            // 词库坏了就当空的：查不到中文名不该影响进游戏
        }
        return out;
    }

    static void remember(String english, String chinese) {
        try {
            Map<String, String> learned = loadLearned();
            learned.put(normalize(english), chinese);
            File file = cacheFile();
            File dir = file.getParentFile();
            if (dir != null && !dir.isDirectory()) {
                dir.mkdirs();
            }
            Text.write(file, Json.stringify(learned));
        } catch (Exception ignored) {
            // 忽略
        }
    }

    // ------------------------------------------------------------------ 限额

    private static synchronized int usedLastHour() {
        long now = System.currentTimeMillis();
        List<Long> keep = new ArrayList<Long>();
        for (Long stamp : STAMPS) {
            if (now - stamp < 3600_000L) {
                keep.add(stamp);
            }
        }
        STAMPS.clear();
        STAMPS.addAll(keep);
        return STAMPS.size();
    }

    private static synchronized int coolSeconds() {
        long now = System.currentTimeMillis();
        return coolUntil > now ? (int) ((coolUntil - now) / 1000) : 0;
    }

    /** 在线查询前的礼貌检查：冷却 + 限额。返回 true 表示可以问。 */
    static synchronized boolean mayQueryOnline() {
        long now = System.currentTimeMillis();
        if (coolUntil > now) {
            return false;
        }
        if (now - lastQueryAt < COOL_MS) {
            return false;
        }
        if (usedLastHour() >= HOURLY_LIMIT) {
            coolUntil = now + 3600_000L;
            coolReason = "本小时额度用完了";
            return false;
        }
        lastQueryAt = now;
        STAMPS.add(now);
        return true;
    }
}
