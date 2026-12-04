/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

/*
 * 插件 HTTP 接口登记处：插件把自己能处理的接口名登记进来，
 * 网页界面（或其它调用方）就能把请求转给它。
 */
package com.forgottenmelody.plugin;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 「插件补内核缺的能力」的登记处。
 *
 * <p>内核有些能力天生补不上：抓 MC百科、在线翻译、皮肤渲染、崩溃报告归纳……这些
 * 都不该进 1 MB 的发行包。做法是：插件在启动后调 {@code plugin.api.register}
 * 报上自己的本地 HTTP 地址和能处理的接口名；界面层（网页界面、将来的其它前端）
 * 遇到自己不认识的接口时先问这里。
 *
 * <p>约定：
 * <ul>
 *   <li>地址只允许回环（{@code http://127.0.0.1:port} / {@code localhost}），
 *       插件不许把自己登记成一个外部站点，否则界面会把令牌转给外面；</li>
 *   <li>{@code routes} 是接口名列表，支持前缀通配，如 {@code "skin/"}；</li>
 *   <li>后登记的覆盖先登记的（插件热重载时它会重新登记）；</li>
 *   <li>{@code pluginId} 用来在界面上说清「这个功能来自哪个插件」。</li>
 * </ul>
 */
public final class PluginApiRegistry {

    /** 一条登记：谁、在哪个地址、管哪些接口。 */
    public static final class Route {
        public String pluginId = "";
        public String base = "";
        public String title = "";
        public final Set<String> routes = new LinkedHashSet<String>();
        public long at = System.currentTimeMillis();

        public Map<String, Object> toJson() {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("plugin", pluginId);
            m.put("base", base);
            m.put("title", title);
            m.put("routes", new ArrayList<String>(routes));
            return m;
        }
    }

    private static final List<Route> ROUTES = new ArrayList<Route>();

    private PluginApiRegistry() {
    }

    /**
     * 登记（或更新）一个插件的接口。
     *
     * @throws IllegalArgumentException 地址不是回环，或接口名为空
     */
    public static synchronized Route register(String pluginId, String base, String title,
                                              List<String> routes) {
        if (!isLoopback(base)) {
            throw new IllegalArgumentException("插件接口地址只能是本机回环：" + base);
        }
        if (routes == null || routes.isEmpty()) {
            throw new IllegalArgumentException("没有登记任何接口");
        }
        Route route = null;
        for (Route existing : ROUTES) {
            if (existing.base.equals(base)) {
                route = existing;
                break;
            }
        }
        if (route == null) {
            route = new Route();
            route.base = base;
            ROUTES.add(route);
        }
        route.pluginId = pluginId == null ? "" : pluginId;
        route.title = title == null ? "" : title;
        route.at = System.currentTimeMillis();
        route.routes.clear();
        for (String name : routes) {
            String trimmed = name == null ? "" : name.trim();
            if (!trimmed.isEmpty()) {
                route.routes.add(trimmed);
            }
        }
        return route;
    }

    /** 撤销登记（插件停掉/被卸掉时）。 */
    public static synchronized void unregister(String base) {
        for (Route route : new ArrayList<Route>(ROUTES)) {
            if (route.base.equals(base)) {
                ROUTES.remove(route);
            }
        }
    }

    /** 找能处理这个接口的插件；没有就回 {@code null}。 */
    public static synchronized Route find(String endpoint) {
        String name = endpoint == null ? "" : endpoint;
        for (int i = ROUTES.size() - 1; i >= 0; i--) {
            Route route = ROUTES.get(i);
            if (route.routes.contains(name)) {
                return route;
            }
            for (String pattern : route.routes) {
                if (pattern.endsWith("/") && name.startsWith(pattern)) {
                    return route;
                }
            }
        }
        return null;
    }

    /** 全部登记（给「哪些功能来自插件」的界面用）。 */
    public static synchronized List<Object> list() {
        List<Object> out = new ArrayList<Object>();
        for (Route route : ROUTES) {
            out.add(route.toJson());
        }
        return out;
    }

    public static synchronized void clear() {
        ROUTES.clear();
    }

    /** 只认回环地址：插件不许把界面变成外部站点的转发器。 */
    public static boolean isLoopback(String base) {
        if (base == null) {
            return false;
        }
        String lower = base.toLowerCase(java.util.Locale.ROOT);
        if (!lower.startsWith("http://")) {
            return false;
        }
        String rest = lower.substring("http://".length());
        int slash = rest.indexOf('/');
        String host = slash < 0 ? rest : rest.substring(0, slash);
        int colon = host.lastIndexOf(':');
        if (colon >= 0) {
            host = host.substring(0, colon);
        }
        return "127.0.0.1".equals(host) || "localhost".equals(host) || "[::1]".equals(host)
                || "::1".equals(host);
    }
}
