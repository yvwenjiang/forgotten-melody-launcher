# 忘却的旋律启动器重制版 · by 大肥鱼

**作者：大肥鱼（DaFeiYu）** —— 目标：中国体积最小、下载安装最快的 Minecraft 启动器。

按《忘却的旋律启动器重制版 · 技术路线白皮书》实现的 Windows 桌面启动器：
Java 8 Swing UI + Rust JNI 多线程分段下载核心，最终由 Launch4j 组装为单个 `.exe`（< 1 MB，不捆绑 JRE）。

## 目录结构

```
forgotten-melody/
├── pom.xml                    # 父 POM（模块聚合，锁定 Java 8）
├── launcher-java/             # Java 侧，拆成两个 Maven 模块 → 两个 JAR
│   ├── pom.xml                # 聚合 POM（modules: core, ui）
│   ├── proguard.pro           # ProGuard 规则（保留包名，因为要按包路径切分两个 blob）
│   ├── core/                  # ── launcher-core.jar：业务，不含任何 Swing/AWT
│   │   ├── pom.xml
│   │   └── src/main/java/com/forgottenmelody/
│   │       ├── Boot.java      # classes.bin / ui-classes.bin 双 blob 引导
│   │       ├── auth/          # Account / AccountStore / MicrosoftAuth（设备码）
│   │       ├── config/ConfigStore.java   # 原版 INI 配置 mclauncher.cfg
│   │       ├── download/      # NativeBridge / NativeCore（JNI）/ FileDownloader / HttpUtil
│   │       ├── mc/            # 版本/启动/加载器/下载源/模组/整合包/Java 检测与校验
│   │       ├── core/          # Engine / Dispatcher / CoreService / PluginStore
│   │       ├── plugin/        # 插件系统（Python 子进程）/ PythonRuntime
│   │       ├── api/           # Facade：给「附加界面模块」用的唯一入口（Task / FacadeContent / FacadeInstall）
│   │       └── util/          # Json / Text / Digest / UiThread / Platform
│   └── ui/                    # ── launcher-ui.jar：界面，只依赖 core
│       ├── pom.xml            # 依赖 launcher-core + shade（合并便捷包）
│       ├── src/main/resources/# mclauncher.png / bgskin.jpg（原版资源，属于界面）
│       └── src/main/java/com/forgottenmelody/ui/
│           ├── UiMain.java    # 界面入口：安装 SwingUiThread 委托 + Windows Classic L&F
│           ├── SwingUiThread  # util.UiThread.Delegate 的 Swing 实现（同文件内部类）
│           └── …              # Theme / Skin / MainFrame / RetroFrame / 各对话框
├── native-rust/               # Rust 下载核心（cdylib → mc_download.dll；JNI + C ABI）
│   ├── include/mc_download.h  # C ABI 头文件（独立发布给其它程序用）
│   ├── examples/mcx_cli.rs    # 独立命令行工具（不依赖 Java）
│   ├── Cargo.toml             # nyquest 0.4 + jni 0.21；release 体积优化
│   └── src/
│       ├── lib.rs             # 模块聚合
│       ├── json.rs            # 零依赖 JSON（解析 / 序列化 / BTreeMap 有序对象）
│       ├── http.rs            # nyquest 阻塞客户端 + 手动重定向 + 重试
│       ├── version.rs         # 版本 JSON 模型 / 继承合并 / 规则求值 / 下载源重写
│       ├── sha1.rs            # 纯 Rust SHA-1 校验
│       ├── install.rs         # 完整安装流水线：依赖解析 → 任务规划 → 并发下载 → 校验
│       ├── jni_core.rs        # nativeInstall / nativeManifest 入口 + 进度回调
│       ├── versions.rs        # 本地版本列表扫描（并行 + 字段快扫 + 缓存）
│       ├── capi.rs            # 纯 C ABI（mcx_*）：动态库可脱离 Java 单独使用
│       ├── downloader.rs      # Range 探测 / 分段并发下载 / 临时文件合并 / 取消
│       └── callback.rs        # JavaVM 线程附着 + 节流进度回调
├── docs/                      # 设计与使用文档 + 两份白皮书（原始需求）
│   ├── 忘却的旋律启动器重制版 · 技术路线白皮书.txt
│   ├── 插件系统与扩展模块实施白皮书.txt
│   ├── 模块拆分.md            # core / ui 两个 JAR 的分界线与验证方式
│   ├── 附加界面模块.md        # ui-modules：只用 core API 的第三类产物
│   ├── 插件开发指南.md
│   ├── 报错分析与本地AI.md
│   └── 逆向分析报告.md
├── scripts/
│   ├── compile-java.sh        # 两阶段编译：core → ui（core 的 classpath 里没有 ui）
│   ├── packjar.py             # 打包（--blob=core|ui|both；classes.bin / ui-classes.bin）
│   ├── deflate.py             # 原生库预压缩（Linux 发行版用 .so.deflate）
│   ├── launch4j.xml           # 三文件版（EXE + JAR + DLL 同目录）
│   ├── launch4j-single.xml    # 单文件 EXE（JAR + DLL 全部内嵌）
│   ├── get-launch4j.sh        # 从 Maven Central 拉取 Launch4j（无需安装）
│   ├── nightly_manifest.py    # 临时 crate 清单：panic=immediate-abort（体积优化）
│   ├── build.sh               # Linux/macOS 构建（含单文件 EXE）
│   ├── build.ps1              # Windows 正式构建（MSVC）
│   ├── selftest.sh            # 发布前自测（Java/Rust 测试 + 渲染 + 打包校验）
│   ├── build-modules.sh       # 构建附加界面模块（ui-modules/* → dist/modules），build.sh 会自动调用
│   └── login-test.sh          # 微软账号登录诊断窗口
├── ui-modules/                # 附加界面模块（只依赖 launcher-core，单独发行）
│   ├── pom.xml                # 聚合 POM（modules: rtml-tui, voxel-web）
│   ├── rtml-tui/              # 终端 TUI（--ui-module rtml-tui.jar），GPL-3.0 衍生，见 COPYING
│   └── voxel-web/             # 本地网页界面（--ui-module voxel-web.jar），MIT 衍生，见 LICENSE
├── tools/                     # 开发期验证工具（不随 dist 分发）
│   ├── LoginTestWindow.java   # 微软登录诊断窗口
│   ├── NativeCoreTest.java    # Rust 安装流水线 E2E
│   ├── PrepareNativeTest.java # 原生链路真实启动验证
│   ├── UiShot3.java           # 主界面离屏渲染
│   ├── DialogShot.java        # 对话框离屏渲染（版本/账户/设置/下载）
│   ├── ComboInstallTest.java  # 「基础版本 + 加载器」组合安装 E2E
│   ├── ModsTest.java          # Modrinth 搜索/下载 + 本地模组启用禁用删除
│   ├── ModFeatureTest.java    # 排序/分页、依赖安装、SHA-1 更新检查
│   ├── PackFormatTest.java    # 四种整合包格式识别与安装
│   ├── DepsTest.java          # 已安装实例的依赖补全
│   ├── ComboOptiTest.java     # 加载器 + OptiFine 组合安装
│   ├── PackTest.java          # .mrpack 整合包安装 E2E
│   ├── PackedCheck.java       # 打包 JAR 的类完整性 / 原生库加载检查
│   ├── PackedInstall.java     # 用打包 JAR 实跑 prepare（反射驱动）
│   ├── ScanCheck.java         # 本地已安装版本扫描/排序检查
│   ├── SplitTest.java         # core/ui 两个 JAR 的架构约束（core 无 Swing 等）
│   └── UiModuleTest.java      # 附加界面模块端到端（TUI 快照 + 网页 API/CSRF/退出）
├── assets/original/           # 从原版 EXE 提取的图标/皮肤/横幅
└── dist/                      # 最终分发物：exe + jar + 模块 jar + dll
```

## 界面（重制版）

主界面按 `The-Melody-of-Oblivion-Remake` 的视觉语言**净室重写**（未复制其 AGPL 代码 / CSS / 图片，
仅对齐公开可见的设计语言）：无边框窗口 + 背景图缓慢交叉淡入、右上角最小化/关闭、
左下角账号玻璃卡片、右下角「启动游戏」主按钮与版本/设置/打开目录辅按钮、
底部玻璃状态栏（版本号 + 刷新 + 下载工具 + 运行日志）。
主色 `#DD916B`、圆角 12 px、字重/留白与参考项目一致；窗口 945×582，最小 880×560。

对话框统一使用浅色卡片皮肤（`ui.Skin`）：账户管理（微软设备码 / 离线）、
版本管理（左侧已安装版本列表 + 右侧「先选 Minecraft 版本，再可选加载器」的一次性安装）、
启动设置、下载工具、消息/日志窗口。

**启动版本只来自本地 `versions/`**：主界面下拉框由 `MinecraftLauncher.scanLocalVersions()`
扫描每个含 `<id>/<id>.json` 的目录并按 `releaseTime` 从新到旧排序，不再展示在线清单。
在线清单只用于「版本管理 → 下载新版本」。

**Java 自动检测与实例级配置**：`mc.JavaRuntime` 会探测 `JAVA_HOME`、`PATH`、当前 JVM、
Windows / macOS / Linux 常见安装目录中的 `java`，记录主版本、位数与厂商。启动优先级为
「实例设置 → 启动设置 → 自动选择满足要求的最低 Java」。旧版本（≤1.16.5）需要 Java 8，
新版（1.17/1.18/1.20.5+）分别需要 16/17/21；自动选择会优先使用刚好满足要求的最低版本，
避免用 Java 21/26 启动旧 Forge。单版本 Java 保存在 `mclauncher.cfg` 的 `[version_java]` 段，
不会影响其他实例。设置页提供「浏览…」与「重新检测」。

**启动前兼容性检查**：`mc.Compatibility` 在每次启动前检查版本 JSON、客户端 jar、
Java 主版本/位数、内存与 Forge/OptiFine 常见组合；错误项（如缺少 jar、Java 版本过低、
1.16.5 及更早版本误用 Java 9+）会阻止启动并给出可操作的提示，警告项写入运行日志后继续。
检查不联网、不修改文件。Java 版本偏差、32 位 Java 内存超限这类「用户可自行承担」的错误
会给出「仍然启动」确认框；客户端 jar 缺失等硬错误只能重新下载。

**OptiFine（高清修复）**：版本管理右侧加载器列表新增「OptiFine（高清修复）」。列表与安装包
来自 BMCLAPI 镜像（`/optifine/<mc>`），选择版本后先确保基础 Minecraft 版本已下载，再通过
无界面入口反射调用 `optifine.Installer.doInstall(File)`，安装到当前游戏目录而不是固定的
`~/.minecraft`。安装完成后生成 `versions/<mc>-OptiFine_<type>_<patch>/` 并自动切换。

**已安装版本校验与修复**：`mc.VersionIntegrity` 按版本 JSON 声明的清单核对磁盘文件——
版本 JSON（含 `inheritsFrom` 父版本）、客户端 jar、当前系统/位数可用的运行库、
资源索引与每个资源对象、旧版 natives 目录；普通校验只比大小（毫秒级），
深度校验额外算 SHA-1。版本管理新增「校验/修复」：修复会删除损坏文件并通过正常下载
链路补齐（缺版本 JSON 时重新拉取），修复后自动复检。

**「未完成安装」可见**：只把 jar 拷进 `versions/<id>/` 而没有 `<id>.json` 的目录
（下载中断的典型结果）以前完全不会出现在列表里。现在 `scanIncompleteVersions()`
会把它们以「⚠ 未完成安装」列在版本管理中，可直接「校验/修复」补齐后启动；
主界面状态栏也会提示待修复数量。

**26.x / 1.20.5+ 启动修复**：新版本 JSON 的 `game` 参数包含 `--clientId ${clientid}`、
`--xuid ${auth_xuid}`，之前会以字面量传给游戏。现在 `AuthResult` 携带 `xuid`/`clientId`
（微软登录时从 XSTS `DisplayClaims.xui[0].xid` 取得并随账号持久化），令牌表补齐这两个
字段与 `quickPlay*` 占位符，启动前还会检查是否残留 `${...}` 并写入日志。
同时按 `os.arch` 规则筛选参数/运行库（例如只对 32 位生效的 `-Xss1M` 不再被误加）。

**版本清单抗抖动**：清单拉取失败会重试 3 次（间隔递增），仍失败时使用
`~/.forgotten-melody/cache/manifest_<源>.json` 缓存；避免一次 `Connection reset`
就让整个 26.x 安装失败。

**模组和整合包（主界面底部「模组和整合包」）**：三个页签。

> - **来源**：Modrinth（公开 API，无需 Key）与 CurseForge（需在「整合包」页签填 API Key）。
> - **过滤可关闭**：勾选「按当前版本过滤」时只显示适配当前加载器 + Minecraft 版本的模组；
>   关闭后按全站搜索，便于先逛再决定版本。
> - **排序 + 分页**：相关性 / 下载量 / 最近更新 / 最新发布，支持「加载更多」并去重。
> - **推荐与简介**：页签打开即按下载量展示热门推荐；选中条目后异步加载项目简介
>   （Markdown/HTML 转纯文本）并列出可用文件版本，可指定版本安装。
> - **依赖自动补齐**：除 Modrinth/CurseForge 声明的项目依赖外，还会**读取 jar 内元数据**
>   （Fabric `depends`、Quilt、`mods.toml` 的 mandatory 依赖）解析前置。例：
>   JEI 的 `fabric.mod.json` 声明 `fabric-api >=0.92`，而 API 不返回该依赖，
>   现在会自动装上 Fabric API 与 MezzConfig（递归 4 层、上限 30 个文件）。
> - **补全依赖（已安装实例）**：扫描当前实例 `mods/` 里每个 jar 的元数据，扣掉已满足的
>   ID（含 Fabric `provides` 别名），把缺失前置从 Modrinth 自动补装；链式依赖会迭代补齐
>   （实测只放 JEI 一个 jar，点一次即可补上 Fabric API + MezzConfig）。
> - **检查更新**：用本地 jar 的 SHA-1 反查（Modrinth `/version_file/{hash}`），
>   比对项目当前版本，列出「旧 → 新」后可多选一键更新并删除旧文件。
> - **下载速度**：进度区实时显示 `1.8 MB/s · 剩余 12 秒`（滑动窗口平滑）。

- **已安装模组**：读取 `mods/` 下所有 `.jar`，从 jar 内解析元数据
  （Fabric `fabric.mod.json`、Quilt `quilt.mod.json`、Forge `META-INF/mods.toml`、
  NeoForge `META-INF/neoforge.mods.toml`、旧版 `mcmod.info`），显示名称/版本/加载器，
  支持搜索、启用/禁用（改名为 `.jar.disabled`，不删文件）、删除与打开目录。
- **下载模组**：Modrinth 公开 API（无需登录/API Key）搜索，自动按当前版本的加载器与
  Minecraft 版本过滤，选择与当前版本匹配的最新文件下载到 `mods/`，校验大小与 jar 头。
- **整合包**：自动识别 4 种格式，统一装成「独立实例 + 独立版本」：

  | 格式 | 识别文件 | 说明 |
  |---|---|---|
  | Modrinth `.mrpack` | `modrinth.index.json` | 按清单下载文件（size + SHA-1 校验） |
  | MultiMC / Prism | `mmc-pack.json` | 组件表给出 MC 与加载器，模组等已打包在 zip 内 |
  | CurseForge `.zip` | `manifest.json` | 需自备 API Key（控制台免费申请），据此换取下载地址 |
  | 纯压缩包 | 含 `mods/` / `.minecraft/` | 直接解压，基础版本沿用当前选中版本 |

  流程：补齐基础版本 → 装加载器 → 生成 `versions/<包名>-<版本>/`（`inheritsFrom`
  指向加载器版本）→ 文件解压/下载到 `instances/<包名>-<版本>/`
  （`--gameDir` 指向它）。因此多个整合包的 `mods/`、`config/`、存档互不干扰。
  CurseForge 缺 Key 时给出申请地址与填写位置，不会装出半成品。

**加载器 + OptiFine 同时安装**：版本管理的加载器下拉（原版/Fabric/Quilt/Forge/NeoForge）
旁新增「同时安装 OptiFine」勾选。勾选后安装流程变为：准备原版 → 装加载器 → 新建独立实例
`instances/<组合ID>/` → 把 OptiFine jar 放进实例 `mods/`（Fabric/Quilt 还会自动补装
OptiFabric）→ 生成继承加载器版本的版本 JSON，启动时 `--gameDir` 指向该实例。
实测 Forge 1.12.2 + OptiFine HD_U_G5 生成 `1.12.2-forge-optifine-HD_U_G5`，
22 项启动命令无残留占位符。同时修复了派生版本（整合包/组合版本）找不到客户端 jar 的问题：
现在会沿 `inheritsFrom` 复用父版本客户端，不再重复下载 20 MB。

**多文件并发下载/安装**：`mc.BulkDownload` 用固定线程池（2–8 路）同时抓取多个文件，
进度按**总字节数**汇总（界面显示的是整体百分比与总速度），任一文件失败立即取消其余任务；
每个文件仍校验大小 / SHA-1 / jar 头。已接入：
- 整合包（Modrinth 清单与 CurseForge 解析后的文件）改为并行下载；
- 模组结果列表支持**多选**，一次安装多个模组，并自动并发下载；
- 勾选「自动安装必需依赖」时，批量装完后统一跑一次依赖补全。
实测 4 个模组（10.7 MB）11.1 s 完成，二次运行全命中缓存 38 ms；自建 4 文件
`.mrpack` 并行下载成功。

**乱码修复**：`util.Text` 统一「先严格 UTF-8、失败再试本地编码/GBK」：
- 配置 `mclauncher.cfg` 与 `accounts.json` 兼容旧版 GBK 写入（不会再把中文账号名读成乱码）；
- 游戏输出、Forge/NeoForge/OptiFine 安装器输出**逐行**解码，UTF-8 与系统代码页混用也不乱码；
- HTTP 响应统一走同一解码兜底（个别镜像返回 GBK 也能正确解析）；
- 字体候选扩展到 Noto/Source Han/文泉驿/SimHei/华文等，启动时用 `canDisplay('忘')`
  验证并缓存，缺少中文字体的机器会给出控制台提示而不是静默显示方框；日志窗口改用
  带中文字形的等宽字体。

**自动设置游戏中文**：启动前会把游戏语言写成简体中文（`options.txt` 的
`lang:zh_cn`；1.10 及更早用 `zh_CN`），同时打开 `forceUnicodeFont:true` 避免缺字方框；
已有 `options.txt` 的其它设置原样保留，文件不存在时自动创建。
可在「启动设置 → 游戏语言」关闭。

**材质包 / 光影包**：「模组和整合包」新增两个页签，打开即显示热门推荐，支持关键词
搜索、图标预览、简介（自动翻译）与一键安装。文件直接落到实例目录的
`resourcepacks/` 或 `shaderpacks/`，进游戏即可在选项里看到。

**整合包推荐 + 简介**：整合包页签打开时自动加载热门整合包（按下载量），选中后
显示整合包简介并自动翻译；英文简介会先机器翻译再展示，原文过长时按句切块。

**自动翻译**：新模块 `mc.Translator` 走有道智云演示通道（`aidemo.youdao.com`，无需 Key），
按句切块（≤380 字符、最多 8 段、4 线程并行），实测首次约 300 ms、命中缓存 1 ms；
失败时回退 MyMemory，再失败静默保留原文；中文内容自动跳过。翻译结果走三级缓存
（内存 LRU 400 + 磁盘 `~/.forgotten-melody/cache/translation`），列表里的简介统一
按「【中文】译文 / 【English 原文】」双语展示。可在「启动设置」关闭。

**拖入安装**：把 `.jar` 拖进主窗口或模组中心 → 自动复制到当前实例 `mods/`
（同名不覆盖，自动加 `-2/-3`）；把 `.mrpack` / `.zip` 整合包拖进窗口 →
自动打开整合包安装流程并开始安装。

**第三方登录（外置登录）**：账户管理新增「第三方登录」，支持 LittleSkin、
自建 Blessing Skin 等兼容 authlib-injector 的服务端：填服务器地址 + 邮箱 + 密码，
只保存角色名与访问令牌，不保存密码；启动时自动下载 authlib-injector 并挂
`-javaagent`，登录失败会直接显示服务端返回的中文错误。

**在线下载整合包**：「模组和整合包 → 整合包」新增 Modrinth 在线搜索框，选中项目后
可在「整合包版本」下拉框里自由挑选任意历史版本（默认最新的 `.mrpack`），
「下载并安装」下载到 `~/.forgotten-melody/cache/` 并直接进入安装流程；本地
`.mrpack/.zip` 选择仍然保留。
实测搜索 `fabulously` 得到 5 个项目，下载 `Fabulously.Optimized-5.4.1.mrpack`
（58960 B）并解析为 Minecraft 1.20.1 + Fabric + 51 个文件。

**图标加载（本版重写）**：Modrinth 的缩略图绝大多数是 WebP，JDK 8 的 ImageIO 无法解码，
此前只能靠猜 PNG 变体地址（命中率约 56%，失败就一直是灰格子）。现在内置纯 Java 的
VP8L 无损 WebP 解码器 `ui.WebP`（约 15 KB class，逐字节对齐 `image-webp` / ffmpeg
输出），四级缓存为 **内存 LRU 400 → 已缩放磁盘（`cache/icons/s44-*`）→ 原图磁盘 → 网络**，
6 线程 `icon-loader` 池；搜索完成即 `IconCache.prefetch()` 预热，下载完成后还会回调
重绘已经画过占位图的行。实测 25 个整合包图标全部显示（PNG/WebP 混合），
首次整页约 2 s、二次打开 < 100 ms。

**列表可读性**：模组 / 整合包 / 材质 / 光影列表改为两行网格（粗体标题 12 pt +
灰色元信息 10.5 pt，行高 56/58 px，44×44 图标），修掉了简介行被「强压缩」看不清的问题；
下载量按 `1.2M / 34K` 简写。

**异步模组列表**：已安装模组先由 `Mods.listFast()` 秒开首屏，后台再用
`Mods.list()` 补齐元数据；元数据按 `路径|大小|修改时间` 缓存在 `META_CACHE`（最多 2000 条）。

**下载版本自由选择**：模组 / 材质 / 光影 / 整合包四个页签都新增独立的「Minecraft 版本」
下拉框（`全部版本` + 本实例版本 + 全部正式版），不再被实例版本写死；
整合包还可单独挑整合包版本。

**CurseForge Key 归位**：Key 输入框从模组中心移到「启动设置 → CurseForge Key」
（可留空，默认走公共反代 `api.curse.tools`）。

**体积**：本版新增 WebP 解码器与双语简介，同时把 Rust 侧的 `image-webp` 依赖整块删掉
（原生库回到 549440 B 基线，Linux `.so` 仍是 217904 B）。

**重复依赖（ASM/Mixin）修复**：Fabric 会因为 classpath 上同时存在
`asm:9.6` 与 `asm:9.10.1` 而抛出
`IllegalStateException: duplicate ASM classes found on classpath` 并拒绝启动。
现在版本合并（Java 与 Rust 两条链路）按 **group:artifact(+classifier)** 去重，
只保留版本最高的一项（同一 JSON 内的重复也会清理）；错误分析也新增了该模式，
会提示用「一键自动修复」或移除自带旧 asm 的模组。

**启动失败自动建议 + 一键修复**：启动失败（异常、异常退出、兼容性硬错误）会弹出
`ui.RepairDialog`：上半部分是按优先级排列的中文错误结论与建议，按钮为
「一键自动修复 / 重试启动 / 关闭」。自动修复由 `mc.AutoRepair` 执行：

1. 校验并删除损坏文件；
2. **版本 JSON 丢失时按安装记录重建**：
   - 安装时会在版本目录写 `.mclauncher-meta`（`kind/mc/loader`）；
   - Fabric/Quilt/Forge/NeoForge（含 1.7.10/1.8.9 旧命名）→ 自动重装加载器；
   - 整合包 / 组合版本 → 按其记录的加载器版本写回 `inheritsFrom` JSON，父版本缺失时先递归重建；
   - OptiFine 独立版本 → 用镜像安装器重装；
   - 无任何记录的自定义版本 → 给出明确提示（含需要恢复的路径）；
3. 重新下载缺失文件（原 Java 失败时自动换当前 JVM 重试）；
4. 读取实例模组元数据补全依赖；
5. 版本要求 Java 8/17/21 时自动切换合适的已安装 Java，没有就自动下载
   （Adoptium → Mojang 官方运行时回退）；
6. 复检并提示是否可重试。

实测：删掉 1.7.10 的版本 JSON + guava → 4/4 修复通过；删掉 Forge
`1.7.10-Forge10.13.4.1614-1.7.10` 的 JSON → 5/5 通过（按 ID 形状重建）；
带 `.mclauncher-meta` 的整合包版本 → 按加载器父版本重建 JSON，5/5 通过。

**更智能的错误分析**：`mc.LogAnalyzer` 规则扩到 20 类，新增「找不到主类 / 启动参数错」
「Mixin 注入冲突」「模组运行期崩溃（Ticking entity / crashed whilst …）」「文件权限不足」
「OpenGL 调用失败」「元空间不足（-XX:MaxMetaspaceSize）」等，并按优先级输出；
「运行日志 → 分析报错」与异常退出弹窗都会给出中文结论 + 可执行建议（补全依赖 / 校验修复 /
实例设置换 Java / 关闭隔离 …）。

**Java 管理面板 / 自动下载**：`mc.JavaDownloader` 先用 Adoptium 公开 API 下载 Temurin JRE
（Windows zip / Linux·macOS tar.gz，内置极简 tar 解析）；Adoptium 不可达时自动退回
**Mojang 官方 `java-runtime` 清单**（逐文件下载 + SHA-1 校验，BMCLAPI 镜像兜底）。
解压到 `~/.forgotten-melody/jre/<主版本>/` 并自动加入 Java 检测列表。

「启动设置 → Java 管理」打开 `ui.JavaDialog`：一页列出 **Java 8 / 11 / 16 / 17 / 21 / 25**
六个主版本，各自独立进度条，可逐个下载、重试、删除、设为默认；面板同时列出本机已检测到的
Java（含启动器下载的），可一键设默认或打开安装目录。2014 界面的「设置 → Java 运行时」也有
「Java 管理…」入口。

启动时若发现目标版本要求的 Java 缺失或过低（`Compatibility.requiredJava`），会弹窗询问
「自动下载 Java N 吗」，确认后在后台下载（带进度与取消），完成后自动继续启动。
实测：Adoptium 下载 Java 8（41.8 MB）成功；Mojang 回退下载 Java 17（133 个文件 / 99.8 MB）
后 `java -version` 输出 17.0.15。

**收藏下载资源**：`mc.Favorites` 把搜索结果（模组 / 整合包 / 材质包 / 光影包）以
「类型 + slug」为单位存到 `~/.forgotten-melody/favorites.json`，只记标识与展示信息，
重装或换版本时直接复用。「下载模组」与材质/光影页都有「收藏 / 取消收藏」按钮，
「模组和整合包 → 收藏」页签按类型列出收藏项，选中即加载适配当前实例的文件版本，
可直接安装（模组装 `mods/`、材质装 `resourcepacks/`、光影装 `shaderpacks/`、
整合包走完整安装流程）。

**启动不卡死**：Java 探测改为「后台单线程扫描 + 只读快照」——`JavaRuntime.detectAll()`
不再 `synchronized` 阻塞，EDT 调它只读快照（0 ms），完整列表用
`detectAllBlocking()` 在后台等待；单个 `java -version` 探测超时从 8 s 收紧到 2.5 s，
候选路径并行探测。启动流程也拆成「后台准备（选 Java / 兼容性检查 / authlib-injector 下载）
→ EDT 弹窗 → 后台启动」，避免在 EDT 上做网络与子进程调用；
`FileDownloader` 增加 120 s 无进展看门狗，原生下载僵死时自动取消并回退。

**整合包下载提速**：CurseForge 整合包的「fileID → 下载地址」解析改为 8 路并发
（200+ 模组的包以前要串行解析几十秒），随后统一并发下载；并发上限从 8 提到 16
（`Modpack.downloadThreads` = segments×3，6–16 路）。

**CurseForge 免 Key**：没有填写 API Key 时自动使用 `api.curse.tools` 的公共反代
（`/v1/cf`），搜索、文件列表、简介、下载全部可用；填了 Key 则走官方 API。

**一次下载只产生一个版本**：安装加载器（Fabric/Quilt/Forge/NeoForge）、组合版本
（加载器 + OptiFine）或整合包时，本次新增的「基版」与「加载器版本」都会写入
`.mclauncher-intermediate` 标记，不在版本列表里显示（文件保留，供 `inheritsFrom` 使用），
列表里只出现最终安装的那个版本。

**字体/裁切修复**：
- 对话框毛玻璃改为**零外边距**（卡片半透明铺满内容区），尺寸恢复
  920×615 / 530×410 / 692×517 等；
- 2014「更新及下载」卡片放大到 700×430，说明文字改用 HTML 自动换行
  （之前被压成 1px 高，几乎看不见）；
- 「模组和整合包」按首选尺寸撑到 **880×693**（原来固定 820×560，底部按钮/文字被裁）；
- **Windows 上 2014 界面右上角的叉号不再变成方框 □**：原来用 `JLabel("✕")`（U+2715），
  微软雅黑等中文字体没有这个字形；改为 `RetroFrame` 里用 Java2D 画两条圆头线。
  同类风险符号一并替换：`✖/⚠/✔/✘` → `[X]/[!]/[OK]`、列表里的 `⚠` → 「（未完成）」前缀。

**v10.0.0.0-beta.14：附加界面模块（终端 TUI + 本地网页）整理与调试**

在 `launcher-core` 之上新增两个**独立配方**的界面，都不含 Swing/AWT，也不引用主界面：

| 模块 | 形态 | 运行 |
| --- | --- | --- |
| `ui-modules/rtml-tui`（GPL-3.0 衍生） | 终端 TUI，ANSI 真彩，纯 Java 8 | `java -jar launcher-core.jar --ui-module rtml-tui.jar` |
| `ui-modules/voxel-web`（MIT 衍生） | 本地网页，JDK 自带 HttpServer | `java -jar launcher-core.jar --ui-module voxel-web.jar` |

两者都只通过 `core/api/Facade` 访问业务，加载方向是
`URLClassLoader(模块.jar, parent=启动器类加载器)`——模块能看到 core，core 看不到模块。

**本轮调试修掉的问题**

- `rtml-tui`：主页把「生成启动脚本」的提示写成了一个孤立的 `F`（并没有这个键），
  改为真实的 `g`；
- `rtml-tui`：三处文案让玩家「去主界面（launcher-ui.jar）做某事」，
  但这些事本界面自己就能做（`i` 装版本、`w` 微软登录、`v`/`p` 校验修复），已改正；
- `rtml-tui`：没有游戏日志时状态栏显示「共 1 行」（把占位提示当成了一行），改为 0 行；
- `pom.xml`：XML 注释里写了 `--release 8`，`--` 在 XML 注释中非法，
  `mvn` 会直接解析失败——这是个一直存在的隐患，已修正；
- 构建：`launch4j` 的 workdir 每次构建都重下 20 MB（网络一抖就断），已改为存在即跳过。

**新增回归测试 `tools/UiModuleTest.java`（16 项）**

跑真实进程，不是单元测试：

- `rtml-tui`：`--snapshot` 渲染一帧 → 进程正常退出、无异常堆栈、行数达标、
  **没有超宽行**（宽字符按 2 列算）、标题与键位条齐全；
- `voxel-web`：真实起服务 → 静态资源可访问、`/api/state` 字段齐全、
  **缺 `X-Voxel` 头时 403**（CSRF 防护）、`/api/quit` 后进程真的退出。

另外验证了极端尺寸（30×6、200×8）不崩、宽字符对齐正常，
以及 web 端全部 45 个 `/api/*` 路由可用（含在线搜索、加载器列表、账号新增/切换、设置保存、启动脚本）。

**结构整理**

- 两份白皮书移入 `docs/`（原在仓库根目录，文件名带 `#`）；
- 清掉拆分后遗留的空目录 `launcher-java/src/` 与陈旧 `launcher-java/build/`；
- `ui-modules` 补上 Maven 聚合 + 两个子模块 POM（无 Maven 时仍用 `build-modules.sh`）；
- `build.sh` 自动构建模块并列出体积；`plugin-test.sh` 纳入 `UiModuleTest`。

体积：EXE **838 713 B**、Linux 合计 **779 624 B**，模块 `rtml-tui` 55 024 B / `voxel-web` 60 161 B，
仍在 1 MB 预算内（模块单独发行、单独计）。

**v10.0.0.0-beta.13：界面与业务彻底分成两个 JAR**

### 1) 为什么拆

原来 114 个类全在一个 jar 里：想换个界面得重编译整包；想在服务器上只用本地
JSON-RPC 服务，也不得不带上 44 个 Swing 类。现在：

| 产物 | 内容 | 单独能跑吗 |
| --- | --- | --- |
| `launcher-core.jar` | 业务（auth/config/core/download/mc/plugin/util）+ Boot | 能：`--core-service` 无头服务 |
| `launcher-ui.jar` | 界面（ui）+ 图片资源，清单 `Class-Path: launcher-core.jar` | 需要 core 在旁边 |
| `launcher.jar` | 两者合并的便捷包 | `java -jar launcher.jar` |
| `忘却的旋律.exe` | 两 blob + DLL 打进一个 EXE | 双击 |

### 2) 业务怎么做到不碰 Swing

原先业务层散落 5 处 `javax.swing` / `java.awt`（`NativeBridge` 的进度回调、
`JavaRuntime` 的 EDT 派发、`JavaPlan`、`Engine` 的 `GraphicsEnvironment` 与 `Desktop`）。
全部换成两个 core 侧抽象：

- **`util.UiThread`**：业务只调 `UiThread.run(task)` / `isUiThread()`；
  界面 JAR 在启动时注入 `SwingUiThread`（内部就是 `invokeLater`）；
  headless（`--core-service`、批量下载子进程、单测）**不注入 → 就地同步执行**。
- **`util.Platform`**：`isHeadless()` 读系统属性/`DISPLAY` 而不加载 AWT；
  `openUrl()` 直接调 `rundll32` / `open` / `xdg-open`，不再依赖 `java.awt.Desktop`
  （它在精简 Linux 上本来就常抛 `UnsupportedOperationException`）。

`Main.java` 变成界面侧的 `ui/UiMain.java`，第一件事就是注入界面线程委托。

### 3) 这条线怎么守住（不是靠自觉）

- **两阶段编译**：`scripts/compile-java.sh` 先编 core、再以 core 为 classpath 编 ui。
  core 编译时 classpath 里没有 ui → **业务一旦 `import ...ui.*`，构建当场失败**。
- **`tools/SplitTest.java`（19 项）**：检查真正发出去的 jar，把两个 blob 解出来逐类核对：
  core 不含 `ui.*` 类、core 字节码里没有 `javax/swing` 或 `java/awt`、ui 只含界面类、
  ui 确实调用业务、core+ui 类集合 == 合并包、ui 清单带 `Class-Path`、
  以及 `dist/modules/*.jar` 的 `Main-Class` / 不引用 Swing / 不夹带业务类、
  Linux 的 core jar 不含 Windows DLL。
- **ProGuard 规则随之调整**：必须保留包名（`-keeppackagenames com.forgottenmelody.**`），
  去掉 `-repackageclasses ''`——否则类被压平到根包，就没法按 `com/forgottenmelody/ui/`
  这条路径切分两个 blob 了。

### 4) 打包与启动

`packjar.py` 新增 `--blob=core|ui|both` 与 `--class-path=`，产出两个 blob：
`classes.bin`（业务）与 `ui-classes.bin`（界面）。`Boot` 改成**双 blob 可选加载**：
谁的 jar 里有就解谁，所以 core 单跑时不会因为找不到界面类而崩。

core 单跑且没给 `--core-service` 时，会打印「这是无界面发行版」并给出两种用法，
退出码 2（以前这里是一句 `ClassNotFoundException`）。

### 5) 体积

| 产物 | beta.12 | beta.13 |
| --- | --- | --- |
| `launcher.jar`（合并） | 523 896 B | 532 453 B |
| `忘却的旋律.exe` | 779 310 B | 787 863 B |
| Linux 合计 | 719 796 B | 728 776 B |

拆开只多约 8.5 KB（单条压缩字典分成两条，各自仍共享），仍在 1 MB 预算内。

### 6) 顺带修掉的构建缺陷

`get-launch4j.sh` 每次构建都重新下载 20 MB 的 workdir jar，网络一抖整个构建就断；
现在 `head/` 已存在就跳过下载。

详细设计与「怎么换界面」见 `docs/模块拆分.md`。

**v10.0.0.0-beta.12：示例插件退回上游仓库 + Python 一键安装**

### 1) 插件不再打进 EXE

之前 `build.sh` 会把 `plugins/` 整个塞进 JAR，首次运行时释放到数据目录。
问题有三个：EXE 白背 30 KB；玩家把示例删了下次启动又冒出来；示例里的 bug 修了要重发版本。
现在：

- `build.sh` 只打 `launcher-java/src/main/resources/`，**完全不碰 `plugins/`**；
- `Bootstrap.seedExamples()` 整段删除，启动器**不再写入**插件目录；
- 示例插件只留在上游仓库 `plugins/`，需要时复制，或开发时
  `-Dmelody.plugins=<仓库路径>` 直接指向；
- 体积：EXE **793 532 → 779 306 B**，Linux 合计 **734 021 → 719 796 B**。

### 2) 找不到 Python 时能一键装

插件是 Python 程序，之前没装 Python 就只剩一句「找不到 Python」。现在：

- **Windows**：插件管理页 / 启动设置里点「安装 Python」→ 下载 python-build-standalone
  便携包（约 36 MB）→ 解压到 `%USERPROFILE%\.forgotten-melody\runtime\python`。
  **不写注册表、不改 PATH**，只有插件子进程使用它；
- **Linux / macOS**：不自动装（发行版包管理器才管得对），按钮弹出对应命令；
- 查找顺序：玩家手填路径 → 启动器自己装的 → 系统 `python3`/`python`/`py`；
- 下载两源回退（ghproxy → GitHub），**比对官方 `.sha256`**，不一致直接中止；
  校验值取不到时降级安装，但结果里明确写「本次未做完整性校验」；
- 装完自动回填配置并拉起插件，玩家不用再点「启动全部」；
- 卸载 = 删掉 `runtime/python` 目录，不碰系统 Python。

新增 `plugin/PythonRuntime.java`（探测/下载/校验/解压/卸载）与
`ui/PythonInstaller.java`（两个入口共用的确认+进度+回填流程，避免只改一处）。

### 3) 测试

新增 `PythonRuntimeTest` **29 项**：安装目录位置、解释器探测（有效/无效/空/null）、
配置优先级与回退、`sha256` 算法（空文件公认值）、解压、Windows 两层目录查找、
`uninstall` 只删自己的目录、非 Windows 不支持自动安装。
全套：LauncherTest 226 + Rust 20 + Safety 98 + CoreService 11 + Plugin 7 + H5 11 +
AiPlugin 7 + PythonRuntime 29，`test-all.sh` 约 56 s。

> 注意：**真机下载未验证**。本机 GitHub release 不可达，`install()` 的下载环节
> 只按结构做了代码审查，Windows 上需要实测一次。

**v10.0.0.0-beta.10：按真实崩溃日志修「报错修复」，并留出本地 AI 分析接口**

### 1) 从日志里找到的真根因（不是 Forge 的 `ExitTrappedException`）

分析用户提供的日志包（Forge 1.7.10 + Java 8u511），真正的报错是：

```
Caused by: joptsimple.MissingRequiredOptionException:
    Missing required option(s) ['userProperties']
```

`FMLSecurityManager$ExitTrappedException` 只是**后果**（Forge 捕获退出码后二次抛出的假象），
原来的分析器把它当主因，修的方向就错了。现在的处理：

| 问题 | 处理 |
| --- | --- |
| 启动参数缺 `--userProperties` | `MinecraftLauncher.repairLegacyAuthArgs` 自动补 `--userProperties {}`，并记进「本次启动已自动处理」 |
| `-Dfml.*` 写进 JVM 参数（对游戏无效） | `JvmArgs` 把它们挪到「游戏参数」，UI 新增「游戏参数」输入框 |
| `-javaagent:D:\xxx.jar` 指向不存在的文件 | 自动丢弃（**只在文件真的不存在时**），并说明原因 |
| `-XX:+UseG1GC` 等玩家手写参数 | **绝不删除**：老 Java 8 没有 G1 时报 `Unrecognized VM option`，交给分析器给出可读结论而不是静默改坏 |

自动纠正的结果会写进 `mclauncher-game.log`，并在游戏异常退出时的分析窗口顶部列出
「本次启动已自动处理：…」，玩家能直接看到启动器动过什么。

### 2) 报错分析：27 条规则全部带稳定 id + 新增 5 条

`Finding`/`Rule` 都有 `id`（如 `launch.missing-user-properties`、`jvm.out-of-memory`），
规则结果、自动修复、AI 分析、插件都能用同一个 id 对齐，不再靠中文标题猜。
新增：`launch.missing-user-properties`、`jvm.unrecognized-option`、`launch.exit-trapped`、
`jvm.security-manager-exit`、`loader.forge-fingerprint`。

> 顺手修掉一个**被字符串重建搞坏的老 bug**：27 条规则里有 7 条的标题被并进了正则，
> 导致 `jvm.out-of-memory` 等规则实际上是「正则 `OutOfMemoryError` + 标题 `, `」，
> 永远匹配不到。现在全部还原并加了单测（内存不足、缺参数等按 id 断言）。

### 3) 本地 AI：只留接口，接口划给插件

启动器**不内嵌模型、不存地址、不发请求**——它只提供一份「诊断上下文」：

| 给谁的 | 内容 |
| --- | --- |
| Java 侧 `LogAnalyzer.Context` | `logDigest`（瘦身日志 1~3 KB）、`rootCause`、`ruleHits`、`mcVersion`/`loader`/`javaVersion`、`toPrompt()` |
| 插件侧 `diagnose.digest` | 同样三件套：`{digest, chars, ruleHits[], rootCause}` |

用哪个模型、连哪里、要不要联网，**全部由插件决定**，设置页里也没有 AI 那一栏。
理由：日志发去哪里是有风险的决定，应该由用户看得见、能删掉的插件来做；
启动器只保证送出去的 `digest()` **不含令牌**（22 000 字 → 1 320 字）。

官方示例 `plugins/example-ai-diag/`（7 项端到端测试）：订阅 `launch.status` →
规则命中才 `diagnose.digest` → 问本地模型 → 结论进插件日志并落盘。
配置就在插件自己的目录，改完下次分析即生效：

```json
{"endpoint": "http://127.0.0.1:11434", "model": "qwen2.5:7b"}
```

### 4) 插件也能用：`diagnose.read` 能力 + 两个 JSON-RPC 方法

- `diagnose.analyzeLog` → `{ok, findings[], rootCause, report}`
- `diagnose.digest` → `{digest, chars, ruleHits[], rootCause}`

`instance.read` 之外单独开了只读能力 `diagnose.read`（改不了任何文件），
第三方不需要启动器 UI 就能诊断。

### 5) 顺带修掉的三个真 bug

### 5) 顺带修掉的两个真 bug

- **插件收不到任何事件**：`Engine.pushTo` 没把会话传给推送器，而 `PluginProcess` 的推送器
  条件正是 `target == dispatcher`，于是「谁都收不到」。现在 `emit → pushFrom(会话, 帧)`，
  示例插件能正常收到 `launch.status` 并累加计数。
- **`core.info` 的方法清单是写死的**，新增 `diagnose.*`、`plugin.ui.*` 后清单过期，
  第三方看到的是旧列表。改为从 dispatcher **动态取**（并过滤当前会话的能力）。

### 6) 测试

- `LauncherTest` **210 → 229 项**：`JvmArgs`（丢缺文件 agent、保留手写 GC、挪 `-D` 游戏选项）、
  `LogAnalyzer`（按 id 命中、digest 长度、内存不足）、AI 接口（回环白名单、未配置返回 null、
  非回环绝不调用）、`ConfigStore`（游戏参数按实例隔离、AI 配置持久化）。
- `PluginSystemTest` 6 → **7 项**：断言改成「比事件前大 1」（数据按 `user.home` 累积，
  原断言「=1」第二次跑必挂），并反向验证未订阅事件不写盘；顺带修掉 subscribe 竞态。
- 全套：`LauncherTest 229 + Rust 20 + Safety 98 + CoreService 11 + Plugin 7 + H5 11`，`test-all.sh` 约 40 s。
- **发行版实测**：`java -jar dist/linux/launcher.jar --core-service` →
  `diagnose.digest` 返回 1 320 字、4 条命中 id，`diagnose.analyzeLog` 给出的首行结论是
  「游戏参数缺少 --userProperties」，与人工分析一致。

体积：EXE **794 229 B（776 KB）**，Linux **734 720 B（718 KB）**，仍在 1 MB 预算内。

**v10.0.0.0-beta.9：体积优化 + 插件管理页 + H5 插件示例 + 完整开发文档**

### 1) 体积：EXE 818 KB → 763 KB

| 手段 | 效果 |
| --- | --- |
| ProGuard 开启**收缩**（保留反射入口） | ~10 KB |
| `classes.bin` 改用 **zopfli** 压缩（`scripts/get-zopfli.sh`，装不上自动退回 zlib） | ~28 KB（507 KB → 479 KB） |
| 背景图重新编码（ffmpeg q8，640×400） | ~18 KB（35.9 KB → 18.3 KB） |
| 顺手清掉误入资源目录的临时文件 | 防止再涨 60 KB |

`proguard.pro` 里补了 keep 规则：`CoreService` / `Frames` / `PluginManifest`
（`--core-service` 与清单解析靠类名/字段名），并修掉一个 **混淆后才暴露的 bug**：
无头模式原本用 `Class.forName("...ConfigStore")` 反射，混淆后类名变了会
`ClassNotFoundException`，现在由 `CoreService.main` 自己 new。

**已用发行版 jar 实测**：`java -jar dist/linux/launcher.jar --core-service` →
Python 客户端连上，`core.ping`、`instance.scan`、`event.subscribe`、
`content.searchMods`（真实搜到 Sodium）全部正常。

### 2) 插件管理页（主界面新增「插件管理」按钮）

- 列表显示状态（运行中/已停止/失败）、版本、界面类型；
- **启用 / 禁用**（写 `plugins/disabled.json`）、**安装插件**（文件夹或 `.zip`，自动压平多套一层的包）、**删除**（只删插件目录）；
- 启动 / 停止 / 重新扫描，**每 2 秒自动刷新**状态；
- 选中插件即显示清单信息、能力、目录、最近 200 行日志（含 stderr）；
- 顶部显示本地服务端点与连接数，一处看清「扩展 + 服务」。

### 3) H5 插件示例（现代化启动面板）

`plugins/example-h5-plugin/`：深色渐变 + 毛玻璃卡片 + 版本列表 + 模组搜索 +
事件流 + 状态栏，**纯手写 HTML/CSS/JS，零前端框架**。

```
浏览器页面 ──HTTP──▶ 插件（127.0.0.1:随机端口）──IPC──▶ 启动器核心
```

- 新增能力 `plugin.ui`（`plugin.ui.open/close`）：插件起本地 HTTP 服务，
  宿主负责打开浏览器；只接受 `http(s)`；`-Dmclauncher.selftest.noui` 可禁用；
- 页面所有数据都来自真实核心：`/api/info→core.info`、`/api/versions→version.list`、
  `/api/mods→instance.get`、`/api/search→content.searchMods`、`/api/launch→launch.plan`；
- 为什么不内嵌浏览器：Java 8 没有可靠的现代内嵌浏览器（新版 JDK 已移除 JavaFX），
  用系统浏览器零依赖、零体积、跨平台。

顺带把 `instance.read` 扩展为也可读 `version.list` / `core.ping` / `core.info`
（都是只读、不含令牌），否则插件连"我装了什么版本"都问不到。

### 4) 更完整的开发文档

`docs/插件开发指南.md` 重写为 16 节：十分钟上手、清单字段与版本区间、SDK 成员表、
能力白名单、**全部方法的请求/返回示例**、事件表、H5 写法、PySide6 写法、
Node.js/Rust/C# 客户端、帧与生命周期细节、错误码与排查、打包分发、安全模型、
H5 示例逐段讲解、能力对照表。

### 验证

```
./scripts/plugin-test.sh      4s  ✓ 本地服务 11 项 + 插件 6 项 + H5 面板 11 项
./scripts/test-all.sh        44s  ✓ LauncherTest 210 项 + Rust 20 项 + 安全沙盘 98 项
发行版 jar 无头服务           ✓ Python 客户端真连、真搜索
```

体积：**EXE 787,805 B（769 KB）**、Linux **721,446 B（705 KB）**。

**v10.0.0.0-beta.8：附加模块 —— Python 插件系统 + 本地无头服务**

按《插件系统与扩展模块实施白皮书》实现，**现有 148 个类一行没改**（只给 `Main` 加了一行
`Bootstrap.start(config)`、给 `Boot` 加了一个 `--core-service` 分支）。

```
忘却的旋律.exe
├─ [原有] Boot / Main / ui(42) / mc(40) / download(7) / auth(5) / config / util / native-rust
└─ [新增]
   ├─ core/  Frames      4 字节小端长度 + UTF-8 JSON 帧（服务与插件共用）
   │         Dispatcher  JSON-RPC 2.0 分发 + 能力白名单 + 错误码
   │         Capabilities 能力 → 方法 映射表
   │         Engine      契约适配器：把 mc/ 的 public 方法映射成 JSON 方法
   │         CoreService 本地 Socket 服务（只绑 127.0.0.1）+ 事件推送
   │         PluginStore  插件私有数据目录（原子写，key 清洗）
   │         Bootstrap   启动/关闭附加模块（两个开关默认关闭）
   └─ plugin/ PluginManifest 清单解析 + core_api_version 区间校验
              PluginProcess  拉 Python 子进程、stdio IPC、30s/10s 超时、强杀
              PluginSystem   扫描 plugins/、批量启停、Python 探测
```

**本地服务**（设置 → 附加模块 → 启用本地服务）

```json
// ~/.forgotten-melody/core-service.json
{"endpoint": "127.0.0.1:41234", "port": 41234, "token": "", "pid": 1234}
```
- 方法：`core.ping/info`、`instance.scan/layout/get`、`version.list/verify`、
  `launch.plan/status/stop`、`content.searchMods/searchModpacks/installMod/installModpack`、
  `auth.listAccounts/selected`、`event.subscribe/unsubscribe`、`plugin.data.*`；
- 事件：`install.progress`、`install.completed`、`launch.status`（订阅后主动推送）；
- 只监听回环地址；可选令牌（非空时首个请求必须 `core.authenticate`）；
- 同一实例的安装串行化，并发拿到 `instance_locked`；
- 无头模式：`忘却的旋律.exe --core-service`（不开窗口）。

**Python 插件**（设置 → 附加模块 → 启用 Python 插件系统）

```
~/.forgotten-melody/plugins/
├── plugin_ipc.py            ← 官方 SDK（首次自动释放）
├── example-logic-plugin/    ← 纯逻辑示例（订阅启动事件、写自己的数据）
└── example-ui-plugin/       ← PySide6 窗口示例（没装依赖自动退回文本模式）
```
- 每个插件一个 `plugin.json`：`id / version / core_api_version / capabilities / entry / ui`；
- 能力白名单：`instance.read|write`、`version.install`、`launch.execute`、
  `content.search|install`、`auth.read|write`、`plugin.data`、`event.read`；
  没声明的调用一律 `capability_denied (-32010)`；
- 进程隔离：插件崩了启动器照常跑；初始化 30 秒、关闭 10 秒，超时强杀；
- 插件数据目录独立（`plugins/<id>/data/`），key 会被清洗，读写不了别人目录；
- 认证令牌不通过 IPC 明文传输；内置 HMCL Key 也不发给任何镜像。

**界面**：设置页新增「启用本地服务 / 启用 Python 插件系统」+「插件与本地服务…」窗口
（插件状态、能力、最近 200 行日志含 stderr、端点与连接数、重启/停止/打开目录）。

**验证**

```
build/selftest-classes + 打包 jar 内示例释放   ✓（plugin_ipc.py / 两个示例）
本地服务 E2E（真实 Socket）                    11 项 ✓：ping/info/scan/version/layout/get/
                                                accounts/data 读写/事件推送/错误码
Python 插件 E2E（真实子进程）                  6 项 ✓：扫描→启动→initialize→订阅→
                                                事件→数据落盘→优雅关闭
LauncherTest                                   210 项 ✓（新增 20 项：帧协议、能力表、
                                                版本区间、key 清洗、JSON-RPC 错误码）
```

`./scripts/plugin-test.sh` 单独跑附加模块（4 秒）；已并入 `./scripts/test-all.sh`（41 秒）。

体积：**EXE 818,311 B（799 KB）**、Linux 751,421 B（734 KB），仍在 1 MB 预算内。

开发文档见 `docs/插件开发指南.md`。

**v10.0.0.0-beta.7：测试提速（15 分钟 → 33 秒）**

见上面「一条命令跑完全部测试」。核心三处：
- `-Dmclauncher.selftest.offline=true` → 整合包安装不再下 300 MB 游戏本体；
- 安全测试结尾显式退出，不再被本地 HTTP 服务的非守护线程拖 10 分钟；
- 4 个界面渲染程序并行 + 主类编译按时间戳复用。

断言一条没删（190 + 20 + 98 项），`FULL=1` 仍能跑联网与真实整合包。

**v10.0.0.0-beta.6：CurseForge 下载源换成 MCIM 镜像 + 提取 HMCL 的公共 Key**

### 1) 下载源：MCIM 文件镜像（国内直连）

```
https://mod.mcimirror.top/files/<fileId/1000>/<fileId%1000>/<文件名>
```
- 官方 CDN `edge/mediafilez.forgecdn.net` 在国内经常连不上，MCIM 会把同一个文件反代出来；
- 实测 6.6 MB 的 JEI：MCIM **2.2s**下完，SHA-1 `ace1b762…5ae5a` 与 CurseForge 返回的完全一致；
- 下载顺序：**MCIM 镜像 → mediafilez → 接口给的地址 → edge**，任一失败自动换下一个；
- 三处都接上了：
  - 单个模组下载（`CurseForge.download`）；
  - **整合包安装**（`Modpack` 的 `BulkDownload.Item.candidates`）；
  - **修补 / 自动修复**（`AutoRepair`：老记录里存的是 `edge.forgecdn.net`，
    现在会反解出 `fileId`（9749×1000+863）再补一条 MCIM 镜像地址）。

### 2) 元数据：内置 HMCL 的公共 API Key

从本机 HMCL 3.16.3 里提取（`assets/hmcl.properties → hmcl.curseforge.apikey`）：

```
$2a$10$o8pygPrhvKBHuuh5imL2W.LCNFhB15zBYAExXx/TqTx/Zp5px2lxu
```
- 这是 HMCL 公开发版里打包的公共 Key，不是个人账号 Key；
- 有它之后**官方 API 全通**：搜索 1.3s、文件列表按 `gameVersion`/`modLoaderType`
  **服务端过滤**（不再需要客户端补筛）、项目简介能正常拿到（MCIM 的 `/description` 是空的）；
- 通道顺序：**玩家自定义 → 官方 API → MCIM 镜像**（官方快且数据全，MCIM 给连不上官方的玩家兜底）；
- **Key 不会发给第三方镜像**：只有 `api.curseforge.com` 和玩家自己填的地址才带 `x-api-key`；
- 设置里：Key 留空 = 用内置 Key；填 `-` = 完全不发 Key（只走镜像）。

### 验证

```
通道顺序            [官方 API, MCIM 镜像]
搜索 jei 1.20.1     5 个，1.3s，第 1 个就是 Just Enough Items
文件列表            50 个，2.8s，全是 1.20.1 Forge，带真实 downloadUrl
项目简介            2405 字，278ms（官方 API + HMCL Key）
下载 JEI            6,629,654 B，SHA-1 与 CurseForge 一致
整合包通道           候选 3 个，BulkDownload 走镜像下载成功
Key 规则            内置 Key ✓ 不发镜像 / 填「-」禁用 / 玩家 Key 优先
```

`LauncherTest` **190 项**（新增 12 项：通道顺序、MCIM 直链格式、下载源首选镜像、
候选去重、老记录补镜像、Key 解析与泄露防护）。

**v10.0.0.0-beta.5：修好「翻页有时全有时只更新一半」**

翻页是新加的功能，但有 4 个实打实的 bug 叠在一起，表现就是「有时翻得动、有时翻不动、
有时只更新一半」：

| # | bug | 现象 |
| --- | --- | --- |
| 1 | `ContentBrowser.turnPage` 先设新页码，紧接着 `search()` 又 `page = 0` | 点「下一页」永远停在第 1 页 |
| 2 | `ModsDialog.performSearch` 每次调用都 `pager.reset()`（翻页也算） | 同上，页码被重置 |
| 3 | 精选推荐清单在**每一页**都合并一次 | 第 2 页一半是重复的精选、一半才是新内容（「只更新一半」） |
| 4 | 整合包面板按「是否空关键词」判断要不要重置页码 | 推荐模式下翻不动；翻过头还会出现空白列表 |

修法：抽出共享的翻页状态机 **`mc/Pager`**（页码 / 偏移量 / 上一页 / 下一页 /
翻到空页自动退回 / 页码文案），三个面板（模组、整合包、材质包·光影包）统一使用：
- 翻页用 `searchPaging` / `pagingInProgress` 标记，**只有新搜索才回到第 1 页**；
- 精选清单**只在第 1 页**合并（第 2 页起是纯排行榜结果，不再重复）；
- 「有没有下一页」用**服务端原始返回条数**判断，不用合并后的条数；
- 翻到空页自动退回上一页并重新请求，不会留一个空白列表；
- 页码文案统一「第 N 页」，上一页/下一页按状态启用。

实测（真机 UI，模组页）：
```
第 1 页 36 个 → 点「下一页」→ 第 2 页 32 个，与第 1 页重复 0 个
→ 点「上一页」→ 第 1 页 36 个，与最初完全一致
```
`LauncherTest` **178 项**（新增 10 项翻页状态机：初始态、满页可翻、偏移量、
保持推荐模式、无下一页时不前进、重新搜索回第 1 页、空页回退、页码文案）。

**v10.0.0.0-beta.4：修好「翻译有时全、有时只翻一半」**

`Translator` 重写。四个原因逐一修掉：

| 老问题 | 后果 | 现在 |
| --- | --- | --- |
| 硬编码最多只翻 **8 块**（8×380 字符） | 长简介后半段**根本没翻** | 块数上限按长度动态放宽（最多 120 块 ≈ 4.5 万字符），超出部分**保留原文**，绝不丢字 |
| 任意一块失败 → 整段返回 `null` | 等于完全没翻译（时好时坏） | **逐块容错**：失败的块保留英文，其它块照常中文，标题标注「部分译文 3/10」 |
| 并发 8 路请求有道演示接口 | 触发 **411 频率受限**，约一半块失败 | 最多 2 并发 + 请求间隔 ≥350ms + 退避重试；单块从 360 → 900 字符，请求数减少 ~60% |
| 失败就没了 | 下次打开还是半截 | **块级缓存 + 后台补全**：已翻好的立刻用，后台继续补失败的块，全部补齐后写整段缓存，下次打开就是完整译文 |

其它：
- 缓存目录升到 `cache/translation/v2/`，旧版「半截译文」缓存**自动作废并清理**；
- 缓存 key 从 `hashCode` 改为 SHA-1（避免不同简介撞 key 出现「译文串味」）；
- 简介先显示英文原文，翻译完成后再替换成双语（不用干等）；
- 设置页新增「**清空翻译缓存**」按钮（想重新翻译时用）；
- 去掉了启动时那句无意义的 `Translator.toChinese("warmup")` 请求。

实测：
```
22,290 字符简介 → 67 块，所有块按顺序拼回后与原文完全一致（不丢字）
真实翻译 2 块 → 812ms，完整 2/2；第二次 0ms（缓存命中）
25,000 字符简介 → 30 块，22.6s 全部翻完（不再只翻 8 块）
700 句超长文本 → 部分译文 31/70，其余保留英文，后台继续补全
中文简介 / 空文本 → 不调用翻译接口
```

`LauncherTest` **168 项**（新增 6 项：切块不丢字、不再截断 8 块、多行切块、中文不翻、空文本不翻）。

**v10.0.0.0-beta.3：CF 公共通道 + 简介格式修复 + 更多推荐 + 翻页**

1. **CurseForge 默认走公共通道，Key 可在设置里替换**
   - 不填任何东西也能搜索（粘 ID / 链接 / slug）、列文件、下载、装整合包：
     公共通道 = `cfwidget`（项目与文件元数据）+ CurseForge CDN（`mediafilez` / `edge`）。
   - 设置 →「CurseForge」里保留两个输入框：
     **Key**（免费申请，填了就走官方接口）与 **CurseForge 加速地址**
     （完整 API 前缀，如 `https://cf-api.example/v1`，国内镜像可直接替换）；
   - `CurseForge.PUBLIC_KEY` 常量保留：发版时把可用的公共 Key 填进去即可全量走官方接口；
     Key 失效 / 被限流（401/403）会自动退回公共通道，不会让玩家卡住。
2. **简介格式错误修好了**（新增 `mc/TextFormat`）
   - HTML：`&amp;` / `&#39;` / `&#x4e2d;` 等实体还原、`<li>` 变「· 」、`<h1-6>` 空行分段、
     `<script>/<style>` 整段丢弃、`<img>` 用 alt 代替、表格单元格分隔；
   - Markdown：`## 标题`、`**粗体**`、`` `代码` ``、`|表格|`、`---` 分隔线、
     ```` ```代码块``` ````、`> 引用`、任务列表都清洗成可读文本；
   - 模组 / 整合包 / 材质包 / 光影包的简介与收藏列表都走同一套清洗。
3. **更多推荐资源**（新增 `mc/Recommendations`）
   - 每个分类一份精选清单（全部实测存在并校验过类型）：
     模组 **38** 个（Sodium / Lithium / Iris / JEI / REI / EMI / Create / AE2 / Cobblemon…）、
     整合包 **9** 个（Fabulously Optimized / Adrenaline / BMC4 / RL Craft 2 / Cobblemon…）、
     材质包 **10** 个（Faithful 32x/64x / Fresh Animations / Mizuno / Crystal Vanilla Tweaks…）、
     光影 **10** 个（Complementary Reimagined/Unbound / BSL / Photon / Rethinking Voxels…）；
   - 推荐页 = 精选清单（一次批量接口拉回）+ 下载量排行，按 slug 去重，精选在前。
4. **翻页**
   - 模组 / 整合包 / 材质包 / 光影包四个列表都有 `‹ 上一页　第 N 页　下一页 ›`；
     每页 20（材质/光影 25）条，翻页会重新请求对应 offset，不再只能「加载更多」。

实测（真机 UI 截图与网络请求）：
`热门推荐（已过滤）` + `第 1 页` + `下一页 ›`；
材质包推荐 **32 个**、光影 **26 个**、模组 **36 个**（精选 + 排行合并后）；
`LauncherTest` **162 项**全绿（新增 6 项简介清洗 / 实体还原 / 推荐合并去重 / 清单校验）。

**v10.0.0.0-beta.2：修好 CurseForge 下载 + 「切换版本」改名「版本管理」**

### CurseForge 为什么装不上 / 装了模组加载失败

查下来是**两个独立 bug** 叠加：

1. **公共反代已经死了**：没有填 API Key 时启动器走 `api.curse.tools` 反代，
   该域名现在被 Cloudflare 拦（**HTTP 403**）→ CF 搜索、文件列表、下载地址解析**全线失败**。
   现在改用 **cfwidget**（`api.cfwidget.com`，公开 JSON：项目信息 + 全部文件 + 文件名/大小）
   拼 CurseForge CDN 的固定规则地址
   `https://mediafilez.forgecdn.net/files/<id/1000>/<id%1000>/<文件名>`
   （`edge.forgecdn.net` 作为备用），**无需 Key** 就能搜索（粘 ID / 链接 / slug）、
   列文件、下载；官方 API Key 路径保持不变。项目 JSON 会缓存 24 小时，避免重复拉 2–9 MB。
2. **文件列表根本没按版本过滤**（这才是「下载了但进游戏加载失败」的元凶）：
   CurseForge 的 `/mods/{id}/files` 端点**不支持** `gameVersion` / `modLoaderType` 参数，
   我们却把参数拼上去了 → 返回的是该项目**所有版本**的文件，`newest()` 取第一个，
   于是一个 1.20.1 Forge 整合包可能被塞进 **1.12.2** 或 **Fabric** 的 jar。
   现在统一用文件自带的 `gameVersions`（`["1.20.1","Forge"]`）做客户端过滤 + 按文件 ID 倒序；
   实测 JEI：`1.20.1/forge → 60 个全是 1.20.1 Forge`、`1.12.2 → 29 个全是 1.12.2`、
   `neoforge 1.20.1 → 0 个`（不会乱塞）。

顺手加固：
- 下载地址会先后尝试 `mediafilez` 与 `edge` 两个 CDN，失败自动换；
- `cf-files.json` 缓存只接受看起来是文件（`.jar/.zip/.mrpack/…`）的地址，坏链接直接丢弃；
- CF 搜索失败且没填 Key 时，界面**自动切到 Modrinth 搜索**并提示原因，不再卡住；
- **当前版本信息缺失**时（老版本留下的整合包只剩实例目录），
  `Mods.mcVersionOf/loaderOf` 会依次退回「安装记录 → 版本元数据 → 从实例 mods 里的 jar 投票推断」，
  以前这里返回 null 会导致过滤器失效，又绕回「装错版本」的老问题。

### 界面文案

现代界面的「切换版本」按钮改名为 **「版本管理」**，相关提示（校验/修复、实例设置、下载版本）
也全部同步；2014 界面同样改口。

### 验证

- `LauncherTest` **156 项**（新增 8 项 CF 版本过滤 / CDN 地址 / 坏链接识别）+ selftest 全绿；
- `SafetyTest` 沙盘 98 项、真实整合包 105 项全绿；
- 新增 `tools/CurseForgeLiveTest.java`（`CF_LIVE=1` 才联网）：实测 JEI
  `搜索 1 个 / 60 个文件全适配 1.20.1 forge / 下载 6.89 MB / 合法 jar，loader=Forge，provides=[jei]`。

**v10.0.0.0 测试版：全量 bug 排查（一次修 10 类问题）**

> 版本号跳到 **v10.0.0.0**，这是正式版之前的**测试版**：
> 现代界面标题/页脚、2014 界面标题与水印、启动日志、JAR 清单、EXE 版本资源
> 全部是 `v10.0.0.0（测试版）`；EXE 文件版本 `10.0.0.0`、文本版本 `10.0.0.0-beta.1`。

这轮把 48 个模块、4.9 万行代码按「数据安全 / 并发 / 边界 / 资源 / 一致性」重查了一遍，
`-Xlint:all` 只剩 serial / 注释位置这类风格提示（没有编译器级 bug），
真正修掉的是下面这些**会导致数据损坏或卡死**的问题：

1. **配置文件可能被写坏**：`Text.write` 改为「写 `.tmp` → 原子改名」，
   `ConfigStore` / `AccountStore` / `Favorites` / `JavaMemory` / 安装记录全部走它。
   以后断电、被杀进程，也不会留下半截 JSON 把下次启动弄崩。
2. **复制模组/存档可能留下残缺文件**：`FileOps.copyFile` 先写 `.part` 再改名，
   中途失败清理临时文件 —— 不会出现「文件名正常、内容少一半」的 jar。
3. **「关闭隔离时重命名实例」是危险操作**：那时实例目录就是游戏根目录，
   重命名等于把整个 `.minecraft` 搬走。现在直接拒绝并提示；重命名也不再搬走
   `versions/<id>/.mclauncher-install.json` 这类启动器元数据。
4. **重命名过实例后「修复」补错地方**：`InstallRecord.instanceDir(gameDir, id)`
   现在会读 `[instance]` 映射，`AutoRepair` / `VersionIntegrity` 都改用它。
5. **整理/分流会漏掉实例路径**：`InstanceLayout` 没显式传实例目录时回退到配置映射。
6. **同时装两个整合包会串状态**：`Modpack.resumedInstall` 改 `ThreadLocal`；
   `ConfigStore.get/put` 加锁（后台线程与 EDT 同时读写不再有并发风险）。
7. **界面卡死**：切换隔离后的自动整理、模组分流（分析 + 执行）、实例重命名
   全部从 EDT 移到后台线程。
8. **版本列表顺序随机**：`Paths.versionIds` 改 `TreeSet`，分流目标与列表都稳定。
9. **按版本分流模组的识别错了**（实测 186 个真实模组时发现）：
   - 正则 `[[(]` 没转义 → `PatternSyntaxException` 被静默吞掉，所有版本范围都白读；
   - `TerraBlender-forge-1.20.1-3.0.1.11` 被读成 **1.11**、`sophisticatedcore-1.20.1-1.2.107.1240` 读成 **1.2**；
   - `EMIEnchants-…-1.19.3-1.20.4-…` 这种区间被硬塞给 1.19.3；
   - `fabric-api-0.92.12+1.20.1` 认不出（`+` 后面才是 MC 版本）；
   现在：`[1.20.1]`/`[1.20.1,1.21)` 用下界，`>=1.20` 按 1.20.x 前缀，`>=1.19.3`
   与区间**不猜**，`+` 取后段，多候选留在原地；只装一个加载器版本时（Forge + Connector）
   跟随它。真实 186 个模组：141 个进 `1.20.1-forge-47.4.10`、1 个进原版、44 个不猜。
10. **EXE 版本资源一直是 5.2.0.0**：`scripts/launch4j-single.xml` 写死没跟着升，
    现在跟 `v10.0.0.0` 同步（`10.0.0.0` / `10.0.0.0-beta.1`）。

回归测试：`LauncherTest` **148 项**（新增原子写、`.part` 残留、版本排序、
危险重命名拦截、`+`/区间/`3.0.1.11` 版本识别）、`selftest`（Java+Rust+C ABI）、
`SafetyTest` 沙盘 **98 项** + 真实整合包 **105 项**全绿。

**新装一律复制一份新的 + 按版本自动分流模组（v5.19.0）**

1. **安装 = 复制一份新的，不是链接、也不是共用**
   - 同一个整合包/版本再装一次，**不再复用**上次的实例，而是新建一份
     （`…-2`），文件从旧实例**复制**过来（本地复制，不重新下载）；
   - 新装时需要的加载器版本，也从已装的加载器目录**复制**一份独立版本，
     不再共用同一个版本目录；
   - 跨实例复用、其它启动器实例导入、natives 镜像、Rust 侧 `reuse_dirs`：
     全部是真复制（`nlink=1`）；
   - **硬链接 / 目录联接统一收进实验室**：设置 →「实验：允许使用链接」。
     默认关闭时，连「模组隔离」模式的存档也是**复制**一份进实例
     （第一次进版本时复制，之后各版本独立）；打开开关后才是 `mklink /J` / 符号链接共享。
2. **按版本自动分流模组（新实验功能）**
   以前没开隔离时所有模组都堆在 `.minecraft/mods`；一开隔离，1.19.2 / 1.12.2 的模组
   也会被塞进 1.20.1 的实例里 → 游戏直接崩。现在会读每个 jar **自己声明的**信息判断归属：
   `fabric.mod.json` / `quilt.mod.json` 的 `depends.minecraft`、Forge/NeoForge 的
   `META-INF/mods.toml` 里 `modId="minecraft"` 的版本范围、远古 `mcmod.info` 的
   `mcversion`、以及文件名/`mods/1.20.1/` 子目录；
   加载器一致的优先（forge 模组进 forge 版本），判断不出的**留在原地**绝不乱搬。
   - 开关：设置 →「实验：开隔离时按 MC 版本自动分流模组」；
   - 入口：设置 → 整理 / 修复实例文件夹 →「按版本分流模组（实验）」，先预览再执行。
3. 上一轮的**日志辅助归类**（`ModLogTriage`）保留，仍然是实验室功能。

实测（`scripts/safety-test.sh`，沙盘 98 项 + 真实整合包 105 项全通过）：
- 相同整合包装两次 → `complex-safety-pack-1-0-0` 与 `…-2` 两个目录，各 60 个模组，
  互不共享（`nlink=1`），旧实例一个字节没动；
- 共享 mods 里同时放 fabric 1.20.1 / forge 1.20.1 / 1.19.2（文件名）/ 1.7.10 / 无信息，
  开隔离后分别进 `1.20.1`、`1.20.1-forge-47.4.10`、`1.19.2`，无信息和没装版本的留在原地；
- 模组隔离模式默认把存档**复制**进实例（不是链接），实验室开关打开后才建链接；
- 真实 `Zombie Invade 100 Days`：143 个模组、`damaged=0`、玩家数据零改动、删 5 个模组可修复。

**安全实测：确认不会改坏玩家的目录与存档（v5.18.0）**
新增 `tools/SafetyTest.java` + `scripts/safety-test.sh`，把「已实装功能 + 实验室功能」
全部在**沙盘目录**里跑一遍，每个操作后校验四条硬不变量：

1. 操作前存在的**每个文件内容（SHA-1）都仍然在磁盘上**（允许被移动到别处，不允许消失/被改）；
2. 玩家数据（`mods/ config/ saves/ resourcepacks/ shaderpacks/ options.txt servers.dat`）
   **一个字节都不变**（启动器自己维护的 `versions/*` 元数据不计入）；
3. `saves/<world>/level.dat`、`region/*.mca` 内容全程一致；
4. 整理 / 归类必须**幂等**（再跑一次 0 项），失败时不留 `.part` 临时文件。

场景（每个都用「玩很久」的目录：存档、区域文件、配置、资源包、光影、日志、截图、
中文路径、带空格文件名、0 字节 jar、`.disabled` 模组、深层子目录）：

| 场景 | 内容 | 结果 |
| --- | --- | --- |
| S1 | 隔离开启后整理根目录（模组/存档搬进实例、拍平嵌套 `.minecraft`） | 存档随迁且哈希不变，幂等 |
| S2 | 重命名实例文件夹（中文/空格/同名/空名边界） | 版本 JSON+jar 留在 `versions/`，数据搬走，映射写回 |
| S3 | 导入 Prism / CurseForge / Modrinth / 官方隔离实例 | 目标原有文件零改动，来源实例文件仍在（复制） |
| S4 | 模组启用/禁用（中文、空格、深层、0 字节） | 只改名，内容不丢 |
| S5 | 日志辅助归类（实验） | 只移动崩溃嫌疑，正常模组与存档不动，幂等 |
| S6 | 硬链接实验室开关 | 默认复制（改副本不影响原件），开关打开才硬链接 |
| S7 | 跨实例复用 | 只复用 `文件名+大小+SHA-1` 全一致的，内容不同的不被硬套 |
| S8 | 隔离三模式来回切换 5 次 | 存档始终可访问、内容不变，版本 JSON 未动 |
| S9 | 深层实例扫描 + 建索引 | 扫描过程零写入 |
| S10 | 复杂整合包安装（60 文件 + overrides 含中文路径/存档/资源包/options） | 60 模组就位、`damaged=0`、玩家数据零改动、**重装续用同一实例** |
| S11 | 装完故意删 3 个模组 + 改坏 1 个配置后修复 | 全部补齐、`damaged=0`、存档未动 |
| S12（需 `SAFETY_REAL_PACK=1`） | 真实 `Zombie Invade 100 Days 2.3`（129 文件 / Forge 1.20.1） | 143 个模组装完、`damaged=0`、删 5 个模组后修复全部恢复、无 `.part` 残留 |

实测结果：沙盘场景 **83 项全通过**；带真实整合包 **90 项全通过**。

这轮测试顺带修掉 3 个真问题：
- **修复补不回「索引下载」的模组**：以前 `AutoRepair` 只会从缓存的 `.mrpack` 里恢复，
  而索引里的 mods 根本不在包里。现在安装记录带上每个文件的下载地址，
  缓存里没有的按 URL 重新下载并校验 SHA-1（`[OK] 已从缓存恢复 1 个文件，重新下载 3 个`）。
- **重装会多出 `-2` 实例**：同一整合包已完整安装时再次安装，现在复用同一个实例（幂等），
  只有真正换版本才建新实例。
- **导入实例时存档没带过来**：`saves/` 已加入导入范围（仍然只补缺失、不覆盖）。

已知未覆盖：多进程下载在真实网络下的表现、真实微软/第三方登录进游戏、Windows 实机。

**「打开目录」修好了 + 日志辅助模组归类（实验）（v5.17.0）**
- **Bug 修复（现代界面与 2014 界面同时生效）**：主界面的「打开目录」以前打开的是
  **游戏根目录**，在完全隔离 / 整合包实例下完全看不到自己的 `mods`、`config`、`saves`。
  现在 `MainFrame.openGameDir()` 统一走 `InstanceLayout.activeDir(...)`：
  完全隔离 → `versions/<id>/`，整合包 → `instances/<packId>/`，关闭隔离 → 游戏根目录；
  目录不存在会先创建；2014 界面「打开目录」走 `openGameDirFromRetro()` 委托同一个方法。
- **实验：日志辅助归类未知模组**（新增 `mc/ModLogTriage`，开关在设置 → 实验室）：
  元数据缺失、看不出是谁的 jar（`1.jar`、被重打包的客户端模组……）会去实例的
  `logs/latest.log`、`logs/debug.log` 和 `crash-reports/*.txt` 里找线索——
  `xxx.mixins.json`、`[modid/]` 标记、崩溃报告的 `Mod ID: yyy`，把结果分成
  **已识别 / 日志识别 / 未识别 / 崩溃嫌疑** 四档；「开始归类」只把未识别与崩溃嫌疑的
  文件挪进 `mods/_未识别`、`mods/_崩溃嫌疑` 子目录（不删除，拖回来即可恢复）。
  日志与崩溃报告**分开解析**（避免窗口串到另一份文件里把正常模组误判成崩溃嫌疑）；
  文件名兜底也能给出可读 modid（`create-1.20.1-0.5.1.f.jar → create`、`ae2-15.2.1-forge.jar → ae2`）。
  入口：模组中心 → 已安装模组 →「智能归类（实验）」。
实测：`mystery.jar`（无元数据、日志里出现 `mysterycore.mixins.json`）→ 日志识别 `mysterycore`；
`crasher.jar`（崩溃报告 `Mod file` + `Caused by` 点名）→ 崩溃嫌疑并移入 `_崩溃嫌疑/`；
正常的 `sodium-0.5.8.jar` 保持不动。

**一律复制 + 文件夹自动整理 + 实例自定义名字（v5.16.0）**
v5.15.0 的复用用的是硬链接，省空间但副作用明显：压缩包工具/备份软件会把两个实例里的
同一个文件当成一个，改一个另一个也变；FAT32/exFAT/网络盘还会直接失败。v5.16.0 起：

1. **默认全部改成复制**（`mc/FileOps` 统一出口）：实例导入、跨实例复用、其它启动器复用、
   natives 镜像、Rust 侧 `reuse_dirs` 复用，全走真复制；硬链接保留为
   **设置 →「实验：复用文件时用硬链接」**（默认关闭），打开后仍然只对同盘生效。
2. **切换隔离模式时自动整理文件夹**：设置里把「完全隔离 / 模组隔离 / 关闭隔离」改掉时，
   自动把 `mods / config / defaultconfigs / kubejs / scripts / resourcepacks / shaderpacks /
   datapacks / patchouli_books / global_packs / saves / screenshots / options.txt / servers.dat`
   搬到新位置，并弹出「已自动整理实例文件夹：N 项」的明细。跨分区自动复制后删除，
   **目标已存在文件不覆盖**，只补缺失。
3. **选择性修复混乱文件夹**（设置 →「整理 / 修复实例文件夹…」）：
   - 隔离开启、但 `mods` 还躺在游戏根目录；
   - 关闭隔离、但 `mods` 还在 `versions/<id>/` 里；
   - 两边各有一份 `mods`（按文件名+大小判断是否真的重复，真重复才合并）；
   - 实例里套了一层 `.minecraft/` 或 `minecraft/`（多见于从 Prism 手动搬过来的包）；
   每条都可勾选，也可「一键整理」，修完立刻重新检查。
4. **实例文件夹自定义名字**：版本管理 →「重命名实例文件夹…」，整合包实例同样适用；
   安装整合包时面板上直接有「实例文件夹名」输入框（留空 = 用整合包自带名字）。
   重命名只动文件夹、不动版本 ID / `versions/<id>.json`，新路径写进 `[instance]` 映射，
   重装同一整合包也会沿用改过名的目录。

实测：`mods` 在根目录 + 隔离=完全 → 诊断 1 项、整理后进实例；切回关闭隔离 → 自动搬回根目录；
实例内 `.minecraft/mods` → 拍平到实例目录；两边都有 `mods` → 合并后两边文件都在；
重命名「我的 1.20.1 实例」→ `versions/1.20.1/1.20.1.json` 仍在、mods 随迁、映射写入配置；
默认复制时 `nlink=1`（硬链接开关打开才是 2）。

**深层实例扫描 + 跨启动器实例复用（v5.15.0）**
模组不在「本启动器」里，而在 Prism、CurseForge、Modrinth App、官方启动器、HMCL，
或者干脆在某个 `Desktop/整合包/xxx` 文件夹里 —— 这些以前对启动器是不可见的。
v5.15.0 加了 `mc/InstanceScanner` 做**深层扫描**，并把结果直接用在两处：

- **「导入实例…」按钮**（版本管理 → 底部）：15 秒内扫完本机常见启动器根目录
  （`~/.minecraft`、`~/.local/share/{PrismLauncher,multimc,ATLauncher,ModrinthApp}`、
  `~/.forgotten-melody/instances`、`~/curseforge`、`~/.hmcl`、`~/AppData/Roaming/...`，
  Windows 下再扫各盘 `\minecraft`、`\MC`、`\CurseForge`），深度 6 层、跳过缓存/依赖目录，
  识别出实例后列出 「名字 · 启动器 · MC 版本 · 加载器 · 模组数」，可多选后
  **导入到任意版本**：`mods / config / defaultconfigs / kubejs / scripts / resourcepacks /
  shaderpacks / datapacks / options.txt / servers.dat` 全部**硬链接**过去（跨盘自动退回复制），
  已存在的文件**一律跳过不覆盖**。
- **整合包安装时自动复用**：下载前按「文件名 + 大小 + SHA-1」在各启动器实例里找同款模组，
  命中就硬链接进目标实例，完全不联网。实测 7 个模组 50 ms 复用完成。

支持的实例格式（自动读 MC 版本 / 加载器）：
`instance.cfg` + `mmc-pack.json`（Prism / MultiMC / ATLauncher）、
`minecraftinstance.json`（CurseForge）、`profile.json`（Modrinth App）、
`launcher_profiles.json` + `versions/<id>/`（官方启动器，含版本隔离目录）、
`.forgotten-melody/instances/<id>`（本启动器，含安装失败的半成品）；
没有元数据时退化为「从 mods 里的 `fabric.mod.json` / 文件名猜」。

实测（6 类假实例 + 真机目录）：扫描 76 ms 找到 6 个实例/38 个模组索引；
导入 Prism + CurseForge 两个实例 → 复制 17 个文件、跳过 1 个已存在、用户原文件字节不变。

**整合包安装成功率达到「一次装完 / 断了能续」（v5.14.0）**
背景：`Zombie Invade 100 Days 2.3`（Modrinth `.mrpack`，**129 个文件 + 1244 个 overrides**，
Forge 1.20.1）在慢网络上经常断在中途，用户只能反复重装，于是留下了
`zombie-invade-100-days-2-3`、`-3`、`-4`、`-6`、`-7` 一堆半成品（有的 87 个模组、
有的 116 个），永远不会自动恢复。针对这条链路做了四处修复：

1. **单个文件失败不再拖垮整包**：整合包下载改用 `fetchWithRetry` —— 容错并行下载 +
   对缺失文件再补两轮（每轮间隔递增）；仍失败时给出**明确清单**
   `仍有 N 个文件下载失败（mods/xxx.jar…），已下载的部分会保留，重新点安装会继续`，
   而不是笼统的「安装失败」。
2. **重装 = 续装，不再制造 -2/-3**：`prepareInstance` 会先找同名半成品实例
   （没有安装记录，或记录里的文件有缺失），选「文件最多」的那个继续；
   只有上次真正装完才会新建 `-2`。
   - `InstallRecord` 里记录的是逐文件 SHA-1，所以「哪些文件缺了」是精确的。
3. **跨实例复用已下载文件**：同一整合包的其它实例里已有相同路径 + 大小 + SHA-1 的文件，
   直接**硬链接**过来（跨盘回退复制），不再重新下载。用户那 158 个已下好的模组
   在重装时是白拿的。
4. **加载器不再重复克隆 / 重装**：整合包安装时若 Forge/NeoForge/Fabric/Quilt 已装好，
   直接复用该版本目录（`setReuseInstalled`），不再 clone 出 `-2`、也不会再跑一遍
   安装器；`Forge 47.4.10` 这类要跑 processors 的可以省下 1–2 分钟。

实测：
- 本地复刻同规模整合包（**129 个模组 + 1244 个 overrides = 1373 个文件**）：
  安装 **6 秒**完成，安装记录 1373 条、`damaged=0`，随后 `prepare()` 3 秒就绪
  （classpath 3680 个文件校验通过、natives 解压正常）。
- 故意让 1 个 URL 404：两轮重试后给出精确报错；把该 URL 修好后**重装自动续用同一实例**
  （不会新建 `-2`），30 个模组 + config 全部就位。
- 故意删掉已安装实例里 60 个模组再重装：**自动补齐回 129 个**，记录 `damaged=0`。
- 跨实例复用逻辑单测：目标实例缺文件、兄弟实例有同 SHA-1 文件 → 复用成功、字节一致。
- 真实 `Zombie Invade 100 Days` 安装：断点续装可用（网络好时几分钟内装完；
  本机到 `cdn.modrinth.com` 时快时慢，属于网络瓶颈，代码侧已不再因单文件失败而整包报废）。

**去掉 JDK 24+ 的「restricted method」警告（v5.13.1）**
- 现象：在 Java 24/25/26/27 上运行 `sh run.sh` 或 EXE 时，控制台会刷
  `WARNING: A restricted method in java.lang.System has been called … System::loadLibrary …`
  （JEP 472 对原生库调用的提示），看起来像启动器出错。
- 修复：在 JAR 清单里声明
  `Enable-Native-Access: ALL-UNNAMED`（Java 24+ 原生支持的清单属性，
  Java 8–23 会忽略它，不影响兼容性）。`java -jar`、`run.sh`、单 EXE
  以及多进程下载的子进程都走同一份清单，所以全部不再刷这行警告。
  没有选择在 `run.sh` 里硬加 `--enable-native-access`，因为 Java 8 会直接
  报 `Unrecognized option` 启动失败。
- 实测（JDK 27）：`sh run.sh` → **0 行 stderr**（此前 4 行 WARNING），窗口正常渲染；
  Wine 下运行 EXE 同样 0 行警告。

**下载进度显示修复（v5.13.0）**
- 现象：开启多进程下载后，进度条会**来回跳**、偶尔卡在某个值不动，最后又不到 100%。
- 根因（三处）：
  1. 每个子进程的 `PROGRESS` 都从 0 开始报，父进程直接 `doneBytes + done` 相加，
     不同子进程交替上报时就出现回退；
  2. 子进程 `DONE` 时用 `item.size` 覆盖分片进度，而 `size` 未知（0）时会把真实进度
     **清零**；
  3. `多进程 → 原生批量 → Java 回退` 三条链路各自从 0 开始，直接透传就来回跳。
- 修复：
  - 父进程按**分片数组**累计（`AtomicLongArray`），汇报值做**单调钳制**（只增不减），
    并 **200ms 节流**（避免几百行 PROGRESS 刷爆 EDT）；
  - `DONE` 时只增不减地合并（`Math.max`），不再清零；
  - 总字节未知时自动退化为**文件数进度**（不会永远显示 0%）；
  - `BulkDownload` 新增 `ProgressGate`：跨链路单调 + 节流 + 结束时强制报满；
  - 「当前文件名」变化时即使字节数没涨也刷新状态行（以前一直显示第一个文件名）；
  - 界面侧 `VersionsDialog` / `MainFrame` 也加了「进度只增不减」守卫，
    速度计算不会因为回跳出现负值。
- 实测（40 个库、3 个子进程）：
  - 已知大小：**232 次回调，0 次回退**，首次 0 → 末次 50,683,412 B（= 总量）；
  - 未知大小：34 次回调，0 次回退，末次 40（= 文件数）；
  - 单测 `ProgressGate`：乱序输入 `5,3,12,12,40,25,80` → 输出单调，结束时 = 100%。

**多进程下载 + 自动替换下载源（v5.12.0，实验功能，设置里手动开启）**
- 设置页「下载源」下方新增两个**实验开关**（默认关闭）：
  - **实验：多进程并行下载**：整合包/批量模组下载时把文件按字节均分给 2–4 个子进程，
    每个子进程内部再开 8–24 路连接（Rust 批量下载器），同时具备进程级与线程级并行；
  - **实验：自动替换下载源**：下载失败/明显限速时，在官方源与 BMCLAPI 之间自动切换一次
    并重试（`MinecraftLauncher.prepare` 与 `ModLoaders.install` 都生效），日志会写明
    `实验功能：自动替换下载源 官方源 (Mojang) → BMCLAPI 镜像`。
- 实现要点：
  - 子进程入口是 `java -cp launcher.jar com.forgottenmelody.Boot --batch-worker <manifest>`；
    `BatchWorker` 放在 `classes.bin` 里，由 Boot 的打包类加载器加载（否则看不到 `NativeCore`）；
    清单是 JSON（`concurrency/verify/files[]`，字段与 JNI 批量下载一致），子进程用
    `PROGRESS ...` / `DONE ok|fail` 协议回报进度；
  - 文件数 < 24、拿不到启动器 jar、或子进程启动失败时，自动回退到进程内批量下载；
  - 取消会杀掉所有子进程；多进程跑完后仍有漏网文件时，退回进程内补完；
  - 原生库加载加了 `LinkageError` 兜底（旧版 `.so` 缺导出符号时不再抛异常，而是回退 Java），
    同时去掉「当前工作目录裸库」候选，避免误加载别处的同名旧库。
- 实测：
  - 子进程协议：`java -cp launcher.jar Boot --batch-worker manifest.json` → `DONE ok`，
    2.2 MB 文件下载完成（混淆版同样通过）；
  - 多进程整体：3 个子进程下载 **40 个文件全部成功**（`fetch result=40`，文件都落地）；
  - 开关默认关闭、可持久化；`DownloadSources.alternate` 官方 ↔ BMCLAPI 互切。

**模组下载加速（v5.11.0）**
- `Modrinth.install`（单个模组 / 光影 / 整合包文件）改走 **原生分段下载器**：多连接 +
  断点续传 + SHA-1 校验，失败再回退 `HttpUtil` 单连接；几十 MB 的光影包提升明显。
- **依赖补全改为按轮次并行下载**：以前每找到一个前置就立刻单独下载（300 个前置 =
  300 次串行往返），现在先把本轮的依赖收集起来，一次 `installAll` 并行拉完，
  失败再逐个重试。
- `Dependencies.read` 加**解析缓存**（按 `路径|大小|mtime`，最多 4000 条）：
  反复点「补全依赖 / 检查更新」不再重复打开几百个 zip。

**Java 下载页（v5.11.0）**
- 现代界面底部新增「Java 环境」按钮，2014「更新及下载」页新增「Java 运行时」卡片
  （网格从 2×2 扩到 3×2），加上原有「启动设置 → Java 管理」，三个入口都直达
  `ui.JavaDialog`：Java 8/11/16/17/21/25 逐版本下载（独立进度条、重试、删除、
  设为默认、打开目录）+ 本机已检测 Java 列表。

**切换界面后背景图丢失（v5.11.0）**
- 现象：新版 ↔ 2014 来回切换后，背景变成纯黑/灰块。
- 根因与修复：
  - 新增 `ui.Backgrounds`：背景/图标**进程内缓存**（切换时直接复用同一张 BufferedImage），
    并做四路兜底（类路径 → 系统类加载器 → 直接读启动器 jar → jar 同目录文件），
    全部失败时用渐变图兜底，界面永远不会出现黑块；
  - 切换时不再把旧窗口的 `bounds` 硬套给新窗口（2014 界面 1280×720 会被压成 945×582，
    背景 cover 缩放后看起来"缺一块"），现在各窗口保留自己的尺寸；
  - 动画结束后主动 `ensureBackground()`：重新 invalidate/validate/repaint 整棵树。
- 实测：来回切换后 `bgImage`/`background` 指向**同一个** BufferedImage 实例，
  窗口尺寸分别保持 945×582 / 984×540，两边渲染颜色数正常（51 / 56）。

**Windows 体积优化（v5.11.0）**
- **ProGuard 混淆**（`scripts/get-proguard.sh` 构建期临时下载，不进发行物）：
  构建脚本自动混淆类名/方法名，`classes.bin` 明显变小；
  - 注入 JDK `jmods` 作为 libraryjars，否则 ProGuard 会把 `Runnable.run()` 之类的方法改名
    （运行期 `AbstractMethodError`）；
  - `Boot` / `OptiFineHeadless` / `NativeBridge` / `NativeCore` 不参与混淆（ProGuard 重写
    它们会产生 `VerifyError`），处理完原样拷回；
  - 下载不到 ProGuard 或 `OBFUSCATE=0` 时自动跳过，功能一致、体积稍大。
- 背景图重压缩 44 KB → **35.9 KB**（640×400 / q78，1280×720 显示下 PSNR 38.5 dB），
  窗口图标 100px → 64px PNG8（3.3 KB → 1.2 KB）。
- 结果：**Windows EXE 737,399 B → 694,405 B（678 KB）**，Linux 670,414 → 627,425 B（613 KB）。

**Forge 安装再提速 + 进度更细（v5.10.0）**
- **一次性并行预取安装器所需的全部运行库**（以前分两批串行，白等一轮网络）：
  `version.json` 的库 + `install_profile.json` 的库 + `data` 段里的 maven 依赖
  （`mcp_config` 用它的 `.zip` 原件，安装器本地解压，不再联网；
  `net.minecraft:client` 直接用本地 `versions/<mc>/<mc>.jar` 硬链接过去）。
  实测 Forge 1.20.1-47.4.10：**69 个库 / 15.5 MB 一次并行 24.9s**，
  安装器自身下载次数从 **36 → 1**（只剩 mojmaps），总耗时 **69s**
  （之前 112s / 169s / 297s 的波动主要就是这里）。
- **预取容错**：单个文件 404/429 不再让整批失败（记录后交给安装器补齐），
  并跳过必然 404 的坐标（加载器自身 `@zip`、`net.minecraft:client|server`）。
- **进度更细**：
  - 加载器安装：`运行库 12/69：asm-9.6.jar`、`预取 69/69 个（15.5 MB）…`、
    `运行库预取完成：69/69 个，用时 24.9s`，安装器阶段显示 `(Java 26) 第 1 次`；
  - 整合包安装：`下载整合包文件 137/318：sodium-0.5.8.jar`；
  - 下载器新增 `BulkDownload.FileListener`，原生批量下载的 `current` 文件名不再被丢弃；
  - 模组安装沿用「已安装 N 个文件：…」并带字节/速度（主界面状态栏）。

**安装记录（验证文件）+ 修补不再修坏环境（v5.9.0）**
- 每次安装完，在 `versions/<id>/.mclauncher-install.json` 写一份**安装记录**：
  - 装的是什么：`kind`（vanilla / loader / pack / combo）、`mc`、加载器类型与版本、
    加载器版本目录名、整合包名/版本/格式；
  - **原始整合包的 SHA-1 与缓存副本**（`~/.forgotten-melody/cache/packs/…`，离线可修）；
  - **实例文件清单**：`mods/`、`config/` 等每个文件的相对路径 + 大小 + SHA-1
    （跳过 logs / saves / screenshots 等运行期目录）。
- 修补时按记录走，不再「猜」：
  - 版本 JSON 丢失 → 先按记录里的加载器目录重建 `inheritsFrom`；加载器目录也没了就按
    记录的**类型 + 版本**重装，不再让用户重装整个整合包；
  - 整合包环境被删/改坏 → 从缓存的原始整合包按路径**只补缺失/损坏的文件**
    （兼容 `overrides/`、`client-overrides/`、`minecraft/` 前缀），用户自己加进 mods/
    的模组不会被覆盖；
  - 「深度校验」现在也会核对整合包实例文件，损坏的模组会显示
    `[整合包文件] xxx.jar — 缺失或已损坏`。
- 实测：
  - 装 `Pack With Overrides`（Modrinth + 2 个 overrides 文件）→ 记录写入
    `pack · 1.20.1 · fabric 0.15.11 · 2 个文件`，原始包缓存路径可用；
  - 故意把一个 mod 改成坏内容、删掉一个 config → 一键修复输出
    `[OK] 整合包环境：已从缓存恢复 2 个文件`，两个文件都恢复成原内容；
  - 深度校验：完好时 `problems=0`，改坏 mod 后 `problems=1 [整合包文件]`。

**整合包安装再提速（v5.9.0）**
- **CurseForge 解析结果落盘缓存**（`cache/cf-files.json`，最多 5000 条）：
  整合包每个文件都要「projectID+fileID → 下载地址」解析一次，300 个模组就是 300 次请求，
  重装/修补时以前要再跑一遍；现在命中缓存直接跳过。
- CurseForge 并发解析 8 → **12** 路。
- overrides 解压缓冲 64 KB → **256 KB**，且大小一致的文件直接跳过（修补时不重写几千个文件）。

**校验/修复：整合包不再误报「客户端 jar 缺失」（v5.8.0）**
- 现象：装好的整合包（如 `zombie-invade-100-days-2-3-2`）在「校验/修复」里永远显示
  `[客户端 jar] <版本>.jar — 缺失`，点修复也修不掉。
- 根因：整合包 / Forge 版本自己的目录里**没有** jar，客户端 jar 属于继承链上的原版
  （`1.20.1/1.20.1.jar`）。但
  1. `VersionInfo.merge` 继承客户端时把 jar 名字写成了「子版本 id + .jar」；
  2. `VersionIntegrity.resolveClientJar` 只往上看**一层**，遇到
     「整合包 → Forge → 原版」就找不到 jar；
  3. 修复时又把下载目标放在整合包目录里，凭空多出一份 23 MB 副本，原版那边仍是缺的。
- 修复：
  - 继承客户端时 jar 名字跟随父版本；
  - `resolveClientJar` 沿整条链找 jar，找不到时返回「真正声明 `downloads.client` 的那个
    版本」的期望路径（报告与修复都指向正确文件）；
  - Java 与 Rust 两条 prepare 链路都改成把缺失的客户端 jar 恢复到**声明者**的版本目录；
  - 「原生库尚未解压」不再算作问题（以前每个刚装好未启动的版本都会显示 1 处可修复）。
- 实测（本机实际安装）：
  - `zombie-invade-100-days-2-3-2`（100 Days 整合包，Forge 1.20.1）
    → **校验通过（3684 个文件）**，`problems=0`；
  - 故意删掉 `versions/1.20.1/1.20.1.jar` → 报告 `[客户端 jar] 1.20.1.jar — 缺失`；
    点修复后 jar 恢复到**原版目录**（23,028,853 B），再校验 `problems=0`；
  - `1.20.1` / `1.20.1-forge-47.4.10` / `fabulously-optimized-15-0-0-beta-2-2`
    全部 `problems=0`。

**整合包安装与依赖修补修复（v5.7.0）**
- **`detectInstalledVersion` 认不出旧版 Forge 命名**：Forge 有三套版本目录名
  （现代 `<mc>-forge-<loader>`、旧版 `<mc>-Forge<loader>-<mc>` 大写 F 带 mc 后缀、
  NeoForge `neoforge-<loader>`）。以前旧版只试现代写法，然后「扫到任意含 forge 的目录
  就返回」——多版本共存时会挑到别的 MC/加载器版本，整合包继承错误的父版本，
  **启动直接崩**（GTNH 这类 1.7.10 Forge 包最容易踩）。
  现在精确匹配三套命名；扫描兜底要求「类型 + 加载器版本 + MC 版本」同时命中，
  找不到就返回 null（宁可报错也不串版本）。
- **`mods.toml` 解析器读不出模组自身 ID**：`[[mods]]` 块里没有 `currentMod`，
  旧逻辑直接 `continue`，导致 Forge/NeoForge 模组的 `provides` 永远为空 →
  「补全依赖」认为所有已安装前置都不存在，**每次都会把已有前置重新下一次**，
  还可能装重复版本。修复后 `[[mods]]` 的 `modId` 正常计入 `provides`。
- 顺带验证并确认可用的路径：
  - Modrinth `.mrpack`（Fabric / Quilt）、MultiMC `.zip`（Quilt / Forge）安装，
    包版本 JSON 的 `inheritsFrom` 指向正确的加载器版本，父版本 JSON 存在；
  - Fabric / Quilt / Forge 实例的「补全依赖」实测：
    Fabric 补装 `fabric-api-0.92.12+1.20.1.jar`、Forge 补装
    `curios-forge-5.14.1+1.20.1.jar`，未知项目正确进入 `unresolved`。

**安装器下载不再僵死（v5.6.0）**
- 用户实测日志里出现
  `安装器下载失败（…（120 秒无数据（https://maven.minecraftforge.net/…）））`：
  Forge 的 CDN 会「接受连接但不发数据」，而单文件分段下载器使用的 curl 客户端
  **没有请求超时**，线程会永久阻塞（Java 看门狗只能止损，回收不了线程）。
  修复：
  - 单文件下载器加 **45 秒请求超时**（`request_timeout`），探测/分段请求统一带 UA 与
    `Accept-Encoding: identity`；Range 探测 403/405/416 视为「不支持分段」改顺序下载。
  - Java 看门狗 120 s → **45 s**，卡死判定更快。
  - **安装器下载改走 Rust 批量下载器**（`BulkDownload`，多连接分段 + 超时 + 重试 +
    候选链），失败再回退单文件分段 / 纯 Java 两条链路。
- 实测用户报告的那个版本：`Forge 1.20.1-47.4.10` 全新安装 **98 秒**完成
  （安装器一次命中，无镜像失败；此前卡在「120 秒无数据」直接失败）。

**Forge 安装稳健性（v5.5.0）**
- **镜像池扩容**：在原有官方 / BMCLAPI `/maven` / `files.minecraftforge.net` 之外，
  新增 **Maven Central**、**阿里云**、**华为云**、**腾讯云** 的 Maven 代理兜底
  （asm / guava / scala / akka / commons 这类公共库几乎必命中）。
- **缓存安装器也要校验**：以前只要文件存在就直接运行，截断/错误页/上次失败的残骸会让
  安装器报 `Invalid or corrupt jarfile`；现在必须是能读出 `install_profile.json`
  或 `version.json` 的 zip，否则删除重下。
- **镜像返回 200 但内容是错误页** 也会被识别（同样做 zip 校验）并换下一个镜像。
- **安装器换 Java 重试**：用户指定 → 版本要求的最低 Java（1.16.5 及更早 8、1.18+ 17、
  1.20.5+ 21）→ 当前 JVM，逐个尝试；装错版本会抛 `UnsupportedClassVersionError` 的环境
  也能自动纠正。
- **运行库预取失败不再中断安装**：镜像限流/404 时只记一条日志，安装器与首次启动会自行补齐。
- **整体重试一次**：安装失败（非用户取消）时把失败主机冷却后完整重来一次。
- **install_profile 顶层 libraries 也会预取**（46 个 processors 依赖），
  减少安装器自己串行下载的等待。

实测（清空安装器缓存，同机同网）：

| 版本 | 结果 | 用时 |
| --- | --- | --- |
| Forge 1.7.10-10.13.4.1614 | ✅ | 20.0 s |
| Forge 1.8.9-11.15.1.2318（含坏安装器缓存） | ✅ 检出并重下 | ≈11 s |
| Forge 1.12.2-14.23.5.2860 | ✅ | 54 s |
| Forge 1.20.1-47.2.0（processors） | ✅ | 169 s（含 ~250 MB 依赖） |

**多镜像与自动切换（v5.4.0）**
- 新增 `mc.Mirrors` 镜像池：官方地址 → 候选列表（官方 / BMCLAPI `/maven` /
  `files.minecraftforge.net/maven` / **Maven Central 兜底** / BMCLAPI 旧版 build 入口），
  并记录**每个主机的健康度与实测速度**（EWMA）：
  - 404 → 该主机标记「缺失」，6 小时内不再优先；
  - 429/403/503/超时 → 进入冷却（30 s 起、最多 10 min），自动切到别的镜像；
  - 成功一次就清除冷却并更新速度，下次按「健康 + 快」排序。
- **Forge 安装器坐标自动补全**：Forge 有两套 maven 命名（现代 `<mc>-<loader>`、
  旧版 `<mc>-<loader>-<mc>`）。之前只拼现代写法，导致 1.8.9 / 1.12.2 等旧版安装器 404
  下载失败；现在两套都试，再不行走 BMCLAPI 的 `/forge/download/<build>`。
  实测切换日志：`已自动切换到可用镜像下载安装器：…1.8.9-11.15.1.2318-1.8.9-installer.jar`。
- **加载器运行库候选链**：Mojang libraries + Forge maven + 各镜像 + Maven Central 全列上，
  下载器逐个尝试，单个源 404/限流不再让整批失败。
- **Range 探测被拒（403/416）不再判失败**：当作「不支持分段」，改顺序下载。
- **原生下载错误原因透出**：`FileDownloader` 以前只报「下载失败：文件名」，
  现在带上 Rust 的真实原因（`探测失败，HTTP 状态码: 404` / `429` / `IO Error`），
  镜像切换与日志定位都靠它。

实测（清空安装器缓存后重装，同机同网）：

| 版本 | 结果 | 用时 |
| --- | --- | --- |
| Forge 1.7.10-10.13.4.1614 | ✅ 自动切到旧版坐标 | **20.0 s**（17 个库 10.6 s） |
| Forge 1.8.9-11.15.1.2318 | ✅ 自动切到旧版坐标 | **≈10 s**（18 个库 8.9 s） |
| Forge 1.12.2-14.23.5.2860 | ✅ | 54 s（22 个库） |
| Forge 1.20.1-47.2.0（含 processors） | ✅ 安装器跑完补丁 | 84 s |

**模组加载器安装再提速（v5.3.0）**
- **`BulkDownload` 走 Rust 原生批量下载**（新增 JNI `nativeDownloadBatch` / C ABI
  `mcx_download_batch`）：模组、加载器运行库、整合包全部享受多连接分段 +
  16–32 路并发 + 连接池 + 断点续传 + 严格校验，比纯 Java 的 `HttpURLConnection` 快。
- **Fabric/Quilt 安装时顺带预取 loader jar / asm / sponge-mixin**（以前要等首次启动才下），
  装完就能直接开玩；Fabric 装配合计 **6.6 秒**（含 8 个库）。
- **元数据磁盘缓存**：加载器版本列表、支持的游戏版本各缓存 1 天，
  慢网络下不再每次安装都先等几十秒 RTT（此前 Fabric 安装 76 秒，其中 70 秒是元数据）。
- **按主机选择最优来源**：Fabric / NeoForge maven 镜像优先（实测直连 0.2 MB/s →
  镜像 1.7 MB/s）；Mojang libraries 本身很快（1.9 MB/s），保持官方优先、镜像作后备，
  避免 BMCLAPI 限流 429。
- **429/503 自适应重试**：镜像限流时退避更久（最多 5 次），单个文件限流不会让整批失败。
- **未知大小的文件先探测再分段**：`install_profile.json` 里没有 size 的老版本库，
  探测到 ≥4 MB 就走多连接分段（scala-compiler 这类 10 MB 库不再单连接慢慢爬）。
- 实测（同一网络，供参考）：`Forge 1.7.10-10.13.4.1614` 最快 **9.8 秒**（17 个库 +
  universal jar），`Fabric 0.20.1 + 1.20.1` **6.6 秒**；网络抖动时会明显变慢，
  但比改造前（60–190 秒、或首次启动才下载）已有数量级改善。

**模组加载器安装提速（v5.2.0）**
- **旧版 Forge（≤1.12.2，含 GTNH 用的 1.7.10）免运行安装器**：从安装器的
  `install_profile.json` 直接铺版本 JSON + universal jar，随后用**16–24 路并发**把
  `versionInfo` 里的运行库一次下完（镜像优先 + 官方回退 + SHA-1 校验）。
  以前这些库要等首次启动才串行下载。
  实测 `Forge 1.7.10-10.13.4.1614`：**17 个库 + universal jar，10.5 秒**装好（含下载 ~20 MB）。
- **现代 Forge / NeoForge（带 processors）**：运行安装器之前，先按安装器内嵌的
  `version.json` 用我们的并行下载器把库补齐，安装器随后只需跑本地 processors。
- **Fabric / Quilt**：安装 profile 缓存到 `cache/loader-profile/`（7 天有效），
  重复安装实测 **3.3 秒**（未命中缓存时 9.5 秒）。
- 运行库 maven 坐标可能位于 Mojang libraries 或 Forge maven，`BulkDownload.Item`
  新增 `candidates` 候选链，逐个尝试，不再"猜错来源就 404 失败"。
- 加载器安装同样走严格校验（大小 + SHA-1），失败会自动重试。

**发行文件上的署名（大肥鱼）**
- EXE 文件名：`dist/windows/忘却的旋律 · 大肥鱼版.exe`（与 `忘却的旋律.exe` 同一文件）
- EXE 属性（PE 版本信息）：CompanyName / Trademarks `DaFeiYu`、Copyright `DaFeiYu`、
  ProductName `Forgotten Melody Launcher (DaFeiYu Remake)`、Description `by DaFeiYu`
  （Launch4j 会丢弃非 ASCII 字符，所以属性里用拼音，中文名放在下面这些地方）
- JAR 清单（`unzip -p launcher.jar META-INF/MANIFEST.MF`）：
  `Implementation-Title: … 忘却的旋律启动器（大肥鱼重制版）`、
  `Implementation-Vendor: DaFeiYu (大肥鱼)`、`Implementation-Vendor-Id: cn.dafeiyu.forgottenmelody`
- 界面：窗口标题「忘却的旋律启动器 · 大肥鱼」、2014 界面左下角水印
  「MineCraft Launcher 5.31 · 重制 by 大肥鱼」、启动设置页眉
  「忘却的旋律启动器重制版 · 大肥鱼（下载最快 · 体积最小）」、启动日志首行
  `忘却的旋律启动器 v5.2.0 · by 大肥鱼 · 下载/安装最快 · 每一步严格校验`
- 生成的启动脚本头部注释同样带 `by 大肥鱼`

**版本类型：快照 / 愚人节 / 远古版（v5.1.0）**
- 在线清单改为一次拉取**全部类型**（`install::manifest` 在 `include_snapshots` 时保留
  `release / snapshot / old_beta / old_alpha`），Java 侧本地过滤，切类型不再联网。
  实测清单 920 条：正式版 103、快照 756、Beta 26、Alpha 35。
- 版本管理右侧新增「版本类型」下拉：**正式版 / 快照（含愚人节）/ 愚人节版 /
  远古版 (Beta/Alpha) / 全部类型**，徽标行显示
  `正式版 103 · 快照 756（愚人节 8） · 远古 61 · 官方源`。
- 愚人节版用已知 ID 识别（`15w14a`、`1.RV-Pre1`、`3D Shareware v1.34`、`20w14infinite`、
  `22w13oneblockatatime`、`23w13a_or_b`、`24w14potato`、`25w14craftmine`），
  `VersionManifest.isAprilFools/kindLabel` 提供分类，可单测。
- 远古版兼容：
  - 资源索引 `pre-1.6` / `legacy` 即使没有 `virtual` 字段也按**虚拟资源**处理
    （官方启动器的隐藏规则），会生成 `assets/virtual/legacy/`；
  - 新增 `${game_assets}` 令牌（1.6 及更早的 `--assetsDir`），存在虚拟目录时指向它；
  - 老版本原生的 `${arch}` 分类器、LWJGL2 natives、launchwrapper 主类都走已验证的路径。
  实测下载并准备 `1.5.2`、`b1.7.3`、`15w14a`（愚人节）：文件全部校验通过，
  `1.5.2` 得到 8 条类路径 / 7 个原生库，`15w14a` 得到 31 条类路径且参数完整。

**GTNH 等大型 / 自定义加载器整合包（v5.1.0）**
- **每实例 JVM 参数**：`mc.PackTuning` + 配置 `[instance_jvm]`，在「实例设置 → JVM 参数」
  可编辑；启动时插到 `-Xmx` 之后（native 与 Java 两条链路都生效）。
  实测 `-XX:+UseG1GC -Dfml.ignoreInvalidMinecraftCertificates=true` 正确出现在命令行里。
- **已知整合包推荐参数**：安装完成后按包名自动写入（GTNH → 4 GB + G1GC +
  `-Dfml.ignore*`，All the Mods → 6 GB，RLCraft → 4 GB），只在用户没设置过时写入，
  并写日志说明。实测 `GT-New-Horizons-2.6.0` 命中、`Some Pack` 不命中。
- **继承链推断版本**：GTNH 这类包 ID 里没有 Minecraft 版本号，新增
  `Compatibility.baseFromChain/chainIds` 沿 `inheritsFrom` 找真正的 `1.7.10`，
  于是 `requiredJava=8`、`maxSuggested=8`（会优先选 Java 8 并提示不要用更新的 Java）。
  实测链 `GT-New-Horizons-2.6.0 → 1.7.10-Forge10.13.4.1614-1.7.10 → 1.7.10` 判定正确。
- **自定义加载器识别**：Cleanroom / LiteLoader / Rift / RetroFuturaBootstrap(RFB)
  统一按 LaunchWrapper 时代处理（Java 8），`JavaPlan.loaderJava` 与
  `Compatibility.baseVersion` 都能从 `1.7.10-Cleanroom-0.2.4` 这类 ID 里取出 `1.7.10`。
- 旧版 Forge 安装器（1.7.10 / 1.8.9）官方 maven 404 时仍走 BMCLAPI 镜像，
  这是 GTNH 安装能成功的关键路径（沿用 v4.x 的行为）。

**下载与安装（v5.0.0）**
- **复用本地已有文件**：设置页可填「复用已有目录」（可多个，`;` 分隔）。下载前先在
  这些目录（通常是另一个 `.minecraft`）里按相同相对路径找文件，**大小 + SHA-1 都通过**
  就硬链接（跨盘退回复制）过来，不再联网。实测：空目录 + 复用 `/tmp/speed3`，
  3629 个文件全部本地复用、**0 字节下载**、9.4 秒完成。
- **严格校验**：每个文件（已存在 / 复用 / 新下载）都校验大小 + SHA-1（带进程内哈希缓存，
  一轮里不重复算）。实测把 `gson.jar` 改成**同大小但内容损坏**，安装时被检出并只重下
  这一个文件（`下载完成：1 个文件（校验通过 54）`）；结果 JSON 带 `verified` / `reused`
  / `failed` 统计，控制台与日志都会打印。启动路径默认只校验大小（快），
  设置里可开启「每次启动也做 SHA-1 校验」。
- **取消下载**：版本管理页新增「取消下载」按钮（下载中可用）；取消标志贯穿
  Rust 分段线程与 Java 回退链路，实测 3 秒触发、约 10 秒内中止且**不留下 `.part`**。
  C ABI 的 `mcx_install` 回调返回 0 同样可取消。
- **速度 / 进度**：版本管理显示「下载中 128.4 MB / 621.5 MB · 12.3 MB/s · 剩余 45s」，
  进度条带百分比；主界面状态栏同样显示速度与剩余时间。
- **更多下载源**：官方 (Mojang) / BMCLAPI 镜像 / **自动选择（测速）** / **自定义镜像**
  （填根地址，按 BMCLAPI 路径规则套用）。自动模式对两源各取 32 KB 分片比延迟，
  结果缓存 10 分钟；`cfg.source()` 统一解析，所有下载/安装/修复路径都走它。

**启动失败修复（v5.0.0）**
- **1.20.5+ / 26.x 的 natives 目录**：这些版本的 JSON 把
  `-Djava.library.path` 写成 `${natives_directory}/java`，官方启动器也把 JNI 库解到
  该子目录。我们之前只解到 natives 根目录，导致
  `Failed to locate library: liblwjgl.so`（重复安装、新版整合包尤其明显）。
  现在解压后再把原生库**硬链接镜像到 `natives/java/`**（跨盘回退复制），老版本多出这个
  子目录无副作用。
- **重复安装的版本**：`Paths.copyVersion` 复制目录后客户端 jar 仍叫 `<原 id>.jar`，而新
  JSON 的 `id` 是 `<新 id>`，jarName 被推断成 `<新 id>.jar` → 启动器以为缺客户端而重新
  下载 20+ MB；现在直接改名（失败时在 JSON 里写 `jar` 字段）。
- **克隆命名**：改用 `.mclauncher-clone` 元数据记录来源，不再无脑剥结尾 `-数字`
  （之前会把 `…-beta-2` 吃成 `…-beta`，导致副本继承到不存在的版本）。
- 实测：1.20.1 的别名版与完整副本、Fabric 整合包（26.3）的别名版与副本，
  **四个都能正常启动**（此前 modded 的两个都崩在 liblwjgl.so）。

**版本列表读取（v4.9.0 重写）**
- Rust 核心新增 `versions::scan`：一次调用同时返回「已安装」与「未完成安装」，
  多线程并行读目录、只取 4 个顶层字段（逐字节扫描，不解析整份 JSON），
  并按 `(路径, 大小, mtime)` 做进程内缓存。
- Java 侧 `MinecraftLauncher.scanVersionIndex()` 优先走 Rust，原生库缺失时回退到
  「单次遍历 + 免完整解析」的 Java 实现；`MainFrame` / `VersionsDialog` 各只调用一次
  （以前是两个方法各扫一遍目录、各解析一遍 JSON）。
- 实测（60 个版本目录、2.3 MB JSON）：

  | | Java 回退 | Rust 首次 | Rust 二次（缓存） |
  | --- | --- | --- | --- |
  | 55 个版本 | 41–74 ms | 33 ms | **4–5 ms** |

- 扫描结果里带 `base`（基础 MC 版本）、`loader`（vanilla/fabric/forge/neoforge/…）、
  `javaMajor`、`size`，日志会写一行
  `版本列表：55 个已安装、1 个未完成（rust 4 ms）`。

**下载提速与稳健性（v4.9.0）**
- 大文件（≥4 MB）自动走**多连接分段**：`segments = clamp(大小/2MB, 2, 8)`，
  每段独立连接、直接写偏移，省掉合并；小文件（资源对象）并发 16–32 路掩盖延迟。
- 分段与顺序下载都支持**断点续传**：读超时/连接重置后用 `Range: bytes=<已写>-` 续传，
  不再整文件重下；分段失败自动退回单连接。
- 单个文件失败不再中断整批：收尾时统一重试一轮（每个文件内部还有 3 次重试）。
- 读缓冲 64 KB → 256 KB，请求带 `Accept-Encoding: identity`。
- 实测（同一个 1.20.1 完整安装，54 个文件 + 3598 个资源对象）：

  | | 之前 | 现在 |
  | --- | --- | --- |
  | 客户端 jar + 运行库 | 0.43 MB/s，**182 s 后超时失败** | **3.57 MB/s，13 s 完成** |
  | 全量（含资源对象，受服务器限速影响） | 失败 | 621 MB 全部成功 |

- Java 侧 `downloadIfNeeded` 按文件大小自适应分段（2 MB→4、8 MB→6、32 MB→8）。

**动态库可单独发布（v4.9.0）**
- 下载/安装核心现在同时导出两套接口：
  - JNI：`Java_..._NativeBridge_*`、`Java_..._NativeCore_{nativeInstall,nativeManifest,nativeScanVersions}`；
  - **纯 C ABI**：`mcx_version` / `mcx_free` / `mcx_scan_versions` / `mcx_manifest` / `mcx_install`，
    全部返回 UTF-8 JSON，`mcx_free` 释放，无 JVM 依赖。
- 头文件 `native-rust/include/mc_download.h`；命令行示例
  `cargo run --release --example mcx_cli -- scan <目录>`；
  `scripts/test-capi.sh` 用 **Python ctypes** 做冒烟（并检查导出符号），已纳入
  `selftest.sh` 第 8 步。
- 顺带修掉两个只在特定场景出现的问题：
  1) 原生库缓存目录按内容长度版本化（`cache/native/<lib>-<bytes>/`）——
     以前升级启动器后仍会加载上一版解压出来的旧 DLL；
  2) `scripts/build.sh` 每次重新交叉编译 Windows DLL（以前只有 DLL 不存在时才编译，
     改了 Rust 核心后 EXE 里还是旧库）。
- 另一个只在「非 Java 宿主」出现的问题：nyquest 后端原本只在 `JNI_OnLoad` 里注册，
  被 Python/C 直接加载时会 panic（`No backend registered`）；现在
  `http::ensure_backend()` 幂等注册，首次 HTTP 调用前自动完成。
- 迁移后 Rust 负责：版本清单/版本 JSON 解析与继承合并、依赖与资源规划、并发分段下载、
  SHA-1 校验、本地版本列表扫描、安装结果（classpath/natives/参数）计算；
  Java 只保留 UI、登录鉴权、Java 运行时探测、模组/整合包 API 与进程管理。

**更智能的 Java 自动选择**（v4.8.0）
- `mc.JavaPlan`：把「版本 JSON 声明 / 加载器规则 / 模组 `depends.java` / 经验库」合成一个
  需求（`required`）+ 建议上限（`maxSuggested`），并给出可读理由；选择时取
  「满足要求的最低主版本」，避免用 Java 21 去跑 1.16.5 的 Forge。
- `mc.JavaMemory`：`~/.forgotten-melody/java-learn.json` 记录每个实例的
  「学到的最低 Java」与「上次成功使用的 Java」；启动崩溃日志里出现
  `UnsupportedClassVersionError … class file version 61.0` 时自动反推需要的 Java 并升级，
  下次启动直接换 Java。重复安装产生的 `-2/-3` 副本共享同一份经验。
- 实测：`1.16.5-forge-*` → 8、`1.19.2-forge-*` → 17、`1.20.1-neoforge-*` → 17、
  `1.21-neoforge-*` → 21；`fabric.mod.json` 的 `">=21 <23"` 取下界 21（不是 23）。

**启动脚本生成**（v4.8.0）
- `mc.LaunchScript` 把 `MinecraftLauncher.prepare()` 的命令固化成 `.bat` / `.sh`：
  Windows 侧 UTF-8 + `chcp 65001` + CRLF + `%` 转义 + 多 Java 候选；
  Unix 侧 LF + POSIX 单引号转义 + 可执行位。
- 类路径超过 7000 字符时生成 pathing jar（`Class-Path` 里用 `file:` URL，
  空格转成 `%20`），`-cp` 只剩一个参数，绕开 Windows 8191 上限。实测
  `java -cp <pathing.jar> Hello` 能正常加载目标类。
- 真机验证：生成的 `.bat` 在 Windows `cmd.exe`（Wine）里跑通
  ——打印「使用 Java: …」并执行 `java -version`，含空格/中文路径参数均正确。

**Windows：部分环境下「下载页面打不开」**（v4.7.0 修复）
- 现象：1366×768 笔记本常见 125%–150% 缩放，逻辑分辨率只有 1093×614 / 911×512；
  而「版本管理 / 下载」的最小尺寸是 960×570、「模组和整合包」880×690，2014 界面更硬编码
  最小 960×540。窗口比可用屏幕大时，`setLocationRelativeTo` 会把下半部分（下载 / 安装按钮、
  2014 的「更新及下载」卡片）推到屏幕外，看起来就是点了没反应 / 打不开。
- 修复：`UiScale.usableScreen()` 用 `GraphicsConfiguration` + `Toolkit.getScreenInsets()`
  算出真正可用区域（扣掉任务栏），`UiScale.fitToScreen(window, minW, minH)` 把尺寸夹进去、
  居中且不越界，屏幕比最小尺寸还小时连最小尺寸一起缩小。全部 14 个对话框 + 主窗口都改用它；
  `RetroFrame` 的尺寸/最小尺寸改为屏幕自适应，`FrostedOverlay` 的卡片放进滚动面板，
  窗口小于卡片时能滚动查看。
- 兜底：`MainFrame` 打开版本/模组/下载工具/设置/账户时统一 `try/catch`，失败会写日志并弹窗
  说明原因（附「把界面缩放改成 100% 再试」的建议），不再静默失败。
- 验证：`scripts/wine-smoke.sh` 用 Wine + 真正的 Windows JRE 在 Xvfb 上以
  100% / 150% / 200% 缩放逐个打开这些页面，断言 `fullyInside=true`。
  修复前 1024×600 屏上 `VersionsDialog` 是 960×612、`ModsDialog` 880×620（都超出高度）；
  修复后分别为 960×592 / 880×592，200% 缩放（512×300 逻辑像素）下也都完整可见。

**其它窗口的毛玻璃**：`ui.GlassDialog` 在对话框打开时截取所属窗口并模糊，
作为对话框背景，卡片做成半透明（`rgba(250,248,244,0.80)`）并留 8px 模糊边框；
设置、版本、账户、模组与整合包、下载、校验、消息、日志、实例设置全部接入。

**「回到 2014」经典界面（可选）**：启动设置底部新增「回到 2014」按钮，切换到一个
1280×720 无边框的 2014 风格主界面（全部用 JDK 8 自带 Swing/Java2D 绘制）：

- 背景图按 cover 方式铺满（`bgskin.jpg`，可用 `retro-background.jpg` 覆盖），
  **背景本身不再加毛玻璃**（只保留与新版一致的压暗渐变，画面保持清晰）；
  按钮/下拉各自使用**直角**亚克力面板（`rgba(255,255,255,0.36)`，悬停 0.48 / 按下 0.59），
  版本下拉与弹出列表都使用**真毛玻璃**（取窗口背景的模糊版本按控件位置裁剪，
  再叠白色玻璃与直角白边）；弹出列表**每一行都是一块玻璃面板**，悬停/选中渐亮，
  展开时有 150ms 淡入 + 轻微下滑过渡；
  右上角叉号（Java2D 绘制，避免字体缺字显示成 □）、左下角红色等宽水印（无侧边栏）；「打开目录」为 **20px 单线条（骨架）字体**，
  1.7px 纯白线 + 深色描边光晕 + 右下投影（亮背景也清晰），占版本行右侧 90px；
- **2014 界面直接使用原版启动器里提取的背景**（`assets/original/bgskin.jpg`，
  720×450，md5 `758f7705b163a00f8f3a3ea6228be1d9`），**不再做对比度/饱和度加工，
  也不再叠加压暗渐变**；新版界面使用同一张原图（带原本的压暗）。
- 右下角「启动游戏」200×90 + 「更新及下载」「设置」两个 120×38 按钮；
  下方版本下拉与「启动游戏」左对齐，宽度 **242px**（= 200 + 12 间距 + 「设置」按钮的 1/4），
  右端正好伸到「设置」按钮 1/4 处；框内**选中的版本名坐在更亮的玻璃亮面**上，
  且**不显示下拉箭头按钮**；打开目录紧接在下拉右侧（90px）并右对齐整块按钮区；
- 进入后会询问「是否留在 2014？」：选「是」则写入 `ui_mode=retro`，以后启动直接进经典界面；
- 「设置」打开**毛玻璃卡片**：原启动设置（目录/Java/内存/下载源/并发/隔离/缩放/CF Key）
  + 账号管理（列表、添加/微软登录、设为当前、删除）+「换新启动器」按钮；
- 「更新及下载」打开同样的毛玻璃卡片：版本管理与下载、模组和整合包、下载工具、打开游戏目录；
- 「启动游戏」与版本选择保留在首页，逻辑委托给现代主界面（兼容性检查、结束进程、日志一致）；
- 切界面时**只对右下角操作区**做过渡动画，且**按两套界面各自的操作区定位**：
  前半段覆盖新版操作区（约 486×144）淡出/右移并染上暖褐「老照片」色调，
  中点交换窗口后叠加层移动到 2014 操作区（332×130），新按钮从左侧淡入、颜色恢复；
  期间有扫光与 `2026 → 2014` 年份文字，背景图完全不动。
- 弹窗时机：动画回调（`ControlTransition` 的完成回调，等价 JavaFX
  `transition.setOnFinished(...)`）触发后才询问「是否以后每次启动都留在 2014？」，
  选「是」写入 `ui_mode=retro`，选「否」仅本次生效、不写配置。

**版本隔离（默认开启「完全隔离」）**：`mc.Isolation` 决定每个版本用哪个目录作为
`--gameDir`，设置页可切换：

| 模式 | 目录 | 说明 |
|---|---|---|
| 完全隔离（默认） | `versions/<id>/` | 存档、配置、模组、资源包、截图全部独立 |
| 模组隔离 | `versions/<id>/` | 同上，但 `saves`/`screenshots` 通过目录联接（Windows `mklink /J` / 其他平台符号链接）指回游戏根目录，存档共享 |
| 关闭隔离 | 游戏根目录 | 与原版启动器一致，所有版本共享 |

整合包 / 加载器+OptiFine 组合版本有显式实例目录，优先级高于隔离模式。启动时会在
运行日志里打印实际使用的游戏目录，并提示该版本的 mods/config/saves 位置；
「模组和整合包」里如果检测到 `.minecraft/mods` 有模组但当前隔离目录为空，也会提示如何切换。

**不修改 `.minecraft` 结构 / 重复安装不覆盖**：
- 非标准内容全部移到启动器数据目录 `~/.forgotten-melody/`：
  整合包与组合版本实例 `instances/`、安装器缓存 `cache/installers/`、
  启动器捕获的游戏日志 `logs/mclauncher-game.log`。`.minecraft` 里只留下
  `versions/`、`libraries/`、`assets/`、`mods/` 这些其他启动器认识的标准目录。
- Forge/NeoForge/OptiFine 安装器需要 `launcher_profiles.json`：只在原本不存在时创建，
  安装结束（含失败）立即删除，不在游戏目录留下启动器生成的文件。
- 安装器进程的工作目录改为缓存目录，`<installer>.jar.log` 不再落到 `.minecraft` 根目录。
- **可以重复安装同一个版本**（含原版），一律自动改名、绝不覆盖：
  - 整合包 / 组合版本：`test-pack-1-0` → `test-pack-1-0-2` → `test-pack-1-0-3`
    （版本目录与实例目录一起检查）；
  - 加载器（Fabric/Quilt/Forge/NeoForge）：复制已有版本目录 + JSON 生成
    `<id>-2`、`<id>-3`（jar 在共享 `libraries/` 里，无需重新下载，约 2 秒）；
  - OptiFine：同样复制为 `<mc>-OptiFine_<ver>-2`；
  - **原版**：写一个继承原版的别名版本（`1.8.9` → `1.8.9-2` → `1.8.9-3`），
    只占几行 JSON，客户端 jar 复用父版本（Java/Rust 两条链路都不会重复下载 10–40 MB），
    每个别名有独立的存档/配置/模组目录。
  解析逻辑（`baseVersion` / `plainVersion`）已能识别 `-2` 这类副本后缀。

**旧版本（1.6–1.12）安装加速**：Java 回退链路的「运行库下载」与「legacy 资源对象」改为
并发（4–16 路）+ 聚合进度，并复用 `BulkDownload` 的镜像→官方回退；legacy 虚拟资源目录
在下载完成后本地复制生成。实测（全部走 Java 链路、无原生库）：
1.6.4（legacy 虚拟索引 1120 个文件）38.6 s、1.7.10 66.1 s、1.8.9 46.8 s。

**旧版 Forge 安装修复**：1.7.10 / 1.8.9 的安装器已从 `maven.minecraftforge.net` 下架
（404），而且这些旧安装器**不支持** `--installClient` 命令行（直接抛
`UnrecognizedOptionException`）。现在的处理：
1. 通过 BMCLAPI `/forge/minecraft/<mc>` 查到 build 号，用 `/forge/download/<build>`
   下载安装器（镜像/官方的 404、超时都不再拖时间）；
2. 读取安装器内 `install_profile.json` 的 `versionInfo` 与内嵌 universal jar，
   **不运行 GUI 安装器**直接写出 `versions/<id>/<id>.json` 并把 jar 放到 maven 路径；
3. 1.13+ 的安装器带 processors，仍走官方 `--installClient` 流程。
实测：1.8.9 + Forge 11.15.1.2318 → `1.8.9-forge1.8.9-11.15.1.2318-1.8.9`（13 s）；
1.7.10 + Forge 10.13.4.1614 → `1.7.10-Forge10.13.4.1614-1.7.10`（4.7 s），
两者 `prepare()` 均生成含 `FMLTweaker` 的启动命令。

**1.7.x 下载卡住修复**：1.7.10 的 `twitch-platform` / `twitch-external-platform` 用
`natives-windows-${arch}` 表示 32/64 位原生库，之前没有替换占位符，会去请求
`...-natives-windows-${arch}.jar`（404）并反复重试，表现为「一直卡在下载」。
现在按运行游戏的 Java 位数替换为 `-64` / `-32`（Java 与 Rust 两条链路都修），
无法解析的占位符会跳过并写日志，而不是无限重试。

**报错分析**：`mc.LogAnalyzer` 把常见日志模式翻译成中文结论 + 建议（Java 版本过低、
内存不足、缺 Fabric API、模组依赖缺失/冲突、Mixin 不兼容、客户端 jar 缺失、原生库缺失、
显卡/OpenGL、JVM 崩溃、端口占用、配置损坏、重复模组、下载失败）。「运行日志」窗口新增
「分析报错」按钮；游戏异常退出时也会自动分析并把结论放进弹窗。

**Linux 缩放（HiDPI）**：Swing 在 Linux 下不会跟随桌面缩放。启动时 `ui.UiScale` 在 AWT
初始化前决定 `sun.java2d.uiScale`：命令行参数 → 设置页 `ui_scale` → 自动探测
（`GDK_SCALE` → `QT_SCALE_FACTOR` → `Xft.dpi`，吸附到 0.25 倍）。设置页新增「界面缩放」
（自动/100%/125%/150%/175%/200%），修改后重启生效。

**Java 深度搜索**：设置页「深度搜索」会递归扫描 `Program Files`、各盘符、`~/.gradle/jdks`、
`~/.sdkman`、`~/.jdks`、`JetBrains Toolbox`、`/opt`、`/usr/local` 等位置（跳过缓存/包管理器目录），
按 `bin/java` 与 JDK 的 `release` 文件识别，实测能发现普通检测漏掉的 `~/tools/jdk17`
（10 秒内完成，带扫描进度）。

**启动与结束游戏**：`MinecraftLauncher.launch()` 返回 `LaunchHandle`，主界面在游戏运行时把
「启动游戏」切换为「结束游戏」，点击确认后先 `destroy()`、3 秒未退出再 `destroyForcibly()`。
游戏异常退出时弹窗显示最近 12 行输出，并写入 `<游戏目录>/logs/mclauncher-game.log`，
便于定位“启动了但没有窗口”一类问题。Windows 上游戏进程优先使用同目录的 `javaw.exe`，
避免额外的控制台窗口。

## 忠实还原说明

在实现白皮书技术栈之外，本仓库同时完成了对原始「忘却的旋律启动器」
（`mclauncher.exe`，易语言/EPL 编写，UPX 3.91 压缩）的逆向与行为级还原：

- 逆向产物详见 `docs/逆向分析报告.md`（语言判定、资源清单、UI 文案偏移、功能流程）。
- 提取的原版资源位于 `assets/original/`（图标、皮肤 `bgskin.jpg`、横幅 `banner.jpg`），
  并已转换为 Java 资源内嵌于 `launcher.jar`。
- 还原要点：原版 INI 配置 `mclauncher.cfg`、版本列表/资源/运行库下载、
  Forge 整合包、分段下载与自更新检查。原版依赖的 Mojang 正版登录
  （authserver.mojang.com）已随 Mojang 账号迁移到微软账号而下线，已移除。
- 原版 `mcsky.net` / `googlecode` / `s3.amazonaws.com` 等端点已失效，
  改用 Mojang 现行官方端点（`piston-meta.mojang.com`、`piston-data.mojang.com`、
  `launcher.mojang.com`、`libraries.minecraft.net`、`launchermeta.mojang.com`）。
- **内置下载源**：新增 `mc.DownloadSource` / `mc.DownloadSources`，内置官方源与
  BMCLAPI 镜像（`bmclapi2.bangbang93.com`），在「设置」中切换；版本清单、版本 JSON、
  客户端 jar、运行库、资源索引、资源对象、Forge 仓库统一按主机名重写到当前源。
- **账号管理**：新增 `auth.Account` / `auth.AccountStore`，支持微软正版账号
  （`MicrosoftAuth` OAuth 设备码：设备码 → 浏览器授权 → Xbox Live/XSTS →
  Minecraft 服务令牌 → 玩家档案）与离线账号（可指定玩家名，UUID 按官方离线
  规则派生）。账号持久化到 `~/.forgotten-melody/accounts.json`（不存密码），
  支持添加/切换/删除；启动时按当前选中账号构造会话。Mojang 正版登录已下线移除；
  错误弹窗会截断超长消息并用可滚动区域显示，避免弹窗过大。
- **微软登录端点选择**：设备码端点必须与客户端 ID 类型匹配。`00000000402b5328`
  是 Microsoft 账号（MSA）应用，只能走 `login.live.com/oauth20_connect.srf`；
  早期版本误发到 `login.microsoftonline.com/consumers/oauth2/v2.0/devicecode`，
  会返回 `AADSTS700016: Application with identifier '...' was not found`，
  这就是「微软账号无法登录」的根因。GUID 形式的自建 Azure AD 应用才走 consumers
  端点（可用 `-Dmclauncher.ms.clientid=<guid>` 覆盖）。轮询令牌时宽容网络超时
  （连续 5 次才判定失败），Xbox Live 的 `RpsTicket` 先试 `d=` 前缀（实测裸值返回
  401），失败再回退裸值。
- **下载源**：在「设置」中切换官方源 / BMCLAPI，持久化到 `download_source`；版本清单、
  版本 JSON、客户端、运行库、资源与加载器元数据统一走当前源，并在失败时回退到另一个
  内置源（原因写入状态栏与运行日志）。
- **窗口尺寸自适应（界面裁切修复）**：此前主窗口固定 `setSize(860, 560)`，而卡片内容
  需要约 950px 高，导致「正版登录 / 离线登录 / 删除账号 / 下载源 / 游戏目录 / 启动游戏」
  整块被裁到可视区之外——表现就是“下载源不填充、登录按钮点了没反应”。现在：
  卡片区包进 `JScrollPane`（窗口再小也能滚动到所有控件）、启动时 `pack()` 后按内容
  与屏幕取合适尺寸（默认 860×737，限制在屏幕 95%×92%）、横幅按最大 700×170 等比缩放。
- **登录对话框**：补「打开授权页」「取消登录」按钮，窗口关闭即中止轮询
  （`MicrosoftAuth.CancelCheck`），并 `toFront()` 置顶，避免对话框跑到主窗口后面
 让人觉得“点了没反应”。
- `NativeBridge` 在 DLL 缺失时自动回退到 `HttpURLConnection` 下载，JAR 可独立运行。

## 构建与打包

前置：JDK 8+、Rust（Windows 需 `x86_64-pc-windows-msvc` 工具链）。Maven 可选；
Launch4j 不用安装 —— `scripts/get-launch4j.sh` 会从 Maven Central 下载到 `build/launch4j/`
（含 Linux/macOS/Windows 各自的 `head/`、`bin/windres`、`w32api/`，因此可以在 Linux 上
交叉生成 Windows EXE）。

**单文件 EXE（推荐，默认产物）**

```bash
./scripts/build.sh          # Rust 核心 → JAR → 单文件 EXE
./scripts/build.sh --no-exe # 只出 JAR 与原生库
```

产物（10.0.0.0-beta.13 起 Java 侧是两个 JAR）：

| 文件 | 说明 |
|---|---|
| `dist/windows/忘却的旋律.exe` | **单文件**：两个 blob（`classes.bin` + `ui-classes.bin`）+ 资源 + `mc_download.dll` + 图标全部内嵌；约 770 KB |
| `dist/linux/launcher-core.jar` | **业务 JAR**：不含任何 Swing/AWT，可单独 `--core-service`（无头服务） |
| `dist/linux/launcher-ui.jar` | **界面 JAR**：只含 `ui.*`，清单 `Class-Path: launcher-core.jar` |
| `dist/linux/launcher.jar` | 两者合并的便捷包（`java -jar launcher.jar` 直接跑） |
| `dist/linux/libmc_download.so.deflate` | Linux 原生库（zlib 预压缩，运行时解到缓存目录） |

编译是**两阶段**的（`scripts/compile-java.sh`：先 core，再以 core 为 classpath 编 ui），
所以「业务反向依赖界面」会在编译期直接失败。详见 `docs/模块拆分.md`。

手动编译也可以：

```bash
# 两个 JAR
./scripts/compile-java.sh build/classes --separate
python3 scripts/packjar.py build/classes-core build/resources-empty dist/launcher-core.jar --blob=core
python3 scripts/packjar.py build/classes-ui   launcher-java/ui/src/main/resources \
        dist/launcher-ui.jar --blob=ui --class-path=launcher-core.jar

# 无界面跑本地服务
java -jar dist/launcher-core.jar --core-service
```

单 EXE 的运行方式：Launch4j 把内嵌 JAR 释放到临时目录后启动，
`NativeCore` 再从 JAR 的 `native/mc_download.dll.deflate` 释放 DLL 到
`%USERPROFILE%\.forgotten-melody\cache\native\` 并 `System.load`，
因此分发时只需要一个 exe，不需要 JAR/DLL 同目录。

**启动脚本生成 / 智能 Java 选择**

启动器内不再内置「自带 JRE」或「GraalVM 原生」两种发行版（体积/性能都不划算）；
需要脱离启动器启动时，用**生成启动脚本**功能：

- 入口：「版本管理 → 生成启动脚本…」（2014 界面在「更新及下载」卡片底部）；
- 命令来自 `MinecraftLauncher.prepare()`，与启动器实际启动**完全一致**
  （继承链合并、natives、authlib-injector、新旧参数都在内）；
- 一次生成两种目标：`.bat`（Windows，UTF-8 + `chcp 65001` + CRLF）与
  `.sh`（Linux/macOS，LF，自动加可执行位），可保存或复制；
- 脚本内写**多个 Java 候选**（生成时选中的 → 同目录 javaw → 启动器自己的 JVM →
  `JAVA_HOME` → `PATH`），换机器也能跑；
- 类路径超过 Windows 8191 字符上限时，自动生成 **pathing jar**
  （只含 `Class-Path` 清单的 jar，`-cp` 只留一个参数）。

Java 自动选择升级为 `mc.JavaPlan` + `mc.JavaMemory`：
1. 版本 JSON 的 `javaVersion.majorVersion`（沿 `inheritsFrom` 链）；
2. 加载器规则：NeoForge 1.20.5+ → 21、1.20.1 → 17；Forge 1.18+ → 17、1.17 → 16、
   LaunchWrapper 时代 → 8；Fabric/Quilt 交给版本 JSON；
3. 模组声明：扫实例 `mods/*.jar` 里 `fabric.mod.json` / `quilt.mod.json` 的
   `depends.java`（`">=17"`、`">=21 <23"`，按下界算）；
4. 经验库 `~/.forgotten-melody/java-learn.json`：上次 `UnsupportedClassVersionError`
   的 class 版本反推需要的主版本（61→17、65→21），以及每个实例「上次成功用过的 Java」；
5. 选择策略：用户显式指定（满足要求时优先）→ 经验库里可用的 → **满足要求的最低主版本**
   （避免用 Java 21 启动 1.16.5 Forge）→ 都没有就取机器上最高的并提示一键下载。

实例设置里新增「重新自动选择」（清空该实例经验），报告区会显示
`Java 需求：需要 Java 17+（版本 JSON 声明 Java 17；加载器要求 Java 17；模组 xxx 要求 Java 17）`。

Windows 上的 PowerShell 构建：

```powershell
.\scripts\build.ps1                # 完整流水线（含单文件 EXE）
.\scripts\build.ps1 -NoExe         # 只出 JAR
```

**动态库单独发布 / C ABI 测试**

```bash
./scripts/test-capi.sh        # 构建 cdylib → 检查导出符号 → Python ctypes 冒烟
MCX_NET=1 ./scripts/test-capi.sh   # 额外联网验证 mcx_manifest
cargo run --release --manifest-path native-rust/Cargo.toml \
    --example mcx_cli -- scan ~/.minecraft
```

**发布前自测**

```bash
./scripts/selftest.sh        # 编译、Java 54 项单测 + Rust 15 项、打包 JAR 校验、离屏渲染
```

**Windows 环境冒烟（无需 Windows 机器）**

```bash
WINDOWS_JRE=/path/to/win-jre ./scripts/wine-smoke.sh 1     # 100%
WINDOWS_JRE=/path/to/win-jre ./scripts/wine-smoke.sh 1.5   # 150% 缩放（1366×768 笔记本常见）
```

`tools/WinProbe` 通过 `Boot` 的打包类加载器反射创建
`MainFrame` / `VersionsDialog` / `DownloadDialog` / `ModsDialog` / `RetroFrame`，
逐个显示后打印尺寸、位置与 `fullyInside`，用于捕捉「窗口跑到屏幕外」这类
只在 Windows 高缩放环境下出现的布局问题。

## 关键实现说明

- **内置下载源重写**：`DownloadSource.rewrite(url)` 按主机名映射（libraries / resources /
  piston-data / piston-meta / launcher / launchermeta / forge），官方源为恒等映射，镜像源替换
  为基础路径并保留 path。BMCLAPI 的 `/version/{id}/json` 会 302 到相对路径，
  `HttpUtil` 已支持相对 Location 解析。
- **微软登录流程**：设备码轮询兼容 `authorization_pending` / `slow_down` 等 pending 状态，
  XSTS 的 `XErr` 映射为中文提示（儿童账户/地区限制等）。
- **Java 8 字节码**：JDK 9+ 下由父 POM 的 `jdk9+` profile 自动追加 `--release 8`，
  产物 class 版本为 52.0，可在 Java 8 与更高版本 JRE 上运行。
- **JNI 隔离**：所有 JNI 细节集中在 `download.NativeBridge`，Rust 工作线程通过
  `JavaVM::attach_current_thread_permanently` 获取线程本地 `JNIEnv`，回调经
  `SwingUtilities.invokeLater` 派发到 EDT，进度按 200ms 节流。
- **分段下载**：先 `Range: bytes=0-0` 探测服务器是否支持分段与总大小；支持则按
  分段数并发下载并直接写入预分配文件的偏移区间，不支持则退化为单段顺序下载
  （探测到的 200 响应体会被读空，避免连接复用出错）；下载开始即回报初始进度、
  完成时回报满进度，保证 UI 进度条可达 100%；完成/取消时清理临时文件。
- **panic = "abort" 与 catch_unwind 的矛盾**（白皮书风险 #4 / 3.5）：
  `panic = "abort"` 下 `catch_unwind` 实际不生效（进程直接终止）。本实现的真正防护是
  「库代码内零 panic」——全程 `match` / `?` 显式错误处理，`unwrap`/`expect` 禁用；
  `catch_unwind` 仅作为 dev 构建（默认 unwind）下的额外兜底保留，并已在 `lib.rs` 注释中说明。
- **版本继承链与运行库校验**：`inheritsFrom` 逐级合并（整合包 → 加载器 → 原版），
  合并后仍保留「直接父版本」用于复用客户端 jar（避免重复下载 10–40 MB）。
  下载结束后逐一校验类路径实文件：缺文件自动重下一次，仍缺则报
  「运行库下载不完整」并引导到「校验/修复」，而不是让 Fabric 抛出
  `NoClassDefFoundError: MixinBootstrap` 这种看不出原因的崩溃。
  0 字节文件一律视为未完成（镜像返回空包时的典型残骸）。
- **体积（实测，v4.6.0）**：单文件 `dist/windows/忘却的旋律.exe` **603350 B（589 KB）**
  （内含 `launcher.exe.jar` + Launch4j 头/图标）；Linux `launcher.jar` 403735 B +
  `libmc_download.so.deflate` 120934 B + `run.sh` 233 B = **524902 B（513 KB）**。手段：
  - `scripts/packjar.py`：除 `Boot` 与 `OptiFineHeadless` 外的全部 class 拼成一条
    Deflate 流（`classes.bin`），避免每个 class 独立压缩常量池；`Boot` 在启动时解包并
    用自定义类加载器加载（约 330 KB → 240 KB）。
  - `cargo build -Z build-std=std,panic_abort`（nightly + rust-src）用 `opt-level=z`
    重编 std：Windows DLL 366 → 307 KB；Linux `.so` 526 → 480 KB。没有 nightly 时
    脚本自动回退稳定版构建。
  - Linux/macOS 追加 `-C force-unwind-tables=no`（MSVC 目标不允许关闭）：去掉
    `.eh_frame`/`.eh_frame_hdr` 约 78 KB，`.so` 480 → 404 KB。
  - `scripts/packjar.py` 支持 **zopfli**（构建机装了 `python3 -m pip install zopfli` 时
    自动启用，否则退回 zlib）：`classes.bin` 与内嵌 DLL 都存成预压缩的 deflate 流
    （`ZIP_STORED`），class 流 362 KB → 351 KB，DLL 136 KB → 131 KB。
  - 图标改为 **PNG 压缩的 ICO**（15 KB → 3.9 KB），窗口图标缩到 64 px（3.3 KB → 2.8 KB）。
  - Linux 发行目录不再放未压缩的 `.so`：`scripts/deflate.py` 生成
    `libmc_download.so.deflate`（221 KB → 121 KB），运行时由 `NativeCore` 解到缓存目录
    再 `System.load`（`loadBesideJar()` 同时支持原样 `.so` 与 `.deflate`，
    `NativeBridge` 也会回退到 `NativeCore` 的加载结果，单 EXE 下分段下载不再退化成纯 Java）。
  - `dist/linux/run.sh` 加 `-Xms16m -Xmx256m -XX:+UseSerialGC`：启动器只做 UI 与调度，
    常驻内存更低（游戏进程内存仍由设置页单独分配）。

- **Rust 核心**（本版新增，Java 仅保留 UI / 登录 / 回退链路）：
  `NativeCore.install(configJson, callback)` 一次调用完成「版本 JSON 链解析 → 运行库与
  资源任务规划 → 并发下载 → SHA-1 / 大小校验 → 返回 classpath、natives、参数」；
  `NativeCore.manifest(...)` 直接返回版本清单。Java 侧 `MinecraftLauncher.prepare()`
  优先走原生核心，原生库缺失或失败时自动回退纯 Java 实现，保证单 JAR 可用。
- **ProGuard 与 JDK 9+**（白皮书风险 #5）：`proguard.pro` 默认用 JDK 8 的
  `rt.jar`/`jce.jar` 作 libraryjars。在 JDK 9+ 上运行 ProGuard 需将 `launcher-java/pom.xml`
  中 `proguard` profile 的 `<libs>` 切换为 jmods（如
  `${java.home}/jmods/java.base.jmod`、`java.desktop.jmod`），或直接使用 JDK 8。
- **一次完成「基础版本 + 加载器」**：`VersionsDialog` 先选目标 Minecraft 版本，再可选
  Fabric / Quilt / Forge / NeoForge；点「下载并安装」后先调用
  `MinecraftLauncher.prepare(...)` 下载客户端、运行库与资源，再调用 `ModLoaders.install(...)`
  安装加载器。已安装版本会立即出现在主界面下拉框中（无需重启）。
- **版本 JSON 落盘**：原生链路（`install.rs`）与 Java 回退链路（`MinecraftLauncher`）
  都会把下载到的版本 JSON 写入 `versions/<id>/<id>.json`，因此下载完成即视为「已安装」，
  Forge/NeoForge 安装器也能找到基础版本。
- **模组加载器安装**：`mc.ModLoaders` 支持 Fabric / Quilt / Forge / NeoForge：
  - Fabric/Quilt 读取官方 Meta 的 profile JSON，写入 `versions/<id>/<id>.json`
    （与官方安装器产物等价），随下载源自动走 BMCLAPI `fabric-meta` 镜像；
  - Forge/NeoForge 下载官方 installer 并执行 `--installClient <游戏目录>`，
    运行前自动补最小 `launcher_profiles.json`（否则安装器报 “run the launcher first”），
    安装器因个别库下载超时失败时自动重试一次；
  - 镜像优先、官方兜底：`getWithFallback` 与 installer 二次下载都会回退官方地址。
- **版本继承参数合并**（`VersionInfo.merge`）：按官方规则子参数在前、父参数补齐，
  只带 jvm 参数的版本（Fabric/Quilt/Forge 1.17+）也会拿到父版本的 `-cp`、
  `${classpath}`、`-Djava.library.path`；同时补齐 `${library_directory}` 令牌。
- **下载失败重试**：`downloadIfNeeded` 对每个文件做「当前源 → 官方源」重试，并按
  `size` 校验落盘大小（防镜像返回截断文件）；资源对象同样镜像/官方各试一次。
- **femtojar**（白皮书风险 #7）：为 PoC，仅做 re-encode。若产物启动失败，
  回退到 `-NoFemtojar` 的仅 ProGuard 版本，体积通常仍在 1 MB 以内。

## 体积预算

| 产物 | 预算 |
| --- | --- |
| Launch4j 启动头 | ~35 KB |
| mc_download.dll（Windows x64） | ~366–450 KB |
| launcher.jar（ProGuard + femtojar） | ~200–350 KB |
| 合计 | 600–850 KB |

当前实测（v4.7.0）：

| 发行形态 | 实测体积 |
| --- | --- |
| 单文件 EXE（内嵌 JAR + DLL） | **780,956 B（763 KB）**** |
| Linux（jar + `.so.deflate` + run.sh） | **721,446 B（705 KB）**** |
两种都在 1 MB 预算内（白皮书硬性目标）。

> 说明：v4.6–v4.7 曾提供「自带 JRE」与「GraalVM 原生」两种发行版，实测体积/构建成本都不划算
> （38 MB / 56 MB 量级、且原生版依赖 GraalVM 的 AWT 支持），v4.8.0 起已移除这两条流水线；
> 需要脱离启动器启动时改用「生成启动脚本」（一个几 KB 的 .bat/.sh）。

Rust release profile 已启用 `opt-level="z"`、`lto=true`、`codegen-units=1`、
`panic="abort"`、`strip=true`。

## 测试清单（对应白皮书 6.2）

### 一条命令跑完全部测试（≈ 30 秒）

```bash
./scripts/test-all.sh              # 日常：单元 + Rust + 打包 + 界面渲染 + 安全沙盘
SKIP_SHOTS=1 ./scripts/test-all.sh # 再省 10 秒（跳过界面截图）
FULL=1 ./scripts/test-all.sh       # 发布前：额外跑联网 / 真实整合包场景
./scripts/safety-test.sh           # 只跑安全沙盘（≈ 6 秒）
SAFETY_ONLY=S10 ./scripts/safety-test.sh   # 只跑单个场景
```

| 步骤 | 内容 | 耗时 |
| --- | --- | --- |
| selftest 1 | `javac --release 8` 编译 100 个类 | ~7 s |
| selftest 2 | `LauncherTest` 190 项单元测试 | ~6 s |
| selftest 3 | Rust `cargo test` 20 项 | ~2 s（已编译时） |
| selftest 4-5 | 打包 JAR + 完整性校验（类定义 / 原生库） | ~3 s |
| selftest 6 | 4 个界面离屏渲染（**并行**） | ~10 s |
| selftest 7 | C ABI / ctypes 冒烟 | ~0.3 s |
| safety | 安全沙盘 S1–S14，98 项校验 | ~6 s |
| **合计** | | **~33 s** |

**为什么以前要 15 分钟**：安全测试里的整合包安装会真的把 300 MB 原版游戏
（客户端 jar + 运行库 + 资源）下下来，而且本地 HTTP 测试服务的线程池不是守护线程，
跑完 JVM 还会挂在那儿 10 分钟不退出。现在：

1. 新增自测专用开关 `-Dmclauncher.selftest.offline=true`
   （`MinecraftLauncher.offlinePrepare()`）：只写版本桩，不下载游戏本体。
   玩家正常启动永远不开，代码里就一个 `Boolean.getBoolean` 判断；
2. 安全测试结尾显式 `System.exit`，不再被非守护线程拖住；
3. 4 个界面渲染程序改成并行启动；
4. 主类编译结果按时间戳复用，安全测试不再重复编译。

> 首次运行（或刚跑过 `build.sh`）Rust 测试要重新编译，会多花 30–60 秒；
> 之后都是秒级。

**没有降低覆盖**：190 + 20 + 98 项断言一条没删，
`FULL=1` 依然能跑联网下载与真实整合包（Zombie Invade 100 Days）的完整链路。


已在本机完成端到端验证：

- [x] `javac --release 8` 编译通过，class major version = 52
- [x] 本地 HTTP 服务器 5 MB 分段下载，字节级一致
- [x] 取消下载：状态流转 CANCELLED、临时文件清理、可重新下载
- [x] 账号管理：正版/离线账号添加、切换、删除、持久化重载、离线 UUID 派生
- [x] 原生下载进度：开始回报 0/总数、完成回报满进度（UI 可达 100%）
- [x] 真实微软账号登录全链路（`tools/LoginTestWindow`）：设备码 → MSA 令牌 →
  XBL → XSTS（uhs）→ Minecraft 令牌 → 玩家档案，得到的令牌可反查 profile
- [x] 真实令牌作为正版账号写入 `accounts.json` 并重载，启动令牌 `userType=msa`
- [x] 主界面版本下拉只扫描本地 `versions/`（含 `<id>.json`），按 `releaseTime` 新→旧排序
- [x] 下载源设置持久化（`download_source=official|bmclapi`）与清单/镜像失败自动回退
- [x] 主界面 945×582 离屏渲染完整（背景、账号卡片、启动区、底部状态栏均无裁切）；
  账户/版本/设置/下载四个对话框渲染与交互正常
- [x] Rust `cargo test` 12 项通过；`cargo build --release` 与
  `cargo xwin build --target x86_64-pc-windows-msvc` 均成功
- [x] 原生核心 E2E：`nativeManifest` 官方/BMCLAPI 均返回 103 个正式版；
  `nativeInstall` 安装 1.8.9（30 项 classpath、2 个原生库、734 个资源对象）后
  成功启动游戏进程
- [x] 忠实还原单元测试 19 项通过（JSON / 旧版 1.8.9 / 新版 1.20.1 / Forge 合并 / 会话序列化）
- [x] `FileDownloader` 原生分段下载 + HTTP 回退（5 MB 字节级一致）
- [x] Mojang 版本清单拉取（103 个 release，1.8.9/1.20.1 可定位）
- [x] 旧式/新版 natives 库分类与解压（lwjgl 2.9.4-nightly / lwjgl-glfw 3.3.1）
- [x] 库规则与参数规则「最后匹配生效」（与官方启动器一致）
- [x] 旧版/新版启动命令构建与令牌替换
- [x] 内置下载源重写（官方恒等 / BMCLAPI 主机映射，含 piston-data、piston-meta、Forge）
- [x] BMCLAPI 镜像端到端可达性（清单 / 版本 JSON / 客户端 / 资源索引 / 运行库 / 资源对象均 200）
- [x] `HttpUtil` 相对重定向解析（BMCLAPI `/version/{id}/json` 302 跳转）
- [x] 微软登录模块编译与常量验证（设备码流程，实机授权需真实账号）
- [x] 移除已下线的 Mojang 正版登录（`AuthService`），登录框统一为微软账号登录
- [x] 错误弹窗超长消息截断 + 可滚动显示（登录/启动失败）
- [x] 版本安装端到端：1.8.9 完整下载（客户端/运行库/原生库/资源）并写出
  `versions/1.8.9/1.8.9.json`，主界面立即列出该版本
- [x] 「基础版本 + 加载器」组合安装端到端：`1.12.2 + Forge 14.23.5.2860`
  （Java 回退链路）先下载基础版本、再运行官方 installer，最终生成
  `1.12.2-forge-14.23.5.2860` 且可构造 23 项启动命令；`scanLocalVersions`
  按新→旧列出加载器版本与基础版本
- [x] Fabric 安装端到端：BMCLAPI `fabric-meta` 拉取 profile → 写入 `versions/`
  → 解析出 `KnotClient` + `inheritsFrom 1.20.1`
- [x] Forge 安装端到端：镜像下载 installer → 运行 `--installClient` → 生成
  `1.20.1-forge-47.4.10`（29 个库，`BootstrapLauncher`），合并后命令含
  `-cp` / `-DlibraryDirectory` / `--launchTarget forgeclient`，无未解析占位符
- [x] 加载器版本列表：Fabric 532 个游戏版本、Quilt 441、Forge 77、NeoForge 11
  （20.2–20.6 / 21.0–21.20，`21.1.264` → `1.21.1`）；不支持的组合给出中文提示
- [x] 「游戏类型」过滤版本下拉框（原版 / Fabric / Quilt / Forge / NeoForge / OptiFine），
  无匹配时回退显示全部并在状态栏提示安装加载器
- [x] Java 自动探测：本机 Java 26/27 去重后正确识别主版本与 64 位；1.12.2 需要 Java 8，
  1.20.1 需要 Java 17，1.20.5+ 需要 Java 21
- [x] 兼容性检查：缺少版本 JSON / 客户端 jar、Java 版本不足、32 位 Java 内存超限、
  1.12.2 使用 Java 26 均给出中文错误/警告
- [x] OptiFine 端到端（`/tmp/combo3` + 1.12.2）：BMCLAPI 列表 → 下载安装器 →
  无界面 `doInstall` → 生成 `versions/1.12.2-OptiFine_HD_U_G5/`（json + jar）→
  `prepare()` 生成 26 项启动命令且继承 1.12.2 参数
- [x] `LaunchHandle` 进程测试：正常退出回调退出码 3、`stop()` 结束 30 秒进程并回调 143；
  读取游戏输出、保留最近 500 行、写入 `logs/mclauncher-game.log`
- [x] 实例级 Java 设置：`[version_java]` 读写、实例设置对话框异步检测与兼容性预览
- [x] 完整性校验：`26.1.1`（4814 文件）通过；`versions/26.1.1` 只有 jar 时识别为
  「版本 JSON 缺失」；`1.12.2` 识别出缺失的 `lwjgl-platform` 占位构件
- [x] 一键修复：`~/.minecraft` 的 `26.1.1` / `26.1.2` 补齐版本 JSON 后复检通过，
  `/tmp/combo3` 的 `1.12.2` 补齐占位构件后复检通过
- [x] 「未完成安装」列表：`scanIncompleteVersions` 列出只有 jar 的目录，主界面提示待修复数量
- [x] 26.x 启动参数：`--clientId` / `--xuid` 正确替换，无残留 `${...}`；
  `os.arch` 规则使 `-Xss1M` 不再出现在 64 位命令中
- [x] 26.1.1 原生链路安装端到端（/tmp/v26）：4814 个文件、34 项启动命令
- [x] Modrinth 搜索/下载：`sodium`（Fabric 1.20.1）搜索 5 条、13 个可用文件、
  下载 971552 B 并解析出 `Sodium 0.5.13+mc1.20.1`；禁用→`.jar.disabled`、启用→恢复、
  删除均成功
- [x] 整合包安装：自建 `.mrpack`（26.1.1 + 1 个模组 + overrides/client-overrides）
  → 生成 `versions/test-pack-1-0/`、下载模组、解压覆盖文件，启动命令
  `--gameDir <instance>`、无残留占位符、兼容性检查通过
- [x] 模组管理对话框：列出模组元数据、启用状态与计数，按钮可用性正确
- [x] 打包 JAR：`Boot.verifyAll()` 定义全部 201 个类、`NativeCore.isAvailable()=true`、
  离屏渲染 945×582 正常、`OptiFineHeadless` 仍可被子进程直接启动
- [x] 体积：Windows 合计 608621 B（594 KB）；Linux 合计 709424 B（693 KB，so 416032 B）
- [x] `.minecraft` 结构不变：Forge 1.12.2 安装后根目录仅有 `versions/libraries/assets`，
  无 `installers/`、无 `launcher_profiles.json`、无安装器日志
- [x] 整合包实例位于 `~/.forgotten-melody/instances/`，游戏日志位于
  `~/.forgotten-melody/logs/mclauncher-game.log`（游戏目录不再生成 `logs/`）
- [x] 重复安装自动改名：同一 `.mrpack` 连续安装 → `test-pack-1-0-2`、`test-pack-1-0-3`
- [x] 重复安装加载器：同一 Forge 版本连装 3 次 → 原版、`…-2`、`…-3`（每次约 2–4 s，
  不覆盖原版本），副本 `prepare()` 生成 26 项命令且 `--version` 为新 ID
- [x] **重复安装原版**：1.8.9 连装两次 → `1.8.9-2`、`1.8.9-3`（只写 98 B 别名 JSON），
  两条链路都复用父版本客户端：`cp0=…/versions/1.8.9/1.8.9.jar`，
  别名目录内只有 `<id>.json` 与 natives，不再重复下载 8.4 MB
- [x] 重复安装 OptiFine：第二次起复制为 `1.12.2-OptiFine_HD_U_G5-2` / `-3`
- [x] 版本隔离：默认 `full` → `versions/1.8.9/`；切到 `version` 后 `saves` 为指向
  `.minecraft/saves` 的符号链接（Windows 用 `mklink /J`）；`off` → 游戏根目录
- [x] 设置页隔离下拉 3 项，保存后写入 `isolation`，模组中心/启动均按新模式解析目录
- [x] 副本 ID 解析：`fabric-loader-0.15.11-1.20.1-2`、`…-forge…-1.8.9-2` 的
  `baseVersion` / `strictJava` 仍正确（1.20.1 → 17、1.8.9 → 8）
- [x] 旧版下载加速（Java 链路、无原生库）：1.6.4（legacy 虚拟索引 1120 文件）38.6 s、
  1.7.10 66.1 s、1.8.9 46.8 s；运行库与资源对象均并发下载
- [x] 旧版 Forge 安装：1.8.9 + 11.15.1.2318（13.4 s）、1.7.10 + 10.13.4.1614（4.7 s），
  BMCLAPI build 入口 + `install_profile.json` 免运行安装器，`prepare()` 均含 `FMLTweaker`
- [x] 1.6.4 legacy 虚拟资源目录生成 1120 个文件，`assets/virtual/legacy` 结构正确
- [x] 多文件并发：4 个模组（10.7 MB）11.1 s 完成、聚合进度到 100%，
  二次运行命中缓存 38 ms；自建 4 文件 `.mrpack` 并行安装成功（5 个文件含 overrides）
- [x] 模组多选安装：结果列表多选 3 项 → 一次并行装好 Fabric API / Sodium / Iris
- [x] 编码兜底：UTF-8/GBK/BOM 三种配置文件均正确读取，GBK 与 UTF-8 游戏输出逐行解码正确
- [x] 字体回退：解析到含中文字形的字体，等宽日志字体可显示中文
- [x] 1.7.10 原生库占位符：`natives-windows-${arch}` → `-64`/`-32`
  （twitch-platform / twitch-external-platform 实测下载 463390 B / 7457619 B，解压 14 个 dll）
- [x] Rust `resolve_arch` 单测（64/32/无占位符三种输入），cargo test 14 项
- [x] 已安装实例依赖补全：只放 JEI 一个 jar → 点「补全依赖」自动补装
  Fabric API + MezzConfig，`unresolved=[]`
- [x] 加载器 + OptiFine 组合安装：Forge 1.12.2 + HD_U_G5 → 生成
  `1.12.2-forge-optifine-HD_U_G5`、实例 `mods/` 含 OptiFine jar、22 项命令、
  `--gameDir` 指向实例、无残留占位符
- [x] 派生版本客户端复用：组合版本/整合包沿 `inheritsFrom` 使用父版本 jar，不再重复下载
- [x] 报错分析：14 类规则命中（Java 版本过低/内存不足/缺 Fabric API/Mixin/缺 jar/OpenGL/
  JVM 崩溃/端口占用…），报告含中文结论 + 建议 + 最可疑一行
- [x] Linux 缩放：`GDK_SCALE=2` → 探测 2.0；设置页 1.5× 写入 `sun.java2d.uiScale` 生效
- [x] 排序 + 分页搜索：`index=downloads` 两页各 5 条且无重复（Fabric API / FerriteCore …）
- [x] 依赖安装：Iris 1.7.6 自动补装 Sodium 0.5.13（1 个 required 依赖）
- [x] 更新检查：把 Iris 降到 1.6.4 后，按 SHA-1 反查识别出
  「Iris Shaders：1.6.4+1.20 → 1.7.6+1.20.1」
- [x] JEI（Fabric 1.20.1）安装自动补齐 **Fabric API + MezzConfig**（依赖来自 jar 内
  `fabric.mod.json`，Modrinth API 并不返回 Fabric API）
- [x] 来源切换：Modrinth 推荐 20 条；切到 CurseForge 且未填 Key 时给出申请提示而非报错崩溃
- [x] 过滤开关：关闭「按当前版本过滤」后搜索 `jei` 返回全站 20 条（含 Quilt/Forge 变体）
- [x] 推荐 + 简介：打开页签自动加载热门推荐；选中 Fabric API 后异步加载简介与 28 个可用文件
- [x] Java 深度搜索：发现普通检测漏掉的 `~/tools/jdk17`（917 ms，扫描 8000+ 目录）
- [x] 整合包格式：Modrinth `.mrpack`、MultiMC（`mmc-pack.json` + `minecraft/mods`）、
  纯压缩包（`mods/`）、CurseForge（`manifest.json` 缺 Key 时给出申请提示）
  四种均按预期识别并安装，实例目录与版本 JSON 正确生成

登录诊断窗口（开发用，不随发行包分发）：

```bash
./scripts/login-test.sh          # 打开窗口，点「开始微软登录」
./scripts/login-test.sh --auto   # 打开即申请验证码
```

窗口会逐步输出 `device-code / msa-token / xbl / xsts / mc-login / profile` 每一步的
结果，失败时停在出错的那一步；成功后把会话写入
`~/.forgotten-melody/login-test.json`（权限 600），便于用真实账号验证启动流程。

## 附加界面模块（可选）

除了内置 Swing 界面，仓库还带两个**单独发行**的界面模块。它们只依赖
`launcher-core.jar` 的公开 API，不引用 Swing/AWT，也不进 `launcher-ui.jar`：

| 模块 | 形态 | 运行 |
| --- | --- | --- |
| `ui-modules/rtml-tui` | 终端 TUI（启动/版本/内容/账号/设置/日志，可安装、校验、修复、搜索模组） | `java -jar launcher-core.jar --ui-module rtml-tui.jar` |
| `ui-modules/voxel-web` | 本地网页（JDK HttpServer + HTML/CSS/JS，功能与 Swing 主界面对齐） | `java -jar launcher-core.jar --ui-module voxel-web.jar` |

模块 JAR 只含界面代码；业务类由 `Boot` 从 `launcher-core.jar` 的 `classes.bin`
提供，因此部署时必须带上 core（不需要 `launcher-ui.jar`）。两个模块的功能都走
core 里的 `com.forgottenmelody.api` 无头门面（`Facade` / `FacadeInstall` /
`FacadeContent` / `Task`），所以**不启动 Swing 也能完成完整操作**。

构建：`./scripts/build-modules.sh`，产物在 `dist/modules/`；完整
`./scripts/build.sh` 也会自动构建。`--ui-module` 之后的参数原样传给模块
（如 `--theme dracula`、`--port 9000 --no-open`）。

模块的 `import com.forgottenmelody.ui.*` 会在编译期失败；ProGuard 的
「独立界面模块 ABI」keep 规则保证混淆后的 core 仍能被模块按原名调用。
详细说明见 [`docs/附加界面模块.md`](docs/附加界面模块.md)。

## 开源协议建议

本项目的 Java 代码与 Rust 代码均为独立实现，只调用 Minecraft 官方公开接口、
Fabric/Quilt 的公开 Meta JSON、Forge/NeoForge 的官方安装器，**没有复制任何第三方
启动器源码**，因此不必继承 HMCL（GPLv3）等项目的传染性许可。

推荐组合：

| 部分 | 建议协议 | 原因 |
| --- | --- | --- |
| 源码（Java + Rust） | **Apache-2.0**（或 MIT） | 含专利授权、对商业整合友好；MIT 更短更宽松 |
| 原启动器素材（`assets/original/*`、`bgskin.jpg`、`banner.jpg`、图标） | **不随代码授权 / All rights reserved** | 素材版权属于原作者，重制版只是复用，不能替原作者再授权 |
| 文档（`docs/`、README） | CC BY 4.0 | 便于转载与修改 |

注意：

- 若确实“抄”了 HMCL/PCL2 等 GPLv3 代码，则整体必须改为 **GPLv3**；本项目当前实现
  无需如此，建议保持宽松协议以便二次分发。
- Minecraft 客户端与资源不随本项目分发，使用者须遵守 Minecraft EULA；
  发行包内只有启动器本体，不含游戏文件。
- 若要发布到 GitHub，建议 `LICENSE` 用 Apache-2.0 全文，并在 README 顶部标注
  素材归属与「非官方、与 Mojang/Microsoft 无关」声明。
- `ui-modules/rtml-tui` 参考了 GPL-3.0 的 RTML，按要求**该模块整体按 GPL-3.0**
  分发（见模块内 `COPYING` / `NOTICE.md`）；`ui-modules/voxel-web` 的样式来自
  MIT 的 Voxel Launcher，保留其 `LICENSE`。这两个模块的许可不改变主项目的
  宽松协议，除非把模块与主程序合并成单一作品再分发。

待 Windows 真机完成：

- [ ] 纯净 Java 8 JRE 启动
- [ ] Java 11/17/21 JRE 启动
- [ ] ProGuard 后完整下载流程（native 方法名与回调保留）
- [ ] femtojar 产物黑盒测试
- [ ] Launch4j 生成 EXE + DLL 同目录加载
