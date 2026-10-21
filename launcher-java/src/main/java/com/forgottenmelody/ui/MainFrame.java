package com.forgottenmelody.ui;

import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.download.DownloadTask;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;
import javax.swing.table.AbstractTableModel;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/**
 * 主窗口：下载地址 / 保存目录 / 分段数输入、下载队列表格、进度条。
 *
 * <p>所有 Swing 组件只在 EDT 上创建和修改；Rust 回调经 NativeBridge 已派发到
 * EDT，这里不再额外去重。
 */
public final class MainFrame extends JFrame {

    private static final String[] COLUMNS = {"文件", "大小", "状态"};

    private final ConfigStore config = new ConfigStore();

    private final JTextField urlField = new JTextField(32);
    private final JTextField saveField = new JTextField(24);
    private final JSpinner segmentSpinner = new JSpinner(new SpinnerNumberModel(4, 1, 32, 1));
    private final JButton startButton = new JButton("开始下载");
    private final JButton cancelButton = new JButton("取消选中");
    private final ProgressPanel progressPanel = new ProgressPanel();

    private final DownloadTableModel model = new DownloadTableModel();
    private final JTable table = new JTable(model);

    /** 后台线程发起 JNI 调用，避免阻塞 EDT。 */
    private final ExecutorService executor = Executors.newSingleThreadExecutor(new ThreadFactory() {
        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "download-starter");
            t.setDaemon(true);
            return t;
        }
    });

    public MainFrame() {
        super("忘却的旋律启动器");
        setDefaultCloseOperation(WindowConstants.EXIT_ON_CLOSE);
        buildUi();
        loadConfig();
        pack();
        setLocationRelativeTo(null);
        setMinimumSize(new Dimension(760, 460));
    }

    private void buildUi() {
        setLayout(new BorderLayout(4, 4));
        add(buildFormPanel(), BorderLayout.NORTH);

        JScrollPane scrollPane = new JScrollPane(table);
        table.setFillsViewportHeight(true);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.getColumnModel().getColumn(0).setPreferredWidth(220);
        table.getColumnModel().getColumn(1).setPreferredWidth(180);
        table.getColumnModel().getColumn(2).setPreferredWidth(100);
        add(scrollPane, BorderLayout.CENTER);

        JPanel south = new JPanel(new BorderLayout(4, 4));
        south.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        south.add(progressPanel, BorderLayout.CENTER);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.add(startButton);
        buttons.add(cancelButton);
        south.add(buttons, BorderLayout.EAST);
        add(south, BorderLayout.SOUTH);

        // 选中行同步到总进度条。
        table.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                int row = table.getSelectedRow();
                if (row >= 0) {
                    DownloadTask t = model.getTask(row);
                    progressPanel.setProgress(t.getDownloaded(), t.getTotal());
                }
            }
        });

        startButton.addActionListener(e -> startDownload());
        cancelButton.addActionListener(e -> cancelSelected());

        // 关闭窗口时尽力取消仍在运行的任务。
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                for (int i = 0; i < model.getRowCount(); i++) {
                    DownloadTask t = model.getTask(i);
                    if (t.getState() == DownloadTask.State.RUNNING) {
                        t.cancel();
                    }
                }
                executor.shutdownNow();
            }
        });
    }

    private JPanel buildFormPanel() {
        JPanel panel = new JPanel(new GridBagLayout());
        panel.setBorder(BorderFactory.createEmptyBorder(8, 8, 4, 8));
        GridBagConstraints c = new GridBagConstraints();
        c.fill = GridBagConstraints.HORIZONTAL;
        c.anchor = GridBagConstraints.WEST;
        c.insets = new Insets(3, 3, 3, 3);

        c.gridx = 0;
        c.gridy = 0;
        c.weightx = 0;
        panel.add(new JLabel("下载地址:"), c);
        c.gridx = 1;
        c.weightx = 1;
        panel.add(urlField, c);

        c.gridx = 0;
        c.gridy = 1;
        c.weightx = 0;
        panel.add(new JLabel("保存目录:"), c);
        c.gridx = 1;
        c.weightx = 1;
        panel.add(saveField, c);
        c.gridx = 2;
        c.weightx = 0;
        JButton browseButton = new JButton("浏览...");
        browseButton.addActionListener(e -> browseSaveDir());
        panel.add(browseButton, c);

        c.gridx = 0;
        c.gridy = 2;
        c.weightx = 0;
        panel.add(new JLabel("分段数:"), c);
        c.gridx = 1;
        c.weightx = 1;
        panel.add(segmentSpinner, c);

        return panel;
    }

    private void loadConfig() {
        urlField.setText(config.getLastUrl());
        saveField.setText(config.getLastSaveDir());
        segmentSpinner.setValue(config.getSegmentCount());
    }

    private void startDownload() {
        final String url = urlField.getText().trim();
        if (url.isEmpty()) {
            JOptionPane.showMessageDialog(this, "请输入下载地址", "提示", JOptionPane.WARNING_MESSAGE);
            return;
        }
        final String dir = saveField.getText().trim();
        final File dirFile = new File(dir.isEmpty() ? System.getProperty("user.home") : dir);
        if (!dirFile.isDirectory()) {
            JOptionPane.showMessageDialog(this, "保存目录不存在：" + dirFile.getAbsolutePath(),
                    "提示", JOptionPane.WARNING_MESSAGE);
            return;
        }
        final int segments = ((Number) segmentSpinner.getValue()).intValue();
        final File target = uniqueFile(new File(dirFile, extractFileName(url)));

        final DownloadTask task = new DownloadTask(url, target.getAbsolutePath(), segments);
        final int row = model.addTask(task);
        task.setListener(new DownloadTask.Listener() {
            @Override
            public void onProgress(long downloaded, long total) {
                model.notifyRow(row);
                if (table.getSelectedRow() == row) {
                    progressPanel.setProgress(downloaded, total);
                }
            }

            @Override
            public void onComplete() {
                model.notifyRow(row);
                progressPanel.setStatus("完成：" + target.getName());
            }

            @Override
            public void onError(String message) {
                model.notifyRow(row);
                progressPanel.setStatus("失败：" + message);
            }
        });

        // 在后台线程发起 JNI 调用，避免阻塞 EDT。
        executor.submit(new Runnable() {
            @Override
            public void run() {
                try {
                    if (!task.start()) {
                        SwingUtilities.invokeLater(new Runnable() {
                            @Override
                            public void run() {
                                model.notifyRow(row);
                                progressPanel.setStatus("启动失败");
                            }
                        });
                    }
                } catch (Throwable t) {
                    final String msg = describe(t);
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            model.notifyRow(row);
                            progressPanel.setStatus("启动失败：" + msg);
                        }
                    });
                }
            }
        });

        config.setLastUrl(url);
        config.setLastSaveDir(dirFile.getAbsolutePath());
        config.setSegmentCount(segments);
        config.save();
    }

    private void cancelSelected() {
        int row = table.getSelectedRow();
        if (row < 0) {
            JOptionPane.showMessageDialog(this, "请先在表格中选中一个任务",
                    "提示", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        DownloadTask task = model.getTask(row);
        if (task.getState() == DownloadTask.State.RUNNING) {
            task.cancel();
            progressPanel.setStatus("正在取消：" + new File(task.getSavePath()).getName());
        }
    }

    private void browseSaveDir() {
        JFileChooser chooser = new JFileChooser();
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        chooser.setDialogTitle("选择保存目录");
        String current = saveField.getText().trim();
        if (!current.isEmpty()) {
            chooser.setCurrentDirectory(new File(current));
        }
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            File selected = chooser.getSelectedFile();
            if (selected != null) {
                saveField.setText(selected.getAbsolutePath());
            }
        }
    }

    private static String extractFileName(String url) {
        String u = url;
        int q = u.indexOf('?');
        if (q >= 0) {
            u = u.substring(0, q);
        }
        int slash = u.lastIndexOf('/');
        String name = slash >= 0 ? u.substring(slash + 1) : u;
        if (name.isEmpty()) {
            name = "download.bin";
        }
        return name;
    }

    /** 同名文件自动追加序号，避免覆盖。 */
    private static File uniqueFile(File f) {
        if (!f.exists()) {
            return f;
        }
        File parent = f.getParentFile();
        String name = f.getName();
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; ; i++) {
            File candidate = new File(parent, base + " (" + i + ")" + ext);
            if (!candidate.exists()) {
                return candidate;
            }
        }
    }

    private static String describe(Throwable t) {
        if (t instanceof UnsatisfiedLinkError) {
            return "找不到 mc_download 动态库，请确认与 JAR/EXE 位于同一目录";
        }
        String msg = t.getMessage();
        return t.getClass().getSimpleName() + (msg == null ? "" : ": " + msg);
    }

    /** 下载队列表格模型。所有更新都在 EDT 上发生。 */
    private static final class DownloadTableModel extends AbstractTableModel {
        private final List<DownloadTask> tasks = new ArrayList<DownloadTask>();

        int addTask(DownloadTask task) {
            tasks.add(task);
            int row = tasks.size() - 1;
            fireTableRowsInserted(row, row);
            return row;
        }

        DownloadTask getTask(int row) {
            return tasks.get(row);
        }

        void notifyRow(int row) {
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
        public Object getValueAt(int rowIndex, int columnIndex) {
            DownloadTask t = tasks.get(rowIndex);
            switch (columnIndex) {
                case 0:
                    return new File(t.getSavePath()).getName();
                case 1:
                    long total = t.getTotal();
                    long downloaded = t.getDownloaded();
                    if (total <= 0) {
                        return ProgressPanel.formatBytes(downloaded);
                    }
                    return ProgressPanel.formatBytes(downloaded) + " / " + ProgressPanel.formatBytes(total);
                case 2:
                    return stateText(t.getState());
                default:
                    return "";
            }
        }

        private static String stateText(DownloadTask.State s) {
            switch (s) {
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
                    return s.name();
            }
        }
    }
}
