package handlers

import (
	"errors"
	"fmt"
)

// Bounds for copy, archive creation and archive extraction. They are variables (like the restore limits) so tests can
// lower them; the values are large enough for real Files-screen use but stop a hostile archive or copy from filling
// the disk or exhausting memory.
var (
	maxCopyFileBytes     int64 = 512 << 20
	maxCopyTotalBytes    int64 = 2 << 30
	maxCopyEntries       int   = 100_000
	maxZipEntryBytes     int64 = 512 << 20
	maxZipTotalBytes     int64 = 2 << 30
	maxExtractEntryBytes int64 = 512 << 20
	maxExtractTotalBytes int64 = 2 << 30
	maxExtractEntries    int   = 10_000
	maxUploadBytes       int64 = 4 << 30
)

var errCopyLimit = errors.New("operation exceeds the size or entry limit")

// copyBudget tracks the total bytes and entries one copy operation may consume.
type copyBudget struct {
	remaining int64
	entries   int
}

func newCopyBudget() *copyBudget {
	return &copyBudget{remaining: maxCopyTotalBytes, entries: maxCopyEntries}
}

func (b *copyBudget) takeEntry() error {
	if b.entries <= 0 {
		return fmt.Errorf("%w: too many files", errCopyLimit)
	}
	b.entries--
	return nil
}

// limitFor reports the most bytes one file may contribute, refusing a file whose known size already exceeds a cap.
func (b *copyBudget) limitFor(size int64) (int64, error) {
	limit := maxCopyFileBytes
	if b.remaining < limit {
		limit = b.remaining
	}
	if size > limit {
		return 0, fmt.Errorf("%w: file is larger than %d bytes", errCopyLimit, limit)
	}
	return limit, nil
}
