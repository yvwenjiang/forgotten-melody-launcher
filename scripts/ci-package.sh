#!/usr/bin/env bash
# SPDX-License-Identifier: LGPL-3.0-or-later
# Copyright (C) 2025 yvwenjiang 及贡献者
#
# GitHub Actions 发行归档入口。只读取已构建的 dist/ 文件，不把生成物写回 Git。

set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
VERSION="$(sed -n 's/.*LAUNCHER_VERSION = "\([^"]*\)".*/\1/p' \
    "$ROOT/launcher-java/core/src/main/java/com/forgottenmelody/mc/MinecraftLauncher.java")"
[[ -n "$VERSION" ]] || { echo "读不到 LAUNCHER_VERSION" >&2; exit 1; }

OUT="${1:-$ROOT/build/ci-release}"
rm -rf "$OUT"
mkdir -p "$OUT"

require_file() {
    [[ -f "$1" ]] || { echo "缺少构建文件：$1" >&2; exit 1; }
}

archive_tree() {
    local flavor="$1"
    local tree="$OUT/tree/unfinished-strings-${flavor}-${VERSION}-linux-x86_64"
    local archive="$OUT/unfinished-strings-${flavor}-${VERSION}-linux-x86_64.tar.gz"
    rm -rf "$tree"
    mkdir -p "$tree"
    cp "$ROOT/dist/linux/launcher-core.jar" "$tree/"
    cp "$ROOT/dist/linux/libmc_download.so.deflate" "$tree/"
    case "$flavor" in
        swing)
            cp "$ROOT/dist/linux/launcher-ui.jar" "$tree/"
            cp "$ROOT/dist/linux/launcher.jar" "$tree/"
            cat > "$tree/run.sh" <<'EOF'
#!/usr/bin/env bash
set -eu
cd -- "$(dirname -- "$0")"
exec "${FM_JAVA:-java}" -Xms16m -Xmx256m -XX:+UseSerialGC \\
    -Djava.library.path=. -jar launcher.jar "$@"
EOF
            ;;
        tui)
            cp "$ROOT/dist/modules/rtml-tui.jar" "$tree/"
            cp "$ROOT/dist/modules/run-rtml-tui.sh" "$tree/run.sh"
            ;;
        web)
            cp "$ROOT/dist/modules/voxel-web.jar" "$tree/"
            cp "$ROOT/dist/modules/run-voxel-web.sh" "$tree/run.sh"
            ;;
        core-service)
            cat > "$tree/run.sh" <<'EOF'
#!/usr/bin/env bash
set -eu
cd -- "$(dirname -- "$0")"
exec "${FM_JAVA:-java}" -Xms16m -Xmx256m -XX:+UseSerialGC \
    -Djava.library.path=. -jar launcher-core.jar --core-service "${1:-127.0.0.1:0}"
EOF
            ;;
        *) echo "未知界面：$flavor" >&2; exit 2 ;;
    esac
    chmod +x "$tree/run.sh"
    tar -C "$OUT/tree" -czf "$archive" "$(basename "$tree")"
    rm -rf "$tree"
}

require_file "$ROOT/dist/linux/launcher-core.jar"
require_file "$ROOT/dist/linux/launcher-ui.jar"
require_file "$ROOT/dist/linux/launcher.jar"
require_file "$ROOT/dist/modules/rtml-tui.jar"
require_file "$ROOT/dist/modules/voxel-web.jar"
require_file "$ROOT/dist/modules/run-rtml-tui.sh"
require_file "$ROOT/dist/modules/run-voxel-web.sh"

archive_tree swing
archive_tree tui
archive_tree web
archive_tree core-service

PLUGIN_REPO="${PLUGIN_REPO:-https://github.com/yvwenjiang/forgotten-melody-plugins.git}"
PLUGIN_DIR="${PLUGIN_DIR:-$ROOT/build/ci-plugins}"
if [[ ! -f "$PLUGIN_DIR/plugins/terracotta-play/plugin.json" ]]; then
    rm -rf "$PLUGIN_DIR"
    git clone --depth=1 "$PLUGIN_REPO" "$PLUGIN_DIR"
fi
PLUGIN_VERSION="$(python3 - "$PLUGIN_DIR/plugins/terracotta-play/plugin.json" <<'PY'
import json
import sys
with open(sys.argv[1], encoding="utf-8") as handle:
    print(json.load(handle)["version"])
PY
)"
PLUGIN_ZIP="$OUT/terracotta-play-${PLUGIN_VERSION}.zip"
python3 - "$PLUGIN_DIR" "$PLUGIN_ZIP" <<'PY'
import pathlib
import sys
import zipfile

root = pathlib.Path(sys.argv[1]) / "plugins" / "terracotta-play"
out = pathlib.Path(sys.argv[2])
with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as archive:
    for name in ("plugin.json", "main.py"):
        source = root / name
        if not source.is_file():
            raise SystemExit("缺少插件文件：" + str(source))
        archive.write(source, "terracotta-play/" + name)
PY

(
    cd "$OUT"
    find . -maxdepth 1 -type f ! -name SHA256SUMS -print0 | sort -z | xargs -0 sha256sum > SHA256SUMS
)
echo "发行归档已生成：$OUT"
cat "$OUT/SHA256SUMS"
