package com.forgottenmelody.ui;

import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.mc.DownloadSource;
import com.forgottenmelody.mc.DownloadSources;
import com.forgottenmelody.mc.Isolation;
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
    /** 本地 AI 分析（报错排查）：只允许回环地址，日志瘦身后才发送。 */
    private final javax.swing.JTextField aiEndpointField = Skin.field("");
    private final javax.swing.JTextField aiModelField = Skin.field("");
    private final javax.swing.JLabel aiStatusLabel = Skin.muted("", 10.5f);

    private final javax.swing.JButton clearTranslateButton =
            Skin.button("清空翻译缓存", false);
    private final javax.swing.JCheckBox translateBox =
            new javax.swing.JCheckBox("自动把模组 / 整合包的英文简介翻译成中文");
    private final javax.swing.JTextField cfKeyField = Skin.field("");
    private final javax.swing.JTextField cfBaseField = Skin.field("");
    private final JComboBox<String> scaleCombo = new JComboBox<String>(
            new String[]{"自动", "100%", "125%", "150%", "175%", "200%"});
    private String chosenJava;
    private boolean javaReloading;
    private final JSpinner memorySpinner;
    private final JComboBox<DownloadSource> sourceCombo;
    private final javax.swing.JTextField customSourceField;
    private final javax.swing.JTextField reuseField;
    private final javax.swing.JCheckBox strictBox;
    private javax.swing.JCheckBox strictLaunchBox;
    private final javax.swing.JCheckBox multiProcessBox =
            new javax.swing.JCheckBox("实验：多进程并行下载（整合包更快，内存占用略高）");
    private final javax.swing.JCheckBox autoSourceBox =
            new javax.swing.JCheckBox("实验：自动替换下载源（失败/限速时自动切换源并重试）");
    private final javax.swing.JCheckBox triageBox =
            new javax.swing.JCheckBox("实验：日志辅助归类未知模组（读实例日志找 modid）");
    private final javax.swing.JCheckBox sortBox =
            new javax.swing.JCheckBox("实验：开隔离时按 MC 版本自动分流模组（共享 mods → 各版本）");
    /** 附加模块：本地服务 / Python 插件（白皮书第 6 章）。 */
    private final javax.swing.JCheckBox serviceBox =
            new javax.swing.JCheckBox("启用本地服务（JSON-RPC，127.0.0.1，供第三方程序调用核心）");
    private final javax.swing.JCheckBox pluginBox =
            new javax.swing.JCheckBox("启用 Python 插件系统（plugins/ 目录）");
    private final javax.swing.JCheckBox hardlinkBox =
            new javax.swing.JCheckBox("实验：允许使用链接（硬链接 / 目录联接），默认一律复制");
    private final JSpinner segmentSpinner;

    private boolean saved;
    private File gameDir;
    /** 打开设置时的隔离模式，用来判断是否需要自动整理文件夹。 */
    private final String isolationAtOpen;

    public SettingsDialog(Window owner, ConfigStore config, File gameDir) {
        super(owner, "启动设置", Dialog.ModalityType.APPLICATION_MODAL);
        this.config = config;
        this.chosenJava = config.getJavaPath();
        this.gameDir = gameDir;
        this.isolationAtOpen = config.getIsolation();

        JPanel root = new JPanel(new BorderLayout(0, 12));
        root.setBackground(Skin.CARD);
        root.setBorder(BorderFactory.createEmptyBorder(16, 20, 14, 20));

        JPanel head = new JPanel(new BorderLayout(0, 2));
        head.setOpaque(false);
        head.add(Skin.strong("启动设置", 16f), BorderLayout.NORTH);
        head.add(Theme.label("忘却的旋律启动器重制版 · 大肥鱼（下载最快 · 体积最小）",
                10f, Skin.MUTED), BorderLayout.SOUTH);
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
        sourceCombo = new JComboBox<DownloadSource>(DownloadSources.selectable());
        Skin.styleCombo(sourceCombo);
        sourceCombo.setSelectedItem(DownloadSources.byId(config.getDownloadSource()));
        customSourceField = Skin.field(config.getCustomSource());
        customSourceField.setToolTipText("镜像根地址，例如 https://bmclapi2.bangbang93.com（留空则用官方源）");
        customSourceField.setEnabled(DownloadSources.CUSTOM_ID
                .equalsIgnoreCase(config.getDownloadSource()));
        reuseField = Skin.field(config.getReuseDirsText());
        reuseField.setToolTipText("已有的游戏目录（.minecraft）；下载时先在里面找同名文件，"
                + "命中且校验通过就直接复制，不再联网。多个用 ; 分隔");
        strictBox = new javax.swing.JCheckBox("严格校验（已存在的文件也重新校验 SHA-1）");
        strictBox.setOpaque(false);
        strictBox.setFont(Theme.font(Font.PLAIN, 10.5f));
        strictBox.setForeground(Skin.MUTED);
        strictBox.setSelected(config.getStrictVerify());
        javax.swing.JCheckBox launchStrictBox =
                new javax.swing.JCheckBox("每次启动也做 SHA-1 校验（更安全，但启动慢几秒）");
        launchStrictBox.setOpaque(false);
        launchStrictBox.setFont(Theme.font(Font.PLAIN, 10.5f));
        launchStrictBox.setForeground(Skin.MUTED);
        launchStrictBox.setSelected(config.getVerifyOnLaunch());
        strictLaunchBox = launchStrictBox;
        for (javax.swing.JCheckBox box : new javax.swing.JCheckBox[]{
                multiProcessBox, autoSourceBox, triageBox, sortBox, hardlinkBox,
                serviceBox, pluginBox}) {
            box.setOpaque(false);
            box.setFont(Theme.font(Font.PLAIN, 10.5f));
            box.setForeground(Skin.MUTED);
        }
        multiProcessBox.setToolTipText("把整合包文件分给 2–4 个子进程并行下载；"
                + "文件数少于 24 个时仍用进程内下载");
        autoSourceBox.setToolTipText("下载失败或明显限速时，在官方源与 BMCLAPI 之间自动切换一次并重试");
        multiProcessBox.setSelected(config.getMultiProcess());
        autoSourceBox.setSelected(config.getAutoReplaceSource());
        sortBox.setToolTipText("打开后，开启版本隔离时会读每个模组自己声明的 Minecraft 版本"
                + "（fabric.mod.json / mods.toml / 文件名），把它放进对应版本的 mods/");
        sortBox.setSelected(config.getModSort());
        triageBox.setToolTipText("模组中心 →「智能归类（实验）」：元数据缺失的 jar 会从 logs/ 与"
                + " crash-reports/ 里找 modid，并可把未识别/崩溃嫌疑的文件挪进子目录");
        triageBox.setSelected(config.getModTriage());
        hardlinkBox.setToolTipText("默认复制：改一个实例的模组/存档不会影响另一个实例。"
                + "打开后会使用硬链接与目录联接（同一磁盘零拷贝），个别备份/压缩工具会把两者当成同一个文件");
        sourceCombo.addActionListener(e -> {
            Object picked = sourceCombo.getSelectedItem();
            boolean custom = picked instanceof DownloadSource
                    && DownloadSources.CUSTOM_ID.equals(((DownloadSource) picked).id);
            customSourceField.setEnabled(custom);
        });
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
        JButton javaDownload = Skin.button("Java 管理", false);
        javaDownload.setToolTipText("多版本 Java 下载面板：自动从 Adoptium 下载 JRE，无需手动安装");
        javaDownload.addActionListener(e -> {
            new JavaDialog(this, config).setVisible(true);
            String keep = selectedJavaPath();
            reloadJava(keep.isEmpty() ? config.getJavaPath() : keep);
            statusLabel.setText("已刷新 Java 列表");
        });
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
        aiEndpointField.setText(config.getAiEndpoint());
        aiEndpointField.setToolTipText("留空 = 不启用。例如 http://127.0.0.1:11434（Ollama）。"
                + "只接受本机回环地址，日志会先剔除堆栈与凭证再发送。");
        aiModelField.setText(config.getAiModel());
        aiModelField.setToolTipText("本地模型名，例如 qwen2.5:7b / llama3.1:8b");
        updateAiStatus();
        serviceBox.setSelected(config.getCoreServiceEnabled());
        pluginBox.setSelected(config.getPluginSystemEnabled());
        serviceBox.setToolTipText("在 127.0.0.1 开一个 JSON-RPC 服务，Python/Node 等程序可直接调用"
                + "扫描实例、安装模组、启动游戏；端点与令牌写在 core-service.json");
        pluginBox.setToolTipText("扫描 plugins/ 下每个含 plugin.json 的子目录，"
                + "以独立 Python 进程运行；需要本机有 Python 3.9+");
        form.add(translateBox, c);
        c.gridwidth = 1;

        c.gridx = 0;
        c.gridy = ++row;
        c.weightx = 0;
        form.add(Skin.strong("CurseForge", 12f), c);
        c.gridx = 1;
        c.weightx = 1;
        c.gridwidth = 2;
        cfKeyField.setToolTipText("可留空：默认自动使用 MCIM 镜像（国内直连）+ 内置公共 Key 下载 CurseForge 内容；"
                + "填入自己的官方 API Key 可覆盖内置 Key，填「-」表示不发送任何 Key");
        cfKeyField.setText(config.getCurseForgeKey());
        cfBaseField.setToolTipText("可留空：默认 MCIM 镜像 https://mod.mcimirror.top/curseforge/v1 ，"
                + "失败自动回退官方 API；也可填自建镜像地址");
        cfKeyField.setText(config.getCurseForgeKey());
        cfBaseField.setText(config.getCurseForgeBase());
        JPanel cfRow = new JPanel(new BorderLayout(6, 4));
        cfRow.setOpaque(false);
        cfRow.add(cfKeyField, BorderLayout.NORTH);
        cfRow.add(cfBaseField, BorderLayout.SOUTH);
        form.add(cfRow, c);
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
        JPanel isolationLeft = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 6, 0));
        isolationLeft.setOpaque(false);
        isolationLeft.add(isolationCombo);
        JButton layoutButton = Skin.button("整理 / 修复实例文件夹…", false);
        layoutButton.setToolTipText("检查根目录与实例目录里重复或放错位置的 mods/配置/存档，"
                + "可逐条修复；也能重命名实例文件夹");
        layoutButton.addActionListener(e -> {
            String version = config.getVersion();
            new InstanceLayoutDialog(this, config, gameDir == null ? new File(config.getGameDir()) : gameDir,
                    version).setVisible(true);
        });
        isolationLeft.add(layoutButton);
        isolationRow.add(isolationLeft, BorderLayout.WEST);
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
        JPanel sourceRow = new JPanel(new BorderLayout(6, 4));
        sourceRow.setOpaque(false);
        sourceRow.add(sourceCombo, BorderLayout.NORTH);
        sourceRow.add(customSourceField, BorderLayout.CENTER);
        JPanel verifyRow = new JPanel(new java.awt.GridLayout(0, 1, 0, 2));
        verifyRow.setOpaque(false);
        verifyRow.add(strictBox);
        if (strictLaunchBox != null) {
            verifyRow.add(strictLaunchBox);
        }
        verifyRow.add(multiProcessBox);
        verifyRow.add(autoSourceBox);
        verifyRow.add(triageBox);
        verifyRow.add(sortBox);
        verifyRow.add(hardlinkBox);
        verifyRow.add(serviceBox);
        verifyRow.add(pluginBox);
        javax.swing.JButton pluginsButton = Skin.button("插件与本地服务…", false);
        pluginsButton.setToolTipText("查看已安装插件、插件日志、本地服务端点与连接数");
        pluginsButton.addActionListener(e -> new PluginsDialog(this, config).setVisible(true));
        verifyRow.add(pluginsButton);
        javax.swing.JPanel aiRow = new javax.swing.JPanel(new java.awt.FlowLayout(
                java.awt.FlowLayout.LEFT, 4, 2));
        aiRow.setOpaque(false);
        aiRow.add(Skin.muted("本地 AI", 10.5f));
        aiRow.add(aiEndpointField);
        aiRow.add(Skin.muted("模型", 10.5f));
        aiRow.add(aiModelField);
        javax.swing.JButton aiTest = Skin.button("测试", false);
        aiTest.setToolTipText("连接本机模型服务（Ollama / llama.cpp / LM Studio），只走回环地址");
        aiTest.addActionListener(e -> testAi());
        aiRow.add(aiTest);
        aiRow.add(aiStatusLabel);
        verifyRow.add(aiRow);
        verifyRow.add(clearTranslateButton);
        clearTranslateButton.setToolTipText("下次查看简介会重新翻译（用于旧版「只翻一半」的缓存）");
        clearTranslateButton.addActionListener(e -> {
            int removed = com.forgottenmelody.mc.Translator.clearAllCache();
            clearTranslateButton.setText("已清理 " + removed + " 条");
            clearTranslateButton.setEnabled(false);
        });
        sourceRow.add(verifyRow, BorderLayout.SOUTH);
        form.add(sourceRow, c);
        c.gridwidth = 1;

        c.gridx = 0;
        c.gridy = ++row;
        c.weightx = 0;
        form.add(Skin.strong("复用已有目录", 12f), c);
        c.gridx = 1;
        c.weightx = 1;
        c.gridwidth = 1;
        form.add(reuseField, c);
        c.gridx = 2;
        c.weightx = 0;
        JButton reuseBrowse = Skin.button("浏览…", false);
        reuseBrowse.addActionListener(e -> {
            JFileChooser chooser = new JFileChooser();
            chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            chooser.setDialogTitle("选择已有的 .minecraft 目录（可追加多个）");
            if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION
                    && chooser.getSelectedFile() != null) {
                String existing = reuseField.getText().trim();
                String added = chooser.getSelectedFile().getAbsolutePath();
                reuseField.setText(existing.isEmpty() ? added : existing + ";" + added);
            }
        });
        form.add(reuseBrowse, c);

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
                + "单个版本可以在「版本管理 → 实例设置」中单独指定。"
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
        UiScale.fitToScreen(this, 640, getHeight());
    }

    /** 状态文字：未配置 / 已配置 / 地址不是回环（会被拒绝）。 */
    private void updateAiStatus() {
        String endpoint = aiEndpointField.getText().trim();
        if (endpoint.isEmpty()) {
            aiStatusLabel.setText("未启用（只用规则分析）");
            return;
        }
        if (!com.forgottenmelody.mc.LogAnalyzer.isLoopback(endpoint)) {
            aiStatusLabel.setText("只支持本机地址，已被拒绝");
            return;
        }
        String model = aiModelField.getText().trim();
        aiStatusLabel.setText("已配置" + (model.isEmpty() ? "" : " · " + model));
    }

    /** 后台探测本地模型服务（不阻塞设置窗口）。 */
    private void testAi() {
        String endpoint = aiEndpointField.getText().trim();
        if (endpoint.isEmpty()) {
            aiStatusLabel.setText("请先填写地址，例如 http://127.0.0.1:11434");
            return;
        }
        if (!com.forgottenmelody.mc.LogAnalyzer.isLoopback(endpoint)) {
            aiStatusLabel.setText("只支持本机地址，已被拒绝");
            return;
        }
        aiStatusLabel.setText("正在连接…");
        final com.forgottenmelody.mc.LogAnalyzer.LocalAi probe =
                new com.forgottenmelody.mc.LogAnalyzer.LocalAi(endpoint,
                        aiModelField.getText().trim(), 3000);
        Thread worker = new Thread(new Runnable() {
            public void run() {
                final boolean ok = probe.ping();
                javax.swing.SwingUtilities.invokeLater(new Runnable() {
                    public void run() {
                        aiStatusLabel.setText(ok ? "服务在线" : "连不上（启动器仍可用规则分析）");
                    }
                });
            }
        }, "ai-probe");
        worker.setDaemon(true);
        worker.start();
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
        config.setCustomSource(customSourceField.getText().trim());
        config.setReuseDirsText(reuseField.getText().trim());
        config.setStrictVerify(strictBox.isSelected());
        config.setMultiProcess(multiProcessBox.isSelected());
        config.setAutoReplaceSource(autoSourceBox.isSelected());
        config.setModTriage(triageBox.isSelected());
        config.setModSort(sortBox.isSelected());
        boolean serviceBefore = config.getCoreServiceEnabled();
        boolean pluginBefore = config.getPluginSystemEnabled();
        config.setAiEndpoint(aiEndpointField.getText());
        config.setAiModel(aiModelField.getText());
        com.forgottenmelody.core.Bootstrap.applyAi(config);
        updateAiStatus();
        config.setCoreServiceEnabled(serviceBox.isSelected());
        config.setPluginSystemEnabled(pluginBox.isSelected());
        config.setHardlinkReuse(hardlinkBox.isSelected());
        com.forgottenmelody.mc.FileOps.setHardlink(hardlinkBox.isSelected());
        com.forgottenmelody.mc.BulkDownload.setMultiProcess(multiProcessBox.isSelected());
        com.forgottenmelody.mc.MinecraftLauncher.setAutoReplaceSource(autoSourceBox.isSelected());
        com.forgottenmelody.mc.ModLoaders.setAutoReplaceSource(autoSourceBox.isSelected());
        // 附加模块开关即时生效（不用重启启动器）
        if (serviceBefore != serviceBox.isSelected()) {
            com.forgottenmelody.core.Bootstrap.toggleService(config, serviceBox.isSelected());
        }
        if (pluginBox.isSelected() && (!pluginBefore
                || com.forgottenmelody.core.Bootstrap.plugins() == null)) {
            new Thread(new Runnable() {
                public void run() {
                    com.forgottenmelody.core.Bootstrap.reloadPlugins(config, null);
                }
            }, "plugins-start").start();
        } else if (!pluginBox.isSelected() && pluginBefore) {
            com.forgottenmelody.core.Bootstrap.stopPlugins();
        }
        if (strictLaunchBox != null) {
            config.setVerifyOnLaunch(strictLaunchBox.isSelected());
        }
        config.setSegmentCount(((Number) segmentSpinner.getValue()).intValue());
        config.setUiScale(scaleValue(String.valueOf(scaleCombo.getSelectedItem())));
        String isolationLabel = String.valueOf(isolationCombo.getSelectedItem());
        config.setAutoChinese(chineseBox.isSelected());
        config.setAutoTranslate(translateBox.isSelected());
        config.setCurseForgeKey(cfKeyField.getText().trim());
        config.setCurseForgeBase(cfBaseField.getText().trim());
        com.forgottenmelody.mc.CurseForge.setApiBase(cfBaseField.getText().trim());
        String newIsolation = Isolation.FULL.equals(modeOf(isolationLabel)) ? Isolation.FULL
                : Isolation.VERSION.equals(modeOf(isolationLabel)) ? Isolation.VERSION
                : Isolation.OFF;
        config.setIsolation(newIsolation);
        config.save();
        if (!newIsolation.equals(isolationAtOpen)) {
            organizeAfterIsolationChange(dir, newIsolation);
        }
        gameDir = dir;
        saved = true;
        dispose();
    }

    /**
     * 隔离模式变了：自动把 mods/config/存档等搬到新位置，避免"切了隔离但模组看不到"。
     */
    private void organizeAfterIsolationChange(final File dir, final String mode) {
        final String version = config.getVersion();
        final java.util.List<String> notes = java.util.Collections
                .synchronizedList(new java.util.ArrayList<String>());
        final java.util.concurrent.atomic.AtomicInteger moved =
                new java.util.concurrent.atomic.AtomicInteger();
        // 大整合包可能有几百个模组，放到后台线程做，别把界面卡死
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    moved.set(com.forgottenmelody.mc.InstanceLayout.organize(dir, version, mode,
                            config.getInstanceDir(version),
                            new com.forgottenmelody.mc.InstanceLayout.Listener() {
                                @Override
                                public void log(String message) {
                                    notes.add(message);
                                }
                            }));
                } catch (Throwable t) {
                    notes.add("整理失败：" + t);
                }
                config.save();
                javax.swing.SwingUtilities.invokeLater(new Runnable() {
                    @Override
                    public void run() {
                        if (!notes.isEmpty()) {
                            new MessageDialog(SettingsDialog.this,
                                    moved.get() > 0 ? "已自动整理实例文件夹" : "实例文件夹无需整理",
                                    join(notes), false).setVisible(true);
                        }
                    }
                });
            }
        }, "isolation-organize");
        thread.setDaemon(true);
        thread.start();
    }

    private static String join(java.util.List<String> lines) {
        StringBuilder sb = new StringBuilder();
        for (String line : lines) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(line);
        }
        return sb.toString();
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
                final java.util.List<JavaRuntime> all = JavaRuntime.detectAllBlocking(20000L);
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
