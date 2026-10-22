#!/usr/bin/env bash
# 忘却的旋律启动器 · Linux/macOS 构建脚本（用于开发联调与体积校验）
# 串联：Rust (cargo) → Maven (shade/ProGuard/femtojar) → Launch4j（若可用）
#
# 用法：
#   ./scripts/build.sh                 # 完整流水线（proguard + femtojar）
#   ./scripts/build.sh --no-proguard   # 跳过 ProGuard
#   ./scripts/build.sh --no-femtojar   # 跳过 femtojar
#   ./scripts/build.sh --skip-launch4j # 不生成 EXE
#
# 说明：最终 Windows EXE 请用 Windows 上的 build.ps1（需要 MSVC 工具链）。
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DIST="$ROOT/dist"
mkdir -p "$DIST"

USE_PROGUARD=1
USE_FEMTOJAR=1
DO_LAUNCH4J=1
for a in "$@"; do
    case "$a" in
        --no-proguard)   USE_PROGUARD=0 ;;
        --no-femtojar)   USE_FEMTOJAR=0 ;;
        --skip-launch4j) DO_LAUNCH4J=0 ;;
    esac
done

echo "== [1/4] 构建 Rust 下载核心 =="
# build-std：用 nightly 重新编译 std（opt-level=z + panic=abort），
# Windows DLL 由 366 KB 降到约 307 KB。没有 nightly/rust-src 时退回稳定版构建。
RUST_ARGS=(build --release)
CARGO_CMD=(cargo)
if rustup toolchain list 2>/dev/null | grep -q nightly \
        && rustup component list --toolchain nightly 2>/dev/null | grep -q "rust-src (installed)"; then
    CARGO_CMD=(rustup run nightly cargo)
    RUST_ARGS=(build --release -Z build-std=std,panic_abort)
    echo "     使用 nightly build-std 以缩小体积"
else
    echo "     !!! 未安装 nightly + rust-src，使用稳定版构建（体积略大）"
fi
# 非 Windows 目标可以去掉 .eh_frame 展开表（约省 16% 体积）；MSVC 目标不允许关闭。
case "$OSTYPE" in
    msys*|cygwin*) : ;;
    *) export RUSTFLAGS="${RUSTFLAGS:-} -C force-unwind-tables=no" ;;
esac
(cd "$ROOT/native-rust" && "${CARGO_CMD[@]}" "${RUST_ARGS[@]}")

# 平台相关库名：Windows=.dll / macOS=.dylib / Linux=.so
case "$OSTYPE" in
    msys*|cygwin*) LIB="mc_download.dll" ;;
    darwin*)       LIB="libmc_download.dylib" ;;
    *)             LIB="libmc_download.so" ;;
esac
cp "$ROOT/native-rust/target/release/$LIB" "$DIST/$LIB"
echo "     -> $DIST/$LIB"

echo "== [2/4] 构建 Java (无 Maven 时的本地路径) =="
if ! command -v mvn >/dev/null 2>&1; then
    echo "     未找到 Maven，使用 javac + scripts/packjar.py 本地打包"
    CLASSES="$ROOT/build/classes"
    rm -rf "$CLASSES"
    mkdir -p "$CLASSES"
    (cd "$ROOT/launcher-java/src/main/java" \
        && javac --release 8 -g:none -encoding UTF-8 -d "$CLASSES" $(find . -name '*.java'))
    python3 "$ROOT/scripts/packjar.py" "$CLASSES" \
        "$ROOT/launcher-java/src/main/resources" "$DIST/launcher.jar"
    echo "     -> $DIST/launcher.jar"
    if [[ "$DO_LAUNCH4J" -eq 1 ]]; then
        if command -v launch4j >/dev/null 2>&1; then
            (cd "$DIST" && launch4j "$ROOT/scripts/launch4j.xml")
            echo "     -> $DIST/忘却的旋律.exe"
        else
            echo "     !!! 未找到 launch4j，跳过 EXE 生成（可在 dist/ 下手动运行）"
        fi
    fi
    echo "== [3/4] 体积校验 =="
    TOTAL=0
    for f in "忘却的旋律.exe" "launcher.jar" "$LIB"; do
        if [[ -f "$DIST/$f" ]]; then
            SZ=$(stat -c%s "$DIST/$f" 2>/dev/null || stat -f%z "$DIST/$f")
            TOTAL=$((TOTAL + SZ))
            printf "%-24s %10s B\n" "$f" "$SZ"
        fi
    done
    printf "%-24s %10s B\n" "合计" "$TOTAL"
    if [[ "$TOTAL" -gt 1048576 ]]; then
        echo "!!! 超过 1 MB 预算，请按白皮书 6.1 回退"
    else
        echo "体积在 1 MB 预算内 ✓"
    fi
    exit 0
fi

echo "== [2/4] 构建 Java (Maven) =="
PROFILES=()
[[ "$USE_PROGUARD" -eq 1 ]] && PROFILES+=(proguard)
[[ "$USE_FEMTOJAR" -eq 1 ]] && PROFILES+=(femtojar)
if [[ "${#PROFILES[@]}" -gt 0 ]]; then
    MVN_PROFILES="-P$(IFS=,; echo "${PROFILES[*]}")"
    if [[ "$USE_PROGUARD" -eq 1 ]] && java -version 2>&1 | grep -qE '"9\.|"1[0-9]\.|"2[0-9]\.'; then
        echo "     !!! 警告：ProGuard 需要 JDK 8 的 rt.jar；当前 JDK 9+ 下会失败。"
        echo "     !!! 请改用 --no-proguard，或在 JDK 8 下执行，或将 proguard.pro 的 libs 切换为 jmods。"
    fi
else
    MVN_PROFILES=""
fi
(cd "$ROOT/launcher-java" && mvn -q clean package $MVN_PROFILES)
cp "$ROOT/launcher-java/target/launcher.jar" "$DIST/launcher.jar"
echo "     -> $DIST/launcher.jar"

echo "== [3/4] Launch4j 生成 EXE =="
if [[ "$DO_LAUNCH4J" -eq 1 ]]; then
    if command -v launch4j >/dev/null 2>&1; then
        (cd "$DIST" && launch4j "$ROOT/scripts/launch4j.xml")
        echo "     -> $DIST/忘却的旋律.exe"
    else
        echo "     !!! 未找到 launch4j，跳过 EXE 生成（可在 dist/ 下手动运行）"
    fi
fi

echo "== [4/4] 体积校验 =="
TOTAL=0
for f in "忘却的旋律.exe" "launcher.jar" "$LIB"; do
    if [[ -f "$DIST/$f" ]]; then
        SZ=$(stat -c%s "$DIST/$f" 2>/dev/null || stat -f%z "$DIST/$f")
        TOTAL=$((TOTAL + SZ))
        printf "%-24s %10s B\n" "$f" "$SZ"
    fi
done
printf "%-24s %10s B\n" "合计" "$TOTAL"
if [[ "$TOTAL" -gt 1048576 ]]; then
    echo "!!! 超过 1 MB 预算，请按白皮书 6.1 回退"
else
    echo "体积在 1 MB 预算内 ✓"
fi
