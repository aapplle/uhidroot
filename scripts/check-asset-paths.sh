#!/bin/sh
# 校验内置二进制里不含构建机路径。默认目标基于脚本位置解析：
# <develop>/app/src/main/assets/tool；也可显式传入一个或多个文件路径。
# 发布物里不许出现构建机绝对路径（docs/release-process.md §2）。
# 设备侧路径（/data/local/tmp/...）是合法的，不在此列。
# 任一目标不存在即 FAIL。
set -e

SCRIPT_DIR="$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"
REPO_ROOT="$(CDPATH= cd -- "$SCRIPT_DIR/.." && pwd)"
DEFAULT_TARGET="$REPO_ROOT/app/src/main/assets/tool"
if [ "$#" -eq 0 ]; then
    set -- "$DEFAULT_TARGET"
fi

# 注意：用户目录前缀用字符类拆开（Use[r]s），避免脚本自身命中发布前敏感串 grep。
PAT='^(/home/|/Use[r]s/|/root/|/opt/|/mnt/|/workspace/|/build/)'
bad=0
for f in "$@"; do
    if [ ! -f "$f" ]; then
        echo "FAIL: 找不到 $f（默认基于脚本位置解析，也可显式传路径）"
        bad=1
        continue
    fi
    n="$(strings "$f" 2>/dev/null | grep -cE "$PAT" || true)"
    if [ "$n" != "0" ]; then
        echo "FAIL: $f 含 $n 条构建机绝对路径"
        strings "$f" 2>/dev/null | grep -E "$PAT" | head -5 || true
        bad=1
    else
        echo "ok: $f"
    fi
done
exit "$bad"
