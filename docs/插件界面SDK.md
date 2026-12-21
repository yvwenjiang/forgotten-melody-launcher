# 插件界面 Python SDK

`melody.plugin_ui` 是插件可选模块。插件需要在 `plugin.json` 中声明 `sdk_modules`，并申请 `plugin.ui` 能力：

```json
{
  "sdk_modules": ["plugin_ui"],
  "capabilities": ["plugin.ui"]
}
```

宿主仅为声明该模块的插件注入 Python 包，不要求把 SDK 文件复制进插件目录。单独发布的插件 ZIP 仍可通过清单选择是否使用它；安装后插件默认保持禁用。

```python
from plugin_ipc import PluginIPC
from melody.plugin_ui import PluginUI

ipc = PluginIPC()
ui = PluginUI(ipc)

def on_initialize(_params):
    ui.button("greet", "问候", lambda event: ipc.log("按钮来自 " + event["target"]))
    ui.page("about", "关于插件", "这是由宿主界面原生展示的纯文本页面。")

ipc.on_initialize = on_initialize
ipc.loop()
```

`button` 和 `page` 都可以传入 `targets`，支持 `desktop`、`retro`、`web`、`tui`。默认注册到全部界面。按钮回调接收含 `id` 和 `target` 的事件，运行在插件的 Python 线程中。`page` 只接收纯文本，不支持 HTML 或脚本。使用 `ui.remove("greet")` 移除一个项目，`ui.remove()` 移除该插件的全部项目。

插件在当前用户权限下运行，Python SDK 不提供安全沙箱。请只启用可信插件。

## 进程内 Java 插件

Java 插件可通过 `com.forgottenmelody.plugin.api.JavaPluginContext` 使用同一套跨界面注册能力：

```java
ctx.registerButton("greet", "问候",
        target -> ctx.log("按钮来自 " + target), "desktop", "retro", "web", "tui");
ctx.registerPage("about", "关于插件", "由宿主界面原生展示的纯文本页面。");
ctx.removeUi("greet");
```

需要在 `plugin.json` 中声明 `plugin.ui` 能力。Java 插件与启动器运行在同一 JVM，不具有进程隔离或安全沙箱；按钮与事件回调在插件事件线程中执行，只启用可信来源的 Java 插件。详见《插件开发指南》第 15.5 节。
