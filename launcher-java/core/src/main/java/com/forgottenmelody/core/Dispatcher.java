/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.core;

import com.forgottenmelody.util.Json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * JSON-RPC 2.0 分发器（白皮书 4.2 / 4.3）。
 *
 * <p>一个 {@code Dispatcher} 代表一个「客户端会话」：本地服务里每个 Socket 连接一个，
 * 插件系统里每个 Python 插件进程一个。会话携带自己的能力集合，
 * 每次调用先查白名单，不通过直接回 {@code capability_denied}。
 *
 * <p>不引第三方 JSON-RPC 库：报文形态就三种（请求 / 响应 / 通知），
 * 手写比引依赖更省体积，也更好排查。
 */
public final class Dispatcher {

    /** 权限不足。 */
    public static final int CAPABILITY_DENIED = -32010;
    /** 实例被占用（同一实例的安装 / 启动要串行）。 */
    public static final int INSTANCE_LOCKED = -32011;
    /** 目标不存在。 */
    public static final int NOT_FOUND = -32012;
    /** 操作失败（IO / 网络 / 校验）。 */
    public static final int FAILED = -32000;

    /** 方法实现。 */
    public interface Method {
        Object call(Map<String, Object> params) throws Exception;
    }

    private final String name;
    private final Set<String> capabilities;
    private final Map<String, Method> methods = new LinkedHashMap<String, Method>();
    private final Set<String> subscriptions = new LinkedHashSet<String>();
    private volatile boolean authenticated;
    private volatile String client = "";

    /**
     * @param name         会话名（"ui" / 插件 id / "socket#3"），只用于日志
     * @param capabilities 允许的能力；{@code null} 表示全权（本地服务客户端、内置 UI）
     */
    public Dispatcher(String name, Set<String> capabilities) {
        this.name = name == null ? "session" : name;
        this.capabilities = capabilities;
    }

    public String name() {
        return name;
    }

    public void setClient(String client) {
        this.client = client == null ? "" : client;
    }

    public String client() {
        return client;
    }

    public void setAuthenticated(boolean value) {
        this.authenticated = value;
    }

    public boolean authenticated() {
        return authenticated;
    }

    public boolean fullAccess() {
        return capabilities == null;
    }

    public void register(String method, Method implementation) {
        methods.put(method, implementation);
    }

    /** 本会话订阅的事件类型（空 = 未订阅，宿主不必推送）。 */
    public Set<String> subscriptions() {
        synchronized (methods) {
            // 读线程（推送）与插件线程（subscribe）并发访问，必须同步复制，
            // 否则可能读到订阅前的空集合（事件就丢了）。
            return new LinkedHashSet<String>(subscriptions);
        }
    }

    public void subscribe(String type) {
        if (type != null && !type.isEmpty()) {
            subscriptions.add(type);
        }
    }

    public void unsubscribe(String type) {
        subscriptions.remove(type);
    }

    /** 是否允许调用该方法（未声明能力一律拒绝；全权会话只看有没有注册）。 */
    /** 已注册的方法名（按注册顺序）；供 core.info 与插件自检用。 */
    public java.util.Set<String> registered() {
        synchronized (methods) {
            return new java.util.LinkedHashSet<String>(methods.keySet());
        }
    }

    public boolean allows(String method) {
        if (capabilities == null) {
            return true;
        }
        return Capabilities.allows(capabilities, method);
    }

    /**
     * 处理一条报文。
     *
     * @return 需要回写的响应（通知类返回 {@code null}）
     */
    public String handle(String requestJson) {
        Object id = null;
        try {
            Map<String, Object> request = Json.obj(Json.parse(requestJson));
            if (request == null) {
                return error(null, -32700, "parse_error：报文不是 JSON 对象");
            }
            id = request.get("id");
            String method = Json.str(request.get("method"), "");
            Map<String, Object> params = Json.obj(request.get("params"));
            if (params == null) {
                params = new LinkedHashMap<String, Object>();
            }
            if (method.isEmpty()) {
                return error(id, -32600, "invalid_request：缺少 method");
            }
            // 先查能力再查是否存在：越权调用统一回 capability_denied，
            // 别让插件通过错误码探测宿主到底有哪些方法
            if (!allows(method)) {
                return error(id, CAPABILITY_DENIED, "capability_denied：" + method);
            }
            if (!methods.containsKey(method)) {
                return error(id, -32601, "method_not_found：" + method);
            }
            Object result = methods.get(method).call(params);
            if (id == null) {
                return null;
            }
            return success(id, result);
        } catch (CapabilityException e) {
            return id == null ? null : error(id, e.code, e.getMessage());
        } catch (Exception e) {
            String message = e.getMessage() == null ? e.toString() : e.getMessage();
            return id == null ? null : error(id, FAILED, message);
        }
    }

    /** 成功响应。 */
    public static String success(Object id, Object result) {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("jsonrpc", "2.0");
        out.put("id", id);
        out.put("result", result == null ? new LinkedHashMap<String, Object>() : result);
        return Json.stringify(out);
    }

    /** 错误响应。 */
    public static String error(Object id, int code, String message) {
        Map<String, Object> error = new LinkedHashMap<String, Object>();
        error.put("code", code);
        error.put("message", message);
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("jsonrpc", "2.0");
        out.put("id", id);
        out.put("error", error);
        return Json.stringify(out);
    }

    /** 服务端推送的事件通知。 */
    public static String notification(String type, Object data) {
        Map<String, Object> params = new LinkedHashMap<String, Object>();
        params.put("type", type);
        params.put("data", data);
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("jsonrpc", "2.0");
        out.put("method", "event.emit");
        out.put("params", params);
        return Json.stringify(out);
    }

    /** 便捷：把结果包成列表（避免调用方到处 new）。 */
    public static List<Object> list(Object... values) {
        List<Object> out = new ArrayList<Object>();
        for (Object value : values) {
            out.add(value);
        }
        return out;
    }

    /** 带错误码的异常，供 {@link Method} 抛出。 */
    public static final class CapabilityException extends Exception {
        public final int code;

        public CapabilityException(int code, String message) {
            super(message);
            this.code = code;
        }
    }
}
