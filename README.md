<p align="center">
  <img src="assets/unfinished-strings.jpg" width="240" alt="未尽之弦 · Unfinished Strings">
</p>

<h1 align="center">未尽之弦 · Unfinished Strings</h1>

<p align="center">一个轻量、模块化的 Minecraft 启动器。</p>

<p align="center">
  <a href="https://github.com/yvwenjiang/forgotten-melody-launcher/releases">下载发行版</a> ·
  <a href="docs/构建与测试.md">构建与测试</a> ·
  <a href="docs/更新日志.md">更新日志</a>
</p>

## 能做什么

- **管理游戏和实例**：安装 Minecraft、常用模组加载器和整合包，管理模组、资源包和光影。实例默认隔离，移除的版本和独立存档会归档，方便找回。
- **按需选择界面**：现代桌面、2014 风格桌面、终端和本地网页共用一个核心。只需要自动化时，也可以单独运行核心服务。需要额外功能时，可从插件商店按需安装。
- **安装实例省流量**：安装时优先复用已经下载、且校验通过的文件，只下载缺失或损坏的内容。相同的整合包资源不必每次重下。
- **复用文件省空间**：多个实例可共用游戏资源和运行库；还可手动开启硬链接，进一步减少部分文件的重复占用。默认不启用硬链接；存档、截图和日志不参与安装文件复用。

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
