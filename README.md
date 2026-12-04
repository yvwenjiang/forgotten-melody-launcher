<p align="center">
  <img src="assets/unfinished-strings.jpg" width="360" alt="未尽之弦 · Unfinished Strings">
</p>

<h1 align="center">未尽之弦 · Unfinished Strings</h1>

<p align="center">
  <i>有些旋律并未结束，只是暂时无人奏响。</i>
</p>

<p align="center">
  一个以现代技术重新构建的 Minecraft 启动器。
</p>

---

## 关于这个项目

曾经，有一款来自中国开发者的 Minecraft 启动器，名为「忘却的旋律」。

它曾陪伴过一些玩家，也在那个属于 Minecraft 的年代留下了自己的印记。

后来，时间继续向前，项目停止了更新，开发者也逐渐淡出了人们的视野。

但有些东西，并不会因为时间的流逝而失去意义。一段旋律可以沉寂，一份热爱却不一定会消失。

**未尽之弦（Unfinished Strings）** 正是由这样的想法启发而来。

我们希望以现代的软件工程理念，重新探索 Minecraft 启动器的设计与可能性。它不是对过去的简单复刻，也不是对旧项目的替代，而是一个拥有独立架构、独立设计与独立发展方向的新项目。

我们尊重曾经的作品，也希望为这份记忆奏响新的篇章。

### 项目愿景

我们希望打造的不只是一个能够启动 Minecraft 的工具，而是一个开放、模块化、可扩展，并且能够长期发展的启动器平台。

- **模块化架构**：核心服务、用户界面与扩展能力合理分离。
- **多语言协作**：Java、Rust、Python 各司其职，而不是互相将就。
- **开放扩展**：通过插件机制让功能能够独立扩展。
- **多种交互方式**：GUI、TUI 与 Web UI 共存，核心不知道你用的是哪一个。
- **稳定可靠**：重视下载管理、实例管理、异常恢复与数据安全。
- **开放生态**：为开发者提供清晰的接口和扩展能力。

### 设计理念

我们相信，一个好的启动器不应该被某一种界面或某一种技术所限制。

> **核心负责能力，界面负责交互，插件负责扩展。**

每个模块都应该有清晰的职责，每项能力都应该有明确的边界。我们希望在保持轻量与易用的同时，为未来的功能扩展留下足够的空间。

### 项目状态

项目仍在持续开发与完善中。部分功能、接口和架构设计可能发生变化；对于尚未稳定的功能，请以实际代码和版本说明为准。

当前版本 V10，产物形态：

```bash
# 全部功能，一个文件（启动器自身需要系统已有 Java 8+；游戏用的 JRE 由它自己装）
忘却的旋律.exe                  # 单文件 Windows 版，876 KB

# 同一个核心里，界面可以被换掉
java -jar launcher-ui.jar --ui retro                       # 2014 复刻界面（原版 5.31 风味）
java -jar launcher-core.jar --ui-module rtml-tui.jar       # 终端 TUI
java -jar launcher-ui.jar --web                            # 网页界面（Voxel Launcher），嵌在 Java 窗口里
java -jar launcher-core.jar --ui-module voxel-web.jar      # 同上，模块形式（兼容）

# 或者根本不要界面，让别的程序驱动它
java -jar launcher-core.jar --core-service 127.0.0.1:25580
```

### 关于名称

项目更名为「未尽之弦」，但**发行物的内部标识暂时保持不变**：

| 位置 | 现在的值 | 原因 |
| --- | --- | --- |
| 包名 / 仓库名 | `forgotten-melody` | 改了会让自动更新、包管理器、已有安装对不上 |
| Windows 可执行文件 | `忘却的旋律.exe` | 同上；快捷方式与用户习惯也依赖它 |
| JAR / 原生库 | `launcher-core.jar`、`mc_download` | 属于对外契约（插件与其他语言调用） |
| 界面标题、文档 | **未尽之弦** | 玩家看到的部分已经切换 |

改名不是难事，难的是改名之后所有旧版本的更新链、快捷方式、插件路径还得能用。所以这些内部标识会在一个**明确的主版本**里统一迁移，而不是现在悄悄换掉。

### 致敬与声明

本项目的命名理念与精神意象受到曾经的 Minecraft 启动器「忘却的旋律」启发。

我们对原作者及其作品怀有敬意，也感谢曾经为 Minecraft 社区创造优秀工具的开发者们。

**未尽之弦是一个独立开发的新项目**，并非原「忘却的旋律启动器」的官方续作，也不代表原作者参与或认可本项目。本项目与原项目之间不存在未经授权的官方继承关系，也未复用其任何代码（原版为易语言/EPL 编写）。

原版素材（图标、皮肤、横幅）版权属原作者，**All rights reserved**，不在本项目授权范围内；本项目对其使用方式与范围见 [`NOTICE`](NOTICE) 第 1 节。

### 开源协议

**分开授权**：启动器本体 LGPL-3.0-or-later，网页界面 MIT，终端界面 GPL-3.0-or-later。
细则见 [7. 许可](#7-许可)、[`NOTICE`](NOTICE) 与 `LICENSES/`。

---

## 目录

- [下载与安装](#下载与安装)
- [1. 和别的启动器比，差别在哪](#1-和别的启动器比差别在哪)
- [2. 特殊功能](#2-特殊功能)
- [3. 架构](#3-架构)
- [4. 关键取舍（以及为什么这么选）](#4-关键取舍以及为什么这么选)
- [5. 构建与运行](#5-构建与运行)
- [6. 目录结构](#6-目录结构)
- [7. 许可](#7-许可)

---

## 下载与安装

三个界面**分别是独立的发行版**，可以同时装（包名不同、`/usr/bin` 下的命令也不同）：

| 界面 | 形式 | Linux 命令 | Windows 入口 |
| --- | --- | --- | --- |
| 内置 Swing（桌面） | 复古窗口界面 | `forgotten-melody` | `忘却的旋律.exe` / 开始菜单 |
| 终端 TUI | ANSI 真彩、可在 SSH 里用 | `forgotten-melody-tui` | `forgotten-melody-tui.cmd` |
| 本地网页 | 浏览器操作 | `forgotten-melody-web` | `forgotten-melody-web.cmd` |

三个界面**业务能力完全对齐**：都能装游戏版本（含 Forge/Fabric/NeoForge/Quilt 与
OptiFine）、都能在线下载模组 / 资源包 / 光影 / 整合包，差别只在呈现方式。

**两种 CPU 架构**：`x86_64`（Intel/AMD）与 `aarch64`（ARM64：树莓派、ARM 服务器、
Apple Silicon 虚拟机、Windows on ARM）。

### Linux

| 格式 | 适用系统 | 安装方式 |
| --- | --- | --- |
| `.deb` | Debian / Ubuntu / Deepin / UOS | `sudo apt install ./forgotten-melody_10.0.0_amd64.deb` |
| `.rpm` | Fedora / RHEL / openSUSE / 麒麟（仅 x86_64） | `sudo dnf install ./forgotten-melody-10.0.0-1.x86_64.rpm` |
| `.pkg.tar.zst` | Arch / Manjaro / EndeavourOS | `sudo pacman -U forgotten-melody-10.0.0-1-x86_64.pkg.tar.zst` |
| `.tar.gz` | 任意发行版，解压即用 | 运行解压目录里的 `.sh` |
| `.AppImage` | 任意发行版（仅 x86_64） | `chmod +x` 后双击 |

包名里带 `amd64`/`arm64`（deb）或 `x86_64`/`aarch64`（其它）。ARM64 没有 `.rpm`
和 `.AppImage`：前者需要能识别该平台表的 rpmbuild，后者需要 aarch64 的 AppImage
runtime——这两样本仓库目前不具备，ARM64 用户请用 `.deb` / `.pkg.tar.zst` / `.tar.gz`。

### Windows

| 文件 | 说明 |
| --- | --- |
| `*-windows-x86_64-setup.exe` | 安装包，**安装时在线下载 Java**（约 40 MB，装到安装目录的 `jre\`） |
| `*-windows-x86_64-nojava-setup.exe` | 安装包，**不下载 Java**，用系统已有的 Java 8+ |
| `*-windows-x86_64-portable.exe` | 单文件，双击即用，不安装（需要系统有 Java 8+） |
| `*-windows-aarch64-*` | 同上三件，给 Windows on ARM |

安装包只有 **0.9 MB**：JRE 不在包里，安装时用 PowerShell 从 Adoptium 官方 API 拉取。
装到 `%LOCALAPPDATA%\Programs\...`，全程不弹 UAC，卸载项写 HKCU。

### 只要零件

不想装整包，或者要自己写界面/嵌进别的程序，可以直接取这些：

| 文件 | 内容 |
| --- | --- |
| `forgotten-melody-core-10.0.0.jar` | 业务层（无界面，可 `--core-service`） |
| `forgotten-melody-ui-10.0.0.jar` | Swing 界面（与 core 同目录即可 `java -jar`） |
| `forgotten-melody-tui-10.0.0.jar` | 终端界面模块（`--ui-module`） |
| `forgotten-melody-web-10.0.0.jar` | 网页界面模块（`--ui-module`） |
| `mc_download-10.0.0-linux-{x86_64,aarch64}.so` | Rust 服务核心（下载 + 版本 + 内容搜索） |
| `mc_download-10.0.0-windows-{x86_64,aarch64}.dll` | Rust 服务核心（下载 + 版本 + 内容搜索） |
| `*.deflate` | 同上的预压缩版（启动器自己会解压，省磁盘） |

原生库也可以完全不用：删掉它启动器会回退到纯 Java 的 HTTP 实现，功能一样、下载慢一些。

## 1. 和别的启动器比，差别在哪

先说清楚对比对象：**HMCL**（Java，GPLv3）、**PCL2**（C#/.NET，开源）、
**官方启动器**、**MultiMC / Prism Launcher**（C++/Qt）。它们的共同点是
「面向玩家的一体化应用」——启动器就是一个大程序，界面和业务长在一起。

这个项目走的是另一条路：**把启动器拆成「核心 + 界面 + 插件」三层，每一层都能单独换**。

| 维度 | 本启动器 | HMCL / Prism | PCL2 | 官方启动器 |
| --- | --- | --- | --- | --- |
| 分发包体积 | **876 KB**（单 EXE；Windows 安装包 0.9 MB，安装时在线取 Java） | ~15 MB + 需自备 JRE | ~10 MB（.NET 自包含更大） | ~数 MB + 完整 MSIX 运行时 |
| 需要预装 Java 才能**打开界面** | 需要（Java 8+），**但不捆绑 JRE**——省下的 40 MB 换成「游戏用哪个版本就用时装哪个」 | 需要 | 不需要（.NET） | 不需要 |
| 游戏需要的 JRE | 界面内一键从 Adoptium 装到 `~/.forgotten-melody/jre/` | 支持 | 支持 | 由官方运行时托管 |
| 界面可否替换 | **可以**（`--ui-module`，换 TUI/网页/自研） | 只能改皮肤/主题 | 只能改主题 | 否 |
| 无界面运行 | **可以**（`--core-service`，Socket + JSON-RPC 2.0） | 否 | 否 | 否 |
| 别的语言能驱动核心吗 | **能**（Python / Node / Rust / C# 直接连） | 否 | 否 | 否 |
| 插件系统 | **进程内隔离的 Python 子进程 + 能力白名单** | 有插件（JVM 内，权限靠约定） | 无 | 无 |
| 下载引擎 | **Rust，Range 探测 + 分段并发 + 秒级取消** | Java 线程池 | .NET | 官方 CDN |
| 报错分析 | **27 条带稳定 id 的规则 + 可喂给本地 AI 的瘦身摘要** | 有日志诊断 | 有崩溃分析 | 只有错误码 |
| 业务代码引用了 Swing 吗 | **编译期禁止**（core 的 classpath 里没有 ui，两阶段编译） | 无强制 | 无强制 | 无强制 |
| 协议 | LGPL-3.0-or-later | GPLv3 | 开源 | 专有 |

一句话概括差异：**HMCL 和 Prism 是「应用」，这个项目是「启动器内核 + 若干可替换前端」**。

这个差别带来三件别人做不到的事：

1. **在任何有 JVM 的机器上跑起完整功能**——NAS、树莓派、CI、Docker 里没有 X11，
   `--core-service` 照样能把版本装好、把游戏启动起来；TUI 模块甚至能在纯 SSH 终端里操作。
2. **换界面不用重写业务**——`ui-modules/voxel-web` 是照着 Voxel Launcher 的视觉语言
   重写的网页前端，一行业务代码都没写，全部走 core 的公开门面。
3. **界面崩了不影响核心**——`LinkageError`（原生库架构不匹配、DLL 缺失）会被捕获并
   回退到纯 Java 实现，而不是让整个启动器起不来。

---

## 2. 特殊功能

### 2.1 单文件 876 KB：不捆绑运行时，改用时装

先说清楚：**启动器自己也要 Java**（Java 8+ 即可打开界面，`launch4j-single.xml`
里 `minVersion=1.8.0`、`bundledJre64Bit=false`）。它省掉的不是「Java 这个依赖」，
而是**把 JRE 打进安装包**这 40 MB——换成「游戏要用哪个版本，就用时装哪个」。

装完之后，界面里能干这些事（针对的是**给 Minecraft 用的** JRE）：

- 「设置 → Java 运行时」里点**自动下载**，走 Adoptium 官方 API 拉 Temurin JRE，
  解压到 `~/.forgotten-melody/jre/<主版本>/`，不做注册表、不改 `PATH`；
- 「深度搜索」会递归扫 `Program Files`、各盘符、`~/.gradle/jdks`、`~/.sdkman`、
  `~/.jdks`、JetBrains Toolbox、`/opt`、`/usr/local`，按 `bin/java` 与 JDK 的 `release`
  文件双重识别，实测能找出普通检测漏掉的 `~/tools/jdk17`（10 秒内完成，带进度）。

这 876 KB 的构成（每一块都试过能不能再压）：

| 部件 | 字节 | 说明 |
| --- | --- | --- |
| 业务 + 界面字节码 | 558 734 | 634 个类，`-g:none` 无调试表，zopfli 极限压缩 |
| Rust 服务核心 | 194 452 | 315 392 B 的 MSVC 产物，zopfli 后 51% |
| Launch4j 外壳 | 69 120 | 32 位 GUI head + 图标 + 版本资源 |
| 原版皮肤与图标 | 19 549 | 明文 JPEG/ICO，本身不可压缩 |
| 清单 / 许可 | 12 585 | `META-INF`、`Boot` 引导类 |

再往下压需要动产品本身（丢皮肤、丢某个功能），不是压得动了。

体积是怎么压到 876 KB 的：Java 侧 ProGuard 只做 shrink（**关闭 optimize**，因为
optimize 会改名，而双 blob 拆分依赖包路径）、Rust 侧 `opt-level="z"` + `lto` +
`codegen-units=1` + `strip` + nightly 的 `panic="immediate-abort"`、原生库在包里以
deflate 存放，运行时才解到临时目录再 `System.load`。体积明细见
[`docs/构建与测试.md`](docs/构建与测试.md)。

### 2.2 核心是「无头优先」的，不是「界面减掉」

这不是把一个写好的界面程序砍掉窗口，而是**从编译期就禁止业务代码碰 AWT**：

```
scripts/compile-java.sh --separate
  ├─ 第一步：javac 全部业务类（classpath 里没有 ui 目录）
  └─ 第二步：javac 界面类（classpath = 第一步的产出）
```

第一步的 classpath 里根本没有界面代码，所以业务代码里只要出现 `import javax.swing.*`
或 `java.awt.*`，**构建就失败**。这条约束不靠 code review，靠编译器。

原本有 5 处泄漏，都被这条规则当场抓住并替换掉了：

| 原来 | 现在 |
| --- | --- |
| `NativeBridge` 用 `SwingUtilities.invokeLater` 更新进度 | `util.UiThread.run(...)`，没有界面委托时**直接内联执行** |
| `JavaRuntime` 两处 `SwingUtilities.invokeLater` | 同上 |
| `Engine.openInBrowser` 用 `java.awt.Desktop` | `util.Platform.openUrl`，按平台调 `rundll32` / `open` / `xdg-open` |

`UiThread` 的设计很有意思：它没有「headless 特殊分支」。**没有委托时就是同步执行**——
这本来就是无界面语义，业务代码不需要知道自己在哪个环境里跑。

### 2.3 整个启动核心是一个 JSON-RPC 服务

```bash
java -jar launcher-core.jar --core-service 127.0.0.1:25580
```

`127.0.0.1` 上开一个 Socket，帧格式是「4 字节小端长度 + UTF-8 JSON-RPC 2.0」。
Python / Node / Rust / C# 想调用启动器核心，不用碰 JVM，连过来发 JSON 就行：

```json
{"jsonrpc":"2.0","id":1,"method":"version.list","params":{}}
{"jsonrpc":"2.0","id":2,"method":"launch.plan","params":{"id":"1.20.1-forge"}}
```

暴露的方法是从 `Dispatcher` 动态查的（`core.info` 返回当前注册列表），不是硬编码的
清单——加一个方法不用改文档。目前有 27 个：`core.ping` `core.info` `instance.scan`
`instance.layout` `instance.get` `version.list` `version.verify` `launch.plan`
`launch.status` `launch.stop` `diagnose.analyzeLog` `diagnose.digest`
`content.search*` `content.install*` `auth.*` `plugin.*` `event.*`。

安全边界：只绑回环地址、无认证（刻意如此——本机进程即信任边界）、错误信息不含令牌。

### 2.4 界面是可插拔模块

三个产物，一个核心：

```
launcher-core.jar   ← 全部业务 + 27 个 RPC 方法（不含任何 Swing/AWT）
      ↑ 依赖
launcher-ui.jar     ← 内置 Swing 界面（复古版 / 2014 版两套）
      ↑ 依赖（同一个门面）
ui-modules/*.jar    ← 终端 TUI / 本地网页 / 你自己写的
```

`Boot` 用 `URLClassLoader(module.jar, parent = 启动器类加载器)` 加载模块，
方向是**单向的**：模块看得到 core，core 看不到模块。加载失败就打印用法并退出，
不会拖垮主程序。

两个随仓库发行的模块：

| 模块 | 形态 | 特点 |
| --- | --- | --- |
| `rtml-tui` | ANSI 真彩终端界面 | 纯 SSH 可用；页面化布局；`--snapshot` 可渲染单帧做测试；版本安装向导 + 模组/资源包/光影/整合包在线下载 |
| `voxel-web` | 本地网页（JDK 自带 HttpServer + JavaFX WebView；`launcher-ui.jar --web` 直接开窗口） | `/api/*` 全走 core 门面；`X-Voxel` 头做 CSRF 防护；端口占用自动 +1 重试；远程版本可浏览点选，四类内容在线下载 |

想换 JavaFX / SWT / Electron？写一个带 `main` 的 jar，调 `com.forgottenmelody.api.Facade`
就行，详见 [`docs/附加界面模块.md`](docs/附加界面模块.md)。

### 2.5 插件系统：Python 子进程 + 能力白名单

内核只做「进游戏必经的路」（登录、版本、下载、启动）。原版里那些锦上添花的功能——
服务器列表、更新检查——放进 `plugins/`，装上就用，不装也不影响进游戏。

插件不是 JVM 里跑的代码，**是独立进程**：

```
launcher-core ──stdin/stdout 上的 JSON-RPC──> python plugin_ipc.py --> 你的 main.py
```

为什么用子进程而不是 `URLClassLoader` 加载 jar：插件崩了不会带走启动器，插件升级
不用重启启动器，插件可以用它自己喜欢的语言和库（示例里就有 PySide6 窗口和
本地 Ollama 调用）。

权限模型是**声明式白名单**：`plugin.json` 里声明能力，宿主按表换算成允许调用的方法，
没声明的一律回 `capability_denied`。

| 能力 | 允许调用的方法 |
| --- | --- |
| `instance.read` | `instance.scan` `instance.layout` `instance.get` `version.list` `core.ping` `core.info` |
| `diagnose.read` | `diagnose.analyzeLog` `diagnose.digest` |
| `instance.write` | `instance.create` `instance.delete` `instance.rename` |
| `version.install` | `version.install` `version.repair` `version.verify` |
| `launch.execute` | `launch.plan` `launch.launch` `launch.stop` `launch.status` |
| `content.search` / `content.install` | 模组与整合包的检索 / 安装 |
| `auth.read` / `auth.write` | 账号列表 / 设备码登录（**永远拿不到 accessToken**） |
| `plugin.data` / `event.read` / `plugin.ui` | 私有数据、事件订阅、打开自定义窗口 |

插件目录默认是空的——**发行包里不带任何插件**。示例插件在仓库的 `plugins/` 下：

| 示例 | 演示什么 |
| --- | --- |
| `example-logic-plugin` | 最小可用插件：订阅启动事件、写自己的数据 |
| `example-ui-plugin` | PySide6 自定义窗口（没装依赖自动退回文本模式） |
| `example-h5-plugin` | 本地 HTTP 面板，插件自己起服务、自己开浏览器 |
| `example-ai-diag` | 订阅 `launch.status`，把 `diagnose.digest` 喂给本地 Ollama 做结论 |
| **`server-status`** | 服务器列表：MC 协议 ping 出 MOTD / 在线人数 / 延迟（补原版「服务器主页」） |
| **`launcher-update`** | 查上游 Release 提示新版（补原版 checkversion，不自我替换） |

后两个是**真正用来补功能的**，不是示例。原版每一条功能现在在哪，见
[`docs/原版功能对照.md`](docs/原版功能对照.md)。

Python 从哪来：优先用你配置的解释器 → 启动器自己装的（Windows 一键装
`python-build-standalone` 到 `~/.forgotten-melody/runtime/python`，36 MB，可选 sha256 校验）
→ 系统 `PATH`。Linux/macOS 不自动装（一个解释器 36 MB，比整个启动器大 40 倍），
只打印各发行版的安装命令。

### 2.6 报错分析：27 条规则 + 「可以喂给 AI 的瘦身摘要」

崩溃日志动辄上万行，其中 90% 是噪音。这里的做法分两层：

**第一层：规则匹配，27 条规则，每条有稳定的 id。**

```
launch.missing-user-properties   jvm.unrecognized-option     launch.exit-trapped
jvm.security-manager-exit        loader.forge-fingerprint    java.too-old
jvm.out-of-memory                mod.fabric-api-missing      mod.dependency
loader.duplicate-library         ...
```

规则 id 是稳定的（不是下标），所以插件、文档、外部工具都能引用。
匹配到的规则会给出「这是什么」+「怎么修」，而不是把日志原样甩给你。

**第二层：`diagnose.digest`，把 22 000 字符的日志压到 1 300 字符。**

只保留根因异常、第一条 `Caused by`、命中的规则、MC/加载器/Java 版本。
**不含 tokens、不含 accessToken、不含玩家路径**——这是唯一允许离开启动器的东西。

**AI 不在启动器里。** 模型选哪个、端点在哪、要不要联网，是**插件**的决定。
启动器只提供 `LogAnalyzer.Context`（日志摘要 + 根因 + 规则命中 + 版本信息）和一个
`toPrompt(systemPrompt)` 的拼装方法。这样做的理由很实际：把日志发给第三方是个
有风险的隐私决定，它应该活在一个用户看得见、能删掉的插件里，而不是藏在启动器里。

`plugins/example-ai-diag` 就是这么干的：默认连本机 Ollama（`127.0.0.1:11434`，
`qwen2.5:7b`），配置文件每次分析都重新读，改了不用重启。

### 2.7 Rust 下载引擎：Range 分段并发 + 三态加载

原生库是 `cdylib`（给 Java 用）+ `rlib`（给自己用），同时导出一套纯 C ABI
（`native-rust/include/mc_download.h`），**不依赖 Java 也能单独用**。
服务层（下载、版本、扫描、内容搜索）在 Rust，编排与界面在 Java——
清单与边界见 [`docs/服务层迁移到Rust.md`](docs/服务层迁移到Rust.md)。

下载逻辑：

- **Range 探测**：先发一个 `Range: bytes=0-0` 看服务端认不认，认就分段并发，
  不认就退回单线程——不是所有镜像都支持断点续传；
- **秒级取消**：`launch.stop` 之后在途的下载立即中断，临时文件清理干净；
- **落盘校验**：按 `size` 核对落盘大小（防镜像返回截断文件），再算 SHA-1；
- **手动重定向 + 重试**：`nyquest 0.4` 的阻塞客户端封了一层，因为部分镜像的 302
  后面挂着 `403`，自动跟随会拿到错误页。

加载是**三态**的，任何一环失败都不影响可用性：

```
System.loadLibrary("mc_download")      // 1. 系统库路径 / EXE 内嵌释放
  ↓ 失败
loadBesideJar()                         // 2. jar 同目录的 .dll / .so
  ↓ 失败
loadFromJar()                           // 3. 从 jar 里取出 .deflate，解压，加载
  ↓ LinkageError（架构不匹配 / 缺 VC 运行库）
纯 Java 实现（HttpURLConnection）        // 4. 捕获后回退，功能完整只是慢
```

第 4 步是刻意留的：玩家在公司电脑上、在 32 位系统上、在 Wine 里跑，
都不该因为一个下载加速库而打不开启动器。

### 2.8 版本隔离与「实例」概念

三种模式，默认**完全隔离**：

| 模式 | `--gameDir` | 效果 |
| --- | --- | --- |
| `full` 完全隔离（默认） | `versions/<id>/` | 存档、配置、模组、资源包、截图全部独立 |
| `version` 模组隔离 | `versions/<id>/` | 同上，但 `saves`/`screenshots` 用目录联接指回根目录（存档共享） |
| `off` 关闭隔离 | 游戏根目录 | 和官方启动器一致 |

隔离模式切换时，模组/配置/存档会自动搬到新位置。移动一律走 `FileOps.move`
（rename 优先，跨分区退回复制+删除），**目标已存在的文件不覆盖**，只补齐缺失项——
整理过程不会破坏已有存档。

`inheritsFrom` 只保留**直接父版本**，不做全链合并。理由：链式合并时任何一层被改过，
你就再也说不清运行时到底用的哪个库。

**重装同一个版本 = 新建一个 `-2` 实例并复制文件**，而不是覆盖。玩家点「重装」
的心理预期是「我要一份干净的」，不是「把我现在这份修好」。只有**没装完**的安装
才会真正续传。

### 2.9 自动修复只修「确定坏了」的

`AutoRepair` 按顺序尝试：文件校验 → 重新下载 → 补全模组依赖 → 修正 Java → 复检，
任何一步失败都不中断后续步骤。

但它**只删确定有问题的东西**：损坏的 jar（大小/SHA-1 不符）、指向不存在文件的
`-javaagent`、Java 9+ 才有的 GC 参数放在 Java 8 上。玩家手写的参数一律不动——
把它们悄悄删掉比崩溃更糟，因为玩家不会知道自己写的东西去哪了。

`-Dfml.*` 这类「其实是游戏参数却写在 JVM 参数里」的项会被**挪到游戏参数**，
而不是删除。

### 2.10 模组三件套（都是实验开关，默认关）

| 功能 | 解决什么问题 |
| --- | --- |
| `mod_triage` 日志归类 | 整合包里混进 `mods/1.jar`、改名或元数据损坏的 jar，启动器读不出它是谁。用 `latest.log` / `debug.log` / `crash-reports` 里点名的文件名反查 modid，给它归位 |
| `mod_sort` 按版本分流 | 一开始没开隔离，模组全堆在 `.minecraft/mods`；开隔离后如果一股脑搬进当前版本，1.19.2 的模组会跟着进 1.20.1 → 直接崩。按每个 jar 自己声明的版本信息分流 |
| `mod_triage` 之外还有 | 依赖补全（读 jar 元数据 → Modrinth 补前置）、重名/冗余检测、分页、排序、英文名机器翻译（有道 → MyMemory → 保留原文） |

### 2.11 原版观感

原版「忘却的旋律启动器」是易语言/EPL 写的、UPX 3.91 压缩的 32 位程序。重制版
**没有复用它的一行代码**（语言都不同），但把它的视觉还原了：同一套配色、
同一张背景、同一套「复古 / 2014」两代界面。原版 INI 配置 `mclauncher.cfg` 也还在读，
所以老用户的配置能直接迁移。

原版依赖的 `authserver.mojang.com` 已随 Mojang 账号迁移微软账号而下线，
`mcsky.net` / `googlecode` / `s3.amazonaws.com` 等端点也全部失效——这些都被替换掉了，
但配置格式保留。

原版素材（图标、皮肤、横幅）**版权属于原作者，不在本项目授权范围内**，
以明文随源码与发行包分发（早期版本曾用 AES 容器封装，因「口令写在源码里」不构成
任何实际保护，已移除），说明见 [`NOTICE`](NOTICE) 第 1 节。

---

## 3. 架构

### 3.1 分层

```
┌──────────────────────────────────────────────────────────────┐
│  前端（任选其一，互相不知道对方存在）                          │
│  launcher-ui.jar（Swing） │ rtml-tui │ voxel-web │ 你的模块    │
└───────────────┬──────────────────────────────────────────────┘
                │  ①进程内：com.forgottenmelody.api.Facade
                │  ②跨语言：--core-service，Socket + JSON-RPC 2.0
┌───────────────┴──────────────────────────────────────────────┐
│  launcher-core.jar（业务层，编译期禁止引用 Swing/AWT）         │
│                                                              │
│  api/      Facade · FacadeInstall · FacadeContent · Task      │
│  core/     Engine · Dispatcher · Capabilities · CoreService   │
│  mc/       版本 · 启动 · 加载器 · 隔离 · 模组 · 整合包 · 修复  │
│  auth/     微软设备码 · 外置登录（authlib-injector）· 离线    │
│  download/ NativeBridge · NativeCore(JNI) · HttpUtil          │
│  plugin/   插件宿主（Python 子进程）· PythonRuntime            │
│  util/     Json · Text · Digest · FileOps · UiThread · Platform│
└───────────────┬──────────────────────────────────────────────┘
                │  JNI（三态加载，失败回退纯 Java）
┌───────────────┴──────────────────────────────────────────────┐
│  native-rust（cdylib + rlib + 纯 C ABI）                      │
│  install.rs 完整安装流水线      downloader.rs Range 分段并发   │
│  version.rs 继承合并/规则求值    sha1.rs 纯 Rust SHA-1          │
│  http.rs 手动重定向+重试        capi.rs 脱离 Java 也能用       │
└──────────────────────────────────────────────────────────────┘
```

### 3.2 启动流程

```
忘却的旋律.exe（Launch4j 头，内嵌 launcher.jar + mc_download.dll）
  └─ Boot.main()
       ├─ 解压内嵌 jar/dll 到临时目录
       ├─ 读 classes.bin（core 的压缩类集合）→ 自定义 ClassLoader
       ├─ 读 ui-classes.bin（界面类集合）→ 另一个 ClassLoader
       │    └─ 缺 ui-classes.bin ⇒ 这是无界面发行版，打印用法后 exit 2
       └─ 反射调用 com.forgottenmelody.ui.UiMain.main()
            ├─ UiThread.setDelegate(new SwingUiThread())   ← 唯一的 Swing 接线点
            ├─ UiScale.fitToScreen()                        ← 小屏强制适配
            ├─ Theme 应用 Windows Classic L&F
            └─ MainFrame → Facade.get() → Engine
```

`Boot` 不知道自己启动的是 Swing 还是 TUI——它只认 `--ui-module` 或默认类名。
这就是「界面可替换」在代码里的落点。

### 3.3 双 blob 打包

`launcher.jar` 里没有散落的 `.class`，只有两个压缩块：

```
launcher-java/
  classes.bin        core 的全部 class（约 314 个）
  ui-classes.bin     ui 的全部 class（约 327 个）
  META-INF/MANIFEST  Main-Class: com.forgottenmelody.Boot
  META-INF/LICENSE   LGPL-3.0 全文
  META-INF/NOTICE    第三方与原版素材说明
```

用 blob 而不是普通 jar entry，是为了让 ProGuard 之后的类名仍然可以按
`com/forgottenmelody/ui/` 前缀切分（所以 ProGuard **必须**保留包名，
代价约 8.5 KB）。

### 3.4 插件通信

```
CoreService/Engine ─┐
                    ├─ Dispatcher（27 个 handler，能力白名单前置）
PluginHost ─────────┘
   │ spawn: python plugin_ipc.py
   │ 每行一个 JSON 对象（NDJSON），不是 LSP 那种 Content-Length 头
   ↓
plugin_ipc.py
   ├─ 事件回调在**独立线程**里跑（否则 handler 里调 RPC 会自己等自己）
   ├─ 订阅快照在锁内拷贝（否则推送线程可能看到订阅前的空集合）
   └─ main.py: on_init / on_event / on_rpc
```

两个坑都是实际踩出来的死锁与竞态，写在代码注释和
[`docs/插件开发指南.md`](docs/插件开发指南.md) 里。

---

## 4. 关键取舍（以及为什么这么选）

| 取舍 | 选择 | 理由 |
| --- | --- | --- |
| Java 版本 | **锁定 Java 8 字节码**（major 52） | 玩家机器上的 Java 8 是最常见的；自己用新版 JDK 开发，产出仍能在 8 上跑 |
| 打包 JRE | **不打包** | 一个 JRE 40 MB，比整个启动器大 48 倍；改成「用时再装」 |
| 打包 Python | **不打包** | 同上，36 MB vs 876 KB；Windows 一键装，其它平台给命令 |
| 打包插件 | **不打包** | 示例插件 30 KB 不该进 EXE；而且删掉的示例不该随新版本复活 |
| ProGuard | **shrink 开、optimize 关、包名保留** | optimize 会改名，而双 blob 拆分依赖包路径 |
| 版本隔离默认 | **完全隔离** | 玩家装第二个版本时才会意识到「不隔离会互相污染」，那时已经晚了 |
| 硬链接复用 | **默认关** | 硬链接在跨分区、备份工具、某些杀软下会出怪问题；COPY 慢一点但不会错 |
| 重装同版本 | **新建 `-2` 实例并复制** | 「重装」的心理预期是一份干净的，不是把现有这份修好 |
| 自动修复 | **只删确定有问题的** | 悄悄删掉玩家手写的参数比崩溃更糟 |
| 校验时机 | 严格校验默认开，启动前校验默认关 | 前者防装坏，后者每天多等 10 秒 |
| 原子写 | `.tmp` + 原子移动 / `.part` + 移动 | 断电、磁盘满、手动 kill 都不该留下半个文件 |
| AI | **只留接口，接口划给插件** | 把日志发给第三方是有风险的隐私决定，该活在用户看得见能删掉的地方 |
| 报错分析的出口 | `digest()` 唯一，22k → 1.3k，无 tokens | 离开启动器的东西越少越好，且有测试断言不含 `accessToken` |
| `UiThread` 无委托时 | **同步执行** | 无界面语义就是同步执行，不需要特判分支 |
| `Platform.openUrl` | **不用 `java.awt.Desktop`** | Desktop 在精简 Linux 上抛 `UnsupportedOperationException`，而且会把 AWT 拖进 core |

---

## 5. 构建与运行

```bash
# 编译（两个阶段：core 的 classpath 里没有 ui，反向依赖会编译失败）
./scripts/compile-java.sh build/classes --separate

# 完整构建（Linux 上交叉产出 Windows EXE）
./scripts/build.sh              # 加 --no-exe 只出 JAR

# 原生库（4 个平台组合：linux/windows × x86_64/aarch64）
./scripts/build-native.sh       # → dist/native/

# 发行包（需要的外部工具会自动下到 build/toolchain/，不需要 root）
./scripts/get-tools.sh all      # rpmbuild / NSIS / appimagetool
./scripts/package.sh            # → dist/release/ 53 个文件

# 测试用（一个界面一个目录，自带启动脚本）
./scripts/make-test-dist.sh     # → dist/test/{swing,tui,web,core-service}/

# 测试
./scripts/test-all.sh           # 全部自动化测试
./scripts/verify-packages.sh    # 逐个解开发行包、跑起来、连一次 JSON-RPC
```

核心产物：

| 文件 | 体积 | 用途 |
| --- | --- | --- |
| `dist/windows/忘却的旋律.exe` | 897 767 B | 单文件 Windows 版（内嵌 JAR + DLL，需系统有 Java 8+） |
| `dist/linux/launcher-core.jar` | 331 611 B | 业务层（无界面，可 `--core-service`） |
| `dist/linux/launcher-ui.jar` | 265 541 B | Swing 界面（需 core 同目录） |
| `dist/linux/launcher.jar` | 590 831 B | 便捷包：core + ui 合体 |
| `dist/modules/rtml-tui.jar` | 73 918 B | 终端界面模块 |
| `dist/modules/voxel-web.jar` | 68 751 B | 网页界面模块 |

发行包（`dist/release/`，53 个文件，合计 33 MB）：

| 类 | 数量 | 文件 |
| --- | --- | --- |
| 零件 | 12 | 4 个 JAR + 4 个原生库 + 4 个 `.deflate` |
| Debian 系 | 6 | `forgotten-melody{,-tui,-web}_10.0.0_{amd64,arm64}.deb` |
| Red Hat 系 | 3 | `…-1.x86_64.rpm` |
| Arch 系 | 6 | `…-1-{x86_64,aarch64}.pkg.tar.zst` |
| 便携 tar | 6 | `…-linux-{x86_64,aarch64}.tar.gz` |
| AppImage | 2 | `…-x86_64.AppImage` |
| Windows | 18 | 3 界面 × 2 架构 × {在线装 Java, 不装 Java, 便携} |

打包原理、各格式的元数据字段、验证方式见 [`docs/发行版打包.md`](docs/发行版打包.md)；
构建细节、体积预算、完整测试清单见 [`docs/构建与测试.md`](docs/构建与测试.md)。

**测试现状：458 项断言 + 241 项发行包验证，全绿**（单元 226 + Rust 20 + 安全 98 + 服务 11 +
核心服务地址回归 12 + 插件 7 + H5 11 + 拆分包约束 19 + 界面模块 18 +
Python 运行时 29 + AI 插件 7），另有 85 项发行包验证。

---

## 6. 目录结构

```
mclauncher/
├── launcher-java/
│   ├── core/        业务层（不含 Swing）
│   └── ui/          Swing 界面
├── native-rust/     Rust 服务核心（下载 / 版本 / 扫描 / 内容搜索，cdylib + rlib + C ABI）
├── ui-modules/      可替换前端：rtml-tui / voxel-web
├── plugins/         Python 示例插件（不随发行包分发）
├── assets/            原版素材明文（版权见 NOTICE）
├── scripts/         构建 / 测试 / 打包
├── tools/           开发期验证工具
└── docs/            文档 + 两份白皮书
```

完整目录树见 [`docs/构建与测试.md`](docs/构建与测试.md)。

### 文档索引

| 文档 | 内容 |
| --- | --- |
| [`docs/架构与实现.md`](docs/架构与实现.md) | **通读入口**：进程/依赖图、每个功能落在哪个类、数据落在哪、测试盯哪里 |
| [`docs/模块拆分.md`](docs/模块拆分.md) | core / ui 的分界线、两阶段编译、SplitTest 逐条验证 |
| [`docs/附加界面模块.md`](docs/附加界面模块.md) | 写一个自己的界面模块：门面 API、加载方式、约束 |
| [`docs/插件开发指南.md`](docs/插件开发指南.md) | 插件协议、能力白名单、事件、Python 从哪来、常见死锁 |
| [`docs/报错分析与本地AI.md`](docs/报错分析与本地AI.md) | 27 条规则、`digest` 格式、为什么 AI 在插件侧 |
| [`docs/更新日志.md`](docs/更新日志.md) | 每个版本加了什么、踩了什么坑（长篇） |
| [`docs/发行版打包.md`](docs/发行版打包.md) | 53 个发行包怎么生成、元数据、自带 JRE、验证方式 |
| [`docs/构建与测试.md`](docs/构建与测试.md) | 构建、体积预算、测试清单、完整目录树 |
| [`docs/逆向分析报告.md`](docs/逆向分析报告.md) | 原版 EXE 的语言判定、资源清单、UI 文案偏移、功能流程 |
| `docs/忘却的旋律启动器重制版 · 技术路线白皮书.txt` | 原始需求（技术路线） |
| `docs/插件系统与扩展模块实施白皮书.txt` | 原始需求（插件系统） |

---

## 7. 许可

本项目**按目录分片授权**——因为不同部分的来源不同，硬套一个许可是不对的：

| 目录 / 部分 | 许可 | 全文 | 为什么是这个 |
| --- | --- | --- | --- |
| `launcher-java/`（core + 现代界面） | **LGPL-3.0-or-later** | [`LICENSES/LGPL-3.0.txt`](LICENSES/LGPL-3.0.txt) | 启动器是生态里的基础设施：允许闭源集成，但改了本体必须公开改动 |
| `ui-modules/voxel-web/`（网页界面） | **MIT** | [`LICENSES/MIT.txt`](LICENSES/MIT.txt) | 派生自 Voxel Launcher（MIT），派生作品必须保留 MIT |
| `ui-modules/rtml-tui/`（终端界面） | **GPL-3.0-or-later** | [`LICENSES/GPL-3.0.txt`](LICENSES/GPL-3.0.txt) | 派生自 RTML（GPL-3.0），派生作品必须保持 GPL |
| `plugins/`、`tools/`、`scripts/`、`native-rust/` | LGPL-3.0-or-later | 同上 | 本项目自有代码 |
| `ui-modules/*/upstream/` | 各自上游许可 | 目录内 `LICENSE` | 上游原始代码，原样随附以便对照 |

每个源文件第一行区域都有 `SPDX-License-Identifier:`，标明它属于哪一片；
`python3 tools/license-check.py` 会核对全仓库（含各分片 LICENSE 是否齐全）。

三个许可可以在同一个发行包里共存：MIT 部分可任意使用（含闭源），
GPL 部分只约束它自己那份代码的分发条件，LGPL 部分不受影响。

- 只想用启动器 → **LGPL-3.0** 就够，和以前一样；
- 想把「终端界面」拿去二次开发 → 按 **GPL-3.0** 开源你的修改；
- 想复用「网页界面」的代码或样式 → **MIT**，署名即可。

**不属于上面三个许可的部分**（详见 [`NOTICE`](NOTICE)）：

- 原版「忘却的旋律」的图标、皮肤、横幅 → **版权属原作者，All rights reserved**，
  在本仓库以明文文件存放，本项目无权替原作者再授权。

### 上游代码随附

两个派生模块都把上游原始代码**原样**放在 `upstream/` 下（Voxel Launcher v1.6.18
的 `app/web` + `app/server.py` + `app/core`；RTML 的 `src/` + `Cargo.toml`），
包括它们自己的 LICENSE。想核对「改了什么」，直接比对这两个目录就行。

网页界面要做到「完整还原」，标准就是上游那 89 个 `/api/*` 接口；
逐条进度见 [`docs/web功能对照.md`](docs/web功能对照.md)。

---

**免责声明**：本项目与 Mojang Studios / Microsoft 无关。Minecraft 是 Mojang 的商标。
使用本项目需要自行拥有正版游戏账号。

---

<p align="center">
  <i>献给那些曾经响起的旋律，</i><br/>
  <i>也献给那些尚未奏完的乐章。</i>
</p>

<p align="center">
  <b>Unfinished Strings — The melody goes on.</b>
</p>
