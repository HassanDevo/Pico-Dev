package storage

import (
	"os"
	"path/filepath"
)

// CheckDeleteTarget refuses targets that must never be removed recursively: filesystem roots, mount points, folders
// that contain a mounted filesystem, and entries on a different device than their parent directory (a mount boundary).
// A missing target returns the underlying not-exist error; callers decide how to report that.
func CheckDeleteTarget(path string) error {
	path = filepath.Clean(path)
	if !filepath.IsAbs(path) || filepath.Dir(path) == path {
		return ErrDenied
	}
	info, err := os.Lstat(path)
	if err != nil {
		return err
	}
	parentPath := filepath.Dir(path)
	parent, err := os.Lstat(parentPath)
	if err != nil {
		return err
	}
	if !parent.IsDir() {
		return ErrDenied
	}
	targetDev, _, _, _ := identity(info, path)
	parentDev, _, _, _ := identity(parent, parentPath)
	if targetDev != parentDev {
		return ErrDenied
	}
	mounts, err := mountPoints()
	if err != nil {
		return ErrDenied
	}
	for mount := range mounts {
		if mount == path || within(path, mount) {
			return ErrDenied
		}
	}
	return nil
}
