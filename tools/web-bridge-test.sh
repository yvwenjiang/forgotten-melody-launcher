#!/usr/bin/env bash
# SPDX-License-Identifier: LGPL-3.0-or-later
# Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
# 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。

set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
CORE="${1:-$ROOT/dist/linux/launcher-core.jar}"
MODULE="${2:-$ROOT/dist/modules/voxel-web.jar}"
HOME_DIR=/tmp/fm-web-bridge
PORT=8931
PASS=0
FAIL=0

ok() { PASS=$((PASS + 1)); printf '  \033[32mOK\033[0m   %s\n' "$1"; }
bad() { FAIL=$((FAIL + 1)); printf '  \033[31mFAIL\033[0m %s%s\n' "$1" "${2:+  ← $2}"; }

cleanup() {
    [[ -n "${PID:-}" ]] && kill "$PID" 2>/dev/null || true
    wait 2>/dev/null || true
}
trap cleanup EXIT

rm -rf "$HOME_DIR"
mkdir -p "$HOME_DIR/plugins"
cp "$ROOT/plugins/plugin_ipc.py" "$HOME_DIR/plugins/"
cp -r "$ROOT/plugins/voxel-extras" "$HOME_DIR/plugins/"
rm -rf "$HOME_DIR/plugins/voxel-extras/data"
cat > "$HOME_DIR/mclauncher.cfg" <<CFG
[launcher]
plugin_system_enabled=true
plugin_system_dir=$HOME_DIR/plugins
CFG

start_module() {
    java -Dmelody.home="$HOME_DIR" -jar "$CORE" --ui-module "$MODULE" \
        --no-open --port "$PORT" > /tmp/fm-web-bridge.log 2>&1 &
    PID=$!
    for _ in $(seq 1 60); do
        if curl -s --noproxy '*' -o /dev/null "http://127.0.0.1:$PORT/voxel/api/ping"; then
            return 0
        fi
        sleep 0.5
    done
    return 1
}

stop_module() {
    kill "$PID" 2>/dev/null || true
    wait "$PID" 2>/dev/null || true
    PID=""
}

# plugin_header <接口> → 打印响应头里的 X-Voxel-Plugin
plugin_header() {
    curl -s -D - -o /dev/null --noproxy '*' "http://127.0.0.1:$PORT/voxel/api/$1" \
        | tr -d '\r' | awk 'tolower($1)=="x-voxel-plugin:" {print $2}'
}

echo "== 网页接口桥（插件补内核缺的能力） =="

if [[ ! -f "$MODULE" ]]; then
    bad "模块 JAR 存在" "$MODULE"
    echo
    echo "结果：通过 $PASS 项，失败 $FAIL 项"
    exit 1
fi
if ! command -v python3 >/dev/null 2>&1; then
    echo "  跳过：没有 python3（插件本身不影响启动器运行）"
    exit 0
fi

if start_module; then
    ok "模块在 30 秒内起来（端口 $PORT）"
else
    bad "模块在 30 秒内起来"
    echo
    echo "结果：通过 $PASS 项，失败 $FAIL 项"
    exit 1
fi

# 给插件留出启动 + 登记的时间
for _ in $(seq 1 40); do
    if [[ "$(plugin_header net_check)" == "voxel-extras" ]]; then
        break
    fi
    sleep 0.5
done

[[ "$(plugin_header net_check)" == "voxel-extras" ]] \
    && ok "net_check 由插件应答（X-Voxel-Plugin: voxel-extras）" \
    || bad "net_check 由插件应答" "头是空的"

body=$(curl -s --noproxy '*' "http://127.0.0.1:$PORT/voxel/api/translate?text=launch%20game&to=zh-CN&online=0")
[[ "$body" == *"启动游戏"* ]] && ok "translate 命中内置词条" || bad "translate 命中内置词条" "$body"

body=$(curl -s --noproxy '*' "http://127.0.0.1:$PORT/voxel/api/mcmod_status")
[[ "$body" == *'"limit":40'* ]] && ok "mcmod_status 报出限额" || bad "mcmod_status 报出限额" "$body"

# 皮肤是二进制：只验 magic + 来源头
code=$(curl -s -D /tmp/fm-skin-head.txt -o /tmp/fm-skin.png --noproxy '*' \
    -w '%{http_code}' "http://127.0.0.1:$PORT/voxel/api/skin/Steve")
magic=$(head -c 1 /tmp/fm-skin.png | od -An -tx1 | tr -d ' \n')
[[ "$code" == "200" && "$magic" == "89" ]] && ok "皮肤接口回 200 + PNG magic" || bad "皮肤接口回 PNG" "code=$code magic=$magic"

# pick（原生选择框）：内核做不到，插件接管；没有图形环境时要老实说，不能 500
body=$(curl -s --noproxy '*' -X POST -H 'Content-Type: application/json' \
    -d '{"kind":"file"}' "http://127.0.0.1:$PORT/voxel/api/pick")
if [[ "$body" == *'"cancelled"'* ]]; then
    ok "pick 由插件接管（返回 cancelled/path 结构）"
elif [[ "$body" == *'"ok":false'* && "$body" == *"图形环境"* ]]; then
    ok "pick 由插件接管（无图形环境时老实报错）"
else
    bad "pick 由插件接管" "$body"
fi

# 内核自己就有的接口不能被插件抢走
[[ -z "$(plugin_header ping)" ]] && ok "ping 仍由内核应答" || bad "ping 不应由插件应答"
body=$(curl -s --noproxy '*' "http://127.0.0.1:$PORT/voxel/api/installed")
[[ "$body" == *'"ok":true'* ]] && ok "installed 仍由内核应答" || bad "installed 仍由内核应答" "$body"

# 插件不在：登记的接口回落到内核的「尚未实现」说明，而不是 500 或空白
stop_module
rm -rf "$HOME_DIR/plugins/voxel-extras"
if start_module; then
    ok "去掉插件后模块照常启动"
else
    bad "去掉插件后模块照常启动"
fi
body=$(curl -s --noproxy '*' "http://127.0.0.1:$PORT/voxel/api/net_check")
[[ "$body" == *'"ok":false'* && "$body" == *"尚未实现"* ]] \
    && ok "插件不在时 net_check 老实说没实现" \
    || bad "插件不在时 net_check 老实说没实现" "$body"
body=$(curl -s --noproxy '*' "http://127.0.0.1:$PORT/voxel/api/installed")
[[ "$body" == *'"ok":true'* ]] && ok "插件不在时内核接口不受影响" || bad "插件不在时内核接口不受影响" "$body"
stop_module

echo
echo "结果：通过 $PASS 项，失败 $FAIL 项"
[[ "$FAIL" -eq 0 ]]
