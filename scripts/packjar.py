# SPDX-License-Identifier: LGPL-3.0-or-later
# Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
# 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。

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
    classes.bin                 业务类（单条 deflate 流）
    ui-classes.bin              界面类（可选，UI JAR 才有）
    native/<lib>.deflate        原生下载核心（可选）
    <resources>                 原样写入（图片等已压缩资源）

两个 JAR 的产物（本项目 10.x 起）：
    launcher-core.jar   classes.bin + Boot，可单独跑 --core-service
    launcher-ui.jar     ui-classes.bin，清单 Class-Path: launcher-core.jar
    单文件 EXE          两个 blob 打进同一个 jar（构建脚本合并）

    --blob=core|ui|both         要打哪些 blob（默认 both）
    --blob-name=<文件名>         自定义 blob 名（UI 用 ui-classes.bin）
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


def is_ui_class(rel):
    """界面类的判定：com/forgottenmelody/ui/ 下的都算界面。

    这个前缀是「两个 JAR」的唯一分界线，别的包一律是业务。
    """
    return rel.startswith("com/forgottenmelody/ui/")


def partition(packed):
    """把打包类分成 (core, ui) 两组。"""
    core, ui = [], []
    for rel, data in packed:
        (ui if is_ui_class(rel) else core).append((rel, data))
    return core, ui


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


def read_version():
    """版本号只有一个来源：MinecraftLauncher.LAUNCHER_VERSION。"""
    path = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..",
                        "launcher-java", "core", "src", "main", "java",
                        "com", "forgottenmelody", "mc", "MinecraftLauncher.java")
    try:
        with open(path, encoding="utf-8") as handle:
            for line in handle:
                if "LAUNCHER_VERSION" in line and '"' in line:
                    return line.split('"')[1]
    except OSError:
        pass
    return "10.0.0"


VERSION = read_version()


def main():
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    native = None
    blob_mode = "both"
    class_path = ""
    skip_prefixes = []
    for a in sys.argv[1:]:
        if a.startswith("--native="):
            native = a.split("=", 1)[1]
        elif a.startswith("--blob="):
            blob_mode = a.split("=", 1)[1]
        elif a.startswith("--class-path="):
            class_path = a.split("=", 1)[1]
        elif a.startswith("--skip-class-prefix="):
            # 单文件 EXE（Swing 版）不需要网页界面：把它的类从 blob 里去掉，
            # 每个字节都会算进发行体积。
            skip_prefixes.append(a.split("=", 1)[1].replace(".", "/").rstrip("/") + "/")
    if len(args) < 3:
        print(__doc__)
        return 2
    classes_dir, resources_dir, out_jar = args[0], args[1], args[2]
    loose, packed = collect_classes(classes_dir)
    if skip_prefixes:
        before = len(packed)
        packed = [(rel, data) for rel, data in packed
                  if not any(rel.startswith(p) for p in skip_prefixes)]
        if before != len(packed):
            print(f"  skip: {before - len(packed)} 个类不打包")
    core_classes, ui_classes = partition(packed)
    core_blob = build_blob(core_classes)
    ui_blob = build_blob(ui_classes)
    resources = dict(collect_resources(resources_dir))
    if blob_mode != "ui":
        root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
        resources.update(collect_resources(os.path.join(root, "launcher-java/core/src/main/resources")))
        with open(os.path.join(root, "plugins/plugin_ipc.py"), "rb") as sdk:
            resources["melody/plugin_ipc.py"] = sdk.read()

    # 发行文件内部的署名（jar 清单是 UTF-8，中英文都能被 `unzip -p ... MANIFEST.MF` 看到）
    manifest = (
        "Manifest-Version: 1.0\r\n"
        f"Main-Class: {MAIN_CLASS}\r\n"
        "Implementation-Title: Unfinished Strings / 未尽之弦\r\n"
        f"Implementation-Version: {VERSION}\r\n"
        "Implementation-Vendor: yvwenjiang\r\n"
        "Implementation-Vendor-Id: unfinished-strings\r\n"
        # JDK 24+（JEP 472）对 System.loadLibrary 会打印「restricted method」警告；
        # 在清单里声明本 jar 允许原生访问（Java 8–23 会忽略这个属性），
        # 让 java -jar launcher.jar 与单 EXE 都不再刷这行警告。
        "Enable-Native-Access: ALL-UNNAMED\r\n"
        + (f"Class-Path: {class_path}\r\n" if class_path else "")
        + "Created-By: packjar.py\r\n\r\n"
    ).encode("utf-8")

    with zipfile.ZipFile(out_jar, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as jar:
        jar.writestr("META-INF/MANIFEST.MF", manifest)
        # 松散类（Boot / OptiFineHeadless）只属于 core jar；界面 jar 不带，
        # 否则同一个 Boot 会在两个 jar 里各有一份。
        if blob_mode != "ui":
            for path, data in loose:
                jar.writestr(path, data)
        # blob 已经是 deflate 流：ZIP_STORED 存放，避免二次压缩（Boot 用
        # InflaterInputStream 解它，因此 zopfli/zlib 生成的流都能直接读）。
        if blob_mode in ("core", "both"):
            payload, method = core_blob
            jar.writestr("classes.bin", payload, compress_type=zipfile.ZIP_STORED)
        if blob_mode in ("ui", "both"):
            payload_ui, method_ui = ui_blob
            jar.writestr("ui-classes.bin", payload_ui, compress_type=zipfile.ZIP_STORED)
        embedded = collect_native(native)
        if embedded is not None:
            name, data = embedded
            packed, native_method = deflate(data)
            # 原生库同样预先压缩，运行时由 NativeCore 解到缓存目录。
            jar.writestr(f"native/{name}.deflate", packed, compress_type=zipfile.ZIP_STORED)
            print(f"native: {name} ({len(data)} B -> {len(packed)} B {native_method})")
        for path, data in resources.items():
            # 一律原样存入：单文件 EXE 由 Launch4j 整体再压一次，jar 内部再 deflate
            # 反而更大（实测 +8 KB）。网页文本资源的压缩在拿到资源之前就做好了：
            # 见 build.sh 里的 .gz 预处理与 WebServer.loadAsset。
            jar.writestr(path, data)

    total = os.path.getsize(out_jar)
    print(f"classes: loose={len(loose)} core={len(core_classes)} ui={len(ui_classes)}")
    if blob_mode in ("core", "both"):
        print(f"  classes.bin     {len(core_blob[0])} B ({core_blob[1]})")
    if blob_mode in ("ui", "both"):
        print(f"  ui-classes.bin  {len(ui_blob[0])} B ({ui_blob[1]})")
    print(f"resources: {len(resources)}")
    print(f"jar: {out_jar} ({total} B)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
