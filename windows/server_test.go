package main

import (
	"bufio"
	"bytes"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"testing"
	"time"
)

type testBridge struct {
	mu           sync.Mutex
	clip         string
	draft        string
	pinned       bool
	activeHK     string
	conflictHK   string
	hkWarn       string
	targetTitle  string
	autoStart    bool
	installed    bool
	lastInserted string
	lastReplace  bool
	lastHide     bool
	shown        int
	quitCnt      int
}

func (t *testBridge) ReadClipboard() (string, error) {
	t.mu.Lock()
	defer t.mu.Unlock()
	return t.clip, nil
}

func (t *testBridge) WriteClipboard(text string) error {
	t.mu.Lock()
	defer t.mu.Unlock()
	t.clip = text
	return nil
}

func (t *testBridge) CaptureTargetWindow() string {
	t.mu.Lock()
	defer t.mu.Unlock()
	return t.targetTitle
}

func (t *testBridge) TargetWindowTitle() string {
	t.mu.Lock()
	defer t.mu.Unlock()
	return t.targetTitle
}

func (t *testBridge) InsertIntoTarget(text string, replaceAll bool, hideAfter bool) (bool, string, error) {
	t.mu.Lock()
	t.clip = text
	t.lastInserted = text
	t.lastReplace = replaceAll
	t.lastHide = hideAfter
	title := t.targetTitle
	t.mu.Unlock()
	return title != "", title, nil
}

func (t *testBridge) GrabDraftFromTarget() (string, string, error) {
	t.mu.Lock()
	defer t.mu.Unlock()
	return t.draft, t.targetTitle, nil
}

func (t *testBridge) ShowOrLaunchWindow(url string, pinned bool) error {
	t.mu.Lock()
	t.shown++
	t.pinned = pinned
	t.mu.Unlock()
	return nil
}

func (t *testBridge) OpenExternalBrowser(url string) error { return nil }

func (t *testBridge) ApplyTopmost(pinned bool) error {
	t.mu.Lock()
	t.pinned = pinned
	t.mu.Unlock()
	return nil
}

func (t *testBridge) UpdateHotkey(spec string) (string, error) {
	parsed, err := ParseHotkey(spec)
	if err != nil {
		return t.ActiveHotkey(), err
	}
	t.mu.Lock()
	defer t.mu.Unlock()
	if t.conflictHK != "" && parsed.Canonical == t.conflictHK {
		return t.activeHK, fmt.Errorf("快捷键「%s」已被其他软件占用", FormatHotkeyLabel(parsed.Canonical))
	}
	t.activeHK = parsed.Canonical
	return parsed.Canonical, nil
}

func (t *testBridge) ActiveHotkey() string {
	t.mu.Lock()
	defer t.mu.Unlock()
	return t.activeHK
}

func (t *testBridge) HotkeyWarning() string {
	t.mu.Lock()
	defer t.mu.Unlock()
	return t.hkWarn
}

func (t *testBridge) GetAutoStart() bool {
	t.mu.Lock()
	defer t.mu.Unlock()
	return t.installed && t.autoStart
}

func (t *testBridge) SetAutoStart(enabled bool) error {
	t.mu.Lock()
	defer t.mu.Unlock()
	t.autoStart = enabled
	return nil
}

func (t *testBridge) Quit() {
	t.mu.Lock()
	t.quitCnt++
	t.mu.Unlock()
}

func newTestEnv(t *testing.T) (*AppServer, *testBridge, *ConfigStore) {
	t.Helper()
	cfgPath := filepath.Join(t.TempDir(), "dualreply-config.json")
	store := NewConfigStoreWithMode(cfgPath, false)
	bridge := &testBridge{activeHK: "alt+q", pinned: true, targetTitle: "WhatsApp"}
	srv := NewAppServerWithMode(store, bridge, false, nil)
	srv.port = 17835
	return srv, bridge, store
}

func TestConfigStoreDefaultsSaveReloadAndMerge(t *testing.T) {
	dir := t.TempDir()
	path := filepath.Join(dir, "dualreply-config.json")

	s1 := NewConfigStore(path)
	def := s1.Get()
	if def.GenModel != "gemini-3.5-flash-lite" || def.Hotkey != "alt+q" || !def.AlwaysOnTop || !def.FastMode || !def.EnableHumorReply || def.ShortcutHumor != "alt+3" || def.HumorGuidance != DefaultHumorGuidance {
		t.Fatalf("unexpected defaults: %+v", def)
	}

	def.GenKey = "sk-test-1234"
	def.HTTPProxy = "http://127.0.0.1:7890"
	def.AutoWatchClipboard = true
	def.EnableHumorReply = false
	def.HumorGuidance = "轻松但克制"
	def.ShortcutHumor = "f8"
	if _, err := s1.Save(def); err != nil {
		t.Fatalf("save config: %v", err)
	}

	s2 := NewConfigStore(path)
	loaded := s2.Get()
	if loaded.GenKey != "sk-test-1234" || loaded.HTTPProxy != "http://127.0.0.1:7890" || !loaded.AutoWatchClipboard || loaded.EnableHumorReply || loaded.HumorGuidance != "轻松但克制" || loaded.ShortcutHumor != "f8" {
		t.Fatalf("reload mismatch: %+v", loaded)
	}

	// 验证不完整的 Android JSON 仍合并默认 Windows 字段（EnableHumorReply 默认保持 true）
	partial := `{"genKind":"anthropic","genBase":"https://api.anthropic.com","genModel":"claude-3-5-haiku-latest"}`
	if err := writeTestFile(path, partial); err != nil {
		t.Fatal(err)
	}
	s3 := NewConfigStore(path)
	merged := s3.Get()
	if merged.GenKind != "anthropic" || !merged.FastMode || !merged.AlwaysOnTop || merged.Hotkey != "alt+q" || !merged.EnableHumorReply || merged.ShortcutHumor != "alt+3" || merged.HumorGuidance != DefaultHumorGuidance {
		t.Fatalf("partial merge failed: %+v", merged)
	}
}

func TestIndexAndInfoEndpoints(t *testing.T) {
	srv, _, _ := newTestEnv(t)
	h := srv.Handler()

	req := httptest.NewRequest(http.MethodGet, "http://127.0.0.1:17835/", nil)
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("GET / status = %d", rec.Code)
	}
	body := rec.Body.String()
	if !strings.Contains(body, "window.__DUALREPLY_LOCAL__=true") || !strings.Contains(body, srv.token) {
		t.Fatalf("expected injected runtime variables in index html")
	}

	// 非环回 Host 应拒绝
	badHostReq := httptest.NewRequest(http.MethodGet, "http://evil.example.com/", nil)
	badHostRec := httptest.NewRecorder()
	h.ServeHTTP(badHostRec, badHostReq)
	if badHostRec.Code != http.StatusForbidden {
		t.Fatalf("expected 403 for non-loopback host, got %d", badHostRec.Code)
	}

	infoReq := httptest.NewRequest(http.MethodGet, "http://127.0.0.1:17835/api/info", nil)
	infoRec := httptest.NewRecorder()
	h.ServeHTTP(infoRec, infoReq)
	if infoRec.Code != http.StatusOK {
		t.Fatalf("GET /api/info status = %d", infoRec.Code)
	}
	var info map[string]any
	if err := json.Unmarshal(infoRec.Body.Bytes(), &info); err != nil {
		t.Fatal(err)
	}
	if info["mode"] != "exe" || info["hotkey"] != "alt+q" {
		t.Fatalf("unexpected info: %+v", info)
	}
}

func TestTokenProtectionAndValidation(t *testing.T) {
	srv, _, _ := newTestEnv(t)
	h := srv.Handler()

	// 无 token 被拒 403
	for _, tc := range []struct {
		path string
		body string
	}{
		{"/api/config", `{"genKey":"abc"}`},
		{"/api/proxy", `{"url":"https://example.com","body":{}}`},
		{"/api/clipboard", `{"text":"hi"}`},
		{"/api/pin", `{"pinned":false}`},
	} {
		req := httptest.NewRequest(http.MethodPost, tc.path, strings.NewReader(tc.body))
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, req)
		if rec.Code != http.StatusForbidden {
			t.Fatalf("POST %s without token expected 403, got %d", tc.path, rec.Code)
		}
	}

	// 错误 scheme 应返回 400
	badURLReq := httptest.NewRequest(http.MethodPost, "/api/proxy", strings.NewReader(`{"url":"file:///C:/Windows/win.ini","body":{}}`))
	badURLReq.Header.Set("X-DualReply-Token", srv.token)
	badURLRec := httptest.NewRecorder()
	h.ServeHTTP(badURLRec, badURLReq)
	if badURLRec.Code != http.StatusBadRequest {
		t.Fatalf("invalid url scheme expected 400, got %d", badURLRec.Code)
	}
}

func TestProxySSEStreamingAndJSONAndErrors(t *testing.T) {
	srv, _, _ := newTestEnv(t)
	h := srv.Handler()

	// 1) SSE 流式透传测试
	sseUpstream := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("Authorization") != "Bearer secret-key" {
			http.Error(w, "unauthorized", http.StatusUnauthorized)
			return
		}
		w.Header().Set("Content-Type", "text/event-stream")
		flusher, _ := w.(http.Flusher)
		chunks := []string{
			`data: {"choices":[{"delta":{"content":"===BRIEF===\nOk!"}}]}`,
			`data: {"choices":[{"delta":{"content":"\n===FULL===\nSure, sounds good."}}]}`,
			`data: [DONE]`,
		}
		for _, c := range chunks {
			_, _ = fmt.Fprintf(w, "%s\n\n", c)
			if flusher != nil {
				flusher.Flush()
			}
		}
	}))
	defer sseUpstream.Close()

	ts := httptest.NewServer(h)
	defer ts.Close()

	payload, _ := json.Marshal(ProxyRequest{
		URL:     sseUpstream.URL + "/chat/completions",
		Headers: map[string]string{"Authorization": "Bearer secret-key"},
		Body:    json.RawMessage(`{"model":"gpt-4o-mini","stream":true}`),
		Stream:  true,
	})
	req, _ := http.NewRequest(http.MethodPost, ts.URL+"/api/proxy", bytes.NewReader(payload))
	req.Header.Set("X-DualReply-Token", srv.token)
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK || !strings.Contains(resp.Header.Get("Content-Type"), "text/event-stream") {
		t.Fatalf("unexpected proxy SSE response: %d %s", resp.StatusCode, resp.Header.Get("Content-Type"))
	}
	rawBytes, _ := io.ReadAll(resp.Body)
	if !strings.Contains(string(rawBytes), "===BRIEF===") || !strings.Contains(string(rawBytes), "[DONE]") {
		t.Fatalf("unexpected SSE body: %s", string(rawBytes))
	}

	// 2) 非流式 JSON 与上游 429 透传测试
	errUpstream := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		w.WriteHeader(http.StatusTooManyRequests)
		_, _ = w.Write([]byte(`{"error":"rate_limited"}`))
	}))
	defer errUpstream.Close()

	errPayload, _ := json.Marshal(ProxyRequest{
		URL:     errUpstream.URL,
		Headers: map[string]string{},
		Body:    json.RawMessage(`{}`),
		Stream:  false,
	})
	errReq, _ := http.NewRequest(http.MethodPost, ts.URL+"/api/proxy", bytes.NewReader(errPayload))
	errReq.Header.Set("X-DualReply-Token", srv.token)
	errResp, err := http.DefaultClient.Do(errReq)
	if err != nil {
		t.Fatal(err)
	}
	defer errResp.Body.Close()
	errBody, _ := io.ReadAll(errResp.Body)
	if errResp.StatusCode != http.StatusTooManyRequests || !strings.Contains(string(errBody), "rate_limited") {
		t.Fatalf("expected 429 passthrough, got %d %s", errResp.StatusCode, string(errBody))
	}
}

func TestProxyCustomCorporateHTTPProxy(t *testing.T) {
	srv, _, store := newTestEnv(t)

	var seenViaProxy bool
	proxyMock := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		seenViaProxy = true
		w.Header().Set("Content-Type", "application/json")
		w.WriteHeader(http.StatusOK)
		_, _ = w.Write([]byte(`{"choices":[{"message":{"content":"via-corp-proxy"}}]}`))
	}))
	defer proxyMock.Close()

	cfg := store.Get()
	cfg.HTTPProxy = proxyMock.URL
	if _, err := store.Save(cfg); err != nil {
		t.Fatal(err)
	}

	payload, _ := json.Marshal(ProxyRequest{
		URL:     "http://api.mock.local/v1/chat/completions",
		Headers: map[string]string{"Authorization": "Bearer k"},
		Body:    json.RawMessage(`{"model":"test"}`),
		Stream:  false,
	})
	req := httptest.NewRequest(http.MethodPost, "/api/proxy", bytes.NewReader(payload))
	req.Header.Set("X-DualReply-Token", srv.token)
	rec := httptest.NewRecorder()
	srv.Handler().ServeHTTP(rec, req)

	if rec.Code != http.StatusOK || !seenViaProxy || !strings.Contains(rec.Body.String(), "via-corp-proxy") {
		t.Fatalf("expected custom HTTP proxy routing, code=%d seen=%v body=%s", rec.Code, seenViaProxy, rec.Body.String())
	}
}

func TestClipboardDedupAndSSEHotkeyBroadcast(t *testing.T) {
	srv, bridge, _ := newTestEnv(t)
	h := srv.Handler()
	ts := httptest.NewServer(h)
	defer ts.Close()

	// 连接 /api/events SSE 流
	evResp, err := http.Get(ts.URL + "/api/events?token=" + srv.token)
	if err != nil {
		t.Fatal(err)
	}
	defer evResp.Body.Close()

	reader := bufio.NewReader(evResp.Body)
	firstLine, err := reader.ReadString('\n')
	if err != nil || !strings.Contains(firstLine, ": connected") {
		t.Fatalf("expected SSE connected line, got %q err=%v", firstLine, err)
	}

	// 1) 通过 POST /api/clipboard 写入本工具生成的回复 -> lastCopy 应记录该文本
	clipReq, _ := http.NewRequest(http.MethodPost, ts.URL+"/api/clipboard", strings.NewReader(`{"text":"我生成的回复"}`))
	clipReq.Header.Set("X-DualReply-Token", srv.token)
	cResp, err := http.DefaultClient.Do(clipReq)
	if err != nil || cResp.StatusCode != http.StatusOK {
		t.Fatalf("POST /api/clipboard failed: %v", err)
	}
	_ = cResp.Body.Close()

	// 2) 当剪贴板仍是刚才自己写入的内容时，触发 TriggerHotkeyShow，下发 clipboard 应为空避免循环触发
	srv.TriggerHotkeyShow()
	ev1 := readNextSSEEvent(t, reader)
	if ev1.Name != "hotkey" || !strings.Contains(ev1.Data, `"clipboard":""`) {
		t.Fatalf("expected empty clipboard on self-copy dedup, got %+v", ev1)
	}

	// 3) 模拟用户在聊天框复制了对方新消息 -> TriggerHotkeyShow 应携带新文本与目标窗口
	_ = bridge.WriteClipboard("Szia! Holnap jó?")
	srv.TriggerHotkeyShow()
	ev2 := readNextSSEEvent(t, reader)
	if ev2.Name != "hotkey" || !strings.Contains(ev2.Data, "Szia! Holnap jó?") || !strings.Contains(ev2.Data, `"targetWindow":"WhatsApp"`) {
		t.Fatalf("expected incoming clipboard text and targetWindow in hotkey SSE, got %+v", ev2)
	}
}

func TestInstalledModeInsertGrabDraftAndAutoStart(t *testing.T) {
	cfgPath := filepath.Join(t.TempDir(), "dualreply-config.json")
	instStore := NewConfigStoreWithMode(cfgPath, true)
	if !instStore.Get().DirectInsertMode {
		t.Fatalf("installed mode should default DirectInsertMode to true")
	}
	portStore := NewConfigStoreWithMode(filepath.Join(t.TempDir(), "p.json"), false)
	if portStore.Get().DirectInsertMode {
		t.Fatalf("portable mode should default DirectInsertMode to false")
	}

	bridge := &testBridge{
		activeHK:    "alt+q",
		pinned:      true,
		targetTitle: "微信",
		draft:       "周五下午三点",
		installed:   true,
	}
	srv := NewAppServerWithMode(instStore, bridge, true, nil)
	srv.port = 17835
	h := srv.Handler()

	// 1) /api/info 验证 v1.1.0 与 installed 字段
	infoReq := httptest.NewRequest(http.MethodGet, "/api/info", nil)
	infoRec := httptest.NewRecorder()
	h.ServeHTTP(infoRec, infoReq)
	var info map[string]any
	if err := json.Unmarshal(infoRec.Body.Bytes(), &info); err != nil {
		t.Fatal(err)
	}
	if info["version"] != "1.2.0" || info["mode"] != "installed" || info["installed"] != true || info["directInsertMode"] != true || info["targetWindow"] != "微信" {
		t.Fatalf("unexpected v1.2.0 installed info: %+v", info)
	}

	// 2) /api/grab-draft 抓草稿
	grabReq := httptest.NewRequest(http.MethodPost, "/api/grab-draft", strings.NewReader("{}"))
	grabReq.Header.Set("X-DualReply-Token", srv.token)
	grabRec := httptest.NewRecorder()
	h.ServeHTTP(grabRec, grabReq)
	if grabRec.Code != http.StatusOK || !strings.Contains(grabRec.Body.String(), "周五下午三点") {
		t.Fatalf("grab-draft failed: %d %s", grabRec.Code, grabRec.Body.String())
	}

	// 3) /api/insert 直接填入目标窗并记录 lastCopy 防重触发
	insReq := httptest.NewRequest(http.MethodPost, "/api/insert", strings.NewReader(`{"text":"周五下午三点方便通话吗？","replaceAll":true}`))
	insReq.Header.Set("X-DualReply-Token", srv.token)
	insRec := httptest.NewRecorder()
	h.ServeHTTP(insRec, insReq)
	if insRec.Code != http.StatusOK || !strings.Contains(insRec.Body.String(), `"inserted":true`) || !bridge.lastReplace || bridge.lastInserted != "周五下午三点方便通话吗？" {
		t.Fatalf("insert failed: %d %s", insRec.Code, insRec.Body.String())
	}
	srv.mu.Lock()
	lc := srv.lastCopy
	srv.mu.Unlock()
	if lc != "周五下午三点方便通话吗？" {
		t.Fatalf("expected lastCopy recorded, got %q", lc)
	}

	// 4) /api/autostart 仅安装模式允许，便携模式拒绝
	autoReq := httptest.NewRequest(http.MethodPost, "/api/autostart", strings.NewReader(`{"enabled":true}`))
	autoReq.Header.Set("X-DualReply-Token", srv.token)
	autoRec := httptest.NewRecorder()
	h.ServeHTTP(autoRec, autoReq)
	if autoRec.Code != http.StatusOK || !bridge.GetAutoStart() {
		t.Fatalf("autostart enable failed: %d %s", autoRec.Code, autoRec.Body.String())
	}

	portableSrv, _, _ := newTestEnv(t)
	pAutoReq := httptest.NewRequest(http.MethodPost, "/api/autostart", strings.NewReader(`{"enabled":true}`))
	pAutoReq.Header.Set("X-DualReply-Token", portableSrv.token)
	pAutoRec := httptest.NewRecorder()
	portableSrv.Handler().ServeHTTP(pAutoRec, pAutoReq)
	if pAutoRec.Code != http.StatusBadRequest {
		t.Fatalf("portable autostart should return 400, got %d", pAutoRec.Code)
	}
}

func TestCustomHotkeyAndConflictDetection(t *testing.T) {
	srv, bridge, store := newTestEnv(t)
	bridge.conflictHK = "alt+w"
	bridge.hkWarn = "启动自动退避警告"
	h := srv.Handler()

	// 1) /api/info 返回 hotkeyWarning
	infoRec := httptest.NewRecorder()
	h.ServeHTTP(infoRec, httptest.NewRequest(http.MethodGet, "/api/info", nil))
	if !strings.Contains(infoRec.Body.String(), "启动自动退避警告") {
		t.Fatalf("expected hotkeyWarning in /api/info, got %s", infoRec.Body.String())
	}

	// 2) 非法或系统保留组合键 (Ctrl+C) 应返回 400
	badReq := httptest.NewRequest(http.MethodPost, "/api/hotkey", strings.NewReader(`{"hotkey":"ctrl+c"}`))
	badReq.Header.Set("X-DualReply-Token", srv.token)
	badRec := httptest.NewRecorder()
	h.ServeHTTP(badRec, badReq)
	if badRec.Code != http.StatusBadRequest {
		t.Fatalf("expected 400 for ctrl+c, got %d %s", badRec.Code, badRec.Body.String())
	}

	// 3) 合法自由录制快捷键 (Ctrl+Alt+Space) 应成功并写入配置
	okReq := httptest.NewRequest(http.MethodPost, "/api/hotkey", strings.NewReader(`{"hotkey":"Ctrl + Alt + Spacebar"}`))
	okReq.Header.Set("X-DualReply-Token", srv.token)
	okRec := httptest.NewRecorder()
	h.ServeHTTP(okRec, okReq)
	if okRec.Code != http.StatusOK || !strings.Contains(okRec.Body.String(), `"hotkey":"ctrl+alt+space"`) {
		t.Fatalf("expected ctrl+alt+space ok, got %d %s", okRec.Code, okRec.Body.String())
	}
	if store.Get().Hotkey != "ctrl+alt+space" {
		t.Fatalf("expected persisted hotkey ctrl+alt+space, got %q", store.Get().Hotkey)
	}

	// 4) 模拟被占用快捷键 (Alt+W) 返回 409 Conflict 且不覆盖现有有效快捷键 ctrl+alt+space
	confReq := httptest.NewRequest(http.MethodPost, "/api/hotkey", strings.NewReader(`{"hotkey":"alt+w"}`))
	confReq.Header.Set("X-DualReply-Token", srv.token)
	confRec := httptest.NewRecorder()
	h.ServeHTTP(confRec, confReq)
	if confRec.Code != http.StatusConflict || !strings.Contains(confRec.Body.String(), `"activeHotkey":"ctrl+alt+space"`) {
		t.Fatalf("expected 409 keeping ctrl+alt+space, got %d %s", confRec.Code, confRec.Body.String())
	}
	if store.Get().Hotkey != "ctrl+alt+space" || bridge.ActiveHotkey() != "ctrl+alt+space" {
		t.Fatalf("active hotkey mutated on conflict!")
	}

	// 5) 窗内快捷键自定义持久化
	cfg := store.Get()
	cfg.ShortcutGrabDraft = "ctrl+shift+g"
	cfg.ShortcutBrief = "f7"
	cfg.ShortcutFull = "f8"
	saved, err := store.Save(cfg)
	if err != nil || saved.ShortcutGrabDraft != "ctrl+shift+g" || saved.ShortcutBrief != "f7" || saved.ShortcutFull != "f8" {
		t.Fatalf("custom in-window shortcuts failed: %+v err=%v", saved, err)
	}
}

func readNextSSEEvent(t *testing.T, r *bufio.Reader) sseEvent {
	t.Helper()
	var ev sseEvent
	deadline := time.Now().Add(2 * time.Second)
	for time.Now().Before(deadline) {
		line, err := r.ReadString('\n')
		if err != nil {
			t.Fatalf("read SSE: %v", err)
		}
		line = strings.TrimRight(line, "\r\n")
		if line == "" {
			if ev.Name != "" || ev.Data != "" {
				return ev
			}
			continue
		}
		if strings.HasPrefix(line, ":") {
			continue
		}
		if strings.HasPrefix(line, "event:") {
			ev.Name = strings.TrimSpace(strings.TrimPrefix(line, "event:"))
		} else if strings.HasPrefix(line, "data:") {
			ev.Data = strings.TrimSpace(strings.TrimPrefix(line, "data:"))
		}
	}
	t.Fatalf("timed out waiting for SSE event")
	return sseEvent{}
}

func writeTestFile(path, content string) error {
	return os.WriteFile(path, []byte(content), 0o600)
}
