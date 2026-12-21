# 报错分析、自动修复与本地 AI 接口

本文说明三件事：启动器如何**自动修掉已知的启动错误**、如何**分析游戏报错**，
以及如何把**本地大模型**接到分析结果上（不外传任何日志）。

---

## 1. 一次真实的排查（建议先读这段）

用户给的日志包是 Forge 1.7.10 + Java 8u511。日志里最扎眼的异常是：

```
java.lang.Error: FMLSecurityManager$ExitTrappedException
```

如果照着这条去查，会走向「重新装 Forge」「换 Java」——都是错的。
真正的根因在里面一层 `Caused by`：

```
Caused by: joptsimple.MissingRequiredOptionException:
    Missing required option(s) ['userProperties']
```

Forge 的启动器用 `jopt-simple` 解析参数，缺 `--userProperties` 就直接退出；
`FMLSecurityManager` 捕获到这次退出，再抛一个 `ExitTrappedException`。
**它是后果，不是原因。**

启动器现在会：

1. 启动时发现缺少 `--userProperties`，自动补 `--userProperties {}`；
2. 把这件事写进本次启动记录；
3. 游戏异常退出时，分析窗口顶部先显示「本次启动已自动处理：…」，再给结论。

---

## 2. 自动修复：只修「确定错」的，不动玩家手写的

| 情况 | 启动器行为 | 为什么 |
| --- | --- | --- |
| 缺 `--userProperties` | 自动补 | 缺了必然启动失败，补上无副作用 |
| `-Dfml.ignoreInvalidMinecraftCertificates=true` 写进 **JVM 参数** | 挪到「游戏参数」 | 它是给游戏的系统属性，放 JVM 参数里对游戏无效，玩家会以为设置了却没生效 |
| `-javaagent:D:\xxx.jar`，但文件不存在 | 丢弃并说明 | 必然 `Error: Could not find or load agent` |
| `-XX:+UseG1GC` 等手写参数 | **保留** | 某些 Java 8 构建确实有 G1；误删会让玩家该有的优化消失 |
| `-XX:+UseZGC` / `-XX:MaxRAMPercentage` 用在 1.7.10 | 丢弃并说明 | Java 9+ 才有，Java 8 上必然 `Unrecognized VM option` |
| `-agentlib:jdwp=...`（调试） | 保留 | 玩家可能真在调试 |

判定标准是**「本机一定失败」**而不是「看起来奇怪」。
被丢弃/挪动的参数都会出现在分析窗口里，玩家能看见启动器动过什么。

参数清理逻辑在 `mc/JvmArgs.java`，纯函数、无 UI 依赖，可单独测试：

```java
JvmArgs.Result r = JvmArgs.sanitize(raw, "1.7.10");
r.jvm      // 还留在 JVM 参数里的
r.game     // 应该挪到游戏参数的
r.dropped  // 被丢弃的（含原因，可直接展示）
```

---

## 3. 规则分析：27 条规则，全部有稳定 id

`mc/LogAnalyzer.java`。每条规则形如：

```java
new Rule("launch.missing-user-properties",
        "MissingRequiredOptionException.*userProperties|...",
        "游戏参数缺少 --userProperties",
        "客户端解析参数时发现缺 --userProperties，直接退出。",
        "已在启动时自动补全；若仍失败，检查实例设置里的 JVM 参数是否互相覆盖。")
```

**id 是给机器看的**：自动修复、本地 AI、插件、测试都用 id 对齐，
不再依赖中文标题（标题会改，id 不会）。

主要 id：

| id | 含义 |
| --- | --- |
| `launch.missing-user-properties` | 缺 `--userProperties`（Forge 1.7.10/1.12.2） |
| `launch.exit-trapped` / `jvm.security-manager-exit` | `ExitTrappedException`（通常是后果） |
| `jvm.unrecognized-option` | JVM 不认识某个参数 |
| `jvm.out-of-memory` / `jvm.metaspace` | 内存不足 |
| `java.too-old` | Java 版本低于要求 |
| `mod.dependency` / `mod.fabric-api-missing` / `mod.version-mismatch` | 模组依赖问题 |
| `loader.natives-missing` / `gl.openGL-context` | 原生库 / OpenGL |
| `net.download-failed` / `net.port-in-use` | 下载失败 / 端口占用 |
| `client.missing-or-corrupt` | 客户端 jar 缺失或损坏 |

`LogAnalyzer.hitIds(findings)` 返回 id 列表，`hit(id, findings)` 查询是否命中。

---

## 4. 本地 AI：接口在插件里，不在启动器里

启动器**不内嵌模型、不存模型地址、不发任何请求**。
它只负责把「诊断所需的最小信息」整理成一个稳定接口，交给插件：

```java
// 启动器提供（只读，mc/LogAnalyzer.Context）
LogAnalyzer.Context c = LogAnalyzer.context(logText, findings, mcVersion, loader, javaVersion);
c.logDigest   // 瘦身日志，约 1~3 KB
c.rootCause   // 最可疑一行
c.ruleHits    // 命中的规则 id 列表
c.toPrompt()  // 拼好的提示词，插件可直接用也可改写
```

插件侧通过 JSON-RPC 的 **`diagnose.digest`** 拿到同一份数据（见第 5 节）。
用哪个模型、地址是什么、要不要联网，**全部由插件决定**——启动器不提供开关，
设置页里也没有「本地 AI」这一栏。

### 4.1 为什么划给插件

- **启动器不背隐私责任**：日志只经过 `digest()` 瘦身，令牌/密码不会出现在里面；
  但「发给谁」这件事本身有风险，应该由用户能看见、能删掉的插件来做。
- **换模型不用改启动器**：Ollama / llama.cpp / LM Studio / vLLM 都有各自的兼容层，
  插件里改一行 `endpoint` 就行；启动器不需要为每家实现一个后端。
- **不装插件就是纯规则分析**：默认行为最简单，也不会有「静默联网」的可能。

### 4.2 官方示例插件 `plugins/example-ai-diag/`

```jsonc
// plugin.json
"capabilities": ["diagnose.read", "plugin.data", "event.read", "instance.read"]
```

行为：

1. 订阅 `launch.status`，状态为 `crashed` / `failed` / `exited-with-error` 时自动分析；
2. 调 `diagnose.digest` 拿规则结论 + 瘦身日志；规则一条都没命中就跳过（不值得问模型）；
3. 把提示词发到本地模型（默认 `http://127.0.0.1:11434`，Ollama 的 OpenAI 兼容口）；
4. 结论写进插件日志，并存一份 `last-analysis` 供面板查看。

配置放在插件自己的数据目录，**改完下次分析就生效，不用重启插件**：

```
~/.forgotten-melody/plugins/example-ai-diag/data/config.json
{"endpoint": "http://127.0.0.1:11434", "model": "qwen2.5:7b"}
```

插件自己守住「只走回环」这条线：端点不是回环就退回默认值并记一行日志。
**启动器不再替它做这个判断**——发出去的是玩家日志，责任在发的一方。

### 4.3 自己写一个 AI 插件（最小骨架）

```python
import plugin_ipc   # 随启动器分发

ipc = plugin_ipc.PluginIPC()
ipc.start()
ipc.wait_initialized()

ctx = ipc.call("diagnose.digest", {})
if ctx["ruleHits"]:
    ipc.log("命中：" + ", ".join(ctx["ruleHits"]))
    # 这里的 endpoint / model 完全由你决定
    answer = my_model(ctx["digest"], ctx["rootCause"])
    ipc.log(answer)
ipc.loop()
```

### 4.4 安全边界（写在启动器这边）

- `diagnose.read` 是**只读**能力：拿得到结论，改不了任何文件；
- `digest()` 会去掉时间戳前缀、截断栈帧、只留异常与根因，22 000 字 → 约 1 300 字；
- 启动器自身**没有任何网络调用**去发日志，这条有测试守着
  （`AiPluginTest` 断言请求体里不含 `accessToken`）。

---

## 5. 给插件/第三方程序用（JSON-RPC）

本地服务（`--core-service`）提供两个**只读**方法，能力为 `diagnose.read`：

```jsonc
// 请求
{"jsonrpc":"2.0","id":1,"method":"diagnose.digest","params":{"versionId":"1.7.10"}}
// 响应
{"result":{
  "digest":"Caused by: joptsimple.MissingRequiredOptionException: ...",
  "chars":1320,
  "ruleHits":["launch.missing-user-properties","launch.exit-trapped", ...],
  "rootCause":"Caused by: joptsimple..."
}}
```

```jsonc
{"jsonrpc":"2.0","id":2,"method":"diagnose.analyzeLog",
 "params":{"versionId":"1.7.10"}}   // 也可传 "log":"<日志文本>"
```

`params.log` 不给时自动读「启动器自己的游戏日志」→ 其次读实例的 `logs/latest.log`，
最多读末尾 `maxBytes`（默认 200 000）。

Python 侧（`plugin_ipc.py`）：

```python
digest = ipc.call("diagnose.digest", {})
for finding_id in digest["ruleHits"]:
    ipc.log("命中规则：" + finding_id)
```

插件清单里加 `"capabilities": ["diagnose.read"]` 即可；它**不能**改任何文件。

需要让插件导出脱敏诊断包时，另行声明 `diagnose.export` 能力并调用
`diagnose.export`（`params.versionId` 可选）。返回诊断包路径、大小、文件数、
创建时间和解析到的退出码；压缩包只含白名单日志与摘要，已脱敏令牌、密码和用户主目录。

### 5.1 `launch.status` 事件的状态取值

启动器在游戏生命周期的四个点推事件，`params.data.status` 取值固定为：

| status | 时机 | 附带字段 |
| --- | --- | --- |
| `launching` | 进程刚起来 | `versionId`、`exitCode=0` |
| `exited` | 正常退出 | `versionId`、`exitCode=0` |
| `crashed` | 非 0 退出 | `versionId`、`exitCode`、`tail`（最后 12 行输出） |
| `stopped` | 玩家点了「结束游戏」 | `versionId`、`exitCode` |

---

## 6. 排查清单

| 现象 | 先看这里 |
| --- | --- |
| 想要 AI 分析 | 装 `example-ai-diag` 插件，改它 `data/config.json` 里的地址与模型；启动器设置页没有 AI 选项，这是有意的 |
| AI 插件没反应 | 先看插件日志有没有「规则命中」；一条都没命中时插件会主动跳过（不值得问模型） |
| 插件里 `call()` 之后什么也不发生 | 老版本 `plugin_ipc` 在读线程里原地跑事件回调，会死锁；本版本已改为独立线程 |
| `core.info` 里看不到 `diagnose.*` | 服务版本旧（需要重装/重新构建）；能力清单是动态取的，新版本一定有 |
| 插件收不到 `launch.status` | 清单里要有 `event.read`；订阅发生在 initialize 之后，早于订阅的事件会丢（启动器如实发，不做补发） |
| 自动修复把参数删了 | 只有「文件不存在」和「Java 9+ 才有的选项」会被删，原因写在「本次启动已自动处理」里 |

---

## 7. 测试

| 测试 | 覆盖 |
| --- | --- |
| `LauncherTest` | `JvmArgs` 三类行为、`LogAnalyzer` 按 id 命中、`Context` 三件套（digest/ruleHits/rootCause）、`toPrompt` 可拼提示词 |
| `CoreServiceTest` | 本地服务握手、能力、帧协议 |
| `PluginSystemTest` | 插件收事件 → 写盘（「比自己上一次大 1」）、未订阅事件不写盘 |
| `AiPluginTest` | 真实子进程 + 模拟模型服务：事件触发 → `diagnose.digest` → 请求体带规则日志且**不含凭证** → 结论落盘 |
| 发行版实测 | `java -jar dist/linux/launcher.jar --core-service` + Python 客户端：`diagnose.digest` 1 320 字 / 4 条命中，结论与人工分析一致 |
| 计数 | LauncherTest 229 · Rust 20 · Safety 98 · CoreService 11 · Plugin 7 · H5 11 · AiPlugin 7 |
