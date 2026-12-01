# 忘却的旋律启动器重制版 — Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件以 GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）授权。
# 全文见项目根目录 LICENSE；第三方组件与原版素材的版权说明见 NOTICE。

#!/usr/bin/env python3
"""把原生库压成 zlib(deflate) 流：`deflate.py <in> <out>`。

Linux/macOS 发行目录里用 `libmc_download.so.deflate` 代替未压缩的 `.so`：
体积约 221 KB → 90 KB，运行时由 NativeCore 解压到缓存目录再 System.load。
有 zopfli 时自动使用（再多压 3–5%），否则退回 zlib。
"""

import sys
import zlib

try:
    from zopfli import zlib as _zopfli
except Exception:                                    # pragma: no cover
    _zopfli = None


def main():
    if len(sys.argv) < 3:
        print(__doc__)
        return 2
    src, dst = sys.argv[1], sys.argv[2]
    with open(src, "rb") as handle:
        data = handle.read()
    method = "zlib"
    payload = zlib.compress(data, 9)
    if _zopfli is not None:
        try:
            payload = _zopfli.compress(data)
            method = "zopfli"
        except Exception:
            pass
    with open(dst, "wb") as handle:
        handle.write(payload)
    print(f"deflate: {src} {len(data)} B -> {dst} {len(payload)} B ({method})")
    return 0


if __name__ == "__main__":
    sys.exit(main())
