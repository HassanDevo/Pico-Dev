// Package kilo runs OpenCode (https://kilo.ai) for the app.
//
// One `kilo serve` process serves every OpenCode chat (unlike Claude Code, which needs a process per chat). The
// bridge starts it on demand on a loopback port with a random password, restarts it when it exits, and relays the
// app's requests to its v2 HTTP API (/api/kilo/x/... → /api/...), including the server-sent event stream. The
// app never sees the password; the bridge adds it to every relayed request.
//
// Custom providers (any OpenAI- or Anthropic-compatible endpoint) are kept by the bridge and handed to OpenCode as an
// extra config file (KILO_CONFIG), so the user's own ~/.config/kilo config is never rewritten.
package kilo

import (
	"bufio"
	"context"
	"crypto/rand"
	"debug/elf"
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

	"gemini-server/pkg/commands"
	"gemini-server/pkg/procgroup"
)

// startTimeout: how long a cold `kilo serve` may take to answer (it is a ~250 MB Bun binary; a phone is slow).
const startTimeout = 45 * time.Second

// Manager owns the OpenCode server process and serves /api/kilo/.
type Manager struct {
	commands     commands.Tracker
	HomeDir      string
	WorkspaceDir string
	// BinPath is the --kilo-bin flag ("" = look it up).
	BinPath string

	// Remember a bounded set of exits to reject late tool results. Guarded by mu.
	recentExits [64]string
	exitIndex   int

	mu        sync.Mutex
	toolNames map[string]map[toolInputKey]string // session → pending input names, guarded by mu
	cmd       *exec.Cmd
	exited    chan struct{}
	address   string
	password  string
	starting  chan struct{} // closed when the current start attempt is over
	startErr  error
	startedAt time.Time
	logs      []string

	verMu      sync.Mutex
	verBin     string
	verModTime time.Time
	verSize    int64
	version    string

	provMu sync.Mutex

	// the models.dev catalog, for what custom endpoints' models can do (capabilities.go)
	catalog catalogCache

	jobMu sync.Mutex
	job   *installJob
}

func NewManager(homeDir, workspaceDir, binPath string) *Manager {
	binPath = strings.TrimSpace(binPath)
	// the app passes paths like "~/.kilo/bin/kilo" quoted, so the shell does not expand the tilde
	if binPath == "~" || strings.HasPrefix(binPath, "~/") {
		binPath = filepath.Join(homeDir, strings.TrimPrefix(binPath, "~"))
	}
	return &Manager{HomeDir: homeDir, WorkspaceDir: workspaceDir, BinPath: binPath}
}

// dataDir holds the bridge's OpenCode files (custom providers and the generated config).
func (m *Manager) dataDir() string { return filepath.Join(m.HomeDir, ".picodev_bridge", "kilo") }

func (m *Manager) configPath() string { return filepath.Join(m.dataDir(), "kilo.json") }

// ResolveBinary finds the kilo executable: the flag, $KILO_BIN, PATH, then the installer's usual folders
// (the official install script puts it in ~/.kilo/bin, which is often not on the bridge's PATH).
func (m *Manager) ResolveBinary() (string, error) {
	candidates := []string{}
	if m.BinPath != "" {
		candidates = append(candidates, m.BinPath)
	}
	if env := os.Getenv("KILO_BIN"); env != "" {
		candidates = append(candidates, env)
	}
	if p, err := exec.LookPath("kilo"); err == nil {
		candidates = append(candidates, p)
	}
	candidates = append(candidates,
		"/data/user/0/ai.picodev/files/usr/bin/kilo",
		filepath.Join(m.HomeDir, ".kilo", "bin", "kilo"),
		filepath.Join(m.HomeDir, ".local", "bin", "kilo"),
		filepath.Join(m.HomeDir, ".bun", "bin", "kilo"),
		filepath.Join(m.HomeDir, ".npm-global", "bin", "kilo"),
		"/usr/local/bin/kilo",
		"/usr/bin/kilo",
	)
	if runtime.GOOS == "darwin" {
		// Homebrew on Apple silicon; an editor started from the Dock often has it missing from PATH
		candidates = append(candidates, "/opt/homebrew/bin/kilo")
	}
	for _, c := range candidates {
		if !strings.Contains(c, "/") {
			if p, err := exec.LookPath(c); err == nil {
				return p, nil
			}
			continue
		}
		if fi, err := os.Stat(c); err == nil && !fi.IsDir() {
			return c, nil
		}
	}
	return "", fmt.Errorf("%w (install it with `curl -fsSL https://kilo.ai/v2/install | bash`, or pass --kilo-bin)", errNotInstalled)
}

// errNotInstalled: ResolveBinary found no kilo. A start that failed with it is stale once kilo is there.
var errNotInstalled = errors.New("kilo not found")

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

// glibcInterp reports whether bin is an ELF executable that asks for the glibc loader (the official Linux build).
func glibcInterp(bin string) bool {
	f, err := elf.Open(bin)
	if err != nil {
		return false
	}
	defer f.Close()
	for _, p := range f.Progs {
		if p.Type == elf.PT_INTERP {
			buf := make([]byte, p.Filesz)
			if _, err := p.ReadAt(buf, 0); err == nil {
				return strings.Contains(string(buf), "ld-linux")
			}
		}
	}
	return false
}

// isScriptFile reports whether bin starts with a #! shebang (an npm JS shim rather than a native binary).
func isScriptFile(bin string) bool {
	f, err := os.Open(bin)
	if err != nil {
		return false
	}
	defer f.Close()
	buf := make([]byte, 2)
	n, _ := f.Read(buf)
	return n == 2 && buf[0] == '#' && buf[1] == '!'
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

// findNpm locates an npm executable, checking Termux's PREFIX/bin first.
func findNpm(prefix string) string {
	if prefix != "" {
		p := filepath.Join(prefix, "bin", "npm")
		if fi, err := os.Stat(p); err == nil && !fi.IsDir() {
			return p
		}
	}
	if p, err := exec.LookPath("npm"); err == nil {
		return p
	}
	if fi, err := os.Stat("/data/user/0/ai.picodev/files/usr/bin/npm"); err == nil && !fi.IsDir() {
		return "/data/user/0/ai.picodev/files/usr/bin/npm"
	}
	return ""
}

// nativeKiloBinary resolves the platform binary behind the npm package's JS shim (bin/kilo).
//
// The shim picks the package from os.platform(), which is "android" on Termux, while npm was told --os=linux, so it
// looks for @kilocode/cli-android-arm64 and fails; even if it found the native ELF, spawn() cannot run it because
// Android has no glibc loader. Resolve the real package ourselves and let command() start it through the app's
// glibc loader. The co-located tree-sitter WASMs are passed through KILO_TREE_SITTER_WASM_DIR (as the shim does).
func nativeKiloBinary(bin string) string {
	real, err := filepath.EvalSymlinks(bin)
	if err != nil {
		real = bin
	}
	dir := filepath.Dir(real)
	if fi, err := os.Stat(filepath.Join(dir, ".kilo")); err == nil && !fi.IsDir() {
		return filepath.Join(dir, ".kilo")
	}
	if p := strings.TrimSpace(os.Getenv("KILO_BIN_PATH")); p != "" {
		if fi, err := os.Stat(p); err == nil && !fi.IsDir() {
			return p
		}
	}
	goos := runtime.GOOS
	if goos == "android" {
		goos = "linux"
	}
	arch := ""
	switch runtime.GOARCH {
	case "arm64":
		arch = "arm64"
	case "amd64":
		arch = "x64"
	}
	if arch == "" {
		return ""
	}
	base := "@kilocode/cli-" + goos + "-" + arch
	names := []string{base}
	if arch == "x64" {
		names = append(names, base+"-baseline", base+"-musl", base+"-baseline-musl")
	} else {
		names = append(names, base+"-musl")
	}
	try := func(root string) string {
		for _, name := range names {
			p := filepath.Join(root, "node_modules", filepath.FromSlash(name), "bin", "kilo")
			if fi, err := os.Stat(p); err == nil && !fi.IsDir() {
				return p
			}
		}
		return ""
	}
	// npm keeps the optional platform package in the CLI package's own node_modules/@kilocode.
	if p := try(filepath.Dir(dir)); p != "" {
		return p
	}
	current := dir
	for i := 0; i < 8; i++ {
		if p := try(current); p != "" {
			return p
		}
		parent := filepath.Dir(current)
		if parent == current {
			break
		}
		current = parent
	}
	return ""
}

// command builds the exec.Cmd for bin. On Android (Termux) the official OpenCode build needs glibc, which Android
// does not have: like the app's Claude Code launcher, it is started through the glibc loader the app bundles
// ($PREFIX/glibc/lib), without termux-exec preloaded (a bionic library cannot load into a glibc process).
func (m *Manager) command(ctx context.Context, bin string, args ...string) (*exec.Cmd, error) {
	prefix := m.termuxPrefix()
	target := bin
	var extraEnv []string
	if isScriptFile(bin) {
		if native := nativeKiloBinary(bin); native != "" {
			target = native
			wasmDir := filepath.Join(filepath.Dir(native), "tree-sitter")
			if fi, err := os.Stat(filepath.Join(wasmDir, "tree-sitter.wasm")); err == nil && !fi.IsDir() {
				extraEnv = append(extraEnv, "KILO_TREE_SITTER_WASM_DIR="+wasmDir)
			}
		}
	}
	var cmd *exec.Cmd
	shim := ""
	if prefix != "" && glibcInterp(target) {
		lib := filepath.Join(prefix, "glibc", "lib")
		loader := filepath.Join(lib, "ld-linux-aarch64.so.1")
		if runtime.GOARCH == "amd64" {
			loader = filepath.Join(lib, "ld-linux-x86-64.so.2")
			// Android's x86_64 seccomp filter blocks syscalls glibc and Bun use there (access, mkdir, rename…): the
			// app's shim rewrites them (scripts/x86_64-glibc in the app's repo). arm64 has no such syscalls.
			shim = filepath.Join(lib, "libpicodev_sigsys.so")
			if _, err := os.Stat(shim); err != nil {
				return nil, fmt.Errorf("kilo needs the app's x86_64 glibc shim, which is missing (%s): reopen the app to restore it", shim)
			}
		}
		if _, err := os.Stat(loader); err != nil {
			return nil, fmt.Errorf("kilo needs glibc, but the app's glibc runtime is missing (%s): reopen the app to restore it", loader)
		}
		cmd = exec.CommandContext(ctx, loader, append([]string{"--library-path", lib, target}, args...)...)
	} else if isScriptFile(target) {
		// npm-installed CLIs are often `#!/usr/bin/env node` scripts; /usr/bin/env does not exist on Android.
		nodeBin := findNode(prefix)
		if nodeBin == "" {
			return nil, errors.New("Kilo CLI is a Node.js script, but node was not found on this device")
		}
		cmd = exec.CommandContext(ctx, nodeBin, append([]string{target}, args...)...)
	} else {
		cmd = exec.CommandContext(ctx, target, args...)
	}
	procgroup.HideConsole(cmd)
	env := make([]string, 0, len(os.Environ())+6)
	if shim != "" {
		env = append(env, "LD_AUDIT="+shim)
	}
	hasTmp := false
	for _, e := range os.Environ() {
		if prefix != "" && strings.HasPrefix(e, "LD_PRELOAD=") || shim != "" && strings.HasPrefix(e, "LD_AUDIT=") {
			continue
		}
		if strings.HasPrefix(e, "KILO_TREE_SITTER_WASM_DIR=") {
			continue
		}
		if strings.HasPrefix(e, "TMPDIR=") && len(e) > len("TMPDIR=") {
			hasTmp = true
		}
		env = append(env, e)
	}
	// Android has no /tmp; OpenCode keeps its temp files in $TMPDIR
	if !hasTmp && prefix != "" {
		env = append(env, "TMPDIR="+filepath.Join(prefix, "tmp"))
	}
	env = append(env, extraEnv...)
	cmd.Env = env
	return cmd, nil
}

// Version runs `kilo --version` (cached until the binary changes).
func (m *Manager) Version(bin string) string {
	fi, err := os.Stat(bin)
	if err != nil {
		return ""
	}
	m.verMu.Lock()
	defer m.verMu.Unlock()
	if m.verBin == bin && m.verModTime.Equal(fi.ModTime()) && m.verSize == fi.Size() && m.version != "" {
		return m.version
	}
	ctx, cancel := context.WithTimeout(context.Background(), 20*time.Second)
	defer cancel()
	cmd, err := m.command(ctx, bin, "--version")
	if err != nil {
		return ""
	}
	out, err := cmd.Output()
	if err != nil {
		return ""
	}
	v := strings.TrimSpace(strings.TrimPrefix(strings.TrimSpace(string(out)), "kilo"))
	m.verBin, m.verModTime, m.verSize, m.version = bin, fi.ModTime(), fi.Size(), strings.TrimSpace(v)
	return m.version
}

func randomHex(n int) string {
	b := make([]byte, n)
	_, _ = rand.Read(b)
	return hex.EncodeToString(b)
}

// A browser sends cookies to every port on a host. Give the Android server a
// separate loopback IP so its session cookie stays off other apps' localhost
// services. Authentication is still required on that address.
func freeAddress() (*net.TCPAddr, error) {
	host := "127.0.0.1"
	if runtime.GOOS == "android" {
		var suffix [3]byte
		if _, err := rand.Read(suffix[:]); err != nil {
			return nil, err
		}
		host = net.IPv4(127, 1+suffix[0]%254, suffix[1], suffix[2]).String()
	}
	l, err := net.Listen("tcp4", host+":0")
	if err != nil && host != "127.0.0.1" {
		// Some kernels configure only the primary loopback address.
		l, err = net.Listen("tcp4", "127.0.0.1:0")
	}
	if err != nil {
		return nil, err
	}
	defer l.Close()
	return l.Addr().(*net.TCPAddr), nil
}

// running reports a live process (caller holds mu).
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

// Running reports whether the server process is up.
func (m *Manager) Running() bool {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.runningLocked() && m.starting == nil
}

func (m *Manager) addLog(line string) {
	m.mu.Lock()
	defer m.mu.Unlock()
	// the password is printed at start; it never leaves the bridge
	lower := strings.ToLower(line)
	if strings.Contains(lower, "password") || strings.Contains(lower, "token") ||
		strings.Contains(lower, "secret") || strings.Contains(lower, "api_key") ||
		strings.Contains(lower, "authorization") || strings.Contains(lower, "/auth/connect/") {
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

// Ensure starts the server when it is not running and waits until it answers.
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
	bin, err := m.ResolveBinary()
	if err != nil {
		return err
	}
	if err := m.writeConfig(); err != nil {
		return fmt.Errorf("writing the OpenCode config: %w", err)
	}
	addr, err := freeAddress()
	if err != nil {
		return err
	}
	password := randomHex(24)
	cmd, err := m.command(context.Background(), bin, "serve", "--hostname", addr.IP.String(), "--port", fmt.Sprint(addr.Port))
	if err != nil {
		return err
	}
	dir := m.WorkspaceDir
	fi, err := os.Stat(dir)
	if dir == "" || err != nil || fi == nil || !fi.IsDir() {
		dir = m.HomeDir
	}
	cmd.Dir = dir
	cmd.Env = append(cmd.Env,
		// Modern OpenCode prefers KILO_PASSWORD over its legacy name.
		"KILO_PASSWORD="+password,
		"KILO_SERVER_PASSWORD="+password,
		"KILO_CONFIG="+m.configPath(),
		"KILO_DISABLE_AUTOUPDATE=1",
	)
	procgroup.Setup(cmd)
	out, err := cmd.StdoutPipe()
	if err != nil {
		return err
	}
	cmd.Stderr = cmd.Stdout
	if err := cmd.Start(); err != nil {
		return fmt.Errorf("starting kilo: %w", err)
	}
	exited := make(chan struct{})
	go func() {
		sc := bufio.NewScanner(out)
		sc.Buffer(make([]byte, 64<<10), 1<<20)
		for sc.Scan() {
			m.addLog(sc.Text())
		}
	}()
	go func() {
		_ = cmd.Wait()
		close(exited)
	}()

	m.mu.Lock()
	m.toolNames = nil
	m.recentExits = [64]string{}
	m.commands.Disconnect(true)
	m.cmd, m.exited, m.address, m.password, m.startedAt = cmd, exited, addr.String(), password, time.Now()
	m.mu.Unlock()

	deadline := time.Now().Add(startTimeout)
	client := &http.Client{Timeout: 3 * time.Second}
	for time.Now().Before(deadline) {
		select {
		case <-exited:
			return fmt.Errorf("kilo exited while starting: %s", strings.Join(m.recentLogs(6), " | "))
		default:
		}
		// Kilo's readiness endpoint is /api/health (unlike OpenCode it has no /api/info; that route 404s).
		req, rerr := http.NewRequest(http.MethodGet, "http://"+addr.String()+"/api/health", nil)
		if rerr != nil {
			time.Sleep(300 * time.Millisecond)
			continue
		}
		req.SetBasicAuth("kilo", password)
		if resp, err := client.Do(req); err == nil {
			_, _ = io.Copy(io.Discard, resp.Body)
			resp.Body.Close()
			if resp.StatusCode == http.StatusOK {
				// The web UI is part of serve even if the Browser action is never used.
				// A build ignoring the password must not stay up on a shared device.
				if !requiresAuthentication(context.Background(), "http://"+addr.String()) {
					m.Stop()
					return errors.New("could not confirm that OpenCode requires authentication")
				}
				// what its sessions wait for and how their runs end, for the app's notifications (attention.go)
				go m.watchEvents(addr.String(), password, exited)
				return nil
			}
		}
		time.Sleep(300 * time.Millisecond)
	}
	m.Stop()
	return errors.New("kilo did not start in time")
}

// Stop ends the server and everything it started (shells, MCP servers).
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
}

// StopAll is called when the bridge shuts down.
func (m *Manager) StopAll() { m.Stop() }

func (m *Manager) target() (*url.URL, string) {
	m.mu.Lock()
	defer m.mu.Unlock()
	return &url.URL{Scheme: "http", Host: m.address}, m.password
}

// Call makes one request to the OpenCode API (path starts with /api/), starting the server if needed.
func (m *Manager) Call(ctx context.Context, method, path string, body interface{}, out interface{}) error {
	if err := m.Ensure(ctx); err != nil {
		return err
	}
	base, password := m.target()
	var rd io.Reader
	if body != nil {
		b, err := json.Marshal(body)
		if err != nil {
			return err
		}
		rd = strings.NewReader(string(b))
	}
	req, err := http.NewRequestWithContext(ctx, method, base.String()+path, rd)
	if err != nil {
		return err
	}
	req.SetBasicAuth("kilo", password)
	if body != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	resp, err := (&http.Client{Timeout: 30 * time.Second}).Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	data, _ := io.ReadAll(io.LimitReader(resp.Body, 32<<20))
	if resp.StatusCode >= 300 {
		return fmt.Errorf("kilo %s %s: HTTP %d %s", method, path, resp.StatusCode, strings.TrimSpace(string(data)))
	}
	if out != nil && len(data) > 0 {
		return json.Unmarshal(data, out)
	}
	return nil
}

// ServeHTTP routes /api/kilo/.
//
//	GET  /api/kilo/status             installed? version, binary, server running, recent log lines
//	POST /api/kilo/start              start the server (no-op when running)
//	POST /api/kilo/restart            restart the server (reloads providers and config)
//	POST /api/kilo/web                one-time browser sign-in for the managed server
//	GET|POST /api/kilo/custom-providers, PUT|DELETE /api/kilo/custom-providers/{id}
//	POST /api/kilo/oauth-callback {"url"}    finishes a browser sign-in that came back to 127.0.0.1 (server mode)
//	GET  /api/kilo/credentials       saved accounts per provider (active or not), without their secrets
//	GET  /api/kilo/mcp; PUT|DELETE /api/kilo/mcp/{name}   MCP servers kept in the bridge's OpenCode config
//	POST /api/kilo/reload             rewrite the config and make a running server pick it up
//	GET  /api/kilo/cli/job; POST /api/kilo/cli/{install|update}   install or update OpenCode (~/.kilo/bin)
//	POST /api/kilo/custom-providers/fetch-models   {"kind","base_url","api_key"|"id"} → an endpoint's models and what each can do
//	*    /api/kilo/x/{path}           relayed to OpenCode's /api/{path} (SSE included: /x/event)
//	*    /api/kilo/root/{path}        relayed to OpenCode's standard API at the server root (e.g. /root/session, /root/event)
func (m *Manager) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	path := strings.TrimPrefix(r.URL.Path, "/api/kilo")
	switch {
	case path == "/commands" && r.Method == http.MethodGet:
		m.commands.ServeHTTP(w, r)
	case path == "/x" || strings.HasPrefix(path, "/x/"):
		m.proxy(w, r, strings.TrimPrefix(path, "/x"), false)
	case path == "/root" || strings.HasPrefix(path, "/root/"):
		m.proxy(w, r, strings.TrimPrefix(path, "/root"), true)
	case path == "/status" && r.Method == http.MethodGet:
		m.handleStatus(w, r)
	case path == "/web" && r.Method == http.MethodPost:
		m.handleWeb(w, r)
	case path == "/start" && r.Method == http.MethodPost:
		if err := m.Ensure(r.Context()); err != nil {
			writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": err.Error()})
			return
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true})
	case path == "/restart" && r.Method == http.MethodPost:
		m.Stop()
		if err := m.Ensure(r.Context()); err != nil {
			writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": err.Error()})
			return
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true})
	case path == "/oauth-callback" && r.Method == http.MethodPost:
		m.handleOAuthCallback(w, r)
	case path == "/credentials" && r.Method == http.MethodGet:
		m.handleCredentials(w, r)
	case path == "/crew":
		m.handleCrew(w, r)
	case path == "/mcp" || strings.HasPrefix(path, "/mcp/"):
		m.handleMcp(w, r, strings.Trim(strings.TrimPrefix(path, "/mcp"), "/"))
	case path == "/reload" && r.Method == http.MethodPost:
		m.handleReload(w, r)
	case path == "/cli/job" || strings.HasPrefix(path, "/cli/"):
		m.handleInstall(w, r, strings.TrimPrefix(path, "/cli/"))
	case path == "/custom-providers/fetch-models" && r.Method == http.MethodPost:
		m.handleFetchModels(w, r)
	case path == "/custom-providers" || strings.HasPrefix(path, "/custom-providers/"):
		m.handleCustomProviders(w, r, strings.Trim(strings.TrimPrefix(path, "/custom-providers"), "/"))
	default:
		writeJSON(w, http.StatusNotFound, map[string]interface{}{"success": false, "error": "unknown kilo endpoint"})
	}
}

func (m *Manager) handleStatus(w http.ResponseWriter, r *http.Request) {
	resp := map[string]interface{}{"success": true}
	bin, err := m.ResolveBinary()
	if err != nil {
		resp["installed"] = false
		if !errors.Is(err, errNotInstalled) {
			resp["error"] = err.Error()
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
	// "kilo not found" from a start before it was installed is not true any more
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
	writeJSON(w, http.StatusOK, resp)
}

// proxy relays one request to the OpenCode server, adding its password. Streams (the event stream) are flushed as
// they come.
func (m *Manager) proxy(w http.ResponseWriter, r *http.Request, rest string, root bool) {
	// Prevent path traversal / escape from /api: clean and reject any ".." segment.
	if strings.Contains(rest, "..") {
		writeJSON(w, http.StatusBadRequest, map[string]interface{}{"success": false, "error": "invalid path"})
		return
	}
	cleaned := path.Clean("/" + strings.TrimPrefix(rest, "/"))
	if cleaned == "/" {
		cleaned = ""
	}
	if strings.Contains(cleaned, "..") {
		writeJSON(w, http.StatusBadRequest, map[string]interface{}{"success": false, "error": "invalid path"})
		return
	}
	rest = cleaned
	if err := m.Ensure(r.Context()); err != nil {
		writeJSON(w, http.StatusServiceUnavailable, map[string]interface{}{"success": false, "error": err.Error(), "kilo_unavailable": true})
		return
	}
	base, password := m.target()
	// the app's chat screen asks for previews of big tool outputs in a message list (messages_preview.go): the
	// parameter is the bridge's, OpenCode never sees it (v2 preview parsing only; root answers a bare array)
	previews := !root && r.Method == http.MethodGet && messageListPath.MatchString(rest) && r.URL.Query().Get("picodev_preview") == "1"
	apiPrefix := "/api"
	if root {
		apiPrefix = ""
	}
	rp := &httputil.ReverseProxy{
		Rewrite: func(pr *httputil.ProxyRequest) {
			pr.Out.URL.Scheme = base.Scheme
			pr.Out.URL.Host = base.Host
			pr.Out.URL.Path = apiPrefix + rest
			pr.Out.URL.RawPath = ""
			pr.Out.Host = base.Host
			if previews {
				q := pr.Out.URL.Query()
				q.Del("picodev_preview")
				pr.Out.URL.RawQuery = q.Encode()
				// a plain answer, so it can be cut
				pr.Out.Header.Del("Accept-Encoding")
			}
			// none of the bridge's own headers (its secret token header included) reach OpenCode
			for name := range pr.Out.Header {
				ln := strings.ToLower(name)
				if strings.HasPrefix(ln, "x-ag") || ln == "authorization" || ln == "cookie" || ln == "origin" || ln == "referer" {
					pr.Out.Header.Del(name)
				}
			}
			pr.Out.SetBasicAuth("kilo", password)
		},
		FlushInterval: -1,
		ModifyResponse: func(resp *http.Response) error {
			if previews {
				return previewResponse(resp)
			}
			return nil
		},
		ErrorHandler: func(w http.ResponseWriter, r *http.Request, err error) {
			if errors.Is(err, context.Canceled) {
				return
			}
			writeJSON(w, http.StatusBadGateway, map[string]interface{}{"success": false, "error": "OpenCode did not answer: " + err.Error(), "kilo_unavailable": true})
		},
	}
	rp.ServeHTTP(w, r)
}

func writeJSON(w http.ResponseWriter, code int, v interface{}) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(code)
	_ = json.NewEncoder(w).Encode(v)
}
