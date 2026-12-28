package opencode

import (
	"encoding/json"
	"os"
	"os/exec"
	"path/filepath"
	"strconv"
	"strings"
)

// Pico Dev's own MCP endpoints: the local bridge (port from ~/.config/picodev/device-access, 8768 by default) and the
// browser-plugin host next to it. They check X-Device-Id against LocalServerAuth's key, which Deep Reset rotates — any
// server saved before the rotation still carries the old key until it is edited. The bridge heals those headers from the
// current key whenever it reads the saved list, so a rotation never leaves the app's own servers Unauthorized.
// Mirrors the app's McpDeviceId.isAppEndpoint.
var appMcpPaths = map[string]bool{
	"/android": true, "/browser": true, "/extension_developer": true, "/google_flow": true,
	"/jarvis": true, "/language": true, "/mini_app_developer": true, "/network": true,
	"/notes": true, "/pet": true, "/team": true, "/terminal": true, "/theme": true,
}

const defaultAppMcpPort = 8768

// appDeviceAccess reads PORT and TOKEN from the file the app writes for rish/android-su (~/.config/picodev/device-access);
// older installs also keep the key in ~/.picodev_bridge/phone_tools_key.txt.
func (m *Manager) appDeviceAccess() (port int, token string) {
	port = defaultAppMcpPort
	data, err := os.ReadFile(filepath.Join(m.HomeDir, ".config", "picodev", "device-access"))
	if err == nil {
		for _, line := range strings.Split(string(data), "\n") {
			line = strings.TrimSpace(line)
			if v, ok := strings.CutPrefix(line, "TOKEN="); ok && v != "" {
				token = strings.TrimSpace(v)
			} else if v, ok := strings.CutPrefix(line, "PORT="); ok {
				if n, err := strconv.Atoi(strings.TrimSpace(v)); err == nil && n > 0 && n <= 65535 {
					port = n
				}
			}
		}
	}
	if token == "" {
		if b, err := os.ReadFile(filepath.Join(m.HomeDir, ".picodev_bridge", "phone_tools_key.txt")); err == nil {
			token = strings.TrimSpace(string(b))
		}
	}
	return port, token
}

// isAppMcpURL reports whether raw is one of Pico Dev's own loopback MCP endpoints for the given local bridge port.
func isAppMcpURL(raw string, port int) bool {
	u, err := parseHTTPURL(raw)
	if err != nil || u.scheme != "http" || u.hasUser || u.fragment != "" {
		return false
	}
	if u.host != "127.0.0.1" && !strings.EqualFold(u.host, "localhost") {
		return false
	}
	if u.port == strconv.Itoa(port) {
		return appMcpPaths[u.path]
	}
	if u.port == strconv.Itoa(port+100) && u.path == "/mcp" {
		for _, part := range strings.Split(u.query, "&") {
			if strings.HasPrefix(part, "extension=") && len(part) > len("extension=") {
				return true
			}
		}
	}
	return false
}

// tiny URL split (net/url normalizes host case differently for some inputs; the app matches raw host and path)
type parsedHTTPURL struct {
	scheme, user, host, port, path, query, fragment string
	hasUser                                         bool
}

func parseHTTPURL(raw string) (parsedHTTPURL, error) {
	var p parsedHTTPURL
	s := strings.TrimSpace(raw)
	i := strings.Index(s, "://")
	if i <= 0 {
		return p, os.ErrInvalid
	}
	p.scheme = strings.ToLower(s[:i])
	rest := s[i+3:]
	if j := strings.IndexByte(rest, '#'); j >= 0 {
		p.fragment, rest = rest[j+1:], rest[:j]
	}
	if j := strings.IndexByte(rest, '?'); j >= 0 {
		p.query, rest = rest[j+1:], rest[:j]
	}
	if j := strings.IndexByte(rest, '/'); j >= 0 {
		p.path, rest = rest[j:], rest[:j]
	}
	if at := strings.LastIndexByte(rest, '@'); at >= 0 {
		p.user, p.hasUser, rest = rest[:at], true, rest[at+1:]
	}
	if strings.HasPrefix(rest, "[") {
		if end := strings.IndexByte(rest, ']'); end > 0 {
			p.host = rest[1:end]
			if strings.HasPrefix(rest[end+1:], ":") {
				p.port = rest[end+2:]
			}
			return p, nil
		}
	}
	if colon := strings.LastIndexByte(rest, ':'); colon >= 0 {
		p.host, p.port = rest[:colon], rest[colon+1:]
	} else {
		p.host = rest
	}
	return p, nil
}

// healMcpDeviceIDs rewrites every stale/duplicate X-Device-Id on the app's own MCP endpoints to token; changed says the
// stored map differs from what was read and should be saved. Entries of other servers are left byte-for-byte alone.
func healMcpDeviceIDs(servers map[string]json.RawMessage, port int, token string) bool {
	if token == "" {
		return false
	}
	changed := false
	for name, raw := range servers {
		var entry map[string]interface{}
		if err := json.Unmarshal(raw, &entry); err != nil || entry == nil {
			continue
		}
		if kind, _ := entry["type"].(string); kind != "" && kind != "remote" {
			continue
		}
		target, _ := entry["url"].(string)
		if !isAppMcpURL(target, port) {
			continue
		}
		headers, _ := entry["headers"].(map[string]interface{})
		need := headers == nil
		if headers != nil {
			count, canonical := 0, false
			for k, v := range headers {
				if strings.EqualFold(k, "X-Device-Id") {
					count++
					if k == "X-Device-Id" {
						canonical = true
					}
					if s, _ := v.(string); s != token {
						need = true
					}
				}
			}
			if count != 1 || !canonical {
				need = true
			}
		}
		if !need {
			continue
		}
		if headers == nil {
			headers = map[string]interface{}{}
		}
		for k := range headers {
			if strings.EqualFold(k, "X-Device-Id") {
				delete(headers, k)
			}
		}
		headers["X-Device-Id"] = token
		entry["headers"] = headers
		b, err := json.Marshal(entry)
		if err != nil {
			continue
		}
		servers[name] = b
		changed = true
	}
	return changed
}

// adaptLocalMcp prepares local stdio MCP servers for Android in the generated OpenCode config (never saved to
// mcp_servers.json): OpenCode is a glibc process, so it cannot carry Termux's bionic libtermux-exec in LD_PRELOAD
// itself — its npx/uvx children need it to start scripts whose shebang is #!/usr/bin/env node (Android has no
// /usr/bin/env, Termux's env is $PREFIX/bin/env). The per-server "environment" reaches only that child.
func (m *Manager) adaptLocalMcp(servers map[string]json.RawMessage) {
	prefix := m.termuxPrefix()
	if prefix == "" {
		return
	}
	ldPreload := filepath.Join(prefix, "lib", "libtermux-exec.so")
	if _, err := os.Stat(ldPreload); err != nil {
		alt := filepath.Join(prefix, "lib", "libtermux-exec-ld-preload.so")
		if _, err2 := os.Stat(alt); err2 == nil {
			ldPreload = alt
		} else {
			ldPreload = ""
		}
	}
	godot := m.ensureGodotWrapper(prefix)
	for name, raw := range servers {
		var entry map[string]interface{}
		if err := json.Unmarshal(raw, &entry); err != nil || entry == nil {
			continue
		}
		if kind, _ := entry["type"].(string); kind != "local" && !(kind == "" && entry["command"] != nil) {
			continue
		}
		args, _ := entry["command"].([]interface{})
		if len(args) == 0 {
			continue
		}
		cmd0, _ := args[0].(string)
		if cmd0 == "" {
			continue
		}
		env, _ := entry["environment"].(map[string]interface{})
		changed := false
		setEnv := func(k, v string) {
			if env == nil {
				env = map[string]interface{}{}
			}
			if _, exists := env[k]; exists {
				return
			}
			env[k] = v
			changed = true
		}
		if ldPreload != "" && m.mcpNeedsTermuxExec(cmd0) {
			setEnv("LD_PRELOAD", ldPreload)
		}
		if godot != "" && mcpIsGodot(args) {
			setEnv("GODOT_PATH", godot)
		}
		if !changed {
			continue
		}
		entry["environment"] = env
		b, err := json.Marshal(entry)
		if err != nil {
			continue
		}
		servers[name] = b
	}
}

// mcpIsGodot reports whether the command line is a Godot MCP server (npx …godot-mcp…, godot-mcp, …).
func mcpIsGodot(command []interface{}) bool {
	for _, a := range command {
		if s, _ := a.(string); strings.Contains(strings.ToLower(s), "godot") {
			return true
		}
	}
	return false
}

// mcpNeedsTermuxExec: wrappers/scripts (npx, npm, uvx, uv, node…) need termux-exec's path rewriting; a glibc ELF
// (Claude Code, Godot, OpenCode itself) must not load the bionic library.
func (m *Manager) mcpNeedsTermuxExec(cmd string) bool {
	path := cmd
	if !strings.Contains(cmd, "/") {
		found, err := exec.LookPath(cmd)
		if err != nil {
			return true
		}
		path = found
	}
	return !glibcInterp(path)
}

// ensureGodotWrapper writes (when a Godot editor is installed) a launcher that drops LD_PRELOAD before starting the
// glibc Godot build and returns its path. godot-mcp looks in GODOT_PATH first, so the server gets the working launcher
// even when an MCP child has termux-exec preloaded.
func (m *Manager) ensureGodotWrapper(prefix string) string {
	prefixBin := filepath.Join(prefix, "bin", "godot")
	localLauncher := filepath.Join(m.HomeDir, ".local", "bin", "godot")
	exists := func(p string) bool {
		fi, err := os.Stat(p)
		return err == nil && !fi.IsDir()
	}
	local, bin := exists(localLauncher), exists(prefixBin)
	if !local && !bin {
		return ""
	}
	dir := filepath.Join(m.HomeDir, ".picodev_bridge", "bin")
	path := filepath.Join(dir, "godot")
	glibcLib := filepath.Join(prefix, "glibc", "lib")
	var b strings.Builder
	b.WriteString("#!" + filepath.Join(prefix, "bin", "bash") + "\n")
	b.WriteString("# Pico Dev: starts Godot without termux-exec's LD_PRELOAD (a bionic library the glibc Godot build cannot load).\n")
	b.WriteString("unset LD_PRELOAD\n")
	b.WriteString("GLIBC_LIB=\"" + glibcLib + "\"\n")
	b.WriteString("LOADER=\"$GLIBC_LIB/ld-linux-aarch64.so.1\"\n")
	b.WriteString("case \"$(uname -m)\" in x86_64|amd64) LOADER=\"$GLIBC_LIB/ld-linux-x86-64.so.2\" ;; esac\n")
	loaderRun := func(target string) string {
		var s strings.Builder
		s.WriteString("if [ ! -x \"$LOADER\" ]; then echo \"Godot's glibc loader is missing ($LOADER). Reopen Pico Dev to restore it.\" >&2; exit 127; fi\n")
		shim := filepath.Join(glibcLib, "libpicodev_sigsys.so")
		if _, err := os.Stat(shim); err == nil {
			s.WriteString("case \"$(uname -m)\" in x86_64|amd64) export LD_AUDIT=\"" + shim + "\" ;; esac\n")
		}
		s.WriteString("exec \"$LOADER\" --library-path \"$GLIBC_LIB\" " + target + " \"$@\"\n")
		return s.String()
	}
	if local {
		b.WriteString("if [ -x \"" + localLauncher + "\" ]; then\n")
		if glibcInterp(localLauncher) {
			b.WriteString(loaderRun("\"" + localLauncher + "\""))
		} else {
			b.WriteString("exec \"" + localLauncher + "\" \"$@\"\n")
		}
		b.WriteString("fi\n")
	}
	if bin {
		b.WriteString("TARGET=\"" + prefixBin + "\"\n")
		b.WriteString("if [ ! -x \"$TARGET\" ]; then echo \"Godot is not installed.\" >&2; exit 127; fi\n")
		if glibcInterp(prefixBin) {
			b.WriteString(loaderRun("\"$TARGET\""))
		} else {
			b.WriteString("exec \"$TARGET\" \"$@\"\n")
		}
	} else {
		b.WriteString("echo \"Godot is not installed.\" >&2\nexit 127\n")
	}
	script := b.String()
	if data, err := os.ReadFile(path); err == nil && string(data) == script {
		return path
	}
	if err := os.MkdirAll(dir, 0700); err != nil {
		return ""
	}
	tmp := path + ".tmp"
	if err := os.WriteFile(tmp, []byte(script), 0700); err != nil {
		return ""
	}
	_ = os.Chmod(tmp, 0700)
	if err := os.Rename(tmp, path); err != nil {
		_ = os.Remove(tmp)
		return ""
	}
	return path
}
