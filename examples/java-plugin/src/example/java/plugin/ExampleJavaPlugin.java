/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package example.java.plugin;

import com.forgottenmelody.plugin.api.JavaPlugin;
import com.forgottenmelody.plugin.api.JavaPluginContext;

import java.util.LinkedHashMap;
import java.util.Map;

/** 进程内 Java 插件示例：调用核心、订阅事件、注册跨界面按钮与页面。 */
public class ExampleJavaPlugin implements JavaPlugin {

    private JavaPluginContext context;
    private volatile int events;
    private volatile int buttonCalls;

    @Override
    public void onLoad(final JavaPluginContext context) throws Exception {
        this.context = context;
        context.log("Java 示例已载入");
        Map<String, Object> params = new LinkedHashMap<String, Object>();
        Object info = context.call("core.info", params);
        context.writeData("info", info);
        context.writeData("events", Integer.valueOf(0));
        context.writeData("buttonCalls", Integer.valueOf(0));

        // 能力白名单仍然生效：未声明 content.manage 时会被拒绝。
        try {
            context.call("content.delete", new LinkedHashMap<String, Object>());
        } catch (Exception e) {
            context.writeData("denied", e.getMessage());
        }

        context.registerPage("java-status", "Java 示例状态", renderText(),
                "desktop", "retro", "web", "tui");
        context.registerButton("java-snapshot", "创建 Java 快照", target -> {
            buttonCalls++;
            try {
                context.writeData("buttonCalls", Integer.valueOf(buttonCalls));
                Object versionId = context.call("core.info",
                        new LinkedHashMap<String, Object>());
                String id = "";
                if (versionId instanceof Map) {
                    Object raw = ((Map<?, ?>) versionId).get("versionId");
                    id = raw == null ? "" : String.valueOf(raw);
                }
                Map<String, Object> p = new LinkedHashMap<String, Object>();
                p.put("versionId", id);
                p.put("label", "java-plugin-button");
                context.call("snapshot.create", p);
                context.writeData("lastButton", "ok:" + target);
            } catch (Exception e) {
                try {
                    context.writeData("lastButton", "error:" + e.getMessage());
                } catch (Exception ignored) {
                    // 忽略
                }
            }
            refreshPage();
        }, "desktop", "retro", "web", "tui");
        context.subscribe("launch.status", data -> {
            events++;
            try {
                context.writeData("events", Integer.valueOf(events));
                context.writeData("lastEvent", data);
            } catch (Exception ignored) {
                // 示例忽略数据写入失败
            }
            refreshPage();
        });
        refreshPage();
    }

    private void refreshPage() {
        context.registerPage("java-status", "Java 示例状态", renderText(),
                "desktop", "retro", "web", "tui");
    }

    private String renderText() {
        return "Java 进程内插件事例\n"
                + "已收到事件：" + events + "\n"
                + "按钮调用：" + buttonCalls + "\n"
                + "能力白名单仍生效；按钮会调用 snapshot.create。";
    }

    @Override
    public void onDisable() throws Exception {
        if (context != null) {
            context.writeData("disabled", Boolean.TRUE);
            context.log("Java 示例已停止");
        }
    }
}
