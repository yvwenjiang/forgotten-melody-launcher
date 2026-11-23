#!/usr/bin/env python3
"""把编译好的 class 目录 + 资源目录打包成单 JAR（跨文件共享压缩流）。

用法：
    python3 scripts/packjar.py <classes-dir> <resources-dir> <output.jar> [--native=<dll|so>]

与 `jar cf` 的区别：除 Boot / OptiFineHeadless 等需要以普通 class 形式存在的类之外，
其余 class 会拼成一条数据流用 Deflater(9) 整体压缩为 `classes.bin`，
由 `com.forgottenmelody.Boot` 在运行时解出。这样可以让启动器 JAR 从约 330 KB
降到约 190 KB（各 class 常量池里的公共字符串只压缩一次）。

JAR 布局：
    META-INF/MANIFEST.MF        Main-Class: com.forgottenmelody.Boot
    com/forgottenmelody/Boot*.class
    com/forgottenmelody/mc/OptiFineHeadless.class
    classes.bin                 其余全部 class（单条 deflate 流）
    <resources>                 原样写入（图片等已压缩资源）
"""

import os
import struct
import sys
import zipfile
import zlib

# 可选：zopfli 比 zlib -9 再多压 3–5%。构建机没装时自动退回 zlib（结果稍大但一致）。
# 优先用 scripts/get-zopfli.sh 装到 build/py 的副本（不改动系统 Python）。
import glob as _glob
for _lib in _glob.glob(os.path.join(os.path.dirname(os.path.dirname(
        os.path.abspath(__file__))), "build", "py", "lib", "python*", "site-packages")):
    sys.path.insert(0, _lib)
try:
    from zopfli import zlib as _zopfli_zlib
except Exception:                                    # pragma: no cover
    _zopfli_zlib = None


def deflate(data):
    """zlib 格式的 deflate 流（兼容 java.util.zip.InflaterInputStream）。"""
    if _zopfli_zlib is not None:
        try:
            return _zopfli_zlib.compress(data), "zopfli"
        except Exception:
            pass
    return zlib.compress(data, 9), "zlib"

MAIN_CLASS = "com.forgottenmelody.Boot"

# 必须保持普通 class 形式：Boot 自身要能被系统类加载器加载，
# OptiFineHeadless 要被 `java -cp launcher.jar ... OptiFineHeadless` 子进程启动。
LOOSE_PREFIXES = (
    "com/forgottenmelody/Boot",
    "com/forgottenmelody/mc/OptiFineHeadless",
)


def collect_classes(classes_dir):
    loose = []
    packed = []
    for root, _dirs, files in os.walk(classes_dir):
        for name in files:
            if not name.endswith(".class"):
                continue
            path = os.path.join(root, name)
            rel = os.path.relpath(path, classes_dir).replace(os.sep, "/")
            with open(path, "rb") as handle:
                data = handle.read()
            if rel.startswith(LOOSE_PREFIXES):
                loose.append((rel, data))
            else:
                packed.append((rel, data))
    packed.sort(key=lambda item: item[0])
    loose.sort(key=lambda item: item[0])
    return loose, packed


def build_blob(packed):
    chunks = []
    for path, data in packed:
        name = path[:-len(".class")].replace("/", ".")
        raw = name.encode("utf-8")
        chunks.append(struct.pack(">H", len(raw)))
        chunks.append(raw)
        chunks.append(struct.pack(">I", len(data)))
        chunks.append(data)
    blob = b"".join(chunks)
    return deflate(blob)


def collect_resources(resources_dir):
    result = []
    if not resources_dir or not os.path.isdir(resources_dir):
        return result
    for root, _dirs, files in os.walk(resources_dir):
        for name in files:
            path = os.path.join(root, name)
            rel = os.path.relpath(path, resources_dir).replace(os.sep, "/")
            with open(path, "rb") as handle:
                result.append((rel, handle.read()))
    result.sort(key=lambda item: item[0])
    return result


def collect_native(native_path):
    """把 mc_download.dll / .so 放进 JAR 的 native/ 目录（单 EXE 版用）。"""
    if not native_path:
        return None
    path = os.path.abspath(native_path)
    if not os.path.isfile(path):
        print(f"! native library not found: {path}")
        return None
    with open(path, "rb") as handle:
        return (os.path.basename(path), handle.read())


def main():
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    native = None
    for a in sys.argv[1:]:
        if a.startswith("--native="):
            native = a.split("=", 1)[1]
    if len(args) < 3:
        print(__doc__)
        return 2
    classes_dir, resources_dir, out_jar = args[0], args[1], args[2]
    loose, packed = collect_classes(classes_dir)
    blob = build_blob(packed)
    resources = collect_resources(resources_dir)

    # 发行文件内部的署名（jar 清单是 UTF-8，中英文都能被 `unzip -p ... MANIFEST.MF` 看到）
    manifest = (
        "Manifest-Version: 1.0\r\n"
        f"Main-Class: {MAIN_CLASS}\r\n"
        "Implementation-Title: Forgotten Melody Launcher (DaFeiYu Remake) "
        "\u5fd8\u5374\u7684\u65cb\u5f8b\u542f\u52a8\u5668\uff08\u5927\u80a5\u9c7c\u91cd\u5236\u7248\uff09\r\n"
        "Implementation-Version: 10.0.0.0\r\n"
        "Implementation-Vendor: DaFeiYu (\u5927\u80a5\u9c7c)\r\n"
        "Implementation-Vendor-Id: cn.dafeiyu.forgottenmelody\r\n"
        # JDK 24+（JEP 472）对 System.loadLibrary 会打印「restricted method」警告；
        # 在清单里声明本 jar 允许原生访问（Java 8–23 会忽略这个属性），
        # 让 java -jar launcher.jar 与单 EXE 都不再刷这行警告。
        "Enable-Native-Access: ALL-UNNAMED\r\n"
        "Created-By: packjar.py\r\n\r\n"
    ).encode("utf-8")

    payload, method = blob
    with zipfile.ZipFile(out_jar, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as jar:
        jar.writestr("META-INF/MANIFEST.MF", manifest)
        for path, data in loose:
            jar.writestr(path, data)
        # classes.bin 已经是 deflate 流：ZIP_STORED 存放，避免二次压缩（Boot 用
        # InflaterInputStream 解它，因此 zopfli/zlib 生成的流都能直接读）。
        jar.writestr("classes.bin", payload, compress_type=zipfile.ZIP_STORED)
        embedded = collect_native(native)
        if embedded is not None:
            name, data = embedded
            packed, native_method = deflate(data)
            # 原生库同样预先压缩，运行时由 NativeCore 解到缓存目录。
            jar.writestr(f"native/{name}.deflate", packed, compress_type=zipfile.ZIP_STORED)
            print(f"native: {name} ({len(data)} B -> {len(packed)} B {native_method})")
        for path, data in resources:
            jar.writestr(path, data)

    total = os.path.getsize(out_jar)
    print(f"classes: loose={len(loose)} packed={len(packed)} blob={len(payload)} B ({method})")
    print(f"resources: {len(resources)}")
    print(f"jar: {out_jar} ({total} B)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
