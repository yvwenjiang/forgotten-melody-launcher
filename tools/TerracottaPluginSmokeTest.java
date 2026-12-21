/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.core.Engine;
import com.forgottenmelody.plugin.PluginProcess;
import com.forgottenmelody.plugin.PluginSystem;
import com.forgottenmelody.util.Json;
import java.io.File;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

public final class TerracottaPluginSmokeTest {
    public static void main(String[] args) throws Exception {
        File home = Files.createTempDirectory(new File("build").toPath(), "terracotta-smoke-").toFile();
        System.setProperty("melody.home", home.getAbsolutePath());
        File pluginDir = new File(home, "plugins/terracotta-play");
        Files.createDirectories(pluginDir.toPath());
        Files.copy(new File(args[0], "plugin.json").toPath(), new File(pluginDir, "plugin.json").toPath());
        Files.copy(new File(args[0], "main.py").toPath(), new File(pluginDir, "main.py").toPath());
        ConfigStore config = new ConfigStore();
        PluginSystem system = new PluginSystem(new Engine(config), new File(home, "plugins").getAbsolutePath(), "");
        system.loadDisabled();
        system.setDisabledChecked("terracotta-play", false);
        system.startAll("");
        try {
            PluginProcess process = null;
            List<Map<String,Object>> items = java.util.Collections.emptyList();
            long deadline = System.currentTimeMillis() + 10000;
            while (System.currentTimeMillis() < deadline) {
                List<PluginProcess> rows = system.plugins();
                if (!rows.isEmpty()) {
                    process = rows.get(0);
                    if (process.running()) {
                        items = process.uiItems("web");
                        if (items.size() >= 6) break;
                    }
                }
                Thread.sleep(100);
            }
            if (process == null || !process.running()) throw new AssertionError("plugin did not start");
            if (items.size() != 6) throw new AssertionError("expected four buttons and two pages; got " + items.size());
            for (Map<String,Object> item : items) System.out.println(Json.stringify(item));
            if (!process.activateUi("web", "add")) throw new AssertionError("button activation rejected");
            System.out.println("陶瓦联机 SDK smoke test passed");
        } finally { system.shutdown(); }
    }
}
