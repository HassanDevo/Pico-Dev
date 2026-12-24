package handlers

import (
	"archive/tar"
	"archive/zip"
	"bytes"
	"compress/gzip"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"testing"
)

type testArchiveEntry struct {
	name     string
	body     []byte
	typeflag byte
	linkname string
	symlink  bool
}

func makeTarBytes(t *testing.T, entries []testArchiveEntry) []byte {
	t.Helper()
	var buf bytes.Buffer
	tw := tar.NewWriter(&buf)
	for _, e := range entries {
		hdr := &tar.Header{Name: e.name, Mode: 0644, Size: int64(len(e.body)), Typeflag: e.typeflag}
		if hdr.Typeflag == 0 {
			hdr.Typeflag = tar.TypeReg
		}
		if hdr.Typeflag == tar.TypeSymlink || hdr.Typeflag == tar.TypeLink {
			hdr.Size = 0
			hdr.Linkname = e.linkname
		}
		if err := tw.WriteHeader(hdr); err != nil {
			t.Fatal(err)
		}
		if len(e.body) > 0 {
			if _, err := tw.Write(e.body); err != nil {
				t.Fatal(err)
			}
		}
	}
	if err := tw.Close(); err != nil {
		t.Fatal(err)
	}
	return buf.Bytes()
}

func makeZipBytes(t *testing.T, entries []testArchiveEntry) []byte {
	t.Helper()
	var buf bytes.Buffer
	zw := zip.NewWriter(&buf)
	for _, e := range entries {
		hdr := &zip.FileHeader{Name: e.name, Method: zip.Store}
		if e.symlink {
			hdr.SetMode(os.ModeSymlink | 0777)
		} else {
			hdr.SetMode(0644)
		}
		w, err := zw.CreateHeader(hdr)
		if err != nil {
			t.Fatal(err)
		}
		if _, err := w.Write(e.body); err != nil {
			t.Fatal(err)
		}
	}
	if err := zw.Close(); err != nil {
		t.Fatal(err)
	}
	return buf.Bytes()
}

func writeTestFile(t *testing.T, path string, data []byte) {
	t.Helper()
	if err := os.MkdirAll(filepath.Dir(path), 0755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(path, data, 0644); err != nil {
		t.Fatal(err)
	}
}

func TestFsUploadPartSymlinkIsNotFollowed(t *testing.T) {
	h, dir := fsTestHandler(t)
	victim := filepath.Join(dir, "victim.txt")
	writeTestFile(t, victim, []byte("keep-me"))
	target := filepath.Join(dir, "uploads", "file.bin")
	if err := os.MkdirAll(filepath.Dir(target), 0755); err != nil {
		t.Fatal(err)
	}
	if err := os.Symlink(victim, target+".part"); err != nil {
		t.Fatal(err)
	}
	res := fsCall(t, h.FsUploadHandler, http.MethodPost, "/?path="+url.QueryEscape(target), []byte("new-content"))
	if res["success"] != true {
		t.Fatalf("upload with stale .part symlink failed: %v", res)
	}
	if got, _ := os.ReadFile(victim); string(got) != "keep-me" {
		t.Fatalf("upload followed the .part symlink and changed victim to %q", got)
	}
	if got, _ := os.ReadFile(target); string(got) != "new-content" {
		t.Fatalf("target content = %q", got)
	}
	if _, err := os.Lstat(target + ".part"); !errors.Is(err, os.ErrNotExist) {
		t.Fatalf("temporary .part was left behind: %v", err)
	}
}

func TestFsUploadSizeLimitCleansPart(t *testing.T) {
	h, dir := fsTestHandler(t)
	old := maxUploadBytes
	maxUploadBytes = 4
	defer func() { maxUploadBytes = old }()

	target := filepath.Join(dir, "uploads", "too-big.bin")
	res := fsCall(t, h.FsUploadHandler, http.MethodPost, "/?path="+url.QueryEscape(target), []byte("0123456789"))
	if res["_status"].(float64) != http.StatusRequestEntityTooLarge {
		t.Fatalf("got %v, want 413", res)
	}
	if _, err := os.Lstat(target); !errors.Is(err, os.ErrNotExist) {
		t.Fatalf("oversized upload left target behind: %v", err)
	}
	if _, err := os.Lstat(target + ".part"); !errors.Is(err, os.ErrNotExist) {
		t.Fatalf("oversized upload left .part behind: %v", err)
	}
}

func TestFsExtractRejectsLinksAndSymlinkChains(t *testing.T) {
	h, dir := fsTestHandler(t)
	outside := filepath.Join(dir, "outside")
	if err := os.MkdirAll(outside, 0755); err != nil {
		t.Fatal(err)
	}

	cases := []struct {
		name string
		ext  string
		data []byte
	}{
		{"tar-symlink", ".tar", makeTarBytes(t, []testArchiveEntry{{name: "link", typeflag: tar.TypeSymlink, linkname: outside}})},
		{"tar-hardlink", ".tar", makeTarBytes(t, []testArchiveEntry{{name: "hard", typeflag: tar.TypeLink, linkname: "ok.txt"}})},
		{"zip-symlink", ".zip", makeZipBytes(t, []testArchiveEntry{{name: "link", body: []byte(outside), symlink: true}})},
		{"zip-backslash-traversal", ".zip", makeZipBytes(t, []testArchiveEntry{{name: "..\\escaped.txt", body: []byte("x")}})},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			archive := filepath.Join(dir, tc.name+tc.ext)
			if err := os.WriteFile(archive, tc.data, 0644); err != nil {
				t.Fatal(err)
			}
			target := filepath.Join(dir, "out-"+tc.name)
			res := fsCall(t, h.FsExtractHandler, http.MethodPost, "/", fsExtractReq{Path: archive, TargetDir: target})
			if res["success"] != false {
				t.Fatalf("archive must be refused: %v", res)
			}
			if _, err := os.Lstat(filepath.Join(outside, "escaped.txt")); !errors.Is(err, os.ErrNotExist) {
				t.Fatalf("escaped file was created: %v", err)
			}
		})
	}

	t.Run("preexisting-symlink-chain", func(t *testing.T) {
		target := filepath.Join(dir, "chain-target")
		if err := os.MkdirAll(target, 0755); err != nil {
			t.Fatal(err)
		}
		if err := os.Symlink(outside, filepath.Join(target, "sub")); err != nil {
			t.Fatal(err)
		}
		archive := filepath.Join(dir, "chain.zip")
		if err := os.WriteFile(archive, makeZipBytes(t, []testArchiveEntry{{name: "sub/evil.txt", body: []byte("x")}}), 0644); err != nil {
			t.Fatal(err)
		}
		res := fsCall(t, h.FsExtractHandler, http.MethodPost, "/", fsExtractReq{Path: archive, TargetDir: target})
		if res["success"] != false {
			t.Fatalf("extraction through a symlinked folder must fail: %v", res)
		}
		if _, err := os.Lstat(filepath.Join(outside, "evil.txt")); !errors.Is(err, os.ErrNotExist) {
			t.Fatalf("file was written through symlink chain: %v", err)
		}
	})
}

func TestFsExtractLimits(t *testing.T) {
	h, dir := fsTestHandler(t)
	run := func(t *testing.T, archiveName string, data []byte) map[string]interface{} {
		t.Helper()
		archive := filepath.Join(dir, archiveName)
		if err := os.WriteFile(archive, data, 0644); err != nil {
			t.Fatal(err)
		}
		target := filepath.Join(dir, "limit-"+strings.TrimSuffix(archiveName, filepath.Ext(archiveName)))
		return fsCall(t, h.FsExtractHandler, http.MethodPost, "/", fsExtractReq{Path: archive, TargetDir: target})
	}

	t.Run("entry-count", func(t *testing.T) {
		old := maxExtractEntries
		maxExtractEntries = 2
		defer func() { maxExtractEntries = old }()
		data := makeZipBytes(t, []testArchiveEntry{
			{name: "a.txt", body: []byte("a")}, {name: "b.txt", body: []byte("b")}, {name: "c.txt", body: []byte("c")},
		})
		if res := run(t, "entries.zip", data); res["success"] != false {
			t.Fatalf("entry limit not enforced: %v", res)
		}
	})

	t.Run("per-entry-zip", func(t *testing.T) {
		old := maxExtractEntryBytes
		maxExtractEntryBytes = 4
		defer func() { maxExtractEntryBytes = old }()
		data := makeZipBytes(t, []testArchiveEntry{{name: "big.txt", body: []byte("12345")}})
		if res := run(t, "entry.zip", data); res["success"] != false {
			t.Fatalf("per-entry limit not enforced: %v", res)
		}
	})

	t.Run("per-entry-tar", func(t *testing.T) {
		old := maxExtractEntryBytes
		maxExtractEntryBytes = 4
		defer func() { maxExtractEntryBytes = old }()
		data := makeTarBytes(t, []testArchiveEntry{{name: "big.txt", body: []byte("12345")}})
		if res := run(t, "entry.tar", data); res["success"] != false {
			t.Fatalf("tar per-entry limit not enforced: %v", res)
		}
	})

	t.Run("total-zip", func(t *testing.T) {
		oldEntry, oldTotal := maxExtractEntryBytes, maxExtractTotalBytes
		maxExtractEntryBytes, maxExtractTotalBytes = 100, 6
		defer func() { maxExtractEntryBytes, maxExtractTotalBytes = oldEntry, oldTotal }()
		data := makeZipBytes(t, []testArchiveEntry{{name: "a.txt", body: []byte("1234")}, {name: "b.txt", body: []byte("5678")}})
		if res := run(t, "total.zip", data); res["success"] != false {
			t.Fatalf("total limit not enforced: %v", res)
		}
	})

	t.Run("gzip-entry-limit", func(t *testing.T) {
		old := maxExtractEntryBytes
		maxExtractEntryBytes = 4
		defer func() { maxExtractEntryBytes = old }()
		var buf bytes.Buffer
		gz := gzip.NewWriter(&buf)
		if _, err := gz.Write([]byte("12345")); err != nil {
			t.Fatal(err)
		}
		if err := gz.Close(); err != nil {
			t.Fatal(err)
		}
		if res := run(t, "bomb.txt.gz", buf.Bytes()); res["success"] != false {
			t.Fatalf("gzip limit not enforced: %v", res)
		}
	})
}

func TestCopyAndArchiveLimits(t *testing.T) {
	dir := t.TempDir()
	src := filepath.Join(dir, "src")
	payload := bytes.Repeat([]byte("abcdefgh"), 128<<10) // 1 MiB
	writeTestFile(t, filepath.Join(src, "nested", "big.bin"), payload)
	dst := filepath.Join(dir, "dst")
	if err := copyTree(src, dst); err != nil {
		t.Fatalf("normal copy failed: %v", err)
	}
	got, err := os.ReadFile(filepath.Join(dst, "nested", "big.bin"))
	if err != nil || !bytes.Equal(got, payload) {
		t.Fatalf("normal copy content mismatch: %v", err)
	}

	oldFile, oldTotal, oldEntries := maxCopyFileBytes, maxCopyTotalBytes, maxCopyEntries
	defer func() { maxCopyFileBytes, maxCopyTotalBytes, maxCopyEntries = oldFile, oldTotal, oldEntries }()

	maxCopyFileBytes = 1024
	if err := copyTree(src, filepath.Join(dir, "too-big-file")); !errors.Is(err, errCopyLimit) {
		t.Fatalf("copyTree per-file cap = %v, want errCopyLimit", err)
	}
	maxCopyFileBytes = oldFile
	maxCopyTotalBytes = 1500
	smallSrc := filepath.Join(dir, "small-src")
	writeTestFile(t, filepath.Join(smallSrc, "a"), bytes.Repeat([]byte("a"), 1000))
	writeTestFile(t, filepath.Join(smallSrc, "b"), bytes.Repeat([]byte("b"), 1000))
	if err := copyTree(smallSrc, filepath.Join(dir, "too-big-total")); !errors.Is(err, errCopyLimit) {
		t.Fatalf("copyTree total cap = %v, want errCopyLimit", err)
	}
	maxCopyTotalBytes, maxCopyEntries = oldTotal, 2
	if err := copyTree(smallSrc, filepath.Join(dir, "too-many")); !errors.Is(err, errCopyLimit) {
		t.Fatalf("copyTree entry cap = %v, want errCopyLimit", err)
	}
	maxCopyEntries = oldEntries

	if err := copyRecursive(src, filepath.Join(dir, "recursive-copy")); err != nil {
		t.Fatalf("normal copyRecursive failed: %v", err)
	}
	maxCopyFileBytes = 1024
	if err := copyRecursive(src, filepath.Join(dir, "recursive-too-big")); !errors.Is(err, errCopyLimit) {
		t.Fatalf("copyRecursive cap = %v, want errCopyLimit", err)
	}
	maxCopyFileBytes = oldFile

	zipSrc := filepath.Join(dir, "zipfile.bin")
	writeTestFile(t, zipSrc, payload[:20])
	var normal bytes.Buffer
	zw := zip.NewWriter(&normal)
	n, err := addFileToZip(zw, zipSrc, "zipfile.bin", 100)
	if err != nil || n != 20 {
		t.Fatalf("addFileToZip normal = %d, %v", n, err)
	}
	if err := zw.Close(); err != nil {
		t.Fatal(err)
	}
	zr, err := zip.NewReader(bytes.NewReader(normal.Bytes()), int64(normal.Len()))
	if err != nil || len(zr.File) != 1 {
		t.Fatalf("normal zip invalid: %v", err)
	}
	rc, err := zr.File[0].Open()
	if err != nil {
		t.Fatal(err)
	}
	zipped, _ := io.ReadAll(rc)
	rc.Close()
	if !bytes.Equal(zipped, payload[:20]) {
		t.Fatal("zipped content mismatch")
	}
	var limited bytes.Buffer
	zw = zip.NewWriter(&limited)
	if _, err := addFileToZip(zw, zipSrc, "zipfile.bin", 10); !errors.Is(err, errCopyLimit) {
		t.Fatalf("addFileToZip cap = %v, want errCopyLimit", err)
	}

	h, fsDir := fsTestHandler(t)
	big := filepath.Join(fsDir, "compress-big.bin")
	writeTestFile(t, big, bytes.Repeat([]byte("x"), 20))
	oldZipTotal := maxZipTotalBytes
	maxZipTotalBytes = 10
	defer func() { maxZipTotalBytes = oldZipTotal }()
	target := filepath.Join(fsDir, "archive.zip")
	res := fsCall(t, h.FsCompressHandler, http.MethodPost, "/", fsCompressReq{Sources: []string{big}, Target: target})
	if res["success"] != false {
		t.Fatalf("compress cap not enforced: %v", res)
	}
	if _, err := os.Lstat(target); !errors.Is(err, os.ErrNotExist) {
		t.Fatalf("failed compress left target behind: %v", err)
	}
}

func TestFileDeleteProtectedAndNormal(t *testing.T) {
	h, dir := fsTestHandler(t)
	for _, p := range []string{"/", "/proc"} {
		req := httptest.NewRequest(http.MethodPost, "/api/file/delete", strings.NewReader(`{"path":"`+p+`"}`))
		rec := httptest.NewRecorder()
		h.FileDeleteHandler(rec, req)
		if rec.Code != http.StatusForbidden {
			t.Fatalf("delete %s: got %d, want 403: %s", p, rec.Code, rec.Body)
		}
	}
	file := filepath.Join(dir, "delete-me.txt")
	writeTestFile(t, file, []byte("x"))
	req := httptest.NewRequest(http.MethodPost, "/api/file/delete", strings.NewReader(`{"path":"`+file+`"}`))
	rec := httptest.NewRecorder()
	h.FileDeleteHandler(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("normal delete: got %d: %s", rec.Code, rec.Body)
	}
	if _, err := os.Lstat(file); !errors.Is(err, os.ErrNotExist) {
		t.Fatalf("normal delete left file: %v", err)
	}
}

func TestRestoreRejectsZipSymlinksAndUnsafePaths(t *testing.T) {
	h := restoreTestHandler(t)
	build := func(entries []testArchiveEntry) []byte {
		var buf bytes.Buffer
		zw := zip.NewWriter(&buf)
		for _, e := range entries {
			hdr := &zip.FileHeader{Name: e.name, Method: zip.Store}
			if e.symlink {
				hdr.SetMode(os.ModeSymlink | 0777)
			} else {
				hdr.SetMode(0644)
			}
			w, err := zw.CreateHeader(hdr)
			if err != nil {
				t.Fatal(err)
			}
			if _, err := w.Write(e.body); err != nil {
				t.Fatal(err)
			}
		}
		if err := zw.Close(); err != nil {
			t.Fatal(err)
		}
		return buf.Bytes()
	}
	for _, tc := range []struct {
		name string
		data []byte
	}{
		{"symlink", build([]testArchiveEntry{{name: "conversations/conv1.db", body: []byte("db")}, {name: "brain/conv1/link", body: []byte("/etc/passwd"), symlink: true}})},
		{"traversal", build([]testArchiveEntry{{name: "conversations/conv1.db", body: []byte("db")}, {name: "../escaped.txt", body: []byte("x")}})},
	} {
		t.Run(tc.name, func(t *testing.T) {
			req := httptest.NewRequest(http.MethodPost, "/api/conversations/restore", bytes.NewReader(tc.data))
			rec := httptest.NewRecorder()
			h.RestoreConversationHandler(rec, req)
			if rec.Code != http.StatusBadRequest {
				t.Fatalf("got %d, want 400: %s", rec.Code, rec.Body)
			}
			if _, err := os.Lstat(filepath.Join(h.Cfg.AppDataDir, "conversations", "conv1.db")); !errors.Is(err, os.ErrNotExist) {
				t.Fatalf("rejected restore wrote a file: %v", err)
			}
		})
	}
}

func TestLocalToolsCalcMathUsesSafeParser(t *testing.T) {
	home := t.TempDir()
	scriptPath := filepath.Join(home, ".gemini", "local_tools.py")
	if err := os.MkdirAll(filepath.Dir(scriptPath), 0755); err != nil {
		t.Fatal(err)
	}
	// Simulate an installation created by an older bridge, which still uses eval().
	if err := os.WriteFile(scriptPath, []byte("#!/usr/bin/env python3\nval = eval(expr, safe_env)\n"), 0755); err != nil {
		t.Fatal(err)
	}
	ensureLocalToolsScript(home)
	script, err := os.ReadFile(scriptPath)
	if err != nil {
		t.Fatal(err)
	}
	if strings.Contains(string(script), "eval(") {
		t.Fatal("local_tools.py still contains eval()")
	}
	if !strings.Contains(string(script), "_MathParser") {
		t.Fatal("local_tools.py does not contain the safe arithmetic parser")
	}

	py, err := exec.LookPath("python3")
	if err != nil {
		t.Skip("python3 not available to execute the generated script")
	}
	marker := filepath.Join(home, "pwned")
	requests := []map[string]interface{}{
		{"jsonrpc": "2.0", "id": 1, "method": "tools/list"},
		{"jsonrpc": "2.0", "id": 2, "method": "tools/call", "params": map[string]interface{}{"name": "calc_math", "arguments": map[string]interface{}{"expression": "15 * 4 + 2"}}},
		{"jsonrpc": "2.0", "id": 3, "method": "tools/call", "params": map[string]interface{}{"name": "calc_math", "arguments": map[string]interface{}{"expression": "2**10 + sqrt(16)"}}},
		{"jsonrpc": "2.0", "id": 4, "method": "tools/call", "params": map[string]interface{}{"name": "calc_math", "arguments": map[string]interface{}{"expression": "__import__('os').system('touch " + marker + "')"}}},
		{"jsonrpc": "2.0", "id": 5, "method": "tools/call", "params": map[string]interface{}{"name": "calc_math", "arguments": map[string]interface{}{"expression": "pow(2, 8)"}}},
	}
	var input strings.Builder
	for _, req := range requests {
		line, _ := json.Marshal(req)
		input.Write(line)
		input.WriteByte('\n')
	}
	cmd := exec.Command(py, scriptPath)
	cmd.Stdin = strings.NewReader(input.String())
	var stdout, stderr bytes.Buffer
	cmd.Stdout, cmd.Stderr = &stdout, &stderr
	if err := cmd.Run(); err != nil {
		t.Fatalf("generated local_tools.py failed: %v\n%s", err, stderr.String())
	}
	results := map[int]map[string]interface{}{}
	for _, line := range strings.Split(strings.TrimSpace(stdout.String()), "\n") {
		var resp map[string]interface{}
		if err := json.Unmarshal([]byte(line), &resp); err != nil {
			t.Fatalf("bad JSON response %q: %v", line, err)
		}
		if id, ok := resp["id"].(float64); ok {
			if res, ok := resp["result"].(map[string]interface{}); ok {
				results[int(id)] = res
			}
		}
	}
	textOf := func(id int) (string, bool) {
		res, ok := results[id]
		if !ok {
			t.Fatalf("missing response id %d in %s", id, stdout.String())
		}
		content, _ := res["content"].([]interface{})
		if len(content) == 0 {
			t.Fatalf("missing content in response %d: %v", id, res)
		}
		first, _ := content[0].(map[string]interface{})
		text, _ := first["text"].(string)
		isErr, _ := res["isError"].(bool)
		return text, isErr
	}
	if text, _ := textOf(2); text != "62" {
		t.Fatalf("calc_math(15 * 4 + 2) = %q, want 62", text)
	}
	if text, _ := textOf(3); !strings.HasPrefix(text, "1028") {
		t.Fatalf("calc_math(2**10 + sqrt(16)) = %q, want ~1028", text)
	}
	if _, isErr := textOf(4); !isErr {
		t.Fatal("malicious Python expression was not rejected")
	}
	if text, isErr := textOf(5); isErr || text != "256" {
		t.Fatalf("calc_math(pow(2, 8)) = %q, isError=%v; want 256", text, isErr)
	}
	if _, err := os.Lstat(marker); !errors.Is(err, os.ErrNotExist) {
		t.Fatalf("malicious expression executed and created %s", marker)
	}
}
