/* SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 */
import com.forgottenmelody.api.FacadePlugins;
import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.plugin.PluginSystem;
import com.forgottenmelody.util.Json;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.Map;

/** Test only: use the verified release, with an optional local ZIP mirror for offline runs. */
final class ExamplePluginFixture {
    static void install(PluginSystem system, String id) throws Exception {
        String mirror = System.getProperty("melody.example.archives", "");
        ConfigStore config = new ConfigStore();
        config.setPluginDir(system.dir().getAbsolutePath());
        if (mirror.isEmpty()) {
            new FacadePlugins(config).installFromCatalog(id);
        } else {
            try (InputStream in = ExamplePluginFixture.class.getResourceAsStream("/melody/plugin-catalog.json")) {
                if (in == null) throw new AssertionError("missing built-in catalog");
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                byte[] buffer = new byte[4096];
                for (int n; (n = in.read(buffer)) != -1;) out.write(buffer, 0, n);
                Map<String, Object> catalog = Json.obj(Json.parse(out.toString("UTF-8")));
                boolean found = false;
                for (Object raw : Json.list(catalog.get("plugins"))) {
                    Map<String, Object> row = Json.obj(raw);
                    if (!id.equals(row.get("id"))) continue;
                    String version = Json.str(row.get("version"));
                    Path archive = Paths.get(mirror, id + "-" + version + ".zip");
                    if (Files.size(archive) != Json.lng(row.get("size"), -1L)) throw new AssertionError("wrong size: " + archive);
                    byte[] digest = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(archive));
                    StringBuilder hex = new StringBuilder();
                    for (byte b : digest) hex.append(String.format("%02x", b & 255));
                    if (!hex.toString().equalsIgnoreCase(Json.str(row.get("sha256")))) throw new AssertionError("wrong digest: " + archive);
                    system.installDisabled(archive.toFile(), id, version);
                    found = true;
                    break;
                }
                if (!found) throw new AssertionError("missing entry: " + id);
            }
        }
        system.loadDisabled();
        if (!system.isDisabled(id)) throw new AssertionError("plugin was not installed disabled: " + id);
        system.setDisabledChecked(id, false);
    }
}
