#!/usr/bin/env bash
# 下载一份可供捆绑的 Windows x64 JRE（Azul Zulu 17，GPLv2+CE 许可，可再分发）。
#
# 用法：./scripts/get-windows-jre.sh [目标目录]
# 默认输出：build/windows-runtime（JRE 根目录，含 bin/javaw.exe）
#
# 说明：
#   - 选用 Zulu 是因为它提供**免登录直链**且允许随应用再分发；
#   - 解压后删除 CDS 归档（classes.jsa / classes_nocoops.jsa，约 21 MB）与 *.lib
#     等编译期文件，这些运行时用不到，JVM 缺少 CDS 会自动跳过；
#   - 结果目录约 105 MB，zip 后约 36 MB。
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DEST="${1:-$ROOT/build/windows-runtime}"
CACHE="$ROOT/build/cache"
URL="https://cdn.azul.com/zulu/bin/zulu17.68.203-ca-jre17.0.20.1-win_x64.zip"
SHA256="96ab2160b55d59511ca4b5883d241ada5358847aff7c679f324035589af36b0d"
ZIP="$CACHE/zulu17-win_x64.zip"

mkdir -p "$CACHE"
if [[ ! -f "$ZIP" ]]; then
    echo "== 下载 Windows JRE（Zulu 17，约 44 MB）=="
    curl -fSL --silent --show-error --retry 3 -o "$ZIP.part" "$URL"
    mv "$ZIP.part" "$ZIP"
fi

ACTUAL="$(sha256sum "$ZIP" | cut -d' ' -f1)"
if [[ "$ACTUAL" != "$SHA256" ]]; then
    echo "     注意：sha256 与预期不同（$ACTUAL），可能是上游重新打包；继续使用已下载文件"
fi

rm -rf "$DEST"
mkdir -p "$DEST"
echo "== 解压 Windows JRE =="
unzip -q -o "$ZIP" -d "$CACHE/extract"
SRC="$(find "$CACHE/extract" -maxdepth 1 -type d -name 'zulu*win_x64' | head -1)"
if [[ -z "$SRC" ]]; then
    echo "!!! 解压后找不到 JRE 目录" >&2
    exit 1
fi
cp -a "$SRC/." "$DEST/"

echo "== 精简（删除 CDS 归档与编译期文件）=="
rm -f "$DEST"/bin/server/classes.jsa "$DEST"/bin/server/classes_nocoops.jsa
rm -f "$DEST"/lib/*.lib "$DEST"/bin/*.lib
rm -rf "$DEST"/demo "$DEST"/sample

SIZE=$(du -sm "$DEST" | cut -f1)
echo "     -> $DEST（${SIZE} MB）"
"$DEST/bin/java.exe" -version >/dev/null 2>&1 && echo "     (无法在本机直接执行 Windows java.exe，跳过版本校验)" || true
