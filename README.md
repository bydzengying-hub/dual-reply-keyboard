# 双版回信键盘（DualReply Keyboard · 中/英/匈三语极速流式版）

一款安装到手机上的轻量级 AI 回复键盘插件，基于系统输入法框架（`InputMethodService`），无需任何应用专属适配，天然支持 **WhatsApp、Viber、微信、短信（Messages）** 等所有聊天应用。

支持 **中文 / 英文 / 匈牙利语（Magyar）** 三语实时生成与互译，**单次 SSE 流式请求**即可快速依次弹出 **2 版可直接使用的回复文稿**：
- **⚡ 简略版**：约 1 秒流式先出，1～2 句话直奔要点，可立即点选填入；
- **📄 全面版**：紧随其后原地流式补齐，结构清晰、顾及细节与后续步骤；
- **按需「查中文 / 译对方」**：默认只流式生成纯净回复正文（速度翻倍），外语卡片旁提供一键 **「查中文」** 与 **「译对方」** 按钮随时核对意思，填入聊天框始终只插入纯净正文。

---

## v1.2.0 核心特性

1. **单次请求 SSE 实时流式输出**
   - 不多耗 API 额度，简略版约 1 秒内开始吐字即可填入，无需等待全面版写完。
2. **切键盘检测到新复制消息自动生成**
   - 在聊天窗口复制对方新消息后切出本键盘，自动开始流式生成（同条不重复、密码框绝不触发，可在「偏好」关闭）。
3. **结果页直接切换意图 / 语言 / 语气重生成**
   - 结果页内置快捷条（`自动/同意/婉拒/追问/稍后回` · `同对方/中文/EN/HU` · `自然/轻松/正式/委婉`），点一下立即流式重出，无需返回。
4. **Gemini 3.x 极速优化**
   - Gemini 预设默认设为 **`gemini-3.5-flash-lite`**（原生 `minimal` 最快思考档），对 `gemini-3.5-flash` / `3.6` / `3.8` 自动注入 `reasoning_effort: "low"` 压低思考耗时。
   - 新增 **Groq（`llama-3.3-70b-versatile`）** 亚秒级预设。
5. **三大使用闭环（永不自动发送）**
   - **直接选用**：点「仅填入」把纯净正文填入输入框，手动点击发送；
   - **在文稿基础上修改**：点「填入并编辑」自动切回常规打字键盘修改；或点「AI 微调」改语气/篇幅或三语互译（`译中文`/`译英文`/`译匈语`）；
   - **自己编辑或草稿润色**：用常规键盘写中文或外语草稿，切回本面板点「润色我写的内容」即可流式出两版。

---

## 手机安装与启用步骤

1. 下载并安装 APK（Android 8.0+，包名 `com.dualreply.keyboard`，可直接覆盖升级）：
   - 下载地址：[dual-reply-keyboard-v1.2.0-debug.apk](apk/dual-reply-keyboard-v1.2.0-debug.apk)
   ```bash
   adb install -r apk/dual-reply-keyboard-v1.2.0-debug.apk
   ```
2. 打开手机上的 **「双版回信」** App：
   - **开启输入法**：在「开始」页点击「打开系统输入法设置」→ 开启「双版回信键盘」。
   - **配置大模型（BYOK）**：进入「模型」页，选择服务商预设（用 Google Gemini 推荐填 **`gemini-3.5-flash-lite`**）并填入自己的 API Key，点「测试连接」。
   - **在聊天中使用**：打开 WhatsApp / Viber / 微信 / 短信，复制对方消息后切换键盘为「双版回信键盘」即可秒出回复。

---

## 本地构建与测试

```bash
# 运行核心逻辑单元测试（SSE 流式分段解析、Gemini 思考优化、三语 Prompt、URL 拼接）
./gradlew testDebugUnitTest --no-daemon

# 打包 APK（输出至 apk/dual-reply-keyboard-v1.2.0-debug.apk）
./tools/package.sh debug
```

---

## 开源协议与致谢

本项目采用 [MIT License](LICENSE) 开源。
基于 [jev-chat/jev-chat-jarvis-simple](https://github.com/jev-chat/jev-chat-jarvis-simple)（MIT License）二次改造。
