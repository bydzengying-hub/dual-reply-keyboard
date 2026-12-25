package main

import (
	"crypto/rand"
	_ "embed"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"
)

//go:embed web/app.html
var embeddedAppHTML string

const (
	appTitle       = "双版回信 Windows"
	preferredPort  = 17835
	appVersion     = "1.2.0"
	portMarkerName = "dualreply-win.port"
)

// PlatformBridge 抽象桌面系统能力：剪贴板读写、目标聊天窗捕获与直填、窗口置顶/唤起、快捷键注册、开机自启与退出。
type PlatformBridge interface {
	ReadClipboard() (string, error)
	WriteClipboard(text string) error
	CaptureTargetWindow() string
	TargetWindowTitle() string
	InsertIntoTarget(text string, replaceAll bool, hideAfter bool) (bool, string, error)
	GrabDraftFromTarget() (string, string, error)
	ShowOrLaunchWindow(url string, pinned bool) error
	OpenExternalBrowser(url string) error
	ApplyTopmost(pinned bool) error
	UpdateHotkey(spec string) (string, error)
	ActiveHotkey() string
	HotkeyWarning() string
	GetAutoStart() bool
	SetAutoStart(enabled bool) error
	Quit()
}

type sseEvent struct {
	Name string
	Data string
}

type AppServer struct {
	store     *ConfigStore
	bridge    PlatformBridge
	installed bool
	token     string
	port      int
	rawHTML   string
	mu        sync.Mutex
	clients   map[chan sseEvent]struct{}
	lastCopy  string
	quitOnce  sync.Once
	onQuit    func()
}

func randomToken() string {
	var b [16]byte
	if _, err := rand.Read(b[:]); err != nil {
		return fmt.Sprintf("%d", time.Now().UnixNano())
	}
	return hex.EncodeToString(b[:])
}

func NewAppServer(store *ConfigStore, bridge PlatformBridge, onQuit func()) *AppServer {
	return NewAppServerWithMode(store, bridge, false, onQuit)
}

func NewAppServerWithMode(store *ConfigStore, bridge PlatformBridge, installed bool, onQuit func()) *AppServer {
	return &AppServer{
		store:     store,
		bridge:    bridge,
		installed: installed,
		token:     randomToken(),
		rawHTML:   embeddedAppHTML,
		clients:   make(map[chan sseEvent]struct{}),
		onQuit:    onQuit,
	}
}

func (s *AppServer) Handler() http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("/", s.handleIndex)
	mux.HandleFunc("/api/info", s.handleInfo)
	mux.HandleFunc("/api/config", s.handleConfig)
	mux.HandleFunc("/api/hotkey", s.handleHotkey)
	mux.HandleFunc("/api/clipboard", s.handleClipboard)
	mux.HandleFunc("/api/insert", s.handleInsert)
	mux.HandleFunc("/api/grab-draft", s.handleGrabDraft)
	mux.HandleFunc("/api/autostart", s.handleAutoStart)
	mux.HandleFunc("/api/pin", s.handlePin)
	mux.HandleFunc("/api/proxy", s.handleProxy)
	mux.HandleFunc("/api/events", s.handleEvents)
	mux.HandleFunc("/api/show", s.handleShow)
	mux.HandleFunc("/api/quit", s.handleQuit)
	return mux
}

func (s *AppServer) URL() string {
	return fmt.Sprintf("http://127.0.0.1:%d/", s.port)
}

func isLoopbackHost(host string) bool {
	h := host
	if stripped, _, err := net.SplitHostPort(host); err == nil {
		h = stripped
	}
	h = strings.ToLower(strings.TrimSpace(h))
	return h == "127.0.0.1" || h == "localhost" || h == "::1" || h == ""
}

func (s *AppServer) checkToken(r *http.Request) bool {
	if s.token == "" {
		return true
	}
	if r.Header.Get("X-DualReply-Token") == s.token {
		return true
	}
	if r.URL.Query().Get("token") == s.token {
		return true
	}
	return false
}

func writeJSON(w http.ResponseWriter, code int, v any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(code)
	_ = json.NewEncoder(w).Encode(v)
}

func (s *AppServer) handleIndex(w http.ResponseWriter, r *http.Request) {
	if r.URL.Path != "/" {
		http.NotFound(w, r)
		return
	}
	if !isLoopbackHost(r.Host) {
		http.Error(w, "loopback access only", http.StatusForbidden)
		return
	}
	tokJSON, _ := json.Marshal(s.token)
	inject := fmt.Sprintf(
		"<script>window.__DUALREPLY_LOCAL__=true;window.__DUALREPLY_TOKEN__=%s;</script>\n</head>",
		string(tokJSON),
	)
	page := strings.Replace(s.rawHTML, "</head>", inject, 1)
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	w.Header().Set("Cache-Control", "no-store")
	_, _ = w.Write([]byte(page))
}

func (s *AppServer) handleInfo(w http.ResponseWriter, r *http.Request) {
	cfg := s.store.Get()
	activeHK := cfg.Hotkey
	targetTitle := ""
	autoStart := false
	hkWarn := ""
	if s.bridge != nil {
		if cur := s.bridge.ActiveHotkey(); cur != "" {
			activeHK = cur
		}
		targetTitle = s.bridge.TargetWindowTitle()
		hkWarn = s.bridge.HotkeyWarning()
		if s.installed {
			autoStart = s.bridge.GetAutoStart()
		}
	}
	mode := "exe"
	if s.installed {
		mode = "installed"
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"mode":             mode,
		"installed":        s.installed,
		"version":          appVersion,
		"hotkey":           activeHK,
		"hotkeyWarning":    hkWarn,
		"pinned":           cfg.AlwaysOnTop,
		"directInsertMode": cfg.DirectInsertMode,
		"targetWindow":     targetTitle,
		"autoStart":        autoStart,
		"port":             s.port,
	})
}

func (s *AppServer) handleHotkey(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
		return
	}
	if !s.checkToken(r) {
		http.Error(w, "forbidden", http.StatusForbidden)
		return
	}
	var payload struct {
		Hotkey string `json:"hotkey"`
	}
	if err := json.NewDecoder(r.Body).Decode(&payload); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"ok": false, "error": "请求格式无效"})
		return
	}
	parsed, err := ParseHotkey(payload.Hotkey)
	if err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"ok": false, "error": err.Error()})
		return
	}
	actual := parsed.Canonical
	if s.bridge != nil {
		var uerr error
		actual, uerr = s.bridge.UpdateHotkey(parsed.Canonical)
		if uerr != nil {
			writeJSON(w, http.StatusConflict, map[string]any{
				"ok":           false,
				"error":        uerr.Error(),
				"activeHotkey": actual,
				"label":        FormatHotkeyLabel(actual),
			})
			return
		}
	}
	cfg := s.store.Get()
	cfg.Hotkey = actual
	_, _ = s.store.Save(cfg)
	writeJSON(w, http.StatusOK, map[string]any{
		"ok":     true,
		"hotkey": actual,
		"label":  FormatHotkeyLabel(actual),
	})
}

func (s *AppServer) handleConfig(w http.ResponseWriter, r *http.Request) {
	if !s.checkToken(r) {
		http.Error(w, "forbidden", http.StatusForbidden)
		return
	}
	switch r.Method {
	case http.MethodGet:
		writeJSON(w, http.StatusOK, s.store.Get())
	case http.MethodPost:
		prev := s.store.Get()
		next := DefaultConfigForMode(s.installed)
		if err := json.NewDecoder(r.Body).Decode(&next); err != nil {
			http.Error(w, "invalid json: "+err.Error(), http.StatusBadRequest)
			return
		}
		if _, perr := ParseHotkey(next.Hotkey); perr != nil {
			writeJSON(w, http.StatusBadRequest, map[string]any{
				"error":  perr.Error(),
				"config": prev,
			})
			return
		}
		saved, err := s.store.Save(next)
		if err != nil {
			http.Error(w, "save failed: "+err.Error(), http.StatusInternalServerError)
			return
		}
		if s.bridge != nil {
			_ = s.bridge.ApplyTopmost(saved.AlwaysOnTop)
			if saved.Hotkey != prev.Hotkey {
				actualHK, uerr := s.bridge.UpdateHotkey(saved.Hotkey)
				if uerr != nil {
					saved.Hotkey = actualHK
					saved, _ = s.store.Save(saved)
					writeJSON(w, http.StatusConflict, map[string]any{
						"error":  uerr.Error(),
						"config": saved,
					})
					return
				}
				if actualHK != "" && actualHK != saved.Hotkey {
					saved.Hotkey = actualHK
					saved, _ = s.store.Save(saved)
				}
			}
		}
		writeJSON(w, http.StatusOK, saved)
	default:
		http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
	}
}

func (s *AppServer) handleClipboard(w http.ResponseWriter, r *http.Request) {
	if !s.checkToken(r) {
		http.Error(w, "forbidden", http.StatusForbidden)
		return
	}
	if s.bridge == nil {
		http.Error(w, "clipboard unavailable", http.StatusServiceUnavailable)
		return
	}
	switch r.Method {
	case http.MethodGet:
		txt, err := s.bridge.ReadClipboard()
		if err != nil {
			http.Error(w, err.Error(), http.StatusInternalServerError)
			return
		}
		writeJSON(w, http.StatusOK, map[string]string{"text": txt})
	case http.MethodPost:
		var payload struct {
			Text string `json:"text"`
		}
		if err := json.NewDecoder(r.Body).Decode(&payload); err != nil {
			http.Error(w, "invalid json", http.StatusBadRequest)
			return
		}
		s.mu.Lock()
		s.lastCopy = strings.TrimSpace(payload.Text)
		s.mu.Unlock()
		if err := s.bridge.WriteClipboard(payload.Text); err != nil {
			http.Error(w, err.Error(), http.StatusInternalServerError)
			return
		}
		writeJSON(w, http.StatusOK, map[string]bool{"ok": true})
	default:
		http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
	}
}

func (s *AppServer) handleInsert(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
		return
	}
	if !s.checkToken(r) {
		http.Error(w, "forbidden", http.StatusForbidden)
		return
	}
	if s.bridge == nil {
		http.Error(w, "bridge unavailable", http.StatusServiceUnavailable)
		return
	}
	var payload struct {
		Text       string `json:"text"`
		ReplaceAll bool   `json:"replaceAll"`
	}
	if err := json.NewDecoder(r.Body).Decode(&payload); err != nil {
		http.Error(w, "invalid json", http.StatusBadRequest)
		return
	}
	clean := strings.TrimSpace(payload.Text)
	if clean == "" {
		http.Error(w, "empty text", http.StatusBadRequest)
		return
	}

	// 记录刚复制的正文，防止剪贴板监听重新拿它当对方消息触发
	s.mu.Lock()
	s.lastCopy = clean
	s.mu.Unlock()

	cfg := s.store.Get()
	inserted, targetTitle, err := s.bridge.InsertIntoTarget(payload.Text, payload.ReplaceAll, cfg.HideAfterInsert)
	if err != nil {
		http.Error(w, err.Error(), http.StatusInternalServerError)
		return
	}
	msg := "已复制到剪贴板，请切回聊天框 Ctrl+V 粘贴"
	if inserted {
		if targetTitle != "" {
			msg = fmt.Sprintf("已填入「%s」，请核对后手动按发送", targetTitle)
		} else {
			msg = "已填入上一聊天窗口，请核对后手动按发送"
		}
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"ok":           true,
		"inserted":     inserted,
		"targetWindow": targetTitle,
		"message":      msg,
	})
}

func (s *AppServer) handleGrabDraft(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
		return
	}
	if !s.checkToken(r) {
		http.Error(w, "forbidden", http.StatusForbidden)
		return
	}
	if s.bridge == nil {
		http.Error(w, "bridge unavailable", http.StatusServiceUnavailable)
		return
	}
	draft, targetTitle, err := s.bridge.GrabDraftFromTarget()
	if err != nil {
		http.Error(w, err.Error(), http.StatusBadRequest)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"ok":           true,
		"draft":        draft,
		"targetWindow": targetTitle,
	})
}

func (s *AppServer) handleAutoStart(w http.ResponseWriter, r *http.Request) {
	if !s.checkToken(r) {
		http.Error(w, "forbidden", http.StatusForbidden)
		return
	}
	if !s.installed || s.bridge == nil {
		http.Error(w, "autostart is only available in installed mode", http.StatusBadRequest)
		return
	}
	switch r.Method {
	case http.MethodGet:
		writeJSON(w, http.StatusOK, map[string]bool{"enabled": s.bridge.GetAutoStart()})
	case http.MethodPost:
		var payload struct {
			Enabled bool `json:"enabled"`
		}
		if err := json.NewDecoder(r.Body).Decode(&payload); err != nil {
			http.Error(w, "invalid json", http.StatusBadRequest)
			return
		}
		if err := s.bridge.SetAutoStart(payload.Enabled); err != nil {
			http.Error(w, err.Error(), http.StatusInternalServerError)
			return
		}
		writeJSON(w, http.StatusOK, map[string]bool{"enabled": s.bridge.GetAutoStart()})
	default:
		http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
	}
}

func (s *AppServer) handlePin(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
		return
	}
	if !s.checkToken(r) {
		http.Error(w, "forbidden", http.StatusForbidden)
		return
	}
	var payload struct {
		Pinned bool `json:"pinned"`
	}
	if err := json.NewDecoder(r.Body).Decode(&payload); err != nil {
		http.Error(w, "invalid json", http.StatusBadRequest)
		return
	}
	cfg := s.store.Get()
	cfg.AlwaysOnTop = payload.Pinned
	saved, err := s.store.Save(cfg)
	if err != nil {
		http.Error(w, err.Error(), http.StatusInternalServerError)
		return
	}
	if s.bridge != nil {
		_ = s.bridge.ApplyTopmost(saved.AlwaysOnTop)
	}
	b, _ := json.Marshal(map[string]bool{"pinned": saved.AlwaysOnTop})
	s.Broadcast("pin", string(b))
	writeJSON(w, http.StatusOK, map[string]bool{"pinned": saved.AlwaysOnTop})
}

func (s *AppServer) handleShow(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
		return
	}
	if !isLoopbackHost(r.Host) {
		http.Error(w, "forbidden", http.StatusForbidden)
		return
	}
	s.TriggerHotkeyShow()
	writeJSON(w, http.StatusOK, map[string]bool{"ok": true})
}

func (s *AppServer) handleQuit(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
		return
	}
	if !s.checkToken(r) {
		http.Error(w, "forbidden", http.StatusForbidden)
		return
	}
	writeJSON(w, http.StatusOK, map[string]bool{"ok": true})
	s.quitOnce.Do(func() {
		go func() {
			time.Sleep(80 * time.Millisecond)
			if s.bridge != nil {
				s.bridge.Quit()
			}
			time.Sleep(250 * time.Millisecond)
			if s.onQuit != nil {
				s.onQuit()
			}
		}()
	})
}

func (s *AppServer) Broadcast(eventName, data string) {
	s.mu.Lock()
	defer s.mu.Unlock()
	ev := sseEvent{Name: eventName, Data: data}
	for ch := range s.clients {
		select {
		case ch <- ev:
		default:
		}
	}
}

func (s *AppServer) handleEvents(w http.ResponseWriter, r *http.Request) {
	if !s.checkToken(r) {
		http.Error(w, "forbidden", http.StatusForbidden)
		return
	}
	flusher, ok := w.(http.Flusher)
	if !ok {
		http.Error(w, "streaming unsupported", http.StatusInternalServerError)
		return
	}
	w.Header().Set("Content-Type", "text/event-stream; charset=utf-8")
	w.Header().Set("Cache-Control", "no-cache")
	w.Header().Set("Connection", "keep-alive")

	ch := make(chan sseEvent, 16)
	s.mu.Lock()
	s.clients[ch] = struct{}{}
	s.mu.Unlock()
	defer func() {
		s.mu.Lock()
		delete(s.clients, ch)
		s.mu.Unlock()
	}()

	_, _ = fmt.Fprintf(w, ": connected\n\n")
	flusher.Flush()

	ticker := time.NewTicker(25 * time.Second)
	defer ticker.Stop()

	for {
		select {
		case <-r.Context().Done():
			return
		case <-ticker.C:
			_, _ = fmt.Fprintf(w, ": ping\n\n")
			flusher.Flush()
		case ev := <-ch:
			_, _ = fmt.Fprintf(w, "event: %s\ndata: %s\n\n", ev.Name, ev.Data)
			flusher.Flush()
		}
	}
}

func (s *AppServer) TriggerHotkeyShow() {
	cfg := s.store.Get()
	clip := ""
	targetTitle := ""
	if s.bridge != nil {
		// 先于弹窗切前台捕获当前聊天窗口句柄，再呼出双版回信小窗
		targetTitle = s.bridge.CaptureTargetWindow()
		_ = s.bridge.ShowOrLaunchWindow(s.URL(), cfg.AlwaysOnTop)
		if txt, err := s.bridge.ReadClipboard(); err == nil {
			clip = strings.TrimSpace(txt)
		}
	}
	s.mu.Lock()
	last := s.lastCopy
	s.mu.Unlock()
	if clip != "" && clip == last {
		clip = ""
	}
	b, _ := json.Marshal(map[string]string{
		"clipboard":    clip,
		"targetWindow": targetTitle,
	})
	s.Broadcast("hotkey", string(b))
}

func (s *AppServer) TriggerClipboardChange() {
	cfg := s.store.Get()
	if !cfg.AutoWatchClipboard || s.bridge == nil {
		return
	}
	txt, err := s.bridge.ReadClipboard()
	if err != nil {
		return
	}
	clean := strings.TrimSpace(txt)
	if clean == "" {
		return
	}
	s.mu.Lock()
	last := s.lastCopy
	s.mu.Unlock()
	if clean == last {
		return
	}
	b, _ := json.Marshal(map[string]string{"clipboard": clean})
	s.Broadcast("clipboard", string(b))
}

func listenLocalServer() (net.Listener, int, error) {
	ln, err := net.Listen("tcp", fmt.Sprintf("127.0.0.1:%d", preferredPort))
	if err == nil {
		return ln, preferredPort, nil
	}
	ln, err = net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		return nil, 0, err
	}
	addr := ln.Addr().(*net.TCPAddr)
	return ln, addr.Port, nil
}

func exeDirectory() string {
	exe, err := os.Executable()
	if err != nil {
		return "."
	}
	return filepath.Dir(exe)
}

func isInstalledMode() bool {
	for _, arg := range os.Args[1:] {
		if strings.EqualFold(strings.TrimSpace(arg), "--installed") {
			return true
		}
	}
	_, err := os.Stat(filepath.Join(exeDirectory(), ".installed"))
	return err == nil
}

func notifyExistingInstance() bool {
	markerPath := filepath.Join(os.TempDir(), portMarkerName)
	portStr := ""
	if raw, err := os.ReadFile(markerPath); err == nil {
		portStr = strings.TrimSpace(string(raw))
	}
	if portStr == "" {
		portStr = fmt.Sprintf("%d", preferredPort)
	}
	client := &http.Client{Timeout: 1200 * time.Millisecond}
	resp, err := client.Post("http://127.0.0.1:"+portStr+"/api/show", "application/json", strings.NewReader("{}"))
	if err != nil {
		return false
	}
	_ = resp.Body.Close()
	return resp.StatusCode == http.StatusOK
}

func main() {
	releaseLock, alreadyRunning := acquireSingleInstance()
	if alreadyRunning {
		_ = notifyExistingInstance()
		return
	}
	defer releaseLock()

	installed := isInstalledMode()
	cfgPath := ResolveConfigPath(installed)
	store := NewConfigStoreWithMode(cfgPath, installed)

	ln, port, err := listenLocalServer()
	if err != nil {
		return
	}
	markerPath := filepath.Join(os.TempDir(), portMarkerName)
	_ = os.WriteFile(markerPath, []byte(fmt.Sprintf("%d", port)), 0o600)
	defer os.Remove(markerPath)

	var srv *AppServer
	bridge := newPlatformBridge(store, installed, func(eventKind string) {
		if srv == nil {
			return
		}
		switch eventKind {
		case "hotkey", "open":
			srv.TriggerHotkeyShow()
		case "clipboard":
			srv.TriggerClipboardChange()
		case "toggle_pin":
			cfg := store.Get()
			cfg.AlwaysOnTop = !cfg.AlwaysOnTop
			saved, err := store.Save(cfg)
			if err == nil {
				_ = srv.bridge.ApplyTopmost(saved.AlwaysOnTop)
				b, _ := json.Marshal(map[string]bool{"pinned": saved.AlwaysOnTop})
				srv.Broadcast("pin", string(b))
			}
		case "toggle_watch":
			cfg := store.Get()
			cfg.AutoWatchClipboard = !cfg.AutoWatchClipboard
			_, _ = store.Save(cfg)
		case "toggle_autostart":
			if installed && srv.bridge != nil {
				_ = srv.bridge.SetAutoStart(!srv.bridge.GetAutoStart())
			}
		}
	})

	srv = NewAppServerWithMode(store, bridge, installed, func() {
		os.Exit(0)
	})
	srv.port = port

	httpSrv := &http.Server{
		Handler:           srv.Handler(),
		ReadHeaderTimeout: 15 * time.Second,
	}
	go func() {
		_ = httpSrv.Serve(ln)
	}()

	go func() {
		time.Sleep(180 * time.Millisecond)
		_ = bridge.CaptureTargetWindow()
		_ = bridge.ShowOrLaunchWindow(srv.URL(), store.Get().AlwaysOnTop)
	}()

	runPlatformLoop(bridge, store.Get())
}
