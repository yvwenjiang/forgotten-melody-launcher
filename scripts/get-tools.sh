#!/usr/bin/env bash
# 忘却的旋律启动器重制版 — Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
# 全文见项目根目录 LICENSE；第三方组件与原版素材的版权说明见 NOTICE。

# 取打包用的外部工具到 build/toolchain/（**不需要 root**）。
#
#   ./scripts/get-tools.sh rpm       # rpmbuild（Arch 包 + 依赖链）
#   ./scripts/get-tools.sh nsis      # NSIS 3.10（Windows 版，用 wine 跑 makensis）
#   ./scripts/get-tools.sh jre       # Temurin JRE 8 x64（Windows 安装包自带运行时）
#   ./scripts/get-tools.sh appimage  # appimagetool（解包运行，不需要 FUSE）
#   ./scripts/get-tools.sh all
#
# 为什么自己下工具而不是 apt/dnf/pacman -S：这些机器上都没有 root。
# Arch 的包是 .pkg.tar.zst，用 bsdtar 直接解到本地前缀即可；rpm-tools 需要
# 一套较旧的 nettle（libnettle.so.8），所以从 archive.archlinux.org 取 3.x。
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TC="$ROOT/build/toolchain"
mkdir -p "$TC"

ARCH_MIRROR_MAIN="https://mirrors.ustc.edu.cn/archlinux"
ARCH_MIRROR_ARCHIVE="https://archive.archlinux.org/packages"
NSIS_VER="3.10"

log() { echo "[tools] $*"; }

fetch() {  # fetch <url> <输出文件>
    local url="$1" out="$2"
    if [[ -s "$out" ]]; then
        log "已存在：$(basename "$out")"
        return 0
    fi
    log "下载 $(basename "$out")"
    curl -fL --retry 3 --connect-timeout 20 -o "$out.part" "$url"
    mv -f "$out.part" "$out"
}

arch_pkg() {  # arch_pkg <repo> <文件名>
    local repo="$1" file="$2"
    fetch "$ARCH_MIRROR_MAIN/$repo/os/x86_64/$file" "$TC/$file"
    bsdtar -xf "$TC/$file" -C "$TC"
}

get_rpm() {
    if [[ -x "$TC/usr/bin/rpmbuild" ]]; then
        log "rpmbuild 就绪"
        return 0
    fi
    arch_pkg extra "rpm-tools-6.0.1-2-x86_64.pkg.tar.zst"
    arch_pkg extra "rpm-sequoia-1.10.3-1-x86_64.pkg.tar.zst"
    # rpm-tools 链接的是 nettle 3.x（.so.8），Arch 现装的是 4.x（.so.9）
    fetch "$ARCH_MIRROR_ARCHIVE/n/nettle/nettle-3.10.2-1-x86_64.pkg.tar.zst" \
        "$TC/nettle-3.10.2-1-x86_64.pkg.tar.zst"
    bsdtar -xf "$TC/nettle-3.10.2-1-x86_64.pkg.tar.zst" -C "$TC" usr/lib
    LD_LIBRARY_PATH="$TC/usr/lib" "$TC/usr/bin/rpmbuild" --version >/dev/null
    log "rpmbuild 就绪（$(LD_LIBRARY_PATH="$TC/usr/lib" "$TC/usr/bin/rpmbuild" --version)）"
}

get_nsis() {
    if [[ -f "$TC/nsis/nsis-$NSIS_VER/Bin/makensis.exe" ]]; then
        log "NSIS 就绪"
        return 0
    fi
    fetch "https://downloads.sourceforge.net/project/nsis/NSIS%203/$NSIS_VER/nsis-$NSIS_VER.zip" \
        "$TC/nsis-$NSIS_VER.zip"
    rm -rf "$TC/nsis" && mkdir -p "$TC/nsis"
    bsdtar -xf "$TC/nsis-$NSIS_VER.zip" -C "$TC/nsis"
    log "NSIS 解包完成（用 wine 执行 Bin/makensis.exe）"
}

get_jre() {
    local zip="$TC/jre8-win64.zip"
    if [[ -s "$zip" ]]; then
        log "已存在：$(basename "$zip")"
        return 0
    fi
    # Adoptium 官方 API：最新 GA 的 Temurin 8 JRE，Windows x64
    log "下载 Temurin JRE 8 (Windows x64)，约 40 MB"
    curl -fL --retry 3 --connect-timeout 20 \
        -o "$zip.part" \
        "https://api.adoptium.net/v3/binary/latest/8/ga/windows/x64/jre/hotspot/normal/eclipse"
    mv -f "$zip.part" "$zip"
    command -v sha256sum >/dev/null && sha256sum "$zip" | tee "$zip.sha256"
}

get_appimage() {
    local tool="$TC/appimagetool.AppImage"
    if [[ -x "$tool" ]]; then
        log "appimagetool 就绪"
        return 0
    fi
    fetch "https://github.com/AppImage/appimagetool/releases/download/continuous/appimagetool-x86_64.AppImage" \
        "$tool"
    chmod +x "$tool"
    APPIMAGE_EXTRACT_AND_RUN=1 "$tool" --version >/dev/null
    log "appimagetool 就绪"
}

case "${1:-all}" in
    rpm)      get_rpm ;;
    nsis)     get_nsis ;;
    jre)      get_jre ;;
    appimage) get_appimage ;;
    all)      get_rpm; get_nsis; get_appimage ;;
    *)        echo "用法：$0 {rpm|nsis|jre|appimage|all}" >&2; exit 2 ;;
esac
