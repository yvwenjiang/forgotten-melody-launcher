# 网页功能对照表（Voxel Launcher v1.6.18 → 本项目）

上游原始代码已原样放在 `ui-modules/voxel-web/upstream/voxel-launcher-1.6.18/`（MIT），
本表逐条列出它的 `/api/*` 接口、我们的内核里对应的能力、以及当前状态。

状态含义：

- **通**：已有等价接口，或语义完全一致
- **需适配**：内核有对应能力，但字段名/路径不同，要写一层适配
- **缺能力**：内核目前没有这个数据源，要新写（属于「内核没有的用插件/新代码补」那一类）
- **不适用**：那是 pywebview 原生窗口或旧接口，JavaFX 内嵌窗口里不需要
- **✅ 已实现**：已经在 `/voxel/api/*` 里接好（第二批、第三批已完成）

## 进度总览

| 状态 | 数量 |
| --- | --- |
| 通 | 2 |
| 需适配 | 68 |
| 缺能力 | 14 |
| 待确认 | 1 |
| 不适用 | 4 |
| **合计** | **89** |

## 逐条对照

| # | 接口 | 上游做什么 | 我们这边 | 状态 |
| --- | --- | --- | --- | --- |
| 1 | `ping` | 存活探测，返回 {ok:true} | WebServer 已有 | 通 |
| 2 | `shutdown` | 关闭启动器 | `/api/quit` | 通 |
| 3 | `account/ms/poll` | 微软登录：轮询结果 | `Facade.microsoftStatus` | 需适配 |
| 4 | `account/ms/start` | 微软登录：开始设备码流程 | `Facade.startMicrosoftLogin` | 需适配 |
| 5 | `account/offline` | 离线账号 | `Facade.addOffline` | 需适配 |
| 6 | `account/refresh` | 刷新令牌 | `AccountStore` 刷新 | 需适配 |
| 7 | `account/remove` | 删账号 | `Facade.removeAccount` | 需适配 |
| 8 | `account/rename` | 改名（离线） | `AccountStore` | 需适配 |
| 9 | `account/switch` | 切换账号 | `Facade.selectAccount` | 需适配 |
| 10 | `categories` | 搜索分类树 | Rust `content.rs` 的 facets | ✅ 已实现 |
| 11 | `counts` | 各类型已装数量 | `FacadeContent.counts` | 需适配 |
| 12 | `crash` | 崩溃报告（解析日志给结论） | `LogAnalyzer`（27 条规则） | 需适配 |
| 13 | `current` | 当前选中实例 | `Facade.selectedId()` | 需适配 |
| 14 | `data_dir` | 数据目录路径 | `Paths.root()` | 需适配 |
| 15 | `dependencies` | 依赖解析 | `Dependencies` | 需适配 |
| 16 | `download` | 下载单个资源文件 | `installMod`（按 fileId） | ✅ 已实现 |
| 17 | `download_many` | 批量下载 | `installMod` 循环 + Rust 分段下载 | ✅ 已实现 |
| 18 | `favorite/add` | 加收藏 | `Favorites` | ✅ 已实现 |
| 19 | `favorite/check` | 是否已收藏 | `Favorites` | ✅ 已实现 |
| 20 | `favorite/remove` | 取消收藏 | `Favorites` | ✅ 已实现 |
| 21 | `favorite/update` | 收藏项更新（有新版本） | `Modrinth.checkUpdates` | ✅ 已实现 |
| 22 | `favorites` | 收藏列表 | `Favorites` | ✅ 已实现 |
| 23 | `free_space` | 磁盘剩余空间 | `File.getUsableSpace` | 需适配 |
| 24 | `game_log` | 游戏输出日志 | 启动日志缓存 + `Facade.logTail` | 需适配 |
| 25 | `import_folder` | 从目录导入实例 | 实例导入（mods/config/…） | 需适配 |
| 26 | `import_pack_path` | 按路径导入整合包 | `Modpack` | 需适配 |
| 27 | `import_resource` | 导入资源（本地 jar/zip） | `Mods` 本地安装 | 需适配 |
| 28 | `import_versions` | 导入其它启动器的版本 | `InstanceScanner` + 导入对话框 | 需适配 |
| 29 | `install` | 安装一个游戏版本 | `MinecraftLauncher` 安装流程 | ✅ 已实现 |
| 30 | `install_pack` | 安装整合包 | `Modpack` | ✅ 已实现 |
| 31 | `installed` | 已安装实例列表 | `InstanceScanner`（Facade.entries） | 需适配 |
| 32 | `instance/delete` | 删除实例 | 实例删除（含保护检查） | 需适配 |
| 33 | `instance/update` | 改实例设置（内存/Java/隔离） | `Facade.saveInstanceSettings` | 需适配 |
| 34 | `instance_dir` | 打开/给出实例目录 | `Facade.instanceDir(id)` | 需适配 |
| 35 | `java` | 本机 Java 列表（路径/版本/来源） | `JavaRuntime` / `Facade.javaList` | 需适配 |
| 36 | `java_add` | 手动添加 Java 路径 | 设置里的 Java 路径项 | 需适配 |
| 37 | `java_available` | 可下载的 Java 组件清单 | `JavaDownloader` | 需适配 |
| 38 | `java_download` | 下载某个 Java 大版本 | `JavaDownloader.download` | 需适配 |
| 39 | `java_remove` | 删除启动器下载的 Java | `JavaDownloader.delete` | 需适配 |
| 40 | `java_scan` | 重新扫描本机 Java | `JavaRuntime` 探测 | 需适配 |
| 41 | `lan_ip` | 局域网 IP（联机用） | 需实现（一行代码） | 需适配 |
| 42 | `launch` | 启动游戏 | `Facade.launch` | 需适配 |
| 43 | `loader_versions` | 某个加载器的可用版本 | 同上 | 需适配 |
| 44 | `loaders` | 加载器类别与支持版本 | core `ModLoaders` + Rust `loaders.rs` | 需适配 |
| 45 | `mod/bulk_toggle` | 批量启用/禁用 | 同上 | 需适配 |
| 46 | `mod/delete` | 删除模组 | `Mods` | 需适配 |
| 47 | `mod/toggle` | 启用/禁用单个模组 | `Mods` 有排序/禁用文件改名 | 需适配 |
| 48 | `net_check` | 网络连通性自检 | `NetworkSecurityTest` 同款探测 | 需适配 |
| 49 | `open_folder` | 在文件管理器打开目录 | `Facade.open` | 需适配 |
| 50 | `open_url` | 打开网址（白名单） | `Facade.open` | 需适配 |
| 51 | `pack_peek` | 读取整合包信息（不安装） | `Modpack` 解析 | 需适配 |
| 52 | `preflight` | 启动前体检（Java/内存/文件完整性） | `Facade.checkLaunch`（27 条规则侧） | 需适配 |
| 53 | `project` | 项目详情 | `FacadeContent` project | ✅ 已实现 |
| 54 | `project_versions` | 项目版本列表 | `FacadeContent` versions | ✅ 已实现 |
| 55 | `repair` | 修复实例缺失文件 | `VersionIntegrity` | 需适配 |
| 56 | `running` | 游戏是否在跑 / 进程信息 | `Facade.running()` | 需适配 |
| 57 | `scan_folder` | 扫描任意目录 | `InstanceScanner` | 需适配 |
| 58 | `scan_games` | 扫描其它启动器/官方目录 | `InstanceScanner`（prism/official/…） | 需适配 |
| 59 | `search` | 搜模组/整合包/光影/材质/数据包 | Rust `content.rs` + Modrinth/CF | ✅ 已实现 |
| 60 | `set_current` | 切换当前实例 | `Facade.select(id)` | 需适配 |
| 61 | `settings` | 读写设置 | `Facade.settings/saveSettings` | 需适配 |
| 62 | `sources` | 下载源列表（官方/镜像） | core `DownloadSources`（已有多源） | 需适配 |
| 63 | `state` | 首页大对象：账号/实例/当前实例/设置/Java/任务/在线状态 | Facade.state()（字段名不同） | 需适配 |
| 64 | `stop` | 停止游戏 | `Facade.stop` | 需适配 |
| 65 | `tasks` | 任务队列（下载/安装进度） | `Facade` 的 `Task` 进度 | 需适配 |
| 66 | `translate` | 单条翻译（界面双语） | `Translator` | 需适配 |
| 67 | `translate_batch` | 批量翻译 | `Translator` | 需适配 |
| 68 | `update_mods` | 执行更新 | `Mods` 更新流程 | 需适配 |
| 69 | `updates` | 已装内容的新版本检查 | `Modrinth.checkUpdates` | ✅ 已实现 |
| 70 | `versions` | 可下载的游戏版本清单 | Facade `/api/versions/remote` + Rust `content.rs` | 需适配 |
| 71 | `account/skin` | 账号皮肤头像 | 需实现（Mojang 皮肤服务） | ✅ 已实现 |
| 72 | `bg` | 自定义背景图 | 需实现（存到数据目录） | ✅ 已实现 |
| 73 | `delete_preview` | 删除前预览将删什么 | 需实现 | ✅ 已实现 |
| 74 | `mcmod` | MC百科条目 | 需实现 | ✅ 已实现 |
| 75 | `mcmod_status` | 中文名抓取进度 | 需实现 | ✅ 已实现 |
| 76 | `mod_zh_status` | 中文名状态 | 需实现 | ✅ 已实现 |
| 77 | `names_zh` | 模组中文名（MC百科） | 需实现（抓 MC百科） | ✅ 已实现 |
| 78 | `pack/compare` | 整合包与实例差异 | 需实现（比对 manifest 与实例文件） | ✅ 已实现 |
| 79 | `pack/compare_file` | 同上，对文件 | 需实现 | ✅ 已实现 |
| 80 | `pack/order` | 整合包覆盖顺序 | 需实现 | ✅ 已实现 |
| 81 | `pack/sync` | 把整合包同步到实例 | 需实现 | 缺能力 |
| 82 | `pick` | 原生文件选择框 | 需实现（或走 <input type=file>） | ✅ 已实现 |
| 83 | `reveal_file` | 定位文件 | 需实现 | ✅ 已实现 |
| 84 | `save/delete` | 删除存档 | 需实现（存档目录操作） | ✅ 已实现 |
| 85 | `pack/export` | 导出 .mrpack | `Modpack` 导出（有则复用） | 待确认 |
| 86 | `focus` | 把窗口顶到前台 | `WebWindow` 自带 | 不适用 |
| 87 | `translate_old` | 旧接口 | 同上 | 不适用 |
| 88 | `ui_ready` | 前端就绪通知 | 不需要 | 不适用 |
| 89 | `window/move` | 拖动标题栏移动窗口 | WebView 里不需要 | 不适用 |

## 第二批、第三批的落地情况

| 批次 | 内容 | 实现位置 |
| --- | --- | --- |
| 第二批 | `search` `project` `project_versions` `categories` `favorites`(+增删查改) `updates` `install` `download` `download_many` `install_pack` | `ui-modules/voxel-web/.../VoxelContent.java` |
| 第三批 | `names_zh` `mcmod` `mcmod_status` `mod_zh_status`（模组中文名）、`account/skin`（皮肤，自带最小 PNG 编码器，不碰 AWT）、`save/delete` `delete_preview`（存档，限定在实例 `saves/` 下）、`pack/compare` `pack/compare_file` `pack/order`（整合包比对与展示顺序）、`bg`（自定义背景）、`reveal_file`、`pick` | `VoxelCompat.java` / `VoxelZh.java` |

**有一处是「做不了」而不是「没做」**：`pick`（原生文件选择框）。内嵌窗口是 JavaFX
WebView，没有原生对话框；而这个模块有测试盯着「不引用 Swing/AWT」，所以也不能用
`FileDialog`。现在明确返回 `ok:false` 并提示用页面自己的 `<input type="file">`，
不假装成功。

已知取舍：

- `search` 的 `total` 给的是「本页条数」并带 `partial:true` —— 我们的内容层只回当前页，
  编一个假的总数对分页更有害；
- `project` 只有 Modrinth 全量字段（CurseForge 项目详情要 API Key，暂缺）；
- `names_zh` 以**内置词库 + 本地学习表**为主，MC百科在线查询受限额与页面结构影响，
  没网也照样能用；
- 所有 `/voxel/api/*` 的失败都按上游约定回 HTTP 200 + `{ok:false,error}`。

## 怎么往下做

1. 「需适配」的那批，工作在于**对齐字段**：上游 `app.js` 用的是 `{ok:true,...}` 这套约定，
   我们现有接口返回的是自描述 JSON。适配层写在 `ui-modules/voxel-web/src/` 里，
   不要改 `upstream/` 下的原始文件。
2. 「缺能力」的那批要么在内核补数据源（MC 百科中文名、皮肤、存档管理、整合包比对），
   要么做成插件——判断标准还是那条：**不进游戏必经之路的，不进 1 MB 的发行包**。
3. 每接完一批就用 `scripts/web-api-test.js` 双向核对（页面调用 ↔ 服务端路由），
   别靠人工看。

## 与当前网页界面的关系

现在 `--web` 打开的是本项目自己写的界面（`src/main/resources/web/`），
它已经覆盖了内核全部能力；上游那份 SPA 是「完整还原」的对照标准，
移植在上面那张表里逐条推进。两套界面共用同一个内核，互不影响。
