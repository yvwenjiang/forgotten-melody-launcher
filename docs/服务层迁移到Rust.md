# 服务层迁移到 Rust

这份文档说明「哪些业务逻辑在 Rust、哪些还在 Java、为什么」，以及迁移到一半时
两套实现如何共存而不打架。

参考对象：[objz/rmcl](https://github.com/objz/rmcl)（一个全 Rust 的 Minecraft TUI
启动器，GPL-3.0）。**只看结构，没有复制代码**——我们的许可证是 LGPL-3.0，
本项目与它没有代码血缘，具体说明见本文最后一节。

## 1. 分层

```
┌──────────────────────────────────────────────────────────────┐
│ 界面层（可以整个换掉）                                       │
│   launcher-ui.jar（Swing） / rtml-tui / voxel-web / 你自己的 │
└───────────────────────────┬──────────────────────────────────┘
                            │ Facade（Java 接口，插件 ABI 也在这层）
┌───────────────────────────▼──────────────────────────────────┐
│ 业务层 launcher-core.jar（Java）                             │
│   · 编排：任务队列、配置、账号、插件、日志分析                │
│   · 门面：api/Facade*                                        │
│   · 回退实现：没有原生库时仍能完成全部功能                    │
└───────────────────────────┬──────────────────────────────────┘
                            │ JNI（NativeCore）/ C ABI（mcx_*）
┌───────────────────────────▼──────────────────────────────────┐
│ 服务层 libmc_download.so / mc_download.dll（Rust）           │
│   net      HTTP 客户端、镜像回退、重试                        │
│   version  版本 JSON 解析、inheritsFrom 合并、规则求值        │
│   install  安装计划、并发下载、SHA-1 校验                     │
│   versions 本地实例扫描（并行 + 缓存）                        │
│   content  模组/资源包/光影/整合包的搜索与文件列表  ← 本次新增 │
└──────────────────────────────────────────────────────────────┘
```

要点：**服务层不认识界面，界面层不认识字节**。Rust 只产出「数据 + 文件」，
Java 只负责「决定做什么」和「画出来」。

## 2. 现状盘点

| 能力 | 实现位置 | 说明 |
| --- | --- | --- |
| 版本清单获取 | Rust | `install::manifest` |
| 版本安装（库、资源、natives、校验） | Rust | `install::install` |
| 多文件批量下载 | Rust | `install::download_batch` |
| 单文件分段多连接下载 | Rust | `downloader` |
| SHA-1 校验 | Rust | `sha1` |
| 本地实例扫描 | Rust | `versions::scan`（Java 侧 `InstanceScanner` 只在无原生库时兜底） |
| **内容搜索 / 文件列表** | Rust | `content::{search,versions,project,version,version_by_hash,projects}` |
| **加载器版本目录** | Rust | `loaders::versions`（Fabric/Quilt meta、Forge promotions、NeoForge maven） |
| **游戏版本标签** | Rust | `content::game_versions`（仅正式版） |
| 启动命令构造、natives 解压 | Java | 见 §4，为什么先不动 |
| 加载器**安装编排**（下载安装器、起子进程、写 profile） | Java | 见 §4 |
| 整合包安装编排 | Java | 见 §4 |
| 账号（微软 / 外置登录） | Java | 见 §4 |
| 配置持久化 | Java | 见 §4 |
| 日志分析与崩溃诊断 | Java | 纯文本规则，无 IO 热点 |
| 插件系统、JSON-RPC 服务 | Java | 见 §4 |

## 3. 本次迁移：内容服务

### 为什么先搬它

`mc/Modrinth.java`（1002 行）+ `mc/CurseForge.java`（1064 行）里绝大部分是
「拼 URL → 取 JSON → 归一化成固定字段」。它有三个特点：

1. 没有任何界面/JVM 语义，搬过去不会牵扯 AWT、线程模型、类加载器；
2. 与下载核心共用同一套 HTTP 客户端（镜像回退、重试、UA），少一份重复实现；
3. 输出字段可以做到与 Java 完全一致，界面一行不用改。

### 接口约定

Rust 导出两个函数（JNI 走 `NativeCore`，非 Java 调用者走 C ABI）：

```c
char *mcx_content_search(const char *request_json);   // 返回项目数组
char *mcx_content_versions(const char *request_json); // 返回文件数组
```

请求字段：

| 字段 | 说明 |
| --- | --- |
| `source` | `modrinth` / `curseforge` |
| `kind` | `mod` / `resourcepack` / `shader` / `modpack` |
| `query` `loader` `mc` `sort` `offset` `limit` | 与 Java 的 `body` 同名同义 |
| `curseforgeKey` `curseforgeBase` | 仅 CurseForge 用；Key 走 `x-api-key` 头 |

返回字段（对界面可见，改动要同时改 Java/前端）：

```
project: id slug title description author downloads iconUrl projectType source cfId
version: id name versionNumber gameVersions loaders fileName size versionType
         source cfId cfFileId fileUrl
```

两条容易踩的细节：

- `gameVersions` / `loaders` 是**空格分隔的字符串**，不是数组。TUI 直接把它们
  拼进列表行，数组会打印成 `[1.20.1]`。
- 数字必须是**整数**。Rust 侧 JSON 本来就输出整数，但 Java 的 JSON 解析器会把
  数字读成 `Double`，界面就会显示 `2.59174712E8`。所以 `FacadeContent` 里有一层
  `integralize()` 把整数值的 `Double` 换回 `Long`，与 Java 实现保持一致。

### 两套实现怎么共存

`FacadeContent` 的调用顺序是：

```
Rust（NativeCore.contentSearch）
   ├─ 原生库没加载         → null
   ├─ 旧版库没有该符号      → JNI 抛 UnsatisfiedLinkError（LinkageError）→ null
   ├─ Rust 返回 {"ok":false} → 解析不出数组 → null
   └─ 正常                  → 结果列表
        ↓ null
   Java 实现（Modrinth.java / CurseForge.java）
```

所以：**没有原生库的机器功能完全不变**，只是回到慢一点的 Java HTTP 路径。
这条回退路径有测试守着（`tools/ContentServiceTest.java`）。

### 实测

| 操作 | Java 实现 | Rust 实现 |
| --- | --- | --- |
| Modrinth 搜索 3 项 | ~1.9 s | **0.8 s** |
| 某个项目 171 个文件列表 | 受 JVM HTTP 超时影响，偶发失败 | **1.0–2.1 s** |

同一份结果，字段值逐项一致（下载量、文件大小都是整数 `Long`）。

## 3.5 第二轮：把「拼 URL + 解析」整个搬空

第二轮把剩下三块纯数据变换搬完了：

| 原来的 Java | 现在 |
| --- | --- |
| `Modrinth.searchType/versions/allVersions/project/version/versionByHash/projectsByIds/gameVersions`（约 500 行 HTTP + 解析） | 全部转调 `NativeCore.*`，Java 只剩「组请求 → JSON → 对象」的映射 |
| `CurseForge.searchViaProxy/files`（约 200 行） | 转调原生层；镜像→官方回退链现在只有一处实现 |
| `ModLoaders` 的版本目录抓取（Fabric/Quilt meta、Forge promotions、NeoForge maven XML） | `native-rust/src/loaders.rs` |
| `FacadeContent` 的「先 Rust 再 Java」双路径 | 删掉——同一次请求打两遍没意义；现在只有一条路 |

搬完之后的 Java 侧结构：

```
mc/Modrinth.java       数据类 + 依赖解析 + 安装（无网络代码）
mc/CurseForge.java     文件解析缓存 + API Key 管理 + 下载（搜索/列表已走原生层）
mc/ModLoaders.java     安装编排（版本目录已走原生层）
api/FacadeContent.java 纯映射（无请求构造）
```

### 这次迁移**没有**让体积变小——数据在这

必须说实话：把 HTTP + JSON 代码搬到 Rust，**总字节数反而涨了**。

| 产物 | 迁移前 | 迁移后 | 变化 |
| --- | --- | --- | --- |
| `launcher-core.jar` | 332 357 B | **328 811 B** | −3 546 B |
| `launcher-ui.jar` | 265 284 B | 265 175 B | −109 B |
| Linux `.so`（deflate 后） | 196 034 B | **205 457 B** | +9 423 B |
| Windows `.dll` | 411 136 B | **434 688 B** | +23 552 B |
| 单文件 EXE | 855 067 B | **860 736 B** | +5 669 B |

原因是三件事叠在一起：

1. **Java 字节码极其紧凑**。同样的「拼 URL、走几个字段、拼字符串」逻辑，编译成 JVM
   字节码比 Rust 单态化后的机器码小得多（Rust 会为每个泛型实例展开一份，还有
   `Result`/`Option` 的错误路径代码）。
2. **Rust 的 HTTP/TLS 栈已经付过钱了**。nyquest + TLS 本来就在下载核心里；新增的
   解析代码只是往这份二进制上加，不会"复用"出空间。
3. **NeoForge 的 maven XML 解析**在 Java 里是两行正则，在 Rust 里要手写扫描器——
   这部分纯属新增。

结论：**迁移的价值在「一处实现、可被非 Java 调用者复用、与下载共用镜像回退」，
不在体积**。要真正压体积，方向是另一套（见 §9）。

## 4. 还没有搬的，以及为什么

不是所有代码都值得搬到 Rust。判断标准是「搬过去是否减少总复杂度」。

| 模块 | 决定 | 理由 |
| --- | --- | --- |
| 启动命令构造 | 暂留 Java | 要读账号 token、插件注入的 JVM 参数、实例级覆盖项，这些状态都在 Java 侧；搬过去等于把状态机拆成两半，跨语言来回传参，反而更难维护 |
| 加载器安装 | 暂留 Java | Forge/NeoForge 的安装器是外部 jar，要起子进程并按输出判断成功；Rust 侧没有 JVM 生命周期管理能力，强搬会引入「谁负责杀子进程」的问题 |
| 整合包安装 | 暂留 Java | 它只是「解析清单 → 逐个调用已有的下载/安装能力」，属于编排而不是计算；搬过去只是把 Java 的循环写成 Rust 的循环 |
| 账号登录 | 暂留 Java | 微软设备码流程要与界面交互（显示代码、轮询），且 token 存储要与配置同生命周期 |
| 配置持久化 | 暂留 Java | 配置被插件、界面、core 三处共享，放在 JVM 侧只有一份真源；两个进程各写一份文件迟早会打架 |
| 插件系统 / JSON-RPC | 暂留 Java | 插件本身就是 Java/Script 生态，搬走等于放弃插件 |

一句话：**搬「纯数据变换」，不搬「状态与生命周期」。**

## 5. 参考 rmcl 的地方

只借鉴了三点结构上的做法，没有复制任何代码：

1. **按职责分模块而不是按技术分层**：它的 `instance` / `launch_profile` /
   `net` / `storage` 是按"启动器要干什么"切的；我们据此把 Rust 侧从单一
   `downloader` 拆成 `net` / `version` / `install` / `versions` / `content`。
   如果你打开两个项目的目录会发现名字像，但函数与数据结构没有对应关系。
2. **服务层不依赖界面**：它的 TUI 是纯消费方；我们的 `Facade` 是唯一出口，
   所以 TUI 与网页可以各自实现而不碰业务。
3. **错误一律转成数据**（返回结构化 JSON/错误值，不 panic、不抛异常穿过边界）。

许可证提醒：rmcl 是 **GPL-3.0**，本项目是 **LGPL-3.0**。**不能**把它的代码搬进来，
否则整个项目会被传染成 GPL。这份文档存在的意义之一就是把"参考"和"复制"的
界线写清楚：我们参考的是**目录与职责划分**，实现是自己写的。

## 6. 怎么验证

```bash
# Rust 单测（离线，8 项：字段归一化、主文件选择、classId、token 匹配…）
cd native-rust && cargo test --release content

# Java 侧契约 + 一致性（离线 8 项契约，SAFETY_ONLINE=1 再比对 11 项）
./scripts/plugin-test.sh                       # 含 ContentServiceTest
SAFETY_ONLINE=1 ./scripts/plugin-test.sh       # 额外验证联网一致性

# 直接从 C 调用（不经 JVM）
python3 - <<'PY'
import ctypes, json
lib = ctypes.CDLL('native-rust/target/release/libmc_download.so')
lib.mcx_content_search.restype = ctypes.c_void_p
lib.mcx_free.argtypes = [ctypes.c_void_p]
ptr = lib.mcx_content_search(json.dumps(
    {"source": "modrinth", "kind": "mod", "query": "sodium", "limit": 2}).encode())
print(ctypes.string_at(ptr).decode()[:200])
lib.mcx_free(ptr)
PY
```

## 7. 已知限制

- **Windows ARM64 的原生库只导出 JNI 符号，不导出 C ABI（`mcx_*`）。**
  llvm-mingw 链接 PE 时，导出表来自 rustc 生成的 `.def`，其中只包含 JNI 入口；
  `#[no_mangle] pub extern "C"` 的 C 接口在 `--gc-sections` 下被丢弃。
  试过 `--export-all-symbols`：能导出，但产物从 436 KB 涨到 **2.8 MB**（把
  Rust 全部符号都导出了），不可接受。
  Java 侧（JNI）不受影响；用 C 直接调 ARM64 版的程序目前缺失这几个入口。
  Linux x86_64/aarch64 与 Windows x86_64 的 C ABI 正常。

## 8. 下一步（按收益排序）

1. **加载器清单解析**（Fabric/Quilt 的 meta API、NeoForge 的 maven-metadata）
   → Rust。纯 JSON 变换，收益明确，风险低。
2. **启动计划**（版本 JSON → 类路径 + 参数占位符替换）→ Rust，但**只做纯函数**
   部分：输入是一份完整配置 JSON，输出参数数组，不碰 token 与子进程。
3. **整合包清单解析**（`.mrpack` / CurseForge manifest）→ Rust，安装编排留在 Java。
4. 保持「先 Rust 后 Java 回退」的调用顺序不变，每一步都要有对应的契约测试。

## 9. 各平台产物体积为什么差这么多

常被问到的第一个问题。先给结论：**差的不是"我们的代码"，是 TLS/HTTP 栈放在哪。**

| 产物 | 大小 | 依赖 | 说明 |
| --- | --- | --- | --- |
| `windows-x86_64.dll` | 434 688 B | 无（`ldd` 不适用） | HTTPS 走系统 **WinHTTP/Schannel**，不打包 TLS |
| `linux-x86_64.so` | 447 984 B | **动态** `libcurl` + `libssl` | HTTPS 走系统 libcurl；`.so` 只有自己的代码 |
| `linux-aarch64.so` | 495 616 B | **静态**（`ldd` 显示"不是动态可执行文件"） | 交叉编译时把 curl/openssl 静态链进来了 |
| `windows-aarch64.dll` | 456 704 B | 无 | 同样是 WinHTTP |

所以"Windows 比 Linux 小 13 KB / Linux aarch64 比 Windows 大 61 KB"，本质上是：

- **Windows 两版都不带 TLS**（用系统的 WinHTTP），所以体积基本等于纯 Rust 代码；
- **Linux x86_64 也不带**，但它要 `dlopen` 系统的 `libcurl.so.4`，所以启动依赖系统里有没有；
- **Linux aarch64 带**，因为交叉工具链里没有可用的目标平台 libcurl，于是静态链了一份。

三者的真实运行时足迹其实差不多（系统 libcurl+libssl 约 4 MB，只是被 OS 共享）。
**体积差不是"优化程度不同"，是"把库算在谁头上"的差别。**

配套的两条实践：

1. `build-native.sh` 对 Windows 的两种构建方式（现成 MSVC 产物 / nightly
   `build-std`）**按实际字节数择优**——但前提是"现成产物"必须比源码新。
   我们踩过一次：旧的 315 392 B 产物比新编的 434 688 B 小，于是新导出符号全丢了。
   现在改成"优先现场编译，编不出来才复用"。
2. 想要"到老机器上也能跑"的自包含构建，就用静态链接那份（+10% 体积，
   但不依赖系统 OpenSSL 版本）。这条写在 `docs/网络安全.md` §8。

## 10. 如果目标真的是体积（放在最后，因为它和「继续迁移」相反）

按实测收益排序（都做过或量过）：

| 手段 | 实测收益 | 代价 |
| --- | --- | --- |
| 删掉 Java 侧的**回退实现**（内容/目录已删） | 每个模块 3–10 KB | 没有原生库就少一块功能 |
| ProGuard `-optimize`（3 轮） | 8.7 KB | 构建时间翻倍，且已否决 |
| zopfli 迭代次数 15 → 40 | 186 B | 构建时间翻倍 |
| 合并 blob 单流 | 300 B | 分包边界消失，否决 |
| **不迁移**新的 HTTP 解析代码 | 0（不涨） | — |
| 用 Swing 之外的最小界面 | 200–300 KB | 改写界面 |

也就是说：**继续把服务代码搬进 Rust，体积只会更大**。真正能省的是
（a）删回退实现、（b）界面瘦身。这两件事都比迁移更"伤"，需要单独决策。
