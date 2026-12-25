Unicode True

!include "MUI2.nsh"

!define APP_NAME "双版回信"
!define APP_VERSION "1.2.0"
!define APP_PUBLISHER "DualReply Contributors (MIT)"
!define APP_EXE "DualReply.exe"
!define UNINST_REG "Software\Microsoft\Windows\CurrentVersion\Uninstall\DualReply"

Name "${APP_NAME} Windows ${APP_VERSION}"
OutFile "../win-dist/DualReply-Windows-Setup-v1.2.0-amd64.exe"
InstallDir "$LOCALAPPDATA\DualReply"
InstallDirRegKey HKCU "Software\DualReply" "InstallDir"
RequestExecutionLevel user
SetCompressor /SOLID lzma

VIProductVersion "1.2.0.0"
VIAddVersionKey /LANG=2052 "ProductName" "双版回信 Windows"
VIAddVersionKey /LANG=2052 "CompanyName" "${APP_PUBLISHER}"
VIAddVersionKey /LANG=2052 "FileDescription" "双版回信 Windows 1.2.0 标准安装程序（新增幽默版 + 自定义快捷键 + 类输入法一键直填）"
VIAddVersionKey /LANG=2052 "FileVersion" "${APP_VERSION}"
VIAddVersionKey /LANG=2052 "LegalCopyright" "MIT License"

!define MUI_ICON "assets/dualreply.ico"
!define MUI_UNICON "assets/dualreply.ico"
!define MUI_ABORTWARNING

!define MUI_WELCOMEPAGE_TITLE "欢迎安装 双版回信 Windows ${APP_VERSION}"
!define MUI_WELCOMEPAGE_TEXT "本向导将在您的 Windows 用户目录安装「双版回信」桌面助手（无需管理员权限）。$\r$\n$\r$\n• 新增「😄 幽默版」第 3 张善意风趣回复卡片（支持设置页随时开关、自定义风格与 AI 微调「更幽默」）。$\r$\n• 类似输入法的跨软件协同：自由录制全部快捷键并实时检测冲突，按热键锁定聊天窗、Alt+G 抓草稿、Alt+1 / Alt+2 / Alt+3 直接填入正文，永不自动发送。$\r$\n• 支持中 / 英 / 匈三语流式生成与 10 家模型预设；附带纯单文件零拦截 HTML 版。"

!define MUI_FINISHPAGE_RUN "$INSTDIR\${APP_EXE}"
!define MUI_FINISHPAGE_RUN_PARAMETERS "--installed"
!define MUI_FINISHPAGE_RUN_TEXT "立即启动 双版回信（随系统托盘常驻）"

!insertmacro MUI_PAGE_WELCOME
!insertmacro MUI_PAGE_LICENSE "../LICENSE"
!insertmacro MUI_PAGE_COMPONENTS
!insertmacro MUI_PAGE_DIRECTORY
!insertmacro MUI_PAGE_INSTFILES
!insertmacro MUI_PAGE_FINISH

!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES

!insertmacro MUI_LANGUAGE "SimpChinese"

Section "主程序与离线网页（必需）" SecCore
  SectionIn RO

  ; 升级覆盖前先温和结束正在运行的旧实例
  nsExec::ExecToLog 'taskkill /F /IM ${APP_EXE}'
  Sleep 350

  SetOutPath "$INSTDIR"
  File "/oname=${APP_EXE}" "../win-dist/dual-reply-windows-v1.2.0-amd64.exe"
  File "/oname=DualReply-Windows-Portable.html" "../win-dist/DualReply-Windows-Portable.html"
  File "/oname=dualreply.ico" "assets/dualreply.ico"

  ; 写入安装模式标记（启用 %APPDATA%\DualReply 配置与类输入法默认直填）
  FileOpen $0 "$INSTDIR\.installed" w
  FileWrite $0 "installed=1$\r$\nversion=${APP_VERSION}$\r$\n"
  FileClose $0

  WriteUninstaller "$INSTDIR\Uninstall.exe"

  WriteRegStr HKCU "Software\DualReply" "InstallDir" "$INSTDIR"
  WriteRegStr HKCU "${UNINST_REG}" "DisplayName" "${APP_NAME} Windows (${APP_VERSION})"
  WriteRegStr HKCU "${UNINST_REG}" "DisplayVersion" "${APP_VERSION}"
  WriteRegStr HKCU "${UNINST_REG}" "Publisher" "${APP_PUBLISHER}"
  WriteRegStr HKCU "${UNINST_REG}" "DisplayIcon" "$INSTDIR\dualreply.ico"
  WriteRegStr HKCU "${UNINST_REG}" "InstallLocation" "$INSTDIR"
  WriteRegStr HKCU "${UNINST_REG}" "UninstallString" '"$INSTDIR\Uninstall.exe"'
  WriteRegDWORD HKCU "${UNINST_REG}" "NoModify" 1
  WriteRegDWORD HKCU "${UNINST_REG}" "NoRepair" 1
  WriteRegDWORD HKCU "${UNINST_REG}" "EstimatedSize" 6800
SectionEnd

Section "开始菜单快捷方式" SecStartMenu
  CreateDirectory "$SMPROGRAMS\双版回信"
  CreateShortCut "$SMPROGRAMS\双版回信\双版回信.lnk" "$INSTDIR\${APP_EXE}" "--installed" "$INSTDIR\dualreply.ico" 0
  CreateShortCut "$SMPROGRAMS\双版回信\纯单文件零拦截网页版.lnk" "$INSTDIR\DualReply-Windows-Portable.html" "" "$INSTDIR\dualreply.ico" 0
  CreateShortCut "$SMPROGRAMS\双版回信\卸载双版回信.lnk" "$INSTDIR\Uninstall.exe" "" "$INSTDIR\dualreply.ico" 0
SectionEnd

Section "桌面快捷方式" SecDesktop
  CreateShortCut "$DESKTOP\双版回信.lnk" "$INSTDIR\${APP_EXE}" "--installed" "$INSTDIR\dualreply.ico" 0
SectionEnd

Section "开机自动启动（推荐，按 Alt+Q 随时呼出）" SecAutoStart
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Run" "DualReply" '"$INSTDIR\${APP_EXE}" --installed'
SectionEnd

!insertmacro MUI_FUNCTION_DESCRIPTION_BEGIN
  !insertmacro MUI_DESCRIPTION_TEXT ${SecCore} "安装双版回信核心桌面程序、离线零拦截网页版与卸载程序（必需）。"
  !insertmacro MUI_DESCRIPTION_TEXT ${SecStartMenu} "在 Windows 开始菜单创建程序与卸载入口。"
  !insertmacro MUI_DESCRIPTION_TEXT ${SecDesktop} "在桌面创建双版回信快捷图标。"
  !insertmacro MUI_DESCRIPTION_TEXT ${SecAutoStart} "登录 Windows 后自动驻留托盘，无需每次手动打开。"
!insertmacro MUI_FUNCTION_DESCRIPTION_END

Section "Uninstall"
  nsExec::ExecToLog 'taskkill /F /IM ${APP_EXE}'
  Sleep 350

  Delete "$DESKTOP\双版回信.lnk"
  Delete "$SMPROGRAMS\双版回信\双版回信.lnk"
  Delete "$SMPROGRAMS\双版回信\纯单文件零拦截网页版.lnk"
  Delete "$SMPROGRAMS\双版回信\卸载双版回信.lnk"
  RMDir "$SMPROGRAMS\双版回信"

  DeleteRegValue HKCU "Software\Microsoft\Windows\CurrentVersion\Run" "DualReply"
  DeleteRegKey HKCU "${UNINST_REG}"
  DeleteRegKey HKCU "Software\DualReply"

  Delete "$INSTDIR\${APP_EXE}"
  Delete "$INSTDIR\DualReply-Windows-Portable.html"
  Delete "$INSTDIR\dualreply.ico"
  Delete "$INSTDIR\.installed"
  Delete "$INSTDIR\Uninstall.exe"
  RMDir "$INSTDIR"

  MessageBox MB_YESNO|MB_ICONQUESTION "是否同时删除您保存的 API Key 与偏好配置（%APPDATA%\DualReply）？$\r$\n如果只是临时重装或升级，建议点击「否」保留配置。" IDNO keep_cfg
  RMDir /r "$APPDATA\DualReply"
keep_cfg:
SectionEnd
