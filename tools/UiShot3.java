import com.forgottenmelody.ui.MainFrame;
import com.forgottenmelody.ui.Skin;

import javax.imageio.ImageIO;
import javax.swing.SwingUtilities;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;

public final class UiShot3 {
    public static void main(String[] args) throws Exception {
        Skin.installDefaults();
        SwingUtilities.invokeAndWait(() -> {
            MainFrame f = new MainFrame();
            f.pack();
            f.setSize(945, 582);
            f.doLayout();
            f.validate();
            try {
                Thread.sleep(1500);
            } catch (InterruptedException ignored) {
            }
            BufferedImage img = new BufferedImage(945, 582, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = img.createGraphics();
            f.getContentPane().printAll(g);
            g.dispose();
            try {
                ImageIO.write(img, "png", new File("/tmp/ui_v18.png"));
            } catch (Exception e) {
                e.printStackTrace();
            }
            System.out.println("rendered " + img.getWidth() + "x" + img.getHeight());
            f.dispose();
        });
        System.exit(0);
    }
}
