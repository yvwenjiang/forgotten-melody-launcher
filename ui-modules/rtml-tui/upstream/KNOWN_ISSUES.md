# RTML 1.0.0 已知问题与复现记录

本文记录 2026-08-09 对 RTML 1.0.0 进行 CLI 手工测试及 TUI 代码路径核验时确认的运行时问题。所有问题均可在当前 `feat/cli-features` 分支复现或由共享调用链确认。

## 概览

| 编号 | 问题 | 影响范围 | 优先级 | 状态 |
| --- | --- | --- | --- | --- |
| RTML-BUG-001 | 全局内存默认值未应用到启动参数 | CLI、TUI | 高 | 已确认，待修复 |
| RTML-BUG-002 | Modrinth 下载未按实例版本和加载器过滤 | TUI | 高 | 已确认，待修复 |
| RTML-BUG-003 | 镜像下载失败后不会回退到官方源 | CLI、TUI | 高 | 已确认，待修复 |
| RTML-BUG-004 | Terracotta 运行后遗留临时目录 | TUI 联机 | 中 | 已确认，待修复 |

## RTML-BUG-001：全局内存默认值未应用到启动参数

### 影响

新实例没有实例级内存配置时，TUI 会显示全局默认内存，但 Java 启动参数仍使用硬编码的 `512M` 和 `2G`。这会导致界面显示与实际行为不一致，也会使用户配置的全局默认值失效。

### 复现步骤

1. 在全局 `config.toml` 中设置：

   ```toml
   [defaults]
   memory_min = "1G"
   memory_max = "4G"
   ```

2. 新建实例，不为实例单独设置 `memory_min` 或 `memory_max`。
3. 在 TUI 中查看实例信息，内存显示为 `1G - 4G`。
4. 启动实例并检查 Java 启动参数。

### 实际结果

Java 仍收到：

```text
-Xms512M -Xmx2G
```

### 预期结果

实例没有覆盖值时，应使用全局默认值：

```text
-Xms1G -Xmx4G
```

实例级配置应继续拥有更高优先级。

### 原因定位

- [`src/instance/manager.rs`](src/instance/manager.rs) 创建实例时将 `memory_min` 和 `memory_max` 保存为 `None`。
- [`src/tui/widgets/settings.rs`](src/tui/widgets/settings.rs) 在显示时使用 `SETTINGS.defaults` 兜底。
- [`src/instance/launch/mod.rs`](src/instance/launch/mod.rs) 构建启动参数时没有读取 `SETTINGS.defaults`，而是对 `None` 使用硬编码值。

### 建议修复与验收

在构建启动参数前统一计算有效配置，优先级为“实例配置 > 全局默认值”。至少增加以下回归测试：

- 实例内存字段为空时，启动参数采用全局默认值。
- 实例设置覆盖值时，启动参数采用实例值。
- TUI 显示值与最终 `LaunchInvocation` 中的内存参数一致。

### 临时规避

在每个实例的 `instance.json` 中显式设置 `memory_min` 和 `memory_max`。

## RTML-BUG-002：Modrinth 下载未按实例版本和加载器过滤

### 影响

TUI 的 Modrinth 搜索和版本请求没有使用当前实例的 Minecraft 版本及加载器。默认选中 API 返回的第一个版本，用户连续确认时可能安装完全不兼容的 Mod 文件。

### 复现步骤

1. 创建并选中 Fabric 1.20.1 实例。
2. 在 TUI 中打开 Modrinth 下载界面。
3. 搜索 Sodium。
4. 不移动默认选项，依次确认项目、版本和安装。

### 实际结果

测试时默认安装了以下版本：

```text
Sodium 0.8.14-beta.2 for NeoForge 1.21.11
```

下载文件为 NeoForge 1.21.11 包，与 Fabric 1.20.1 实例不兼容。

界面会展示版本和加载器信息，但不会过滤、禁用不兼容版本或显示明确警告。

### 预期结果

- 搜索和版本请求使用当前实例的 `game_version` 与 `loader`。
- 默认选项必须兼容当前实例。
- 安装前再次验证兼容性。
- 没有兼容版本时显示明确错误。

### 原因定位

- [`src/tui/widgets/popups/mod_download/state.rs`](src/tui/widgets/popups/mod_download/state.rs) 调用 `search_mods` 和 `get_mod_versions` 时均传入 `None, None`，随后默认选择索引 `0`。
- [`src/tui/widgets/popups/mod_download/render.rs`](src/tui/widgets/popups/mod_download/render.rs) 收到实例版本但没有用于过滤或警告；实例加载器没有传入这一层。
- [`src/tui/event.rs`](src/tui/event.rs) 下载前没有执行兼容性复核。

### 建议修复与验收

将当前实例版本和加载器传入搜索及版本 API，并在确认下载时执行最后一道校验。至少增加以下回归测试：

- Fabric 1.20.1 实例只列出同时支持 Fabric 与 1.20.1 的版本。
- 不兼容版本不能进入下载流程。
- 没有兼容版本时不会回退到项目的最新任意版本。

### 临时规避

安装前手动核对版本列表中显示的 Minecraft 版本和加载器，不要直接确认默认选项。

## RTML-BUG-003：镜像下载失败后不会回退到官方源

### 影响

下载源设置为镜像时，连接失败、超时、响应体异常或服务器错误只会触发对同一镜像地址的重试。即使 Mojang 官方源可用，实例创建仍会失败。CLI 与 TUI 共用实例创建链路，因此均受影响。

### 复现步骤

1. 在全局 `config.toml` 中设置：

   ```toml
   [general]
   download_source = "mirror"
   ```

2. 在 BMCLAPI 无法连接或返回异常响应的网络环境下创建实例。
3. 观察重试目标和最终结果。
4. 将下载源改为 `official` 后再次创建同一实例。

### 实际结果

RTML 多次重试同一个 BMCLAPI 地址后结束创建流程，不会自动切换到 Mojang 官方源。改为官方源后，同一实例可以正常创建。

实例创建失败时，半成品实例目录能够被清理；本问题仅针对缺少跨源回退。

### 预期结果

当前镜像达到重试上限后，应按照来源优先级切换到官方源并继续创建。只有所有来源均失败时才返回最终错误。

### 原因定位

- [`src/tui/event.rs`](src/tui/event.rs) 与 CLI 都调用 [`src/instance/manager.rs`](src/instance/manager.rs) 中的 `InstanceManager::create`。
- [`src/net/mojang.rs`](src/net/mojang.rs) 的 manifest、版本元数据和普通文件下载仅使用当前来源。
- [`src/net/mod.rs`](src/net/mod.rs) 的 `download_file` 只转换一次 URL，后续重试仍使用同一来源。
- [`src/net/download/queue.rs`](src/net/download/queue.rs) 已有逐来源回退能力，但实例创建链路没有使用这套逻辑。

### 建议修复与验收

让实例创建的 manifest、版本元数据、客户端、库和资产统一使用可回退的下载策略。至少增加以下回归测试：

- 镜像连接失败时自动请求官方源。
- 镜像返回无法解析的响应体时自动请求官方源。
- 镜像成功时不产生多余的官方请求。
- 所有来源失败时保留清晰的聚合错误信息。

### 临时规避

将 `general.download_source` 设置为 `official`，重启 RTML 后重新创建实例。

## RTML-BUG-004：Terracotta 运行后遗留临时目录

### 影响

Terracotta 每次启动都会在系统临时目录中创建新的 `rtml-terracotta-*` 目录。正常断开、退出、启动超时或错误后，这些目录仍然存在，重复使用联机功能会不断积累垃圾文件。

Terracotta 子进程通常能够停止；问题集中在临时目录没有被清理。

### 复现步骤

1. 打开 TUI 的 Terracotta 联机功能，启动主机或加入房间。
2. 断开连接、退出 TUI，或让启动过程超时/报错。
3. 在 Linux 上执行：

   ```bash
   find /tmp -maxdepth 1 -type d -name 'rtml-terracotta-*'
   ```

### 实际结果

本次运行创建的临时目录仍然存在。多次运行后会出现多个残留目录。

### 预期结果

- 正常断开和退出时删除本次创建的临时目录。
- 启动失败或超时时也执行清理。
- 清理失败时记录警告，但不阻塞主要退出流程。

### 原因定位

- [`src/online/manager.rs`](src/online/manager.rs) 中的 `TerracottaManager::start` 创建临时目录后，只将路径保存在局部变量中。
- `TerracottaManager::kill` 与 `Drop` 只处理子进程、端口和状态，没有删除目录。
- [`src/tui/online.rs`](src/tui/online.rs) 的断开流程调用 `kill`，因此同样无法清理目录。

### 建议修复与验收

将临时目录路径保存在 `TerracottaManager` 中，并为启动失败、主动断开及 `Drop` 提供幂等清理。至少增加以下回归测试：

- 成功启动并断开后目录被删除。
- 启动失败或超时后目录被删除。
- 重复调用清理不会报错。
- 已被外部删除的目录不会导致退出失败。

## 验证说明

- RTML-BUG-001 已通过捕获 Java 启动参数复现；实例级内存覆盖值可正常生效。
- RTML-BUG-002 已通过 Modrinth 实际返回结果确认；带 `game_version=1.20.1` 和 `loader=fabric` 的过滤请求会返回正确的 Fabric 版本。
- RTML-BUG-003 已观察到镜像路径重复失败，而切换官方源后创建成功。
- RTML-BUG-004 已观察到 `/tmp/rtml-terracotta-*` 目录在错误和退出后残留，并由共享清理路径确认。

修复任一问题后，应同时运行自动化测试，并按对应章节的验收项执行最小手工回归。
