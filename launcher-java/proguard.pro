# ProGuard 规则（白皮书 5.3）
#
# 目标：Java 8 字节码收缩 + 混淆，减小 launcher.jar / EXE 体积。
#
# 注意：JNI 与 Boot 的打包类加载器都按「名字」找东西，这些必须保留原名：
#   * NativeBridge 的静态回调（Rust 通过 JNI 按名字调用）
#   * NativeCore 及其 Callback 接口（Rust 反射调用 onProgress / onLog）
#   * Boot / Main（Boot 用 Class.forName 加载 Main）
#   * OptiFineHeadless（作为子进程入口，按类名启动）

-dontoptimize
-dontwarn **
-keepattributes *
# 包名保持不动：两个 JAR 按 com/forgottenmelody/ui/ 这条路径切分
# （-repackageclasses '' 会把类压平到根包，那样就没法分了）。
-keeppackagenames com.forgottenmelody.**
-keepdirectories com/forgottenmelody,com/forgottenmelody/ui


# 1) native 方法名不能被混淆（Java_... 导出符号依赖它）
-keepclasseswithmembernames class * {
    native <methods>;
}

# 2) NativeBridge / NativeCore（含嵌套 Callback）—— JNI 双向调用
-keep class com.forgottenmelody.download.NativeBridge { *; }
-keep class com.forgottenmelody.download.NativeCore { *; }
-keep class com.forgottenmelody.download.NativeCore$* { *; }

# 3) 程序入口：Boot 解包 classes.bin 后反射加载界面入口 UiMain
-keep class com.forgottenmelody.Boot { *; }
-keep class com.forgottenmelody.Boot$* { *; }
# 界面入口（在 launcher-ui.jar 里，按类名反射加载，名字不能改）
-keep class com.forgottenmelody.ui.UiMain { *; }

# 3.5) 多进程下载的子进程入口：按类名从命令行启动
-keep class com.forgottenmelody.download.BatchWorker { *; }
-keep class com.forgottenmelody.download.BatchWorker$* { *; }

# 3.6) 附加模块：JSON-RPC 方法名、插件清单字段、能力表都是「按字符串」约定的，
#      混淆后字符串常量不受影响，但反射入口（--core-service 无头模式）要保留原名
-keep class com.forgottenmelody.core.CoreService { *; }
-keep class com.forgottenmelody.core.Frames { *; }
-keep class com.forgottenmelody.plugin.PluginManifest { *; }

# 4) OptiFine 安装器：以子进程 `java -cp launcher.jar com.forgottenmelody.mc.OptiFineHeadless` 启动
-keep class com.forgottenmelody.mc.OptiFineHeadless { *; }

# 5) 混淆强度：短类名（包名保留，因为要按包路径切分两个 JAR）
-obfuscationdictionary proguard-dict.txt
-classobfuscationdictionary proguard-dict.txt
-dontusemixedcaseclassnames
