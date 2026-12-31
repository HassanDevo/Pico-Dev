// Package freebuff runs the Freebuff CLI (npm freebuff) for the app.
//
// Freebuff is an npm-installed coding agent that runs with no API key. The bridge installs and updates it with
// npm, exposes its status, and runs prompts through the CLI.
package freebuff

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"os"
	"bufio"
	"os/exec"
	"path/filepath"
	"runtime"
	"strings"
	"sync"
	"time"

	"gemini-server/pkg/cliutil"
	"gemini-server/pkg/commands"
	"gemini-server/pkg/procgroup"
)

var errNotInstalled = errors.New("freebuff is not installed (install it in the app)")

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


type cachedVersion struct {
	mod     time.Time
	version string
}

type Manager struct {
	HomeDir      string
	WorkspaceDir string
	BinPath      string

	commands commands.Tracker

	mu    sync.Mutex
	jobMu sync.Mutex
	job   *installJob

	verMu  sync.Mutex
	vers   map[string]cachedVersion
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
		vers:         make(map[string]cachedVersion),
	}
}

func (m *Manager) ResolveBinary() (string, error) {
	candidates := []string{}
	if m.BinPath != "" {
		candidates = append(candidates, m.BinPath)
	}
	if env := os.Getenv("FREEBUFF_BIN"); env != "" {
		candidates = append(candidates, env)
	}
	if p, err := exec.LookPath("freebuff"); err == nil {
		candidates = append(candidates, p)
	}
	candidates = append(candidates,
		filepath.Join(m.HomeDir, ".npm-global", "bin", "freebuff"),
		filepath.Join(m.HomeDir, ".local", "bin", "freebuff"),
		"/usr/local/bin/freebuff",
		"/usr/bin/freebuff",
	)
	for _, c := range candidates {
		if fi, err := os.Stat(c); err == nil && !fi.IsDir() {
			return c, nil
		}
	}
	return "", fmt.Errorf("%w", errNotInstalled)
}

func (m *Manager) Installed() bool {
	_, err := m.ResolveBinary()
	return err == nil
}

func (m *Manager) Version(bin string) string {
	if bin == "" {
		b, err := m.ResolveBinary()
		if err != nil {
			return ""
		}
		bin = b
	}
	fi, err := os.Stat(bin)
	if err != nil {
		return ""
	}
	m.verMu.Lock()
	c, ok := m.vers[bin]
	m.verMu.Unlock()
	if ok && c.mod.Equal(fi.ModTime()) {
		return c.version
	}
	ctx, cancel := context.WithTimeout(context.Background(), 20*time.Second)
	defer cancel()
	cmd := exec.CommandContext(ctx, "node", bin, "--version")
	out, err := cmd.Output()
	v := ""
	if err == nil {
		v = strings.TrimSpace(string(out))
	} else {
		cmd2 := exec.CommandContext(ctx, bin, "--version")
		if out2, err2 := cmd2.Output(); err2 == nil {
			v = strings.TrimSpace(string(out2))
		}
	}
	// npm fallback
	if v == "" {
		cmd3 := exec.CommandContext(ctx, "npm", "ls", "-g", "freebuff", "--depth=0", "--json")
		if out3, err3 := cmd3.Output(); err3 == nil {
			var parsed struct {
				Dependencies map[string]struct {
					Version string `json:"version"`
				} `json:"dependencies"`
			}
			if json.Unmarshal(out3, &parsed) == nil {
				if d, ok := parsed.Dependencies["freebuff"]; ok {
					v = d.Version
				}
			}
		}
	}
	m.verMu.Lock()
	m.vers[bin] = cachedVersion{mod: fi.ModTime(), version: v}
	m.verMu.Unlock()
	return v
}

func (m *Manager) CheckRelease(ctx context.Context) cliutil.Release {
	bin, err := m.ResolveBinary()
	if err != nil {
		return cliutil.Release{State: "absent"}
	}
	current := m.Version(bin)
	// latest from npm
	latest := ""
	cmd := exec.CommandContext(ctx, "npm", "view", "freebuff", "version")
	if out, err := cmd.Output(); err == nil {
		latest = strings.TrimSpace(string(out))
	}
	if current == "" || latest == "" {
		return cliutil.Release{State: "installed", Current: current}
	}
	return cliutil.Versions(current, latest)
}

func (m *Manager) Running() bool { return false }

func (m *Manager) StopAll() {}

func (m *Manager) npmPath() string {
	if p, err := exec.LookPath("npm"); err == nil {
		return p
	}
	return "npm"
}

func (m *Manager) nodeOK() error {
	if _, err := exec.LookPath("node"); err != nil {
		// try termux
		if _, err2 := os.Stat("/data/user/0/ai.picodev/files/usr/bin/node"); err2 != nil {
			return errors.New("nodejs is not installed")
		}
	}
	if _, err := exec.LookPath("npm"); err != nil {
		return errors.New("npm is not installed")
	}
	return nil
}

func (m *Manager) runNpm(ctx context.Context, job *installJob, args ...string) error {
	if err := m.nodeOK(); err != nil {
		return err
	}
	cmd := exec.CommandContext(ctx, m.npmPath(), args...)
	procgroup.HideConsole(cmd)
	out, err := cmd.StdoutPipe()
	if err != nil {
		return err
	}
	cmd.Stderr = cmd.Stdout
	if err := cmd.Start(); err != nil {
		return err
	}
	sc := bufio.NewScanner(out)
	sc.Buffer(make([]byte, 64<<10), 1<<20)
	for sc.Scan() {
		job.logf("%s", sc.Text())
	}
	return cmd.Wait()
}

func writeJSON(w http.ResponseWriter, code int, v interface{}) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(code)
	_ = json.NewEncoder(w).Encode(v)
}
func (m *Manager) handleStatus(w http.ResponseWriter, r *http.Request) {
	resp := map[string]interface{}{"success": true}
	bin, err := m.ResolveBinary()
	if err != nil {
		resp["installed"] = false
		resp["error"] = err.Error()
	} else {
		resp["installed"] = true
		resp["binary"] = bin
		resp["version"] = m.Version(bin)
	}
	resp["running"] = false
	m.mu.Lock()
	starting := false
	_ = starting
	m.mu.Unlock()
	writeJSON(w, http.StatusOK, resp)
}

func (m *Manager) handleInstall(w http.ResponseWriter, r *http.Request, action string) {
	if r.Method == http.MethodGet && action == "uninstall-info" {
		bin, _ := m.ResolveBinary()
		info := map[string]interface{}{"installed": bin != ""}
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
		switch action {
		case "uninstall":
			err = m.runNpm(ctx, nj, "uninstall", "-g", "freebuff")
		case "update":
			err = m.runNpm(ctx, nj, "install", "-g", "freebuff@latest", "--force")
		default:
			args := []string{"install", "-g", "freebuff"}
			if runtime.GOOS == "android" {
				args = append(args, "--force")
			}
			err = m.runNpm(ctx, nj, args...)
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

func (m *Manager) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	path := strings.TrimPrefix(r.URL.Path, "/api/freebuff")
	switch {
	case path == "/commands" && r.Method == http.MethodGet:
		m.commands.ServeHTTP(w, r)
	case path == "/status" && r.Method == http.MethodGet:
		m.handleStatus(w, r)
	case path == "/cli/job" || strings.HasPrefix(path, "/cli/"):
		m.handleInstall(w, r, strings.TrimPrefix(path, "/cli/"))
	default:
		writeJSON(w, http.StatusNotFound, map[string]interface{}{"success": false, "error": "unknown freebuff endpoint"})
	}
}
