/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.ui;

import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.download.DownloadTask;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingUtilities;
import javax.swing.table.AbstractTableModel;
import java.awt.BorderLayout;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Window;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/** 下载工具：多线程分段下载任意直链（白皮书下载内核的可视化入口）。 */
public final class DownloadDialog extends JDialog {

    private final ConfigStore config;
    private final JTextField urlField = Skin.field("");
    private final JTextField saveField = Skin.field("");
    private final JSpinner segmentSpinner =
            new JSpinner(new SpinnerNumberModel(4, 1, 32, 1));
    private final TaskModel model = new TaskModel();
    private final JTable table = new JTable(model);
    private final ProgressPanel progress = new ProgressPanel();
    private final ExecutorService starter = Executors.newSingleThreadExecutor(new ThreadFactory() {
        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "download-starter");
            t.setDaemon(true);
            return t;
        }
    });

    public DownloadDialog(Window owner, ConfigStore config) {
        super(owner, "下载工具", Dialog.ModalityType.MODELESS);
        this.config = config;

        JPanel root = new JPanel(new BorderLayout(0, 10));
        root.setBackground(Skin.CARD);
        root.setBorder(BorderFactory.createEmptyBorder(14, 16, 12, 16));

        JPanel form = new JPanel(new GridBagLayout());
        form.setOpaque(false);
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(4, 4, 4, 4);
        c.fill = GridBagConstraints.HORIZONTAL;
        c.anchor = GridBagConstraints.WEST;

        urlField.setText("https://");
        saveField.setText(config.getGameDir());
        saveField.setColumns(24);
        Skin.styleSpinner(segmentSpinner);
        segmentSpinner.setValue(config.getSegmentCount());

        c.gridx = 0;
        c.gridy = 0;
        c.weightx = 0;
        form.add(Skin.muted("下载地址", 12f), c);
        c.gridx = 1;
        c.weightx = 1;
        c.gridwidth = 2;
        form.add(urlField, c);

        c.gridwidth = 1;
        c.gridx = 0;
        c.gridy = 1;
        c.weightx = 0;
        form.add(Skin.muted("保存目录", 12f), c);
        c.gridx = 1;
        c.weightx = 1;
        form.add(saveField, c);
        c.gridx = 2;
        c.weightx = 0;
        JButton browse = Skin.button("浏览", false);
        browse.addActionListener(e -> chooseDir());
        form.add(browse, c);

        c.gridx = 0;
        c.gridy = 2;
        c.weightx = 0;
        form.add(Skin.muted("分段数", 12f), c);
        c.gridx = 1;
        c.weightx = 1;
        JPanel segWrap = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        segWrap.setOpaque(false);
        segmentSpinner.setPreferredSize(new Dimension(64, 28));
        segWrap.add(segmentSpinner);
        segWrap.add(Skin.muted("  每个文件的最大并发连接数（1–32）", 10.5f));
        form.add(segWrap, c);

        JPanel startRow = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        startRow.setOpaque(false);
        JButton start = Skin.button("开始下载", true);
        JButton cancel = Skin.button("取消选中", false);
        startRow.add(cancel);
        startRow.add(start);
        c.gridx = 2;
        c.gridy = 2;
        c.weightx = 0;
        form.add(startRow, c);
        root.add(form, BorderLayout.NORTH);

        Skin.styleTable(table);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(BorderFactory.createLineBorder(Skin.LINE));
        scroll.setPreferredSize(new Dimension(660, 220));
        root.add(scroll, BorderLayout.CENTER);

        JPanel bottom = new JPanel(new BorderLayout(0, 6));
        bottom.setOpaque(false);
        progress.setPreferredSize(new Dimension(100, 58));
        bottom.add(progress, BorderLayout.CENTER);
        JPanel closeRow = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        closeRow.setOpaque(false);
        JButton close = Skin.button("关闭", false);
        close.addActionListener(e -> dispose());
        closeRow.add(close);
        bottom.add(closeRow, BorderLayout.SOUTH);
        root.add(bottom, BorderLayout.SOUTH);

        table.getSelectionModel().addListSelectionListener(e -> {
            int row = table.getSelectedRow();
            if (row >= 0) {
                DownloadTask t = model.get(row);
                progress.setProgress(t.getDownloaded(), t.getTotal());
            }
        });
        start.addActionListener(e -> startDownload());
        cancel.addActionListener(e -> cancelSelected());

        setContentPane(root);
        GlassDialog.wrap(this);
        pack();
        UiScale.fitToScreen(this, 560, 420);
        addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowClosed(java.awt.event.WindowEvent e) {
                starter.shutdownNow();
            }
        });
    }

    private void chooseDir() {
        JFileChooser chooser = new JFileChooser();
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        chooser.setDialogTitle("选择保存目录");
        String current = saveField.getText().trim();
        if (!current.isEmpty()) {
            chooser.setCurrentDirectory(new File(current));
        }
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION
                && chooser.getSelectedFile() != null) {
            saveField.setText(chooser.getSelectedFile().getAbsolutePath());
        }
    }

    private void startDownload() {
        final String url = urlField.getText().trim();
        if (url.isEmpty() || "https://".equals(url)) {
            new MessageDialog(this, "提示", "请输入下载地址。", false).setVisible(true);
            return;
        }
        File dir = new File(saveField.getText().trim());
        if (!dir.isDirectory()) {
            new MessageDialog(this, "提示", "保存目录不存在：" + dir.getAbsolutePath(), false)
                    .setVisible(true);
            return;
        }
        final int segments = ((Number) segmentSpinner.getValue()).intValue();
        final File target = unique(new File(dir, fileName(url)));
        final DownloadTask task = new DownloadTask(url, target.getAbsolutePath(), segments);
        final int row = model.add(task);
        task.setListener(new DownloadTask.Listener() {
            @Override
            public void onProgress(long downloaded, long total) {
                model.rowChanged(row);
                if (table.getSelectedRow() == row) {
                    progress.setProgress(downloaded, total);
                }
            }

            @Override
            public void onComplete() {
                model.rowChanged(row);
                progress.setStatus("完成：" + target.getName());
            }

            @Override
            public void onError(String message) {
                model.rowChanged(row);
                progress.setStatus("失败：" + message);
            }
        });
        starter.submit(new Runnable() {
            @Override
            public void run() {
                try {
                    if (!task.start()) {
                        SwingUtilities.invokeLater(() -> progress.setStatus("启动失败"));
                    }
                } catch (Throwable t) {
                    final String msg = t.getMessage();
                    SwingUtilities.invokeLater(() -> progress.setStatus("启动失败：" + msg));
                }
            }
        });
        config.setSegmentCount(segments);
        config.save();
    }

    private void cancelSelected() {
        int row = table.getSelectedRow();
        if (row < 0) {
            new MessageDialog(this, "提示", "请先在列表中选中一个任务。", false).setVisible(true);
            return;
        }
        DownloadTask task = model.get(row);
        if (task.getState() == DownloadTask.State.RUNNING) {
            task.cancel();
            progress.setStatus("正在取消：" + new File(task.getSavePath()).getName());
        }
    }

    private static String fileName(String url) {
        String u = url;
        int q = u.indexOf('?');
        if (q >= 0) {
            u = u.substring(0, q);
        }
        int slash = u.lastIndexOf('/');
        String name = slash >= 0 ? u.substring(slash + 1) : u;
        return name.isEmpty() ? "download.bin" : name;
    }

    private static File unique(File f) {
        if (!f.exists()) {
            return f;
        }
        String name = f.getName();
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; ; i++) {
            File candidate = new File(f.getParentFile(), base + " (" + i + ")" + ext);
            if (!candidate.exists()) {
                return candidate;
            }
        }
    }

    private static final class TaskModel extends AbstractTableModel {
        private static final String[] COLUMNS = {"文件", "进度", "状态"};
        private final List<DownloadTask> tasks = new ArrayList<DownloadTask>();

        int add(DownloadTask task) {
            tasks.add(task);
            int row = tasks.size() - 1;
            fireTableRowsInserted(row, row);
            return row;
        }

        DownloadTask get(int row) {
            return tasks.get(row);
        }

        void rowChanged(int row) {
            if (row >= 0 && row < tasks.size()) {
                fireTableRowsUpdated(row, row);
            }
        }

        @Override
        public int getRowCount() {
            return tasks.size();
        }

        @Override
        public int getColumnCount() {
            return COLUMNS.length;
        }

        @Override
        public String getColumnName(int column) {
            return COLUMNS[column];
        }

        @Override
        public Object getValueAt(int row, int column) {
            DownloadTask t = tasks.get(row);
            switch (column) {
                case 0:
                    return new File(t.getSavePath()).getName();
                case 1:
                    long total = t.getTotal();
                    long done = t.getDownloaded();
                    if (total <= 0) {
                        return ProgressPanel.formatBytes(done);
                    }
                    return ProgressPanel.formatBytes(done) + " / "
                            + ProgressPanel.formatBytes(total);
                case 2:
                    switch (t.getState()) {
                        case PENDING:
                            return "等待中";
                        case RUNNING:
                            return "下载中";
                        case COMPLETED:
                            return "完成";
                        case CANCELLED:
                            return "已取消";
                        case FAILED:
                            return "失败";
                        default:
                            return t.getState().name();
                    }
                default:
                    return "";
            }
        }
    }
}
