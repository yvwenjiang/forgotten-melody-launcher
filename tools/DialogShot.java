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
        final MainFrame owner = new MainFrame();
        SwingUtilities.invokeAndWait(() -> {
            owner.pack();
            AccountsDialog accounts = new AccountsDialog(owner, new AccountStore());
            shoot(accounts, "/tmp/dlg_accounts.png");
            accounts.dispose();

            VersionsDialog versions = new VersionsDialog(owner,
                    new ConfigStore(), new File("/tmp/native-e2e"), new AccountStore());
            shoot(versions, "/tmp/dlg_versions.png");
            versions.dispose();

            SettingsDialog settings = new SettingsDialog(owner, new ConfigStore(),
                    new File("/tmp/native-e2e"));
            shoot(settings, "/tmp/dlg_settings.png");
            settings.dispose();

            DownloadDialog download = new DownloadDialog(owner, new ConfigStore());
            shoot(download, "/tmp/dlg_download.png");
            download.dispose();
        });
        System.exit(0);
    }

    private static void shoot(JDialog dialog, String path) {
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
    }
}
