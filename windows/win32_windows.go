//go:build windows

package main

import (
	"errors"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"sync"
	"syscall"
	"time"
	"unsafe"
)

var (
	user32   = syscall.NewLazyDLL("user32.dll")
	kernel32 = syscall.NewLazyDLL("kernel32.dll")
	shell32  = syscall.NewLazyDLL("shell32.dll")
	advapi32 = syscall.NewLazyDLL("advapi32.dll")

	procCreateMutexW               = kernel32.NewProc("CreateMutexW")
	procCloseHandle                = kernel32.NewProc("CloseHandle")
	procGetModuleHandleW           = kernel32.NewProc("GetModuleHandleW")
	procGlobalAlloc                = kernel32.NewProc("GlobalAlloc")
	procGlobalFree                 = kernel32.NewProc("GlobalFree")
	procGlobalLock                 = kernel32.NewProc("GlobalLock")
	procGlobalUnlock               = kernel32.NewProc("GlobalUnlock")
	procGlobalSize                 = kernel32.NewProc("GlobalSize")
	procLstrlenW                   = kernel32.NewProc("lstrlenW")
	procRtlMoveMemory              = kernel32.NewProc("RtlMoveMemory")
	procRegisterClassExW           = user32.NewProc("RegisterClassExW")
	procCreateWindowExW            = user32.NewProc("CreateWindowExW")
	procDefWindowProcW             = user32.NewProc("DefWindowProcW")
	procDestroyWindow              = user32.NewProc("DestroyWindow")
	procGetMessageW                = user32.NewProc("GetMessageW")
	procTranslateMessage           = user32.NewProc("TranslateMessage")
	procDispatchMessageW           = user32.NewProc("DispatchMessageW")
	procPostQuitMessage            = user32.NewProc("PostQuitMessage")
	procPostMessageW               = user32.NewProc("PostMessageW")
	procRegisterHotKey             = user32.NewProc("RegisterHotKey")
	procUnregisterHotKey           = user32.NewProc("UnregisterHotKey")
	procAddClipboardFormatListener = user32.NewProc("AddClipboardFormatListener")
	procRemoveClipboardListener    = user32.NewProc("RemoveClipboardFormatListener")
	procOpenClipboard              = user32.NewProc("OpenClipboard")
	procCloseClipboard             = user32.NewProc("CloseClipboard")
	procEmptyClipboard             = user32.NewProc("EmptyClipboard")
	procGetClipboardData           = user32.NewProc("GetClipboardData")
	procSetClipboardData           = user32.NewProc("SetClipboardData")
	procCreateIcon                 = user32.NewProc("CreateIcon")
	procDestroyIcon                = user32.NewProc("DestroyIcon")
	procLoadIconW                  = user32.NewProc("LoadIconW")
	procCreatePopupMenu            = user32.NewProc("CreatePopupMenu")
	procDestroyMenu                = user32.NewProc("DestroyMenu")
	procAppendMenuW                = user32.NewProc("AppendMenuW")
	procTrackPopupMenu             = user32.NewProc("TrackPopupMenu")
	procGetCursorPos               = user32.NewProc("GetCursorPos")
	procSetForegroundWindow        = user32.NewProc("SetForegroundWindow")
	procGetForegroundWindow        = user32.NewProc("GetForegroundWindow")
	procIsWindow                   = user32.NewProc("IsWindow")
	procGetClassNameW              = user32.NewProc("GetClassNameW")
	procGetAsyncKeyState           = user32.NewProc("GetAsyncKeyState")
	procSendInput                  = user32.NewProc("SendInput")
	procEnumWindows                = user32.NewProc("EnumWindows")
	procIsWindowVisible            = user32.NewProc("IsWindowVisible")
	procGetWindowTextLengthW       = user32.NewProc("GetWindowTextLengthW")
	procGetWindowTextW             = user32.NewProc("GetWindowTextW")
	procShowWindow                 = user32.NewProc("ShowWindow")
	procIsIconic                   = user32.NewProc("IsIconic")
	procSetWindowPos               = user32.NewProc("SetWindowPos")
	procShellNotifyIconW           = shell32.NewProc("Shell_NotifyIconW")

	procRegOpenKeyExW    = advapi32.NewProc("RegOpenKeyExW")
	procRegCreateKeyExW  = advapi32.NewProc("RegCreateKeyExW")
	procRegQueryValueExW = advapi32.NewProc("RegQueryValueExW")
	procRegSetValueExW   = advapi32.NewProc("RegSetValueExW")
	procRegDeleteValueW  = advapi32.NewProc("RegDeleteValueW")
	procRegCloseKey      = advapi32.NewProc("RegCloseKey")
)

const (
	errorAlreadyExists = 183

	cfUnicodeText = 13
	gmemMoveable  = 0x0002

	wmDestroy         = 0x0002
	wmClose           = 0x0010
	wmNull            = 0x0000
	wmHotkey          = 0x0312
	wmClipboardUpdate = 0x031D
	wmLButtonUp       = 0x0202
	wmLButtonDblClk   = 0x0203
	wmRButtonUp       = 0x0205

	wmAppTray         = 0x8000 + 1
	wmAppUpdateHotkey = 0x8000 + 2
	wmAppQuit         = 0x8000 + 3

	hotkeyID = 1

	modAlt      = 0x0001
	modControl  = 0x0002
	modShift    = 0x0004
	modNoRepeat = 0x4000

	nifMessage = 0x00000001
	nifIcon    = 0x00000002
	nifTip     = 0x00000004
	nimAdd     = 0x00000000
	nimModify  = 0x00000001
	nimDelete  = 0x00000002

	mfString    = 0x00000000
	mfChecked   = 0x00000008
	mfSeparator = 0x00000800

	tpmRightAlign  = 0x0008
	tpmBottomAlign = 0x0020
	tpmReturnCmd   = 0x0100

	swShow     = 5
	swMinimize = 6
	swRestore  = 9

	swpNoSize     = 0x0001
	swpNoMove     = 0x0002
	swpShowWindow = 0x0040

	hwndTopmost    = ^uintptr(0) // (HWND)-1
	hwndNoTopmost  = ^uintptr(1) // (HWND)-2
	idiApplication = 32512

	inputKeyboard = 1
	keyeventfKeyup = 0x0002
	vkShift       = 0x10
	vkControl     = 0x11
	vkMenu        = 0x12
	vkA           = 0x41
	vkC           = 0x43
	vkV           = 0x56

	hkeyCurrentUser = uintptr(0x80000001)
	keyRead         = 0x20019
	keySetValue     = 0x0002
	regSZ           = 1

	runRegSubKey = `Software\Microsoft\Windows\CurrentVersion\Run`
	runRegVal    = "DualReply"

	menuOpen          = 1001
	menuTogglePin     = 1002
	menuToggleClip    = 1003
	menuExternal      = 1004
	menuToggleAuto    = 1005
	menuExit          = 1006
)

type wndClassExW struct {
	cbSize        uint32
	style         uint32
	lpfnWndProc   uintptr
	cbClsExtra    int32
	cbWndExtra    int32
	hInstance     uintptr
	hIcon         uintptr
	hCursor       uintptr
	hbrBackground uintptr
	lpszMenuName  uintptr
	lpszClassName uintptr
	hIconSm       uintptr
}

type winPoint struct {
	x int32
	y int32
}

type winMsg struct {
	hwnd    uintptr
	message uint32
	wParam  uintptr
	lParam  uintptr
	time    uint32
	pt      winPoint
}

type winGUID struct {
	data1 uint32
	data2 uint16
	data3 uint16
	data4 [8]byte
}

type notifyIconDataW struct {
	cbSize            uint32
	hWnd              uintptr
	uID               uint32
	uFlags            uint32
	uCallbackMessage  uint32
	hIcon             uintptr
	szTip             [128]uint16
	dwState           uint32
	dwStateMask       uint32
	szInfo            [256]uint16
	uTimeoutOrVersion uint32
	szInfoTitle       [64]uint16
	dwInfoFlags       uint32
	guidItem          winGUID
	hBalloonIcon      uintptr
}

type keybdInput struct {
	wVk         uint16
	wScan       uint16
	dwFlags     uint32
	time        uint32
	_pad        uint32
	dwExtraInfo uintptr
}

type winInput struct {
	inputType uint32
	_pad      uint32
	ki        keybdInput
	_unionPad [8]byte
}

var (
	globalBridgeMu sync.RWMutex
	globalBridge   *windowsBridge

	globalEnumMu    sync.Mutex
	globalFoundHWND uintptr

	globalTargetEnumMu    sync.Mutex
	globalTargetHWND      uintptr
	globalTargetTitle     string
	globalIgnoreTrayHWND  uintptr

	wndProcCallback = syscall.NewCallback(func(hwnd uintptr, msg uint32, wParam, lParam uintptr) uintptr {
		globalBridgeMu.RLock()
		b := globalBridge
		globalBridgeMu.RUnlock()
		if b != nil {
			return b.handleMessage(hwnd, msg, wParam, lParam)
		}
		r, _, _ := procDefWindowProcW.Call(hwnd, uintptr(msg), wParam, lParam)
		return r
	})

	enumWindowsCallback = syscall.NewCallback(func(hwnd uintptr, lParam uintptr) uintptr {
		vis, _, _ := procIsWindowVisible.Call(hwnd)
		if vis == 0 {
			return 1
		}
		title := getWindowTitle(hwnd)
		if strings.Contains(title, appTitle) {
			globalFoundHWND = hwnd
			return 0
		}
		return 1
	})

	enumTargetCallback = syscall.NewCallback(func(hwnd uintptr, lParam uintptr) uintptr {
		if hwnd == 0 || hwnd == globalIgnoreTrayHWND {
			return 1
		}
		vis, _, _ := procIsWindowVisible.Call(hwnd)
		if vis == 0 {
			return 1
		}
		iconic, _, _ := procIsIconic.Call(hwnd)
		if iconic != 0 {
			return 1
		}
		title, ok := isEligibleTargetWindow(hwnd)
		if !ok {
			return 1
		}
		globalTargetHWND = hwnd
		globalTargetTitle = title
		return 0
	})
)

func getWindowTitle(hwnd uintptr) string {
	length, _, _ := procGetWindowTextLengthW.Call(hwnd)
	if length <= 0 || length > 512 {
		return ""
	}
	buf := make([]uint16, length+1)
	n, _, _ := procGetWindowTextW.Call(hwnd, uintptr(unsafe.Pointer(&buf[0])), uintptr(len(buf)))
	if n == 0 {
		return ""
	}
	return strings.TrimSpace(syscall.UTF16ToString(buf[:n]))
}

func getWindowClass(hwnd uintptr) string {
	var buf [128]uint16
	n, _, _ := procGetClassNameW.Call(hwnd, uintptr(unsafe.Pointer(&buf[0])), uintptr(len(buf)))
	if n == 0 {
		return ""
	}
	return syscall.UTF16ToString(buf[:n])
}

func isEligibleTargetWindow(hwnd uintptr) (string, bool) {
	cls := getWindowClass(hwnd)
	switch cls {
	case "Shell_TrayWnd", "Shell_SecondaryTrayWnd", "NotifyIconOverflowWindow",
		"Progman", "WorkerW", "TaskListThumbnailWnd", "Windows.UI.Core.CoreWindow",
		"DualReplyHiddenTrayWindow":
		return "", false
	}
	title := getWindowTitle(hwnd)
	if title == "" || strings.Contains(title, appTitle) || strings.Contains(title, "DualReplyHiddenTray") {
		return "", false
	}
	return title, true
}

func acquireSingleInstance() (func(), bool) {
	namePtr, err := syscall.UTF16PtrFromString("Local\\DualReplyWindowsPortableMutex_v1")
	if err != nil {
		return func() {}, false
	}
	handle, _, callErr := procCreateMutexW.Call(0, 0, uintptr(unsafe.Pointer(namePtr)))
	if handle == 0 {
		return func() {}, false
	}
	if errno, ok := callErr.(syscall.Errno); ok && errno == errorAlreadyExists {
		_, _, _ = procCloseHandle.Call(handle)
		return func() {}, true
	}
	return func() {
		_, _, _ = procCloseHandle.Call(handle)
	}, false
}

type hkResult struct {
	active string
	err    error
}

type windowsBridge struct {
	store         *ConfigStore
	installed     bool
	onEvent       func(kind string)
	mu            sync.Mutex
	hkReqMu       sync.Mutex
	hkRespCh      chan hkResult
	hwnd          uintptr
	hIcon         uintptr
	customIcon    bool
	activeHK      string
	desiredHK     string
	startupHKWarn string
	currentURL    string
	launching     bool
	targetHWND    uintptr
	targetTitle   string
	suppressUntil time.Time
}

func newPlatformBridge(store *ConfigStore, installed bool, onEvent func(kind string)) PlatformBridge {
	b := &windowsBridge{
		store:     store,
		installed: installed,
		onEvent:   onEvent,
		hkRespCh:  make(chan hkResult, 1),
		activeHK:  store.Get().Hotkey,
		desiredHK: store.Get().Hotkey,
	}
	globalBridgeMu.Lock()
	globalBridge = b
	globalBridgeMu.Unlock()
	return b
}

func runPlatformLoop(bridge PlatformBridge, initial Config) {
	wb, ok := bridge.(*windowsBridge)
	if !ok {
		select {}
	}
	wb.messageLoop(initial)
}

func utf16Copy(dst []uint16, s string) {
	u, err := syscall.UTF16FromString(s)
	if err != nil {
		return
	}
	copy(dst, u)
	if len(dst) > 0 {
		dst[len(dst)-1] = 0
	}
}

func createIndigoTrayIcon() (uintptr, bool) {
	const w, h = 16, 16
	xorBits := make([]byte, w*h*4)
	andBits := make([]byte, (w/8)*h)
	for y := 0; y < h; y++ {
		for x := 0; x < w; x++ {
			idx := (y*w + x) * 4
			isBorder := x == 0 || y == 0 || x == w-1 || y == h-1
			isCenterBar := (x >= 4 && x <= 6 && y >= 4 && y <= 11) || (x >= 9 && x <= 11 && y >= 4 && y <= 11)
			if isCenterBar {
				xorBits[idx+0] = 0xFF
				xorBits[idx+1] = 0xFF
				xorBits[idx+2] = 0xFF
				xorBits[idx+3] = 0xFF
			} else if isBorder {
				xorBits[idx+0] = 0xB8
				xorBits[idx+1] = 0x45
				xorBits[idx+2] = 0x45
				xorBits[idx+3] = 0xFF
			} else {
				xorBits[idx+0] = 0xD6
				xorBits[idx+1] = 0x5C
				xorBits[idx+2] = 0x5C
				xorBits[idx+3] = 0xFF
			}
		}
	}
	hIcon, _, _ := procCreateIcon.Call(
		0,
		w,
		h,
		1,
		32,
		uintptr(unsafe.Pointer(&andBits[0])),
		uintptr(unsafe.Pointer(&xorBits[0])),
	)
	if hIcon != 0 {
		return hIcon, true
	}
	fallback, _, _ := procLoadIconW.Call(0, idiApplication)
	return fallback, false
}

func (b *windowsBridge) updateTrayTooltip(hwnd uintptr, activeHK string) {
	if hwnd == 0 {
		return
	}
	var nid notifyIconDataW
	nid.cbSize = uint32(unsafe.Sizeof(nid))
	nid.hWnd = hwnd
	nid.uID = 1
	nid.uFlags = nifTip
	lbl := FormatHotkeyLabel(activeHK)
	tip := "双版回信 Windows（" + lbl + " 呼出）"
	if lbl == "已关闭" {
		tip = "双版回信 Windows（托盘运行中）"
	}
	utf16Copy(nid.szTip[:], tip)
	_, _, _ = procShellNotifyIconW.Call(nimModify, uintptr(unsafe.Pointer(&nid)))
}

func (b *windowsBridge) registerHotkeyOnWindow(hwnd uintptr, spec string, allowFallback bool) (string, error) {
	prevHK := b.ActiveHotkey()
	parsed, err := ParseHotkey(spec)
	if err != nil {
		return prevHK, err
	}

	_, _, _ = procUnregisterHotKey.Call(hwnd, hotkeyID)
	if parsed.Disabled {
		b.mu.Lock()
		b.activeHK = "none"
		if !allowFallback {
			b.startupHKWarn = ""
		}
		b.mu.Unlock()
		b.updateTrayTooltip(hwnd, "none")
		return "none", nil
	}

	ok, _, _ := procRegisterHotKey.Call(hwnd, hotkeyID, uintptr(parsed.Modifiers|hkModNoRepeat), uintptr(parsed.VK))
	if ok != 0 {
		b.mu.Lock()
		b.activeHK = parsed.Canonical
		if !allowFallback {
			b.startupHKWarn = ""
		}
		b.mu.Unlock()
		b.updateTrayTooltip(hwnd, parsed.Canonical)
		return parsed.Canonical, nil
	}

	if !allowFallback {
		// 冲突时尽量恢复旧的可用快捷键，避免设置页误点导致彻底失效
		restored := "none"
		if prevHK != "" && prevHK != "none" {
			if prevP, perr := ParseHotkey(prevHK); perr == nil && !prevP.Disabled {
				if okPrev, _, _ := procRegisterHotKey.Call(hwnd, hotkeyID, uintptr(prevP.Modifiers|hkModNoRepeat), uintptr(prevP.VK)); okPrev != 0 {
					restored = prevP.Canonical
				}
			}
		}
		b.mu.Lock()
		b.activeHK = restored
		b.mu.Unlock()
		b.updateTrayTooltip(hwnd, restored)
		return restored, errors.New("快捷键「" + FormatHotkeyLabel(parsed.Canonical) + "」已被其他软件占用，请换一个组合键（例如 Ctrl+Alt+Q、Alt+W 或 F9）")
	}

	// 启动阶段发生冲突时尝试备选组合，并记下提示供界面提醒用户可自定义修改
	fallbacks := []string{"ctrl+alt+q", "ctrl+shift+r", "alt+shift+d", "f9"}
	for _, cand := range fallbacks {
		if cand == parsed.Canonical {
			continue
		}
		fb, ferr := ParseHotkey(cand)
		if ferr != nil || fb.Disabled {
			continue
		}
		if ok2, _, _ := procRegisterHotKey.Call(hwnd, hotkeyID, uintptr(fb.Modifiers|hkModNoRepeat), uintptr(fb.VK)); ok2 != 0 {
			b.mu.Lock()
			b.activeHK = fb.Canonical
			b.startupHKWarn = "原快捷键 " + FormatHotkeyLabel(parsed.Canonical) + " 已被其他软件占用，已自动临时切换为 " + FormatHotkeyLabel(fb.Canonical) + "；可在「⚙ 模型与设置」自由录制自定义快捷键。"
			b.mu.Unlock()
			b.updateTrayTooltip(hwnd, fb.Canonical)
			return fb.Canonical, nil
		}
	}

	b.mu.Lock()
	b.activeHK = "none"
	b.startupHKWarn = "快捷键 " + FormatHotkeyLabel(parsed.Canonical) + " 及常用备选组合均被其他软件占用，请点击右上角「⚙ 模型与设置」自定义一个空闲组合键。"
	b.mu.Unlock()
	b.updateTrayTooltip(hwnd, "none")
	return "none", nil
}

func (b *windowsBridge) messageLoop(initial Config) {
	hInst, _, _ := procGetModuleHandleW.Call(0)
	clsName, _ := syscall.UTF16PtrFromString("DualReplyHiddenTrayWindow")
	wndTitle, _ := syscall.UTF16PtrFromString("DualReplyHiddenTray")

	wc := wndClassExW{
		cbSize:        uint32(unsafe.Sizeof(wndClassExW{})),
		lpfnWndProc:   wndProcCallback,
		hInstance:     hInst,
		lpszClassName: uintptr(unsafe.Pointer(clsName)),
	}
	_, _, _ = procRegisterClassExW.Call(uintptr(unsafe.Pointer(&wc)))

	hwnd, _, _ := procCreateWindowExW.Call(
		0,
		uintptr(unsafe.Pointer(clsName)),
		uintptr(unsafe.Pointer(wndTitle)),
		0,
		0, 0, 0, 0,
		0, 0, hInst, 0,
	)
	if hwnd == 0 {
		return
	}

	hIcon, custom := createIndigoTrayIcon()
	b.mu.Lock()
	b.hwnd = hwnd
	b.hIcon = hIcon
	b.customIcon = custom
	b.mu.Unlock()

	var nid notifyIconDataW
	nid.cbSize = uint32(unsafe.Sizeof(nid))
	nid.hWnd = hwnd
	nid.uID = 1
	nid.uFlags = nifMessage | nifIcon | nifTip
	nid.uCallbackMessage = wmAppTray
	nid.hIcon = hIcon
	utf16Copy(nid.szTip[:], "双版回信 Windows")
	_, _, _ = procShellNotifyIconW.Call(nimAdd, uintptr(unsafe.Pointer(&nid)))

	_, _ = b.registerHotkeyOnWindow(hwnd, initial.Hotkey, true)
	_, _, _ = procAddClipboardFormatListener.Call(hwnd)

	var m winMsg
	for {
		ret, _, _ := procGetMessageW.Call(uintptr(unsafe.Pointer(&m)), 0, 0, 0)
		if int32(ret) <= 0 {
			break
		}
		_, _, _ = procTranslateMessage.Call(uintptr(unsafe.Pointer(&m)))
		_, _, _ = procDispatchMessageW.Call(uintptr(unsafe.Pointer(&m)))
	}

	_, _, _ = procUnregisterHotKey.Call(hwnd, hotkeyID)
	_, _, _ = procRemoveClipboardListener.Call(hwnd)
	_, _, _ = procShellNotifyIconW.Call(nimDelete, uintptr(unsafe.Pointer(&nid)))
	if custom && hIcon != 0 {
		_, _, _ = procDestroyIcon.Call(hIcon)
	}
}

func (b *windowsBridge) showTrayMenu(hwnd uintptr) {
	menu, _, _ := procCreatePopupMenu.Call()
	if menu == 0 {
		return
	}
	defer procDestroyMenu.Call(menu)

	cfg := b.store.Get()
	addItem := func(flags uintptr, id uintptr, text string) {
		p, _ := syscall.UTF16PtrFromString(text)
		_, _, _ = procAppendMenuW.Call(menu, flags, id, uintptr(unsafe.Pointer(p)))
	}

	hkLabel := FormatHotkeyLabel(b.ActiveHotkey())
	if hkLabel == "" || hkLabel == "已关闭" {
		hkLabel = "未启用快捷键"
	}
	addItem(mfString, menuOpen, "打开双版回信 ("+hkLabel+")")

	pinFlags := uintptr(mfString)
	if cfg.AlwaysOnTop {
		pinFlags |= mfChecked
	}
	addItem(pinFlags, menuTogglePin, "窗口保持置顶")

	clipFlags := uintptr(mfString)
	if cfg.AutoWatchClipboard {
		clipFlags |= mfChecked
	}
	addItem(clipFlags, menuToggleClip, "复制后自动填框生成")

	if b.installed {
		autoFlags := uintptr(mfString)
		if b.GetAutoStart() {
			autoFlags |= mfChecked
		}
		addItem(autoFlags, menuToggleAuto, "开机自动启动")
	}

	addItem(mfString, menuExternal, "在默认浏览器标签页打开")
	addItem(mfSeparator, 0, "")
	addItem(mfString, menuExit, "退出双版回信")

	var pt winPoint
	_, _, _ = procGetCursorPos.Call(uintptr(unsafe.Pointer(&pt)))
	_, _, _ = procSetForegroundWindow.Call(hwnd)
	cmd, _, _ := procTrackPopupMenu.Call(
		menu,
		tpmRightAlign|tpmBottomAlign|tpmReturnCmd,
		uintptr(pt.x),
		uintptr(pt.y),
		0,
		hwnd,
		0,
	)
	_, _, _ = procPostMessageW.Call(hwnd, wmNull, 0, 0)

	switch cmd {
	case menuOpen:
		if b.onEvent != nil {
			go b.onEvent("open")
		}
	case menuTogglePin:
		if b.onEvent != nil {
			go b.onEvent("toggle_pin")
		}
	case menuToggleClip:
		if b.onEvent != nil {
			go b.onEvent("toggle_watch")
		}
	case menuToggleAuto:
		if b.onEvent != nil {
			go b.onEvent("toggle_autostart")
		}
	case menuExternal:
		b.mu.Lock()
		u := b.currentURL
		b.mu.Unlock()
		if u != "" {
			_ = b.OpenExternalBrowser(u)
		}
	case menuExit:
		_, _, _ = procPostMessageW.Call(hwnd, wmAppQuit, 0, 0)
		time.AfterFunc(400*time.Millisecond, func() {
			os.Exit(0)
		})
	}
}

func (b *windowsBridge) handleMessage(hwnd uintptr, msg uint32, wParam, lParam uintptr) uintptr {
	switch msg {
	case wmHotkey:
		if wParam == hotkeyID && b.onEvent != nil {
			go b.onEvent("hotkey")
		}
		return 0
	case wmClipboardUpdate:
		b.mu.Lock()
		suppressed := time.Now().Before(b.suppressUntil)
		b.mu.Unlock()
		if !suppressed && b.onEvent != nil {
			go b.onEvent("clipboard")
		}
		return 0
	case wmAppTray:
		ev := uint32(lParam & 0xFFFF)
		switch ev {
		case wmLButtonUp, wmLButtonDblClk:
			if b.onEvent != nil {
				go b.onEvent("open")
			}
		case wmRButtonUp:
			b.showTrayMenu(hwnd)
		}
		return 0
	case wmAppUpdateHotkey:
		b.mu.Lock()
		spec := b.desiredHK
		b.mu.Unlock()
		active, uerr := b.registerHotkeyOnWindow(hwnd, spec, false)
		select {
		case b.hkRespCh <- hkResult{active: active, err: uerr}:
		default:
		}
		return 0
	case wmAppQuit, wmClose:
		_, _, _ = procDestroyWindow.Call(hwnd)
		return 0
	case wmDestroy:
		_, _, _ = procPostQuitMessage.Call(0)
		return 0
	}
	r, _, _ := procDefWindowProcW.Call(hwnd, uintptr(msg), wParam, lParam)
	return r
}

func (b *windowsBridge) ActiveHotkey() string {
	b.mu.Lock()
	defer b.mu.Unlock()
	return b.activeHK
}

func (b *windowsBridge) HotkeyWarning() string {
	b.mu.Lock()
	defer b.mu.Unlock()
	return b.startupHKWarn
}

func (b *windowsBridge) UpdateHotkey(spec string) (string, error) {
	b.hkReqMu.Lock()
	defer b.hkReqMu.Unlock()

	parsed, err := ParseHotkey(spec)
	if err != nil {
		return b.ActiveHotkey(), err
	}

	b.mu.Lock()
	b.desiredHK = parsed.Canonical
	hwnd := b.hwnd
	b.mu.Unlock()

	if hwnd == 0 {
		b.mu.Lock()
		b.activeHK = parsed.Canonical
		b.mu.Unlock()
		return parsed.Canonical, nil
	}

	select {
	case <-b.hkRespCh:
	default:
	}

	_, _, _ = procPostMessageW.Call(hwnd, wmAppUpdateHotkey, 0, 0)
	select {
	case res := <-b.hkRespCh:
		return res.active, res.err
	case <-time.After(1200 * time.Millisecond):
		return b.ActiveHotkey(), errors.New("更新快捷键超时，请重试")
	}
}

func (b *windowsBridge) Quit() {
	b.mu.Lock()
	hwnd := b.hwnd
	b.mu.Unlock()
	if hwnd != 0 {
		_, _, _ = procPostMessageW.Call(hwnd, wmAppQuit, 0, 0)
	}
}

func findAppWindowHWND() uintptr {
	globalEnumMu.Lock()
	defer globalEnumMu.Unlock()
	globalFoundHWND = 0
	_, _, _ = procEnumWindows.Call(enumWindowsCallback, 0)
	return globalFoundHWND
}

func (b *windowsBridge) findRecentExternalWindow() (uintptr, string) {
	b.mu.Lock()
	trayHWND := b.hwnd
	b.mu.Unlock()

	globalTargetEnumMu.Lock()
	defer globalTargetEnumMu.Unlock()
	globalTargetHWND = 0
	globalTargetTitle = ""
	globalIgnoreTrayHWND = trayHWND
	_, _, _ = procEnumWindows.Call(enumTargetCallback, 0)
	return globalTargetHWND, globalTargetTitle
}

func (b *windowsBridge) CaptureTargetWindow() string {
	fg, _, _ := procGetForegroundWindow.Call()
	var hwnd uintptr
	var title string
	if fg != 0 {
		if t, ok := isEligibleTargetWindow(fg); ok {
			hwnd = fg
			title = t
		}
	}
	if hwnd == 0 {
		hwnd, title = b.findRecentExternalWindow()
	}
	if hwnd != 0 {
		b.mu.Lock()
		b.targetHWND = hwnd
		b.targetTitle = title
		b.mu.Unlock()
		return title
	}
	return b.TargetWindowTitle()
}

func (b *windowsBridge) TargetWindowTitle() string {
	b.mu.Lock()
	hwnd := b.targetHWND
	title := b.targetTitle
	b.mu.Unlock()
	if hwnd == 0 {
		return ""
	}
	valid, _, _ := procIsWindow.Call(hwnd)
	if valid == 0 {
		return ""
	}
	if cur := getWindowTitle(hwnd); cur != "" {
		return cur
	}
	return title
}

func (b *windowsBridge) resolveTargetHWND() (uintptr, string) {
	b.mu.Lock()
	hwnd := b.targetHWND
	title := b.targetTitle
	b.mu.Unlock()
	if hwnd != 0 {
		valid, _, _ := procIsWindow.Call(hwnd)
		if valid != 0 {
			if cur := getWindowTitle(hwnd); cur != "" {
				title = cur
			}
			return hwnd, title
		}
	}
	hwnd, title = b.findRecentExternalWindow()
	if hwnd != 0 {
		b.mu.Lock()
		b.targetHWND = hwnd
		b.targetTitle = title
		b.mu.Unlock()
	}
	return hwnd, title
}

func isKeyDown(vk uint16) bool {
	state, _, _ := procGetAsyncKeyState.Call(uintptr(vk))
	return (uint16(state) & 0x8000) != 0
}

func waitModifiersReleased() {
	for i := 0; i < 18; i++ {
		if !isKeyDown(vkMenu) && !isKeyDown(vkControl) && !isKeyDown(vkShift) {
			return
		}
		time.Sleep(20 * time.Millisecond)
	}
}

func sendCtrlChord(vk uint16) {
	var inputs [4]winInput
	inputs[0] = winInput{
		inputType: inputKeyboard,
		ki:        keybdInput{wVk: vkControl},
	}
	inputs[1] = winInput{
		inputType: inputKeyboard,
		ki:        keybdInput{wVk: vk},
	}
	inputs[2] = winInput{
		inputType: inputKeyboard,
		ki:        keybdInput{wVk: vk, dwFlags: keyeventfKeyup},
	}
	inputs[3] = winInput{
		inputType: inputKeyboard,
		ki:        keybdInput{wVk: vkControl, dwFlags: keyeventfKeyup},
	}
	_, _, _ = procSendInput.Call(4, uintptr(unsafe.Pointer(&inputs[0])), unsafe.Sizeof(inputs[0]))
}

func activateTargetHWND(hwnd uintptr) {
	if hwnd == 0 {
		return
	}
	iconic, _, _ := procIsIconic.Call(hwnd)
	if iconic != 0 {
		_, _, _ = procShowWindow.Call(hwnd, swRestore)
	} else {
		_, _, _ = procShowWindow.Call(hwnd, swShow)
	}
	_, _, _ = procSetForegroundWindow.Call(hwnd)
}

func (b *windowsBridge) InsertIntoTarget(text string, replaceAll bool, hideAfter bool) (bool, string, error) {
	b.mu.Lock()
	b.suppressUntil = time.Now().Add(350 * time.Millisecond)
	b.mu.Unlock()

	if err := b.WriteClipboard(text); err != nil {
		return false, "", err
	}

	targetHWND, targetTitle := b.resolveTargetHWND()
	if targetHWND == 0 {
		return false, "", nil
	}

	waitModifiersReleased()

	if hideAfter {
		if appHwnd := findAppWindowHWND(); appHwnd != 0 {
			_, _, _ = procShowWindow.Call(appHwnd, swMinimize)
		}
	}

	activateTargetHWND(targetHWND)
	time.Sleep(95 * time.Millisecond)

	if replaceAll {
		sendCtrlChord(vkA)
		time.Sleep(45 * time.Millisecond)
	}
	sendCtrlChord(vkV)
	return true, targetTitle, nil
}

func (b *windowsBridge) GrabDraftFromTarget() (string, string, error) {
	targetHWND, targetTitle := b.resolveTargetHWND()
	if targetHWND == 0 {
		return "", "", errors.New("未找到聊天窗口：请先点一下微信/WhatsApp/Teams 输入框，再按快捷键呼出")
	}

	savedClip, _ := b.ReadClipboard()

	b.mu.Lock()
	b.suppressUntil = time.Now().Add(900 * time.Millisecond)
	url := b.currentURL
	b.mu.Unlock()

	waitModifiersReleased()
	_ = b.WriteClipboard("")
	activateTargetHWND(targetHWND)
	time.Sleep(95 * time.Millisecond)

	sendCtrlChord(vkA)
	time.Sleep(45 * time.Millisecond)
	sendCtrlChord(vkC)
	time.Sleep(120 * time.Millisecond)

	grabbed, _ := b.ReadClipboard()
	grabbed = strings.TrimSpace(grabbed)

	if savedClip != "" {
		_ = b.WriteClipboard(savedClip)
	}

	if url != "" {
		_ = b.ShowOrLaunchWindow(url, b.store.Get().AlwaysOnTop)
	}
	return grabbed, targetTitle, nil
}

func (b *windowsBridge) GetAutoStart() bool {
	if !b.installed {
		return false
	}
	subKey, _ := syscall.UTF16PtrFromString(runRegSubKey)
	valName, _ := syscall.UTF16PtrFromString(runRegVal)

	var hKey uintptr
	ret, _, _ := procRegOpenKeyExW.Call(hkeyCurrentUser, uintptr(unsafe.Pointer(subKey)), 0, keyRead, uintptr(unsafe.Pointer(&hKey)))
	if ret != 0 || hKey == 0 {
		return false
	}
	defer procRegCloseKey.Call(hKey)

	var typ uint32
	var size uint32
	ret, _, _ = procRegQueryValueExW.Call(
		hKey,
		uintptr(unsafe.Pointer(valName)),
		0,
		uintptr(unsafe.Pointer(&typ)),
		0,
		uintptr(unsafe.Pointer(&size)),
	)
	return ret == 0 && size > 0
}

func (b *windowsBridge) SetAutoStart(enabled bool) error {
	if !b.installed {
		return errors.New("便携模式不修改注册表自启项")
	}
	subKey, _ := syscall.UTF16PtrFromString(runRegSubKey)
	valName, _ := syscall.UTF16PtrFromString(runRegVal)

	var hKey uintptr
	ret, _, _ := procRegCreateKeyExW.Call(
		hkeyCurrentUser,
		uintptr(unsafe.Pointer(subKey)),
		0, 0, 0,
		keySetValue|keyRead,
		0,
		uintptr(unsafe.Pointer(&hKey)),
		0,
	)
	if ret != 0 || hKey == 0 {
		return errors.New("打开注册表 Run 键失败")
	}
	defer procRegCloseKey.Call(hKey)

	if !enabled {
		_, _, _ = procRegDeleteValueW.Call(hKey, uintptr(unsafe.Pointer(valName)))
		return nil
	}

	exePath, err := os.Executable()
	if err != nil {
		return err
	}
	cmdVal := `"` + exePath + `" --installed`
	u16, err := syscall.UTF16FromString(cmdVal)
	if err != nil {
		return err
	}
	ret, _, _ = procRegSetValueExW.Call(
		hKey,
		uintptr(unsafe.Pointer(valName)),
		0,
		regSZ,
		uintptr(unsafe.Pointer(&u16[0])),
		uintptr(len(u16)*2),
	)
	if ret != 0 {
		return errors.New("写入开机自启注册表失败")
	}
	return nil
}

func applyTopmostToHWND(hwnd uintptr, pinned bool) {
	if hwnd == 0 {
		return
	}
	iconic, _, _ := procIsIconic.Call(hwnd)
	if iconic != 0 {
		_, _, _ = procShowWindow.Call(hwnd, swRestore)
	} else {
		_, _, _ = procShowWindow.Call(hwnd, swShow)
	}
	insertAfter := hwndNoTopmost
	if pinned {
		insertAfter = hwndTopmost
	}
	_, _, _ = procSetWindowPos.Call(hwnd, insertAfter, 0, 0, 0, 0, swpNoMove|swpNoSize|swpShowWindow)
	_, _, _ = procSetForegroundWindow.Call(hwnd)
}

func (b *windowsBridge) ApplyTopmost(pinned bool) error {
	hwnd := findAppWindowHWND()
	if hwnd != 0 {
		applyTopmostToHWND(hwnd, pinned)
	}
	return nil
}

func findBrowserBinary() string {
	localApp := os.Getenv("LOCALAPPDATA")
	candidates := []string{
		`C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe`,
		`C:\Program Files\Microsoft\Edge\Application\msedge.exe`,
		filepath.Join(localApp, `Microsoft\Edge\Application\msedge.exe`),
		`C:\Program Files\Google\Chrome\Application\chrome.exe`,
		`C:\Program Files (x86)\Google\Chrome\Application\chrome.exe`,
		filepath.Join(localApp, `Google\Chrome\Application\chrome.exe`),
	}
	for _, p := range candidates {
		if p != "" {
			if st, err := os.Stat(p); err == nil && !st.IsDir() {
				return p
			}
		}
	}
	if p, err := exec.LookPath("msedge.exe"); err == nil {
		return p
	}
	if p, err := exec.LookPath("chrome.exe"); err == nil {
		return p
	}
	return ""
}

func (b *windowsBridge) OpenExternalBrowser(url string) error {
	cmd := exec.Command("rundll32", "url.dll,FileProtocolHandler", url)
	cmd.SysProcAttr = &syscall.SysProcAttr{HideWindow: true}
	return cmd.Start()
}

func (b *windowsBridge) ShowOrLaunchWindow(url string, pinned bool) error {
	b.mu.Lock()
	b.currentURL = url
	b.mu.Unlock()

	if hwnd := findAppWindowHWND(); hwnd != 0 {
		applyTopmostToHWND(hwnd, pinned)
		return nil
	}

	b.mu.Lock()
	if b.launching {
		b.mu.Unlock()
		return nil
	}
	b.launching = true
	b.mu.Unlock()
	defer func() {
		b.mu.Lock()
		b.launching = false
		b.mu.Unlock()
	}()

	browser := findBrowserBinary()
	if browser != "" {
		profileDir := filepath.Join(os.TempDir(), "DualReplyWindowsProfile")
		args := []string{
			"--app=" + url,
			"--window-size=480,760",
			"--user-data-dir=" + profileDir,
			"--no-first-run",
			"--no-default-browser-check",
		}
		cmd := exec.Command(browser, args...)
		cmd.SysProcAttr = &syscall.SysProcAttr{HideWindow: true}
		if err := cmd.Start(); err == nil {
			for i := 0; i < 18; i++ {
				time.Sleep(180 * time.Millisecond)
				if hwnd := findAppWindowHWND(); hwnd != 0 {
					applyTopmostToHWND(hwnd, pinned)
					break
				}
			}
			return nil
		}
	}
	return b.OpenExternalBrowser(url)
}

func (b *windowsBridge) ReadClipboard() (string, error) {
	var opened bool
	for i := 0; i < 5; i++ {
		r, _, _ := procOpenClipboard.Call(0)
		if r != 0 {
			opened = true
			break
		}
		time.Sleep(15 * time.Millisecond)
	}
	if !opened {
		return "", errors.New("无法打开系统剪贴板（可能正被其他软件占用）")
	}
	defer procCloseClipboard.Call()

	hData, _, _ := procGetClipboardData.Call(cfUnicodeText)
	if hData == 0 {
		return "", nil
	}
	ptr, _, _ := procGlobalLock.Call(hData)
	if ptr == 0 {
		return "", nil
	}
	defer procGlobalUnlock.Call(hData)

	sizeBytes, _, _ := procGlobalSize.Call(hData)
	if sizeBytes < 2 || sizeBytes > 4<<20 {
		return "", nil
	}
	charLen, _, _ := procLstrlenW.Call(ptr)
	maxChars := sizeBytes / 2
	if charLen == 0 {
		return "", nil
	}
	if charLen > maxChars {
		charLen = maxChars
	}
	buf := make([]uint16, charLen)
	_, _, _ = procRtlMoveMemory.Call(uintptr(unsafe.Pointer(&buf[0])), ptr, charLen*2)
	return syscall.UTF16ToString(buf), nil
}

func (b *windowsBridge) WriteClipboard(text string) error {
	u16, err := syscall.UTF16FromString(text)
	if err != nil {
		return err
	}
	byteLen := uintptr(len(u16) * 2)

	hMem, _, _ := procGlobalAlloc.Call(gmemMoveable, byteLen)
	if hMem == 0 {
		return errors.New("分配剪贴板内存失败")
	}
	ptr, _, _ := procGlobalLock.Call(hMem)
	if ptr == 0 {
		_, _, _ = procGlobalFree.Call(hMem)
		return errors.New("锁定剪贴板内存失败")
	}
	_, _, _ = procRtlMoveMemory.Call(ptr, uintptr(unsafe.Pointer(&u16[0])), byteLen)
	_, _, _ = procGlobalUnlock.Call(hMem)

	var opened bool
	for i := 0; i < 5; i++ {
		r, _, _ := procOpenClipboard.Call(0)
		if r != 0 {
			opened = true
			break
		}
		time.Sleep(15 * time.Millisecond)
	}
	if !opened {
		_, _, _ = procGlobalFree.Call(hMem)
		return errors.New("无法打开系统剪贴板")
	}
	defer procCloseClipboard.Call()

	_, _, _ = procEmptyClipboard.Call()
	res, _, _ := procSetClipboardData.Call(cfUnicodeText, hMem)
	if res == 0 {
		_, _, _ = procGlobalFree.Call(hMem)
		return errors.New("写入系统剪贴板失败")
	}
	return nil
}
