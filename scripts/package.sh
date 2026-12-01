#!/usr/bin/env bash
# 忘却的旋律启动器重制版 — Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
# 全文见项目根目录 LICENSE；第三方组件与原版素材的版权说明见 NOTICE。

# 把 v10 正式版打成各发行版能直接装的包。
#
#   ./scripts/package.sh              # 全部（Linux 4 种格式 × 3 个界面 + Windows 安装包 × 3）
#   ./scripts/package.sh --only deb   # 只打 .deb
#   ./scripts/package.sh --flavor tui # 只打终端界面
#
# 产物在 dist/release/。
#
# 三个界面各是一个独立发行版（互不冲突，可以同时装）：
#
#   forgotten-melody        内置 Swing 界面（桌面快捷方式）
#   forgotten-melody-tui    终端界面（--ui-module rtml-tui.jar）
#   forgotten-melody-web    本地网页界面（--ui-module voxel-web.jar）
#
# 每种又有这些格式：
#
#   .deb          Debian / Ubuntu / Deepin / UOS
#   .rpm          Fedora / RHEL / openSUSE / 麒麟
#   .pkg.tar.zst  Arch / Manjaro / EndeavourOS
#   .tar.gz       任意发行版，解压即用
#   .AppImage     任意发行版，单文件双击即用（桌面界面 / 网页界面）
#   -setup.exe    Windows，自带 JRE（玩家不用装 Java）
#
# 外部工具不需要 root，./scripts/get-tools.sh all 会下到 build/toolchain/。
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
BUILD="$ROOT/build/pkg"
DIST="$ROOT/dist/release"
TC="$ROOT/build/toolchain"
SRC_CORE="$ROOT/build/classes-core"
SRC_ALL="$ROOT/build/classes"

ONLY=""
FLAVORS="swing tui web"
while [[ $# -gt 0 ]]; do
    case "$1" in
        --only)   ONLY="${2:-}"; shift 2 ;;
        --flavor) FLAVORS="${2:-}"; shift 2 ;;
        -h|--help) sed -n '7,30p' "$0"; exit 0 ;;
        *) echo "未知参数：$1" >&2; exit 2 ;;
    esac
done

VERSION="$(sed -n 's/.*LAUNCHER_VERSION = "\([^"]*\)".*/\1/p' \
    "$ROOT/launcher-java/core/src/main/java/com/forgottenmelody/mc/MinecraftLauncher.java")"
[[ -n "$VERSION" ]] || { echo "读不到 LAUNCHER_VERSION" >&2; exit 1; }
CHANNEL="$(sed -n 's/.*LAUNCHER_CHANNEL = "\([^"]*\)".*/\1/p' \
    "$ROOT/launcher-java/core/src/main/java/com/forgottenmelody/mc/MinecraftLauncher.java")"

ARCH="x86_64"
DEB_ARCH="amd64"
AUTHOR="yvwenjiang"
MAINTAINER="yvwenjiang <yvwenjiang@users.noreply.github.com>"
HOMEPAGE="https://github.com/yvwenjiang/forgotten-melody-launcher"
COMMIT="$(cd "$ROOT" && git rev-parse --short HEAD 2>/dev/null || echo unknown)"
[[ -n "$(cd "$ROOT" && git status --porcelain 2>/dev/null)" ]] && COMMIT="$COMMIT-dirty"
BUILD_TIME="$(date -u +%Y-%m-%dT%H:%M:%SZ)"

log()  { echo -e "\033[1m== $*\033[0m"; }
sub()  { echo "   $*"; }

pkg_id() {  # swing → forgotten-melody；tui → forgotten-melody-tui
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

need_core_classes() {
    if [[ ! -d "$SRC_CORE/com/forgottenmelody" || ! -d "$SRC_ALL/com/forgottenmelody" ]]; then
        echo "缺少编译产物，先运行：./scripts/compile-java.sh build/classes --separate" >&2
        exit 2
    fi
}

# ---------------------------------------------------------------- 构建 JAR

# build_jars <flavor> <platform>
#   产物放 $BUILD/jars/<flavor>-<platform>/
#   core jar 里带 build-info.properties，所以每个发行物都能自证是哪次构建。
build_jars() {
    local flavor="$1" platform="$2"
    local out="$BUILD/jars/$flavor-$platform"
    # 缓存必须随源码失效：只要有任何 class / 模块 jar / 许可文件比标记新，就重打。
    # （曾经只判断 .ok 是否存在，结果改了 Boot 之后打出来的还是旧二进制。）
    if [[ -f "$out/.ok" ]]; then
        local stale=""
        [[ -n "$(find "$SRC_ALL" -name '*.class' -newer "$out/.ok" -print -quit 2>/dev/null)" ]] && stale=1
        [[ -f "$ROOT/dist/modules/rtml-tui.jar" && "$ROOT/dist/modules/rtml-tui.jar" -nt "$out/.ok" ]] && stale=1
        [[ -f "$ROOT/dist/modules/voxel-web.jar" && "$ROOT/dist/modules/voxel-web.jar" -nt "$out/.ok" ]] && stale=1
        [[ "$ROOT/NOTICE" -nt "$out/.ok" ]] && stale=1
        [[ "$ROOT/LICENSE" -nt "$out/.ok" ]] && stale=1
        if [[ -z "$stale" ]]; then
            return 0
        fi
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

    # core（业务）：所有界面共用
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

# stage_linux <flavor> → $BUILD/linux/<pkg-id>/
stage_linux() {
    local flavor="$1"
    local id; id="$(pkg_id "$flavor")"
    local stage="$BUILD/linux/$id"
    rm -rf "$stage"
    local share="$stage/usr/share/forgotten-melody"
    local bin="$stage/usr/bin"
    mkdir -p "$share" "$bin" "$stage/usr/share/doc/$id"
    if [[ "$flavor" != "tui" ]]; then
        mkdir -p "$stage/usr/share/applications" "$stage/usr/share/icons/hicolor/64x64/apps"
    fi

    local jars="$BUILD/jars/$flavor-linux-x86_64"
    cp -f "$jars/launcher-core.jar" "$share/"
    case "$flavor" in
        swing) cp -f "$jars/launcher-ui.jar" "$share/" ;;
        tui)   cp -f "$jars/rtml-tui.jar" "$share/" ;;
        web)   cp -f "$jars/voxel-web.jar" "$share/" ;;
    esac
    # 原生下载核心（Linux 版是压缩形式的 .so）
    if [[ -f "$ROOT/dist/linux/libmc_download.so.deflate" ]]; then
        cp -f "$ROOT/dist/linux/libmc_download.so.deflate" "$share/"
    fi
    cp -f "$ROOT/LICENSE" "$ROOT/NOTICE" "$stage/usr/share/doc/$id/"
    cp -f "$ROOT/LICENSE" "$ROOT/NOTICE" "$share/"

    # 图标（原版素材的封装容器 → 解出来放进包；终端界面没有桌面项，不放）
    if [[ "$flavor" != "tui" ]]; then
        java -cp "$SRC_CORE" com.forgottenmelody.util.AssetCipher \
            open "$ROOT/assets/encrypted/mclauncher.png.enc" \
            "$stage/usr/share/icons/hicolor/64x64/apps/$id.png" >/dev/null 2>&1 || true
    fi

    # 启动脚本
    case "$flavor" in
        swing)
            cat > "$bin/$id" <<EOF
#!/bin/sh
# 忘却的旋律启动器（内置 Swing 界面）
JAVA="\${FM_JAVA:-java}"
DIR=/usr/share/forgotten-melody
exec "\$JAVA" \$FM_JAVA_OPTS -jar "\$DIR/launcher-ui.jar" "\$@"
EOF
            ;;
        tui)
            cat > "$bin/$id" <<EOF
#!/bin/sh
# 忘却的旋律启动器（终端界面）
JAVA="\${FM_JAVA:-java}"
DIR=/usr/share/forgotten-melody
exec "\$JAVA" \$FM_JAVA_OPTS -jar "\$DIR/launcher-core.jar" --ui-module "\$DIR/rtml-tui.jar" "\$@"
EOF
            ;;
        web)
            cat > "$bin/$id" <<EOF
#!/bin/sh
# 忘却的旋律启动器（本地网页界面）
JAVA="\${FM_JAVA:-java}"
DIR=/usr/share/forgotten-melody
exec "\$JAVA" \$FM_JAVA_OPTS -jar "\$DIR/launcher-core.jar" --ui-module "\$DIR/voxel-web.jar" "\$@"
EOF
            ;;
    esac
    chmod 755 "$bin/$id"

    # 桌面项：终端界面没有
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

    # 安装后刷新图标缓存（失败不影响安装）
    mkdir -p "$stage/DEBIAN"
    echo "$stage"
}

# ---------------------------------------------------------------- .deb

make_deb() {
    local flavor="$1"
    local id; id="$(pkg_id "$flavor")"
    local stage; stage="$(stage_linux "$flavor")"
    local work="$BUILD/deb/$id"
    rm -rf "$work" && mkdir -p "$work"

    # 记录 md5（dpkg --verify 用）
    ( cd "$stage" && find usr -type f -print0 | sort -z | xargs -0 md5sum > "$work/md5sums" ) 2>/dev/null || true

    local installed_kb
    installed_kb=$(du -sk "$stage/usr" | awk '{print $1}')

    mkdir -p "$work/control"
    cat > "$work/control/control" <<EOF
Package: $id
Version: $VERSION
Architecture: $DEB_ARCH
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
 忘却的旋律启动器重制版 —— 846 KB 的 Minecraft 启动器：Rust 下载核心、
 27 条报错规则、Python 插件系统、版本完全隔离、严格校验与一键修复。
 .
 本包为「$(pkg_title "$flavor")」形态，与其它界面形态的包可共存。
EOF
    cp -f "$work/md5sums" "$work/control/md5sums" 2>/dev/null || true

    ( cd "$work/control" && tar -czf "$work/control.tar.gz" ./ )
    ( cd "$stage" && tar -czf "$work/data.tar.gz" ./usr )
    printf '2.0\n' > "$work/debian-binary"

    mkdir -p "$DIST"
    local out="$DIST/${id}_${VERSION}_${DEB_ARCH}.deb"
    rm -f "$out"
    ( cd "$work" && ar rc "$out" debian-binary control.tar.gz data.tar.gz )
    sub "$(basename "$out")  $(stat -c%s "$out") B"
}

# ---------------------------------------------------------------- .rpm

make_rpm() {
    local flavor="$1"
    local id; id="$(pkg_id "$flavor")"
    local stage; stage="$(stage_linux "$flavor")"
    local top="$BUILD/rpm/$id"
    rm -rf "$top" && mkdir -p "$top"/{BUILD,RPMS,SOURCES,SPECS,BUILDROOT}

    local requires
    case "$flavor" in
        swing) requires="Requires: java >= 1.8" ;;
        *)     requires="Requires: java-headless >= 1.8" ;;
    esac

    cat > "$top/SPECS/$id.spec" <<EOF
Name:           $id
Version:        $VERSION
Release:        1%{?dist}
Summary:        $(pkg_desc "$flavor")
License:        LGPL-3.0-or-later
URL:            $HOMEPAGE
BuildArch:      $ARCH
$requires
AutoReqProv:    no
%global debug_package %{nil}

%description
忘却的旋律启动器重制版 —— 846 KB 的 Minecraft 启动器：Rust 下载核心、
27 条报错规则、Python 插件系统、版本完全隔离、严格校验与一键修复。

本包为「$(pkg_title "$flavor")」形态，与其它界面形态的包可共存。

%install
mkdir -p %{buildroot}
cp -a $stage/. %{buildroot}/
rm -rf %{buildroot}/DEBIAN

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
    # 本地解包的 rpm 找不到 /usr/lib/rpm，用 RPM_CONFIGDIR 指回解包目录
    LD_LIBRARY_PATH="$TC/usr/lib" RPM_CONFIGDIR="$TC/usr/lib/rpm" \
        "$TC/usr/bin/rpmbuild" -bb \
        --define "_topdir $top" \
        --define "_build_id_links none" \
        --define "use_source_date_epoch_as_buildtime 0" \
        "$top/SPECS/$id.spec" > "$top/rpmbuild.log" 2>&1 || {
            echo "   rpmbuild 失败，日志尾部：" >&2
            tail -20 "$top/rpmbuild.log" >&2
            return 1
        }
    local built
    built="$(find "$top/RPMS" -name '*.rpm' | head -1)"
    [[ -n "$built" ]] || { echo "   rpmbuild 没产出 rpm" >&2; return 1; }
    cp -f "$built" "$DIST/"
    sub "$(basename "$built")  $(stat -c%s "$DIST/$(basename "$built")") B"
}

# ---------------------------------------------------------------- Arch 包

make_pacman() {
    local flavor="$1"
    local id; id="$(pkg_id "$flavor")"
    local stage; stage="$(stage_linux "$flavor")"
    local work="$BUILD/pacman/$id"
    rm -rf "$work" && mkdir -p "$work"
    cp -a "$stage/usr" "$work/"
    rm -rf "$work/usr/lib" 2>/dev/null || true

    local size
    size=$(du -sb "$work/usr" | awk '{print $1}')

    # .MTREE 必须先算，否则会把自己也列进去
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
arch = $ARCH
license = LGPL-3.0-or-later
EOF
    case "$flavor" in
        swing) echo "depend = jre-openjdk" >> "$work/.PKGINFO" ;;
        *)     echo "depend = jre-openjdk-headless" >> "$work/.PKGINFO" ;;
    esac

    mkdir -p "$DIST"
    local out="$DIST/${id}-${VERSION}-1-${ARCH}.pkg.tar.zst"
    ( cd "$work" && bsdtar -cf - .PKGINFO .MTREE usr | zstd -19 -T0 -q -o "$out" -f )
    sub "$(basename "$out")  $(stat -c%s "$out") B"
}

# ---------------------------------------------------------------- 便携 tar.gz

make_tarball() {
    local flavor="$1"
    local id; id="$(pkg_id "$flavor")"
    local work="$BUILD/tar/$id"
    rm -rf "$work"
    local dir="$work/${id}-${VERSION}-linux-${ARCH}"
    mkdir -p "$dir"

    local jars="$BUILD/jars/$flavor-linux-x86_64"
    cp -f "$jars/launcher-core.jar" "$dir/"
    case "$flavor" in
        swing) cp -f "$jars/launcher-ui.jar" "$dir/" ;;
        tui)   cp -f "$jars/rtml-tui.jar" "$dir/" ;;
        web)   cp -f "$jars/voxel-web.jar" "$dir/" ;;
    esac
    cp -f "$ROOT/dist/linux/libmc_download.so.deflate" "$dir/" 2>/dev/null || true
    cp -f "$ROOT/LICENSE" "$ROOT/NOTICE" "$dir/"
    cp -f "$ROOT/README.md" "$dir/" 2>/dev/null || true

    case "$flavor" in
        swing) cat > "$dir/forgotten-melody.sh" <<'EOF'
#!/bin/sh
# 解压到任意目录后直接运行本脚本
cd "$(dirname "$0")" || exit 1
exec "${FM_JAVA:-java}" $FM_JAVA_OPTS -jar launcher-ui.jar "$@"
EOF
        ;;
        tui) cat > "$dir/forgotten-melody-tui.sh" <<'EOF'
#!/bin/sh
cd "$(dirname "$0")" || exit 1
exec "${FM_JAVA:-java}" $FM_JAVA_OPTS -jar launcher-core.jar --ui-module rtml-tui.jar "$@"
EOF
        ;;
        web) cat > "$dir/forgotten-melody-web.sh" <<'EOF'
#!/bin/sh
cd "$(dirname "$0")" || exit 1
exec "${FM_JAVA:-java}" $FM_JAVA_OPTS -jar launcher-core.jar --ui-module voxel-web.jar "$@"
EOF
        ;;
    esac
    chmod 755 "$dir"/*.sh

    mkdir -p "$DIST"
    local name="${id}-${VERSION}-linux-${ARCH}.tar.gz"
    ( cd "$work" && tar -czf "$DIST/$name" "${id}-${VERSION}-linux-${ARCH}" )
    sub "$name  $(stat -c%s "$DIST/$name") B"
}

# ---------------------------------------------------------------- AppImage

make_appimage() {
    local flavor="$1"
    [[ "$flavor" == "tui" ]] && return 0   # 终端界面做成 AppImage 没意义
    local id; id="$(pkg_id "$flavor")"
    local stage; stage="$(stage_linux "$flavor")"
    local appdir="$BUILD/appimage/$id.AppDir"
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
    # .desktop 里的 Exec 必须是 AppRun 外的命令名，AppImage 会据此找 binary
    sed -i "s|^Exec=.*|Exec=$id|" "$appdir/$id.desktop"

    mkdir -p "$DIST"
    local out="$DIST/${id}-${VERSION}-${ARCH}.AppImage"
    ARCH="$ARCH" APPIMAGE_EXTRACT_AND_RUN=1 NO_CLEANUP=1 \
        "$TC/appimagetool.AppImage" "$appdir" "$out" > "$BUILD/appimage/$id.log" 2>&1 || {
            echo "   appimagetool 失败：" >&2; tail -12 "$BUILD/appimage/$id.log" >&2; return 1
        }
    chmod 755 "$out"
    sub "$(basename "$out")  $(stat -c%s "$out") B"
}

# ---------------------------------------------------------------- Windows 安装包

need_windows_tools() {
    [[ -f "$TC/nsis/nsis-3.10/Bin/makensis.exe" ]] || { echo "缺 NSIS：./scripts/get-tools.sh nsis" >&2; return 1; }
    [[ -s "$TC/jre8-win64.zip" ]] || { echo "缺 JRE：./scripts/get-tools.sh jre" >&2; return 1; }
    [[ -f "$ROOT/build/launch4j/launch4j.jar" ]] || { echo "缺 Launch4j：./scripts/get-launch4j.sh" >&2; return 1; }
    command -v wine >/dev/null || { echo "缺 wine（编译 NSIS 脚本需要）" >&2; return 1; }
}

stage_windows() {
    local flavor="$1"
    local id; id="$(pkg_id "$flavor")"
    local dir="$BUILD/win/$id"
    rm -rf "$dir" && mkdir -p "$dir/app" "$dir/jre"

    local jars="$BUILD/jars/$flavor-windows-x86_64"
    if [[ "$flavor" == "swing" ]]; then
        # 单文件 EXE，<jre><path>jre</path> 指向安装目录里自带的运行时
        local merged="$dir/launcher-installed.jar"
        python3 "$ROOT/scripts/packjar.py" "$SRC_ALL" "$jars/res" "$merged" \
            --blob=both "--native=$ROOT/dist/windows/mc_download.dll" >/dev/null
        local l4j="$ROOT/build/launch4j"
        local icon="$BUILD/mclauncher.ico"
        java -cp "$SRC_CORE" com.forgottenmelody.util.AssetCipher \
            open "$ROOT/assets/encrypted/icon.ico.enc" "$icon" >/dev/null
        sed -e "s|<jar>launcher.exe.jar</jar>|<jar>$merged</jar>|" \
            -e "s|<outfile>forgotten-melody.exe</outfile>|<outfile>$dir/app/forgotten-melody.exe</outfile>|" \
            -e "s|<icon>build/mclauncher.ico</icon>|<icon>$icon</icon>|" \
            -e "s|<fileVersion>[^<]*</fileVersion>|<fileVersion>$VERSION.0</fileVersion>|" \
            -e "s|<productVersion>[^<]*</productVersion>|<productVersion>$VERSION.0</productVersion>|" \
            -e "s|<txtFileVersion>[^<]*</txtFileVersion>|<txtFileVersion>$VERSION</txtFileVersion>|" \
            -e "s|<txtProductVersion>[^<]*</txtProductVersion>|<txtProductVersion>$VERSION</txtProductVersion>|" \
            "$ROOT/scripts/launch4j-installed.xml" > "$BUILD/launch4j-installed-$id.xml"
        java -cp "$l4j/launch4j.jar:$l4j/launch4j-core.jar:$l4j/lib/xstream.jar:$l4j/lib/xmlpull.jar:$l4j/lib/kxml2.jar" \
            net.sf.launch4j.Main "$BUILD/launch4j-installed-$id.xml" >/dev/null 2>&1 || {
                echo "   Launch4j 失败（$flavor）" >&2; return 1; }
        rm -f "$merged"
    else
        cp -f "$jars/launcher-core.jar" "$dir/app/"
        case "$flavor" in
            tui) cp -f "$jars/rtml-tui.jar" "$dir/app/" ;;
            web) cp -f "$jars/voxel-web.jar" "$dir/app/" ;;
        esac
        cp -f "$ROOT/dist/windows/mc_download.dll" "$dir/app/" 2>/dev/null || true
        # 用 cmd 包装：TUI 要控制台，网页界面要能看端口输出
        local module="$([[ "$flavor" == "tui" ]] && echo rtml-tui || echo voxel-web)"
        cat > "$dir/app/forgotten-melody-$flavor.cmd" <<EOF
@echo off
rem 忘却的旋律启动器（$(pkg_title "$flavor")）
setlocal
set "HERE=%~dp0"
"%HERE%jre\\bin\\java.exe" -jar "%HERE%launcher-core.jar" --ui-module "%HERE%$module.jar" %*
endlocal
EOF
    fi
    cp -f "$ROOT/LICENSE" "$ROOT/NOTICE" "$dir/app/"
    echo "$dir"
}

make_windows_setup() {
    local flavor="$1"
    need_windows_tools || return 0
    local dir; dir="$(stage_windows "$flavor")" || return 1
    local id; id="$(pkg_id "$flavor")"

    # 只解一次 JRE
    local jre_dir="$BUILD/jre-win64"
    if [[ ! -d "$jre_dir/bin" ]]; then
        rm -rf "$jre_dir" && mkdir -p "$jre_dir"
        bsdtar -xf "$TC/jre8-win64.zip" -C "$jre_dir"
        # zip 里通常只有一层 jdk8u...-jre/，把它提上来
        # 注意 -mindepth 1：否则 find 会把 $jre_dir 自己（名字里就有 jre）当成
        # 「内层目录」，扁平化变成自己搬自己，安装出来就是 jre/jdk8u...-jre/bin/java.exe，
        # Launch4j 的 <jre><path>jre</path> 会直接找不到 java。
        local inner
        inner="$(find "$jre_dir" -mindepth 1 -maxdepth 1 -type d -name '*jre*' | head -1)"
        if [[ -n "$inner" && -d "$inner/bin" ]]; then
            shopt -s dotglob
            mv "$inner"/* "$jre_dir"/
            shopt -u dotglob
            rmdir "$inner"
        fi
    fi

    local icon="$BUILD/setup.ico"
    java -cp "$SRC_CORE" com.forgottenmelody.util.AssetCipher \
        open "$ROOT/assets/encrypted/icon.ico.enc" "$icon" >/dev/null

    local app_exe="forgotten-melody.exe"
    [[ "$flavor" != "swing" ]] && app_exe="forgotten-melody-$flavor.cmd"
    local console=0
    [[ "$flavor" != "swing" ]] && console=1
    local subdir="ForgottenMelody"
    [[ "$flavor" != "swing" ]] && subdir="ForgottenMelody-${flavor^}"

    local out_rel="dist/release/${id}-${VERSION}-win64-setup.exe"
    # NSIS 在 wine 里跑，路径用相对 + 反斜杠
    # makensis 在 wine 里会把 /home/... 当成选项，必须用相对路径；
    # /NOCD 阻止 makensis 把工作目录切到脚本所在的 build/pkg/，
    # 否则脚本里的相对 payload 路径全部失效。
    local tpl_rel="build/pkg/windows-$id.nsi"
    local tpl="$ROOT/$tpl_rel"
    sed -e "s|@PRODUCT_TITLE@|$(pkg_title "$flavor")|g" \
        -e "s|@VERSION@|$VERSION|g" \
        -e "s|@AUTHOR@|$AUTHOR|g" \
        -e "s|@PKG_ID@|$id|g" \
        -e "s|@APP_EXE@|$app_exe|g" \
        -e "s|@SHORTCUT_NAME@|$(pkg_title "$flavor")|g" \
        -e "s|@INSTALL_SUBDIR@|$subdir|g" \
        -e "s|@CONSOLE_APP@|$console|g" \
        -e "s|@PAYLOAD@|build\\\\pkg\\\\win\\\\$id\\\\app|g" \
        -e "s|@JRE_SRC@|build\\\\pkg\\\\jre-win64|g" \
        -e "s|@ICON@|build\\\\pkg\\\\setup.ico|g" \
        -e "s|@LICENSE@|LICENSE|g" \
        -e "s|@OUT_FILE@|$out_rel|g" \
        "$ROOT/scripts/packaging/windows.nsi.in" > "$tpl"

    mkdir -p "$DIST"
    ( cd "$ROOT" && WINEDEBUG=-all WINEPREFIX="${WINEPREFIX:-$HOME/.cache/fm-wine}" \
        timeout 1800 wine "$TC/nsis/nsis-3.10/Bin/makensis.exe" /NOCD /V2 /INPUTCHARSET UTF8 "$tpl_rel" ) \
        > "$BUILD/nsis-$id.log" 2>&1 || {
            echo "   makensis 失败（$flavor）：" >&2; tail -15 "$BUILD/nsis-$id.log" >&2; return 1; }
    local out="$ROOT/$out_rel"
    [[ -f "$out" ]] || { echo "   没生成 $out" >&2; return 1; }
    sub "$(basename "$out")  $(stat -c%s "$out") B"
}

# ---------------------------------------------------------------- 主流程

need_core_classes
mkdir -p "$DIST" "$BUILD"

log "版本 v$VERSION（$CHANNEL），提交 $COMMIT"
log "准备窗口版原生库"
if [[ ! -f "$ROOT/dist/windows/mc_download.dll" ]]; then
    if [[ -f "$ROOT/native-rust/target/x86_64-pc-windows-msvc/release/mc_download.dll" ]]; then
        mkdir -p "$ROOT/dist/windows"
        cp -f "$ROOT/native-rust/target/x86_64-pc-windows-msvc/release/mc_download.dll" "$ROOT/dist/windows/"
    fi
fi

for flavor in $FLAVORS; do
    log "界面：$flavor（$(pkg_id "$flavor")）"
    build_jars "$flavor" linux-x86_64
    build_jars "$flavor" windows-x86_64

    if [[ -z "$ONLY" || "$ONLY" == "tarball" ]]; then make_tarball "$flavor"; fi
    if [[ -z "$ONLY" || "$ONLY" == "deb" ]];     then make_deb "$flavor"; fi
    if [[ -z "$ONLY" || "$ONLY" == "pacman" ]];  then make_pacman "$flavor"; fi
    if [[ -z "$ONLY" || "$ONLY" == "rpm" ]];     then make_rpm "$flavor"; fi
    if [[ -z "$ONLY" || "$ONLY" == "appimage" ]];then make_appimage "$flavor"; fi
    if [[ -z "$ONLY" || "$ONLY" == "windows" ]]; then make_windows_setup "$flavor"; fi
done

log "产物体积"
( cd "$DIST" && ls -la --time-style=+ | awk 'NR>1 && NF>=5 {printf "   %-56s %12d B\n", $6, $5}' )
log "完成：$(ls "$DIST" | wc -l) 个文件，合计 $(du -sh "$DIST" | awk '{print $1}')"
