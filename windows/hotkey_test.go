package main

import "testing"

func TestParseHotkeyValidAndCanonical(t *testing.T) {
	cases := []struct {
		in        string
		wantCanon string
		wantMods  uint32
		wantVK    uint32
		wantLabel string
	}{
		{"Alt+Q", "alt+q", hkModAlt, 'Q', "Alt+Q"},
		{"shift + control + spacebar", "ctrl+shift+space", hkModCtrl | hkModShift, 0x20, "Ctrl+Shift+Space"},
		{"Meta+Alt+K", "alt+win+k", hkModAlt | hkModWin, 'K', "Alt+Win+K"},
		{"F9", "f9", 0, 0x78, "F9"},
		{"Ctrl+Alt+Backquote", "ctrl+alt+`", hkModCtrl | hkModAlt, 0xC0, "Ctrl+Alt+`"},
		{"Alt+Minus", "alt+-", hkModAlt, 0xBD, "Alt+-"},
		{"ctrl+alt+2", "ctrl+alt+2", hkModCtrl | hkModAlt, '2', "Ctrl+Alt+2"},
	}
	for _, tc := range cases {
		got, err := ParseHotkey(tc.in)
		if err != nil {
			t.Fatalf("ParseHotkey(%q) unexpected err: %v", tc.in, err)
		}
		if got.Disabled || got.Canonical != tc.wantCanon || got.Modifiers != tc.wantMods || got.VK != tc.wantVK {
			t.Fatalf("ParseHotkey(%q) = %+v, want canon=%s mods=%#x vk=%#x", tc.in, got, tc.wantCanon, tc.wantMods, tc.wantVK)
		}
		if lbl := FormatHotkeyLabel(got.Canonical); lbl != tc.wantLabel {
			t.Fatalf("FormatHotkeyLabel(%q) = %q, want %q", got.Canonical, lbl, tc.wantLabel)
		}
	}

	none, err := ParseHotkey("NONE")
	if err != nil || !none.Disabled || none.Canonical != "none" {
		t.Fatalf("expected none disabled, got %+v err=%v", none, err)
	}
	if lbl := FormatHotkeyLabel("none"); lbl != "已关闭" {
		t.Fatalf("FormatHotkeyLabel(none) = %q", lbl)
	}
}

func TestParseHotkeyRejectsUnsafeAndInvalidCombos(t *testing.T) {
	bad := []string{
		"a",
		"shift+a",
		"ctrl",
		"ctrl+c",
		"CTRL + V",
		"alt+f4",
		"ctrl+alt+a+b",
		"unknownkey+ctrl",
	}
	for _, s := range bad {
		if _, err := ParseHotkey(s); err == nil {
			t.Fatalf("expected ParseHotkey(%q) to fail", s)
		}
	}
	if got := NormalizeHotkeyOrDefault("ctrl+c", "alt+q"); got != "alt+q" {
		t.Fatalf("NormalizeHotkeyOrDefault fallback = %q, want alt+q", got)
	}
}
