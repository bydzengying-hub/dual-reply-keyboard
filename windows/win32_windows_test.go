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
}
