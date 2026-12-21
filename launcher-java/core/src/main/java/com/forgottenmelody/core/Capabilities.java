/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 能力白名单（白皮书 5.3）。
 *
 * <p>插件在 {@code plugin.json} 里只声明它需要的能力，宿主按表换算成允许调用的方法；
 * 没声明的方法一律回 {@code capability_denied}，插件拿不到「顺手装个模组」之外的权力。
 *
 * <p>表本身是纯静态数据，方便单元测试。
 */
public final class Capabilities {

    /** 能力 → 允许的方法（前缀匹配，{@code *} 表示该命名空间全部）。 */
    private static final Map<String, String[]> TABLE = new LinkedHashMap<String, String[]>();

    static {
        // instance.read 同时允许读「核心信息 / 版本列表」：都是只读、不含令牌
        TABLE.put("instance.read", new String[]{"instance.scan", "instance.layout", "instance.get",
                "version.list", "core.ping", "core.info"});
        // 只读：把日志翻译成结论 / 瘦身喂给本地 AI；改不了任何文件
        TABLE.put("diagnose.read", new String[]{"diagnose.analyzeLog", "diagnose.digest"});
        // 导出脱敏诊断包（日志、退出信息、环境摘要）；单独列出，避免只读插件顺手写盘
        TABLE.put("diagnose.export", new String[]{"diagnose.export"});
        TABLE.put("instance.write", new String[]{"instance.create", "instance.delete", "instance.rename"});
        // 实例快照与回滚（只保存模组/配置等受管文件，默认不含存档；恢复前自动建回滚点）
        TABLE.put("instance.snapshot", new String[]{"snapshot.list", "snapshot.create",
                "snapshot.restore", "snapshot.delete"});
        TABLE.put("version.install", new String[]{"version.install", "version.repair",
                "version.verify"});
        TABLE.put("launch.execute", new String[]{"launch.plan", "launch.launch", "launch.stop",
                "launch.status"});
        TABLE.put("content.search", new String[]{"content.searchMods", "content.searchModpacks",
                "content.search"});
        TABLE.put("content.install", new String[]{"content.installMod", "content.installModpack"});
        // 只读查看实例内已安装内容与整合包描述
        TABLE.put("content.read", new String[]{"content.mods", "content.files", "content.counts",
                "modpack.describe"});
        // 启用/禁用或删除实例内容（会改磁盘，与只读分开）
        TABLE.put("content.manage", new String[]{"content.toggle", "content.delete"});
        // 整合包导出、升级预览与带自动回滚点的原地升级
        TABLE.put("content.transfer", new String[]{"modpack.export", "modpack.previewUpgrade",
                "modpack.upgrade"});
        TABLE.put("auth.read", new String[]{"auth.listAccounts", "auth.selected"});
        TABLE.put("auth.write", new String[]{"auth.startDeviceFlow", "auth.pollDeviceFlow"});
        TABLE.put("plugin.data", new String[]{"plugin.data.read", "plugin.data.write",
                "plugin.data.list"});
        TABLE.put("event.read", new String[]{"event.subscribe", "event.unsubscribe", "event.poll"});
        TABLE.put("plugin.ui", new String[]{"plugin.ui.open", "plugin.ui.close", "plugin.ui.register",
                "plugin.ui.unregister"});
        // 插件补内核缺的能力：把自己的本地 HTTP 接口登记给界面层。
        // 只允许回环地址（见 PluginApiRegistry.isLoopback）
        TABLE.put("plugin.api", new String[]{"plugin.api.register", "plugin.api.unregister",
                "plugin.api.list"});
    }

    private Capabilities() {
    }

    /** 全部已知能力。 */
    public static Set<String> known() {
        return new LinkedHashSet<String>(TABLE.keySet());
    }

    /** 一个能力允许的方法列表。 */
    public static List<String> methodsOf(String capability) {
        String[] methods = TABLE.get(capability);
        List<String> out = new ArrayList<String>();
        if (methods != null) {
            for (String method : methods) {
                out.add(method);
            }
        }
        return out;
    }

    /** 这组能力是否允许调用该方法。 */
    public static boolean allows(Set<String> capabilities, String method) {
        if (method == null) {
            return false;
        }
        for (String capability : capabilities) {
            String[] methods = TABLE.get(capability);
            if (methods == null) {
                continue;
            }
            for (String allowed : methods) {
                if (allowed.equals(method)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 把这组能力展开成方法清单（写进 initialize 报文，插件自己也能看到）。 */
    public static List<String> expand(Set<String> capabilities) {
        List<String> out = new ArrayList<String>();
        for (String capability : capabilities) {
            for (String method : methodsOf(capability)) {
                if (!out.contains(method)) {
                    out.add(method);
                }
            }
        }
        java.util.Collections.sort(out);
        return out;
    }
}
