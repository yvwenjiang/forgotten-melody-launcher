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
