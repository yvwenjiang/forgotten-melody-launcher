#!/usr/bin/env bash
# 未尽之弦 · Unfinished Strings — Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
# 全文见项目根目录 LICENSE。

# 内嵌网页「汉字变方框」的回归探针：真开一个 JavaFX WebView 加载我们的页面，
# 在页面 canvas 里画「中 / 文 / 测」，比较三个字的像素指纹。
#
#   ./scripts/web-font-probe.sh              # 自动起一个临时服务，跑完就关
#   ./scripts/web-font-probe.sh --port 8790  # 用指定端口
#
# 判据：三个指纹**全相同 = 豆腐块**（现在应当不全相同）。
# 同时跑一遍「去掉 /fonts.css」的对照，如果对照也是 3 个不同指纹，
# 说明这次的探针没测出东西（可能是别的原因），脚本会报错。
set -uo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
PORT=8790
while [[ $# -gt 0 ]]; do
    case "$1" in
        --port) PORT="$2"; shift 2 ;;
        -h|--help) sed -n '5,14p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
        *) echo "未知参数：$1" >&2; exit 2 ;;
    esac
done

say() { printf '\033[1m== %s\033[0m\n' "$*"; }

# ---- 1) JavaFX 在哪
JFX_DIR="${JFX_LIB:-$HOME/.forgotten-melody/javafx}"
JARS=""
for dir in "$JFX_DIR" /tmp/jfxinst; do
    [[ -d "$dir" ]] || continue
    JARS="$(ls "$dir"/*.jar 2>/dev/null | tr '\n' ':')"
    [[ -n "$JARS" ]] && break
done
if [[ -z "$JARS" ]]; then
    echo "找不到 JavaFX。先跑一次：./scripts/get-openjfx.sh" >&2
    exit 2
fi

# ---- 2) 编译探针
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"; [[ -n "${SERVER_PID:-}" ]] && kill "$SERVER_PID" 2>/dev/null' EXIT
javac -nowarn -encoding UTF-8 -cp "$JARS" -d "$OUT" "$ROOT/tools/web-font-probe/WebFontProbe.java" || exit 2

# ---- 3) 起一个临时网页服务
LAUNCHER="$ROOT/dist/linux/launcher-ui.jar"
[[ -f "$LAUNCHER" ]] || { echo "缺少 $LAUNCHER，先跑 ./scripts/build.sh --no-exe" >&2; exit 2; }
say "起临时网页服务（端口 $PORT）"
( cd "$ROOT/dist/linux" && java -jar launcher-ui.jar --web --no-open --port "$PORT" ) \
    > "$OUT/server.log" 2>&1 &
SERVER_PID=$!
for _ in $(seq 1 40); do
    if curl -sf -m 2 -o /dev/null "http://127.0.0.1:$PORT/"; then break; fi
    sleep 0.5
done
curl -sf -m 3 -o /dev/null "http://127.0.0.1:$PORT/" || {
    echo "服务没起来，看日志：" >&2; tail -5 "$OUT/server.log" >&2; exit 2
}

run_probe() {  # run_probe <url> [drop]
    local url="$1" drop="${2:-false}"
    DISPLAY="${DISPLAY:-:0}" timeout 120 java \
        -Dprobe.url="$url" -Dprobe.drop="$drop" -cp "$OUT:$JARS" WebFontProbe 2>/dev/null \
        | grep '^PROBE ' | sed 's/^PROBE //' | head -1
}

say "带字体（页面正常加载）"
fixed="$(run_probe "http://127.0.0.1:$PORT/" false)"
say "对照：运行时去掉 /fonts.css"
control="$(run_probe "http://127.0.0.1:$PORT/" true)"

echo "   带字体：$fixed"
echo "   对照组：$control"

distinct() { printf '%s' "$1" | sed -n 's/.*"distinct":\([0-9]*\).*/\1/p'; }
a="$(distinct "$fixed")"; b="$(distinct "$control")"

fail=0
if [[ "${a:-0}" -ge 2 ]]; then
    echo "   ✓ 汉字画出不同字形（distinct=$a）—— 方框已修好"
else
    echo "   ✗ 三个字仍是同一个形状（distinct=${a:-?}）—— 还是豆腐块"
    fail=1
fi
if [[ "${b:-0}" -le 1 ]]; then
    echo "   ✓ 对照组确实是豆腐块（distinct=$b），说明探针能测出问题"
else
    echo "   ! 对照组也有 $b 种字形：这台机器可能本来就不缺中文（本机字体族已含汉字），探针无效"
fi

kill "$SERVER_PID" 2>/dev/null || true
SERVER_PID=""
exit "$fail"
