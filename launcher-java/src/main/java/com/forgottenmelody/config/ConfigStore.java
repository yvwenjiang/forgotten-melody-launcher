package com.forgottenmelody.config;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Properties;

/**
 * 简单配置读写：以 Properties 文件形式保存在用户目录下，不引入第三方依赖。
 */
public final class ConfigStore {

    private static final String DIR_NAME = ".forgotten-melody";
    private static final String FILE_NAME = "config.properties";

    private final File file;
    private final Properties props = new Properties();

    public ConfigStore() {
        File dir = new File(System.getProperty("user.home"), DIR_NAME);
        this.file = new File(dir, FILE_NAME);
        load();
    }

    private void load() {
        if (file.isFile()) {
            try (InputStream in = new FileInputStream(file)) {
                props.load(in);
            } catch (IOException ignored) {
                // 配置损坏时回退到默认值。
            }
        }
    }

    public synchronized void save() {
        File dir = file.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) {
            return;
        }
        try (OutputStream out = new FileOutputStream(file)) {
            props.store(out, "forgotten-melody launcher config");
        } catch (IOException ignored) {
            // 写配置失败不影响启动器主流程。
        }
    }

    public String getLastUrl() {
        return props.getProperty("last.url", "");
    }

    public void setLastUrl(String url) {
        props.setProperty("last.url", url == null ? "" : url);
    }

    public String getLastSaveDir() {
        return props.getProperty("last.saveDir", System.getProperty("user.home"));
    }

    public void setLastSaveDir(String dir) {
        props.setProperty("last.saveDir", dir == null ? "" : dir);
    }

    public int getSegmentCount() {
        String v = props.getProperty("segments", "4");
        try {
            return Math.max(1, Math.min(32, Integer.parseInt(v)));
        } catch (NumberFormatException e) {
            return 4;
        }
    }

    public void setSegmentCount(int n) {
        props.setProperty("segments", String.valueOf(Math.max(1, Math.min(32, n))));
    }
}
