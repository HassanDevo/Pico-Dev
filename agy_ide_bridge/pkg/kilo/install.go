package kilo

import (
	"bufio"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strings"
	"sync"
	"time"

	"gemini-server/pkg/cliutil"
	"gemini-server/pkg/procgroup"
)

// Installing Kilo CLI from the app: the npm package @kilocode/cli (with its linux-arm64 native binary) is
// installed globally, with the official installer (https://kilo.ai/v2/install) as a fallback.

// The package's binary is copied straight to disk. A tar header can declare an arbitrarily large size inside a small
// gzip stream, so the copy is capped: 2 GB leaves ample headroom above the real binary (~255 MB) while turning a
// gzip/tar bomb or corrupted download into an error instead of a full disk.
const maxBinaryBytes = 2 << 30

const latestURL = "https://kilo.ai/update/api/latest/cli/npm"

// installJob is the one install / update that can run at a time; the app polls it.
// logWriter forwards installer output into an install job's log.
type logWriter struct{ j *installJob }

func (w *logWriter) Write(p []byte) (int, error) {
	if w.j != nil {
		w.j.logf("%s", strings.TrimRight(string(p), "\n"))
	}
	return len(p), nil
}

type installJob struct {
	mu       sync.Mutex
	Kind     string
	Running  bool
	ExitCode *int
	Log      strings.Builder
	Started  time.Time
}

func (j *installJob) logf(format string, a ...interface{}) {
	j.mu.Lock()
	defer j.mu.Unlock()
	fmt.Fprintf(&j.Log, format+"\n", a...)
}

func (j *installJob) snapshot() map[string]interface{} {
	j.mu.Lock()
	defer j.mu.Unlock()
	return map[string]interface{}{"kind": j.Kind, "running": j.Running, "exit_code": j.ExitCode, "log": j.Log.String(), "started": j.Started}
}

// installTarget returns the platform tag passed to npm (linux-arm64, linux-x64-baseline, linux-x64-musl…). Termux
// gets the glibc build: the bridge starts it through the app's bundled glibc loader.
func installTarget() (string, error) {
	var arch string
	switch runtime.GOARCH {
	case "arm64":
		arch = "arm64"
	case "amd64":
		arch = "x64"
	default:
		return "", fmt.Errorf("Kilo CLI has no build for %s", runtime.GOARCH)
	}
	switch runtime.GOOS {
	case "linux", "android":
	case "darwin":
		return "darwin-" + arch, nil
	default:
		return "", fmt.Errorf("installing Kilo CLI from the app is not supported on %s", runtime.GOOS)
	}
	target := "linux-" + arch
	if arch == "x64" {
		// the regular x64 build needs AVX2
		if data, err := os.ReadFile("/proc/cpuinfo"); err == nil && !strings.Contains(string(data), " avx2") {
			target += "-baseline"
		}
	}
	if runtime.GOOS == "linux" {
		if _, err := os.Stat("/etc/alpine-release"); err == nil {
			target += "-musl"
		} else if out, err := exec.Command("ldd", "--version").CombinedOutput(); err == nil || len(out) > 0 {
			if strings.Contains(strings.ToLower(string(out)), "musl") {
				target += "-musl"
			}
		}
	}
	return target, nil
}

func (m *Manager) installDir() string { return filepath.Join(m.HomeDir, ".kilo", "bin") }

func getJSON(ctx context.Context, u string, out interface{}) error {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, u, nil)
	if err != nil {
		return err
	}
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return fmt.Errorf("HTTP %d from %s", resp.StatusCode, u)
	}
	return json.NewDecoder(io.LimitReader(resp.Body, 8<<20)).Decode(out)
}

// CheckRelease reports the installed Kilo CLI version (the runtime is installed by npm on demand).
func (m *Manager) CheckRelease(ctx context.Context) cliutil.Release {
	bin, err := m.ResolveBinary()
	if err != nil {
		return cliutil.Release{State: "absent"}
	}
	// Kilo CLI is installed via npm; treat any resolved binary as managed.
	return cliutil.Release{State: "installed", Current: m.Version(bin)}
}

// install installs or updates the latest Kilo CLI with npm (a running server is restarted on the next request).
func (m *Manager) install(ctx context.Context, j *installJob, update bool) error {
	// Verify nodejs and npm first.
	nodeBin, err := exec.LookPath("node")
	if err != nil {
		if _, err2 := os.Stat("/data/user/0/ai.picodev/files/usr/bin/node"); err2 == nil {
			nodeBin = "/data/user/0/ai.picodev/files/usr/bin/node"
		} else {
			return errors.New("Node.js is not installed. Install it (pkg install nodejs) before installing Kilo CLI.")
		}
	}
	npmBin, err := exec.LookPath("npm")
	if err != nil {
		if _, err2 := os.Stat("/data/user/0/ai.picodev/files/usr/bin/npm"); err2 == nil {
			npmBin = "/data/user/0/ai.picodev/files/usr/bin/npm"
		} else {
			return errors.New("npm is not installed. Install it (pkg install nodejs) before installing Kilo CLI.")
		}
	}
	out, _ := exec.Command(nodeBin, "--version").CombinedOutput()
	j.logf("Node.js: %s", strings.TrimSpace(string(out)))
	out, _ = exec.Command(npmBin, "--version").CombinedOutput()
	j.logf("npm: %s", strings.TrimSpace(string(out)))

	if update {
		if bin, err := m.ResolveBinary(); err == nil {
			if cur := m.Version(bin); cur != "" {
				j.logf("Installed: %s", cur)
			}
		}
	}

	j.logf("Installing @kilocode/cli globally with npm…")
	cmd := exec.CommandContext(ctx, npmBin, "install", "-g", "@kilocode/cli", "--force", "--os=linux")
	procgroup.HideConsole(cmd)
	cmd.Env = os.Environ()
	stdout, err := cmd.StdoutPipe()
	if err != nil {
		return err
	}
	cmd.Stderr = cmd.Stdout
	if err := cmd.Start(); err != nil {
		return fmt.Errorf("could not start npm: %w", err)
	}
	scanner := bufio.NewScanner(stdout)
	scanner.Buffer(make([]byte, 64<<10), 1<<20)
	for scanner.Scan() {
		j.logf("%s", scanner.Text())
	}
	if err := cmd.Wait(); err != nil {
		j.logf("npm install failed: %v; falling back to official installer…", err)
		// fallback: curl -fsSL https://kilo.ai/v2/install | bash
		curlBin, err2 := exec.LookPath("curl")
		if err2 != nil {
			return fmt.Errorf("npm install failed: %w", err)
		}
		bashBin, err2 := exec.LookPath("bash")
		if err2 != nil {
			bashBin = "sh"
		}
		curlCmd := exec.CommandContext(ctx, curlBin, "-fsSL", "https://kilo.ai/v2/install")
		bashCmd := exec.CommandContext(ctx, bashBin)
		bashCmd.Stdin, _ = curlCmd.StdoutPipe()
		bashCmd.Stdout = &logWriter{j: j}
		bashCmd.Stderr = bashCmd.Stdout
		if err := curlCmd.Start(); err != nil {
			return fmt.Errorf("curl failed: %w", err)
		}
		if err := bashCmd.Start(); err != nil {
			return fmt.Errorf("bash failed: %w", err)
		}
		if err := bashCmd.Wait(); err != nil {
			_ = curlCmd.Wait()
			return fmt.Errorf("official installer failed: %w", err)
		}
		_ = curlCmd.Wait()
	}
	m.verMu.Lock()
	m.version = ""
	m.verMu.Unlock()
	bin, err := m.ResolveBinary()
	if err != nil {
		return errors.New("npm finished, but the kilo binary was not found on PATH")
	}
	if v := m.Version(bin); v != "" {
		j.logf("Installed Kilo CLI %s at %s", v, bin)
	} else {
		j.logf("Installed Kilo CLI at %s", bin)
	}
	if m.Running() {
		j.logf("Restarting the Kilo server…")
		m.Stop()
	}
	return nil
}

// handleInstall: GET /api/kilo/cli/job | /uninstall-info; POST /api/kilo/cli/{install|update|uninstall}.
func (m *Manager) handleInstall(w http.ResponseWriter, r *http.Request, action string) {
	if r.Method == http.MethodGet && action == "uninstall-info" {
		info, _, _ := m.uninstallTargets()
		writeJSON(w, http.StatusOK, info)
		return
	}
	if r.Method == http.MethodGet {
		m.jobMu.Lock()
		job := m.job
		m.jobMu.Unlock()
		var snap interface{}
		if job != nil {
			snap = job.snapshot()
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "job": snap})
		return
	}
	if r.Method != http.MethodPost || (action != "install" && action != "update" && action != "uninstall") {
		writeJSON(w, http.StatusNotFound, map[string]interface{}{"success": false, "error": "unknown cli action"})
		return
	}
	var uninstallReq cliutil.UninstallRequest
	if action == "uninstall" {
		var err error
		uninstallReq, err = cliutil.DecodeUninstallRequest(r)
		if err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]interface{}{"success": false, "error": `expected {"delete_data"?}`})
			return
		}
		info, _, _ := m.uninstallTargets()
		if !info.Installed {
			writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": "Kilo CLI is not installed"})
			return
		}
		if !info.CanUninstall {
			writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": info.Reason})
			return
		}
	}
	nj := &installJob{Kind: action, Running: true, Started: time.Now()}
	m.jobMu.Lock()
	if m.job != nil {
		m.job.mu.Lock()
		running := m.job.Running
		m.job.mu.Unlock()
		if running {
			m.jobMu.Unlock()
			writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": "an install, update or uninstall is already running"})
			return
		}
	}
	m.job = nj
	m.jobMu.Unlock()
	go func() {
		ctx, cancel := context.WithTimeout(context.Background(), 20*time.Minute)
		defer cancel()
		code := 0
		var err error
		if action == "uninstall" {
			err = m.uninstall(nj, uninstallReq.DeleteData)
		} else {
			err = m.install(ctx, nj, action == "update")
		}
		if err != nil {
			nj.logf("Error: %v", err)
			code = 1
		}
		nj.mu.Lock()
		nj.Running = false
		nj.ExitCode = &code
		nj.mu.Unlock()
	}()
	writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "job": nj.snapshot()})
}

// npmPackageDir returns the npm package directory (@kilocode/cli) that bin belongs to, or "" when bin is not an
// npm-global install. Termux links $PREFIX/bin/kilo -> $PREFIX/lib/node_modules/@kilocode/cli/bin/kilo.
func npmPackageDir(bin string) string {
	if bin == "" {
		return ""
	}
	real, err := filepath.EvalSymlinks(bin)
	if err != nil {
		real = bin
	}
	for _, p := range []string{bin, real} {
		cur := filepath.Dir(filepath.Clean(p))
		for i := 0; i < 8; i++ {
			if filepath.Base(cur) == "cli" &&
				filepath.Base(filepath.Dir(cur)) == "@kilocode" &&
				filepath.Base(filepath.Dir(filepath.Dir(cur))) == "node_modules" {
				return cur
			}
			parent := filepath.Dir(cur)
			if parent == cur {
				break
			}
			cur = parent
		}
	}
	return ""
}

const openCodeWrapperMarker = "# OpenCode launcher written by Pico Dev"

func (m *Manager) xdgDir(envName string, fallbackParts ...string) string {
	if v := strings.TrimSpace(os.Getenv(envName)); v != "" {
		return filepath.Join(v, "kilo")
	}
	parts := append([]string{m.HomeDir}, fallbackParts...)
	parts = append(parts, "kilo")
	return filepath.Join(parts...)
}

func (m *Manager) uninstallTargets() (info cliutil.UninstallInfo, binPaths []string, dataPaths []string) {
	prefix := m.termuxPrefix()
	installDir := m.installDir()
	kiloHome := filepath.Join(m.HomeDir, ".kilo")
	localBin := filepath.Join(m.HomeDir, ".local", "bin", "kilo")

	rawData := []string{
		m.xdgDir("XDG_DATA_HOME", ".local", "share"),
		m.xdgDir("XDG_CONFIG_HOME", ".config"),
		m.xdgDir("XDG_STATE_HOME", ".local", "state"),
		m.xdgDir("XDG_CACHE_HOME", ".cache"),
		m.dataDir(),
	}
	dataPaths = cliutil.DedupExisting(rawData)
	dataBytes := cliutil.TotalSize(dataPaths)
	// Include any extra non-bin files inside ~/.kilo in data_bytes if present.
	if extra := cliutil.PathSizeExcluding(kiloHome, installDir); extra > 0 {
		dataBytes += extra
		dataPaths = append(dataPaths, kiloHome)
	}

	info = cliutil.UninstallInfo{
		Success:   true,
		Method:    "files",
		DataBytes: dataBytes,
		DataPaths: cliutil.DisplayPaths(m.HomeDir, prefix, dataPaths),
	}

	bin, err := m.ResolveBinary()
	if err != nil {
		info.Installed = false
		info.CanUninstall = false
		info.Reason = "Kilo CLI is not installed."
		return info, nil, dataPaths
	}

	info.Installed = true
	real, rerr := filepath.EvalSymlinks(bin)
	if rerr != nil {
		real = bin
	}
	pkgDir := npmPackageDir(bin)
	wrapper := ""
	if prefix != "" {
		wrapper = filepath.Join(prefix, "bin", "kilo")
	}
	isOurWrapper := wrapper != "" && cliutil.SamePath(bin, wrapper) && cliutil.FileContains(wrapper, openCodeWrapperMarker, 16<<10)
	// An npm global install is managed (Termux: $PREFIX/bin/kilo -> $PREFIX/lib/node_modules/@kilocode/cli), as are
	// the official installer's ~/.kilo/bin/kilo and a wrapper written by the app.
	managed := pkgDir != "" ||
		cliutil.IsUnder(bin, installDir) ||
		cliutil.IsUnder(real, installDir) ||
		cliutil.SamePath(bin, localBin) ||
		isOurWrapper

	if !managed {
		info.CanUninstall = false
		info.Reason = fmt.Sprintf("Kilo CLI is installed externally at %s; remove it using the tool that installed it.", bin)
		return info, nil, dataPaths
	}

	var rawBins []string
	if pkgDir != "" {
		rawBins = append(rawBins, pkgDir)
	}
	defaultBin := filepath.Join(installDir, "kilo")
	if cliutil.Exists(defaultBin) {
		rawBins = append(rawBins, defaultBin)
	}
	if cliutil.Exists(bin) {
		rawBins = append(rawBins, bin)
	}
	// Clean up any partial download/temp files in ~/.kilo/bin.
	if pkgDir == "" {
		if entries, err := os.ReadDir(installDir); err == nil {
			for _, e := range entries {
				if e.IsDir() {
					continue
				}
				n := e.Name()
				if n == "kilo.new" || (strings.HasPrefix(n, ".download-") && strings.HasSuffix(n, ".tgz")) {
					rawBins = append(rawBins, filepath.Join(installDir, n))
				}
			}
		}
	}
	if wrapper != "" && cliutil.FileContains(wrapper, openCodeWrapperMarker, 16<<10) {
		rawBins = append(rawBins, wrapper)
	}

	binPaths = cliutil.DedupExisting(rawBins)
	info.CanUninstall = true
	info.BinaryBytes = cliutil.TotalSize(binPaths)
	info.BinaryPaths = cliutil.DisplayPaths(m.HomeDir, prefix, binPaths)
	return info, binPaths, dataPaths
}

// stopDetachedService stops a detached `kilo serve --service` started from the terminal wrapper if alive.
// Only runs on Linux/Android where /proc/<pid>/cmdline can verify the PID actually belongs to kilo.
func (m *Manager) stopDetachedService(j *installJob) {
	if runtime.GOOS != "linux" && runtime.GOOS != "android" {
		return
	}
	reg := filepath.Join(m.xdgDir("XDG_STATE_HOME", ".local", "state"), "service.json")
	b, err := os.ReadFile(reg)
	if err != nil {
		return
	}
	var svc struct {
		PID int `json:"pid"`
	}
	if json.Unmarshal(b, &svc) != nil || svc.PID <= 1 || svc.PID == os.Getpid() {
		return
	}
	cmdBytes, err := os.ReadFile(fmt.Sprintf("/proc/%d/cmdline", svc.PID))
	if err != nil || !strings.Contains(strings.ToLower(string(cmdBytes)), "kilo") {
		return
	}
	j.logf("Stopping background Kilo CLI terminal service (PID %d)…", svc.PID)
	procgroup.Terminate(svc.PID, false)
	if p, err := os.FindProcess(svc.PID); err == nil {
		_ = p.Signal(os.Interrupt)
	}
	time.Sleep(500 * time.Millisecond)
	if cmdBytes, err := os.ReadFile(fmt.Sprintf("/proc/%d/cmdline", svc.PID)); err == nil &&
		strings.Contains(strings.ToLower(string(cmdBytes)), "kilo") {
		procgroup.Terminate(svc.PID, true)
		if p, err := os.FindProcess(svc.PID); err == nil {
			_ = p.Kill()
		}
	}
}

func (m *Manager) uninstall(j *installJob, deleteData bool) error {
	info, binPaths, dataPaths := m.uninstallTargets()
	if !info.Installed {
		return errors.New("Kilo CLI is not installed")
	}
	if !info.CanUninstall {
		return errors.New(info.Reason)
	}
	prefix := m.termuxPrefix()

	j.logf("Stopping Kilo CLI server…")
	m.Stop()
	m.stopDetachedService(j)

	// npm global installs are removed with npm first (it also drops the $PREFIX/bin/kilo link); the leftover
	// files are removed below if npm is missing or fails.
	if bin, berr := m.ResolveBinary(); berr == nil {
		if pkgDir := npmPackageDir(bin); pkgDir != "" {
			if npm := findNpm(prefix); npm != "" {
				j.logf("Removing the npm package @kilocode/cli…")
				cmd := exec.Command(npm, "uninstall", "-g", "@kilocode/cli")
				procgroup.HideConsole(cmd)
				cmd.Env = os.Environ()
				out, err := cmd.CombinedOutput()
				for _, line := range strings.Split(strings.TrimRight(string(out), "\n"), "\n") {
					if strings.TrimSpace(line) != "" {
						j.logf("%s", line)
					}
				}
				if err != nil {
					j.logf("npm uninstall failed (%v); removing the files directly…", err)
				}
			}
		}
	}

	var freed int64
	for _, p := range binPaths {
		sz := cliutil.PathSize(p)
		if err := cliutil.SafeRemoveAll(m.HomeDir, prefix, p); err != nil {
			return fmt.Errorf("could not remove %s: %w", cliutil.DisplayPath(m.HomeDir, prefix, p), err)
		}
		freed += sz
		j.logf("Removed %s (%s)", cliutil.DisplayPath(m.HomeDir, prefix, p), cliutil.FormatBytes(sz))
	}
	// Remove ~/.kilo/bin and ~/.kilo if now empty.
	_ = os.Remove(m.installDir())
	_ = os.Remove(filepath.Join(m.HomeDir, ".kilo"))

	m.verMu.Lock()
	m.verBin, m.verModTime, m.version = "", time.Time{}, ""
	m.verMu.Unlock()
	m.mu.Lock()
	m.startErr = nil
	m.mu.Unlock()

	if deleteData {
		kiloHome := filepath.Join(m.HomeDir, ".kilo")
		if cliutil.Exists(kiloHome) {
			dataPaths = append(dataPaths, kiloHome)
		}
		for _, p := range cliutil.DedupExisting(dataPaths) {
			sz := cliutil.PathSize(p)
			if err := cliutil.SafeRemoveAll(m.HomeDir, prefix, p); err != nil {
				return fmt.Errorf("could not remove %s: %w", cliutil.DisplayPath(m.HomeDir, prefix, p), err)
			}
			freed += sz
			j.logf("Removed %s (%s)", cliutil.DisplayPath(m.HomeDir, prefix, p), cliutil.FormatBytes(sz))
		}
		j.logf("Uninstalled Kilo CLI and deleted its data (~%s freed).", cliutil.FormatBytes(freed))
	} else {
		j.logf("Uninstalled Kilo CLI (~%s freed). Your chats, settings, and logins were kept.", cliutil.FormatBytes(freed))
	}
	return nil
}
