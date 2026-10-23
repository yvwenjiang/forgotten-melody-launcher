#!/usr/bin/env bash
# 生成「自带 Java 运行时」的 Windows 发行包（EXE + runtime\），并打成 zip。
#
#   用法：./scripts/build-bundled.sh
#   产物：dist/windows-bundled/{忘却的旋律.exe, runtime/}
#         dist/忘却的旋律-内置Java17-win64.zip
#
# 前置：先跑过 ./scripts/build.sh（需要 build/launcher.exe.jar 与 Launch4j）。
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
BUILD="$ROOT/build"
DIST="$ROOT/dist"
OUT="$DIST/windows-bundled"
JAR="$BUILD/launcher.exe.jar"
L4J="$BUILD/launch4j"

[[ -f "$JAR" ]] || { echo "!!! 缺少 $JAR，请先运行 ./scripts/build.sh" >&2; exit 1; }
"$ROOT/scripts/get-launch4j.sh" >/dev/null
"$ROOT/scripts/get-windows-jre.sh"

echo "== 组装 dist/windows-bundled =="
rm -rf "$OUT"
mkdir -p "$OUT"
cp -a "$BUILD/windows-runtime" "$OUT/runtime"

sed -e "s|<jar>launcher.exe.jar</jar>|<jar>$JAR</jar>|" \
    -e "s|<outfile>忘却的旋律.exe</outfile>|<outfile>$OUT/忘却的旋律.exe</outfile>|" \
    -e "s|<icon></icon>|<icon>$ROOT/assets/icon/mclauncher.ico</icon>|" \
    "$ROOT/scripts/launch4j-bundled.xml" > "$BUILD/launch4j-bundled.xml"
java -cp "$L4J/launch4j.jar:$L4J/launch4j-core.jar:$L4J/lib/xstream.jar:$L4J/lib/xmlpull.jar:$L4J/lib/kxml2.jar" \
    net.sf.launch4j.Main "$BUILD/launch4j-bundled.xml" 2>&1 \
    | grep -E "Successfully created|BuilderException|ExecException|Error" || true

if [[ ! -f "$OUT/忘却的旋律.exe" ]]; then
    echo "!!! EXE 生成失败" >&2
    exit 1
fi

echo "== 打包 zip =="
ZIP="$DIST/忘却的旋律-内置Java17-win64.zip"
rm -f "$ZIP"
# 没有 zip 命令行时用 Python 打包（保持一致的可复现结果）
python3 - "$DIST" "$ZIP" <<'PYZIP'
import os, sys, zipfile
base, out = sys.argv[1], sys.argv[2]
root = os.path.join(base, "windows-bundled")
with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
    for dirpath, _dirs, files in os.walk(root):
        for name in sorted(files):
            full = os.path.join(dirpath, name)
            rel = os.path.relpath(full, base).replace(os.sep, "/")
            info = zipfile.ZipInfo.from_file(full, rel)
            info.compress_type = zipfile.ZIP_DEFLATED
            with open(full, "rb") as fh:
                z.writestr(info, fh.read(), compresslevel=9)
PYZIP
EXE_SIZE=$(stat -c%s "$OUT/忘却的旋律.exe")
RT_SIZE=$(du -sm "$OUT/runtime" | cut -f1)
ZIP_SIZE=$(stat -c%s "$ZIP")
echo "     EXE            $EXE_SIZE B"
echo "     runtime/       ${RT_SIZE} MB"
echo "     zip            $ZIP_SIZE B（$(awk -v s="$ZIP_SIZE" 'BEGIN{printf "%.0f", s/1048576}') MB）"
echo "完成：$ZIP"
