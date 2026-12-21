/* SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 */
import com.forgottenmelody.api.FacadePlugins;
import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.core.Bootstrap;
import com.forgottenmelody.util.Json;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;

/** Online release smoke test; exercises the production download and Python launch path. */
public final class PluginStoreSmokeTest {
    public static void main(String[] args) throws Exception {
        Path home = Files.createTempDirectory(Files.createDirectories(Paths.get("build")), "plugin-store-").toRealPath();
        System.setProperty("melody.home", home.toString());
        ConfigStore config = new ConfigStore();
        config.setPluginDir(home.resolve("installed").toString());
        config.setPluginSystemEnabled(false);
        FacadePlugins store = new FacadePlugins(config);
        String id = "example-logic";
        try {
            check(store.catalog().size() >= 4, "at least four entries");
            store.installFromCatalog(id);
            check(Boolean.TRUE.equals(row(store).get("disabled")), "new plugin disabled");
            check(!Files.exists(home.resolve("installed/plugin_ipc.py")), "no per-directory SDK copy");
            store.setSystemEnabled(true);
            check(!"RUNNING".equals(row(store).get("state")), "disabled plugin did not start");
            store.setEnabled(id, true);
            Map<String, Object> running = row(store);
            check("RUNNING".equals(running.get("state")), "shared SDK handshake: " + running);
            store.setEnabled(id, false);
            check(Boolean.TRUE.equals(row(store).get("disabled")) && !"RUNNING".equals(row(store).get("state")), "disable stops plugin");
            store.uninstall(id);
            check(Json.list(store.installed().get("items")).isEmpty(), "uninstalled plugin no longer listed");
        } finally {
            Bootstrap.shutdown();
        }
    }

    private static Map<String, Object> row(FacadePlugins store) {
        return Json.obj(Json.list(store.installed().get("items")).get(0));
    }

    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
        System.out.println("OK " + label);
    }
}
