# 双版回信 Windows 版（DualReply Windows v1.1.0 · 标准安装程序 + 免安装便携版）

面向个人与企业 Windows 电脑，现同时提供 **标准输入法式安装程序** 与 **两套免安装便携版本**：

---

## 一、标准 Windows 安装程序（推荐个人主力电脑使用 · 2.3 MB）

- 下载文件：[`../win-dist/DualReply-Windows-Setup-v1.1.0-amd64.exe`](../win-dist/DualReply-Windows-Setup-v1.1.0-amd64.exe)
- **安装体验（无需管理员权限）**：
  - 全中文图形安装向导，默认安装到当前用户目录 `%LOCALAPPDATA%\DualReply`，配置文件保存在 `%APPDATA%\DualReply\dualreply-config.json`；
  - 自动创建 **桌面快捷方式**、**开始菜单入口**、**开机自动启动**（可选），并注册到 Windows「应用和功能 / 控制面板」，随时可干净卸载（卸载时会询问是否保留 API Key 配置）；
  - 内置并同时释放离线网页版 [`DualReply-Windows-Portable.html`](../win-dist/DualReply-Windows-Portable.html) 备用。
- **类输入法一线直填工作流**：
  1. 在微信 / WhatsApp / Teams / 浏览器聊天框选中或复制对方消息（或直接先写几字中文草稿）；
  2. 按 **`Alt+Q`**（冲突自动退避 `Ctrl+Shift+R`），双版回信自动记住你刚刚所在的聊天窗口；
  3. 需要把输入框已写的草稿吸进来扩写时，按 **`Alt+G`**（或点 `📥 抓输入框草稿`）自动抓取原草稿并立即流式生成两版；
  4. 点击 **`⚡ 填入聊天框`** 或按 **`Alt+1` / `Alt+2`**，自动切回原聊天窗口并将纯净正文填入输入框（若之前抓过草稿则自动全选替换），**绝不自动按回车发送**，由你确认后手动发送。

---

## 二、公司电脑免安装便携双形态

若需要在**受限公司电脑**上零安装使用，可按安全策略选用以下便携版（配置存于同目录/浏览器，不写注册表）：

1. **绿色便携单文件 `.exe`（6.5 MB）**：[`../win-dist/dual-reply-windows-v1.1.0-amd64.exe`](../win-dist/dual-reply-windows-v1.1.0-amd64.exe)
   - 不写注册表、不改 `Program Files`、无自启、不使用 `SetWindowsHookEx` 全局键盘钩子；
   - 默认以「安全复制模式」运行，按 **`Alt+Q`** 呼出、自带本地无 CORS 代理与公司 HTTP 代理设置，也可在「⚙ 设置」里手动开关类输入法直填。
2. **纯单文件零拦截 HTML（104 KB）**：[`../win-dist/DualReply-Windows-Portable.html`](../win-dist/DualReply-Windows-Portable.html)
   - 单一 `.html` 网页，无 `.exe/.dll/.bat/.ps1`、零外部联网/字体依赖，直接用 Microsoft Edge / Chrome 打开即可离线运行（推荐停靠侧边分屏），并支持导出/导入 `dualreply-config.json` 与桌面版互通。

---

## 三、常用快捷键总览

| 快捷键 | 作用 |
| --- | --- |
| **`Alt+Q`** | 全局呼出小窗、记住当前聊天窗口，并带入剪贴板消息（未占用则自动生效，冲突可切 `Ctrl+Shift+R` / `Alt+Shift+D`） |
| **`Alt+G`** | 临时切回聊天框一键抓取输入框里写了一半的草稿，并立即生成回复 |
| **`Ctrl+Enter`** | 触发或重新生成 **⚡ 简略版** 与 **📄 全面版** |
| **`Alt+1` / `Alt+2`** | 直填模式下：直接填入（或替换草稿）到目标聊天框；复制模式下：复制纯净正文 |
| **`Esc`** | 停止当前流式生成，或关闭设置页 |

---

## 四、本地测试与交叉编译打包

```bash
cd windows
./build.sh
```

构建脚本会依次执行：
1. 前端离线安全性、DOM ID 完整性及 JS 提示词/解析器单测（`node --test web/app_test.mjs`）；
2. Go 服务端、目标窗直填、草稿抓取、流式/企业代理与剪贴板去重单测（`go test -count=1 -v ./...`）；
3. `GOOS=windows GOARCH=amd64 go vet ./...` 静态检查与 Windows 测试二进制编译验证；
4. 交叉编译绿色单文件 `../win-dist/dual-reply-windows-v1.1.0-amd64.exe`，同步 `../win-dist/DualReply-Windows-Portable.html`，并通过 NSIS 编译生成 `../win-dist/DualReply-Windows-Setup-v1.1.0-amd64.exe` 与 `../win-dist/SHA256SUMS.txt`。
