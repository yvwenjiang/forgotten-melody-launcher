/*
 * 忘却的旋律启动器重制版 — Copyright (C) 2025 yvwenjiang 及贡献者
 *
 * 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
 * 全文见项目根目录 LICENSE；第三方组件与原版素材的版权说明见 NOTICE。
 *
 * 本程序不含任何担保，甚至不含适销性或特定用途适用性的默示担保。
 */

import com.forgottenmelody.ui.MainFrame;
import com.forgottenmelody.ui.Skin;

import javax.swing.JComboBox;
import javax.swing.SwingUtilities;
import java.lang.reflect.Field;

public final class UiState {
    public static void main(String[] args) throws Exception {
        Skin.installDefaults();
        final MainFrame[] ref = new MainFrame[1];
        SwingUtilities.invokeAndWait(() -> ref[0] = new MainFrame());
        Thread.sleep(9000);
        SwingUtilities.invokeAndWait(() -> {
            try {
                Field f = MainFrame.class.getDeclaredField("versionCombo");
                f.setAccessible(true);
                JComboBox<?> combo = (JComboBox<?>) f.get(ref[0]);
                System.out.println("versionItems=" + combo.getItemCount());
                System.out.println("selected=" + combo.getSelectedItem());
                if (combo.getItemCount() > 1) {
                    System.out.println("first3=" + combo.getItemAt(0) + ","
                            + combo.getItemAt(1) + "," + combo.getItemAt(2));
                }
                Field g = MainFrame.class.getDeclaredField("gameDir");
                g.setAccessible(true);
                System.out.println("gameDir=" + g.get(ref[0]));
            } catch (Exception e) {
                e.printStackTrace();
            }
            ref[0].dispose();
        });
        System.exit(0);
    }
}
