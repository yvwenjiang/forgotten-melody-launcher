<p align="center">
  <img src="assets/unfinished-strings.jpg" width="240" alt="未尽之弦 · Unfinished Strings">
</p>

<h1 align="center">未尽之弦 · Unfinished Strings</h1>

<p align="center">以一枚小小的弦音，连接游戏、工具与创造者。</p>

<p align="center">
  <a href="https://github.com/yvwenjiang/forgotten-melody-launcher/releases">下载发行版</a> ·
  <a href="docs/构建与测试.md">构建与测试</a> ·
  <a href="docs/更新日志.md">更新日志</a>
</p>

## 项目简介

**未尽之弦**是一款为 Minecraft 玩家、服主与开发者设计的跨平台启动器。它管理版本、实例、加载器、模组、资源包、光影和整合包，也提供一套能够被桌面、终端、网页与脚本共同调用的核心服务。

它的名字来自一种朴素的愿望：启动游戏之外，也替玩家守住那些值得留下的东西。版本可以更替，模组可以重装，下载可以修复；存档、截图、配置和实例运行数据应当有清楚的边界，也应当在操作失误之前得到保护。

项目延续「忘却的旋律」旧启动器的记忆，却没有把旧日界面当作技术的终点。2014 风格界面保留原有题名、图标与 `MineCraft Launcher 5.31` 水印；现代桌面、RTML 终端、本地 Web 与无头服务则共享同一套新核心。旧形貌是一段来处，新的结构才是这条旋律继续向前的方式。

## 设计与技术

### 一枚核心，四种相貌

现代 Swing 桌面、2014 风格桌面、RTML 终端和 Voxel 本地网页都通过 `Facade` 与 `Engine` 调用相同的 Java 核心。网页能够安装版本，终端能够管理实例，自动化程序能够使用 JSON-RPC；界面负责呈现，版本、实例和安装规则始终在核心中保持一致。

核心还可以作为无头服务运行。`launcher-core.jar` 与 Swing/AWT 完全隔离，终端、Web 和服务器环境无需图形桌面即可使用；附加界面模块以独立 JAR 存在，能够随需求加载、替换和演进。

### Java 编排秩序，Rust 穿过网络

Java 负责版本继承、启动参数、账号、实例、模组、整合包、插件和 JSON-RPC；Rust 通过 JNI 与 C ABI 提供原生下载核心。下载器复用连接，先探测远端能力，再预分配目标文件，让多个分段直接写入各自的偏移区间，并以节流后的进度回调返回 Java。这个 Rust crate 也可以脱离启动器，作为 C ABI 原生库使用。

发行构建采用两阶段 Java 编译：先编出不接触 Swing/AWT 的 core，再编出桌面 UI。类文件会合并为压缩 blob，由 `Boot` 在运行时解包；ProGuard、资源压缩和平台原生库的独立处理共同控制发行体积，也让核心的无图形依赖落实在编译和打包过程里。

### 可验证的内容复用

安装流程不会把“文件曾经存在过”当作可信依据。下载清单中的大小、SHA-1 与 SHA-512 会共同参与校验；通过验证的对象进入内容寻址缓存，其他实例可以安全地复用。损坏、缺失或校验不符时，缓存对象会被放弃并重新获取。

内容复用只覆盖适合共享的模组、资源包和光影文件。存档、截图、日志、配置与实例运行数据留在所属实例中，不会因为清理缓存或删除版本而被悄悄卷走。版本移除、修复和重装都经过路径检查，并为玩家数据保留归档与恢复空间；硬链接是明确开启的选择，而不是默认的隐性行为。

### 插件可以生长，边界必须清楚

插件以独立 Python 进程运行，通过 JSON-RPC 帧与宿主通信。插件清单声明能力后，宿主才注入对应 SDK；安装完成的插件默认保持禁用，权限仍由用户明确开启。

共享的 `melody.plugin_ui` SDK 允许插件向现代桌面、2014 桌面、Web 与 TUI 注册按钮和纯文本页面。宿主会校验项目数量、ID、目标界面、标题、文本长度与控制字符，再把通过检查的内容交给各界面渲染。插件提供意图，宿主掌握呈现；按钮动作仍回到受能力限制的 IPC 通道中执行。

示例插件[陶瓦联机](https://github.com/yvwenjiang/forgotten-melody-plugins)保存服务器收藏与探测结果，能够在四种界面中出现一致的入口。它的 TCP 探测只说明端口是否可达，不把网络连通夸大成 Minecraft 协议、白名单、版本或登录验证已经成功。

## 能做什么

- 安装 Minecraft 正式版、快照和常用加载器，维护多个彼此独立的实例。
- 管理模组、资源包、光影和整合包，并复用经过哈希验证的内容缓存。
- 在桌面、2014 界面、终端和本地网页之间切换，或通过无头 JSON-RPC 接入自己的工具。
- 使用 Microsoft 设备码等登录方式启动游戏，并保留账号、实例和启动配置的既有目录结构。
- 从内置插件目录安装 Python 扩展，让插件向多种界面贡献按钮与页面，同时由用户决定是否启用。
- 通过 GitHub Actions 在 Linux 与 Windows runner 上重现发行构建，生成带校验文件的发行资产。

## 版本

当前主线为 **v1.0.0 正式版**。此前的 v10.0.0 属于 Alpha 版本系列，历史实现与记录继续保留在仓库中。

## 在 GitHub Actions 上一键编译

仓库自带 `.github/workflows/release.yml`。在 GitHub 的 **Actions → Build and publish release → Run workflow** 中输入 Release 标签即可；向仓库推送 `v*` 标签也会自动触发同一流程。

工作流使用 GitHub runner 编译 Linux x86_64 和 Windows x86_64，生成现代桌面、RTML TUI、本地 Web、无头核心服务压缩包、Windows 单文件 EXE，以及插件仓库中的 `terracotta-play` ZIP。构建结束后会自动创建或更新 GitHub Release，并附带 `SHA256SUMS`。生成的 `dist/` 和 `build/` 内容只存在于 runner 与 Release 资产，不提交到源码仓库。

本地也可以执行：

```bash
./scripts/build.sh --no-exe
./scripts/ci-package.sh build/ci-release
```

`ci-package.sh` 假定 Java/Rust 主构建已经完成，负责整理四种 Linux 归档、拉取插件仓库并打包陶瓦联机示例。Windows EXE 由 Actions 的 Windows runner 执行 `scripts/build.ps1` 和 Launch4j 生成。

## 快速开始

从 [GitHub Releases](https://github.com/yvwenjiang/forgotten-melody-launcher/releases) 下载适合系统和架构的包。启动器需要 **Java 8 或以上**，Minecraft 所需的 Java 由游戏版本决定。

- **桌面**：运行发行包里的桌面入口；加 `--ui retro` 可仅为本次启动切到 2014 界面。
- **终端 / 网页**：可选对应的发行包；从源码构建后也可运行 `dist/modules/run-rtml-tui.sh` 或 `dist/modules/run-voxel-web.sh`（Windows 用同名 `.bat`）。

## 界面截图

| 现代桌面 | 2014 风格桌面 |
| --- | --- |
| [![现代桌面](docs/screenshots/desktop.png)](docs/screenshots/desktop.png) | [![2014 风格桌面](docs/screenshots/retro.png)](docs/screenshots/retro.png) |

| 终端 | 本地网页 |
| --- | --- |
| [![终端](docs/screenshots/tui.png)](docs/screenshots/tui.png) | [![本地网页](docs/screenshots/web.png)](docs/screenshots/web.png) |

2014 界面保留「忘却的旋律」的托盘图标和 `MineCraft Launcher 5.31` 水印。本项目独立开发，不是原启动器的官方续作，也与 Mojang Studios 或 Microsoft 无关。

源码按目录分别使用 LGPL、MIT 和 GPL 许可证；原版图标、皮肤和横幅版权归原作者。详见 [LICENSE](LICENSE) 和 [NOTICE](NOTICE)。
