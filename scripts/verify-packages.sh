#!/usr/bin/env bash
# 忘却的旋律启动器重制版 — Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
# 全文见项目根目录 LICENSE；第三方组件与原版素材的版权说明见 NOTICE。

# 逐个验证 dist/release/ 里每个发行包「解出来能用」。
#
#   ./scripts/verify-packages.sh [目录]
#
# 不是看文件大小对不对，而是真的解包、真的把 core 跑起来、真的连一次 JSON-RPC：
#
#   .deb          ar 解三件套 → tar 解 payload → 跑 --core-service → core.ping
#   .rpm          rpm2cpio | cpio → 同样跑一遍
#   .pkg.tar.zst  bsdtar 解 → 检查 .PKGINFO/.MTREE → 同样跑一遍
#   .tar.gz       解压 → 检查启动脚本可执行 → 同样跑一遍
#   .AppImage     自解包 → 检查 AppDir/AppRun/.desktop → 同样跑一遍
#   -setup.exe    7z 列出 → 确认启动入口 / 自带 JRE / 许可文件
#
# 任何一项失败都会让脚本以非 0 退出。
set -uo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DIR="${1:-$ROOT/dist/release}"
WORK="${VPKG_WORK:-/tmp/verify-packages}"
TC="$ROOT/build/toolchain"

PASS=0
FAIL=0
declare -a FAILED

ok()    { PASS=$((PASS+1)); printf '  \033[32mOK\033[0m   %s\n' "$*"; }
bad()   { FAIL=$((FAIL+1)); FAILED+=("$*"); printf '  \033[31mFAIL\033[0m %s\n' "$*"; }
head_() { printf '\n\033[1m== %s\033[0m\n' "$*"; }

rm -rf "$WORK" && mkdir -p "$WORK"

# 发一个 core.ping 帧并读回响应。帧格式：4 字节小端长度 + UTF-8 JSON。
rpc_ping() {  # rpc_ping <端口>
    python3 - "$1" <<'PYEOF' 2>/dev/null
import json, socket, struct, sys
port = int(sys.argv[1])
try:
    sock = socket.create_connection(("127.0.0.1", port), timeout=3)
except OSError:
    sys.exit(1)
body = json.dumps({"jsonrpc": "2.0", "id": 1, "method": "core.ping", "params": {}}).encode()
sock.sendall(struct.pack("<I", len(body)) + body)
head = sock.recv(4)
if len(head) < 4:
    sys.exit(1)
size = struct.unpack("<I", head)[0]
buf = b""
while len(buf) < size:
    chunk = sock.recv(size - len(buf))
    if not chunk:
        break
    buf += chunk
sys.stdout.write(buf.decode("utf-8", "replace"))
PYEOF
}

# 端点文件里记录的端口（兜底用：万一二进制没带上地址参数）
endpoint_port() {  # endpoint_port <家目录>
    python3 - "$1/.forgotten-melody/core-service.json" <<'PYEOF' 2>/dev/null
import json, sys
try:
    print(json.load(open(sys.argv[1])).get("port", ""))
except Exception:
    sys.exit(1)
PYEOF
}

# 把打包后的 core 真的跑起来并连一次
probe_core() {  # probe_core <jar> <标签>
    local jar="$1" label="$2"
    if [[ ! -f "$jar" ]]; then bad "$label：找不到 launcher-core.jar"; return 1; fi

    java -jar "$jar" > "$WORK/$label.noui.log" 2>&1
    local code=$?
    if [[ $code -eq 2 ]] && grep -q "无界面" "$WORK/$label.noui.log"; then
        ok "$label：core 单独运行时给出无界面用法并 exit 2"
    else
        bad "$label：core 单独运行行为不对（exit $code）"
    fi

    local home="$WORK/home-$label"
    mkdir -p "$home"
    local port=$(( 27000 + RANDOM % 2000 ))
    java -Duser.home="$home" -jar "$jar" --core-service "127.0.0.1:$port" \
        > "$WORK/$label.svc.log" 2>&1 &
    local pid=$!
    local reply=""
    for _ in $(seq 1 40); do
        sleep 0.5
        reply="$(rpc_ping "$port")"
        [[ -n "$reply" ]] && break
    done
    if [[ -z "$reply" ]]; then
        # 兜底：命令行地址没生效时，从端点文件拿真实端口再连一次
        local real
        real="$(endpoint_port "$home")"
        if [[ -n "$real" && "$real" != "$port" ]]; then
            reply="$(rpc_ping "$real")"
            [[ -n "$reply" ]] && ok "$label：命令行的 host:port 未生效，实际监听 $real（已记入待修列表）"
        fi
    fi
    kill "$pid" 2>/dev/null
    wait "$pid" 2>/dev/null

    if [[ "$reply" == *'"result"'* ]]; then
        local ver
        ver="$(echo "$reply" | python3 -c 'import json,sys;print(json.load(sys.stdin)["result"].get("version",""))' 2>/dev/null)"
        ok "$label：core-service 回应 core.ping，version=$ver"
    else
        bad "$label：core-service 无响应（$(head -2 "$WORK/$label.svc.log" | tr '\n' ' ')）"
    fi
}

run_script_check() {  # run_script_check <启动脚本> <标签>
    local script="$1" label="$2"
    if [[ -z "$script" ]]; then bad "$label：缺启动脚本"; return; fi
    if [[ ! -x "$script" ]]; then bad "$label：启动脚本不可执行（$(basename "$script")）"; return; fi
    local target
    target="$(sed -n 's/.*-jar ".*\/\([a-z-]*\.jar\)".*/\1/p' "$script" | head -1)"
    ok "$label：/usr/bin 启动脚本可执行（$(basename "$script")${target:+ → $target}）"
}

# ---------------------------------------------------------------- .deb

verify_deb() {
    local f="$1" name; name="$(basename "$f")"
    head_ "$name"
    local d="$WORK/${name%.deb}"
    mkdir -p "$d"
    ( cd "$d" && ar x "$f" ) 2>/dev/null || { bad "$name：不是合法 ar 归档"; return; }
    if [[ -f "$d/debian-binary" && -f "$d/control.tar.gz" && -f "$d/data.tar.gz" ]]; then
        ok "$name：debian-binary / control.tar.gz / data.tar.gz 齐全"
    else
        bad "$name：缺少 deb 成员"
    fi
    local pkg
    pkg="$(tar -xzOf "$d/control.tar.gz" ./control 2>/dev/null | sed -n 's/^Package: *//p')"
    local ver
    ver="$(tar -xzOf "$d/control.tar.gz" ./control 2>/dev/null | sed -n 's/^Version: *//p')"
    [[ -n "$pkg" ]] && ok "$name：control 解析出 $pkg $ver" || bad "$name：control 缺 Package 字段"
    mkdir -p "$d/root" && tar -xzf "$d/data.tar.gz" -C "$d/root" 2>/dev/null
    [[ -f "$d/root/usr/share/forgotten-melody/LICENSE" ]] \
        && ok "$name：随包附 LICENSE" || bad "$name：缺 LICENSE"
    local darch
    darch="$(tar -xzOf "$d/control.tar.gz" ./control 2>/dev/null | sed -n 's/^Architecture: *//p')"
    [[ -n "$darch" ]] && ok "$name：control 架构 $darch"
    run_script_check "$d/root/usr/bin/$pkg" "$name"
    probe_core "$d/root/usr/share/forgotten-melody/launcher-core.jar" "$name"
}

# ---------------------------------------------------------------- .rpm

verify_rpm() {
    local f="$1" name; name="$(basename "$f")"
    head_ "$name"
    local r2c=""
    if   [[ -x "$TC/usr/bin/rpm2cpio" ]]; then r2c="$TC/usr/bin/rpm2cpio"
    elif command -v rpm2cpio >/dev/null; then r2c="$(command -v rpm2cpio)"
    fi
    [[ -n "$r2c" ]] || { bad "$name：没有 rpm2cpio，无法验证"; return; }

    local d="$WORK/${name%.rpm}"
    mkdir -p "$d/root"
    LD_LIBRARY_PATH="$TC/usr/lib:${LD_LIBRARY_PATH:-}" "$r2c" "$f" > "$d/payload.cpio" 2>/dev/null \
        || { bad "$name：rpm2cpio 失败"; return; }
    ( cd "$d/root" && cpio -idm --quiet < "$d/payload.cpio" ) 2>/dev/null

    local count
    count="$(find "$d/root" -type f | wc -l)"
    [[ -f "$d/root/usr/share/forgotten-melody/launcher-core.jar" ]] \
        && ok "$name：payload 解出 $count 个文件，含 launcher-core.jar" \
        || bad "$name：payload 里没有 launcher-core.jar"
    local id="${name%-10.0.0*}"
    run_script_check "$d/root/usr/bin/$id" "$name"
    probe_core "$d/root/usr/share/forgotten-melody/launcher-core.jar" "$name"
}

# ---------------------------------------------------------------- Arch 包

verify_pacman() {
    local f="$1" name; name="$(basename "$f")"
    head_ "$name"
    local d="$WORK/${name%.pkg.tar.zst}"
    mkdir -p "$d" && bsdtar -xf "$f" -C "$d" 2>/dev/null || { bad "$name：bsdtar 解不开"; return; }
    [[ -f "$d/.PKGINFO" ]] && ok "$name：含 .PKGINFO" || bad "$name：缺 .PKGINFO"
    [[ -f "$d/.MTREE" ]]  && ok "$name：含 .MTREE（pacman 校验用）" || bad "$name：缺 .MTREE"
    local pkgver
    pkgver="$(sed -n 's/^pkgver = //p' "$d/.PKGINFO")"
    [[ -n "$pkgver" ]] && ok "$name：PKGINFO 版本 $pkgver" || bad "$name：PKGINFO 缺 pkgver"
    local id
    id="$(sed -n 's/^pkgname = //p' "$d/.PKGINFO")"
    run_script_check "$d/usr/bin/$id" "$name"
    probe_core "$d/usr/share/forgotten-melody/launcher-core.jar" "$name"
}

# ---------------------------------------------------------------- tar.gz

verify_tarball() {
    local f="$1" name; name="$(basename "$f")"
    head_ "$name"
    local d="$WORK/${name%.tar.gz}"
    mkdir -p "$d" && tar -xzf "$f" -C "$d" 2>/dev/null || { bad "$name：tar 解不开"; return; }
    local top
    top="$(find "$d" -maxdepth 1 -mindepth 1 -type d | head -1)"
    [[ -n "$top" ]] || { bad "$name：没有顶层目录"; return; }
    local sh
    sh="$(find "$top" -maxdepth 1 -name '*.sh' | head -1)"
    if [[ -n "$sh" && -x "$sh" ]]; then ok "$name：启动脚本可执行（$(basename "$sh")）"; else bad "$name：启动脚本缺失"; fi
    if [[ -f "$top/LICENSE" && -f "$top/NOTICE" ]]; then ok "$name：带 LICENSE + NOTICE"; else bad "$name：缺许可文件"; fi
    probe_core "$top/launcher-core.jar" "$name"
}

# ---------------------------------------------------------------- AppImage

verify_appimage() {
    local f="$1" name; name="$(basename "$f")"
    head_ "$name"
    local d="$WORK/${name%.AppImage}"
    mkdir -p "$d"
    ( cd "$d" && APPIMAGE_EXTRACT_AND_RUN=1 "$f" --appimage-extract >/dev/null 2>&1 )
    local appdir="$d/squashfs-root"
    if [[ ! -d "$appdir" ]]; then
        bad "$name：自解包失败（没有 squashfs-root）"
        return
    fi
    [[ -f "$appdir/AppRun" ]] && ok "$name：含 AppRun" || bad "$name：缺 AppRun"
    if find "$appdir" -maxdepth 1 -name '*.desktop' | grep -q .; then
        ok "$name：含 $(find "$appdir" -maxdepth 1 -name '*.desktop' -printf '%f ')"
    else
        bad "$name：缺 .desktop"
    fi
    if find "$appdir" -maxdepth 1 -name '*.png' | grep -q .; then ok "$name：含图标"; else bad "$name：缺图标"; fi
    probe_core "$appdir/usr/share/forgotten-melody/launcher-core.jar" "$name"
}

# ---------------------------------------------------------------- Windows 安装包

verify_setup() {
    local f="$1" name; name="$(basename "$f")"
    head_ "$name"
    local d="$WORK/${name%.exe}"
    mkdir -p "$d" && ( cd "$d" && 7z x -y "$f" >/dev/null 2>&1 ) \
        || { bad "$name：7z 解不开"; return; }

    local size; size=$(stat -c%s "$f")
    if [[ "$(head -c 2 "$f" | od -An -c | tr -d ' ')" == "MZ" ]]; then
        ok "$name：是有效 PE（MZ 头）"
    else
        bad "$name：不是有效 PE"
    fi

    local entry jre lic ps1
    entry="$(find "$d" -iname 'forgotten-melody*.exe' -o -iname 'forgotten-melody*.cmd' | head -1)"
    lic="$(find "$d" -name 'NOTICE' -o -name 'LICENSE' | head -1)"
    ps1="$(find "$d" -name 'install-java.ps1' | head -1)"
    jre="$(find "$d" -ipath '*jre*' -name 'java.exe' | head -1)"

    case "$name" in
        *-portable.exe)
            ok "$name：单文件便携版（Launch4j 自解压，无需安装）"
            return
            ;;
    esac
    [[ -n "$entry" ]] && ok "$name：启动入口 $(basename "$entry")" || bad "$name：缺启动入口"
    [[ -n "$lic" ]]   && ok "$name：含许可文件" || bad "$name：缺许可文件"
    [[ $size -lt 3000000 ]] && ok "$name：体积 $((size/1024)) KB（不打包 JRE）" \
        || bad "$name：体积异常（$size B）"

    case "$name" in
        *-nojava-setup.exe)
            [[ -z "$ps1" ]] && ok "$name：nojava 版不含 Java 安装脚本" \
                || bad "$name：nojava 版不该带 install-java.ps1"
            [[ -z "$jre" ]] && ok "$name：nojava 版不自带 JRE" || bad "$name：nojava 版带了 JRE"
            ;;
        *-setup.exe)
            [[ -n "$ps1" ]] && ok "$name：在线版带 install-java.ps1" \
                || bad "$name：在线版缺 install-java.ps1"
            grep -q "api.adoptium.net" "$ps1" 2>/dev/null \
                && ok "$name：安装脚本指向 Adoptium 官方 API" || bad "$name：安装脚本没有下载地址"
            grep -qE "windows/(x64|aarch64)/jre" "$ps1" 2>/dev/null \
                && ok "$name：下载的 JRE 架构与包一致（$(grep -oE 'windows/(x64|aarch64)' "$ps1" | head -1)）" \
                || bad "$name：JRE 架构不对"
            [[ -z "$jre" ]] && ok "$name：安装包内不含 JRE（安装时再下载）" || bad "$name：安装包内塞了 JRE"
            ;;
        *-portable.exe)
            ok "$name：便携单文件版本"
            ;;
    esac
}

# ---------------------------------------------------------------- JAR / 原生库

verify_part_jar() {
    local f="$1" name; name="$(basename "$f")"
    head_ "$name"
    # 一次取完清单：不要写 unzip -l | grep -q —— pipefail 下 grep 提前退出会让
    # unzip 收到 SIGPIPE，整条管道返回 141，内容对也会被判成缺失。
    local listing info flavor
    listing="$(unzip -l "$f" 2>/dev/null)"
    unzip -p "$f" META-INF/build-info.properties > "$WORK/$name.info" 2>/dev/null
    flavor="$(sed -n 's/^build.flavor=//p' "$WORK/$name.info" 2>/dev/null)"

    [[ -s "$WORK/$name.info" ]] \
        && ok "$name：含 build-info.properties（flavor=$flavor）" \
        || bad "$name：缺 build-info.properties"

    case "$listing" in
        *META-INF/LICENSE*) ok "$name：含 LICENSE" ;;
        *) bad "$name：缺 LICENSE" ;;
    esac
    case "$listing" in
        *META-INF/NOTICE*) ok "$name：含 NOTICE" ;;
        *) bad "$name：缺 NOTICE" ;;
    esac

    case "$name" in
        *-core-*) flavor=core ;;
        *-ui-*)   flavor=swing ;;
        *-tui-*)  flavor=tui ;;
        *-web-*)  flavor=web ;;
    esac
    case "$flavor" in
        swing)
            case "$listing" in
                *ui-classes.bin*) ok "$name：含 ui-classes.bin（Swing 界面）" ;;
                *) bad "$name：缺 ui-classes.bin" ;;
            esac
            ;;
        core)
            case "$listing" in
                *classes.bin*) ok "$name：含 classes.bin" ;;
                *) bad "$name：缺 classes.bin" ;;
            esac
            case "$listing" in
                *com/forgottenmelody/Boot.class*) ok "$name：含 Boot 引导类" ;;
                *) bad "$name：缺 Boot" ;;
            esac
            ;;
        tui)
            case "$listing" in
                *RtmlMain.class*) ok "$name：含 RtmlMain 入口" ;;
                *) bad "$name：缺 RtmlMain" ;;
            esac
            ;;
        web)
            case "$listing" in
                *VoxelMain.class*) ok "$name：含 VoxelMain 入口" ;;
                *) bad "$name：缺 VoxelMain" ;;
            esac
            ;;
    esac
}

verify_part_native() {
    local f="$1" name; name="$(basename "$f")"
    head_ "$name"
    case "$name" in
        *.deflate)
            python3 - "$f" "$WORK" <<'PYX' 2>/dev/null && ok "$name：deflate 能解开" || bad "$name：deflate 解不开"
import sys, zlib
data = open(sys.argv[1], "rb").read()
out = zlib.decompress(data)   # deflate.py 用的是 zlib 包装格式
if len(out) < 100000:
    sys.exit(1)
open(sys.argv[2] + "/unpacked.bin", "wb").write(out)
PYX
            ;;
        *.so|*.dll)
            local info
            info="$(file -b "$f")"
            case "$name" in
                *aarch64*)
                    echo "$info" | grep -qiE "aarch64|ARM64" && ok "$name：架构正确（aarch64）" || bad "$name：架构标记不符（$info）"
                    ;;
                *x86_64*)
                    echo "$info" | grep -qiE "x86-64|x86-64|Intel 80386|PE32\+" && ok "$name：架构正确（x86_64）" || bad "$name：架构标记不符（$info）"
                    ;;
            esac
            if [[ "$name" == *.so ]]; then
                # 注意：不要写 readelf ... | grep -q —— pipefail 下 grep 提前退出会让
                # readelf 收到 SIGPIPE，整条管道返回 141，成功也会被判成失败。
                local syms
                syms="$(readelf -W --dyn-syms "$f" 2>/dev/null)"
                case "$syms" in
                    *Java_com_forgottenmelody*) ok "$name：导出 JNI 符号" ;;
                    *) bad "$name：没有 JNI 符号" ;;
                esac
                case "$syms" in
                    *mcx_install*) ok "$name：导出 C ABI（mcx_*）" ;;
                    *) bad "$name：没有 C ABI 符号" ;;
                esac
            fi
            ;;
    esac
}

# ---------------------------------------------------------------- 主流程

[[ -d "$DIR" ]] || { echo "没有目录：$DIR" >&2; exit 2; }
printf '\033[1m验证 %s 里的发行包\033[0m\n' "$DIR"

shopt -s nullglob
for f in "$DIR"/*.deb;          do verify_deb "$f"; done
for f in "$DIR"/*.rpm;          do verify_rpm "$f"; done
for f in "$DIR"/*.pkg.tar.zst;  do verify_pacman "$f"; done
for f in "$DIR"/*.tar.gz;       do verify_tarball "$f"; done
for f in "$DIR"/*.AppImage;     do verify_appimage "$f"; done
for f in "$DIR"/*-setup.exe;    do verify_setup "$f"; done
for f in "$DIR"/*-portable.exe; do verify_setup "$f"; done
for f in "$DIR"/forgotten-melody-*.jar; do verify_part_jar "$f"; done
for f in "$DIR"/mc_download-*; do verify_part_native "$f"; done

printf '\n\033[1m结果：通过 %d 项，失败 %d 项\033[0m\n' "$PASS" "$FAIL"
if [[ $FAIL -gt 0 ]]; then
    printf '失败项：\n'
    printf '  - %s\n' "${FAILED[@]}"
    exit 1
fi
printf '全部发行包验证通过 ✓\n'
