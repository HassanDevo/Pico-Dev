package kilo

import (
	"os"
	"path/filepath"
	"testing"
)

func TestOpenCodeUninstallKeepAndDeleteData(t *testing.T) {
	home := t.TempDir()
	t.Setenv("XDG_DATA_HOME", "")
	t.Setenv("XDG_CONFIG_HOME", "")
	t.Setenv("XDG_STATE_HOME", "")
	t.Setenv("XDG_CACHE_HOME", "")

	bin := filepath.Join(home, ".kilo", "bin", "kilo")
	db := filepath.Join(home, ".local", "share", "kilo", "kilo.db")
	cfg := filepath.Join(home, ".config", "kilo", "kilo.json")
	bridgeCfg := filepath.Join(home, ".picodev_bridge", "kilo", "kilo.json")
	for _, f := range []string{bin, db, cfg, bridgeCfg} {
		if err := os.MkdirAll(filepath.Dir(f), 0o755); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(f, []byte("data"), 0o755); err != nil {
			t.Fatal(err)
		}
	}

	m := NewManager(home, home, bin)
	info, _, _ := m.uninstallTargets()
	if !info.Installed || !info.CanUninstall {
		t.Fatalf("expected uninstallable kilo, got %+v", info)
	}

	if err := m.uninstall(&installJob{Kind: "uninstall"}, false); err != nil {
		t.Fatal(err)
	}
	if _, err := os.Lstat(filepath.Join(home, ".kilo")); !os.IsNotExist(err) {
		t.Fatal("expected empty ~/.kilo removed")
	}
	for _, kept := range []string{db, cfg, bridgeCfg} {
		if _, err := os.Stat(kept); err != nil {
			t.Fatalf("expected %s kept", kept)
		}
	}

	// Re-create binary and uninstall with deleteData=true.
	if err := os.MkdirAll(filepath.Dir(bin), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(bin, []byte("data"), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := m.uninstall(&installJob{Kind: "uninstall"}, true); err != nil {
		t.Fatal(err)
	}
	for _, gone := range []string{
		filepath.Join(home, ".local", "share", "kilo"),
		filepath.Join(home, ".config", "kilo"),
		filepath.Join(home, ".picodev_bridge", "kilo"),
	} {
		if _, err := os.Lstat(gone); !os.IsNotExist(err) {
			t.Fatalf("expected %s removed", gone)
		}
	}
}
