/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

package com.forgottenmelody.ui;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import java.awt.BorderLayout;

/**
 * 底部进度面板：一条总进度条 + 状态文本。
 */
public final class ProgressPanel extends JPanel {

    private final JProgressBar progressBar = new JProgressBar(0, 100);
    private final JLabel statusLabel = new JLabel("就绪");

    public ProgressPanel() {
        super(new BorderLayout(8, 0));
        setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        progressBar.setStringPainted(true);
        progressBar.setString("0%");
        add(progressBar, BorderLayout.CENTER);
        add(statusLabel, BorderLayout.EAST);
    }

    /** 更新进度。total &lt;= 0 表示总大小未知，切换为不确定进度。 */
    public void setProgress(long downloaded, long total) {
        if (total <= 0) {
            progressBar.setIndeterminate(true);
            progressBar.setString(formatBytes(downloaded));
        } else {
            progressBar.setIndeterminate(false);
            int percent = (int) (downloaded * 100 / total);
            percent = Math.max(0, Math.min(100, percent));
            progressBar.setValue(percent);
            progressBar.setString(formatBytes(downloaded) + " / " + formatBytes(total));
        }
    }

    public void setStatus(String text) {
        statusLabel.setText(text);
    }

    public void reset() {
        progressBar.setIndeterminate(false);
        progressBar.setValue(0);
        progressBar.setString("0%");
        statusLabel.setText("就绪");
    }

    public static String formatBytes(long bytes) {
        if (bytes < 0) {
            return "0 B";
        }
        if (bytes < 1024) {
            return bytes + " B";
        }
        double kb = bytes / 1024.0;
        if (kb < 1024) {
            return String.format("%.1f KB", kb);
        }
        double mb = kb / 1024.0;
        if (mb < 1024) {
            return String.format("%.1f MB", mb);
        }
        return String.format("%.2f GB", mb / 1024.0);
    }
}
