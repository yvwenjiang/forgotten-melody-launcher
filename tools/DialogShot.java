/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import com.forgottenmelody.auth.AccountStore;
import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.ui.AccountsDialog;
import com.forgottenmelody.ui.DownloadDialog;
import com.forgottenmelody.ui.MainFrame;
import com.forgottenmelody.ui.SettingsDialog;
import com.forgottenmelody.ui.Skin;
import com.forgottenmelody.ui.VersionsDialog;

import javax.imageio.ImageIO;
import javax.swing.JDialog;
import javax.swing.SwingUtilities;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;

public final class DialogShot {
    public static void main(String[] args) throws Exception {
        Skin.installDefaults();
        final MainFrame[] owner = new MainFrame[1];
        SwingUtilities.invokeAndWait(() -> owner[0] = new MainFrame());

        final VersionsDialog[] versions = new VersionsDialog[1];
        SwingUtilities.invokeAndWait(() -> versions[0] = new VersionsDialog(owner[0],
                new ConfigStore(), new File("/tmp/native-e2e2"), new AccountStore()));
        Thread.sleep(8000);
        shootOnEdt(versions[0], "/tmp/dlg_versions.png");

        final AccountsDialog[] accounts = new AccountsDialog[1];
        SwingUtilities.invokeAndWait(() -> accounts[0] = new AccountsDialog(owner[0],
                new AccountStore()));
        shootOnEdt(accounts[0], "/tmp/dlg_accounts.png");

        final SettingsDialog[] settings = new SettingsDialog[1];
        SwingUtilities.invokeAndWait(() -> settings[0] = new SettingsDialog(owner[0],
                new ConfigStore(), new File("/tmp/native-e2e2")));
        shootOnEdt(settings[0], "/tmp/dlg_settings.png");

        final DownloadDialog[] download = new DownloadDialog[1];
        SwingUtilities.invokeAndWait(() -> download[0] = new DownloadDialog(owner[0],
                new ConfigStore()));
        shootOnEdt(download[0], "/tmp/dlg_download.png");

        SwingUtilities.invokeAndWait(() -> owner[0].dispose());
        System.exit(0);
    }

    private static void shootOnEdt(final JDialog dialog, final String path) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            dialog.pack();
            dialog.validate();
            BufferedImage img = new BufferedImage(dialog.getWidth(), dialog.getHeight(),
                    BufferedImage.TYPE_INT_RGB);
            Graphics2D g = img.createGraphics();
            dialog.getContentPane().printAll(g);
            g.dispose();
            try {
                ImageIO.write(img, "png", new File(path));
            } catch (Exception e) {
                e.printStackTrace();
            }
            System.out.println(path + " " + img.getWidth() + "x" + img.getHeight());
            dialog.dispose();
        });
    }
}
