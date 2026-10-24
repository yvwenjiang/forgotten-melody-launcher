package com.forgottenmelody.ui;

import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.mc.InstanceScanner;
import com.forgottenmelody.mc.Isolation;
import com.forgottenmelody.mc.MinecraftLauncher;

import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Window;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 「导入其它启动器的实例」：深层扫描本机所有启动器留下的实例，
 * 把它们的 mods / config / resourcepacks … 直接复用到当前版本实例里。
 *
 * <p>复用方式默认是**硬链接**（同盘零拷贝、不额外占空间），跨盘自动退回复制；
 * 已存在的文件一律**跳过不覆盖**，不会破坏用户当前实例。
 */
public final class InstanceImportDialog extends JDialog {

    /** 会从来源实例迁移的目录（相对游戏目录）。 */
    private static final String[] FOLDERS = {
            "mods", "config", "defaultconfigs", "kubejs", "scripts", "resourcepacks",
            "shaderpacks", "datapacks", "patchouli_books", "global_packs"
    };
    private static final String[] FILES = {"options.txt", "servers.dat", "emi.json"};

    private final ConfigStore config;
    private final File gameDir;
    private final String versionId;

    private final DefaultListModel<InstanceScanner.Found> model =
            new DefaultListModel<InstanceScanner.Found>();
    private final JList<InstanceScanner.Found> list = new JList<InstanceScanner.Found>(model);
    private final JLabel status = Theme.label("尚未扫描", 11f, Skin.MUTED);
    private final JButton scanButton = Skin.button("开始扫描", true);
    private final JButton importButton = Skin.button("导入所选", false);
    private final JComboBox<String> targetCombo = new JComboBox<String>();
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private final AtomicBoolean busy = new AtomicBoolean(false);

    public InstanceImportDialog(Window owner, ConfigStore config, File gameDir, String versionId) {
        super(owner, "导入其它启动器的实例", Dialog.ModalityType.APPLICATION_MODAL);
        this.config = config;
        this.gameDir = gameDir;
        this.versionId = versionId;

        JPanel root = new JPanel(new BorderLayout(0, 8));
        root.setBackground(Skin.CARD);
        root.setBorder(BorderFactory.createEmptyBorder(14, 16, 12, 16));

        JPanel head = new JPanel(new BorderLayout(8, 0));
        head.setOpaque(false);
        head.add(Skin.strong("导入其它启动器的实例", 16f), BorderLayout.WEST);
        JLabel hint = Theme.label("支持 Prism / MultiMC / CurseForge / Modrinth / 官方 / HMCL 及任意游戏目录",
                10.5f, Skin.MUTED);
        head.add(hint, BorderLayout.SOUTH);
        JPanel headButtons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        headButtons.setOpaque(false);
        headButtons.add(scanButton);
        head.add(headButtons, BorderLayout.EAST);
        root.add(head, BorderLayout.NORTH);

        Skin.styleList(list);
        list.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        list.setFixedCellHeight(44);
        list.setCellRenderer(new Renderer());
        JScrollPane scrollBox = new JScrollPane(list);
        scrollBox.setBorder(BorderFactory.createLineBorder(Skin.LINE));
        scrollBox.setPreferredSize(new Dimension(720, 320));
        root.add(scrollBox, BorderLayout.CENTER);

        JPanel south = new JPanel(new BorderLayout(8, 6));
        south.setOpaque(false);
        south.add(status, BorderLayout.NORTH);

        JPanel row = new JPanel(new BorderLayout(8, 0));
        row.setOpaque(false);
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        left.setOpaque(false);
        left.add(Theme.label("导入到版本：", 11f, Skin.TEXT));
        Skin.styleCombo(targetCombo);
        targetCombo.setPreferredSize(new Dimension(240, 30));
        for (String id : MinecraftLauncher.scanLocalVersions(gameDir)) {
            targetCombo.addItem(id);
        }
        if (versionId != null && !versionId.isEmpty()) {
            boolean found = false;
            for (int i = 0; i < targetCombo.getItemCount(); i++) {
                if (versionId.equals(targetCombo.getItemAt(i))) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                targetCombo.addItem(versionId);
            }
            targetCombo.setSelectedItem(versionId);
        }
        left.add(targetCombo);
        row.add(left, BorderLayout.WEST);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        importButton.setEnabled(false);
        JButton close = Skin.button("关闭", false);
        close.addActionListener(e -> dispose());
        buttons.add(importButton);
        buttons.add(close);
        row.add(buttons, BorderLayout.EAST);
        south.add(row, BorderLayout.SOUTH);
        root.add(south, BorderLayout.SOUTH);

        setContentPane(root);
        GlassDialog.wrap(this);
        pack();
        UiScale.fitToScreen(this, 780, 560);
        setLocationRelativeTo(owner);

        scanButton.addActionListener(e -> startScan());
        importButton.addActionListener(e -> importSelected());
        list.addListSelectionListener(e -> importButton.setEnabled(
                !busy.get() && !list.isSelectionEmpty() && targetCombo.getSelectedItem() != null));
        targetCombo.addActionListener(e -> importButton.setEnabled(
                !busy.get() && !list.isSelectionEmpty() && targetCombo.getSelectedItem() != null));
        startScan();
    }

    // ---------------------------------------------------------------- 扫描

    private void startScan() {
        if (!busy.compareAndSet(false, true)) {
            return;
        }
        model.clear();
        importButton.setEnabled(false);
        scanButton.setEnabled(false);
        cancelled.set(false);
        status.setText("正在深层扫描本机所有启动器的实例…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<InstanceScanner.Found> found = InstanceScanner.scan(15000L,
                        new InstanceScanner.Listener() {
                            @Override
                            public void onProgress(final int scanned, final String current) {
                                SwingUtilities.invokeLater(new Runnable() {
                                    @Override
                                    public void run() {
                                        status.setText("已扫描 " + scanned + " 个目录…");
                                    }
                                });
                            }

                            @Override
                            public boolean isCancelled() {
                                return cancelled.get();
                            }
                        });
                SwingUtilities.invokeLater(new Runnable() {
                    @Override
                    public void run() {
                        busy.set(false);
                        scanButton.setEnabled(true);
                        for (InstanceScanner.Found item : found) {
                            model.addElement(item);
                        }
                        int mods = 0;
                        for (InstanceScanner.Found item : found) {
                            mods += item.mods;
                        }
                        status.setText(found.isEmpty()
                                ? "没有找到其它实例（可以手动选择其它启动器的实例目录）"
                                : "找到 " + found.size() + " 个实例，共 " + mods + " 个模组文件");
                    }
                });
            }
        }, "instance-scan").start();
    }

    // ---------------------------------------------------------------- 导入

    private void importSelected() {
        final List<InstanceScanner.Found> selected = list.getSelectedValuesList();
        Object target = targetCombo.getSelectedItem();
        if (selected.isEmpty() || target == null || !busy.compareAndSet(false, true)) {
            return;
        }
        final String version = String.valueOf(target);
        final File destDir = Isolation.resolve(gameDir, version, config.getInstanceDir(version),
                config.getIsolation());
        importButton.setEnabled(false);
        scanButton.setEnabled(false);
        status.setText("正在导入到 " + version + " …");
        new Thread(new Runnable() {
            @Override
            public void run() {
                int copied = 0;
                int skipped = 0;
                int failed = 0;
                for (InstanceScanner.Found item : selected) {
                    int[] result = importInstance(item.dir, destDir);
                    copied += result[0];
                    skipped += result[1];
                    failed += result[2];
                }
                final int c = copied;
                final int s = skipped;
                final int f = failed;
                SwingUtilities.invokeLater(new Runnable() {
                    @Override
                    public void run() {
                        busy.set(false);
                        scanButton.setEnabled(true);
                        importButton.setEnabled(!list.isSelectionEmpty());
                        status.setText("导入完成：复用/复制 " + c + " 个文件，跳过已存在 " + s + " 个"
                                + (f > 0 ? "，失败 " + f + " 个" : "")
                                + "。启动该版本即可在游戏里看到这些模组/配置。");
                    }
                });
            }
        }, "instance-import").start();
    }

    /** 把来源实例的 mods/config/… 合并到目标实例目录（硬链接优先，跳过已存在）。 */
    public static int[] importInstance(File sourceDir, File destDir) {
        int copied = 0;
        int skipped = 0;
        int failed = 0;
        for (String folder : FOLDERS) {
            File from = new File(sourceDir, folder);
            if (!from.isDirectory()) {
                continue;
            }
            int[] result = copyTree(from, new File(destDir, folder));
            copied += result[0];
            skipped += result[1];
            failed += result[2];
        }
        for (String name : FILES) {
            File from = new File(sourceDir, name);
            if (!from.isFile()) {
                continue;
            }
            File to = new File(destDir, name);
            int[] result = copyTree(from, to);
            copied += result[0];
            skipped += result[1];
            failed += result[2];
        }
        return new int[]{copied, skipped, failed};
    }

    private static int[] copyTree(File from, File to) {
        int copied = 0;
        int skipped = 0;
        int failed = 0;
        if (from.isDirectory()) {
            File[] children = from.listFiles();
            if (children == null) {
                return new int[]{0, 0, 0};
            }
            for (File child : children) {
                int[] result = copyTree(child, new File(to, child.getName()));
                copied += result[0];
                skipped += result[1];
                failed += result[2];
            }
            return new int[]{copied, skipped, failed};
        }
        if (to.exists()) {
            skipped++;
            return new int[]{0, 1, 0};
        }
        File parent = to.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            failed++;
            return new int[]{0, 0, 1};
        }
        try {
            java.nio.file.Files.createLink(to.toPath(), from.toPath());
            copied++;
        } catch (Throwable linkFailed) {
            try {
                java.nio.file.Files.copy(from.toPath(), to.toPath());
                copied++;
            } catch (Exception copyFailed) {
                failed++;
            }
        }
        return new int[]{copied, skipped, failed};
    }

    // ---------------------------------------------------------------- 渲染

    private final class Renderer extends JPanel
            implements javax.swing.ListCellRenderer<InstanceScanner.Found> {
        private final JLabel title = new JLabel();
        private final JLabel meta = new JLabel();

        Renderer() {
            super(new java.awt.GridLayout(2, 1, 0, 2));
            setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
            title.setFont(Theme.font(Font.BOLD, 11.5f));
            meta.setFont(Theme.font(Font.PLAIN, 10f));
            add(title);
            add(meta);
        }

        @Override
        public java.awt.Component getListCellRendererComponent(
                JList<? extends InstanceScanner.Found> source, InstanceScanner.Found value,
                int index, boolean selected, boolean focus) {
            setBackground(selected ? new java.awt.Color(0xEF, 0xE2, 0xD8) : Skin.CARD);
            title.setForeground(Skin.TEXT);
            meta.setForeground(Skin.MUTED);
            if (value != null) {
                title.setText(value.label());
                meta.setText(value.dir.getAbsolutePath());
            }
            return this;
        }
    }
}
