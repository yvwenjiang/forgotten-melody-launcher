package com.forgottenmelody.mc;

import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.download.HttpUtil;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 启动失败后的「一键自动修复」。
 *
 * <p>按顺序做能自动化的事情，任何一步失败都不会中断后续步骤：
 * <ol>
 *   <li><b>文件校验</b>：核对版本 JSON / 客户端 / 运行库 / 资源，删除损坏文件；</li>
 *   <li><b>重新下载</b>：走正常安装链路补齐缺失文件（含版本 JSON 落盘）；</li>
 *   <li><b>补全模组依赖</b>：读取实例 mods 里的 jar 元数据，从 Modrinth 补装前置；</li>
 *   <li><b>修正 Java</b>：版本要求 Java 8/17/21 时自动挑一个合适的已安装 Java；
 *       没有就尝试用 Adoptium 自动下载；</li>
 *   <li><b>复检</b>：重新跑一次兼容性检查，给出结论。</li>
 * </ol>
 */
public final class AutoRepair {

    /** 单步结果。 */
    public static final class Step {
        public final String name;
        public final boolean ok;
        public final String detail;

        Step(String name, boolean ok, String detail) {
            this.name = name;
            this.ok = ok;
            this.detail = detail;
        }

        @Override
        public String toString() {
            return (ok ? "✔ " : "✘ ") + name + (detail == null || detail.isEmpty()
                    ? "" : "：" + detail);
        }
    }

    /** 修复报告。 */
    public static final class Report {
        public final List<Step> steps = new ArrayList<Step>();
        public boolean configChanged;
        public Compatibility.Report compatibility;

        public boolean allOk() {
            for (Step s : steps) {
                if (!s.ok) {
                    return false;
                }
            }
            return true;
        }

        public String summary() {
            int ok = 0;
            for (Step s : steps) {
                if (s.ok) {
                    ok++;
                }
            }
            return "自动修复完成：" + ok + "/" + steps.size() + " 项成功"
                    + (compatibility == null ? "" : "；" + compatibility.summary());
        }

        public String text() {
            StringBuilder sb = new StringBuilder();
            for (Step s : steps) {
                sb.append(s).append('\n');
            }
            if (compatibility != null) {
                sb.append('\n').append(compatibility.text());
            }
            return sb.toString().trim();
        }
    }

    /** 进度回调。 */
    public interface Listener {
        void onStatus(String text);

        void onProgress(long done, long total);

        void onLog(String line);
    }

    private AutoRepair() {
    }

    /**
     * 执行自动修复。
     *
     * @param cfg       启动配置（只用到 gameDir / versionId / source / segments / instanceDir）
     * @param config    启动器配置（可能需要写回 Java 路径）
     * @param versionId 目标版本
     */
    public static Report run(MinecraftLauncher.Config cfg, ConfigStore config, String versionId,
                             Listener l, HttpUtil.CancelCheck cancel) {
        Report report = new Report();
        File gameDir = cfg.gameDir;
        status(l, "正在校验文件完整性…");

        // 1. 完整性校验 + 删除损坏文件
        try {
            VersionIntegrity.Report integrity = VersionIntegrity.check(gameDir, versionId, false, null);
            int removed = VersionIntegrity.deleteBroken(integrity, new VersionIntegrity.Listener() {
                @Override
                public void onLog(String line) {
                    log(l, line);
                }

                @Override
                public void onProgress(int done, int total) {
                }

                @Override
                public boolean isCancelled() {
                    return cancel != null && cancel.isCancelled();
                }
            });
            if (integrity.isHealthy()) {
                report.steps.add(new Step("文件校验", true, integrity.checked + " 个文件正常"));
            } else {
                report.steps.add(new Step("文件校验", true,
                        "发现 " + integrity.problems.size() + " 处问题，已删除 " + removed + " 个损坏文件"));
            }
            log(l, integrity.text());
        } catch (Exception e) {
            report.steps.add(new Step("文件校验", false, brief(e.getMessage())));
        }

        // 2. 重新下载缺失/损坏文件
        status(l, "正在补齐缺失文件…");
        try {
            MinecraftLauncher.Config downloadCfg = cfg;
            downloadCfg.versionId = versionId;
            MinecraftLauncher.prepare(downloadCfg, new MinecraftLauncher.Listener() {
                @Override
                public void onLog(String line) {
                    log(l, line);
                }

                @Override
                public void onStatus(String text) {
                    status(l, text);
                }

                @Override
                public void onProgress(long done, long total) {
                    if (l != null) {
                        l.onProgress(done, total);
                    }
                }
            }, cancel);
            report.steps.add(new Step("重新下载", true, "版本文件已就绪"));
        } catch (Exception e) {
            report.steps.add(new Step("重新下载", false, brief(e.getMessage())));
        }

        // 3. 补全模组依赖
        try {
            String instance = config == null ? null : config.getInstanceDir(versionId);
            File instanceDir = Isolation.resolve(gameDir, versionId, instance,
                    config == null ? "full" : config.getIsolation());
            File modsDir = new File(instanceDir, "mods");
            if (modsDir.isDirectory() && Mods.list(modsDir) != null && !Mods.list(modsDir).isEmpty()) {
                status(l, "正在检查模组依赖…");
                String loader = Mods.loaderOf(gameDir, versionId);
                String mc = Mods.mcVersionOf(gameDir, versionId);
                Modrinth.Completion completion = Modrinth.completeDependencies(modsDir, loader, mc,
                        new Modrinth.Listener() {
                            @Override
                            public void onLog(String line) {
                                log(l, line);
                            }

                            @Override
                            public void onStatus(String text) {
                                status(l, text);
                            }
                        }, new HttpUtil.ProgressCallback() {
                            @Override
                            public void onProgress(long done, long total) {
                                if (l != null) {
                                    l.onProgress(done, total);
                                }
                            }
                        }, cancel);
                report.steps.add(new Step("模组依赖", true,
                        completion.installed.isEmpty() ? "依赖已齐全"
                                : "补装 " + completion.installed.size() + " 个前置"));
            } else {
                report.steps.add(new Step("模组依赖", true, "没有模组，跳过"));
            }
        } catch (Exception e) {
            report.steps.add(new Step("模组依赖", false, brief(e.getMessage())));
        }

        // 4. Java 版本修正（必要时自动下载）
        status(l, "正在检查 Java…");
        try {
            int required = Compatibility.requiredJava(gameDir, versionId);
            String configured = config == null ? cfg.javaPath : config.getJavaPath();
            JavaRuntime current = JavaRuntime.forVersion(configured, required);
            boolean bad = current == null
                    || (required > 0 && current.major < required)
                    || (Compatibility.strictJava(versionId) == 8 && current.major > 8);
            if (!bad) {
                report.steps.add(new Step("Java 版本", true,
                        "Java " + current.major + " 满足要求"));
            } else {
                JavaRuntime better = JavaRuntime.bestFor(required);
                if (better != null && better.major >= required
                        && !(Compatibility.strictJava(versionId) == 8 && better.major > 8)) {
                    if (config != null) {
                        config.setJavaPath(better.path);
                        config.save();
                        report.configChanged = true;
                    }
                    report.steps.add(new Step("Java 版本", true,
                            "已切换为 Java " + better.major + "（" + better.path + "）"));
                } else {
                    File downloaded = JavaDownloader.installed(required);
                    if (downloaded == null) {
                        status(l, "没有合适的 Java，正在下载 Java " + Math.max(8, required) + "…");
                        try {
                            downloaded = JavaDownloader.download(Math.max(8, required),
                                    new JavaDownloader.Listener() {
                                        @Override
                                        public void onStatus(String text) {
                                            status(l, text);
                                        }

                                        @Override
                                        public void onProgress(long done, long total) {
                                            if (l != null) {
                                                l.onProgress(done, total);
                                            }
                                        }

                                        @Override
                                        public void onLog(String line) {
                                            log(l, line);
                                        }
                                    }, cancel);
                        } catch (Exception e) {
                            log(l, "下载 Java 失败：" + e.getMessage());
                        }
                    }
                    if (downloaded != null) {
                        if (config != null) {
                            config.setJavaPath(downloaded.getAbsolutePath());
                            config.save();
                            report.configChanged = true;
                        }
                        report.steps.add(new Step("Java 版本", true,
                                "已下载并切换到 " + downloaded.getAbsolutePath()));
                    } else {
                        report.steps.add(new Step("Java 版本", false,
                                "需要 Java " + Math.max(8, required) + "，自动下载失败，请手动安装"));
                    }
                }
            }
        } catch (Exception e) {
            report.steps.add(new Step("Java 版本", false, brief(e.getMessage())));
        }

        // 5. 复检
        try {
            int required = Compatibility.requiredJava(gameDir, versionId);
            String configured = config == null ? cfg.javaPath : config.getJavaPath();
            report.compatibility = Compatibility.check(gameDir, versionId,
                    JavaRuntime.forVersion(configured, required),
                    config == null ? cfg.memoryMB : config.getMemoryMb());
        } catch (Exception ignored) {
            // 复检失败不影响修复结果
        }
        status(l, report.summary());
        return report;
    }

    private static void status(Listener l, String text) {
        if (l != null) {
            l.onStatus(text);
        }
    }

    private static void log(Listener l, String line) {
        if (l != null && line != null) {
            l.onLog(line);
        }
    }

    private static String brief(String msg) {
        if (msg == null) {
            return "";
        }
        String s = msg.replace('\n', ' ').trim();
        return s.length() > 160 ? s.substring(0, 160) + "…" : s;
    }
}
