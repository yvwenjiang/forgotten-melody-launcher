package com.forgottenmelody.ui;

import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.mc.DownloadSource;
import com.forgottenmelody.mc.DownloadSources;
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

    private final ConfigStore config;
    private final javax.swing.JTextField dirField;
    private final javax.swing.JTextField javaField;
    private final JSpinner memorySpinner;
    private final JComboBox<DownloadSource> sourceCombo;
    private final JSpinner segmentSpinner;

    private boolean saved;
    private File gameDir;

    public SettingsDialog(Window owner, ConfigStore config, File gameDir) {
        super(owner, "启动设置", Dialog.ModalityType.APPLICATION_MODAL);
        this.config = config;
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
        javaField = Skin.field(config.getJavaPath());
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
        form.add(Skin.strong("Java 路径", 12f), c);
        c.gridx = 1;
        c.weightx = 1;
        form.add(javaField, c);
        c.gridx = 2;
        c.weightx = 0;
        JPanel javaButtons = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        javaButtons.setOpaque(false);
        JButton javaBrowse = Skin.button("选择", false);
        javaBrowse.addActionListener(e -> {
            JFileChooser chooser = new JFileChooser();
            chooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
            String cur = javaField.getText().trim();
            if (!cur.isEmpty()) {
                chooser.setCurrentDirectory(new File(cur));
            }
            if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION
                    && chooser.getSelectedFile() != null) {
                javaField.setText(chooser.getSelectedFile().getAbsolutePath());
            }
        });
        JButton javaAuto = Skin.button("自动", false);
        javaAuto.addActionListener(e -> javaField.setText(""));
        javaButtons.add(javaBrowse);
        javaButtons.add(javaAuto);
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
        JLabel note = Skin.muted("<html>Java 路径留空时自动使用启动器自带的 Java；"
                + "游戏目录修改后会重新扫描本地版本。</html>", 10.5f);
        form.add(note, c);

        root.add(form, BorderLayout.CENTER);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        JButton cancel = Skin.button("取消", false);
        cancel.addActionListener(e -> dispose());
        JButton save = Skin.button("保存", true);
        save.addActionListener(e -> save());
        buttons.add(cancel);
        buttons.add(save);
        root.add(buttons, BorderLayout.SOUTH);

        setContentPane(root);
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
        config.setJavaPath(javaField.getText().trim());
        config.setMemoryMb(((Number) memorySpinner.getValue()).intValue());
        config.setDownloadSource(source == null ? "official" : source.id);
        config.setSegmentCount(((Number) segmentSpinner.getValue()).intValue());
        config.save();
        gameDir = dir;
        saved = true;
        dispose();
    }

    public boolean isSaved() {
        return saved;
    }

    public File getGameDir() {
        return gameDir;
    }

    /** 自动探测本机 Java（供未来“自动”按钮增强使用）。 */
    public static String detectJava() {
        File home = new File(System.getProperty("java.home", ""));
        File exe = new File(home, "bin/" + (MinecraftLauncher.isWindows() ? "javaw.exe" : "java"));
        return exe.isFile() ? exe.getAbsolutePath() : "";
    }
}
