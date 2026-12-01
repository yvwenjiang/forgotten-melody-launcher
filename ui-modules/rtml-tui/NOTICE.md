# rtml-tui · 第三方说明

本模块是「忘却的旋律启动器」的**附加界面模块**，用 Java 8 + ANSI 实现 RTML 风格的
终端界面。

- 布局、配色方案（gruvbox 默认主题与多套内置主题）、信息层级参考自
  **RTML**（<https://github.com/MEKCCK/RTML>），原项目以 **GNU GPL-3.0** 发布。
- 本模块为独立重写（纯 Java，不包含 Rust 源码，也不链接 ratatui），
  但作为参考作品的衍生，整体按 **GPL-3.0** 分发；完整许可证见同目录 `COPYING`。
- 本模块通过 `launcher-core` 的公开 API 访问业务；`launcher-core` 本身仍按项目
  原有许可证分发。

构建 / 运行方式见仓库根目录 `docs/附加界面模块.md`。
