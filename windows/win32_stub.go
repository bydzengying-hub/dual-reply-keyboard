//go:build !windows

package main

import (
	"sync"
)

type stubBridge struct {
	mu       sync.Mutex
	clip     string
	activeHK string
	pinned   bool
	onEvent  func(kind string)
}

func acquireSingleInstance() (func(), bool) {
	return func() {}, false
}

func newPlatformBridge(store *ConfigStore, onEvent func(kind string)) PlatformBridge {
	cfg := store.Get()
	return &stubBridge{
		activeHK: cfg.Hotkey,
		pinned:   cfg.AlwaysOnTop,
		onEvent:  onEvent,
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
	s.mu.Lock()
	s.activeHK = spec
	s.mu.Unlock()
	return spec, nil
}

func (s *stubBridge) ActiveHotkey() string {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.activeHK
}

func (s *stubBridge) Quit() {}
