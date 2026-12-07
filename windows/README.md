# 双版回信 Windows 版（DualReply Windows v1.1.1 · 标准安装程序 + 便携版）

面向个人与企业 Windows 电脑，支持 **全局与窗内全快捷键自由录制自定义 + 实时防冲突检测**，提供标准安装程序与两套免安装便携版本：

---

## 一、标准 Windows 安装程序（推荐个人主力电脑使用 · 2.3 MB）

- 下载文件：[`../win-dist/DualReply-Windows-Setup-v1.1.1-amd64.exe`](../win-dist/DualReply-Windows-Setup-v1.1.1-amd64.exe)
- **安装体验（无需管理员权限，覆盖升级自动保留配置）**：
  - 全中文图形安装向导，默认安装至 `%LOCALAPPDATA%\DualReply`，配置文件与 API Key 保存在 `%APPDATA%\DualReply\dualreply-config.json`（覆盖升级不丢失）；
  - 自动创建 **桌面快捷方式**、**开始菜单入口**、**开机自动启动**（可选），并注册到 Windows「应用和功能 / 控制面板」，随时可干净卸载；
  - 内置并同时释放离线网页版 [`DualReply-Windows-Portable.html`](../win-dist/DualReply-Windows-Portable.html) 备用。
- **类输入法一线直填工作流**：
  1. 在微信 / WhatsApp / Teams / 浏览器聊天框选中或复制对方消息（或直接先写几字中文草稿）；
  2. 按 **自定义全局呼出快捷键（默认 `Alt+Q`，如冲突启动时会自动备选并提示）**，双版回信自动记住你刚刚所在的聊天窗口；
  3. 需要把输入框已写的草稿吸进来扩写时，按 **`Alt+G`**（可自定义）自动抓取原草稿并立即流式生成两版；
  4. 点击 **`⚡ 填入聊天框`** 或按 **`Alt+1` / `Alt+2`**（均可自定义），自动切回原聊天窗口并将纯净正文填入输入框（抓过草稿自动替换），**绝不自动按回车发送**。

---

## 二、全快捷键自由录制与冲突解决（v1.1.1 新增）

遇到默认热键与其他软件冲突时，无需重启即可随时修改：
1. 点击右上角 **「⚙ 模型与设置」**；
2. 找到 **「Windows 全局快捷键（自由录制 · 实时检测冲突）」**：
   - 点击输入框后 **直接在键盘按下想要的组合键**（支持任意 `Ctrl`/`Alt`/`Shift`/`Win` 组合，如 `Ctrl+Alt+Q`、`Alt+W`、`Ctrl+Shift+Space` 或单按 `F1`～`F12`），也可一键点下方常用替代或「关闭」；
   - 工具会立即调用 Windows `RegisterHotKey` 检测该组合键是否已被微信、QQ、截图工具或系统占用：若被占用会立刻红字提示并保留你原有的有效快捷键，不会改坏；
   - **「窗内操作快捷键自定义」** 卡片同样支持自由录制并修改 `抓输入框草稿`、`⚡简略版`、`📄全面版` 三组快捷键。

---

## 三、公司电脑免安装便携双形态

若需要在**受限公司电脑**上零安装使用，可按安全策略选用以下便携版（配置存于同目录/浏览器，不写注册表）：

1. **绿色便携单文件 `.exe`（6.6 MB）**：[`../win-dist/dual-reply-windows-v1.1.1-amd64.exe`](../win-dist/dual-reply-windows-v1.1.1-amd64.exe)
   - 不写注册表、不改 `Program Files`、无自启、不使用 `SetWindowsHookEx` 全局键盘钩子；
   - 同样支持全快捷键自由录制与防冲突检测、自带本地无 CORS 代理与公司 HTTP 代理设置。
2. **纯单文件零拦截 HTML（122 KB）**：[`../win-dist/DualReply-Windows-Portable.html`](../win-dist/DualReply-Windows-Portable.html)
   - 单一 `.html` 网页，无 `.exe/.dll/.bat/.ps1`、零外部联网/字体依赖，Edge / Chrome 双击即用，支持导出/导入 `dualreply-config.json` 与桌面版互通，并可自定义窗内快捷键。

---

## 四、默认快捷键速查（均可在「⚙ 模型与设置」修改）

| 快捷键（默认） | 作用 |
| --- | --- |
| **`Alt+Q`** | 全局呼出小窗、记住当前聊天窗口，并带入剪贴板消息（可在设置中自由改录，启动冲突自动备选并提醒） |
| **`Alt+G`** | 临时切回聊天框一键抓取输入框里写了一半的草稿，并立即生成回复 |
| **`Ctrl+Enter`** | 触发或重新生成 **⚡ 简略版** 与 **📄 全面版** |
| **`Alt+1` / `Alt+2`** | 直填模式下：直接填入（或替换草稿）到目标聊天框；复制模式下：复制纯净正文 |
| **`Esc`** | 停止当前流式生成，或关闭设置页 |

---

## 五、本地测试与交叉编译打包

```bash
cd windows
./build.sh
```

构建脚本会依次执行：
1. 前端离线安全性、DOM ID 完整性及 JS 提示词/解析器/快捷键录制单测（`node --test web/app_test.mjs`）；
2. Go 快捷键校验、服务端、目标窗直填、草稿抓取、冲突检测与代理单测（`go test -count=1 -v ./...`）；
3. `GOOS=windows GOARCH=amd64 go vet ./...` 静态检查与 Windows 测试二进制编译验证；
4. 交叉编译绿色单文件 `../win-dist/dual-reply-windows-v1.1.1-amd64.exe`，同步 `../win-dist/DualReply-Windows-Portable.html`，并通过 NSIS 编译生成 `../win-dist/DualReply-Windows-Setup-v1.1.1-amd64.exe` 与 `../win-dist/SHA256SUMS.txt`。
