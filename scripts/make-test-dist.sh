#!/usr/bin/env bash
# 忘却的旋律启动器重制版 — Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
# 全文见项目根目录 LICENSE；第三方组件与原版素材的版权说明见 NOTICE。
#
# 把 dist/ 散落的产物整理成「一个界面一个目录、每个目录自带启动脚本」的测试布局。
#
#   ./scripts/make-test-dist.sh                 # 本机架构 → dist/test/
#   ./scripts/make-test-dist.sh --arch aarch64  # 交叉整理 → dist/test/
#   ./scripts/make-test-dist.sh --out /tmp/t    # 换输出目录
#
# 产物：
#   dist/test/swing/        桌面版（core + ui 两个 JAR 分离，验证拆包）
#   dist/test/retro/        2014 复刻界面（同一个 JAR，--ui retro 直接进）
#   dist/test/swing-merged/ 便捷包（单个 launcher.jar，等同 Windows 单文件里的内容）
#   dist/test/tui/          终端界面模块
#   dist/test/web/          网页界面（内嵌窗口 / 浏览器 / 模块三种入口）
#   dist/test/core-service/ 无界面 JSON-RPC 服务（给插件 / 自动化测）
#   dist/test/plugins/      补齐内核没有的功能的 Python 插件（按需装）
#   dist/test/README.md     每个目录怎么跑、怎么验
#
# 前提：先跑过
#   ./scripts/compile-java.sh build/classes --separate
#   ./scripts/build.sh --no-exe            # 出 dist/linux/ 与 dist/modules/
#   ./scripts/build-native.sh              # 出 dist/native/（换架构时才必须）
set -u

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
for _d in "$ROOT/build/py/lib"/python*/site-packages; do
    [[ -d "$_d" ]] && export PYTHONPATH="$_d${PYTHONPATH:+:$PYTHONPATH}"
done

ARCH="$(uname -m)"
case "$ARCH" in x86_64|amd64) ARCH=x86_64 ;; aarch64|arm64) ARCH=aarch64 ;; esac
OUT="$ROOT/dist/test"

while [[ $# -gt 0 ]]; do
    case "$1" in
        --arch)   ARCH="${2:-}"; shift 2 ;;
        --out)    OUT="${2:-}"; shift 2 ;;
        -h|--help)
            sed -n '5,22p' "$0" | sed 's/^# \{0,1\}//'
            exit 0 ;;
        *) echo "未知参数：$1" >&2; exit 2 ;;
    esac
done

VERSION="$(sed -n 's/.*LAUNCHER_VERSION *= *"\([^"]*\)".*/\1/p' \
    "$ROOT/launcher-java/core/src/main/java/com/forgottenmelody/mc/MinecraftLauncher.java")"
[[ -n "$VERSION" ]] || { echo "读不到版本号" >&2; exit 1; }

say() { printf '\033[1m== %s\033[0m\n' "$*"; }
sub() { printf '   %s\n' "$*"; }

# ---------------------------------------------------------------- 准备素材

need() { [[ -e "$1" ]] || { echo "缺少 $1" >&2; echo "先跑：$2" >&2; exit 1; }; }

need "$ROOT/dist/linux/launcher-core.jar"  "./scripts/build.sh --no-exe"
need "$ROOT/dist/linux/launcher-ui.jar"    "./scripts/build.sh --no-exe"
need "$ROOT/dist/linux/launcher.jar"       "./scripts/build.sh --no-exe"
need "$ROOT/dist/modules/rtml-tui.jar"     "./scripts/build.sh --no-exe（会顺带构建 ui-modules）"
need "$ROOT/dist/modules/voxel-web.jar"    "./scripts/build.sh --no-exe（会顺带构建 ui-modules）"

# 原生库：按目标架构取 dist/native 的原始 .so，压成 .deflate（启动器自己会解压）
NATIVE_RAW="$ROOT/dist/native/mc_download-$VERSION-linux-$ARCH.so"
NATIVE_HOST="$(uname -m)"
if [[ "$ARCH" == "$NATIVE_HOST" || ( "$ARCH" == "x86_64" && "$NATIVE_HOST" == "amd64" ) \
      || ( "$ARCH" == "aarch64" && "$NATIVE_HOST" == "arm64" ) ]]; then
    NATIVE_RAW="$ROOT/dist/native/mc_download-$VERSION-linux-$ARCH.so"
fi
NATIVE_TMP=""
if [[ -f "$NATIVE_RAW" ]]; then
    NATIVE_TMP="$OUT/.libmc_download.so.deflate"
    mkdir -p "$OUT"
    python3 "$ROOT/scripts/deflate.py" "$NATIVE_RAW" "$NATIVE_TMP" >/dev/null
else
    echo "! 找不到 $NATIVE_RAW，测试目录将不含原生库（启动器会退回纯 Java 下载）" >&2
fi

# ---------------------------------------------------------------- 生成脚本

write_sh() {  # write_sh <文件> <命令行...>
    local file="$1"; shift
    {
        printf '#!/usr/bin/env bash\n'
        printf '# 由 scripts/make-test-dist.sh 生成（%s · %s · %s）\n' "$VERSION" "$ARCH" "$(date +%F)"
        printf '# 直接用这个脚本跑，或照抄下面的命令；所有参数都会原样透传。\n'
        printf 'set -u\n'
        printf 'cd "$(dirname "$0")"\n'
        printf '# 与正式发行版相同的 JVM 参数：限制堆 + 串行 GC，降低常驻内存。\n'
        printf 'exec java -Xms16m -Xmx256m -XX:+UseSerialGC %s "$@"\n' "$*"
    } > "$file"
    chmod 755 "$file"
}

write_bat() {  # write_bat <文件> <命令行...>
    local file="$1"; shift
    {
        printf '@echo off\r\n'
        printf 'rem 由 scripts/make-test-dist.sh 生成（%s · %s）\r\n' "$VERSION" "$ARCH"
        printf 'setlocal\r\n'
        printf 'cd /d "%%~dp0"\r\n'
        printf 'java -Xms16m -Xmx256m -XX:+UseSerialGC %s %%*\r\n' "$*"
        printf 'endlocal\r\n'
    } > "$file"
}

# ---------------------------------------------------------------- 各目录

install_dir() {  # install_dir <名字>
    local dir="$OUT/$1"
    rm -rf "$dir"
    mkdir -p "$dir"
    if [[ -n "$NATIVE_TMP" && -f "$NATIVE_TMP" ]]; then
        cp -f "$NATIVE_TMP" "$dir/libmc_download.so.deflate"
    fi
    printf '%s' "$dir"
}

say "整理测试目录 → $OUT（架构 $ARCH，版本 $VERSION）"

# 1) 桌面版：core + ui 分离（验的是「两个 JAR」这条拆分线）
d="$(install_dir swing)"
cp -f "$ROOT/dist/linux/launcher-core.jar" "$ROOT/dist/linux/launcher-ui.jar" "$d/"
write_sh  "$d/run.sh"  '-jar launcher-ui.jar'
write_bat "$d/run.bat" '-jar launcher-ui.jar'
sub "swing/          launcher-core.jar + launcher-ui.jar"

# 1b) 2014 复刻界面：同一个 JAR，启动参数 --ui retro（不改配置文件）
d="$(install_dir retro)"
cp -f "$ROOT/dist/linux/launcher-core.jar" "$ROOT/dist/linux/launcher-ui.jar" "$d/"
write_sh  "$d/run.sh"  '-jar launcher-ui.jar --ui retro'
write_bat "$d/run.bat" '-jar launcher-ui.jar --ui retro'
sub "retro/          2014 复刻界面（--ui retro，只在这次运行生效）"

# 2) 便捷包：单个 launcher.jar（与 Windows 单文件 EXE 里的内容是同一份）
d="$(install_dir swing-merged)"
cp -f "$ROOT/dist/linux/launcher.jar" "$d/"
write_sh  "$d/run.sh"  '-jar launcher.jar'
write_bat "$d/run.bat" '-jar launcher.jar'
sub "swing-merged/   launcher.jar（单文件）"

# 3) 终端界面模块
d="$(install_dir tui)"
cp -f "$ROOT/dist/linux/launcher-core.jar" "$ROOT/dist/modules/rtml-tui.jar" "$d/"
write_sh  "$d/run.sh"  '-jar launcher-core.jar --ui-module rtml-tui.jar'
write_bat "$d/run.bat" '-jar launcher-core.jar --ui-module rtml-tui.jar'
write_sh  "$d/snapshot.sh"  '-jar launcher-core.jar --ui-module rtml-tui.jar --snapshot --width 100 --height 30'
write_bat "$d/snapshot.bat" '-jar launcher-core.jar --ui-module rtml-tui.jar --snapshot --width 100 --height 30'
sub "tui/            launcher-core.jar + rtml-tui.jar（另有 snapshot.sh 免 TTY 自检）"

# 4) 网页界面模块
d="$(install_dir web)"
cp -f "$ROOT/dist/linux/launcher-core.jar" "$ROOT/dist/linux/launcher-ui.jar" \
      "$ROOT/dist/modules/voxel-web.jar" "$d/"
write_sh  "$d/run.sh"  '-jar launcher-core.jar --ui-module voxel-web.jar'
write_bat "$d/run.bat" '-jar launcher-core.jar --ui-module voxel-web.jar'
write_sh  "$d/run-no-open.sh"  '-jar launcher-core.jar --ui-module voxel-web.jar --no-open'
write_bat "$d/run-no-open.bat" '-jar launcher-core.jar --ui-module voxel-web.jar --no-open'
write_sh  "$d/run-browser.sh"  '-jar launcher-core.jar --ui-module voxel-web.jar --browser'
write_bat "$d/run-browser.bat" '-jar launcher-core.jar --ui-module voxel-web.jar --browser'
# 官方内置入口（不依赖模块包）：core + ui 两个 JAR 就够
write_sh  "$d/run-official.sh" '-jar launcher-ui.jar --web'
write_bat "$d/run-official.bat" '-jar launcher-ui.jar --web'
sub "web/            内嵌窗口（默认）/ --browser / --no-open / 官方内置 --web"

# 5) 无界面服务（插件 / 自动化测的主入口）
d="$(install_dir core-service)"
cp -f "$ROOT/dist/linux/launcher-core.jar" "$d/"
write_sh  "$d/run.sh"  '-jar launcher-core.jar --core-service ${FM_ADDR:-127.0.0.1:8736}'
write_bat "$d/run.bat" '-jar launcher-core.jar --core-service 127.0.0.1:8736'
sub "core-service/   launcher-core.jar（JSON-RPC，长度前缀 + JSON 帧）"

# 6) 插件：内核没有的功能（服务器状态、更新检查…）按需装
d="$(install_dir plugins)"
mkdir -p "$d"
cp -f "$ROOT/plugins/plugin_ipc.py" "$d/"
for name in server-status launcher-update; do
    [[ -d "$ROOT/plugins/$name" ]] && cp -R "$ROOT/plugins/$name" "$d/"
done
cat > "$d/install.sh" <<'INSTALL'
#!/usr/bin/env bash
# 由 scripts/make-test-dist.sh 生成：把插件装进启动器的插件目录。
#   ./install.sh              装到 ~/.forgotten-melody/plugins
#   FM_HOME=/tmp/x ./install.sh  装到别的数据目录
set -eu
cd "$(dirname "$0")"
DEST="${FM_HOME:-$HOME/.forgotten-melody}/plugins"
mkdir -p "$DEST"
cp -f plugin_ipc.py "$DEST/"
for name in */; do
    name="${name%/}"
    [ -f "$name/plugin.json" ] || continue
    rm -rf "$DEST/$name"
    cp -R "$name" "$DEST/"
    echo "  装上：$name"
done
echo "装好了 → $DEST"
echo "在启动器里：启动设置 → 附加模块 → 勾选「启用 Python 插件系统」→ 插件管理 → 启动全部"
INSTALL
chmod 755 "$d/install.sh"
if [[ -d "$d/server-status" || -d "$d/launcher-update" ]]; then
    sub "plugins/        服务器状态 + 更新检查（install.sh 一键装到数据目录）"
else
    sub "plugins/        （没找到插件源码）"
fi

rm -f "$NATIVE_TMP"

# ---------------------------------------------------------------- 一键冒烟

cat > "$OUT/smoke.sh" <<'SMOKE'
#!/usr/bin/env bash
# 由 scripts/make-test-dist.sh 生成：把三个能免图形界面验证的界面各跑一遍。
#   ./smoke.sh          跑全部（swing 需要有 DISPLAY，没有就跳过并提示）
set -u
cd "$(dirname "$0")"
pass=0; fail=0
ok()  { printf '  \033[32mOK\033[0m   %s\n' "$*"; pass=$((pass+1)); }
bad() { printf '  \033[31mFAIL\033[0m %s\n' "$*"; fail=$((fail+1)); }

echo "== 终端界面：渲染一帧"
if out="$(timeout 60 ./tui/snapshot.sh 2>&1)"; then
    lines="$(printf '%s\n' "$out" | grep -c .)"
    [ "$lines" -ge 10 ] && ok "snapshot 输出 $lines 行" || bad "snapshot 只有 $lines 行"
else
    bad "snapshot 退出码非 0"
fi

echo "== 网页界面：起服务 → /api/state → /api/quit"
( timeout 60 ./web/run-no-open.sh > /tmp/fm-smoke-web.log 2>&1 & )
port=""
for _ in $(seq 1 30); do
    port="$(grep -oE '127\.0\.0\.1:[0-9]+' /tmp/fm-smoke-web.log 2>/dev/null | head -1 | cut -d: -f2)"
    [ -n "$port" ] && break
    sleep 0.5
done
if [ -n "$port" ]; then
    ok "监听端口 $port"
    curl -sf -m 5 -H 'X-Voxel: 1' "http://127.0.0.1:$port/api/state" >/dev/null \
        && ok "/api/state 可访问" || bad "/api/state 无响应"
    code="$(curl -s -m 5 -o /dev/null -w '%{http_code}' "http://127.0.0.1:$port/api/state")"
    [ "$code" = "403" ] && ok "缺 X-Voxel 头 → 403" || bad "缺 X-Voxel 头返回 $code"
    curl -s -m 5 -X POST -H 'X-Voxel: 1' "http://127.0.0.1:$port/api/quit" >/dev/null \
        && ok "/api/quit 收到" || bad "/api/quit 无响应"
else
    bad "网页界面没起来（见 /tmp/fm-smoke-web.log）"
fi

echo "== 无界面服务：core.ping"
( FM_ADDR=127.0.0.1:8737 timeout 40 ./core-service/run.sh > /tmp/fm-smoke-core.log 2>&1 & )
sleep 5
if python3 - <<'PY'
import json, socket, struct, sys
try:
    s = socket.create_connection(("127.0.0.1", 8737), timeout=5)
    b = json.dumps({"jsonrpc": "2.0", "id": 1, "method": "core.ping"}).encode()
    s.sendall(struct.pack("<I", len(b)) + b)
    n = struct.unpack("<I", s.recv(4))[0]
    buf = b""
    while len(buf) < n:
        buf += s.recv(n - len(buf))
    r = json.loads(buf)["result"]
    print("   methods=%d" % len(r["methods"]))
    sys.exit(0 if r["service"] == "forgotten-melody-core" else 1)
except Exception as exc:
    print("   ", exc); sys.exit(1)
PY
then ok "core.ping 返回服务信息"; else bad "core.ping 失败"; fi
pkill -f "core-service 127.0.0.1:8737" 2>/dev/null || true

echo "== 桌面界面"
if [ -n "${DISPLAY:-}" ]; then
    echo "   有 DISPLAY，手动跑 ./swing/run.sh 看窗口（本脚本不替你开窗口）"
else
    echo "   没有 DISPLAY，跳过。无图形环境可用："
    echo "     Xvfb :77 -screen 0 1280x800x24 & DISPLAY=:77 ./swing/run.sh"
fi

echo
echo "结果：通过 $pass 项，失败 $fail 项"
[ "$fail" -eq 0 ]
SMOKE
chmod 755 "$OUT/smoke.sh"

# ---------------------------------------------------------------- 说明文件

cat > "$OUT/README.md" <<'FMEOF'
# 本机测试包（自动生成）

版本 **@VERSION@** · 架构 **@ARCH@** · 生成时间 @DATE@

由 `scripts/make-test-dist.sh` 生成，重跑即可刷新。每个目录都是**自包含**的：
复制到别的机器（同架构 + 有 Java 8+）就能直接跑。

## 五个界面，各自验什么

| 目录 | 界面 | 怎么跑 | 验的是什么 |
| --- | --- | --- | --- |
| `swing/` | 现代桌面（core + ui 两个 JAR） | `./run.sh` | 两个 JAR 的拆分边界是否还成立 |
| `retro/` | **2014 复刻界面** | `./run.sh` | 原版 5.31 的布局/角标/末影人头图标 |
| `swing-merged/` | 现代桌面（单 JAR） | `./run.sh` | 与 Windows 单文件 EXE 同内容 |
| `tui/` | 终端 | `./run.sh` | ANSI 真彩界面、SSH 可用 |
| `web/` | 网页（Voxel Launcher） | 见下 | 内嵌窗口 / 浏览器 / 模块三种入口 |

Windows 上把 `run.sh` 换成同目录的 `run.bat`。

### 2014 界面

`./retro/run.sh` 用启动参数 `--ui retro` 直接进经典界面，**不会改**配置文件里的
`ui_mode`——下次普通启动还是现代界面。想永久留在 2014，在界面里点「是」，
或在配置文件里写 `[launcher] ui_mode=retro`。

### 网页界面的三种开法

| 脚本 | 发生什么 |
| --- | --- |
| `./web/run-official.sh` | 官方内置入口：`launcher-ui.jar --web`，**嵌进 Java 窗口** |
| `./web/run.sh` | 模块入口：`--ui-module voxel-web.jar`，同样嵌窗口 |
| `./web/run-browser.sh` | 强制用系统浏览器打开 |
| `./web/run-no-open.sh` | 只起服务，适合 curl / 自动化 |

内嵌窗口需要 JavaFX（约 45 MB，不随包分发）。没有的话：

```bash
./scripts/get-openjfx.sh      # 下到 ~/.forgotten-melody/javafx/
```

装不到也不影响：会自动退回系统浏览器，并打印这两条提示。

## 插件：内核没有的功能

内核只做「进游戏必经的路」（登录、版本、下载、启动）。原版还有几样锦上添花的功能，
做成插件放在 `plugins/`：

| 插件 | 补的是原版哪一块 |
| --- | --- |
| `server-status` | 服务器列表 / 服务器主页：ping 出 MOTD、在线人数、延迟 |
| `launcher-update` | checkversion：查上游 Release，提示有没有新版（不自我替换） |

装法：

```bash
./plugins/install.sh          # 复制到 ~/.forgotten-melody/plugins
```

然后在启动器里：**启动设置 → 附加模块 → 勾选「启用 Python 插件系统」→ 插件管理 → 启动全部**。
第一次会问要不要装 Python（Windows 下便携版装到数据目录，不动系统）。

完整功能对照（原版每一条现在在哪）见仓库 `docs/原版功能对照.md`。

## 几个常用的验证命令

```bash
# 终端界面免 TTY 自检：渲染一帧就退出
./tui/snapshot.sh

# 网页界面：起服务后另开一个终端
curl -s -H 'X-Voxel: 1' http://127.0.0.1:8736/api/state
curl -s -X POST -H 'X-Voxel: 1' http://127.0.0.1:8736/api/quit

# 无界面服务：说一句 JSON-RPC（4 字节小端长度 + UTF-8 JSON）
./core-service/run.sh &
```

## 原生库

每个目录里都有一个 `libmc_download.so.deflate`（预压缩的 Rust 下载核心，启动时自动解到
``~/.forgotten-melody/cache/native/`` 再加载）。删掉它启动器照常工作，只是退回纯 Java
HTTP 下载——想单独验证回退路径时可以直接删。

## 换架构

```bash
./scripts/make-test-dist.sh --arch aarch64 --out dist/test-arm64
```

aarch64 的 `.deflate` 只能在 ARM 机器上加载，x86_64 上跑会退回纯 Java 下载。

## 数据隔离（测试别动真实存档）

默认用 `~/.minecraft` 与 `~/.forgotten-melody`。要隔离：

```bash
FM_HOME=/tmp/fm-lab ./swing/run.sh          # 启动器数据（配置/账号/实例/日志）
```

游戏目录（`.minecraft`）在界面里改「启动设置 → 游戏目录」，或者直接编辑
``\$FM_HOME/mclauncher.cfg``。

## 出处

界面与行为不是凭空来的，参考/借鉴的项目：

- **原版「忘却的旋律启动器」（MineCraft Launcher 5.31，mcsky.net）** —— 行为还原对象，
  逆向结论见仓库 `docs/逆向分析报告.md`
- **Voxel Launcher**（MIT，<https://gitee.com/flashybow2077/voxel-launcher>）—— 网页界面的
  页面结构、配色与交互来源；业务层是本项目自己写的
- **RTML**（GPL-3.0，<https://github.com/MEKCCK/RTML>）—— 终端界面模块的布局/配色参考
- 本项目：<https://github.com/yvwenjiang/forgotten-melody-launcher>（LGPL-3.0-or-later）
FMEOF
sed -i "s|@VERSION@|$VERSION|g; s|@ARCH@|$ARCH|g; s|@DATE@|$(date '+%F %T')|g" "$OUT/README.md"

say "完成：$(find "$OUT" -maxdepth 1 -mindepth 1 -type d | wc -l) 个界面目录"
for dir in "$OUT"/*/; do
    printf '   %-16s %s\n' "$(basename "$dir")" "$(du -sh "$dir" | cut -f1)"
done
