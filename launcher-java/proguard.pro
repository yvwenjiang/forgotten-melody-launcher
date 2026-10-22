# ProGuard 规则（白皮书 5.3）
#
# 目标：Java 8 字节码收缩 + 混淆。Rust 侧通过 JNI 按名称反射调用 NativeBridge
# 的静态回调方法，因此必须显式保留该类与方法，防止混淆后符号失配。

# 1) 保留所有 native 方法名，防止混淆后 Rust 的 Java_... 导出符号失配。
-keepclasseswithmembernames class * {
    native <methods>;
}

# 2) 显式保留 NativeBridge 及其回调方法。
-keep class com.forgottenmelody.download.NativeBridge { *; }
-keepclassmembers class com.forgottenmelody.download.NativeBridge {
    public static void onProgress(long, long, long);
    public static void onComplete(long);
    public static void onError(long, java.lang.String);
}

# 3) 保留 NativeCore（JNI 入口）及 Rust 回调接口。
-keep class com.forgottenmelody.download.NativeCore { *; }

# 4) 保留程序入口（Boot 负责解包 classes.bin 后反射调用 Main）。
-keep class com.forgottenmelody.Boot {
    public static void main(java.lang.String[]);
    public static java.lang.ClassLoader loader();
    public static int verifyAll();
    public static int packedClasses();
}
-keep class com.forgottenmelody.Boot$* { *; }
-keep class com.forgottenmelody.Main {
    public static void main(java.lang.String[]);
}

# 5) Swing 通过反射实例化 LookAndFeel，保留其无参构造与公共成员。
-keep class com.forgottenmelody.ui.** { *; }

# 6) OptiFine 安装器通过子进程按类名启动，类名不能被混淆/裁剪。
-keep class com.forgottenmelody.mc.OptiFineHeadless {
    public static void main(java.lang.String[]);
}
-keep class com.forgottenmelody.mc.OptiFine { *; }

# ---- 以下为体积激进优化选项，确认兼容性后再取消注释 ----
# -optimizationpasses 3
# -overloadaggressively
# -repackageclasses ''
# -allowaccessmodification
