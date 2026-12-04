#!/usr/bin/env bash
# SPDX-License-Identifier: LGPL-3.0-or-later
# Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
# 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。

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
export PATH="$HOME/.cargo-fm/bin:$HOME/.cargo/bin:$TC/bin:$PATH"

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

    # 本机构建（x86_64）用和 build.sh 完全相同的「临时 crate + panic=immediate-abort」：
    # 只加 RUSTFLAGS 的 -C panic=immediate-abort 不会让 build-std 重新编 std，
    # 产物比 build.sh 的大 25%（563 960 vs 450 520 B），而两者会被写进同一个
    # dist/native/ 目录——谁后跑谁生效，属于"看不出来但会白白变大"的坑。
    local out="$SRC/target/$target/release/libmc_download.$ext"
    if [[ "$arch" == "x86_64" ]] && have rustup \
            && rustup run nightly rustc --version >/dev/null 2>&1; then
        local crate="$ROOT/build/nightly-crate-linux"
        rm -rf "$crate"
        mkdir -p "$crate"
        cp "$SRC/Cargo.toml" "$crate/" 2>/dev/null || true
        cp "$SRC/Cargo.lock" "$crate/" 2>/dev/null || true
        ln -sfn "$SRC/src" "$crate/src"
        python3 "$ROOT/scripts/nightly_manifest.py" "$crate/Cargo.toml" >/dev/null 2>&1 || true
        # immediate-abort 必须让 std 也用同一策略编译，所以这里**必须**带 build-std，
        # 否则报 "core was compiled with a panic strategy which is incompatible"。
        # 另外 force-unwind-tables=no 能再省一点（与 build.sh 保持一致）。
        if ( cd "$crate" && env CARGO_TARGET_DIR="$crate/target" \
                RUSTFLAGS="-C force-unwind-tables=no" \
                cargo +nightly build --release -Z build-std=std,panic_abort ) >/dev/null 2>&1 \
                && [[ -f "$crate/target/release/libmc_download.so" ]]; then
            sub "nightly build-std + immediate-abort（临时 crate）"
            cp -f "$crate/target/release/libmc_download.so" \
                "$OUT/mc_download-$VERSION-linux-$arch.so"
            sub "$(basename "$crate/target/release/libmc_download.so")  \
$(stat -c%s "$OUT/mc_download-$VERSION-linux-$arch.so") B"
            return 0
        fi
        sub "临时 crate 构建失败，退回 $target"
    fi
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
    # gnullvm 分支要用的 clang/lld 与 llvm-mingw 工具链
    local mingw; mingw="$(find "$TC" -maxdepth 1 -type d -name 'llvm-mingw-*' | head -1)"
    local cc="$TC/bin/${arch}-windows-gnu-cc"
    case "$arch" in
        x86_64)
            target="x86_64-pc-windows-gnullvm"
            ;;
        aarch64)
            target="aarch64-pc-windows-gnullvm"
            ;;
        *) echo "不支持的 Windows 架构：$arch" >&2; return 1 ;;
    esac

    # x86_64 有两条路：nightly 临时 crate（build-std + panic=immediate-abort）
    # 与现成的 MSVC 产物。**优先用现场编出来的那份**——"现成产物"可能是上次
    # 留下的旧二进制，按体积择优会挑中缺新功能的那个（我们踩过一次：
    # 315 392 B 的旧 DLL 比 411 136 B 的新 DLL 小，于是新符号全丢了）。
    if [[ "$arch" == "x86_64" ]]; then
        local nightly_crate="$SRC/../build/nightly-crate"
        local built="$nightly_crate/target-win/x86_64-pc-windows-msvc/release/mc_download.dll"
        if have rustup && rustup run nightly rustc --version >/dev/null 2>&1 \
                && [[ -d "$nightly_crate" ]] && command -v cargo-xwin >/dev/null 2>&1; then
            log "windows-x86_64 → nightly build-std + immediate-abort（cargo-xwin）"
            ( cd "$nightly_crate" && env -u RUSTFLAGS CARGO_TARGET_DIR="$nightly_crate/target-win" \
                cargo +nightly xwin build --release --target x86_64-pc-windows-msvc \
                -Z build-std=std,panic_abort ) >/dev/null 2>&1 || true
            if [[ -f "$built" ]]; then
                cp -f "$built" "$OUT/mc_download-$VERSION-windows-$arch.dll"
                sub "$(basename "$built")  $(stat -c%s "$OUT/mc_download-$VERSION-windows-$arch.dll") B"
                return 0
            fi
        fi
        dll_src="$SRC/target/x86_64-pc-windows-msvc/release/mc_download.dll"
        if [[ -f "$dll_src" ]]; then
            log "windows-x86_64 → 复用 MSVC 产物（注意：可能是旧版本）"
            cp -f "$dll_src" "$OUT/mc_download-$VERSION-windows-$arch.dll"
            sub "$(basename "$dll_src")  $(stat -c%s "$OUT/mc_download-$VERSION-windows-$arch.dll") B"
            return 0
        fi
        return 1
    fi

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
