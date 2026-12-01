#!/usr/bin/env bash
# 忘却的旋律启动器重制版 — Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
# 全文见项目根目录 LICENSE；第三方组件与原版素材的版权说明见 NOTICE。

# 验证「动态库可单独发布」：构建 cdylib → 用 C ABI（Python ctypes）做冒烟测试。
#
# 覆盖：mcx_version / mcx_scan_versions（正常与错误路径）/ mcx_free 内存释放。
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
export PATH="$HOME/.cargo/bin:$PATH"

echo "== 构建 Rust 动态库（含 C ABI 与 JNI 导出）=="
(cd "$ROOT/native-rust" && cargo build --release --offline)
LIB="$ROOT/native-rust/target/release/libmc_download.so"
[[ -f "$LIB" ]] || { echo "!!! 未找到 $LIB" >&2; exit 1; }

echo "== 导出符号检查 =="
for symbol in mcx_version mcx_free mcx_scan_versions mcx_manifest mcx_install \
              Java_com_forgottenmelody_download_NativeCore_nativeInstall \
              Java_com_forgottenmelody_download_NativeCore_nativeScanVersions; do
    if ! nm -D --defined-only "$LIB" | grep -q " $symbol\$"; then
        echo "!!! 缺少导出符号：$symbol" >&2
        exit 1
    fi
    echo "     ok: $symbol"
done

echo "== Python ctypes 冒烟测试 =="
python3 - "$LIB" <<'PY'
import ctypes, json, os, sys, tempfile

lib = ctypes.CDLL(sys.argv[1])
lib.mcx_version.restype = ctypes.c_void_p
lib.mcx_scan_versions.restype = ctypes.c_void_p
lib.mcx_scan_versions.argtypes = [ctypes.c_char_p]
lib.mcx_manifest.restype = ctypes.c_void_p
lib.mcx_manifest.argtypes = [ctypes.c_char_p, ctypes.c_int]
lib.mcx_free.argtypes = [ctypes.c_void_p]

def take(ptr):
    if not ptr:
        raise AssertionError("返回了 NULL")
    text = ctypes.string_at(ptr).decode("utf-8")
    lib.mcx_free(ptr)
    return json.loads(text)

p = lib.mcx_version()
assert p, "mcx_version 返回 NULL"
version = ctypes.string_at(p).decode("utf-8")
lib.mcx_free(p)
assert version and version[0].isdigit(), version
print("     mcx_version ->", version)

root = tempfile.mkdtemp(prefix="mcx-")
vid = "1.20.1"
os.makedirs(os.path.join(root, "versions", vid))
with open(os.path.join(root, "versions", vid, vid + ".json"), "w") as fh:
    fh.write('{"id":"1.20.1","type":"release","releaseTime":"2023-06-12T13:25:51+00:00",'
             '"javaVersion":{"majorVersion":17}}')
os.makedirs(os.path.join(root, "versions", "broken"))
open(os.path.join(root, "versions", "broken", "x.jar"), "wb").write(b"x")

scan = take(lib.mcx_scan_versions(root.encode()))
assert scan["ok"] and len(scan["installed"]) == 1 and len(scan["incomplete"]) == 1, scan
entry = scan["installed"][0]
assert entry["id"] == vid and entry["javaMajor"] == 17 and entry["loader"] == "vanilla", entry
print(f"     mcx_scan_versions -> installed={len(scan['installed'])} "
      f"incomplete={len(scan['incomplete'])} elapsed={scan['elapsedMs']}ms")

bad = take(lib.mcx_scan_versions(None))
assert bad["ok"] is False and bad["error"], bad
print("     错误路径 ->", bad["error"])

manifest = take(lib.mcx_manifest(None, 0)) if os.environ.get("MCX_NET") else None
if manifest:
    assert manifest["ok"] and manifest["versions"], manifest
    print("     mcx_manifest -> versions=", len(manifest["versions"]))
else:
    print("     mcx_manifest -> 跳过（设置 MCX_NET=1 可联网验证）")
print("     C ABI 冒烟测试通过 ✓")
PY

echo
echo "独立使用示例（命令行工具）："
echo "  cargo run --release --manifest-path native-rust/Cargo.toml --example mcx_cli -- scan ~/.minecraft"
echo "头文件：native-rust/include/mc_download.h"
