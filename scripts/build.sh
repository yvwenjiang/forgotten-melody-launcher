#!/usr/bin/env bash
# SPDX-License-Identifier: LGPL-3.0-or-later
# Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
# 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。

set -euo pipefail

# 优先使用 rustup 管理的工具链（系统 cargo 可能没有 nightly/build-std）
if [[ -x "$HOME/.cargo/bin/rustup" ]]; then
    export PATH="$HOME/.cargo/bin:$PATH"
    export RUSTUP_HOME="${RUSTUP_HOME:-$HOME/.rustup}"
    export CARGO_HOME="${CARGO_HOME:-$HOME/.cargo}"
fi

ROOT="$(cd "$(dirname "$0")/.." && pwd)"

# zopfli（可选）装在 build/py/lib/python*/site-packages，比 zlib -9 多压 3–5%
for _d in "$ROOT/build/py/lib"/python*/site-packages; do
    [[ -d "$_d" ]] && export PYTHONPATH="$_d${PYTHONPATH:+:$PYTHONPATH}"
done


DIST="$ROOT/dist"
BUILD="$ROOT/build"
mkdir -p "$DIST/linux" "$DIST/windows" "$BUILD"

DO_EXE=1
for a in "$@"; do
    case "$a" in
        --no-exe|--skip-launch4j) DO_EXE=0 ;;
        --obfuscate-only) OBF_ONLY=1; DO_EXE=0 ;;
    esac
done

case "$OSTYPE" in
    msys*|cygwin*) LIB="mc_download.dll" ;;
    darwin*)       LIB="libmc_download.dylib" ;;
    *)             LIB="libmc_download.so" ;;
esac

echo "== [1/6] 构建 Rust 下载核心 =="
# 若 build-native.sh 已产出规范化的小体积库（nightly build-std + immediate-abort，
# 比默认构建小 40% 左右），直接用它，避免这里再编一个大一倍的版本覆盖掉。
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
# 同时留一份未压缩的原生库到 dist/native/：package.sh 打 Linux 包时用它，
# 这样「单文件构建」和「发行包」用的是同一份二进制。
_NV="$(sed -n 's/.*LAUNCHER_VERSION = "\([^"]*\)".*/\1/p' \
    "$ROOT/launcher-java/core/src/main/java/com/forgottenmelody/mc/MinecraftLauncher.java")"
_NA="$(uname -m)"
if [[ -n "$_NV" && ( "$_NA" == x86_64 || "$_NA" == aarch64 ) ]]; then
    mkdir -p "$ROOT/dist/native"
    _canon="$ROOT/dist/native/mc_download-$_NV-linux-$_NA.so"
    # build-native.sh 先跑过的话已经有同一份源码的产物；两者都是本次构建，
    # 留小的那个（force-unwind-tables 等细节会让两者差几千字节）。
    if [[ ! -f "$_canon" ]] || [[ "$(stat -c%s "$DIST/linux/$LIB")" -lt "$(stat -c%s "$_canon")" ]]; then
        cp -f "$DIST/linux/$LIB" "$_canon"
    else
        cp -f "$_canon" "$DIST/linux/$LIB"
    fi
fi
python3 "$ROOT/scripts/deflate.py" "$DIST/linux/$LIB" "$DIST/linux/$LIB.deflate"
rm -f "$DIST/linux/$LIB"

echo "== [2/6] 编译 Java（两阶段：core → ui） =="
CLASSES="$BUILD/classes"
# 先编 core（业务，classpath 里没有 ui：任何反向依赖都会编译失败），再编 ui。
# 这是「两个 JAR」的硬约束，不是约定。
"$ROOT/scripts/compile-java.sh" "$CLASSES" --separate | sed 's/^/     /'
CORE_CLASSES="$BUILD/classes-core"
UI_CLASSES="$BUILD/classes-ui"
echo "     OK"

echo "== [3/6] 混淆（ProGuard，可选） =="
# ProGuard 只做混淆（不改语义）：把类名/字段名换成短名字，classes.bin 通常小 8–10%。
# 下载不到 ProGuard 或设置 OBFUSCATE=0 时自动跳过，产物功能一致、只是稍大。
OBFUSCATED=""
if [[ "${OBFUSCATE:-1}" -eq 1 ]] && "$ROOT/scripts/get-proguard.sh" >/dev/null 2>&1; then
    PG="$BUILD/proguard"
    PG_IN="$BUILD/obfuscate-in"
    PG_OUT="$BUILD/obfuscate-out"
    rm -rf "$PG_IN" "$PG_OUT"
    mkdir -p "$PG_IN" "$PG_OUT"
    cp -r "$CLASSES/." "$PG_IN/"
    # Boot / OptiFineHeadless 是「松散 class」：ProGuard 重写这两类的字节码时会
    # 踩到 verify 错误（Boot.main 的三元表达式里 ClassLoader 类型推断），
    # 而且它们本来就不进 classes.bin。这里把它们排除出混淆，处理完再原样拷回。
    rm -f "$PG_IN/com/forgottenmelody/Boot.class" \
          "$PG_IN/com/forgottenmelody/Boot\$PackedClassLoader.class" \
          "$PG_IN/com/forgottenmelody/mc/OptiFineHeadless.class"
    # 说明：NativeBridge / NativeCore 必须**参与**混淆（名字由 -keep 保住）。
    # 之前把它们排除在混淆之外，结果它们引用的 Paths 等类被改名，
    # 运行时 NoClassDefFoundError 被 catch 掉，原生库静默加载失败。
    sed -e "s|proguard-dict.txt|$ROOT/launcher-java/proguard-dict.txt|" \
        "$ROOT/launcher-java/proguard.pro" > "$BUILD/obfuscate.pro"
    # 注入 JDK 类库：没有它 ProGuard 认不出「接口实现」，会把 Runnable.run()
    # 之类的方法改名，运行期直接 AbstractMethodError。
    JDK_HOME="$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")"
    if [[ -d "$JDK_HOME/jmods" ]]; then
        : > "$BUILD/obfuscate-libs.pro"
        # jdk.httpserver 必须在内：网页界面实现 com.sun.net.httpserver.HttpHandler，
        # 少了它 ProGuard 认不出「这是接口实现」，会把 handle() 改名，
        # 运行期抛 AbstractMethodError —— 而 JDK 的 httpserver 会把它吞掉，
        # 客户端只看到「连接被关闭、零字节」，日志里一个字都没有。
        for mod in java.base java.desktop java.logging java.xml java.naming java.management jdk.httpserver; do
            f="$JDK_HOME/jmods/$mod.jmod"
            [[ -f "$f" ]] && printf -- "-libraryjars %s(!**.jar;!module-info.class)\n" "$f" \
                >> "$BUILD/obfuscate-libs.pro"
        done
    else
        # JDK 8（无 jmods）或找不到时保守处理：保留所有方法名，只混淆类名
        printf -- "-keepclassmembers class * { <methods>; }\n" > "$BUILD/obfuscate-libs.pro"
    fi
    printf -- "-injars %s\n-outjars %s\n" "$PG_IN" "$PG_OUT" > "$BUILD/obfuscate-head.pro"
    cat "$BUILD/obfuscate-head.pro" "$BUILD/obfuscate-libs.pro" "$BUILD/obfuscate.pro" \
        > "$BUILD/obfuscate-run.pro"
    if java -cp "$PG/proguard-base.jar:$PG/proguard-core.jar:$PG/log4j-api.jar:$PG/log4j-core.jar:$PG/json.jar" \
            proguard.ProGuard @"$BUILD/obfuscate-run.pro" > "$BUILD/obfuscate.log" 2>&1; then
        cp -f "$CLASSES/com/forgottenmelody/Boot.class" "$PG_OUT/com/forgottenmelody/" 2>/dev/null || true
        cp -f "$CLASSES/com/forgottenmelody/Boot\$PackedClassLoader.class" "$PG_OUT/com/forgottenmelody/" 2>/dev/null || true
        mkdir -p "$PG_OUT/com/forgottenmelody/mc"
        cp -f "$CLASSES/com/forgottenmelody/mc/OptiFineHeadless.class" "$PG_OUT/com/forgottenmelody/mc/" 2>/dev/null || true

        if [[ -f "$PG_OUT/com/forgottenmelody/Boot.class" ]]; then
            OBFUSCATED="$PG_OUT"
            echo "     OK（ProGuard 混淆完成）"
        else
            echo "     !!! 产物缺 Boot.class，跳过混淆"
        fi
    else
        echo "     !!! ProGuard 失败（见 build/obfuscate.log），跳过混淆"
    fi
else
    echo "     跳过（未安装 ProGuard 或 OBFUSCATE=0）"
fi
PACK_SRC="${OBFUSCATED:-$CLASSES}"

if [[ "${OBF_ONLY:-0}" -eq 1 ]]; then
    # 供 scripts/package.sh 复用：只跑混淆，不继续打包。
    if [[ -n "$OBFUSCATED" ]]; then
        echo "== 仅混淆：产物 $OBFUSCATED =="
        exit 0
    fi
    echo "混淆未成功（可能缺 ProGuard），发行包将使用未收缩的类" >&2
    exit 3
fi

echo "== [4/6] 打包两个 JAR（core + ui） =="
# 资源（图片/皮肤）只属于界面，放 ui jar；原生下载核心放 core jar。
# 版本号只有一个来源：MinecraftLauncher.LAUNCHER_VERSION
L4J_VERSION="$(sed -n 's/.*LAUNCHER_VERSION = "\([^"]*\)".*/\1/p' \
    "$ROOT/launcher-java/core/src/main/java/com/forgottenmelody/mc/MinecraftLauncher.java")"
[[ -n "$L4J_VERSION" ]] || L4J_VERSION="1.0.0"

RES="$BUILD/resources"
rm -rf "$RES" && mkdir -p "$RES"
cp -r "$ROOT/launcher-java/ui/src/main/resources/." "$RES/" 2>/dev/null || true
# 网页界面资源（app.js / style.css / index.html）跟着 ui jar 走，
# 这样 `java -jar launcher-ui.jar --web` 不依赖 dist/modules/voxel-web.jar。
cp -r "$ROOT/ui-modules/voxel-web/src/main/resources/web" "$RES/" 2>/dev/null || true
# 网页文本资源预压缩：app.js 67 KB + style.css 72 KB 直接进单文件 EXE 太贵，
# gzip 后合计约 25 KB（WebServer.loadAsset 会优先读 .gz）。
for f in index.html style.css app.js; do
    if [[ -f "$RES/web/$f" ]]; then
        gzip -9 -c "$RES/web/$f" > "$RES/web/$f.gz" && rm -f "$RES/web/$f"
    fi
done
# LGPL 第 4 条：分发二进制时必须附许可与第三方说明
mkdir -p "$RES/META-INF"
cp -f "$ROOT/LICENSE" "$ROOT/NOTICE" "$RES/META-INF/" 2>/dev/null || true
# 分片授权：MIT / GPL-3.0 / LGPL-3.0 三份全文都必须随包（LGPL 与 GPL 互相引用）
mkdir -p "$RES/META-INF/LICENSES" 2>/dev/null || true
cp -f "$ROOT/LICENSES/"*.txt "$RES/META-INF/LICENSES/" 2>/dev/null || true
# 不带界面资源，但许可与第三方说明必须跟着每个 JAR 走（LGPL 第 4 条）
EMPTY_RES="$BUILD/resources-empty"
rm -rf "$EMPTY_RES" && mkdir -p "$EMPTY_RES/META-INF"
cp -f "$RES/META-INF/build-info.properties" "$EMPTY_RES/META-INF/" 2>/dev/null || true
cp -f "$ROOT/LICENSE" "$ROOT/NOTICE" "$EMPTY_RES/META-INF/" 2>/dev/null || true
mkdir -p "$EMPTY_RES/META-INF/LICENSES" 2>/dev/null || true
cp -f "$ROOT/LICENSES/"*.txt "$EMPTY_RES/META-INF/LICENSES/" 2>/dev/null || true
# 构建标识（发行物内部自证是哪次构建，重命名文件名也丢不掉）
BUILD_COMMIT="$(cd "$ROOT" && git rev-parse --short HEAD 2>/dev/null || echo unknown)"
[[ -n "$(cd "$ROOT" && git status --porcelain 2>/dev/null)" ]] && BUILD_COMMIT="$BUILD_COMMIT-dirty"
BUILD_TIME="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
for d in "$RES" "$EMPTY_RES"; do
    mkdir -p "$d/META-INF"
    cat > "$d/META-INF/build-info.properties" <<INFO
# 由 scripts/build.sh 生成（开发/单文件构建）。正式发行包由 scripts/package.sh 生成。
build.project=unfinished-strings
build.version=$L4J_VERSION
build.channel=dev
build.flavor=multi
build.platform=$(uname -s | tr 'A-Z' 'a-z')-$(uname -m)
build.commit=$BUILD_COMMIT
build.time=$BUILD_TIME
build.author=yvwenjiang
INFO
done

WIN_NATIVE="$BUILD/native-windows"
mkdir -p "$WIN_NATIVE"
if [[ -f "$DIST/windows/mc_download.dll" ]]; then
    mv -f "$DIST/windows/mc_download.dll" "$WIN_NATIVE/mc_download.dll"
fi
# 单文件 EXE 内嵌的 DLL：优先用 dist/native/ 里的规范产物（build-native.sh 出的，
# 与发行包同一份二进制）。x86_64 上 **不带** build-std —— 实测该目标 build-std
# 反而大 25%（393 216 B vs 315 392 B），和 Linux 的结论相反。
if [[ "$DO_EXE" -eq 1 ]]; then
    WINCANON="$ROOT/dist/native/mc_download-$L4J_VERSION-windows-x86_64.dll"
    if [[ -f "$WINCANON" ]]; then
        echo "     内嵌 DLL ← dist/native/$(basename "$WINCANON")"
        cp -f "$WINCANON" "$WIN_NATIVE/mc_download.dll"
    elif command -v cargo-xwin >/dev/null 2>&1; then
        echo "     交叉编译 Windows DLL（cargo-xwin，不带 build-std）"
        (cd "$ROOT/native-rust" && env -u RUSTFLAGS \
            CARGO_TARGET_DIR="$BUILD/target-win-x64" cargo xwin build --release \
            --target x86_64-pc-windows-msvc) >/dev/null 2>&1
        cp -f "$BUILD/target-win-x64/x86_64-pc-windows-msvc/release/mc_download.dll" \
            "$WIN_NATIVE/mc_download.dll" 2>/dev/null || true
    fi
    if [[ -f "$WIN_NATIVE/mc_download.dll" ]]; then
        echo "     内嵌 DLL $(stat -c%s "$WIN_NATIVE/mc_download.dll") B"
    fi
fi

# Linux/macOS 的原生库是散放的 .deflate（NativeCore 会去 jar 旁边找），
# 所以 Linux 的 JAR 里**不放** Windows DLL——否则每个 Linux 用户白背 186 KB。
echo "     launcher-core.jar（业务，无界面，可 --core-service）"
python3 "$ROOT/scripts/packjar.py" "$PACK_SRC" "$EMPTY_RES" "$DIST/linux/launcher-core.jar" \
    --blob=core | sed 's/^/       /'
echo "     launcher-ui.jar（界面，Class-Path: launcher-core.jar）"
python3 "$ROOT/scripts/packjar.py" "$PACK_SRC" "$RES" "$DIST/linux/launcher-ui.jar" \
    --blob=ui --class-path=launcher-core.jar | sed 's/^/       /'
# 便捷包：两个 blob + 资源，可直接 java -jar 跑界面（仍然不含 Windows DLL）
python3 "$ROOT/scripts/packjar.py" "$PACK_SRC" "$RES" "$DIST/linux/launcher.jar" \
    --blob=both | sed 's/^/       /'

# 单文件 EXE 需要「两个 blob + DLL」都在一个 jar 里（Launch4j 只能包一个 jar）
MERGED="$BUILD/launcher-merged.jar"
# 单文件 EXE 是 **Swing 版**：网页界面（voxel 包 + web/ 资源）在这里没用，
# 但它的每个字节都要玩家下载，所以从 EXE 的 blob 与资源里排掉。
# 需要网页界面请用网页版发行包（或 java -jar launcher-ui.jar --web）。
RES_EXE="$BUILD/resources-exe"
rm -rf "$RES_EXE" && mkdir -p "$RES_EXE"
cp -r "$RES/." "$RES_EXE/"
rm -rf "$RES_EXE/web"
if [[ -f "$WIN_NATIVE/mc_download.dll" ]]; then
    python3 "$ROOT/scripts/packjar.py" "$PACK_SRC" "$RES_EXE" "$MERGED" \
        --blob=both "--native=$WIN_NATIVE/mc_download.dll" \
        --skip-class-prefix=com.forgottenmelody.ui.voxel | sed 's/^/       /'
else
    cp -f "$DIST/linux/launcher.jar" "$MERGED"
fi

# 单文件 EXE 不再需要散落的 jar / bat
rm -f "$DIST/windows/launcher.jar" "$DIST/windows/run.bat"

echo "== [5/6] 附加界面模块（ui-modules，单独发行） =="
"$ROOT/scripts/build-modules.sh" "$CORE_CLASSES" "$DIST/modules" | sed 's/^/     /'

echo "== [6/6] 打包单文件 EXE（JAR + DLL 全部内嵌） =="
if [[ "$DO_EXE" -eq 1 ]]; then
    if [[ ! -f "$WIN_NATIVE/mc_download.dll" ]]; then
        echo "     !!! 缺 Windows DLL，EXE 将退回不含原生核心的版本"
        # DLL 已在步骤 [4] 之前准备好（见 WIN_NATIVE 段），这里不再重建。
    fi
    if [[ -f "$WIN_NATIVE/mc_download.dll" ]]; then
        cp -f "$MERGED" "$BUILD/launcher.exe.jar"
        "$ROOT/scripts/get-launch4j.sh"
        L4J="$BUILD/launch4j"
        # EXE 图标直接取仓库里的原版素材（不再有加密容器这一层）
        EXE_ICON="$ROOT/assets/unfinished-strings.ico"
        sed -e "s|<jar>launcher.exe.jar</jar>|<jar>$BUILD/launcher.exe.jar</jar>|" \
            -e "s|<fileVersion>[^<]*</fileVersion>|<fileVersion>$L4J_VERSION.0</fileVersion>|" \
            -e "s|<productVersion>[^<]*</productVersion>|<productVersion>$L4J_VERSION.0</productVersion>|" \
            -e "s|<txtFileVersion>[^<]*</txtFileVersion>|<txtFileVersion>$L4J_VERSION</txtFileVersion>|" \
            -e "s|<txtProductVersion>[^<]*</txtProductVersion>|<txtProductVersion>$L4J_VERSION</txtProductVersion>|" \
            -e "s|<outfile>unfinished-strings.exe</outfile>|<outfile>$DIST/windows/unfinished-strings.exe</outfile>|" \
            -e "s|<icon>build/mclauncher.ico</icon>|<icon>$EXE_ICON</icon>|" \
            -e "s|<manifest>build/launcher.manifest</manifest>|<manifest>$ROOT/scripts/launcher.manifest</manifest>|" \
            "$ROOT/scripts/launch4j-single.xml" > "$BUILD/launch4j-single.xml"
        java -cp "$L4J/launch4j.jar:$L4J/launch4j-core.jar:$L4J/lib/xstream.jar:$L4J/lib/xmlpull.jar:$L4J/lib/kxml2.jar" \
            net.sf.launch4j.Main "$BUILD/launch4j-single.xml" 2>&1 \
            | grep -E "Successfully created|BuilderException|ExecException|Error" || true
        if [[ -f "$DIST/windows/unfinished-strings.exe" ]]; then
            # 发行文件不再带作者后缀；署名改由 EXE 版本信息与包元数据承载
            echo "     -> dist/windows/unfinished-strings.exe"
        else
            echo "     !!! EXE 生成失败（见上面的 Launch4j 输出）"
        fi
    else
        echo "     !!! 缺少 Windows 原生库，跳过单 EXE"
    fi
else
    echo "     已跳过（--no-exe）"
fi

echo "== 体积校验 =="
size_of() { stat -c%s "$1" 2>/dev/null || stat -f%z "$1"; }
WIN_TOTAL=0
LINUX_TOTAL=0
if [[ -f "$DIST/windows/unfinished-strings.exe" ]]; then
    SZ=$(size_of "$DIST/windows/unfinished-strings.exe")
    WIN_TOTAL=$((WIN_TOTAL + SZ))
    printf "%-34s %10s B\n" "dist/windows/unfinished-strings.exe" "$SZ"
fi
# 两个 JAR 是正式产物；launcher.jar 只是「两 blob 合一」的便捷包（java -jar 直接跑），
# 不重复计入预算，否则会看起来凭空多出一份体积。
for f in "launcher-core.jar" "launcher-ui.jar" "$LIB.deflate" "run.sh"; do
    if [[ -f "$DIST/linux/$f" ]]; then
        SZ=$(size_of "$DIST/linux/$f")
        LINUX_TOTAL=$((LINUX_TOTAL + SZ))
        printf "%-34s %10s B\n" "dist/linux/$f" "$SZ"
    fi
done
if [[ -d "$DIST/modules" ]]; then
    for m in "$DIST"/modules/*.jar; do
        [[ -f "$m" ]] && printf "%-34s %10s B\n" "modules/$(basename "$m")" "$(size_of "$m")"
    done
fi
printf "%-34s %10s B\n" "（便捷包）launcher.jar" "$(size_of "$DIST/linux/launcher.jar")"
printf "%-34s %10s B\n" "Windows 单文件合计" "$WIN_TOTAL"
printf "%-34s %10s B\n" "Linux 合计" "$LINUX_TOTAL"
STATUS=0
[[ "$WIN_TOTAL" -gt 1048576 ]] && { echo "!!! Windows EXE 超过 1 MB 预算"; STATUS=1; }
[[ "$LINUX_TOTAL" -gt 1048576 ]] && { echo "!!! Linux 发行物超过 1 MB 预算"; STATUS=1; }
if [[ "$STATUS" -eq 0 ]]; then
    echo "体积均在 1 MB 预算内 ✓"
elif [[ "${FM_SKIP_SIZE_CHECK:-0}" == "1" ]]; then
    echo "CI 发行构建继续；归档体积将在打包步骤中验证。"
else
    exit 1
fi
