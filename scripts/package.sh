#!/usr/bin/env bash
# 忘却的旋律启动器重制版 — Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
# 全文见项目根目录 LICENSE；第三方组件与原版素材的版权说明见 NOTICE。

# 打 v10 的全部发行物。
#
#   ./scripts/package.sh                    # 全部
#   ./scripts/package.sh --only deb         # 只打 .deb
#   ./scripts/package.sh --flavor tui       # 只打终端界面
#   ./scripts/package.sh --arch aarch64     # 只打 ARM64
#
# 产物在 dist/release/，分三类：
#
#   一、可单独取用的零件
#       forgotten-melody-core-<ver>.jar        业务层
#       forgotten-melody-ui-<ver>.jar          Swing 界面（配合 core）
#       forgotten-melody-tui-<ver>.jar         终端界面模块
#       forgotten-melody-web-<ver>.jar         网页界面模块
#       mc_download-<ver>-<os>-<arch>.{so,dll} Rust 下载核心（4 个平台组合）
#       *.deflate                              同上的预压缩版（启动器会自己解压）
#
#   二、Linux 发行包（x86_64 + aarch64，各 3 个界面）
#       .deb / .rpm / .pkg.tar.zst / .tar.gz / .AppImage(x86_64)
#
#   三、Windows（x86_64 + aarch64，各 3 个界面）
#       *-setup.exe                 安装包，**安装时在线下载 Java**
#       *-setup-nojava.exe          安装包，不装 Java（用系统已有的）
#       *-portable.exe / *.zip      解压即用 / 双击即用，不安装
#
# 外部工具不需要 root：./scripts/get-tools.sh all（另需 aarch64 交叉链，见 docs/发行版打包.md）
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"

# zopfli（可选）装在 build/py/lib/python*/site-packages，比 zlib -9 多压 3–5%
for _d in "$ROOT/build/py/lib"/python*/site-packages; do
    [[ -d "$_d" ]] && export PYTHONPATH="$_d${PYTHONPATH:+:$PYTHONPATH}"
done


BUILD="$ROOT/build/pkg"
DIST="$ROOT/dist/release"
TC="$ROOT/build/toolchain"
NATIVE="$ROOT/dist/native"
# 打包源目录：优先用 ProGuard 收缩/混淆后的产物。
# 之前这里直接指向 build/classes（原始 javac 输出），等于**整个发行版都没做收缩**，
# 每个包白背 45 KB 死代码，也和 build.sh 打的 jar 不是同一份字节码。
SRC_ALL="$ROOT/build/obfuscate-out"

ONLY=""
FLAVORS="swing tui web"
LINUX_ARCHS="x86_64 aarch64"
WIN_ARCHS="x86_64 aarch64"
while [[ $# -gt 0 ]]; do
    case "$1" in
        --only)   ONLY="${2:-}"; shift 2 ;;
        --flavor) FLAVORS="${2:-}"; shift 2 ;;
        --arch)   LINUX_ARCHS="${2:-}"; WIN_ARCHS="${2:-}"; shift 2 ;;
        -h|--help) sed -n '7,40p' "$0"; exit 0 ;;
        *) echo "未知参数：$1" >&2; exit 2 ;;
    esac
done

VERSION="$(sed -n 's/.*LAUNCHER_VERSION = "\([^"]*\)".*/\1/p' \
    "$ROOT/launcher-java/core/src/main/java/com/forgottenmelody/mc/MinecraftLauncher.java")"
[[ -n "$VERSION" ]] || { echo "读不到 LAUNCHER_VERSION" >&2; exit 1; }
CHANNEL="$(sed -n 's/.*LAUNCHER_CHANNEL = "\([^"]*\)".*/\1/p' \
    "$ROOT/launcher-java/core/src/main/java/com/forgottenmelody/mc/MinecraftLauncher.java")"

AUTHOR="yvwenjiang"
MAINTAINER="yvwenjiang <yvwenjiang@users.noreply.github.com>"
HOMEPAGE="https://github.com/yvwenjiang/forgotten-melody-launcher"
COMMIT="$(cd "$ROOT" && git rev-parse --short HEAD 2>/dev/null || echo unknown)"
[[ -n "$(cd "$ROOT" && git status --porcelain 2>/dev/null)" ]] && COMMIT="$COMMIT-dirty"
BUILD_TIME="$(date -u +%Y-%m-%dT%H:%M:%SZ)"

# Adoptium 官方 API：最新 GA 的 Temurin 8 JRE（安装时在线下载）
JRE_URL_X64="https://api.adoptium.net/v3/binary/latest/8/ga/windows/x64/jre/hotspot/normal/eclipse"
JRE_URL_ARM64="https://api.adoptium.net/v3/binary/latest/8/ga/windows/aarch64/jre/hotspot/normal/eclipse"

log() { echo -e "\033[1m== $*\033[0m"; }
sub() { echo "   $*"; }

pkg_id() {
    case "$1" in
        swing) echo "forgotten-melody" ;;
        tui)   echo "forgotten-melody-tui" ;;
        web)   echo "forgotten-melody-web" ;;
        *)     echo "forgotten-melody-$1" ;;
    esac
}

pkg_title() {
    case "$1" in
        swing) echo "忘却的旋律启动器" ;;
        tui)   echo "忘却的旋律启动器（终端界面）" ;;
        web)   echo "忘却的旋律启动器（网页界面）" ;;
    esac
}

pkg_desc() {
    case "$1" in
        swing) echo "Minecraft 启动器：内置 Swing 复古界面" ;;
        tui)   echo "Minecraft 启动器：终端界面（ANSI 真彩，可在 SSH 里用）" ;;
        web)   echo "Minecraft 启动器：本地网页界面（浏览器操作）" ;;
    esac
}

deb_arch()  { case "$1" in x86_64) echo amd64 ;; aarch64) echo arm64 ;; esac; }
rpm_arch()  { case "$1" in x86_64) echo x86_64 ;; aarch64) echo aarch64 ;; esac; }

# 各平台组合的原生库文件名（单独发行用）
native_name() {  # native_name <os> <arch> <ext>
    echo "mc_download-$VERSION-$1-$2.$3"
}
native_ext() { case "$1" in linux) echo so ;; windows) echo dll ;; esac; }

need_core_classes() {
    if [[ ! -d "$ROOT/build/classes/com/forgottenmelody" ]]; then
        echo "缺少编译产物，先运行：./scripts/compile-java.sh build/classes --separate" >&2
        exit 2
    fi
    # ProGuard 产物不存在或比原始类旧 → 先跑一次混淆（只跑这一步，不动 Rust）。
    if [[ ! -f "$SRC_ALL/com/forgottenmelody/Boot.class" ]] \
            || [[ -n "$(find "$ROOT/build/classes" -name '*.class' -newer "$SRC_ALL/com/forgottenmelody/Boot.class" -print -quit 2>/dev/null)" ]]; then
        echo "== 先做 ProGuard 收缩/混淆（package.sh）=="
        if ! "$ROOT/scripts/build.sh" --obfuscate-only; then
            echo "混淆失败，退回未收缩的类（发行物会大约 45 KB）" >&2
            SRC_ALL="$ROOT/build/classes"
        fi
    fi
    [[ -d "$SRC_ALL/com/forgottenmelody" ]] || SRC_ALL="$ROOT/build/classes"
}

# ---------------------------------------------------------------- JAR

build_jars() {  # build_jars <flavor> <platform>
    local flavor="$1" platform="$2"
    local out="$BUILD/jars/$flavor-$platform"
    if [[ -f "$out/.ok" ]]; then
        local stale=""
        [[ -n "$(find "$SRC_ALL" -name '*.class' -newer "$out/.ok" -print -quit 2>/dev/null)" ]] && stale=1
        [[ -f "$ROOT/dist/modules/rtml-tui.jar" && "$ROOT/dist/modules/rtml-tui.jar" -nt "$out/.ok" ]] && stale=1
        [[ -f "$ROOT/dist/modules/voxel-web.jar" && "$ROOT/dist/modules/voxel-web.jar" -nt "$out/.ok" ]] && stale=1
        [[ "$ROOT/NOTICE" -nt "$out/.ok" ]] && stale=1
        [[ "$ROOT/LICENSE" -nt "$out/.ok" ]] && stale=1
        [[ -z "$stale" ]] && return 0
    fi
    rm -rf "$out" && mkdir -p "$out/res/META-INF"
    cat > "$out/res/META-INF/build-info.properties" <<EOF
# 由 scripts/package.sh 生成。发行文件内部的构建标识，重命名文件名也丢不掉。
build.project=forgotten-melody
build.version=$VERSION
build.channel=release
build.flavor=$flavor
build.platform=$platform
build.commit=$COMMIT
build.time=$BUILD_TIME
build.author=$AUTHOR
EOF
    cp -f "$ROOT/LICENSE" "$ROOT/NOTICE" "$out/res/META-INF/" 2>/dev/null || true

    python3 "$ROOT/scripts/packjar.py" "$SRC_ALL" "$out/res" "$out/launcher-core.jar" \
        --blob=core >/dev/null

    case "$flavor" in
        swing)
            cp -r "$ROOT/launcher-java/ui/src/main/resources/." "$out/res/" 2>/dev/null || true
            python3 "$ROOT/scripts/packjar.py" "$SRC_ALL" "$out/res" "$out/launcher-ui.jar" \
                --blob=ui --class-path=launcher-core.jar >/dev/null
            ;;
        tui|web)
            cp -f "$ROOT/dist/modules/rtml-tui.jar" "$ROOT/dist/modules/voxel-web.jar" "$out/" 2>/dev/null || true
            ;;
    esac
    touch "$out/.ok"
}

# ---------------------------------------------------------------- Linux 暂存树

stage_linux() {  # stage_linux <flavor> <arch> → 路径
    local flavor="$1" arch="$2"
    local id; id="$(pkg_id "$flavor")"
    local stage="$BUILD/linux/$id-$arch"
    rm -rf "$stage"
    local share="$stage/usr/share/forgotten-melody"
    local bin="$stage/usr/bin"
    mkdir -p "$share" "$bin" "$stage/usr/share/doc/$id"
    if [[ "$flavor" != "tui" ]]; then
        mkdir -p "$stage/usr/share/applications" "$stage/usr/share/icons/hicolor/64x64/apps"
    fi

    local jars="$BUILD/jars/$flavor-linux-$arch"
    cp -f "$jars/launcher-core.jar" "$share/"
    case "$flavor" in
        swing) cp -f "$jars/launcher-ui.jar" "$share/" ;;
        tui)   cp -f "$jars/rtml-tui.jar" "$share/" ;;
        web)   cp -f "$jars/voxel-web.jar" "$share/" ;;
    esac
    # 原生下载核心：优先用本架构编好的，没有就不放（启动器会回退到纯 Java 下载）
    local lib="$NATIVE/$(native_name linux "$arch" so)"
    if [[ -f "$lib" ]]; then
        cp -f "$lib" "$share/libmc_download.so"
        python3 "$ROOT/scripts/deflate.py" "$lib" "$share/libmc_download.so.deflate" >/dev/null 2>&1 \
            && rm -f "$share/libmc_download.so"
    else
        sub "      注意：$arch 原生库缺失，该包不含下载加速（回退纯 Java）"
    fi
    cp -f "$ROOT/LICENSE" "$ROOT/NOTICE" "$stage/usr/share/doc/$id/"
    cp -f "$ROOT/LICENSE" "$ROOT/NOTICE" "$share/"

    if [[ "$flavor" != "tui" ]]; then
        cp -f "$ROOT/assets/unfinished-strings.png" \
            "$stage/usr/share/icons/hicolor/64x64/apps/$id.png" >/dev/null 2>&1 || true
    fi

    case "$flavor" in
        swing)
            cat > "$bin/$id" <<EOF
#!/bin/sh
JAVA="\${FM_JAVA:-java}"
DIR=/usr/share/forgotten-melody
exec "\$JAVA" \$FM_JAVA_OPTS -jar "\$DIR/launcher-ui.jar" "\$@"
EOF
            ;;
        tui)
            cat > "$bin/$id" <<EOF
#!/bin/sh
JAVA="\${FM_JAVA:-java}"
DIR=/usr/share/forgotten-melody
exec "\$JAVA" \$FM_JAVA_OPTS -jar "\$DIR/launcher-core.jar" --ui-module "\$DIR/rtml-tui.jar" "\$@"
EOF
            ;;
        web)
            cat > "$bin/$id" <<EOF
#!/bin/sh
JAVA="\${FM_JAVA:-java}"
DIR=/usr/share/forgotten-melody
exec "\$JAVA" \$FM_JAVA_OPTS -jar "\$DIR/launcher-core.jar" --ui-module "\$DIR/voxel-web.jar" "\$@"
EOF
            ;;
    esac
    chmod 755 "$bin/$id"

    if [[ "$flavor" != "tui" ]]; then
        local name; name="$(pkg_title "$flavor")"
        cat > "$stage/usr/share/applications/$id.desktop" <<EOF
[Desktop Entry]
Type=Application
Name=$name
Name[en]=$name
Comment=$(pkg_desc "$flavor")
Exec=$id
Icon=$id
Terminal=$([[ "$flavor" == "web" ]] && echo true || echo false)
Categories=Game;
Keywords=minecraft;launcher;
StartupNotify=false
EOF
    fi
    echo "$stage"
}

# ---------------------------------------------------------------- .deb

make_deb() {
    local flavor="$1" arch="$2"
    local id; id="$(pkg_id "$flavor")"
    local darch; darch="$(deb_arch "$arch")"
    local stage; stage="$(stage_linux "$flavor" "$arch")"
    local work="$BUILD/deb/$id-$arch"
    rm -rf "$work" && mkdir -p "$work/control"

    ( cd "$stage" && find usr -type f -print0 | sort -z | xargs -0 md5sum > "$work/control/md5sums" ) 2>/dev/null || true
    local installed_kb; installed_kb=$(du -sk "$stage/usr" | awk '{print $1}')
    cat > "$work/control/control" <<EOF
Package: $id
Version: $VERSION
Architecture: $darch
Maintainer: $MAINTAINER
Installed-Size: $installed_kb
Section: games
Priority: optional
Homepage: $HOMEPAGE
EOF
    case "$flavor" in
        swing) echo "Depends: default-jre | java8-runtime | java11-runtime | java17-runtime | java21-runtime" >> "$work/control/control" ;;
        *)     echo "Depends: default-jre-headless | java8-runtime-headless | java11-runtime-headless | java17-runtime-headless | java21-runtime-headless" >> "$work/control/control" ;;
    esac
    cat >> "$work/control/control" <<EOF
Description: $(pkg_desc "$flavor")
 忘却的旋律启动器重制版 —— 840 KB 的 Minecraft 启动器：Rust 下载核心、
 27 条报错规则、Python 插件系统、版本完全隔离、严格校验与一键修复。
 .
 本包为「$(pkg_title "$flavor")」形态（$arch），与其它界面形态的包可共存。
EOF

    ( cd "$work/control" && tar -czf "$work/control.tar.gz" ./ )
    ( cd "$stage" && tar -czf "$work/data.tar.gz" ./usr )
    printf '2.0\n' > "$work/debian-binary"

    mkdir -p "$DIST"
    local out="$DIST/${id}_${VERSION}_${darch}.deb"
    rm -f "$out"
    ( cd "$work" && ar rc "$out" debian-binary control.tar.gz data.tar.gz )
    sub "$(basename "$out")  $(stat -c%s "$out") B"
}

# ---------------------------------------------------------------- .rpm

make_rpm() {
    local flavor="$1" arch="$2"
    local id; id="$(pkg_id "$flavor")"
    local rarch; rarch="$(rpm_arch "$arch")"
    local stage; stage="$(stage_linux "$flavor" "$arch")"
    local top="$BUILD/rpm/$id-$arch"
    rm -rf "$top" && mkdir -p "$top"/{BUILD,RPMS,SOURCES,SPECS}

    cat > "$top/SPECS/$id.spec" <<EOF
Name:           $id
Version:        $VERSION
Release:        1%{?dist}
Summary:        $(pkg_desc "$flavor")
License:        LGPL-3.0-or-later
URL:            $HOMEPAGE
BuildArch:      $rarch
AutoReqProv:    no
%global debug_package %{nil}

%description
忘却的旋律启动器重制版 —— 840 KB 的 Minecraft 启动器。
本包为「$(pkg_title "$flavor")」形态（$arch）。

%install
mkdir -p %{buildroot}
cp -a $stage/. %{buildroot}/

%files
%defattr(-,root,root,-)
/usr/bin/$id
EOF
    if [[ "$flavor" != "tui" ]]; then
        echo "/usr/share/applications/$id.desktop" >> "$top/SPECS/$id.spec"
        echo "/usr/share/icons/hicolor/64x64/apps/$id.png" >> "$top/SPECS/$id.spec"
    fi
    cat >> "$top/SPECS/$id.spec" <<EOF
/usr/share/forgotten-melody
/usr/share/doc/$id

%changelog
* $(LC_ALL=C date -u '+%a %b %d %Y') $MAINTAINER - $VERSION-1
- v$VERSION 正式版
EOF

    mkdir -p "$DIST"
    LD_LIBRARY_PATH="$TC/usr/lib" RPM_CONFIGDIR="$TC/usr/lib/rpm" \
        "$TC/usr/bin/rpmbuild" -bb \
        --target "$rarch-linux" \
        --define "_topdir $top" \
        --define "_build_id_links none" \
        "$top/SPECS/$id.spec" > "$top/rpmbuild.log" 2>&1 || {
            echo "   rpmbuild 失败，日志尾部：" >&2; tail -15 "$top/rpmbuild.log" >&2; return 1; }
    local built; built="$(find "$top/RPMS" -name '*.rpm' | head -1)"
    [[ -n "$built" ]] || { echo "   rpmbuild 没产出 rpm" >&2; return 1; }
    cp -f "$built" "$DIST/"
    sub "$(basename "$built")  $(stat -c%s "$DIST/$(basename "$built")") B"
}

# ---------------------------------------------------------------- Arch 包

make_pacman() {
    local flavor="$1" arch="$2"
    local id; id="$(pkg_id "$flavor")"
    local stage; stage="$(stage_linux "$flavor" "$arch")"
    local work="$BUILD/pacman/$id-$arch"
    rm -rf "$work" && mkdir -p "$work"
    cp -a "$stage/usr" "$work/"
    local size; size=$(du -sb "$work/usr" | awk '{print $1}')

    ( cd "$work" && bsdtar -czf .MTREE --format=mtree \
        --options='!all,use-set,type,uid,gid,mode,time,size,md5,sha256,link' ./usr ) 2>/dev/null || \
    ( cd "$work" && bsdtar -czf .MTREE --format=mtree \
        --options='!all,use-set,type,uid,gid,mode,time,size,md5,sha256' ./usr )

    cat > "$work/.PKGINFO" <<EOF
# Generated by forgotten-melody packaging
pkgname = $id
pkgbase = $id
pkgver = $VERSION-1
pkgdesc = $(pkg_desc "$flavor")
url = $HOMEPAGE
builddate = $(date -u +%s)
packager = $AUTHOR <$AUTHOR@users.noreply.github.com>
size = $size
arch = $arch
license = LGPL-3.0-or-later
EOF
    case "$flavor" in
        swing) echo "depend = jre-openjdk" >> "$work/.PKGINFO" ;;
        *)     echo "depend = jre-openjdk-headless" >> "$work/.PKGINFO" ;;
    esac

    mkdir -p "$DIST"
    local out="$DIST/${id}-${VERSION}-1-${arch}.pkg.tar.zst"
    ( cd "$work" && bsdtar -cf - .PKGINFO .MTREE usr | zstd -19 -T0 -q -o "$out" -f )
    sub "$(basename "$out")  $(stat -c%s "$out") B"
}

# ---------------------------------------------------------------- 便携 tar.gz

make_tarball() {
    local flavor="$1" arch="$2"
    local id; id="$(pkg_id "$flavor")"
    local work="$BUILD/tar/$id-$arch"
    rm -rf "$work"
    local dir="$work/${id}-${VERSION}-linux-${arch}"
    mkdir -p "$dir"

    local jars="$BUILD/jars/$flavor-linux-$arch"
    cp -f "$jars/launcher-core.jar" "$dir/"
    case "$flavor" in
        swing) cp -f "$jars/launcher-ui.jar" "$dir/" ;;
        tui)   cp -f "$jars/rtml-tui.jar" "$dir/" ;;
        web)   cp -f "$jars/voxel-web.jar" "$dir/" ;;
    esac
    local lib="$NATIVE/$(native_name linux "$arch" so)"
    [[ -f "$lib" ]] && cp -f "$lib" "$dir/libmc_download.so"
    cp -f "$ROOT/LICENSE" "$ROOT/NOTICE" "$dir/"

    local module=""
    case "$flavor" in
        swing) module="" ;;
        tui)   module="rtml-tui" ;;
        web)   module="voxel-web" ;;
    esac
    if [[ "$flavor" == "swing" ]]; then
        cat > "$dir/forgotten-melody.sh" <<'EOF'
#!/bin/sh
cd "$(dirname "$0")" || exit 1
exec "${FM_JAVA:-java}" $FM_JAVA_OPTS -jar launcher-ui.jar "$@"
EOF
    else
        cat > "$dir/forgotten-melody-$flavor.sh" <<EOF
#!/bin/sh
cd "\$(dirname "\$0")" || exit 1
exec "\${FM_JAVA:-java}" \$FM_JAVA_OPTS -jar launcher-core.jar --ui-module $module.jar "\$@"
EOF
    fi
    chmod 755 "$dir"/*.sh

    mkdir -p "$DIST"
    local name="${id}-${VERSION}-linux-${arch}.tar.gz"
    ( cd "$work" && tar -czf "$DIST/$name" "$(basename "$dir")" )
    sub "$name  $(stat -c%s "$DIST/$name") B"
}

# ---------------------------------------------------------------- AppImage

make_appimage() {
    local flavor="$1" arch="$2"
    [[ "$flavor" == "tui" ]] && return 0
    # appimagetool 会把**它自己的** x86_64 runtime 嵌进产物，用 ARCH=aarch64 打出来的
    # 文件在 ARM 机器上根本起不来（不是「容器里装错文件」，而是 runtime 架构不对）。
    # 正确的做法是另取 runtime-aarch64；本仓库暂时不提供 ARM64 AppImage，
    # ARM64 用户用 .deb / .pkg.tar.zst / .tar.gz。
    if [[ "$arch" != "x86_64" ]]; then
        sub "跳过 AppImage（$arch）：appimagetool 只有 x86_64 runtime"
        return 0
    fi
    local id; id="$(pkg_id "$flavor")"
    local stage; stage="$(stage_linux "$flavor" "$arch")"
    local appdir="$BUILD/appimage/$id-$arch.AppDir"
    rm -rf "$appdir" && mkdir -p "$appdir"
    cp -a "$stage/usr" "$appdir/"
    ln -sfn "usr/share/icons/hicolor/64x64/apps/$id.png" "$appdir/$id.png"
    cp -f "$appdir/usr/share/applications/$id.desktop" "$appdir/$id.desktop"
    cat > "$appdir/AppRun" <<EOF
#!/bin/sh
HERE="\$(dirname "\$(readlink -f "\$0")")"
export PATH="\$HERE/usr/bin:\$PATH"
exec "\$HERE/usr/bin/$id" "\$@"
EOF
    chmod 755 "$appdir/AppRun"
    sed -i "s|^Exec=.*|Exec=$id|" "$appdir/$id.desktop"

    mkdir -p "$DIST"
    local out="$DIST/${id}-${VERSION}-${arch}.AppImage"
    # appimagetool 默认每次从 GitHub 拉 runtime（网络一抖就整包失败）。如果本地
    # 已经有 runtime，就用 --runtime-file 传进去，别把发行绑在网络上。
    # 只认「像样大小」的 runtime：截断的 ELF（比如从别的 AppImage 里切出来的）
    # 能让 appimagetool 打包成功，但产物一运行就段错误——比直接失败更难查。
    local runtime_arg=""
    if [[ -f "$TC/runtime-$arch" ]] && [[ "$(stat -c%s "$TC/runtime-$arch")" -gt 200000 ]]; then
        runtime_arg="--runtime-file=$TC/runtime-$arch"
    fi
    local tool_status=0
    ARCH="$arch" APPIMAGE_EXTRACT_AND_RUN=1 NO_CLEANUP=1 \
        "$TC/appimagetool.AppImage" $runtime_arg "$appdir" "$out" > "$BUILD/appimage/$id-$arch.log" 2>&1 \
        || tool_status=$?
    # appimagetool 打包完成后还会去调 zsyncmake 之类的工具，没装就返回 127；
    # 此时产物其实是好的（squashfs + 运行时都已写入）。只认「文件是否真的存在」。
    if [[ $tool_status -ne 0 ]]; then
        if [[ -f "$out" ]] && [[ "$(stat -c%s "$out")" -gt 300000 ]]; then
            echo "   appimagetool 返回 $tool_status，但产物已生成（忽略该退出码）" >&2
        else
            echo "   appimagetool 失败（$arch，退出码 $tool_status）：" >&2
            tail -8 "$BUILD/appimage/$id-$arch.log" >&2
            return 1
        fi
    fi
    chmod 755 "$out"
    sub "$(basename "$out")  $(stat -c%s "$out") B"
}

# ---------------------------------------------------------------- Windows

need_windows_tools() {
    [[ -f "$TC/nsis/nsis-3.10/Bin/makensis.exe" ]] || { echo "缺 NSIS：./scripts/get-tools.sh nsis" >&2; return 1; }
    [[ -f "$ROOT/build/launch4j/launch4j.jar" ]] || { echo "缺 Launch4j：./scripts/get-launch4j.sh" >&2; return 1; }
    command -v wine >/dev/null || { echo "缺 wine" >&2; return 1; }
}

# 组装 Windows 运行目录（不含 Java）
stage_windows() {  # stage_windows <flavor> <arch> [online|nojava] → 路径
    local flavor="$1" arch="$2" mode="${3:-online}"
    local id; id="$(pkg_id "$flavor")"
    local dir="$BUILD/win/$id-$arch-$mode"
    rm -rf "$dir" && mkdir -p "$dir"
    local jars="$BUILD/jars/$flavor-windows-$arch"
    local dll="$NATIVE/$(native_name windows "$arch" dll)"

    if [[ "$flavor" == "swing" ]]; then
        local merged="$BUILD/win/$id-$arch-$mode-merged.jar"
        python3 "$ROOT/scripts/packjar.py" "$SRC_ALL" "$jars/res" "$merged" \
            --blob=both "--native=$dll" >/dev/null
        local l4j="$ROOT/build/launch4j"
        local icon="$BUILD/mclauncher.ico"
        [[ -f "$icon" ]] || cp -f "$ROOT/assets/unfinished-strings.ico" "$icon"
        sed -e "s|<jar>launcher.exe.jar</jar>|<jar>$merged</jar>|" \
            -e "s|<outfile>forgotten-melody.exe</outfile>|<outfile>$dir/forgotten-melody.exe</outfile>|" \
            -e "s|<icon>build/mclauncher.ico</icon>|<icon>$icon</icon>|" \
            -e "s|<manifest>build/launcher.manifest</manifest>|<manifest>$ROOT/scripts/launcher.manifest</manifest>|" \
            -e "s|<fileVersion>[^<]*</fileVersion>|<fileVersion>$VERSION.0</fileVersion>|" \
            -e "s|<productVersion>[^<]*</productVersion>|<productVersion>$VERSION.0</productVersion>|" \
            -e "s|<txtFileVersion>[^<]*</txtFileVersion>|<txtFileVersion>$VERSION</txtFileVersion>|" \
            -e "s|<txtProductVersion>[^<]*</txtProductVersion>|<txtProductVersion>$VERSION</txtProductVersion>|" \
            -e "s|<path>jre</path>|<path>$([[ "$mode" == "online" ]] && echo jre || echo '')</path>|" \
            "$ROOT/scripts/launch4j-installed.xml" > "$BUILD/l4j-$id-$arch-$mode.xml"
        java -cp "$l4j/launch4j.jar:$l4j/launch4j-core.jar:$l4j/lib/xstream.jar:$l4j/lib/xmlpull.jar:$l4j/lib/kxml2.jar" \
            net.sf.launch4j.Main "$BUILD/l4j-$id-$arch-$mode.xml" >/dev/null 2>&1 || {
                echo "   Launch4j 失败（$flavor/$arch/$mode）" >&2; return 1; }
        rm -f "$merged"
    else
        cp -f "$jars/launcher-core.jar" "$dir/"
        cp -f "$jars/$([[ "$flavor" == tui ]] && echo rtml-tui || echo voxel-web).jar" "$dir/"
        [[ -f "$dll" ]] && cp -f "$dll" "$dir/mc_download.dll"
        local module="$([[ "$flavor" == "tui" ]] && echo rtml-tui || echo voxel-web)"
        cat > "$dir/forgotten-melody-$flavor.cmd" <<EOF
@echo off
rem 忘却的旋律启动器（$(pkg_title "$flavor")）
setlocal
set "HERE=%~dp0"
if exist "%HERE%jre\\bin\\java.exe" (
    set "JAVA=%HERE%jre\\bin\\java.exe"
) else (
    set "JAVA=java"
)
"%JAVA%" -jar "%HERE%launcher-core.jar" --ui-module "%HERE%$module.jar" %*
endlocal
EOF
    fi
    cp -f "$ROOT/LICENSE" "$ROOT/NOTICE" "$dir/"
    echo "$dir"
}

# 在线安装 Java 的 PowerShell 脚本（安装包里带这个文件，不打包 JRE）
write_java_installer() {  # write_java_installer <目标目录> <arch>
    local dir="$1" arch="$2"
    local url="$JRE_URL_X64"
    [[ "$arch" == "aarch64" ]] && url="$JRE_URL_ARM64"
    cat > "$dir/install-java.ps1" <<EOF
# 在线安装一份私有 Java 运行时到本目录的 jre\\ 子目录。
# 由 NSIS 安装器在安装阶段调用：powershell -NoProfile -ExecutionPolicy Bypass -File install-java.ps1
\$ErrorActionPreference = 'Stop'
\$ProgressPreference = 'SilentlyContinue'
\$here = Split-Path -Parent \$MyInvocation.MyCommand.Path
\$jre  = Join-Path \$here 'jre'
\$zip  = Join-Path \$env:TEMP ('fm-jre-' + [guid]::NewGuid().ToString('N') + '.zip')
\$tmp  = Join-Path \$env:TEMP ('fm-jre-' + [guid]::NewGuid().ToString('N'))

[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
Write-Host '正在下载 Java 运行时（Temurin JRE 8，约 40 MB）…'
Invoke-WebRequest -Uri '$url' -OutFile \$zip -UseBasicParsing
Write-Host '正在解压…'
Expand-Archive -Path \$zip -DestinationPath \$tmp -Force
\$inner = Get-ChildItem -Path \$tmp -Directory | Select-Object -First 1
if (-not \$inner) { throw '压缩包结构异常' }
if (Test-Path \$jre) { Remove-Item \$jre -Recurse -Force }
New-Item -ItemType Directory -Path \$jre | Out-Null
Copy-Item -Path (Join-Path \$inner.FullName '*') -Destination \$jre -Recurse -Force
Remove-Item \$zip, \$tmp -Recurse -Force -ErrorAction SilentlyContinue
if (-not (Test-Path (Join-Path \$jre 'bin\\java.exe'))) { throw '安装后找不到 jre\\bin\\java.exe' }
Write-Host 'Java 运行时安装完成。'
EOF
}

windows_exe_name() {  # windows_exe_name <flavor>
    if [[ "$1" == "swing" ]]; then echo "forgotten-melody.exe"; else echo "forgotten-melody-$1.cmd"; fi
}

make_windows_setup() {  # make_windows_setup <flavor> <arch> <online|nojava>
    local flavor="$1" arch="$2" mode="$3"
    need_windows_tools || return 0
    local dir; dir="$(stage_windows "$flavor" "$arch" "$mode")" || return 1
    local id; id="$(pkg_id "$flavor")"
    local with_java=0
    [[ "$mode" == "online" ]] && with_java=1

    if [[ $with_java -eq 1 ]]; then
        write_java_installer "$dir" "$arch"
        [[ "$flavor" == "swing" ]] || sed -i 's|^if exist "%HERE%jre\\\\bin\\\\java.exe"|if exist "%HERE%jre\\bin\\java.exe"|' "$dir/forgotten-melody-$flavor.cmd" 2>/dev/null || true
    fi

    local suffix=""
    [[ "$mode" == "nojava" ]] && suffix="-nojava"
    local app_exe; app_exe="$(windows_exe_name "$flavor")"
    local console=0; [[ "$flavor" != "swing" ]] && console=1
    local subdir="ForgottenMelody"
    [[ "$flavor" != "swing" ]] && subdir="ForgottenMelody-${flavor^}"
    [[ "$arch" == "aarch64" ]] && subdir="$subdir-ARM64"

    local out_rel="dist/release/${id}-${VERSION}-windows-${arch}${suffix}-setup.exe"
    local tpl_rel="build/pkg/windows-$id-$arch-$mode.nsi"
    local icon="$BUILD/mclauncher.ico"
    [[ -f "$icon" ]] || cp -f "$ROOT/assets/unfinished-strings.ico" "$icon"

    # NSIS 要反斜杠路径；但 sed 的替换串会把 \x 当转义，所以这里要再翻一倍
    local payload; payload="$(echo "$dir" | sed "s|$ROOT/||" | tr '/' '\\')"
    payload="$(printf '%s' "$payload" | sed 's|\\|\\\\|g')"
    sed -e "s|@PRODUCT_TITLE@|$(pkg_title "$flavor")|g" \
        -e "s|@VERSION@|$VERSION|g" \
        -e "s|@AUTHOR@|$AUTHOR|g" \
        -e "s|@PKG_ID@|$id|g" \
        -e "s|@APP_EXE@|$app_exe|g" \
        -e "s|@SHORTCUT_NAME@|$(pkg_title "$flavor")|g" \
        -e "s|@INSTALL_SUBDIR@|$subdir|g" \
        -e "s|@CONSOLE_APP@|$console|g" \
        -e "s|@WITH_JAVA@|$with_java|g" \
        -e "s|@ARCH_TAG@|$arch|g" \
        -e "s|@PAYLOAD@|$payload|g" \
        -e "s|@ICON@|build\\\\pkg\\\\mclauncher.ico|g" \
        -e "s|@LICENSE@|LICENSE|g" \
        -e "s|@OUT_FILE@|$out_rel|g" \
        "$ROOT/scripts/packaging/windows.nsi.in" > "$ROOT/$tpl_rel"

    mkdir -p "$DIST"
    ( cd "$ROOT" && WINEDEBUG=-all WINEPREFIX="${WINEPREFIX:-$HOME/.cache/fm-wine}" \
        timeout 900 wine "$TC/nsis/nsis-3.10/Bin/makensis.exe" /NOCD /V2 /INPUTCHARSET UTF8 "$tpl_rel" ) \
        > "$BUILD/nsis-$id-$arch-$mode.log" 2>&1 || {
            echo "   makensis 失败（$flavor/$arch/$mode）：" >&2
            tail -12 "$BUILD/nsis-$id-$arch-$mode.log" >&2; return 1; }
    local out="$ROOT/$out_rel"
    [[ -f "$out" ]] || { echo "   没生成 $out" >&2; return 1; }
    sub "$(basename "$out")  $(stat -c%s "$out") B"
}

make_windows_portable() {  # make_windows_portable <flavor> <arch>
    local flavor="$1" arch="$2"
    local dir; dir="$(stage_windows "$flavor" "$arch" nojava)" || return 1
    local id; id="$(pkg_id "$flavor")"
    mkdir -p "$DIST"
    if [[ "$flavor" == "swing" ]]; then
        # 单文件 EXE，双击即用（需要系统已有 Java 8+）
        local out="$DIST/${id}-${VERSION}-windows-${arch}-portable.exe"
        cp -f "$dir/forgotten-melody.exe" "$out"
        sub "$(basename "$out")  $(stat -c%s "$out") B"
    else
        local work="$BUILD/win-portable/$id-$arch"
        rm -rf "$work" && mkdir -p "$work/${id}-${VERSION}-windows-${arch}"
        cp -a "$dir/." "$work/${id}-${VERSION}-windows-${arch}/"
        # 便携包不带在线安装脚本
        rm -f "$work/${id}-${VERSION}-windows-${arch}/install-java.ps1"
        sed -i 's|^if exist "%HERE%jre\\\\bin\\\\java.exe".*|rem 便携版：使用系统 java|' \
            "$work/${id}-${VERSION}-windows-${arch}"/*.cmd 2>/dev/null || true
        local out="$DIST/${id}-${VERSION}-windows-${arch}-portable.zip"
        ( cd "$work" && 7z a -tzip -mx=9 "$out" "${id}-${VERSION}-windows-${arch}" >/dev/null )
        sub "$(basename "$out")  $(stat -c%s "$out") B"
    fi
}

# ---------------------------------------------------------------- 零件单独发行

emit_parts() {
    mkdir -p "$DIST"
    log "零件：JAR"
    local swing="$BUILD/jars/swing-linux-x86_64"
    local tui="$BUILD/jars/tui-linux-x86_64"
    local web="$BUILD/jars/web-linux-x86_64"
    local pairs=(
        "$swing/launcher-core.jar:forgotten-melody-core-$VERSION.jar:core"
        "$swing/launcher-ui.jar:forgotten-melody-ui-$VERSION.jar:swing"
        "$tui/rtml-tui.jar:forgotten-melody-tui-$VERSION.jar:tui"
        "$web/voxel-web.jar:forgotten-melody-web-$VERSION.jar:web"
    )
    for pair in "${pairs[@]}"; do
        local src dst flavor
        src="$(echo "$pair" | cut -d: -f1)"
        dst="$(echo "$pair" | cut -d: -f2)"
        flavor="$(echo "$pair" | cut -d: -f3)"
        [[ -f "$src" ]] || { sub "跳过（缺 $src）"; continue; }
        cp -f "$src" "$DIST/$dst"
        # 界面模块的 JAR 由 build-modules.sh 生成，不含 build-info/许可；
        # 作为独立零件发行时补进去（发行物内部自证身份 + LGPL 第 4 条）。
        if [[ "$flavor" == tui || "$flavor" == web ]]; then
            python3 - "$DIST/$dst" "$VERSION" "$flavor" "$COMMIT" "$BUILD_TIME" \
                "$ROOT/LICENSE" "$ROOT/NOTICE" <<'PYX'
import sys, zipfile
target, version, flavor, commit, when, lic, notice = sys.argv[1:8]
info = (
    "# 由 scripts/package.sh 生成。发行文件内部的构建标识。\n"
    "build.project=forgotten-melody\n"
    f"build.version={version}\n"
    "build.channel=release\n"
    f"build.flavor={flavor}\n"
    "build.platform=any\n"
    f"build.commit={commit}\n"
    f"build.time={when}\n"
    "build.author=yvwenjiang\n"
)
with zipfile.ZipFile(target, "a", zipfile.ZIP_DEFLATED) as jar:
    jar.writestr("META-INF/build-info.properties", info)
    jar.write(lic, "META-INF/LICENSE")
    jar.write(notice, "META-INF/NOTICE")
PYX
        fi
        sub "$dst  $(stat -c%s "$DIST/$dst") B"
    done

    log "零件：Rust 原生库"
    for os in linux windows; do
        for arch in x86_64 aarch64; do
            local ext; ext="$(native_ext "$os")"
            local src="$NATIVE/$(native_name "$os" "$arch" "$ext")"
            [[ -f "$src" ]] || { sub "跳过（缺 $os/$arch）"; continue; }
            local base; base="$(basename "$src")"
            cp -f "$src" "$DIST/$base"
            python3 "$ROOT/scripts/deflate.py" "$src" "$DIST/$base.deflate" >/dev/null 2>&1 || true
            sub "$base  $(stat -c%s "$DIST/$base") B"
            [[ -f "$DIST/$base.deflate" ]] && sub "$base.deflate  $(stat -c%s "$DIST/$base.deflate") B"
        done
    done
}

# ---------------------------------------------------------------- 主流程

need_core_classes
mkdir -p "$DIST" "$BUILD"

log "版本 v$VERSION（$CHANNEL），提交 $COMMIT"

if [[ ! -d "$NATIVE" || -z "$(ls -A "$NATIVE" 2>/dev/null)" ]]; then
    echo "缺少 dist/native（Rust 原生库），先运行 ./scripts/build-native.sh" >&2
    exit 2
fi

# 零件（JAR / 原生库）先准备好 JAR 再导出
for flavor in $FLAVORS; do
    build_jars "$flavor" linux-x86_64
done
if [[ -z "$ONLY" || "$ONLY" == "parts" ]]; then emit_parts; fi

for flavor in $FLAVORS; do
    for arch in $LINUX_ARCHS; do
        log "Linux $arch · $flavor（$(pkg_id "$flavor")）"
        build_jars "$flavor" "linux-$arch"
        if [[ -z "$ONLY" || "$ONLY" == "tarball" ]]; then make_tarball "$flavor" "$arch"; fi
        if [[ -z "$ONLY" || "$ONLY" == "deb" ]];     then make_deb "$flavor" "$arch"; fi
        if [[ -z "$ONLY" || "$ONLY" == "pacman" ]];  then make_pacman "$flavor" "$arch"; fi
        if [[ -z "$ONLY" || "$ONLY" == "rpm" ]]; then
            if [[ "$arch" == "x86_64" ]]; then
                make_rpm "$flavor" "$arch"
            else
                # 免 root 解出来的 rpmbuild 是 x86_64 的 Arch 包，平台表拒绝交叉构建
                # （error: No compatible architectures found for build）。
                # aarch64 用户用 .deb / .pkg.tar.zst / .tar.gz，或按 docs 自己 rpmbuild。
                sub "跳过 .rpm（$arch）：rpmbuild 平台表不支持交叉构建"
            fi
        fi
        if [[ -z "$ONLY" || "$ONLY" == "appimage" ]];then make_appimage "$flavor" "$arch"; fi
    done
    for arch in $WIN_ARCHS; do
        log "Windows $arch · $flavor（$(pkg_id "$flavor")）"
        build_jars "$flavor" "windows-$arch"
        if [[ -z "$ONLY" || "$ONLY" == "windows" ]]; then
            make_windows_setup "$flavor" "$arch" online
            make_windows_setup "$flavor" "$arch" nojava
            make_windows_portable "$flavor" "$arch"
        fi
    done
done

log "产物体积"
( cd "$DIST" && ls -la --time-style=+ | awk 'NR>3 && NF>=5 {printf "   %-58s %12d B\n", $6, $5}' | sort -k2 )
log "完成：$(ls "$DIST" | wc -l) 个文件，合计 $(du -sh "$DIST" | awk '{print $1}')"
