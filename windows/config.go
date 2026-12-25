package main

import (
	"encoding/json"
	"os"
	"path/filepath"
	"strings"
	"sync"
)

const (
	DefaultBriefGuidance         = "1～2句话，直奔核心要点，口语自然、简洁利落，适合快速回复"
	DefaultComprehensiveGuidance = "回应完整周全、条理清晰，涵盖对方关切点、必要说明与下一步建议，适合重要或复杂沟通"
	DefaultHumorGuidance         = "轻松幽默、善意风趣，用恰到好处的俏皮或温柔自嘲拉近距离、缓和气氛，既传递核心意思又让人会心一笑（不油腻、不冒犯、不阴阳怪气）"
)

// Config 与 Android 端 JevConfig JSON 字段兼容，并包含 Windows 安装版/便携版配置项。
type Config struct {
	GenKind               string `json:"genKind"`
	GenBase               string `json:"genBase"`
	GenKey                string `json:"genKey"`
	GenModel              string `json:"genModel"`
	GenExtraJSON          string `json:"genExtraJSON"`
	DefaultStyle          string `json:"defaultStyle"`
	DefaultLanguage       string `json:"defaultLanguage"`
	BriefGuidance         string `json:"briefGuidance"`
	ComprehensiveGuidance string `json:"comprehensiveGuidance"`
	EnableHumorReply      bool   `json:"enableHumorReply"`
	HumorGuidance         string `json:"humorGuidance"`
	UserProfile           string `json:"userProfile"`
	ShowChinesePreview    bool   `json:"showChinesePreview"`
	FastMode              bool   `json:"fastMode"`
	HTTPProxy             string `json:"httpProxy"`
	Hotkey                string `json:"hotkey"`
	ShortcutGrabDraft     string `json:"shortcutGrabDraft"`
	ShortcutBrief         string `json:"shortcutBrief"`
	ShortcutFull          string `json:"shortcutFull"`
	ShortcutHumor         string `json:"shortcutHumor"`
	AlwaysOnTop           bool   `json:"alwaysOnTop"`
	AutoWatchClipboard    bool   `json:"autoWatchClipboard"`
	DirectInsertMode      bool   `json:"directInsertMode"`
	HideAfterInsert       bool   `json:"hideAfterInsert"`
	Theme                 string `json:"theme"`
}

func DefaultConfig() Config {
	return DefaultConfigForMode(false)
}

func DefaultConfigForMode(installed bool) Config {
	return Config{
		GenKind:               "openai",
		GenBase:               "https://generativelanguage.googleapis.com/v1beta/openai",
		GenKey:                "",
		GenModel:              "gemini-3.5-flash-lite",
		GenExtraJSON:          "",
		DefaultStyle:          "natural",
		DefaultLanguage:       "auto",
		BriefGuidance:         DefaultBriefGuidance,
		ComprehensiveGuidance: DefaultComprehensiveGuidance,
		EnableHumorReply:      true,
		HumorGuidance:         DefaultHumorGuidance,
		UserProfile:           "",
		ShowChinesePreview:    false,
		FastMode:              true,
		HTTPProxy:             "",
		Hotkey:                "alt+q",
		ShortcutGrabDraft:     "alt+g",
		ShortcutBrief:         "alt+1",
		ShortcutFull:          "alt+2",
		ShortcutHumor:         "alt+3",
		AlwaysOnTop:           true,
		AutoWatchClipboard:    false,
		DirectInsertMode:      installed,
		HideAfterInsert:       false,
		Theme:                 "light",
	}
}

func NormalizeConfig(c Config) Config {
	if c.GenKind != "anthropic" {
		c.GenKind = "openai"
	}
	c.GenBase = strings.TrimSpace(c.GenBase)
	if c.GenBase == "" {
		c.GenBase = "https://api.openai.com/v1"
	}
	c.GenKey = strings.TrimSpace(c.GenKey)
	c.GenModel = strings.TrimSpace(c.GenModel)
	if c.GenModel == "" {
		c.GenModel = "gpt-4o-mini"
	}
	c.GenExtraJSON = strings.TrimSpace(c.GenExtraJSON)

	switch c.DefaultStyle {
	case "natural", "casual", "formal", "warm":
	default:
		c.DefaultStyle = "natural"
	}
	switch c.DefaultLanguage {
	case "auto", "zh", "en", "hu":
	default:
		c.DefaultLanguage = "auto"
	}

	c.BriefGuidance = strings.TrimSpace(c.BriefGuidance)
	if c.BriefGuidance == "" {
		c.BriefGuidance = DefaultBriefGuidance
	}
	c.ComprehensiveGuidance = strings.TrimSpace(c.ComprehensiveGuidance)
	if c.ComprehensiveGuidance == "" {
		c.ComprehensiveGuidance = DefaultComprehensiveGuidance
	}
	c.HumorGuidance = strings.TrimSpace(c.HumorGuidance)
	if c.HumorGuidance == "" {
		c.HumorGuidance = DefaultHumorGuidance
	}

	c.HTTPProxy = strings.TrimSpace(c.HTTPProxy)
	c.Hotkey = NormalizeHotkeyOrDefault(c.Hotkey, "alt+q")
	c.ShortcutGrabDraft = NormalizeHotkeyOrDefault(c.ShortcutGrabDraft, "alt+g")
	c.ShortcutBrief = NormalizeHotkeyOrDefault(c.ShortcutBrief, "alt+1")
	c.ShortcutFull = NormalizeHotkeyOrDefault(c.ShortcutFull, "alt+2")
	c.ShortcutHumor = NormalizeHotkeyOrDefault(c.ShortcutHumor, "alt+3")
	if c.Theme != "dark" {
		c.Theme = "light"
	}
	return c
}

func ResolveConfigPath(installed bool) string {
	if installed {
		if dir, err := os.UserConfigDir(); err == nil && strings.TrimSpace(dir) != "" {
			return filepath.Join(dir, "DualReply", "dualreply-config.json")
		}
	}
	return filepath.Join(exeDirectory(), "dualreply-config.json")
}

type ConfigStore struct {
	mu        sync.RWMutex
	path      string
	installed bool
	cfg       Config
}

func NewConfigStore(path string) *ConfigStore {
	return NewConfigStoreWithMode(path, false)
}

func NewConfigStoreWithMode(path string, installed bool) *ConfigStore {
	s := &ConfigStore{
		path:      path,
		installed: installed,
		cfg:       DefaultConfigForMode(installed),
	}
	_ = s.Load()
	return s
}

func (s *ConfigStore) Path() string {
	return s.path
}

func (s *ConfigStore) Get() Config {
	s.mu.RLock()
	defer s.mu.RUnlock()
	return s.cfg
}

func (s *ConfigStore) Load() error {
	s.mu.Lock()
	defer s.mu.Unlock()

	data, err := os.ReadFile(s.path)
	if err != nil {
		if os.IsNotExist(err) {
			return nil
		}
		return err
	}
	// 以对应运行模式的默认值为基底反序列化，避免旧 JSON 缺省 bool 字段丢失默认行为
	cfg := DefaultConfigForMode(s.installed)
	if err := json.Unmarshal(data, &cfg); err != nil {
		return err
	}
	s.cfg = NormalizeConfig(cfg)
	return nil
}

func (s *ConfigStore) Save(next Config) (Config, error) {
	norm := NormalizeConfig(next)
	raw, err := json.MarshalIndent(norm, "", "  ")
	if err != nil {
		return Config{}, err
	}

	s.mu.Lock()
	defer s.mu.Unlock()

	dir := filepath.Dir(s.path)
	if err := os.MkdirAll(dir, 0o755); err != nil {
		return Config{}, err
	}

	tmp := s.path + ".tmp"
	if err := os.WriteFile(tmp, raw, 0o600); err != nil {
		return Config{}, err
	}
	if err := os.Rename(tmp, s.path); err != nil {
		_ = os.Remove(tmp)
		if err2 := os.WriteFile(s.path, raw, 0o600); err2 != nil {
			return Config{}, err2
		}
	}
	s.cfg = norm
	return norm, nil
}
