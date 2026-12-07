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
	procEnumWindows                = user32.NewProc("EnumWindows")
	procIsWindowVisible            = user32.NewProc("IsWindowVisible")
	procGetWindowTextLengthW       = user32.NewProc("GetWindowTextLengthW")
	procGetWindowTextW             = user32.NewProc("GetWindowTextW")
	procShowWindow                 = user32.NewProc("ShowWindow")
	procIsIconic                   = user32.NewProc("IsIconic")
	procSetWindowPos               = user32.NewProc("SetWindowPos")
	procShellNotifyIconW           = shell32.NewProc("Shell_NotifyIconW")
)

const (
	errorAlreadyExists = 183

	cfUnicodeText = 13
	gmemMoveable  = 0x0002

	wmDestroy         = 0x0002
	wmClose           = 0x0010
	wmNull            = 0x0000
	wmCommand         = 0x0111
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
	nimDelete  = 0x00000002

	mfString    = 0x00000000
	mfChecked   = 0x00000008
	mfSeparator = 0x00000800

	tpmRightAlign  = 0x0008
	tpmBottomAlign = 0x0020
	tpmReturnCmd   = 0x0100

	swShow    = 5
	swRestore = 9

	swpNoSize     = 0x0001
	swpNoMove     = 0x0002
	swpShowWindow = 0x0040

	hwndTopmost   = ^uintptr(0) // (HWND)-1
	hwndNoTopmost = ^uintptr(1) // (HWND)-2
	idiApplication = 32512

	menuOpen       = 1001
	menuTogglePin  = 1002
	menuToggleClip = 1003
	menuExternal   = 1004
	menuExit       = 1005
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

var (
	globalBridgeMu sync.RWMutex
	globalBridge   *windowsBridge

	globalEnumMu     sync.Mutex
	globalFoundHWND  uintptr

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
		length, _, _ := procGetWindowTextLengthW.Call(hwnd)
		if length <= 0 || length > 512 {
			return 1
		}
		buf := make([]uint16, length+1)
		n, _, _ := procGetWindowTextW.Call(hwnd, uintptr(unsafe.Pointer(&buf[0])), uintptr(len(buf)))
		if n == 0 {
			return 1
		}
		title := syscall.UTF16ToString(buf[:n])
		if strings.Contains(title, appTitle) {
			globalFoundHWND = hwnd
			return 0
		}
		return 1
	})
)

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

type windowsBridge struct {
	store       *ConfigStore
	onEvent     func(kind string)
	mu          sync.Mutex
	hwnd        uintptr
	hIcon       uintptr
	customIcon  bool
	activeHK    string
	desiredHK   string
	currentURL  string
	launching   bool
}

func newPlatformBridge(store *ConfigStore, onEvent func(kind string)) PlatformBridge {
	b := &windowsBridge{
		store:     store,
		onEvent:   onEvent,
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
	// 16x16 32bpp BGRA + 1bpp AND mask，在浅/深色任务栏均保持清晰对比
	const w, h = 16, 16
	xorBits := make([]byte, w*h*4)
	andBits := make([]byte, (w/8)*h)
	for y := 0; y < h; y++ {
		for x := 0; x < w; x++ {
			idx := (y*w + x) * 4
			isBorder := x == 0 || y == 0 || x == w-1 || y == h-1
			isCenterBar := (x >= 4 && x <= 6 && y >= 4 && y <= 11) || (x >= 9 && x <= 11 && y >= 4 && y <= 11)
			if isCenterBar {
				// 白色「双」简笔竖条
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
				// #5C5CD6 in BGRA -> B=0xD6, G=0x5C, R=0x5C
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

func parseHotkeySpec(spec string) (uint32, uint32, bool) {
	switch strings.ToLower(strings.TrimSpace(spec)) {
	case "alt+q":
		return modAlt | modNoRepeat, 'Q', true
	case "ctrl+shift+r":
		return modControl | modShift | modNoRepeat, 'R', true
	case "alt+shift+d":
		return modAlt | modShift | modNoRepeat, 'D', true
	case "none":
		return 0, 0, false
	default:
		return modAlt | modNoRepeat, 'Q', true
	}
}

func (b *windowsBridge) registerHotkeyOnWindow(hwnd uintptr, spec string) string {
	_, _, _ = procUnregisterHotKey.Call(hwnd, hotkeyID)
	mods, vk, enabled := parseHotkeySpec(spec)
	if !enabled {
		b.mu.Lock()
		b.activeHK = "none"
		b.mu.Unlock()
		return "none"
	}
	ok, _, _ := procRegisterHotKey.Call(hwnd, hotkeyID, uintptr(mods), uintptr(vk))
	if ok != 0 {
		b.mu.Lock()
		b.activeHK = spec
		b.mu.Unlock()
		return spec
	}
	// 若默认 Alt+Q 被其它软件占用，自动退避到 Ctrl+Shift+R
	if strings.EqualFold(spec, "alt+q") {
		fMods, fVk, _ := parseHotkeySpec("ctrl+shift+r")
		ok2, _, _ := procRegisterHotKey.Call(hwnd, hotkeyID, uintptr(fMods), uintptr(fVk))
		if ok2 != 0 {
			b.mu.Lock()
			b.activeHK = "ctrl+shift+r"
			b.mu.Unlock()
			return "ctrl+shift+r"
		}
	}
	b.mu.Lock()
	b.activeHK = "none"
	b.mu.Unlock()
	return "none"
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
	utf16Copy(nid.szTip[:], "双版回信 Windows（Alt+Q 呼出）")
	_, _, _ = procShellNotifyIconW.Call(nimAdd, uintptr(unsafe.Pointer(&nid)))

	b.registerHotkeyOnWindow(hwnd, initial.Hotkey)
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

	hkLabel := b.ActiveHotkey()
	if hkLabel == "" || hkLabel == "none" {
		hkLabel = "未启用快捷键"
	} else {
		hkLabel = strings.ToUpper(hkLabel)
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
		if b.onEvent != nil {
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
		b.registerHotkeyOnWindow(hwnd, spec)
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

func (b *windowsBridge) UpdateHotkey(spec string) (string, error) {
	b.mu.Lock()
	b.desiredHK = spec
	hwnd := b.hwnd
	b.mu.Unlock()
	if hwnd != 0 {
		_, _, _ = procPostMessageW.Call(hwnd, wmAppUpdateHotkey, 0, 0)
		time.Sleep(40 * time.Millisecond)
	}
	return b.ActiveHotkey(), nil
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
