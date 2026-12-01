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

## 4. 本地 AI 接口

### 4.1 设计原则

1. **默认不启用**，没配置就只跑规则分析。
2. **只允许回环地址**（`127.0.0.1` / `localhost` / `::1`）。
   地址不是回环 → `analyzeWithAi` 直接返回 `null`，**连调用都不发生**。
   这条挡的是「日志被传到云上」。
3. **只发瘦身日志**。`LogAnalyzer.digest()` 会：
   去掉时间戳前缀、只保留异常行/`Caused by`/tweak 类首行/有限栈帧，
   22 000 字的日志压到约 1 300 字。令牌、密码不会出现在里面。
4. **失败必须无害**：超时、连不上、模型乱答，一律回退到规则结论。

### 4.2 接口

```java
public interface LogAnalyzer.AiBackend {
    String name();                       // 显示用，如 "Ollama / qwen2.5:7b"
    boolean available();                 // 是否可用（不要求真的探活）
    AiAnswer analyze(Context context);   // 抛异常 = 回退规则结论
}
```

`Context` 字段：`endpoint`、`logDigest`、`rootCause`、`ruleHits`、`mcVersion`、
`loader`、`javaVersion`；`toPrompt(systemPrompt)` 直接给出完整提示词。

`AiAnswer` 字段：`summary`、`explanation`、`steps[]`、`confidence`、`backend`。

注册：

```java
LogAnalyzer.setAiBackend(new LogAnalyzer.LocalAi("http://127.0.0.1:11434", "qwen2.5:7b", 20000));
```

界面上等价于「设置 → 附加模块 → 本地 AI」填 **地址** + **模型**，点「测试」。

### 4.3 内置实现 `LocalAi`

走 OpenAI 兼容的 `POST /v1/chat/completions`（Ollama、llama.cpp server、LM Studio、
vLLM 都兼容），也认 Ollama 原生协议的 `response` 字段。

- 连接超时 3 s、读取超时 20 s（`ping()` 是 1.5 s）；
- 解析出的编号/项目符号行自动变成 `steps`，第一句当 `summary`；
- 置信度固定 0.5 → 界面显示「仅供参考」。

配置存在 `mclauncher.cfg` 的 `[ai]` 段：`endpoint`、`model`。

### 4.4 换别的模型 / 别的后端

实现 `AiBackend` 即可，不需要动启动器其它代码：

```java
LogAnalyzer.setAiBackend(new LogAnalyzer.AiBackend() {
    public String name() { return "my-local-model"; }
    public boolean available() { return true; }
    public LogAnalyzer.AiAnswer analyze(LogAnalyzer.Context c) {
        // c.toPrompt(LogAnalyzer.AI_SYSTEM_PROMPT) 已经拼好
        LogAnalyzer.AiAnswer a = new LogAnalyzer.AiAnswer();
        a.summary = "...";
        a.steps.add("在「版本管理 → 校验修复」重新校验");
        a.confidence = 0.7;
        return a;
    }
});
```

`Bootstrap.applyAi(config)` 在启动时按配置注册；设置页保存后立即生效。

---

## 5. 给插件/第三方程序用（JSON-RPC）

本地服务（`--core-service`）新增两个**只读**方法，能力为 `diagnose.read`：

```jsonc
// 请求
{"jsonrpc":"2.0","id":1,"method":"diagnose.digest","params":{"versionId":"1.7.10"}}
// 响应
{"result":{
  "digest":"Caused by: joptsimple.MissingRequiredOptionException: ...",
  "chars":1320,
  "ruleHits":["launch.missing-user-properties","launch.exit-trapped", ...],
  "rootCause":"Caused by: joptsimple...",
  "aiAvailable":false,
  "aiBackend":""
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

---

## 6. 排查清单

| 现象 | 先看这里 |
| --- | --- |
| 分析窗口只有规则结论，没有 AI 段 | 设置里的地址是不是回环；模型服务是否在跑；点「测试」看是否「服务在线」 |
| AI 段写着「仅供参考」 | 正常：本地小模型置信度低，规则结论仍是主结论 |
| `core.info` 里看不到 `diagnose.*` | 服务版本旧（需要重装/重新构建）；能力清单是动态取的，新版本一定有 |
| 插件收不到 `launch.status` | 清单里要有 `event.read`；且订阅发生在 initialize 之后，事件可能早于订阅到达（可稍后重试） |
| 自动修复把参数删了 | 只有「文件不存在」和「Java 9+ 才有的选项」会被删，原因写在「本次启动已自动处理」里 |

---

## 7. 测试

| 测试 | 覆盖 |
| --- | --- |
| `LauncherTest` | `JvmArgs` 三类行为、`LogAnalyzer` 按 id 命中与 digest 长度、AI 回环白名单/未配置返回 null/非回环不调用、`ConfigStore` 持久化 |
| `CoreServiceTest` | 本地服务握手、能力、帧协议 |
| `PluginSystemTest` | 插件收事件 → 写盘（「比自己上一次大 1」）、未订阅事件不写盘 |
| 发行版实测 | `java -jar dist/linux/launcher.jar --core-service` + Python 客户端：`diagnose.digest` 1 320 字 / 4 条命中，结论与人工分析一致 |
