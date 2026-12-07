# 双版回信 Windows 版（DualReply Windows v1.0.0 · 免安装双形态）

专为需要在**公司电脑或无管理员权限电脑**上使用的场景设计：彻底免安装、不写注册表、不改 `Program Files`、不包含开机自启或全局键盘钩子（`SetWindowsHookEx`），提供两套免安装交付物供按安全策略选用：

---

## 形态 A：纯单文件零拦截 HTML 版（极高安全放行率）

- 文件：[`../win-dist/DualReply-Windows-Portable.html`](../win-dist/DualReply-Windows-Portable.html)
- 为什么几乎不可能被公司电脑拦截：
  - 只有一个普通 `.html` 网页文件，**不含任何 `.exe` / `.dll` / `.bat` / `.ps1`**；
  - 所有样式、界面与提示词内核全部内联于单一文件，**零外部 CDN / 字体联网请求**；
  - 双击直接通过公司 IT 已信任的 **Microsoft Edge** 或 **Chrome** 打开（推荐拖动到侧边分屏，或使用 Edge 地址栏右侧「分屏/侧边栏固定」）。
- 注意：部分不支持浏览器 CORS 跨域的模型接口无法直连时，推荐选支持 CORS 的 **OpenAI、DeepSeek、Google Gemini、Groq、OpenRouter、智谱**，或改用下方 **形态 B（绿色单文件 `.exe` 版）**。

---

## 形态 B：绿色便携单文件 `.exe` 版（快捷键 + 置顶 + 无 CORS 限制）

- 文件：[`../win-dist/dual-reply-windows-v1.0.0-amd64.exe`](../win-dist/dual-reply-windows-v1.0.0-amd64.exe)
- 纯 Go 1.24 标准库静态交叉编译单文件（Windows x64）：
  - **免安装、零系统污染**：放桌面、下载目录或 U 盘双击即可运行；配置只保存在同目录 `dualreply-config.json`，不写注册表、不改系统目录、不设自启；
  - **安全快捷键呼出（默认 `Alt+Q`）**：仅调用常规 Win32 `RegisterHotKey` 唤醒悬浮小窗并读取当前剪贴板（绝不使用易被 EDR/杀毒误报的 `SetWindowsHookEx` 键盘钩子或 `SendInput` 模拟按键注入）；
  - **Edge / Chrome 轻量应用窗 + 一键置顶**：自动复用系统自带 Edge/Chrome `--app` 独立小窗展示界面，支持窗口置顶（`📌 已置顶`）与系统托盘菜单；
  - **全接口无 CORS 代理 & 公司代理支持**：由本地回环代理（`127.0.0.1` + 随机 Token 校验）代发模型请求，彻底绕开浏览器 CORS 限制，支持全部 10 家模型预设并支持系统代理环境变量或手动填写公司 HTTP 代理。

---

## 核心功能与快捷键

| 场景 | 操作方式 |
| --- | --- |
| **复制对方消息直接回信** | 在 Teams / WhatsApp / 微信选中对方消息 `Ctrl+C` → 按 **`Alt+Q`**（或点 `📋 读剪贴板`）直接流式出 **⚡简略版** 与 **📄全面版** |
| **不用复制直接写要点成文** | 在小窗「**我的要点 / 草稿**」框输入几字中文要求，直接生成地道中/英/匈三语回复 |
| **秒速切换语气/语言/态度** | 面板顶部单行芯片一键切换 `同对方/中文/EN/HU`、`自然/轻松/正式/委婉`、`自动/同意/婉拒/追问/稍后回` |
| **核对中文 & AI 微调** | 卡片右上角 **「查中文」** 按需翻译；下方 **「AI 微调」** 支持更委婉/更正式/再简短/更详细/三语互译 |
| **快捷生成与复制** | **`Ctrl+Enter`** 生成 · **`Alt+1`** 复制简略版纯净正文 · **`Alt+2`** 复制全面版纯净正文 · **`Esc`** 停止流式或关闭设置 |
| **双版本与手机配置互通** | 在设置页点击 **「导出配置 JSON」** / **「导入配置 JSON」**，即可同步模型、API Key 与写作偏好 |

---

## 本地测试与交叉编译打包

```bash
cd windows
./build.sh
```

构建脚本会依次执行：
1. 前端离线安全性、DOM ID 完整性及 JS 提示词/解析器单元测试（`node --test web/app_test.mjs`）；
2. Go 服务端配置、本地流式代理、公司 HTTP 代理与剪贴板去重测试（`go test -v ./...`）；
3. `GOOS=windows GOARCH=amd64 go vet ./...` 静态检查；
4. 编译无控制台黑框的纯单文件 GUI 可执行程序至 `../win-dist/dual-reply-windows-v1.0.0-amd64.exe`，同步复制零拦截单文件版至 `../win-dist/DualReply-Windows-Portable.html`，并生成 `../win-dist/SHA256SUMS.txt`。
