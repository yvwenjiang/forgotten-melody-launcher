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

未尽之弦是一款面向 Minecraft 玩家与开发者的跨平台启动器。它把版本安装、实例管理、模组与整合包维护收进同一处，也为桌面、终端、网页和自动化程序提供一套共享的核心服务。界面可以各自演进，游戏数据仍由同一套规则照管。

这份作品延续了「忘却的旋律」旧启动器的记忆，也以新的名字走向独立开发。2014 风格界面保留原有题名、图标与 `MineCraft Launcher 5.31` 水印；其余部分则采用新的品牌、结构与技术实现。旧日的形貌由此成为一段可见的来处，而非项目边界。

## 设计与技术

- **一套核心，多种入口**：现代桌面与 2014 风格桌面之外，RTML 终端界面、Voxel 本地网页和无头 JSON-RPC 服务都调用同一核心。TUI 与 Web 可作为独立模块运行，适合远程桌面、脚本和轻量环境。
- **Java 与 Rust 协作**：Java 负责版本编排、实例、账号和界面 API；Rust 以 JNI 与 C ABI 提供并发分段下载能力，也可单独作为原生库使用。核心 JAR 不依赖 Swing/AWT，终端与服务因此能在无图形环境运行。
- **让下载与磁盘各有节制**：安装流程复用通过校验的缓存内容，损坏或缺失时才重新获取；多个实例可以共享资源，硬链接需明确开启。存档、截图和运行数据留在各自实例，不进入通用内容复用。
- **可选插件与共享 SDK**：Python 插件按声明获得能力，并由独立进程承载。插件可选用共享 IPC 与 `melody.plugin_ui` SDK，把按钮和纯文本页面注册到桌面、2014、Web、TUI；未声明使用的 SDK 不会注入，插件安装后也保持禁用。插件示例与陶瓦联机实践见[插件仓库](https://github.com/yvwenjiang/forgotten-melody-plugins)。
- **把玩家数据放在首位**：版本与世界移除采用归档，修复和安装过程避开存档与外部路径；默认复制已校验内容，硬链接只作为可选策略。实例数据仍按启动器熟悉的目录组织，便于迁移与人工恢复。

## 能做什么

- 安装 Minecraft 正式版、快照与常用加载器，管理实例、模组、资源包、光影和整合包。
- 在多个实例间复用已校验的下载内容，并按需共享游戏资源，减少重复流量与磁盘占用。
- 通过内置插件商店安装 Python 扩展；插件由用户明确启用，可为多种界面贡献原生按钮与页面。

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
