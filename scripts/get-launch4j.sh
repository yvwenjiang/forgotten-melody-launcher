#!/usr/bin/env bash
# 忘却的旋律启动器重制版 — Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
# 全文见项目根目录 LICENSE；第三方组件与原版素材的版权说明见 NOTICE。

# 下载并布置 Launch4j（无需安装），供 scripts/build.sh --exe 打包单文件 EXE。
#
# 产物：build/launch4j/
#   launch4j.jar  launch4j-core.jar  lib/{xstream,xmlpull,kxml2}.jar
#   head/  bin/  w32api/        （对应平台的 workdir，包含 windres/ld 与 PE 头）
#
# 所有文件来自 Maven Central（Launch4j 3.50），因此不需要访问 SourceForge。
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DEST="$ROOT/build/launch4j"
VER=3.50
BASE="https://repo1.maven.org/maven2"

case "$(uname -s)" in
    Darwin) WORKDIR="launch4j-$VER-workdir-mac.jar" ;;
    MINGW*|MSYS*|CYGWIN*) WORKDIR="launch4j-$VER-workdir-win32.jar" ;;
    *)
        case "$(uname -m)" in
            x86_64|amd64) WORKDIR="launch4j-$VER-workdir-linux64.jar" ;;
            *) WORKDIR="launch4j-$VER-workdir-linux.jar" ;;
        esac
        ;;
esac

mkdir -p "$DEST/lib"
fetch() {
    local path="$1" out="$2"
    if [[ -s "$out" ]]; then
        return
    fi
    echo "     下载 $(basename "$out")"
    if command -v python3 >/dev/null 2>&1; then
        python3 - "$BASE/$path" "$out" <<'PY'
import sys, urllib.request
url, out = sys.argv[1], sys.argv[2]
req = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0"})
open(out, "wb").write(urllib.request.urlopen(req, timeout=120).read())
PY
    else
        curl -fsSL -A "Mozilla/5.0" "$BASE/$path" -o "$out"
    fi
}

fetch "net/sf/launch4j/launch4j/$VER/launch4j-$VER.jar" "$DEST/launch4j.jar"
fetch "net/sf/launch4j/launch4j/$VER/launch4j-$VER-core.jar" "$DEST/launch4j-core.jar"
fetch "com/thoughtworks/xstream/xstream/1.4.20/xstream-1.4.20.jar" "$DEST/lib/xstream.jar"
fetch "xmlpull/xmlpull/1.1.3.1/xmlpull-1.1.3.1.jar" "$DEST/lib/xmlpull.jar"
fetch "net/sf/kxml/kxml2/2.3.0/kxml2-2.3.0.jar" "$DEST/lib/kxml2.jar"

WORK_JAR="$DEST/$WORKDIR"
# head/ 已经解好了就别再下载一次（每次重新下 20 MB，网络一抖整个构建就断）
if [[ ! -d "$DEST/head" ]]; then
    fetch "net/sf/launch4j/launch4j/$VER/$WORKDIR" "$WORK_JAR"
    TMP="$(mktemp -d)"
    (cd "$TMP" && unzip -q "$WORK_JAR")
    SRC="$(find "$TMP" -maxdepth 1 -type d -name "launch4j-$VER-workdir-*" | head -1)"
    cp -r "$SRC"/* "$DEST"/
    rm -rf "$TMP"
    chmod +x "$DEST/bin/"* 2>/dev/null || true
    rm -f "$WORK_JAR"
fi
echo "     Launch4j 就绪：$DEST"
