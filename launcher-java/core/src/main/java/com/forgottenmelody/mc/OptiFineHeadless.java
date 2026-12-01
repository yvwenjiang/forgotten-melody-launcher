package com.forgottenmelody.mc;

import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/**
 * OptiFine 安装器的无界面入口。
 *
 * <p>以 {@code java -cp OptiFine.jar:launcher.jar com.forgottenmelody.mc.OptiFineHeadless <游戏目录>}
 * 运行。OptiFine 的 {@code optifine.Installer.main} 只使用默认工作目录，而
 * {@code doInstall(File)} 接受任意目录且不会弹窗，因此这里直接反射调用后者。
 * 安装成功无输出、退出码 0；失败时把异常栈写入 stderr 并以 1 退出。
 */
public final class OptiFineHeadless {

    private OptiFineHeadless() {
    }

    public static void main(String[] args) {
        if (args.length < 1) {
            System.err.println("用法：OptiFineHeadless <游戏目录>");
            System.exit(2);
            return;
        }
        File gameDir = new File(args[0]);
        try {
            Class<?> installer = Class.forName("optifine.Installer");
            Method method = installer.getMethod("doInstall", File.class);
            method.invoke(null, gameDir);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            String message = cause.getMessage();
            if (message != null && message.startsWith("QUIET")) {
                return;
            }
            cause.printStackTrace();
            System.exit(1);
        } catch (Throwable t) {
            t.printStackTrace();
            System.exit(1);
        }
    }
}
