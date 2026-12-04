#!/usr/bin/env bash
# SPDX-License-Identifier: LGPL-3.0-or-later
# Copyright (C) 2025 yvwenjiang 及贡献者
#
# 本文件属于「启动器本体」部分，以GNU 宽通用公共许可证第 3 版或更新版本（LGPL-3.0-or-later）发布，全文见 LICENSES/LGPL-3.0.txt。
# 各部分分别授权的原因与边界见 NOTICE 的「各部分许可」。

set -euo pipefail

VERSION="21.0.2"
TARGET_DIR="${HOME}/.forgotten-melody/javafx"
JAVA_MAJOR="21"
MODULES=(base graphics controls web media)   # WebView 依赖 controls 与 media 里的类

while [[ $# -gt 0 ]]; do
    case "$1" in
        --dir)   TARGET_DIR="$2"; shift 2 ;;
        --java)  JAVA_MAJOR="$2"; shift 2 ;;
        --version) VERSION="$2"; shift 2 ;;
        -h|--help)
            sed -n '3,12p' "$0" | sed 's/^# \{0,1\}//'
            exit 0 ;;
        *) echo "未知参数：$1" >&2; exit 2 ;;
    esac
done

case "$JAVA_MAJOR" in
    21) VERSION="${VERSION:-21.0.2}" ;;
    17) VERSION="${VERSION:-17.0.9}" ;;
esac

# 平台分类（Maven 里的 classifier）
os="$(uname -s)"
arch="$(uname -m)"
case "$os" in
    Linux)   CLASSIFIER="linux" ;;
    Darwin)  CLASSIFIER="mac" ;;
    MINGW*|MSYS*|CYGWIN*) CLASSIFIER="win" ;;
    *) echo "不支持的平台：$os" >&2; exit 2 ;;
esac
if [[ "$arch" == "aarch64" || "$arch" == "arm64" ]]; then
    [[ "$CLASSIFIER" == "mac" ]] && CLASSIFIER="mac-aarch64" || CLASSIFIER="${CLASSIFIER}-aarch64"
fi

BASE_PRIMARY="https://maven.aliyun.com/repository/public"
BASE_FALLBACK="https://repo1.maven.org/maven2"

mkdir -p "$TARGET_DIR"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

fetch() {
    local module="$1"
    local file="javafx-${module}-${VERSION}-${CLASSIFIER}.jar"
    local out="$TARGET_DIR/$file"
    if [[ -s "$out" ]]; then
        echo "  已有 $(basename "$out")"
        return 0
    fi
    local url_path="org/openjfx/javafx-${module}/${VERSION}/${file}"
    for base in "$BASE_PRIMARY" "$BASE_FALLBACK"; do
        if timeout 600 curl -fsSL -o "$TMP/$file" "$base/$url_path"; then
            mv -f "$TMP/$file" "$out"
            echo "  ✓ $(basename "$out") $(( $(stat -c%s "$out") / 1024 )) KB"
            return 0
        fi
        echo "  ! $base 失败，换下一个源"
    done
    echo "下载失败：$file" >&2
    return 1
}

echo "JavaFX $VERSION（$CLASSIFIER）→ $TARGET_DIR"
for m in "${MODULES[@]}"; do
    fetch "$m"
done

# 顺便写一份说明，免得以后忘了这些 jar 是干什么的
cat > "$TARGET_DIR/README.txt" <<TXT
这里的 jar 是 JavaFX 运行时，只给「网页界面嵌进 Java 窗口」用（JavaFX WebView）。

- 来源：Maven Central / 阿里云镜像的 org.openjfx:*:$VERSION（classifier $CLASSIFIER）
- 许可：GPL-2.0 with Classpath Exception（OpenJFX），与本项目 LGPL 代码分开存放
- 删除这个目录不会影响启动器：网页界面会退回系统浏览器
- 重新下载：./scripts/get-openjfx.sh
TXT

echo
echo "完成。现在运行：java -jar launcher-ui.jar --web"
echo "（没有装 JavaFX 时也可以加 --browser 强制用系统浏览器）"
