#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
DIST_DIR="$REPO_ROOT/win-dist"

mkdir -p "$DIST_DIR"

echo "== [1/5] Node JS 核心引擎与离线检查测试"
(cd "$SCRIPT_DIR" && node --test web/app_test.mjs)

echo "== [2/5] Go 服务端与本地代理单元测试"
(cd "$SCRIPT_DIR" && go test -v ./...)

echo "== [3/5] Windows amd64 静态检查 (go vet)"
(cd "$SCRIPT_DIR" && GOOS=windows GOARCH=amd64 go vet ./...)

echo "== [4/5] 交叉编译绿色单文件 .exe (GOOS=windows GOARCH=amd64 CGO_ENABLED=0)"
OUT_EXE="$DIST_DIR/dual-reply-windows-v1.0.0-amd64.exe"
(cd "$SCRIPT_DIR" && GOOS=windows GOARCH=amd64 CGO_ENABLED=0 go build -trimpath -ldflags="-s -w -H=windowsgui" -o "$OUT_EXE" .)

echo "== [5/5] 同步输出纯单文件零拦截 HTML 与 SHA256 校验文件"
OUT_HTML="$DIST_DIR/DualReply-Windows-Portable.html"
cp "$SCRIPT_DIR/web/app.html" "$OUT_HTML"

(cd "$DIST_DIR" && sha256sum DualReply-Windows-Portable.html dual-reply-windows-v1.0.0-amd64.exe > SHA256SUMS.txt)

echo ""
echo "打包完成："
ls -lh "$DIST_DIR"
file "$OUT_EXE"
cat "$DIST_DIR/SHA256SUMS.txt"
