#!/bin/bash
# 发布预演：把"公开仓会收到的那棵树"在完全隔离的目录里重建一遍并验证。
#
# 与 sync-public.sh 的区别：这里从零 git init 一个**没有任何 remote** 的仓库，
# 因此物理上不可能推送；sync-public.sh 则在真实公开仓上操作（默认 DRY，需 PUSH=1）。
# 重建树与 sync-public.sh 共用同一套排除规则，并包含 public 独有的 README.md/LICENSE（若存在）。
#
# 用法：scripts/publish-dryrun.sh [目标目录] [--tests]
#   --tests 或 RUN_TESTS=1：额外运行 testDebugUnitTest（较慢，默认跳过）
# 环境变量：ANDROID_HOME 必填；PUBLIC_DIR 可指定 public 仓位置（默认 ../public）
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
SRC="$(cd "$SCRIPT_DIR/.." && pwd)"
WS_ROOT="$(cd "$SRC/.." && pwd)"
PUBLIC_DIR="${PUBLIC_DIR:-$WS_ROOT/public}"

DST=""
RUN_TESTS="${RUN_TESTS:-0}"
for arg in "$@"; do
  case "$arg" in
    --tests) RUN_TESTS=1 ;;
    -h|--help)
      echo "用法: $0 [目标目录] [--tests]"
      exit 0
      ;;
    *)
      if [ -z "$DST" ]; then
        DST="$arg"
      else
        echo "FAIL: 未知参数 $arg" >&2
        exit 2
      fi
      ;;
  esac
done
DST="${DST:-/tmp/uhidroot-publish-dryrun}"
[ "$DST" != "/" ] || { echo "FAIL: 非法目标目录 /" >&2; exit 2; }

# 与 sync-public.sh 保持一致的排除列表
EXCLUDE=(
  '^docs/archive/'
  '^docs/release-process.md$'
  '^LICENSE$'
  '^README.md$'
  '^app/src/main/jniLibs/'
)

TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT

rm -rf "$DST"
mkdir -p "$DST"

cd "$SRC"
git ls-files | LC_ALL=C sort > "$TMP_DIR/publish"
for pat in "${EXCLUDE[@]}"; do
  grep -vE -- "$pat" "$TMP_DIR/publish" > "$TMP_DIR/publish.next" || true
  mv "$TMP_DIR/publish.next" "$TMP_DIR/publish"
done
git ls-files -- 'app/src/main/jniLibs' | grep -E '\.so$' | LC_ALL=C sort > "$TMP_DIR/jni_so" || true
{
  cat "$TMP_DIR/publish"
  cat "$TMP_DIR/jni_so"
} | LC_ALL=C sort -u > "$TMP_DIR/publish_final"

while IFS= read -r f; do
  [ -n "$f" ] || continue
  mkdir -p "$DST/$(dirname -- "$f")"
  cp -p -- "$SRC/$f" "$DST/$f"
done < "$TMP_DIR/publish_final"

# public 独有的 README.md / LICENSE 不来自 develop，按 public 仓版本放入重建树（若存在）
for f in README.md LICENSE; do
  if [ -f "$PUBLIC_DIR/$f" ]; then
    cp -p -- "$PUBLIC_DIR/$f" "$DST/$f"
  else
    echo "[dryrun] 注意: $PUBLIC_DIR/$f 不存在，重建树不含 $f"
  fi
done

cd "$DST"
git init -q .
git add -A
echo "[dryrun] 文件数: $(git ls-files | wc -l)"
echo "[dryrun] remote 数: $(git remote | wc -l)（必须为 0）"
[ "$(git remote | wc -l)" = "0" ] || { echo "FAIL: 隔离仓竟然有 remote"; exit 1; }
if [ -n "$(git status --porcelain -uall | head -1)" ]; then
  git -c user.name=dry -c user.email=dry@local commit -q -m "dryrun snapshot"
fi

# 路径检查：使用重建树自带的脚本并显式传入目标；目标缺失必须失败
[ -f "$DST/scripts/check-asset-paths.sh" ] || { echo "FAIL: 重建树缺少 scripts/check-asset-paths.sh"; exit 1; }
[ -f "$DST/app/src/main/assets/tool" ] || { echo "FAIL: 重建树缺少 app/src/main/assets/tool"; exit 1; }
sh "$DST/scripts/check-asset-paths.sh" "$DST/app/src/main/assets/tool"

: "${ANDROID_HOME:?需要设置 ANDROID_HOME（local.properties 不入库）}"
echo "[dryrun] 构建（ANDROID_HOME=$ANDROID_HOME）:"
# 预演只验证"公开树能在干净目录里编译通过"：release 需要签名密钥（不入库、不给脚本），
# 因此这里用 assembleDebug；正式签名由真实仓库的发布流程负责。
build_log="$TMP_DIR/build.log"
if ./gradlew --offline --no-daemon --console=plain assembleDebug >"$build_log" 2>&1; then
  grep -E "BUILD SUCCESSFUL" "$build_log" | tail -1 || true
else
  tail -n 100 "$build_log"
  echo "[dryrun] FAIL: 公开树无法在干净目录构建"
  exit 1
fi

if [ "$RUN_TESTS" = "1" ]; then
  echo "[dryrun] 单元测试（RUN_TESTS=1）:"
  if ! ./gradlew --offline --no-daemon --console=plain testDebugUnitTest; then
    echo "[dryrun] FAIL: testDebugUnitTest 失败"
    exit 1
  fi
fi

echo "[dryrun] OK: 公开树可独立构建，且无 remote"
