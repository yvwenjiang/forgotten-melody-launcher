/*
 * SPDX-License-Identifier: LGPL-3.0-or-later
 * Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
 * 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。
 */

import com.forgottenmelody.auth.Account;
import com.forgottenmelody.config.ConfigStore;
import com.forgottenmelody.ui.LaunchScriptDialog;
import com.forgottenmelody.ui.Skin;

import javax.imageio.ImageIO;
import javax.swing.JFrame;
import javax.swing.SwingUtilities;
import java.awt.image.BufferedImage;
import java.io.File;

/**
 * 离屏渲染「生成启动脚本」面板，确认能准备命令并生成两种脚本。
 *
 * 用法：java -cp classes:. ScriptShot <gameDir> <versionId> [out.png]
 */
public final class ScriptShot {
    public static void main(String[] args) throws Exception {
        Skin.installDefaults();
        final File gameDir = new File(args[0]);
        final String version = args[1];
        final File out = new File(args.length > 2 ? args[2] : "/tmp/launch_script.png");
        final ConfigStore config = new ConfigStore();
        final JFrame holder = new JFrame();
        holder.setUndecorated(true);
        final LaunchScriptDialog[] dialog = new LaunchScriptDialog[1];
        SwingUtilities.invokeAndWait(new Runnable() {
            @Override
            public void run() {
                dialog[0] = new LaunchScriptDialog(holder, config, gameDir, version,
                        Account.offline("ScriptTester"));
                dialog[0].pack();
                dialog[0].setSize(900, 560);
                dialog[0].addNotify();
                dialog[0].validate();
            }
        });
        // 等 prepare 完成（已缓存时几秒）
        for (int i = 0; i < 120 && !dialog[0].isReady(); i++) {
            Thread.sleep(1000);
        }
        System.out.println("ready=" + dialog[0].isReady());
        if (dialog[0].command() != null) {
            System.out.println("commandArgs=" + (dialog[0].command().size() - 1));
        }
        SwingUtilities.invokeAndWait(new Runnable() {
            @Override
            public void run() {
                try {
                    BufferedImage img = new BufferedImage(900, 560, BufferedImage.TYPE_INT_ARGB);
                    java.awt.Graphics2D g = img.createGraphics();
                    dialog[0].getContentPane().paint(g);
                    g.dispose();
                    ImageIO.write(img, "png", out);
                    System.out.println("saved " + out);
                } catch (Exception e) {
                    e.printStackTrace();
                }
                dialog[0].dispose();
                holder.dispose();
            }
        });
        System.exit(dialog[0].isReady() ? 0 : 1);
    }
}
