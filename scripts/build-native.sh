#!/usr/bin/env bash
# 忘却的旋律启动器重制版 — Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
# 全文见项目根目录 LICENSE；第三方组件与原版素材的版权说明见 NOTICE。

# 编出 4 个平台组合的 Rust 下载核心，输出到 dist/native/。
#
#   ./scripts/build-native.sh              # linux-x86_64 / linux-aarch64 /
#                                          # windows-x86_64 / windows-aarch64
#   ./scripts/build-native.sh aarch64      # 只编 ARM64
#
# 产物命名：mc_download-<版本>-<os>-<arch>.{so,dll}
# 这些文件会作为**独立发行物**上传，同时被打进各发行包。
#
# 为什么要单独一个脚本：交叉编译的参数（zig / llvm-mingw / 目标架构的
# libcurl 头与库）非常啰嗦，混在 build.sh 里没人看得懂，也无法单独复现。
#
# 工具准备（都不需要 root）：
#   rustup（用户态装到 ~/.cargo-fm）+ 这些 target：
#       x86_64-unknown-linux-gnu   aarch64-unknown-linux-gnu
#       x86_64-pc-windows-gnullvm  aarch64-pc-windows-gnullvm
#   build/toolchain/zig/                  （aarch64 Linux 的 gcc/glibc/链接器）
#   build/toolchain/llvm-mingw-*/         （Windows gnullvm 的 clang/lld/sysroot）
#   build/toolchain/ala-arm64/usr/{include,lib}  （aarch64 的 libcurl + openssl）
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TC="$ROOT/build/toolchain"
OUT="$ROOT/dist/native"
SRC="$ROOT/native-rust"

VERSION="$(sed -n 's/.*LAUNCHER_VERSION = "\([^"]*\)".*/\1/p' \
    "$ROOT/launcher-java/core/src/main/java/com/forgottenmelody/mc/MinecraftLauncher.java")"
[[ -n "$VERSION" ]] || VERSION="10.0.0"

WANT="${1:-all}"

log() { echo -e "\033[1m== $*\033[0m"; }
sub() { echo "   $*"; }

export RUSTUP_HOME="${RUSTUP_HOME:-$HOME/.rustup-fm}"
export CARGO_HOME_RUSTUP="${CARGO_HOME_RUSTUP:-$HOME/.rustup-fm}"
# registry 缓存跟着系统 ~/.cargo 走（rustup 的 bin 单独在 ~/.cargo-fm/bin）
export CARGO_HOME="${CARGO_HOME:-$HOME/.cargo}"
export PATH="$HOME/.cargo-fm/bin:$TC/bin:$PATH"

RUSTFLAGS_SMALL="-Zunstable-options -C panic=immediate-abort"

mkdir -p "$OUT"

have() { command -v "$1" >/dev/null 2>&1; }

build_linux() {  # build_linux <arch>
    local arch="$1"
    local target ext=so
    case "$arch" in
        x86_64)  target="x86_64-unknown-linux-gnu" ;;
        aarch64) target="aarch64-unknown-linux-gnu" ;;
        *) echo "不支持的 Linux 架构：$arch" >&2; return 1 ;;
    esac
    local env_prefix=()
    local extra_env=()

    if [[ "$arch" == "aarch64" ]]; then
        [[ -x "$TC/bin/aarch64-linux-gnu-cc" ]] || {
            echo "缺 aarch64 交叉编译器：$TC/bin/aarch64-linux-gnu-cc" >&2; return 1; }
        [[ -d "$TC/ala-arm64/usr/lib" ]] || {
            echo "缺 aarch64 的 libcurl/openssl（$TC/ala-arm64）" >&2; return 1; }
        extra_env=(
            "CC_aarch64_unknown_linux_gnu=$TC/bin/aarch64-linux-gnu-cc"
            "AR_aarch64_unknown_linux_gnu=llvm-ar"
            "CARGO_TARGET_AARCH64_UNKNOWN_LINUX_GNU_LINKER=$TC/bin/aarch64-linux-gnu-cc"
            "CURL_LIB_DIR=$TC/ala-arm64/usr/lib"
            "CURL_INCLUDE_DIR=$TC/ala-arm64/usr/include"
            "OPENSSL_LIB_DIR=$TC/ala-arm64/usr/lib"
            "OPENSSL_INCLUDE_DIR=$TC/ala-arm64/usr/include"
            "PKG_CONFIG_ALLOW_CROSS=1"
            "OPENSSL_NO_PKG_CONFIG=1"
            "CURL_NO_PKG_CONFIG=1"
        )
    fi

    log "linux-$arch → $target"
    local out="$SRC/target/$target/release/libmc_download.$ext"
    # 优先 nightly + build-std（体积小 40% 左右），失败退回 stable
    if have rustup && rustup run nightly rustc --version >/dev/null 2>&1; then
        ( cd "$SRC" && env "${extra_env[@]}" RUSTFLAGS="$RUSTFLAGS_SMALL" \
            cargo +nightly build --release --target "$target" \
            -Z build-std=std,panic_abort ) >/dev/null 2>&1 \
            && sub "nightly build-std" \
            || { echo "   build-std 失败，退回 stable" >&2
                 ( cd "$SRC" && env "${extra_env[@]}" cargo +stable build --release --target "$target" ) >/dev/null 2>&1 || return 1; }
    else
        ( cd "$SRC" && env "${extra_env[@]}" cargo build --release --target "$target" ) >/dev/null 2>&1 || return 1
    fi
    [[ -f "$out" ]] || { echo "   没产出 $out" >&2; return 1; }
    cp -f "$out" "$OUT/mc_download-$VERSION-linux-$arch.$ext"
    sub "$(basename "$out")  $(stat -c%s "$OUT/mc_download-$VERSION-linux-$arch.$ext") B"
}

build_windows() {  # build_windows <arch>
    local arch="$1"
    local target nsis_arch dll_src
    case "$arch" in
        x86_64)
            target="x86_64-pc-windows-gnullvm"
            ;;
        aarch64)
            target="aarch64-pc-windows-gnullvm"
            ;;
        *) echo "不支持的 Windows 架构：$arch" >&2; return 1 ;;
    esac

    # x86_64 有两条路：
    #   1) nightly 临时 crate：build-std + panic=immediate-abort（去 panic/格式化代码）
    #   2) 现成的 MSVC 产物（可能是旧版，也可能更大）
    # **按字节数择优**，不要凭感觉选：加了内容服务之后，同样的源码
    #   纯 MSVC 构建 561 664 B、build-std 构建 411 136 B，相差 150 KB。
    if [[ "$arch" == "x86_64" ]]; then
        local best=""
        local nightly_crate="$SRC/../build/nightly-crate"
        if have rustup && rustup run nightly rustc --version >/dev/null 2>&1 \
                && [[ -d "$nightly_crate" ]] && command -v cargo-xwin >/dev/null 2>&1; then
            log "windows-x86_64 → nightly build-std + immediate-abort（cargo-xwin）"
            ( cd "$nightly_crate" && env -u RUSTFLAGS CARGO_TARGET_DIR="$nightly_crate/target-win" \
                cargo +nightly xwin build --release --target x86_64-pc-windows-msvc \
                -Z build-std=std,panic_abort ) >/dev/null 2>&1 || true
            local built="$nightly_crate/target-win/x86_64-pc-windows-msvc/release/mc_download.dll"
            [[ -f "$built" ]] && best="$built"
        fi
        dll_src="$SRC/target/x86_64-pc-windows-msvc/release/mc_download.dll"
        if [[ -f "$dll_src" ]]; then
            if [[ -z "$best" ]] || [[ "$(stat -c%s "$dll_src")" -lt "$(stat -c%s "$best")" ]]; then
                best="$dll_src"
            fi
        fi
        if [[ -n "$best" ]]; then
            cp -f "$best" "$OUT/mc_download-$VERSION-windows-$arch.dll"
            sub "$(basename "$best")  $(stat -c%s "$OUT/mc_download-$VERSION-windows-$arch.dll") B"
            return 0
        fi
    fi

    local mingw
    mingw="$(find "$TC" -maxdepth 1 -type d -name 'llvm-mingw-*' | head -1)"
    [[ -n "$mingw" ]] || { echo "缺 llvm-mingw（$TC/llvm-mingw-*）" >&2; return 1; }
    local cc="$TC/bin/$([[ "$arch" == "aarch64" ]] && echo aarch64 || echo x86_64)-windows-gnu-cc"
    [[ -x "$cc" ]] || { echo "缺包装脚本 $cc" >&2; return 1; }

    log "windows-$arch → $target"
    local upper; upper="$(echo "$arch" | tr 'a-z' 'A-Z')"
    local out="$SRC/target/$target/release/mc_download.dll"
    local envs=(
        "CC_${arch}_pc_windows_gnullvm=$cc"
        "AR_${arch}_pc_windows_gnullvm=$mingw/bin/llvm-ar"
        "CARGO_TARGET_${upper}_PC_WINDOWS_GNULLVM_LINKER=$cc"
        "PATH=$mingw/bin:$PATH"
    )
    if have rustup && rustup run nightly rustc --version >/dev/null 2>&1; then
        ( cd "$SRC" && env "${envs[@]}" PATH="$mingw/bin:$PATH" RUSTFLAGS="$RUSTFLAGS_SMALL" \
            cargo +nightly build --release --target "$target" -Z build-std=std,panic_abort ) >/dev/null 2>&1 \
            && sub "nightly build-std" \
            || { echo "   build-std 失败，退回 stable" >&2
                 ( cd "$SRC" && env "${envs[@]}" cargo +stable build --release --target "$target" ) >/dev/null 2>&1 || return 1; }
    else
        ( cd "$SRC" && env "${envs[@]}" cargo build --release --target "$target" ) >/dev/null 2>&1 || return 1
    fi
    [[ -f "$out" ]] || { echo "   没产出 $out" >&2; return 1; }
    cp -f "$out" "$OUT/mc_download-$VERSION-windows-$arch.dll"
    sub "$(basename "$out")  $(stat -c%s "$OUT/mc_download-$VERSION-windows-$arch.dll") B"
}

case "$WANT" in
    all)                build_linux x86_64; build_linux aarch64; build_windows x86_64; build_windows aarch64 ;;
    x86_64)             build_linux x86_64; build_windows x86_64 ;;
    aarch64|arm64)      build_linux aarch64; build_windows aarch64 ;;
    linux)              build_linux x86_64; build_linux aarch64 ;;
    windows)            build_windows x86_64; build_windows aarch64 ;;
    linux-x86_64)       build_linux x86_64 ;;
    linux-aarch64)      build_linux aarch64 ;;
    windows-x86_64)     build_windows x86_64 ;;
    windows-aarch64)    build_windows aarch64 ;;
    *) echo "用法：$0 [all|x86_64|aarch64|linux|windows|linux-aarch64|...]" >&2; exit 2 ;;
esac

log "dist/native"
( cd "$OUT" && ls -la --time-style=+ | awk 'NR>3 && NF>=5 {printf "   %-42s %10d B\n", $6, $5}' )
