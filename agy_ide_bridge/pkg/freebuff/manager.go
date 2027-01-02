// Package freebuff runs Freebuff (https://freebuff.com) for the app.
//
// Freebuff's CLI is an interactive terminal app without a local HTTP API, so the bridge runs a small Node helper
// (helper.mjs) that wraps the Freebuff SDK + bundled agents and exposes the same API shape the app already uses for
// OpenCode ("/x/..."). The runtime is NOT built into the app: like the other agents it is downloaded on demand from
// the app (Settings -> Freebuff -> Server, CLI install/update) into ~/.picodev_bridge/freebuff/runtime, which keeps
// the APK small. The helper starts lazily on the first request and the bridge relays /api/freebuff/x/... and
// /api/freebuff/auth/... to it (SSE included).
package freebuff

import (
	"archive/tar"
	"bufio"
	"compress/gzip"
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/http/httputil"
	"net/url"
	"os"
	"os/exec"
	"path"
	"path/filepath"
	"runtime"
	"strings"
	"sync"
	"time"

	"gemini-server/pkg/cliutil"
	"gemini-server/pkg/commands"
	"gemini-server/pkg/procgroup"
)

const (
	// runtimeVersion is the Freebuff runtime bundle version downloaded on install/update.
	runtimeVersion = "0.2.40-r2"
	// clientVersion is the upstream Freebuff CLI version the bundle is compatible with (sent to Freebuff).
	clientVersion = "0.2.40"
	// defaultRuntimeURL is the on-demand runtime bundle (Node helper + Freebuff SDK + bundled agents + models
	// catalog), published as a GitHub release asset so it never inflates the APK.
	defaultRuntimeURL = "https://github.com/HassanDevo/Pico-Dev/releases/download/freebuff-runtime-v0.2.40-r2/freebuff-runtime.tar.gz"
	// defaultRuntimeSHA256 is the SHA-256 of the bundle at defaultRuntimeURL.
	defaultRuntimeSHA256 = "7a1d12435106d1881e0fc31de6a1f82adcbf533b057b588c6b08617dcaf4ebc5"

	startTimeout = 30 * time.Second
	// maxRuntimeArchiveBytes bounds the downloaded gzip; the real bundle is ~1.2 MB.
	maxRuntimeArchiveBytes = 64 << 20
	// maxRuntimeFileBytes bounds one extracted file; sdk.mjs is ~4.8 MB.
	maxRuntimeFileBytes = 64 << 20
)

var errNotInstalled = errors.New("freebuff runtime is not installed (install it in the app)")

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

// Manager owns the Freebuff helper process and serves /api/freebuff/.
type Manager struct {
	commands     commands.Tracker
	HomeDir      string
	WorkspaceDir string
	// BinPath is the --freebuff-bin flag ("" = managed runtime under ~/.picodev_bridge/freebuff/runtime).
	BinPath string

	mu        sync.Mutex
	cmd       *exec.Cmd
	exited    chan struct{}
	address   string
	starting  chan struct{} // closed when the current start attempt is over
	startErr  error
	startedAt time.Time
	logs      []string

	versMu  sync.Mutex
	versDir string
	versMod time.Time
	version string

	jobMu sync.Mutex
	job   *installJob
}

func NewManager(homeDir, workspaceDir, binPath string) *Manager {
	binPath = strings.TrimSpace(binPath)
	if binPath == "~" || strings.HasPrefix(binPath, "~/") {
		binPath = filepath.Join(homeDir, strings.TrimPrefix(binPath, "~"))
	}
	return &Manager{
		HomeDir:      homeDir,
		WorkspaceDir: workspaceDir,
		BinPath:      binPath,
	}
}

// dataDir holds the bridge's Freebuff files (runtime, sessions, device id).
func (m *Manager) dataDir() string {
	return filepath.Join(m.HomeDir, ".picodev_bridge", "freebuff")
}

func (m *Manager) runtimeDir() string {
	return filepath.Join(m.dataDir(), "runtime")
}

func (m *Manager) sessionsDataDir() string {
	return filepath.Join(m.dataDir(), "data")
}

// customHelper returns the custom helper.mjs path passed with --freebuff-bin, if any.
func (m *Manager) customHelper() string {
	if m.BinPath == "" {
		return ""
	}
	if fi, err := os.Stat(m.BinPath); err == nil {
		if fi.IsDir() {
			return filepath.Join(m.BinPath, "helper.mjs")
		}
		return m.BinPath
	}
	return ""
}

// ResolveBinary finds the Freebuff helper script: --freebuff-bin, then the downloaded runtime.
func (m *Manager) ResolveBinary() (string, error) {
	if h := m.customHelper(); h != "" {
		if fi, err := os.Stat(h); err == nil && !fi.IsDir() {
			return h, nil
		}
	}
	h := filepath.Join(m.runtimeDir(), "helper.mjs")
	if fi, err := os.Stat(h); err == nil && !fi.IsDir() {
		return h, nil
	}
	return "", errNotInstalled
}

// runtimeFilesPresent reports whether the helper and all files it imports exist next to it.
func runtimeFilesPresent(helper string) bool {
	dir := filepath.Dir(helper)
	for _, name := range []string{"helper.mjs", "sdk.mjs", "agents.mjs", "models.json"} {
		if fi, err := os.Stat(filepath.Join(dir, name)); err != nil || fi.IsDir() {
			return false
		}
	}
	return true
}

func (m *Manager) Installed() bool {
	h, err := m.ResolveBinary()
	return err == nil && runtimeFilesPresent(h)
}

// Version reads runtime.json next to the helper (cached by directory metadata).
func (m *Manager) Version(bin string) string {
	if bin == "" {
		b, err := m.ResolveBinary()
		if err != nil {
			return ""
		}
		bin = b
	}
	dir := filepath.Dir(bin)
	fi, err := os.Stat(bin)
	if err != nil {
		return ""
	}
	m.versMu.Lock()
	if m.versDir == dir && m.versMod.Equal(fi.ModTime()) && m.version != "" {
		v := m.version
		m.versMu.Unlock()
		return v
	}
	m.versMu.Unlock()
	v := ""
	if data, err := os.ReadFile(filepath.Join(dir, "runtime.json")); err == nil {
		var meta struct {
			Version string `json:"version"`
		}
		if json.Unmarshal(data, &meta) == nil {
			v = strings.TrimSpace(meta.Version)
		}
	}
	if v == "" {
		v = runtimeVersion
	}
	m.versMu.Lock()
	m.versDir, m.versMod, m.version = dir, fi.ModTime(), v
	m.versMu.Unlock()
	return v
}

// CheckRelease reports the installed runtime version against the latest runtime bundle version.
func (m *Manager) CheckRelease(ctx context.Context) cliutil.Release {
	bin, err := m.ResolveBinary()
	if err != nil || !runtimeFilesPresent(bin) {
		return cliutil.Release{State: "absent"}
	}
	cur := m.Version(bin)
	if cur == "" {
		return cliutil.Release{State: "installed"}
	}
	return cliutil.Versions(cur, runtimeVersion)
}

// termuxPrefix is Termux's $PREFIX (…/files/usr), or "" when not on Android.
func (m *Manager) termuxPrefix() string {
	if runtime.GOOS != "android" {
		return ""
	}
	if p := os.Getenv("PREFIX"); p != "" {
		return p
	}
	return filepath.Join(filepath.Dir(m.HomeDir), "usr")
}

// findNode locates a node executable, checking Termux's PREFIX/bin first.
func findNode(prefix string) string {
	if prefix != "" {
		p := filepath.Join(prefix, "bin", "node")
		if fi, err := os.Stat(p); err == nil && !fi.IsDir() {
			return p
		}
	}
	if p, err := exec.LookPath("node"); err == nil {
		return p
	}
	if fi, err := os.Stat("/data/user/0/ai.picodev/files/usr/bin/node"); err == nil && !fi.IsDir() {
		return "/data/user/0/ai.picodev/files/usr/bin/node"
	}
	return ""
}

// runningLocked reports a live process (caller holds mu).
func (m *Manager) runningLocked() bool {
	if m.cmd == nil || m.exited == nil {
		return false
	}
	select {
	case <-m.exited:
		return false
	default:
		return true
	}
}

// Running reports whether the helper process is up.
func (m *Manager) Running() bool {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.runningLocked() && m.starting == nil
}

func (m *Manager) addLog(line string) {
	m.mu.Lock()
	defer m.mu.Unlock()
	lower := strings.ToLower(line)
	if strings.Contains(lower, "authtoken") || strings.Contains(lower, "authorization") || strings.Contains(lower, "apikey") || strings.Contains(lower, "api_key") {
		return
	}
	m.logs = append(m.logs, line)
	if len(m.logs) > 200 {
		m.logs = m.logs[len(m.logs)-200:]
	}
}

func (m *Manager) recentLogs(n int) []string {
	m.mu.Lock()
	defer m.mu.Unlock()
	if len(m.logs) <= n {
		return append([]string(nil), m.logs...)
	}
	return append([]string(nil), m.logs[len(m.logs)-n:]...)
}

// Ensure starts the helper when it is not running and waits until it is listening.
func (m *Manager) Ensure(ctx context.Context) error {
	for {
		m.mu.Lock()
		if m.starting != nil {
			wait := m.starting
			m.mu.Unlock()
			select {
			case <-wait:
			case <-ctx.Done():
				return ctx.Err()
			}
			m.mu.Lock()
			err := m.startErr
			up := m.runningLocked()
			m.mu.Unlock()
			if up {
				return nil
			}
			if err != nil {
				return err
			}
			continue
		}
		if m.runningLocked() {
			m.mu.Unlock()
			return nil
		}
		done := make(chan struct{})
		m.starting = done
		m.startErr = nil
		m.mu.Unlock()

		err := m.start()

		m.mu.Lock()
		m.startErr = err
		m.starting = nil
		m.mu.Unlock()
		close(done)
		return err
	}
}

func (m *Manager) start() error {
	// Keep existing installs working after an app update: silently refresh an outdated managed runtime before
	// starting the helper (the bundle is ~1.2 MB and verified against defaultRuntimeSHA256).
	if m.customHelper() == "" {
		if bin, err := m.ResolveBinary(); err == nil && runtimeFilesPresent(bin) && m.Version(bin) != runtimeVersion {
			j := &installJob{Kind: "update", Running: true, Started: time.Now()}
			m.jobMu.Lock()
			if m.job != nil {
				m.job.mu.Lock()
				running := m.job.Running
				m.job.mu.Unlock()
				if running {
					m.jobMu.Unlock()
					return errors.New("Freebuff is updating; try again in a moment")
				}
			}
			m.job = j
			m.jobMu.Unlock()
			ctx, cancel := context.WithTimeout(context.Background(), 10*time.Minute)
			err := m.install(ctx, j, true)
			cancel()
			if err != nil {
				j.logf("Error: %v", err)
			}
			j.mu.Lock()
			j.Running = false
			code := 0
			if err != nil {
				code = 1
			}
			j.ExitCode = &code
			j.mu.Unlock()
			if err != nil {
				return fmt.Errorf("updating the Freebuff runtime: %w", err)
			}
		}
	}
	helper, err := m.ResolveBinary()
	if err != nil {
		return err
	}
	if !runtimeFilesPresent(helper) {
		return errors.New("the Freebuff runtime is incomplete; update it in Settings -> Freebuff -> Server")
	}
	prefix := m.termuxPrefix()
	node := findNode(prefix)
	if node == "" {
		return errors.New("Freebuff needs Node.js, but node was not found on this device")
	}
	if err := os.MkdirAll(m.sessionsDataDir(), 0700); err != nil {
		return err
	}
	dir := m.WorkspaceDir
	if fi, err := os.Stat(dir); dir == "" || err != nil || fi == nil || !fi.IsDir() {
		dir = m.HomeDir
	}
	info, err := os.Stat(dir)
	if err != nil || !info.IsDir() {
		dir = m.HomeDir
	}
	cmd := exec.Command(node, helper, "--port", "0", "--data-dir", m.sessionsDataDir(), "--home", m.HomeDir)
	cmd.Dir = dir
	procgroup.HideConsole(cmd)
	env := make([]string, 0, len(os.Environ())+8)
	tmpDir := ""
	for _, e := range os.Environ() {
		if prefix != "" && strings.HasPrefix(e, "LD_PRELOAD=") {
			continue
		}
		if strings.HasPrefix(e, "TMPDIR=") {
			if len(e) > len("TMPDIR=") {
				tmpDir = strings.TrimPrefix(e, "TMPDIR=")
			}
			continue
		}
		if strings.HasPrefix(e, "HOME=") || strings.HasPrefix(e, "CODEBUFF_TREE_SITTER_WASM_PATH=") ||
			strings.HasPrefix(e, "CODEBUFF_CLI_VERSION=") {
			continue
		}
		if prefix != "" && (strings.HasPrefix(e, "PATH=") || strings.HasPrefix(e, "SHELL=")) {
			continue
		}
		env = append(env, e)
	}
	if tmpDir == "" {
		if prefix != "" {
			tmpDir = filepath.Join(prefix, "tmp")
		} else {
			tmpDir = os.TempDir()
		}
	}
	helperDir := filepath.Dir(helper)
	env = append(env,
		"HOME="+m.HomeDir,
		"TMPDIR="+tmpDir,
		"CODEBUFF_TREE_SITTER_WASM_PATH="+filepath.Join(helperDir, "tree-sitter.wasm"),
		"NEXT_PUBLIC_CB_ENVIRONMENT=prod",
		"CODEBUFF_CLI_VERSION="+clientVersion,
	)
	if prefix != "" {
		// Termux tools (bash, git, rg…) live in $PREFIX/bin; help the SDK's shell tool find them.
		binDir := filepath.Join(prefix, "bin")
		pathEnv := os.Getenv("PATH")
		if !strings.Contains(":"+pathEnv+":", ":"+binDir+":") {
			if pathEnv == "" {
				pathEnv = binDir
			} else {
				pathEnv = binDir + ":" + pathEnv
			}
		}
		env = append(env, "PATH="+pathEnv)
		for _, sh := range []string{filepath.Join(binDir, "bash"), filepath.Join(binDir, "sh")} {
			if fi, err := os.Stat(sh); err == nil && !fi.IsDir() {
				env = append(env, "SHELL="+sh)
				break
			}
		}
	}
	cmd.Env = env
	procgroup.Setup(cmd)
	out, err := cmd.StdoutPipe()
	if err != nil {
		return err
	}
	cmd.Stderr = cmd.Stdout
	if err := cmd.Start(); err != nil {
		return fmt.Errorf("starting Freebuff helper: %w", err)
	}
	exited := make(chan struct{})
	listening := make(chan string, 1)
	go func() {
		sc := bufio.NewScanner(out)
		sc.Buffer(make([]byte, 64<<10), 1<<20)
		for sc.Scan() {
			line := sc.Text()
			m.addLog(line)
			if strings.HasPrefix(line, "FREEBUFF_HELPER_LISTENING ") {
				port := strings.TrimSpace(strings.TrimPrefix(line, "FREEBUFF_HELPER_LISTENING "))
				if port != "" {
					select {
					case listening <- port:
					default:
					}
				}
			}
		}
	}()
	go func() {
		_ = cmd.Wait()
		close(exited)
	}()
	m.mu.Lock()
	m.commands.Disconnect(true)
	m.cmd, m.exited, m.address, m.startedAt = cmd, exited, "", time.Now()
	m.mu.Unlock()

	select {
	case port := <-listening:
		addr := net.JoinHostPort("127.0.0.1", port)
		m.mu.Lock()
		if m.cmd == cmd {
			m.address = addr
		}
		m.mu.Unlock()
		return nil
	case <-exited:
		return fmt.Errorf("Freebuff helper exited while starting: %s", strings.Join(m.recentLogs(6), " | "))
	case <-time.After(startTimeout):
		m.Stop()
		return errors.New("Freebuff helper did not start in time")
	}
}

// Stop ends the helper and anything it started.
func (m *Manager) Stop() {
	m.mu.Lock()
	cmd, exited := m.cmd, m.exited
	m.mu.Unlock()
	if cmd == nil || cmd.Process == nil {
		return
	}
	pgid := cmd.Process.Pid
	procgroup.Terminate(pgid, false)
	select {
	case <-exited:
	case <-time.After(3 * time.Second):
		procgroup.Terminate(pgid, true)
		<-exited
	}
	m.mu.Lock()
	if m.cmd == cmd {
		m.cmd, m.exited, m.address = nil, nil, ""
	}
	m.mu.Unlock()
}

// StopAll is called when the bridge shuts down.
func (m *Manager) StopAll() { m.Stop() }

func (m *Manager) target() string {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.address
}

// proxy relays one request to the helper at helperPath (query string preserved). Streams (the event stream) are
// flushed as they come.
func (m *Manager) proxy(w http.ResponseWriter, r *http.Request, helperPath string) {
	if err := m.Ensure(r.Context()); err != nil {
		writeJSON(w, http.StatusServiceUnavailable, map[string]interface{}{"success": false, "error": err.Error(), "freebuff_unavailable": true})
		return
	}
	addr := m.target()
	if addr == "" {
		writeJSON(w, http.StatusServiceUnavailable, map[string]interface{}{"success": false, "error": "Freebuff helper is not listening", "freebuff_unavailable": true})
		return
	}
	base, err := url.Parse("http://" + addr)
	if err != nil {
		writeJSON(w, http.StatusInternalServerError, map[string]interface{}{"success": false, "error": "invalid Freebuff helper address"})
		return
	}
	rp := &httputil.ReverseProxy{
		Rewrite: func(pr *httputil.ProxyRequest) {
			pr.Out.URL.Scheme = base.Scheme
			pr.Out.URL.Host = base.Host
			pr.Out.URL.Path = helperPath
			pr.Out.URL.RawPath = ""
			pr.Out.Host = base.Host
			// none of the bridge's own headers (its secret token header included) reach the helper
			for name := range pr.Out.Header {
				ln := strings.ToLower(name)
				if strings.HasPrefix(ln, "x-ag") || ln == "authorization" || ln == "cookie" || ln == "origin" || ln == "referer" {
					pr.Out.Header.Del(name)
				}
			}
		},
		FlushInterval: -1,
		ErrorHandler: func(w http.ResponseWriter, r *http.Request, err error) {
			if errors.Is(err, context.Canceled) {
				return
			}
			writeJSON(w, http.StatusBadGateway, map[string]interface{}{"success": false, "error": "Freebuff did not answer: " + err.Error(), "freebuff_unavailable": true})
		},
	}
	rp.ServeHTTP(w, r)
}

func writeJSON(w http.ResponseWriter, code int, v interface{}) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(code)
	_ = json.NewEncoder(w).Encode(v)
}

// helperStatus reads the helper's own /status while it is running, to merge signed-in state into the bridge status.
func (m *Manager) helperStatus() map[string]interface{} {
	addr := m.target()
	if addr == "" {
		return nil
	}
	client := &http.Client{Timeout: 2 * time.Second}
	resp, err := client.Get("http://" + addr + "/status")
	if err != nil {
		return nil
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return nil
	}
	var out map[string]interface{}
	if json.NewDecoder(io.LimitReader(resp.Body, 1<<20)).Decode(&out) != nil {
		return nil
	}
	return out
}

// ServeHTTP routes /api/freebuff/.
//
//	GET  /api/freebuff/status          installed? version, binary, running, starting, signed-in user
//	POST /api/freebuff/restart         restart the helper
//	POST /api/freebuff/reload          make sure the helper is running
//	POST /api/freebuff/start           start the helper (no-op when running)
//	GET  /api/freebuff/cli/job; POST /api/freebuff/cli/{install|update|uninstall}
//	GET  /api/freebuff/cli/uninstall-info
//	POST /api/freebuff/auth/start      start Freebuff browser sign-in
//	GET  /api/freebuff/auth/status     pending / signed in / error
//	POST /api/freebuff/auth/logout     sign out
//	*    /api/freebuff/x/{path}        relayed to the helper's /{path} (SSE included: /x/event)
func (m *Manager) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	p := strings.TrimPrefix(r.URL.Path, "/api/freebuff")
	switch {
	case p == "/commands" && r.Method == http.MethodGet:
		m.commands.ServeHTTP(w, r)
	case p == "/x" || strings.HasPrefix(p, "/x/"):
		rest := strings.TrimPrefix(p, "/x")
		cleaned := path.Clean("/" + strings.TrimPrefix(rest, "/"))
		if cleaned == "" {
			cleaned = "/"
		}
		m.proxy(w, r, cleaned)
	case p == "/auth" || strings.HasPrefix(p, "/auth/"):
		m.proxy(w, r, p)
	case p == "/credentials" || p == "/oauth-callback" || p == "/crew" ||
		p == "/mcp" || strings.HasPrefix(p, "/mcp/") ||
		p == "/custom-providers" || strings.HasPrefix(p, "/custom-providers/"):
		// the bridge's own provider/MCP/credential endpoints (used by the shared settings screens)
		m.proxy(w, r, p)
	case p == "/status" && r.Method == http.MethodGet:
		m.handleStatus(w, r)
	case p == "/start" && r.Method == http.MethodPost:
		if err := m.Ensure(r.Context()); err != nil {
			writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": err.Error()})
			return
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true})
	case p == "/restart" && r.Method == http.MethodPost:
		m.Stop()
		if err := m.Ensure(r.Context()); err != nil {
			writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": err.Error()})
			return
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true})
	case p == "/reload" && r.Method == http.MethodPost:
		if err := m.Ensure(r.Context()); err != nil {
			writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": err.Error()})
			return
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true})
	case p == "/web" && r.Method == http.MethodPost:
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": "The Freebuff web UI is not available in Pico Dev; use the in-app chat."})
	case p == "/cli/job" || strings.HasPrefix(p, "/cli/"):
		m.handleInstall(w, r, strings.TrimPrefix(p, "/cli/"))
	default:
		writeJSON(w, http.StatusNotFound, map[string]interface{}{"success": false, "error": "unknown freebuff endpoint"})
	}
}

func (m *Manager) handleStatus(w http.ResponseWriter, r *http.Request) {
	resp := map[string]interface{}{"success": true}
	bin, err := m.ResolveBinary()
	if err != nil || !runtimeFilesPresent(bin) {
		resp["installed"] = false
		// A missing runtime is the normal not-installed state; only a half-extracted install is an error.
		if err == nil {
			resp["error"] = "the Freebuff runtime is incomplete; reinstall it in Settings -> Freebuff -> Server"
		}
		resp["running"] = false
		resp["starting"] = false
		writeJSON(w, http.StatusOK, resp)
		return
	}
	resp["installed"] = true
	resp["binary"] = bin
	resp["version"] = m.Version(bin)
	m.mu.Lock()
	running := m.runningLocked() && m.starting == nil
	starting := m.starting != nil
	if m.startErr != nil && !running && !errors.Is(m.startErr, errNotInstalled) {
		resp["error"] = m.startErr.Error()
	}
	if running {
		resp["uptime_seconds"] = int(time.Since(m.startedAt).Seconds())
	}
	m.mu.Unlock()
	resp["running"] = running
	resp["starting"] = starting
	resp["logs"] = m.recentLogs(20)
	if running {
		if hs := m.helperStatus(); hs != nil {
			if v, ok := hs["signed_in"]; ok {
				resp["signed_in"] = v
			}
			if v, ok := hs["user"]; ok {
				resp["user"] = v
			}
		}
	}
	writeJSON(w, http.StatusOK, resp)
}

// ---------------------------------------------------------------------------
// install / update / uninstall (on-demand runtime download)

func (m *Manager) runtimeSource() (string, string) {
	u := strings.TrimSpace(os.Getenv("FREEBUFF_RUNTIME_URL"))
	if u == "" {
		return defaultRuntimeURL, defaultRuntimeSHA256
	}
	sha := strings.TrimSpace(os.Getenv("FREEBUFF_RUNTIME_SHA256"))
	if u == defaultRuntimeURL && sha == "" {
		sha = defaultRuntimeSHA256
	}
	return u, sha
}

func (m *Manager) uninstallTargets() (info cliutil.UninstallInfo, dataPaths []string) {
	prefix := m.termuxPrefix()
	bin, err := m.ResolveBinary()
	managedDir := m.runtimeDir()
	rawData := []string{
		m.sessionsDataDir(),
		filepath.Join(m.HomeDir, ".config", "manicode"),
	}
	for _, p := range rawData {
		if cliutil.Exists(p) {
			dataPaths = append(dataPaths, p)
		}
	}
	dataBytes := cliutil.TotalSize(dataPaths)
	info = cliutil.UninstallInfo{
		Success:   true,
		Method:    "files",
		DataBytes: dataBytes,
		DataPaths: cliutil.DisplayPaths(m.HomeDir, prefix, dataPaths),
	}
	if err != nil || !runtimeFilesPresent(bin) {
		info.Installed = false
		info.CanUninstall = false
		info.Reason = "Freebuff is not installed."
		return info, dataPaths
	}
	info.Installed = true
	if !cliutil.IsUnder(bin, managedDir) {
		info.CanUninstall = false
		info.Reason = fmt.Sprintf("Freebuff is installed externally at %s; remove it using the tool that installed it.", bin)
		return info, dataPaths
	}
	info.CanUninstall = true
	info.BinaryBytes = cliutil.PathSize(managedDir)
	info.BinaryPaths = cliutil.DisplayPaths(m.HomeDir, prefix, []string{managedDir})
	return info, dataPaths
}

func (m *Manager) handleInstall(w http.ResponseWriter, r *http.Request, action string) {
	if r.Method == http.MethodGet && action == "uninstall-info" {
		info, _ := m.uninstallTargets()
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
		info, _ := m.uninstallTargets()
		if !info.Installed {
			writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": "Freebuff is not installed"})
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

func (m *Manager) install(ctx context.Context, j *installJob, update bool) error {
	if findNode(m.termuxPrefix()) == "" {
		return errors.New("Freebuff needs Node.js, but node was not found on this device")
	}
	if update {
		if bin, err := m.ResolveBinary(); err == nil && runtimeFilesPresent(bin) {
			if cur := m.Version(bin); cur == runtimeVersion {
				j.logf("Freebuff %s is already the latest version.", cur)
				return nil
			} else if cur != "" {
				j.logf("Installed: %s", cur)
			}
		}
	}
	src, wantSHA := m.runtimeSource()
	j.logf("Downloading Freebuff runtime %s", runtimeVersion)
	j.logf("%s", src)
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, src, nil)
	if err != nil {
		return err
	}
	req.Header.Set("User-Agent", "PicoDev-Bridge")
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		return fmt.Errorf("download: %w", err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return fmt.Errorf("download: HTTP %d", resp.StatusCode)
	}
	if err := os.MkdirAll(m.dataDir(), 0700); err != nil {
		return err
	}
	tmp, err := os.CreateTemp(m.dataDir(), ".runtime-download-*.tgz")
	if err != nil {
		return err
	}
	defer os.Remove(tmp.Name())
	defer tmp.Close()
	h := sha256.New()
	var done int64
	total := resp.ContentLength
	buf := make([]byte, 128<<10)
	lastReport := time.Now()
	for {
		n, rerr := resp.Body.Read(buf)
		if n > 0 {
			done += int64(n)
			if done > maxRuntimeArchiveBytes {
				return errors.New("the Freebuff runtime download is too large")
			}
			if _, werr := tmp.Write(buf[:n]); werr != nil {
				return werr
			}
			h.Write(buf[:n])
			if time.Since(lastReport) > 2*time.Second {
				lastReport = time.Now()
				if total > 0 {
					j.logf("  %d / %d KB", done>>10, total>>10)
				} else {
					j.logf("  %d KB", done>>10)
				}
			}
		}
		if rerr == io.EOF {
			break
		}
		if rerr != nil {
			return fmt.Errorf("download: %w", rerr)
		}
	}
	j.logf("Downloaded %d KB", done>>10)
	if wantSHA != "" {
		got := hex.EncodeToString(h.Sum(nil))
		if !strings.EqualFold(got, wantSHA) {
			return errors.New("the Freebuff runtime download does not match the expected checksum")
		}
		j.logf("Checksum OK")
	}
	if _, err := tmp.Seek(0, io.SeekStart); err != nil {
		return err
	}

	m.Stop()
	newDir := m.runtimeDir() + ".new"
	oldDir := m.runtimeDir() + ".old"
	_ = os.RemoveAll(newDir)
	if err := os.MkdirAll(newDir, 0700); err != nil {
		return err
	}
	cleanupNew := true
	defer func() {
		if cleanupNew {
			_ = os.RemoveAll(newDir)
		}
	}()
	if err := extractRuntimeBundle(tmp, newDir, j); err != nil {
		return err
	}
	if !runtimeFilesPresent(filepath.Join(newDir, "helper.mjs")) {
		return errors.New("the Freebuff runtime bundle is missing required files")
	}
	_ = os.RemoveAll(oldDir)
	if cliutil.Exists(m.runtimeDir()) {
		if err := os.Rename(m.runtimeDir(), oldDir); err != nil {
			return fmt.Errorf("replacing the old Freebuff runtime: %w", err)
		}
	}
	if err := os.Rename(newDir, m.runtimeDir()); err != nil {
		if cliutil.Exists(oldDir) {
			_ = os.Rename(oldDir, m.runtimeDir())
		}
		return fmt.Errorf("installing the Freebuff runtime: %w", err)
	}
	cleanupNew = false
	_ = os.RemoveAll(oldDir)
	m.versMu.Lock()
	m.versDir, m.versMod, m.version = "", time.Time{}, ""
	m.versMu.Unlock()
	m.mu.Lock()
	m.startErr = nil
	m.mu.Unlock()
	j.logf("Freebuff runtime %s installed (%s)", runtimeVersion, cliutil.DisplayPath(m.HomeDir, m.termuxPrefix(), m.runtimeDir()))
	return nil
}

func extractRuntimeBundle(r io.Reader, dest string, j *installJob) error {
	gz, err := gzip.NewReader(r)
	if err != nil {
		return fmt.Errorf("opening the runtime archive: %w", err)
	}
	defer gz.Close()
	tr := tar.NewReader(gz)
	files := 0
	for {
		hdr, err := tr.Next()
		if err == io.EOF {
			break
		}
		if err != nil {
			return fmt.Errorf("reading the runtime archive: %w", err)
		}
		if hdr.Typeflag != tar.TypeReg && hdr.Typeflag != tar.TypeRegA {
			continue
		}
		name := strings.TrimPrefix(path.Clean("/"+strings.ReplaceAll(hdr.Name, "\\", "/")), "/")
		if name == "" || name == "." || strings.Contains(name, "..") {
			continue
		}
		if hdr.Size < 0 || hdr.Size > maxRuntimeFileBytes {
			return fmt.Errorf("runtime file %s is too large", name)
		}
		target := filepath.Join(dest, filepath.FromSlash(name))
		if !cliutil.IsUnder(target, dest) {
			continue
		}
		if err := os.MkdirAll(filepath.Dir(target), 0700); err != nil {
			return err
		}
		f, err := os.OpenFile(target, os.O_CREATE|os.O_WRONLY|os.O_TRUNC, 0600)
		if err != nil {
			return err
		}
		if _, err := io.Copy(f, io.LimitReader(tr, maxRuntimeFileBytes+1)); err != nil {
			f.Close()
			return fmt.Errorf("extracting %s: %w", name, err)
		}
		if err := f.Close(); err != nil {
			return err
		}
		files++
	}
	if files == 0 {
		return errors.New("the Freebuff runtime archive is empty")
	}
	j.logf("Extracted %d files", files)
	return nil
}

func (m *Manager) uninstall(j *installJob, deleteData bool) error {
	info, dataPaths := m.uninstallTargets()
	if !info.Installed {
		return errors.New("Freebuff is not installed")
	}
	if !info.CanUninstall {
		return errors.New(info.Reason)
	}
	prefix := m.termuxPrefix()
	j.logf("Stopping Freebuff helper...")
	m.Stop()
	dir := m.runtimeDir()
	sz := cliutil.PathSize(dir)
	if err := cliutil.SafeRemoveAll(m.HomeDir, prefix, dir); err != nil {
		return fmt.Errorf("could not remove %s: %w", cliutil.DisplayPath(m.HomeDir, prefix, dir), err)
	}
	j.logf("Removed %s (%s)", cliutil.DisplayPath(m.HomeDir, prefix, dir), cliutil.FormatBytes(sz))
	_ = os.RemoveAll(m.runtimeDir() + ".new")
	_ = os.RemoveAll(m.runtimeDir() + ".old")
	if deleteData {
		for _, p := range dataPaths {
			if !cliutil.Exists(p) {
				continue
			}
			psz := cliutil.PathSize(p)
			if err := cliutil.SafeRemoveAll(m.HomeDir, prefix, p); err != nil {
				return fmt.Errorf("could not remove %s: %w", cliutil.DisplayPath(m.HomeDir, prefix, p), err)
			}
			j.logf("Removed %s (%s)", cliutil.DisplayPath(m.HomeDir, prefix, p), cliutil.FormatBytes(psz))
		}
	}
	m.versMu.Lock()
	m.versDir, m.versMod, m.version = "", time.Time{}, ""
	m.versMu.Unlock()
	m.mu.Lock()
	m.startErr = nil
	m.logs = nil
	m.mu.Unlock()
	j.logf("Freebuff uninstalled")
	return nil
}
