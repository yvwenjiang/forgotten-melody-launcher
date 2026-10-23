#!/usr/bin/env bash
# 忘却的旋律启动器 · Linux/macOS 构建脚本
#
#   ./scripts/build.sh                 # Rust 核心 + Java JAR + 单文件 Windows EXE
#   ./scripts/build.sh --no-exe        # 不生成 EXE（只出 JAR 与原生库）
#
# 产物：
#   dist/linux/launcher.jar  dist/linux/libmc_download.so  dist/linux/run.sh
#   dist/windows/忘却的旋律.exe           （单文件：JAR + DLL + 图标全部内嵌）
#
# 说明：单文件 EXE 由 Launch4j 3.50 生成（首次会自动从 Maven Central 下载到 build/launch4j）。
set -euo pipefail

# 优先使用 rustup 管理的工具链（系统 cargo 可能没有 nightly/build-std）
if [[ -x "$HOME/.cargo/bin/rustup" ]]; then
    export PATH="$HOME/.cargo/bin:$PATH"
    export RUSTUP_HOME="${RUSTUP_HOME:-$HOME/.rustup}"
    export CARGO_HOME="${CARGO_HOME:-$HOME/.cargo}"
fi

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DIST="$ROOT/dist"
BUILD="$ROOT/build"
mkdir -p "$DIST/linux" "$DIST/windows" "$BUILD"

DO_EXE=1
for a in "$@"; do
    case "$a" in
        --no-exe|--skip-launch4j) DO_EXE=0 ;;
    esac
done

case "$OSTYPE" in
    msys*|cygwin*) LIB="mc_download.dll" ;;
    darwin*)       LIB="libmc_download.dylib" ;;
    *)             LIB="libmc_download.so" ;;
esac

echo "== [1/5] 构建 Rust 下载核心 =="
NIGHTLY=0
if rustup toolchain list 2>/dev/null | grep -q nightly \
        && rustup component list --toolchain nightly 2>/dev/null | grep -qE "rust-src.*\(installed\)"; then
    NIGHTLY=1
fi
NIGHTLY_CRATE="$BUILD/nightly-crate"
if [[ "$NIGHTLY" -eq 1 ]]; then
    # panic = "immediate-abort" 去掉整块 panic/格式化代码（.so 可减半），
    # 该策略需要 nightly + cargo-features，因此用临时 crate 清单构建。
    rm -rf "$NIGHTLY_CRATE"
    mkdir -p "$NIGHTLY_CRATE"
    cp "$ROOT/native-rust/Cargo.toml" "$NIGHTLY_CRATE/"
    cp "$ROOT/native-rust/Cargo.lock" "$NIGHTLY_CRATE/" 2>/dev/null || true
    ln -s "$ROOT/native-rust/src" "$NIGHTLY_CRATE/src"
    python3 "$ROOT/scripts/nightly_manifest.py" "$NIGHTLY_CRATE/Cargo.toml"
    echo "     使用 nightly build-std + panic=immediate-abort"
else
    echo "     !!! 未安装 nightly + rust-src，使用稳定版构建（体积略大）"
fi
RUST_ARGS=(build --release)
CARGO_CMD=(cargo)
if [[ "$NIGHTLY" -eq 1 ]]; then
    CARGO_CMD=(rustup run nightly cargo)
    RUST_ARGS=(build --release -Z build-std=std,panic_abort)
fi
case "$OSTYPE" in
    msys*|cygwin*) : ;;
    *) export RUSTFLAGS="${RUSTFLAGS:-} -C force-unwind-tables=no" ;;
esac
if [[ "$NIGHTLY" -eq 1 ]]; then
    (cd "$NIGHTLY_CRATE" && "${CARGO_CMD[@]}" "${RUST_ARGS[@]}")
    cp "$NIGHTLY_CRATE/target/release/$LIB" "$DIST/linux/$LIB"
else
    (cd "$ROOT/native-rust" && "${CARGO_CMD[@]}" "${RUST_ARGS[@]}")
    cp "$ROOT/native-rust/target/release/$LIB" "$DIST/linux/$LIB"
fi
echo "     -> dist/linux/$LIB"

# Linux/macOS 发行目录不再放未压缩的 .so：压成 .deflate（221 KB → 约 90 KB），
# 运行时由 NativeCore 解到缓存目录再 System.load。
python3 "$ROOT/scripts/deflate.py" "$DIST/linux/$LIB" "$DIST/linux/$LIB.deflate"
rm -f "$DIST/linux/$LIB"

echo "== [2/5] 编译 Java（--release 8 -g:none） =="
CLASSES="$BUILD/classes"
rm -rf "$CLASSES"
mkdir -p "$CLASSES"
(cd "$ROOT/launcher-java/src/main/java" \
    && javac --release 8 -g:none -encoding UTF-8 -d "$CLASSES" $(find . -name '*.java'))
echo "     OK"

echo "== [3/5] 打包 JAR（classes.bin + 资源） =="
python3 "$ROOT/scripts/packjar.py" "$CLASSES" \
    "$ROOT/launcher-java/src/main/resources" "$DIST/linux/launcher.jar"
WIN_NATIVE="$BUILD/native-windows"
mkdir -p "$WIN_NATIVE"
if [[ -f "$DIST/windows/mc_download.dll" ]]; then
    mv -f "$DIST/windows/mc_download.dll" "$WIN_NATIVE/mc_download.dll"
fi
# 单文件 EXE 不再需要散落的 jar / bat
rm -f "$DIST/windows/launcher.jar" "$DIST/windows/run.bat"

echo "== [4/5] 打包单文件 EXE（JAR + DLL 全部内嵌） =="
if [[ "$DO_EXE" -eq 1 ]]; then
    # 每次都重新交叉编译：否则改了 Rust 核心后 EXE 里还是上一版的旧 DLL
    # （只在 cargo-xwin 不可用且已有旧 DLL 时才复用）。
    FORCE_WIN=1
    if [[ "$FORCE_WIN" -eq 1 ]] || [[ ! -f "$WIN_NATIVE/mc_download.dll" ]]; then
        if command -v cargo-xwin >/dev/null 2>&1; then
            echo "     交叉编译 Windows DLL（cargo-xwin）"
            if [[ "$NIGHTLY" -eq 1 ]]; then
                (cd "$NIGHTLY_CRATE" && env -u RUSTFLAGS rustup run nightly cargo-xwin build \
                    --release --target x86_64-pc-windows-msvc -Z build-std=std,panic_abort)
                cp "$NIGHTLY_CRATE/target/x86_64-pc-windows-msvc/release/mc_download.dll" \
                    "$WIN_NATIVE/mc_download.dll"
            else
                (cd "$ROOT/native-rust" && cargo xwin build --release \
                    --target x86_64-pc-windows-msvc)
                cp "$ROOT/native-rust/target/x86_64-pc-windows-msvc/release/mc_download.dll" \
                    "$WIN_NATIVE/mc_download.dll"
            fi
        fi
    fi
    if [[ -f "$WIN_NATIVE/mc_download.dll" ]]; then
        python3 "$ROOT/scripts/packjar.py" "$CLASSES" \
            "$ROOT/launcher-java/src/main/resources" "$BUILD/launcher.exe.jar" \
            --native="$WIN_NATIVE/mc_download.dll"
        "$ROOT/scripts/get-launch4j.sh"
        L4J="$BUILD/launch4j"
        sed -e "s|<jar>launcher.exe.jar</jar>|<jar>$BUILD/launcher.exe.jar</jar>|" \
            -e "s|<outfile>忘却的旋律.exe</outfile>|<outfile>$DIST/windows/忘却的旋律.exe</outfile>|" \
            -e "s|<icon>assets/original/mclauncher.ico</icon>|<icon>$ROOT/assets/icon/mclauncher.ico</icon>|" \
            "$ROOT/scripts/launch4j-single.xml" > "$BUILD/launch4j-single.xml"
        java -cp "$L4J/launch4j.jar:$L4J/launch4j-core.jar:$L4J/lib/xstream.jar:$L4J/lib/xmlpull.jar:$L4J/lib/kxml2.jar" \
            net.sf.launch4j.Main "$BUILD/launch4j-single.xml" 2>&1 \
            | grep -E "Successfully created|BuilderException|ExecException|Error" || true
        if [[ -f "$DIST/windows/忘却的旋律.exe" ]]; then
            # 发行文件上带作者署名（同一个文件，两个名字，方便传播时一眼认出）
            cp -f "$DIST/windows/忘却的旋律.exe" "$DIST/windows/忘却的旋律 · 大肥鱼版.exe"
            echo "     -> dist/windows/忘却的旋律.exe"
            echo "     -> dist/windows/忘却的旋律 · 大肥鱼版.exe"
        else
            echo "     !!! EXE 生成失败（见上面的 Launch4j 输出）"
        fi
    else
        echo "     !!! 缺少 Windows 原生库，跳过单 EXE"
    fi
else
    echo "     已跳过（--no-exe）"
fi

echo "== [5/5] 体积校验 =="
size_of() { stat -c%s "$1" 2>/dev/null || stat -f%z "$1"; }
WIN_TOTAL=0
LINUX_TOTAL=0
if [[ -f "$DIST/windows/忘却的旋律.exe" ]]; then
    SZ=$(size_of "$DIST/windows/忘却的旋律.exe")
    WIN_TOTAL=$((WIN_TOTAL + SZ))
    printf "%-34s %10s B\n" "dist/windows/忘却的旋律.exe" "$SZ"
fi
for f in "launcher.jar" "$LIB.deflate" "run.sh"; do
    if [[ -f "$DIST/linux/$f" ]]; then
        SZ=$(size_of "$DIST/linux/$f")
        LINUX_TOTAL=$((LINUX_TOTAL + SZ))
        printf "%-34s %10s B\n" "dist/linux/$f" "$SZ"
    fi
done
printf "%-34s %10s B\n" "Windows 单文件合计" "$WIN_TOTAL"
printf "%-34s %10s B\n" "Linux 合计" "$LINUX_TOTAL"
STATUS=0
[[ "$WIN_TOTAL" -gt 1048576 ]] && { echo "!!! Windows EXE 超过 1 MB 预算"; STATUS=1; }
[[ "$LINUX_TOTAL" -gt 1048576 ]] && { echo "!!! Linux 发行物超过 1 MB 预算"; STATUS=1; }
[[ "$STATUS" -eq 0 ]] && echo "体积均在 1 MB 预算内 ✓"
