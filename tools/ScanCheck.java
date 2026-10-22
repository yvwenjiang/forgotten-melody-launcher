import com.forgottenmelody.mc.MinecraftLauncher;

import java.io.File;

/** 打印指定游戏目录下扫描到的已安装版本。 */
public final class ScanCheck {
    public static void main(String[] args) {
        for (String id : MinecraftLauncher.scanLocalVersions(new File(args[0]))) {
            System.out.println(id);
        }
    }
}
