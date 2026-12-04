/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.mc;

import com.forgottenmelody.config.ConfigStore;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 实例文件夹「自动整理 / 修复」：
 *
 * <ul>
 *   <li>切换「版本隔离」时，把模组/配置/存档等自动搬到新的位置；</li>
 *   <li>扫描历史遗留的混乱目录（根目录与版本目录各有一份 mods、实例里套了
 *       {@code .minecraft/}、关了隔离但模组还在版本目录里……），逐条列出可选修复；</li>
 *   <li>重命名实例文件夹（含整合包实例），同步更新启动器里的实例路径。</li>
 * </ul>
 *
 * <p>移动一律走 {@link FileOps#move}（rename 优先，跨分区复制 + 删除），
 * 目标已存在的文件**不覆盖**，只补齐缺失项，所以整理过程不会破坏已有存档/配置。
 */
public final class InstanceLayout {

    /** 会被整理的游戏数据（相对游戏目录）。顺序也是移动顺序。 */
    public static final String[] MANAGED = {
            "mods", "config", "defaultconfigs", "kubejs", "scripts", "resourcepacks",
            "shaderpacks", "datapacks", "patchouli_books", "global_packs", "saves",
            "screenshots", "shaderpacks", "options.txt", "servers.dat"
    };

    /** 日志回调。 */
    public interface Listener {
        void log(String message);
    }

    /** 一条可修复的问题。 */
    public static final class Problem {
        public final String title;
        public final String detail;
        public final File from;
        public final File to;
        public boolean selected = true;

        Problem(String title, String detail, File from, File to) {
            this.title = title;
            this.detail = detail;
            this.from = from;
            this.to = to;
        }

        /** 应用这条修复。 */
        public boolean fix() {
            return FileOps.move(from, to);
        }
    }

    private InstanceLayout() {
    }

    /** 某个版本当前实际使用的游戏目录。 */
    public static File activeDir(File gameDir, String versionId, String mode, String instancePath) {
        return Isolation.resolve(gameDir, versionId, instancePath, mode);
    }

    /**
     * 扫描文件夹布局问题（不修改任何文件）。
     */
    public static List<Problem> analyze(File gameDir, String versionId, String mode,
                                        String instancePath) {
        List<Problem> problems = new ArrayList<Problem>();
        if (gameDir == null || !gameDir.isDirectory()) {
            return problems;
        }
        // 调用方没给实例路径时，用配置里记录的实例目录（重命名/整合包都会写这里）
        if ((instancePath == null || instancePath.trim().isEmpty())
                && versionId != null && !versionId.isEmpty()) {
            instancePath = new ConfigStore().getInstanceDir(versionId);
        }
        File active = activeDir(gameDir, versionId, mode, instancePath);
        String activePath = path(active);
        String rootPath = path(gameDir);
        boolean isolated = !activePath.equals(rootPath);

        // 1) 实例目录里还套着 .minecraft / minecraft（多数是从 Prism/MultiMC 导入的）
        for (String nested : new String[]{".minecraft", "minecraft"}) {
            File sub = new File(active, nested);
            if (!sub.isDirectory() || path(sub).equals(rootPath)) {
                continue;
            }
            for (String name : MANAGED) {
                File source = new File(sub, name);
                if (!source.exists()) {
                    continue;
                }
                problems.add(new Problem(
                        "实例里套了一层 " + nested + "/",
                        "把 " + nested + "/" + name + " 移到 " + active.getName() + "/ 下",
                        source, new File(active, name)));
            }
        }

        // 2) 隔离已开启，但文件还留在游戏根目录
        if (isolated) {
            for (String name : MANAGED) {
                File source = new File(gameDir, name);
                if (!source.exists()) {
                    continue;
                }
                File target = new File(active, name);
                if (target.exists() && source.isDirectory()) {
                    if (sameFiles(source, target)) {
                        continue;
                    }
                    problems.add(new Problem(
                            "游戏根目录与实例各有一份 " + name + "/",
                            "合并 " + name + "/ 到实例 " + active.getName() + "（不覆盖已有文件）",
                            source, target));
                } else {
                    problems.add(new Problem(
                            "隔离开启但 " + name + " 还在游戏根目录",
                            "移动到实例 " + active.getName() + "/",
                            source, target));
                }
            }
        } else if (versionId != null && !versionId.isEmpty()) {
            // 3) 隔离关闭，但模组等还留在 versions/<id>/ 里
            File versionDir = new File(new File(gameDir, "versions"), versionId);
            if (versionDir.isDirectory()) {
                for (String name : MANAGED) {
                    File source = new File(versionDir, name);
                    if (!source.exists()) {
                        continue;
                    }
                    problems.add(new Problem(
                            "隔离已关闭但 versions/" + versionId + "/" + name + " 仍有数据",
                            "移动到游戏根目录（所有版本共享）",
                            source, new File(gameDir, name)));
                }
            }
        }
        return problems;
    }

    /** 应用给定问题清单，返回成功处理的数量。 */
    public static int fix(List<Problem> problems, Listener log) {
        int done = 0;
        for (Problem problem : problems) {
            if (!problem.selected) {
                continue;
            }
            boolean ok = problem.fix();
            if (log != null) {
                log.log((ok ? "已整理：" : "跳过：") + problem.detail);
            }
            if (ok) {
                done++;
            }
        }
        return done;
    }

    /**
     * 一键整理（切换隔离模式后调用）。
     *
     * @return 处理的问题数量
     */
    public static int organize(File gameDir, String versionId, String mode, String instancePath,
                               Listener log) {
        return organize(gameDir, versionId, mode, instancePath,
                new ConfigStore().getModSort(), log);
    }

    /**
     * 一键整理。
     *
     * @param sortMods 是否先按模组声明的 MC 版本分流（实验室功能）
     */
    public static int organize(File gameDir, String versionId, String mode, String instancePath,
                               boolean sortMods, Listener log) {
        if (sortMods && !Isolation.OFF.equals(Isolation.normalize(mode))) {
            // 共享 mods 里有不同版本的模组时，先各回各家，别一股脑塞进当前实例
            List<ModSorter.Plan> plans = ModSorter.plan(gameDir, new File(gameDir, "mods"));
            if (!plans.isEmpty()) {
                if (log != null) {
                    log.log("按版本分流模组：" + ModSorter.summary(plans));
                }
                int sorted = ModSorter.apply(gameDir, plans, log == null ? null
                        : new ModSorter.Listener() {
                            @Override
                            public void log(String message) {
                                log.log(message);
                            }
                        });
                if (sorted > 0 && log != null) {
                    log.log("已按版本分流 " + sorted + " 个模组");
                }
            }
        }
        List<Problem> problems = analyze(gameDir, versionId, mode, instancePath);
        if (problems.isEmpty()) {
            if (log != null) {
                log.log("实例文件夹布局正常，无需整理");
            }
            return 0;
        }
        int done = fix(problems, log);
        if (log != null) {
            log.log("实例文件夹整理完成：处理 " + done + " 项");
        }
        return done;
    }

    /**
     * 重命名实例文件夹（普通版本与整合包实例都适用）。
     *
     * <p>只改实例目录名，版本 ID 不变；新名字写回 {@code [instance]} 配置，
     * 启动时通过 {@link Isolation#resolve} 找到新目录。
     *
     * @return 新的实例目录；失败返回 null（名字非法 / 目标已存在 / 移动失败）
     */
    public static File rename(File gameDir, String versionId, String newName, ConfigStore config,
                              Listener log) {
        String safe = sanitize(newName);
        if (safe.isEmpty() || versionId == null || versionId.isEmpty()) {
            return null;
        }
        File current = activeDir(gameDir, versionId, config.getIsolation(),
                config.getInstanceDir(versionId));
        if (path(current).equals(path(gameDir))) {
            // 关闭隔离时「当前实例」就是游戏根目录，重命名等于把 .minecraft 整个搬走
            log(log, "当前版本没有独立实例文件夹（隔离已关闭 / 未设置），不能重命名");
            return null;
        }
        if (!current.isDirectory()) {
            current.mkdirs();
        }
        // 实例目录统一放到启动器自己的 instances/ 下：版本目录 versions/<id> 里的
        // JSON / jar 不能动（启动器按 ID 找它们）。
        File target = new File(Paths.instances(), safe);
        if (path(target).equals(path(current))) {
            log(log, "实例名没有变化：" + safe);
            return current;
        }
        if (target.exists()) {
            log(log, "同名文件夹已存在，取消重命名：" + target.getName());
            return null;
        }
        if (!moveInstanceData(current, target, versionId)) {
            log(log, "重命名失败：" + current.getName() + " -> " + target.getName());
            return null;
        }
        config.setInstanceDir(versionId, relative(gameDir, target));
        config.save();
        log(log, "实例文件夹已重命名：" + current.getName() + " -> " + target.getName());
        return target;
    }

    /**
     * 把实例数据（mods/config/存档…）搬到新目录，**跳过版本 JSON / client jar**，
     * 避免把 {@code versions/<id>} 从版本目录搬走导致版本消失。
     */
    private static boolean moveInstanceData(File from, File to, String versionId) {
        if (path(from).equals(path(to))) {
            return true;
        }
        if (!to.isDirectory() && !to.mkdirs()) {
            return false;
        }
        File[] children = from.listFiles();
        if (children == null) {
            return true;
        }
        boolean moved = false;
        boolean fromIsVersionDir = from.getParentFile() != null
                && "versions".equalsIgnoreCase(from.getParentFile().getName());
        for (File child : children) {
            String name = child.getName();
            if (fromIsVersionDir) {
                if (name.equals(versionId + ".json") || name.equals(versionId + ".jar")
                        || name.startsWith(".mclauncher")) {
                    // 版本 JSON / client jar / 安装记录 / 克隆标记都由启动器维护，留在 versions/ 下
                    continue;
                }
            }
            if (FileOps.move(child, new File(to, name))) {
                moved = true;
            }
        }
        if (fromIsVersionDir) {
            FileOps.deleteEmpty(from);
        }
        return moved || to.isDirectory();
    }

    /** 去掉路径分隔符与 Windows 非法字符，限制长度。 */
    public static String sanitize(String name) {
        if (name == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < name.length() && sb.length() < 64; i++) {
            char c = name.charAt(i);
            if (c < 0x20 || "<>:\"/\\|?*".indexOf(c) >= 0) {
                sb.append('_');
            } else {
                sb.append(c);
            }
        }
        String result = sb.toString().trim();
        while (result.endsWith(".")) {
            result = result.substring(0, result.length() - 1).trim();
        }
        if (result.equals(".") || result.equals("..") || result.isEmpty()) {
            return "";
        }
        return result;
    }

    /** 相对游戏目录的路径（不在其下则返回绝对路径）。 */
    public static String relative(File gameDir, File dir) {
        String path = path(dir);
        String base = path(gameDir);
        if (path.startsWith(base + File.separator)) {
            return path.substring(base.length() + 1);
        }
        return dir.getAbsolutePath();
    }

    /** source 里的文件是否都已在 target 里存在且大小一致（= 已经合并过）。 */
    private static boolean sameFiles(File source, File target) {
        File[] children = source.listFiles();
        if (children == null) {
            return true;
        }
        for (File child : children) {
            File other = new File(target, child.getName());
            if (child.isDirectory()) {
                if (!other.isDirectory() || !sameFiles(child, other)) {
                    return false;
                }
            } else if (!other.isFile() || other.length() != child.length()) {
                return false;
            }
        }
        return true;
    }

    private static int countFiles(File dir) {
        if (dir == null || !dir.isDirectory()) {
            return 0;
        }
        File[] children = dir.listFiles();
        if (children == null) {
            return 0;
        }
        int count = 0;
        for (File child : children) {
            count += child.isDirectory() ? countFiles(child) : 1;
        }
        return count;
    }

    private static String path(File file) {
        try {
            return file.getCanonicalPath();
        } catch (Exception e) {
            return file.getAbsolutePath();
        }
    }

    private static void log(Listener listener, String message) {
        if (listener != null) {
            listener.log(message);
        }
    }
}
