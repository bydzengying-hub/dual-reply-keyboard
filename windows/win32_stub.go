//go:build !windows

package main

import (
	"errors"
	"sync"
)

type stubBridge struct {
	mu          sync.Mutex
	installed   bool
	clip        string
	activeHK    string
	pinned      bool
	targetTitle string
	autoStart   bool
	onEvent     func(kind string)
}

func acquireSingleInstance() (func(), bool) {
	return func() {}, false
}

func newPlatformBridge(store *ConfigStore, installed bool, onEvent func(kind string)) PlatformBridge {
	cfg := store.Get()
	return &stubBridge{
		installed:   installed,
		activeHK:    cfg.Hotkey,
		pinned:      cfg.AlwaysOnTop,
		targetTitle: "Stub Chat Window",
		onEvent:     onEvent,
	}
}

func runPlatformLoop(bridge PlatformBridge, initial Config) {
	select {}
}

func (s *stubBridge) ReadClipboard() (string, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.clip, nil
}

func (s *stubBridge) WriteClipboard(text string) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.clip = text
	return nil
}

func (s *stubBridge) CaptureTargetWindow() string {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.targetTitle
}

func (s *stubBridge) TargetWindowTitle() string {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.targetTitle
}

func (s *stubBridge) InsertIntoTarget(text string, replaceAll bool, hideAfter bool) (bool, string, error) {
	s.mu.Lock()
	s.clip = text
	t := s.targetTitle
	s.mu.Unlock()
	return true, t, nil
}

func (s *stubBridge) GrabDraftFromTarget() (string, string, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.clip, s.targetTitle, nil
}

func (s *stubBridge) ShowOrLaunchWindow(url string, pinned bool) error {
	s.mu.Lock()
	s.pinned = pinned
	s.mu.Unlock()
	return nil
}

func (s *stubBridge) OpenExternalBrowser(url string) error {
	return nil
}

func (s *stubBridge) ApplyTopmost(pinned bool) error {
	s.mu.Lock()
	s.pinned = pinned
	s.mu.Unlock()
	return nil
}

func (s *stubBridge) UpdateHotkey(spec string) (string, error) {
	parsed, err := ParseHotkey(spec)
	if err != nil {
		return s.ActiveHotkey(), err
	}
	s.mu.Lock()
	s.activeHK = parsed.Canonical
	s.mu.Unlock()
	return parsed.Canonical, nil
}

func (s *stubBridge) ActiveHotkey() string {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.activeHK
}

func (s *stubBridge) HotkeyWarning() string {
	return ""
}

func (s *stubBridge) GetAutoStart() bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.installed && s.autoStart
}

func (s *stubBridge) SetAutoStart(enabled bool) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	if !s.installed {
		return errors.New("autostart requires installed mode")
	}
	s.autoStart = enabled
	return nil
}

func (s *stubBridge) Quit() {}
