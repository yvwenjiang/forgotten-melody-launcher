package com.forgottenmelody.ui;

import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.mc.DownloadSource;
import com.forgottenmelody.mc.DownloadSources;
import com.forgottenmelody.mc.Isolation;
import com.forgottenmelody.mc.JavaDownloader;
import com.forgottenmelody.mc.JavaRuntime;
import com.forgottenmelody.mc.MinecraftLauncher;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSlider;
import javax.swing.JSpinner;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Window;
import java.io.File;

/** 启动设置：游戏目录、Java、内存、下载源与分段并发。 */
public final class SettingsDialog extends JDialog {

    /** 点「回到 2014」时的回调（由主界面注入，切换界面用）。 */
    private Runnable retroAction;

    private final ConfigStore config;
    private final javax.swing.JTextField dirField;
    private final JComboBox<JavaRuntime> javaCombo = new JComboBox<JavaRuntime>();
    private final JComboBox<String> isolationCombo = new JComboBox<String>(new String[]{
            Isolation.label(Isolation.FULL), Isolation.label(Isolation.VERSION),
            Isolation.label(Isolation.OFF)});
    private final JLabel statusLabel = Theme.label(" ", 10.5f, Skin.MUTED);
    private final javax.swing.JCheckBox chineseBox =
            new javax.swing.JCheckBox("启动前把游戏语言设为简体中文（含强制 Unicode 字体）");
    private final javax.swing.JCheckBox translateBox =
            new javax.swing.JCheckBox("自动把模组 / 整合包的英文简介翻译成中文");
    private final javax.swing.JTextField cfKeyField = Skin.field("");
    private final JComboBox<String> scaleCombo = new JComboBox<String>(
            new String[]{"自动", "100%", "125%", "150%", "175%", "200%"});
    private String chosenJava;
    private boolean javaReloading;
    private final JSpinner memorySpinner;
    private final JComboBox<DownloadSource> sourceCombo;
    private final JSpinner segmentSpinner;

    private boolean saved;
    private File gameDir;

    public SettingsDialog(Window owner, ConfigStore config, File gameDir) {
        super(owner, "启动设置", Dialog.ModalityType.APPLICATION_MODAL);
        this.config = config;
        this.chosenJava = config.getJavaPath();
        this.gameDir = gameDir;

        JPanel root = new JPanel(new BorderLayout(0, 12));
        root.setBackground(Skin.CARD);
        root.setBorder(BorderFactory.createEmptyBorder(16, 20, 14, 20));

        JLabel head = Skin.strong("启动设置", 16f);
        root.add(head, BorderLayout.NORTH);

        JPanel form = new JPanel(new GridBagLayout());
        form.setOpaque(false);
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(6, 4, 6, 6);
        c.fill = GridBagConstraints.HORIZONTAL;
        c.anchor = GridBagConstraints.WEST;

        dirField = Skin.field(gameDir.getAbsolutePath());
        memorySpinner = new JSpinner(new SpinnerNumberModel(config.getMemoryMb(),
                256, 16384, 256));
        Skin.styleSpinner(memorySpinner);
        JSpinner.NumberEditor memEditor = new JSpinner.NumberEditor(memorySpinner, "0");
        memorySpinner.setEditor(memEditor);
        memEditor.getTextField().setBackground(Skin.FIELD);
        sourceCombo = new JComboBox<DownloadSource>(DownloadSources.all());
        Skin.styleCombo(sourceCombo);
        sourceCombo.setSelectedItem(DownloadSources.byId(config.getDownloadSource()));
        segmentSpinner = new JSpinner(new SpinnerNumberModel(config.getSegmentCount(), 1, 32, 1));
        Skin.styleSpinner(segmentSpinner);
        segmentSpinner.setPreferredSize(new Dimension(64, 28));
        JSpinner.NumberEditor segEditor = new JSpinner.NumberEditor(segmentSpinner, "0");
        segmentSpinner.setEditor(segEditor);
        segEditor.getTextField().setBackground(Skin.FIELD);

        int row = 0;
        JLabel dirLabel = Skin.strong("游戏目录", 12f);
        c.gridx = 0;
        c.gridy = row;
        c.weightx = 0;
        form.add(dirLabel, c);
        c.gridx = 1;
        c.weightx = 1;
        form.add(dirField, c);
        c.gridx = 2;
        c.weightx = 0;
        JButton dirBrowse = Skin.button("选择", false);
        dirBrowse.addActionListener(e -> {
            JFileChooser chooser = new JFileChooser();
            chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            String cur = dirField.getText().trim();
            if (!cur.isEmpty()) {
                chooser.setCurrentDirectory(new File(cur));
            }
            if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION
                    && chooser.getSelectedFile() != null) {
                dirField.setText(chooser.getSelectedFile().getAbsolutePath());
            }
        });
        form.add(dirBrowse, c);

        c.gridx = 0;
        c.gridy = ++row;
        c.weightx = 0;
        form.add(Skin.strong("Java 运行时", 12f), c);
        c.gridx = 1;
        c.weightx = 1;
        Skin.styleCombo(javaCombo);
        javaCombo.setRenderer(new javax.swing.DefaultListCellRenderer() {
            @Override
            public java.awt.Component getListCellRendererComponent(javax.swing.JList<?> list,
                                                                  Object value, int index,
                                                                  boolean selected, boolean focus) {
                super.getListCellRendererComponent(list, value, index, selected, focus);
                setToolTipText(null);
                if (value == null) {
                    setText("自动（按版本选择 Java）");
                } else {
                    JavaRuntime rt = (JavaRuntime) value;
                    setText(rt.shortLabel());
                    setToolTipText(rt.label());
                }
                return this;
            }
        });
        javaCombo.addActionListener(e -> {
            if (!javaReloading) {
                chosenJava = selectedJavaPath();
            }
        });
        reloadJava();
        form.add(javaCombo, c);
        c.gridx = 2;
        c.weightx = 0;
        JPanel javaButtons = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        javaButtons.setOpaque(false);
        JButton javaBrowse = Skin.button("浏览…", false);
        javaBrowse.addActionListener(e -> browseJava());
        JButton javaAuto = Skin.button("重新检测", false);
        javaAuto.addActionListener(e -> {
            JavaRuntime.clearCache();
            String keep = selectedJavaPath();
            reloadJava(keep);
        });
        JButton javaDownload = Skin.button("下载 Java", false);
        javaDownload.setToolTipText("自动从 Adoptium 下载 JRE（无需手动安装）");
        javaDownload.addActionListener(e -> downloadJava(javaDownload));
        JButton javaDeep = Skin.button("深度搜索", false);
        javaDeep.setToolTipText("递归扫描常见目录与用户目录（JDK 放在非标准位置时使用）");
        javaDeep.addActionListener(e -> {
            javaDeep.setEnabled(false);
            javaDeep.setText("搜索中…");
            statusLabel.setText("正在深度搜索 Java…");
            new Thread(new Runnable() {
                @Override
                public void run() {
                    final java.util.List<JavaRuntime> found = JavaRuntime.deepSearch(
                            new JavaRuntime.SearchListener() {
                                @Override
                                public void onProgress(final int scanned, final String current) {
                                    SwingUtilities.invokeLater(new Runnable() {
                                        @Override
                                        public void run() {
                                            statusLabel.setText("已扫描 " + scanned + " 个目录…");
                                        }
                                    });
                                }
                            });
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            javaDeep.setText("深度搜索");
                            javaDeep.setEnabled(true);
                            reloadJava(selectedJavaPath());
                            statusLabel.setText(found.isEmpty() ? "深度搜索完成，没有发现新的 Java"
                                    : "深度搜索发现 " + found.size() + " 个 Java");
                        }
                    });
                }
            }, "java-deep-search").start();
        });
        javaButtons.add(javaBrowse);
        javaButtons.add(javaAuto);
        javaButtons.add(javaDownload);
        javaButtons.add(javaDeep);
        form.add(javaButtons, c);

        c.gridx = 0;
        c.gridy = ++row;
        c.weightx = 0;
        form.add(Skin.strong("分配内存", 12f), c);
        c.gridx = 1;
        c.weightx = 1;
        c.gridwidth = 2;
        JPanel mem = new JPanel(new BorderLayout(8, 0));
        mem.setOpaque(false);
        final JSlider slider = new JSlider(256, 16384, config.getMemoryMb());
        slider.setOpaque(false);
        slider.addChangeListener(e -> memorySpinner.setValue(slider.getValue()));
        memorySpinner.addChangeListener(e -> {
            int v = ((Number) memorySpinner.getValue()).intValue();
            if (slider.getValue() != v) {
                slider.setValue(v);
            }
        });
        mem.add(slider, BorderLayout.CENTER);
        JPanel mb = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        mb.setOpaque(false);
        mb.add(memorySpinner);
        mb.add(Skin.muted("MB", 11f));
        mem.add(mb, BorderLayout.EAST);
        form.add(mem, c);
        c.gridwidth = 1;

        c.gridx = 0;
        c.gridy = ++row;
        c.weightx = 0;
        form.add(Skin.strong("游戏语言", 12f), c);
        c.gridx = 1;
        c.weightx = 1;
        c.gridwidth = 2;
        chineseBox.setOpaque(false);
        chineseBox.setFont(Theme.font(java.awt.Font.PLAIN, 11.5f));
        chineseBox.setForeground(Skin.TEXT);
        chineseBox.setSelected(config.getAutoChinese());
        form.add(chineseBox, c);
        c.gridwidth = 1;

        c.gridx = 1;
        c.gridy = ++row;
        c.gridwidth = 2;
        translateBox.setOpaque(false);
        translateBox.setFont(Theme.font(java.awt.Font.PLAIN, 11.5f));
        translateBox.setForeground(Skin.TEXT);
        translateBox.setSelected(config.getAutoTranslate());
        form.add(translateBox, c);
        c.gridwidth = 1;

        c.gridx = 0;
        c.gridy = ++row;
        c.weightx = 0;
        form.add(Skin.strong("CurseForge Key", 12f), c);
        c.gridx = 1;
        c.weightx = 1;
        c.gridwidth = 2;
        cfKeyField.setToolTipText("可留空：默认自动使用公共反代下载 CurseForge 内容；"
                + "填入官方 API Key 可获得更稳定的官方通道");
        cfKeyField.setText(config.getCurseForgeKey());
        form.add(cfKeyField, c);
        c.gridwidth = 1;

        c.gridx = 0;
        c.gridy = ++row;
        c.weightx = 0;
        form.add(Skin.strong("版本隔离", 12f), c);
        c.gridx = 1;
        c.weightx = 1;
        c.gridwidth = 2;
        Skin.styleCombo(isolationCombo);
        isolationCombo.setSelectedItem(Isolation.label(config.getIsolation()));
        JPanel isolationRow = new JPanel(new BorderLayout(8, 0));
        isolationRow.setOpaque(false);
        isolationRow.add(isolationCombo, BorderLayout.WEST);
        isolationRow.add(Skin.muted("完全隔离：每个版本的存档/配置/模组互相独立（默认）", 10.5f),
                BorderLayout.CENTER);
        form.add(isolationRow, c);
        c.gridwidth = 1;

        c.gridx = 0;
        c.gridy = ++row;
        c.weightx = 0;
        form.add(Skin.strong("界面缩放", 12f), c);
        c.gridx = 1;
        c.weightx = 1;
        c.gridwidth = 2;
        Skin.styleCombo(scaleCombo);
        scaleCombo.setSelectedItem(scaleLabel(config.getUiScale()));
        JPanel scaleRow = new JPanel(new BorderLayout(8, 0));
        scaleRow.setOpaque(false);
        scaleRow.add(scaleCombo, BorderLayout.WEST);
        scaleRow.add(Skin.muted("HiDPI 屏幕字太小/太大时调整；修改后重启启动器生效", 10.5f),
                BorderLayout.CENTER);
        form.add(scaleRow, c);
        c.gridwidth = 1;

        c.gridx = 0;
        c.gridy = ++row;
        c.weightx = 0;
        form.add(Skin.strong("下载源", 12f), c);
        c.gridx = 1;
        c.weightx = 1;
        c.gridwidth = 2;
        form.add(sourceCombo, c);
        c.gridwidth = 1;

        c.gridx = 0;
        c.gridy = ++row;
        c.weightx = 0;
        form.add(Skin.strong("分段并发", 12f), c);
        c.gridx = 1;
        c.weightx = 0;
        c.fill = GridBagConstraints.NONE;
        c.anchor = GridBagConstraints.WEST;
        JPanel seg = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        seg.setOpaque(false);
        segmentSpinner.setMinimumSize(new Dimension(64, 28));
        segmentSpinner.setMaximumSize(new Dimension(64, 28));
        segmentSpinner.setPreferredSize(new Dimension(64, 28));
        JPanel spinnerBox = new JPanel(new BorderLayout());
        spinnerBox.setOpaque(false);
        spinnerBox.setPreferredSize(new Dimension(64, 28));
        spinnerBox.add(segmentSpinner, BorderLayout.CENTER);
        seg.add(spinnerBox);
        seg.add(Skin.muted("  每个文件的最大并发连接数（1–32）", 10.5f));
        form.add(seg, c);
        c.fill = GridBagConstraints.HORIZONTAL;
        c.gridwidth = 1;

        c.gridx = 0;
        c.gridy = ++row;
        c.gridwidth = 3;
        c.weightx = 1;
        JLabel note = Skin.muted("<html>选择“自动”时会按版本要求挑选合适的 Java；"
                + "单个版本可以在「切换版本 → 实例设置」中单独指定。"
                + "游戏目录修改后会重新扫描本地版本。</html>", 10.5f);
        form.add(note, c);

        c.gridx = 0;
        c.gridy = ++row;
        c.gridwidth = 3;
        c.weightx = 1;
        statusLabel.setText(" ");
        form.add(statusLabel, c);
        c.gridwidth = 1;

        root.add(form, BorderLayout.CENTER);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        JButton cancel = Skin.button("取消", false);
        cancel.addActionListener(e -> dispose());
        JButton save = Skin.button("保存", true);
        save.addActionListener(e -> save());
        javax.swing.JButton retro = Skin.button("回到 2014", false);
        retro.setToolTipText("切换到 2014 年风格的经典界面");
        retro.addActionListener(e -> {
            dispose();
            if (retroAction != null) {
                retroAction.run();
            }
        });
        buttons.add(retro);
        buttons.add(cancel);
        buttons.add(save);
        root.add(buttons, BorderLayout.SOUTH);

        setContentPane(root);
        GlassDialog.wrap(this);
        pack();
        setMinimumSize(new Dimension(640, getHeight()));
        setLocationRelativeTo(owner);
    }

    private void save() {
        File dir = new File(dirField.getText().trim());
        if (!dir.isDirectory() && !dir.mkdirs()) {
            new MessageDialog(this, "提示", "游戏目录不可用：" + dir.getAbsolutePath(), true)
                    .setVisible(true);
            return;
        }
        DownloadSource source = (DownloadSource) sourceCombo.getSelectedItem();
        config.setGameDir(dir.getAbsolutePath());
        config.setJavaPath(chosenJava == null ? "" : chosenJava);
        config.setMemoryMb(((Number) memorySpinner.getValue()).intValue());
        config.setDownloadSource(source == null ? "official" : source.id);
        config.setSegmentCount(((Number) segmentSpinner.getValue()).intValue());
        config.setUiScale(scaleValue(String.valueOf(scaleCombo.getSelectedItem())));
        String isolationLabel = String.valueOf(isolationCombo.getSelectedItem());
        config.setAutoChinese(chineseBox.isSelected());
        config.setAutoTranslate(translateBox.isSelected());
        config.setCurseForgeKey(cfKeyField.getText().trim());
        config.setIsolation(Isolation.FULL.equals(modeOf(isolationLabel)) ? Isolation.FULL
                : Isolation.VERSION.equals(modeOf(isolationLabel)) ? Isolation.VERSION
                : Isolation.OFF);
        config.save();
        gameDir = dir;
        saved = true;
        dispose();
    }

    /** 由主界面注入「回到 2014」的动作。 */
    public void setRetroAction(Runnable action) {
        this.retroAction = action;
    }

    public boolean isSaved() {
        return saved;
    }

    public File getGameDir() {
        return gameDir;
    }

    /** 隔离选项标签 → 模式值。 */
    private static String modeOf(String label) {
        if (label == null) {
            return Isolation.FULL;
        }
        if (label.startsWith("关闭")) {
            return Isolation.OFF;
        }
        if (label.startsWith("模组隔离")) {
            return Isolation.VERSION;
        }
        return Isolation.FULL;
    }

    /** 缩放选项 → 配置值（空字符串表示自动）。 */
    private static String scaleValue(String label) {
        if (label == null || label.startsWith("自动")) {
            return "";
        }
        String value = label.replace("%", "").trim();
        if (value.equals("100")) {
            return "";
        }
        return String.valueOf(Integer.parseInt(value) / 100.0);
    }

    private static String scaleLabel(String value) {
        if (value == null || value.trim().isEmpty() || "auto".equalsIgnoreCase(value)) {
            return "自动";
        }
        try {
            int percent = (int) Math.round(Double.parseDouble(value) * 100);
            return percent + "%";
        } catch (NumberFormatException e) {
            return "自动";
        }
    }

    /** 自动下载 Java：询问主版本后在后台下载，完成后刷新列表。 */
    private void downloadJava(final JButton trigger) {
        Object choice = javax.swing.JOptionPane.showInputDialog(this,
                "选择要下载的 Java 主版本：", "自动下载 Java",
                javax.swing.JOptionPane.QUESTION_MESSAGE, null,
                new Object[]{"8", "17", "21"}, "8");
        if (choice == null) {
            return;
        }
        final int major;
        try {
            major = Integer.parseInt(String.valueOf(choice).trim());
        } catch (NumberFormatException e) {
            return;
        }
        trigger.setEnabled(false);
        trigger.setText("下载中…");
        statusLabel.setText("正在下载 Java " + major + "…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    JavaDownloader.download(major, new JavaDownloader.Listener() {
                        @Override
                        public void onStatus(final String text) {
                            SwingUtilities.invokeLater(new Runnable() {
                                @Override
                                public void run() {
                                    statusLabel.setText(text);
                                }
                            });
                        }

                        @Override
                        public void onProgress(final long done, final long total) {
                            if (total <= 0) {
                                return;
                            }
                            SwingUtilities.invokeLater(new Runnable() {
                                @Override
                                public void run() {
                                    statusLabel.setText("正在下载 Java " + major + "："
                                            + (done * 100 / total) + "%");
                                }
                            });
                        }

                        @Override
                        public void onLog(String line) {
                            // 进度已在状态行显示
                        }
                    }, null);
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            trigger.setText("下载 Java");
                            trigger.setEnabled(true);
                            reloadJava(JavaDownloader.home(major) == null ? selectedJavaPath()
                                    : findDownloaded(major));
                            statusLabel.setText("Java " + major + " 下载完成，已加入下拉列表");
                        }
                    });
                } catch (final Exception ex) {
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            trigger.setText("下载 Java");
                            trigger.setEnabled(true);
                            statusLabel.setText("下载 Java 失败：" + ex.getMessage());
                            new MessageDialog(SettingsDialog.this, "下载 Java 失败",
                                    ex.getMessage(), true).setVisible(true);
                        }
                    });
                }
            }
        }, "java-download").start();
    }

    private String findDownloaded(int major) {
        File java = JavaDownloader.installed(major);
        return java == null ? "" : java.getAbsolutePath();
    }

    /** 当前下拉框选中的 Java；null 表示自动。 */
    private String selectedJavaPath() {
        Object item = javaCombo.getSelectedItem();
        return item instanceof JavaRuntime ? ((JavaRuntime) item).path : "";
    }

    private void reloadJava() {
        reloadJava(config.getJavaPath());
    }

    private void reloadJava(String preferPath) {
        final String prefer = preferPath == null ? "" : preferPath.trim();
        javaReloading = true;
        javaCombo.removeAllItems();
        javaCombo.addItem(null);
        javaCombo.setEnabled(false);
        new Thread(new Runnable() {
            @Override
            public void run() {
                final java.util.List<JavaRuntime> all = JavaRuntime.detectAll();
                JavaRuntime custom = null;
                if (!prefer.isEmpty()) {
                    boolean found = false;
                    for (JavaRuntime rt : all) {
                        if (samePath(rt.path, prefer)) {
                            found = true;
                            break;
                        }
                    }
                    if (!found) {
                        custom = JavaRuntime.probe(prefer);
                    }
                }
                final JavaRuntime extra = custom;
                SwingUtilities.invokeLater(new Runnable() {
                    @Override
                    public void run() {
                        javaCombo.removeAllItems();
                        javaCombo.addItem(null);
                        JavaRuntime selected = null;
                        for (JavaRuntime rt : all) {
                            javaCombo.addItem(rt);
                            if (selected == null && !prefer.isEmpty() && samePath(rt.path, prefer)) {
                                selected = rt;
                            }
                        }
                        if (extra != null) {
                            javaCombo.addItem(extra);
                            if (selected == null) {
                                selected = extra;
                            }
                        }
                        if (selected != null) {
                            javaCombo.setSelectedItem(selected);
                        } else {
                            javaCombo.setSelectedIndex(0);
                        }
                        javaCombo.setEnabled(true);
                        javaReloading = false;
                    }
                });
            }
        }, "java-detect").start();
    }

    private static boolean samePath(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        try {
            return new File(a).getCanonicalPath().equalsIgnoreCase(new File(b).getCanonicalPath());
        } catch (Exception e) {
            return a.equalsIgnoreCase(b);
        }
    }

    private void browseJava() {
        JFileChooser chooser = new JFileChooser();
        chooser.setFileSelectionMode(JFileChooser.FILES_AND_DIRECTORIES);
        chooser.setDialogTitle("选择 java / java.exe 或其安装目录");
        String cur = selectedJavaPath();
        if (!cur.isEmpty()) {
            chooser.setCurrentDirectory(new File(cur));
        }
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION
                || chooser.getSelectedFile() == null) {
            return;
        }
        JavaRuntime rt = JavaRuntime.probe(chooser.getSelectedFile().getAbsolutePath());
        if (rt == null) {
            new MessageDialog(this, "无法使用该 Java",
                    "未能运行所选文件，请选择 java（Windows 为 java.exe）或 Java 安装目录。", true)
                    .setVisible(true);
            return;
        }
        boolean found = false;
        for (int i = 0; i < javaCombo.getItemCount(); i++) {
            JavaRuntime item = javaCombo.getItemAt(i);
            if (item != null && item.path.equalsIgnoreCase(rt.path)) {
                javaCombo.setSelectedIndex(i);
                found = true;
                break;
            }
        }
        if (!found) {
            javaCombo.addItem(rt);
            javaCombo.setSelectedItem(rt);
        }
    }

    /** 自动探测当前 JVM 的 Java（保留给外部调用）。 */
    public static String detectJava() {
        JavaRuntime rt = JavaRuntime.current();
        return rt == null ? "" : rt.path;
    }
}
