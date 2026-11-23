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

        // 触发事件：插件应把计数写进自己的数据目录
        Map<String, Object> data = new LinkedHashMap<String, Object>();
        data.put("status", "launched");
        data.put("versionId", "1.20.1-forge-47.4.10");
        engine.emit("launch.status", data);
        Thread.sleep(1200);
        Object count = new PluginStore("example-logic").read("count");
        check(count != null && String.valueOf(count).contains("1"), "插件调用 plugin.data.write 落盘：" + count);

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

    static void check(boolean ok, String what) {
        if (ok) { pass++; System.out.println("  OK   " + what); }
        else { fail++; System.out.println("  FAIL " + what); }
    }
}
