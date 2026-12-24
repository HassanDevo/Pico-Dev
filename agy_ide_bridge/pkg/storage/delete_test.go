package storage

import (
	"errors"
	"os"
	"path/filepath"
	"runtime"
	"testing"
)

func TestCheckDeleteTargetRefusesRootsAndMountPoints(t *testing.T) {
	if err := CheckDeleteTarget("/"); !errors.Is(err, ErrDenied) {
		t.Fatalf("checking / = %v, want ErrDenied", err)
	}
	if runtime.GOOS == "linux" || runtime.GOOS == "android" {
		if _, err := os.Stat("/proc"); err == nil {
			if err := CheckDeleteTarget("/proc"); !errors.Is(err, ErrDenied) {
				t.Fatalf("checking mount point /proc = %v, want ErrDenied", err)
			}
		}
	}
}

func TestCheckDeleteTargetAllowsOrdinaryEntries(t *testing.T) {
	home := t.TempDir()
	h := Host{Home: home}
	if h.safeTarget(home, map[string]bool{}) {
		t.Fatal("storage root must never be a delete target")
	}
	file := filepath.Join(home, "ordinary.txt")
	if err := os.WriteFile(file, []byte("hello"), 0600); err != nil {
		t.Fatal(err)
	}
	if err := CheckDeleteTarget(file); err != nil {
		t.Fatalf("ordinary file refused: %v", err)
	}
	if err := os.RemoveAll(file); err != nil {
		t.Fatalf("ordinary delete failed: %v", err)
	}
	dir := filepath.Join(home, "folder", "nested")
	if err := os.MkdirAll(dir, 0700); err != nil {
		t.Fatal(err)
	}
	if err := CheckDeleteTarget(filepath.Join(home, "folder")); err != nil {
		t.Fatalf("ordinary folder refused: %v", err)
	}
	if err := os.RemoveAll(filepath.Join(home, "folder")); err != nil {
		t.Fatalf("ordinary folder delete failed: %v", err)
	}
	link := filepath.Join(home, "link")
	if err := os.Symlink(filepath.Join(home, "missing-target"), link); err != nil {
		t.Fatal(err)
	}
	if err := CheckDeleteTarget(link); err != nil {
		t.Fatalf("symlink entry refused: %v", err)
	}
	if err := os.RemoveAll(link); err != nil {
		t.Fatal(err)
	}
}
