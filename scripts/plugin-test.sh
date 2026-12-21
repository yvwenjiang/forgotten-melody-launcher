#!/usr/bin/env bash
# SPDX-License-Identifier: LGPL-3.0-or-later
# Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
# 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。

set -euo pipefail
SECONDS=0
cd "$(dirname "$0")/.."

# 注意：编译时脚本会 cd 到源码目录，路径必须转成绝对路径
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
CLASSES="${PLUGIN_TEST_CLASSES:-$ROOT/build/selftest-classes}"
TOOLS="${PLUGIN_TEST_TOOLS:-$ROOT/build/plugin-test}"
WHAT="${1:-all}"

NEWEST=$(find launcher-java/core/src/main launcher-java/ui/src/main/java ui-modules/voxel-web/src/main/java \
    plugins/plugin_ipc.py -type f -newer "$CLASSES" -print -quit 2>/dev/null || true)
if [[ -z "$NEWEST" && -f "$CLASSES/com/forgottenmelody/core/Engine.class" \
    && -f "$CLASSES/melody/plugin-catalog.json" && -f "$CLASSES/melody/plugin_ipc.py" ]]; then
    echo "复用已编译的类：$CLASSES"
else
    echo "编译主程序…"
    rm -rf "$CLASSES" && mkdir -p "$CLASSES"
    "$(dirname "$0")/compile-java.sh" "$CLASSES" >/dev/null
fi
mkdir -p "$TOOLS"
javac --release 8 -nowarn -encoding UTF-8 -cp "$CLASSES" -d "$TOOLS" \
    tools/CoreServiceTest.java tools/CoreServiceCliTest.java \
    tools/ExamplePluginFixture.java tools/PluginStoreSmokeTest.java tools/PluginSystemTest.java tools/H5PluginTest.java \
    tools/AiPluginTest.java tools/PythonRuntimeTest.java tools/SplitTest.java \
    tools/UiModuleTest.java tools/ContentServiceTest.java tools/NetworkSecurityTest.java \
    tools/CoreAuthTest.java tools/AppearanceTest.java tools/WebWindowTest.java tools/PathsTest.java tools/UiModeTest.java tools/NewPluginsTest.java tools/WebFontTest.java tools/VoxelPluginTest.java \
    tools/ContentFilesTest.java tools/ContentDownloadTest.java tools/ContentIndexTest.java \
    tools/InstancePacksPluginSmokeTest.java tools/PluginStoreScanTest.java

if [[ "$WHAT" == "all" || "$WHAT" == "core" ]]; then
    rm -rf /tmp/plugin-test-home-core /tmp/plugin-test-home-plugin
echo "== 本地 JSON-RPC 服务 =="
    java -Duser.home=/tmp/plugin-test-home-core -cp "$TOOLS:$CLASSES" CoreServiceTest
    echo "== --core-service 指定地址（回归：Boot 曾把参数丢掉） =="
    java -cp "$TOOLS:$CLASSES" CoreServiceCliTest "$CLASSES"
    echo "== 本地服务认证（令牌/权限/暴力猜解） =="
    java -cp "$TOOLS:$CLASSES" CoreAuthTest

    echo "== 网络安全与本地秘密（协议/重定向/账号权限/zip-slip） =="
    java -cp "$TOOLS:$CLASSES" NetworkSecurityTest

    echo "== 内容服务（Rust 实现）契约与一致性 =="
    java --enable-native-access=ALL-UNNAMED \
        -Djava.library.path="$ROOT/native-rust/target/release" \
        -cp "$TOOLS:$CLASSES" ContentServiceTest
fi

if [[ "$WHAT" == "all" || "$WHAT" == "plugin" ]]; then
    echo "== Python 插件系统 =="
    if command -v python3 >/dev/null 2>&1 || command -v python >/dev/null 2>&1; then
        fixture_args=()
        if [[ -n "${EXAMPLE_PLUGIN_ARCHIVES:-}" ]]; then
            fixture_args+=("-Dmelody.example.archives=$EXAMPLE_PLUGIN_ARCHIVES")
        fi
        java "${fixture_args[@]}" -cp "$TOOLS:$CLASSES" PluginSystemTest
        echo "== H5 插件（本地 HTTP 面板） =="
        java "${fixture_args[@]}" -cp "$TOOLS:$CLASSES" H5PluginTest
        echo "== 界面外观（窗口标题 / 图标 / 2014 角标） =="
        if [[ -n "${DISPLAY:-}" ]]; then
            rm -rf /tmp/appearance-home
            java -Duser.home=/tmp/appearance-home \
                 -cp "$CLASSES:$ROOT/launcher-java/ui/src/main/resources:$TOOLS" AppearanceTest
        else
            echo "     跳过：没有 DISPLAY（需要图形环境才能建窗口）"
        fi
        echo "== 许可分片（每个文件的 SPDX 头与目录策略一致） =="
        python3 "$ROOT/tools/license-check.py"
        echo "== 数据目录覆盖（-Dmelody.home / FM_HOME） =="
        java -cp "$TOOLS:$CLASSES" PathsTest
        echo "== --ui retro|modern 参数解析 =="
        java -cp "$TOOLS:$CLASSES" com.forgottenmelody.ui.UiModeTest
        echo "== 两个功能插件端到端（真起子进程 → 页面/接口 → 关机） =="
        java -cp "$TOOLS:$CLASSES" NewPluginsTest
        echo "== 网页补全包（插件登记接口 → 真 HTTP → 宿主回落） =="
        java -Dmelody.plugins="$ROOT/plugins" -cp "$TOOLS:$CLASSES" VoxelPluginTest
        echo "== 插件自检（清单 + 协议 ping + 版本比较） =="
        python3 "$ROOT/tools/plugin-selftest.py"
        echo "== 内嵌网页中文字体（找字体 + 生成 @font-face） =="
        java -cp "$TOOLS:$CLASSES" com.forgottenmelody.ui.voxel.WebFontTest
        echo "== 内嵌网页窗口（没有 JavaFX 时干净降级） =="
        java -cp "$TOOLS:$CLASSES" com.forgottenmelody.ui.voxel.WebWindowTest
        echo "== 两个 JAR 的架构约束（core 无 Swing / ui 只含界面） =="
        java -cp "$TOOLS:$CLASSES" SplitTest "$ROOT/dist/linux"
        echo "== 附加界面模块（rtml-tui / voxel-web 端到端） =="
        java -cp "$TOOLS:$CLASSES" UiModuleTest "$ROOT/dist/linux/launcher-core.jar" "$ROOT/dist/modules"
        echo "== 内容文件列表（单数/复数写法一致，两个界面都靠它） =="
        java -cp "$TOOLS:$CLASSES" ContentFilesTest
        echo "== 已安装索引（记录/兜底匹配/删了要忘/存数据目录） =="
        java -cp "$TOOLS:$CLASSES" ContentIndexTest
        echo "== 内容下载（搜索 → 下载 → 落盘 → 列表可见，回环服务器） =="
        java --enable-native-access=ALL-UNNAMED \
            -Djava.library.path="$ROOT/native-rust/target/release" \
            -cp "$TOOLS:$CLASSES" ContentDownloadTest
        echo "== 网页接口桥（插件补内核缺的能力，真起进程） =="
        bash "$ROOT/tools/web-bridge-test.sh" "$ROOT/dist/linux/launcher-core.jar" \
            "$ROOT/dist/modules/voxel-web.jar"
        echo "== Python 探测与自动安装 =="
        rm -rf /tmp/python-runtime-home
        java -Duser.home=/tmp/python-runtime-home -cp "$TOOLS:$CLASSES" PythonRuntimeTest
        echo "== 本地 AI 分析插件（diagnose.read 端到端） =="
        java "${fixture_args[@]}" -cp "$TOOLS:$CLASSES" AiPluginTest
        echo "== 整合包与实例快照插件（snapshot / modpack transfer 端到端） =="
        java -cp "$TOOLS:$CLASSES" InstancePacksPluginSmokeTest
        echo "== 插件商店自动扫描插件库 / 镜像站 / Java 插件 =="
        java -cp "$TOOLS:$CLASSES" PluginStoreScanTest
    else
        echo "     没有 Python，跳过（插件本身不影响启动器运行）"
    fi
fi

echo
echo "== 网页界面 ↔ 后端接口对齐（node，静态比对） =="
if command -v node >/dev/null 2>&1; then
    node "$ROOT/tools/web-api-test.js" | sed 's/^/     /'
else
    echo "     跳过：没有 node"
fi

echo "== voxel-web 前端渲染（node，无浏览器） =="
if command -v node >/dev/null 2>&1; then
    node "$ROOT/tools/web-render-test.js"
else
    echo "     没有 node，跳过（只影响前端模板自检，不影响启动器）"
fi

echo
echo "附加模块测试通过 ✓（耗时 ${SECONDS}s）"
