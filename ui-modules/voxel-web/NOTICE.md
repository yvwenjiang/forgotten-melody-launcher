# voxel-web · 第三方说明

本模块是「忘却的旋律启动器」的**附加网页界面模块**。

- 页面结构、交互方式与样式表来自 **Voxel Launcher**
  （<https://gitee.com/flashybow2077/voxel-launcher>，**MIT License**），
  见同目录 `LICENSE`。
- `src/main/resources/web/style.css` 为上游样式表的删改版：去掉了对 `/bg.jpg`
  的依赖，补充了本模块自有的少量布局类；文件头保留了来源与许可说明。
- `app.js` / `index.html` 按同一视觉语言重写，只调用本模块 `/api/*`；
  上游的 Python 后端没有包含在本模块内。搜索 / 下载 / 安装由
  `launcher-core` 的 `com.forgottenmelody.api` 门面实现，本模块不含业务代码。
- 业务（版本扫描、启动、模组、账号、设置、内容检索与安装）全部转调
  `launcher-core` 的公开 API。
