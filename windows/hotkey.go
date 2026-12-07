package main

import (
	"errors"
	"fmt"
	"strings"
)

const (
	hkModAlt      uint32 = 0x0001
	hkModCtrl     uint32 = 0x0002
	hkModShift    uint32 = 0x0004
	hkModWin      uint32 = 0x0008
	hkModNoRepeat uint32 = 0x4000
)

// ParsedHotkey 表示经过校验与规范化后的全局/局部快捷键描述。
type ParsedHotkey struct {
	Canonical string
	Modifiers uint32
	VK        uint32
	Disabled  bool
}

var keyNameToVK = map[string]struct {
	canon string
	label string
	vk    uint32
	isF   bool
}{
	"space":    {"space", "Space", 0x20, false},
	"pageup":   {"pageup", "PageUp", 0x21, false},
	"pagedown": {"pagedown", "PageDown", 0x22, false},
	"end":      {"end", "End", 0x23, false},
	"home":     {"home", "Home", 0x24, false},
	"insert":   {"insert", "Insert", 0x2D, false},
	"`":        {"`", "`", 0xC0, false},
	"-":        {"-", "-", 0xBD, false},
	"=":        {"=", "=", 0xBB, false},
	"[":        {"[", "[", 0xDB, false},
	"]":        {"]", "]", 0xDD, false},
	"\\":       {"\\", "\\", 0xDC, false},
	";":        {";", ";", 0xBA, false},
	"'":        {"'", "'", 0xDE, false},
	",":        {",", ",", 0xBC, false},
	".":        {".", ".", 0xBE, false},
	"/":        {"/", "/", 0xBF, false},
}

func init() {
	for ch := byte('a'); ch <= byte('z'); ch++ {
		k := string([]byte{ch})
		keyNameToVK[k] = struct {
			canon string
			label string
			vk    uint32
			isF   bool
		}{k, strings.ToUpper(k), uint32(ch - 'a' + 0x41), false}
	}
	for ch := byte('0'); ch <= byte('9'); ch++ {
		k := string([]byte{ch})
		keyNameToVK[k] = struct {
			canon string
			label string
			vk    uint32
			isF   bool
		}{k, k, uint32(ch), false}
	}
	for i := 1; i <= 12; i++ {
		k := fmt.Sprintf("f%d", i)
		keyNameToVK[k] = struct {
			canon string
			label string
			vk    uint32
			isF   bool
		}{k, strings.ToUpper(k), uint32(0x70 + i - 1), true}
	}
}

func normalizeKeyToken(tok string) string {
	switch tok {
	case "spacebar":
		return "space"
	case "pgup":
		return "pageup"
	case "pgdn":
		return "pagedown"
	case "ins":
		return "insert"
	case "backquote", "backtick", "grave", "~":
		return "`"
	case "minus":
		return "-"
	case "equal", "plus":
		return "="
	case "bracketleft":
		return "["
	case "bracketright":
		return "]"
	case "backslash":
		return "\\"
	case "semicolon":
		return ";"
	case "quote", "apostrophe":
		return "'"
	case "comma":
		return ","
	case "period":
		return "."
	case "slash":
		return "/"
	default:
		return tok
	}
}

var blockedHotkeys = map[string]string{
	"ctrl+c":          "Ctrl+C 是系统复制快捷键",
	"ctrl+v":          "Ctrl+V 是系统粘贴快捷键",
	"ctrl+x":          "Ctrl+X 是系统剪切快捷键",
	"ctrl+a":          "Ctrl+A 是系统全选快捷键",
	"ctrl+z":          "Ctrl+Z 是系统撤销快捷键",
	"alt+f4":          "Alt+F4 是关闭窗口快捷键",
	"ctrl+alt+delete": "系统安全组合键不可绑定",
}

// ParseHotkey 解析并校验快捷键字符串（如 "ctrl+alt+space"、"alt+w"、"f9"、"none"）。
func ParseHotkey(raw string) (ParsedHotkey, error) {
	s := strings.ToLower(strings.TrimSpace(raw))
	if s == "" || s == "none" || s == "off" || s == "关闭" {
		return ParsedHotkey{Canonical: "none", Disabled: true}, nil
	}

	parts := strings.Split(s, "+")
	var hasCtrl, hasAlt, hasShift, hasWin bool
	var keyPart string

	for _, p := range parts {
		tok := strings.TrimSpace(p)
		if tok == "" {
			continue
		}
		switch tok {
		case "ctrl", "control":
			hasCtrl = true
		case "alt", "menu", "option":
			hasAlt = true
		case "shift":
			hasShift = true
		case "win", "meta", "super", "cmd", "windows":
			hasWin = true
		default:
			if keyPart != "" {
				return ParsedHotkey{}, errors.New("快捷键格式无效：不能同时包含多个主键")
			}
			keyPart = normalizeKeyToken(tok)
		}
	}

	if keyPart == "" {
		return ParsedHotkey{}, errors.New("请再按一个字母、数字或 F1～F12 主键")
	}

	info, ok := keyNameToVK[keyPart]
	if !ok {
		return ParsedHotkey{}, fmt.Errorf("暂不支持按键「%s」，请选用字母 A～Z、数字 0～9、F1～F12、空格或标点键", keyPart)
	}

	if !info.isF && !hasCtrl && !hasAlt && !hasWin {
		return ParsedHotkey{}, errors.New("除 F1～F12 外，必须搭配 Ctrl、Alt 或 Win 修饰键，以免影响正常打字")
	}

	var mods uint32
	var segs []string
	if hasCtrl {
		mods |= hkModCtrl
		segs = append(segs, "ctrl")
	}
	if hasAlt {
		mods |= hkModAlt
		segs = append(segs, "alt")
	}
	if hasShift {
		mods |= hkModShift
		segs = append(segs, "shift")
	}
	if hasWin {
		mods |= hkModWin
		segs = append(segs, "win")
	}
	segs = append(segs, info.canon)
	canon := strings.Join(segs, "+")

	if reason, blocked := blockedHotkeys[canon]; blocked {
		return ParsedHotkey{}, errors.New(reason + "，不能占用")
	}

	return ParsedHotkey{
		Canonical: canon,
		Modifiers: mods,
		VK:        info.vk,
		Disabled:  false,
	}, nil
}

func NormalizeHotkeyOrDefault(raw, fallback string) string {
	if strings.TrimSpace(raw) == "" {
		fb, err2 := ParseHotkey(fallback)
		if err2 == nil {
			return fb.Canonical
		}
		return "none"
	}
	parsed, err := ParseHotkey(raw)
	if err == nil {
		return parsed.Canonical
	}
	fb, err2 := ParseHotkey(fallback)
	if err2 == nil {
		return fb.Canonical
	}
	return "none"
}

func FormatHotkeyLabel(canonical string) string {
	parsed, err := ParseHotkey(canonical)
	if err != nil {
		return canonical
	}
	if parsed.Disabled {
		return "已关闭"
	}
	parts := strings.Split(parsed.Canonical, "+")
	out := make([]string, 0, len(parts))
	for _, p := range parts {
		switch p {
		case "ctrl":
			out = append(out, "Ctrl")
		case "alt":
			out = append(out, "Alt")
		case "shift":
			out = append(out, "Shift")
		case "win":
			out = append(out, "Win")
		default:
			if info, ok := keyNameToVK[p]; ok {
				out = append(out, info.label)
			} else {
				out = append(out, strings.ToUpper(p))
			}
		}
	}
	return strings.Join(out, "+")
}
