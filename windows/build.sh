#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
DIST_DIR="$REPO_ROOT/win-dist"

mkdir -p "$DIST_DIR"

echo "== [1/6] Node JS 核心引擎与离线检查测试"
(cd "$SCRIPT_DIR" && node --test web/app_test.mjs)

echo "== [2/6] Go 服务端、直填与代理单元测试"
(cd "$SCRIPT_DIR" && go test -count=1 -v ./...)

echo "== [3/6] Windows amd64 静态检查与 Win32 测试编译"
(cd "$SCRIPT_DIR" && GOOS=windows GOARCH=amd64 go vet ./...)
(cd "$SCRIPT_DIR" && GOOS=windows GOARCH=amd64 CGO_ENABLED=0 go test -c -o /dev/null .)

echo "== [4/6] 交叉编译绿色单文件 .exe (v1.1.0, GOOS=windows GOARCH=amd64 CGO_ENABLED=0)"
OUT_EXE="$DIST_DIR/dual-reply-windows-v1.1.0-amd64.exe"
(cd "$SCRIPT_DIR" && GOOS=windows GOARCH=amd64 CGO_ENABLED=0 go build -trimpath -ldflags="-s -w -H=windowsgui" -o "$OUT_EXE" .)

echo "== [5/6] 同步输出纯单文件零拦截 HTML"
OUT_HTML="$DIST_DIR/DualReply-Windows-Portable.html"
cp "$SCRIPT_DIR/web/app.html" "$OUT_HTML"

echo "== [6/6] 构建标准 Windows 安装包 (NSIS Setup.exe)"
if [[ ! -f "$SCRIPT_DIR/assets/dualreply.ico" ]]; then
  python3 "$SCRIPT_DIR/assets/gen_icon.py"
fi
OUT_SETUP="$DIST_DIR/DualReply-Windows-Setup-v1.1.0-amd64.exe"
(cd "$SCRIPT_DIR" && makensis installer.nsi)

(cd "$DIST_DIR" && sha256sum \
  DualReply-Windows-Setup-v1.1.0-amd64.exe \
  dual-reply-windows-v1.1.0-amd64.exe \
  DualReply-Windows-Portable.html > SHA256SUMS.txt)

echo ""
echo "打包完成："
ls -lh "$DIST_DIR"
file "$OUT_SETUP"
file "$OUT_EXE"
cat "$DIST_DIR/SHA256SUMS.txt"
