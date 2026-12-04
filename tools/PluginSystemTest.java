/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.core.Engine;
import com.forgottenmelody.core.PluginStore;
import com.forgottenmelody.plugin.PluginProcess;
import com.forgottenmelody.plugin.PluginSystem;

import java.io.File;
import java.util.*;

/**
 * Python 插件端到端测试：真实拉起子进程 → initialize → 事件 → 数据落盘 → 关闭。
 *
 * <p>需要本机有 python3；没有时由 {@code scripts/plugin-test.sh} 直接跳过。
 */
public class PluginSystemTest {
    static int pass, fail;
    public static void main(String[] a) throws Exception {
        System.setProperty("user.home", "/tmp/plug-e2e");
        File plugins = new File("/tmp/plug-e2e/plugins");
        plugins.mkdirs();
        File repo = new File(System.getProperty("melody.plugins", "plugins"));
        copy(new File(repo, "example-logic-plugin"), new File(plugins, "example-logic-plugin"));
        copy(new File(repo, "plugin_ipc.py"), new File(plugins, "plugin_ipc.py"));

        ConfigStore config = new ConfigStore();
        Engine engine = new Engine(config);
        PluginSystem system = new PluginSystem(engine, plugins.getAbsolutePath(), "");
        System.out.println("Python: " + (system.python().isEmpty() ? PluginSystem.detectPython() : system.python()));
        int started = system.startAll("");
        List<PluginProcess> list = system.plugins();
        check(!list.isEmpty(), "扫描到插件：" + list.size());
        check(started == 1, "启动 1 个插件（实际 " + started + "）");
        PluginProcess plugin = list.get(0);
        StringBuilder log = new StringBuilder();
        for (String line : plugin.logLines()) log.append(line).append('\n');
        System.out.println("--- 插件日志 ---\n" + log.toString().trim());
        check(plugin.state() == PluginProcess.State.RUNNING, "插件状态 RUNNING");
        check(log.toString().contains("就绪"), "插件 initialize 完成（日志有「就绪」）");

        // 触发事件：插件应把计数写进自己的数据目录。
        // 不能直接断言「=1」——插件数据按 user.home 持久化，重复跑会累加；
        // 断言「比事件前大 1」才既能证明事件送达、又不依赖历史状态。
        PluginStore store = new PluginStore("example-logic");
        long before = asLong(store.read("count"));
        Map<String, Object> data = new LinkedHashMap<String, Object>();
        data.put("status", "launching");
        data.put("versionId", "1.20.1-forge-47.4.10");
        // 插件在子线程里 subscribe：initialize 回包 ≠ 已经订阅完成。
        // 因此事件要重发到「计数变化」为止（最多 5 秒），否则首次运行必然失败。
        long deadline = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < deadline
                && asLong(store.read("count")) == before) {
            engine.emit("launch.status", data);
            Thread.sleep(200);
        }
        Object count = store.read("count");
        check(asLong(count) > before,
                "插件收到 launch.status 并落盘（" + before + " → " + count + "）");

        // 反向验证：没订阅的事件不该被计上
        Map<String, Object> other = new LinkedHashMap<String, Object>();
        other.put("status", "idle");
        engine.emit("core.tick", other);
        Thread.sleep(400);
        check(asLong(store.read("count")) == asLong(count), "未订阅的事件不触发插件写盘");

        system.shutdown();
        check(!system.isRunning(), "shutdown 后插件系统停止");
        System.out.println("\n通过 " + pass + " 项，失败 " + fail + " 项");
        System.exit(fail == 0 ? 0 : 1);
    }

    static void copy(File from, File to) throws Exception {
        if (from.isDirectory()) {
            to.mkdirs();
            File[] children = from.listFiles();
            if (children != null) for (File c : children) copy(c, new File(to, c.getName()));
        } else {
            to.getParentFile().mkdirs();
            java.nio.file.Files.copy(from.toPath(), to.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
    }

    static long asLong(Object value) {
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        try {
            return Long.parseLong(String.valueOf(value).replaceAll("\\..*$", ""));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    static void check(boolean ok, String what) {
        if (ok) { pass++; System.out.println("  OK   " + what); }
        else { fail++; System.out.println("  FAIL " + what); }
    }
}
