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
-keep class com.forgottenmelody.core.Bootstrap { *; }
-keep class com.forgottenmelody.core.CoreService { *; }
-keep class com.forgottenmelody.core.Frames { *; }
-keep class com.forgottenmelody.plugin.PluginManifest { *; }

# 3.7) 独立界面模块 ABI（ui-modules/*）
#      这些类被 rtml-tui / voxel-web 直接 import 并按原名调用。模块是**单独编译**的，
#      不参与本次混淆；如果 core 把这些名字或成员改掉，模块加载后就会
#      NoClassDefFoundError / NoSuchMethodError。因此把它们当作稳定 API 保留原名。
#      两个模块共用 com.forgottenmelody.api 门面（Facade/Task/FacadeInstall/FacadeContent）。
-keep class com.forgottenmelody.api.** { *; }
-keep class com.forgottenmelody.mc.MinecraftLauncher { *; }
-keep class com.forgottenmelody.mc.MinecraftLauncher$* { *; }
-keep class com.forgottenmelody.mc.Paths { *; }
-keep class com.forgottenmelody.mc.Isolation { *; }
-keep class com.forgottenmelody.mc.Mods { *; }
-keep class com.forgottenmelody.mc.Mods$* { *; }
-keep class com.forgottenmelody.mc.DownloadSource { *; }
-keep class com.forgottenmelody.mc.DownloadSources { *; }
-keep class com.forgottenmelody.mc.InstanceScanner { *; }
-keep class com.forgottenmelody.mc.InstanceScanner$* { *; }
-keep class com.forgottenmelody.mc.AuthlibInjector { *; }
-keep class com.forgottenmelody.auth.Account { *; }
-keep class com.forgottenmelody.auth.Account$* { *; }
-keep class com.forgottenmelody.auth.AccountStore { *; }
-keep class com.forgottenmelody.auth.AuthResult { *; }
-keep class com.forgottenmelody.config.ConfigStore { *; }
-keep class com.forgottenmelody.plugin.PluginApiRegistry { *; }
-keep class com.forgottenmelody.plugin.PluginApiRegistry$* { *; }
-keep class com.forgottenmelody.mc.Favorites { *; }
-keep class com.forgottenmelody.mc.Favorites$* { *; }
-keep class com.forgottenmelody.mc.Modpack { *; }
-keep class com.forgottenmelody.mc.Modpack$* { *; }
-keep class com.forgottenmelody.mc.Modrinth { *; }
-keep class com.forgottenmelody.mc.Modrinth$* { *; }
-keep class com.forgottenmelody.mc.CurseForge { *; }
-keep class com.forgottenmelody.mc.CurseForge$* { *; }
-keep class com.forgottenmelody.mc.FileOps { *; }
-keep class com.forgottenmelody.util.Json { *; }
-keep class com.forgottenmelody.util.Text { *; }
-keep class com.forgottenmelody.util.Platform { *; }
-keep class com.forgottenmelody.download.HttpUtil$CancelCheck { *; }

# 3.8) 模块入口本身（模块 JAR 的 Main-Class；模块单独打包时也不会被改名）
-keep class com.forgottenmelody.ui.rtml.RtmlMain { *; }
-keep class com.forgottenmelody.ui.voxel.VoxelMain { *; }

# 4) OptiFine 安装器：以子进程 `java -cp launcher.jar com.forgottenmelody.mc.OptiFineHeadless` 启动
-keep class com.forgottenmelody.mc.OptiFineHeadless { *; }

# 5) 混淆强度：短类名（包名保留，因为要按包路径切分两个 JAR）
-obfuscationdictionary proguard-dict.txt
-classobfuscationdictionary proguard-dict.txt
-dontusemixedcaseclassnames
