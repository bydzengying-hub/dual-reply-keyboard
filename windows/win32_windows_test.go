//go:build windows

package main

import (
	"testing"
	"unsafe"
)

func TestWin32StructLayoutsAMD64(t *testing.T) {
	if got := unsafe.Sizeof(wndClassExW{}); got != 80 {
		t.Fatalf("wndClassExW size = %d, want 80", got)
	}
	if got := unsafe.Sizeof(winMsg{}); got != 48 {
		t.Fatalf("winMsg size = %d, want 48", got)
	}
	if got := unsafe.Sizeof(notifyIconDataW{}); got != 976 {
		t.Fatalf("notifyIconDataW size = %d, want 976", got)
	}
	if got := unsafe.Sizeof(keybdInput{}); got != 24 {
		t.Fatalf("keybdInput size = %d, want 24", got)
	}
	if got := unsafe.Sizeof(winInput{}); got != 40 {
		t.Fatalf("winInput size = %d, want 40", got)
	}
}
