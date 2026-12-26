package agy

import (
	"bufio"
	"context"
	"encoding/json"
	"errors"
	"io"
	"net"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"strings"
	"sync"
	"time"

	"github.com/google/uuid"

	"icode-agentd/pkg/procgroup"
)

var (
	googleLoginURLRe   = regexp.MustCompile(`https://accounts\.google\.com/[^\s"'<>]+`)
	actionURLRe        = regexp.MustCompile(`https://[^\s"'<>()]+`)
	statusEmailRe      = regexp.MustCompile(`(?i)signed in as\s+([^\s()]+)`)
	loginSecretParamRe = regexp.MustCompile(`(?i)\b(code|token|access_token|refresh_token|id_token|client_secret|key)=([^&\s"']+)`)
)

type authStatus struct {
	LoggedIn   bool
	AuthMethod string
	Email      string
	HasKey     bool
}

type loginSession struct {
	ID          string `json:"login_id"`
	Method      string `json:"method"`
	State       string `json:"state"`
	Error       string `json:"error,omitempty"`
	ActionURL   string `json:"action_url,omitempty"`
	ManualURL   string `json:"manual_url"`
	cmd         *exec.Cmd
	mu          sync.Mutex
	stdin       io.WriteCloser
	stdinClosed bool
	done        chan struct{}
}

type loginRegistry struct {
	mu       sync.Mutex
	sessions map[string]*loginSession
}

func (m *Manager) geminiDir() string     { return filepath.Join(m.HomeDir, ".gemini") }
func (m *Manager) tokenPath() string     { return filepath.Join(m.geminiDir(), "jetski-standalone-oauth-token") }
func (m *Manager) tokenPaths() []string {
	return []string{
		filepath.Join(m.geminiDir(), "jetski-standalone-oauth-token-unified"),
		m.tokenPath(),
	}
}
func (m *Manager) mcpConfigPath() string { return filepath.Join(m.geminiDir(), "config", "mcp_config.json") }
func (m *Manager) providersPath() string { return filepath.Join(m.geminiDir(), "icode-providers.json") }

func (m *Manager) invalidateAuthCache() {
	m.authMu.Lock()
	m.authStamp = time.Time{}
	m.authMu.Unlock()
}

func (m *Manager) oauthTokenEmail() string {
	for _, p := range m.tokenPaths() {
		data, err := os.ReadFile(p)
		if err != nil {
			continue
		}
		var tok struct {
			IDTokenEmail string `json:"id_token_email"`
			Email        string `json:"email"`
		}
		if json.Unmarshal(data, &tok) != nil {
			continue
		}
		if e := strings.TrimSpace(tok.IDTokenEmail); e != "" {
			return e
		}
		if e := strings.TrimSpace(tok.Email); e != "" {
			return e
		}
	}
	return ""
}

func (m *Manager) hasOAuthToken() bool {
	if m.oauthTokenEmail() != "" {
		return true
	}
	for _, p := range m.tokenPaths() {
		if fi, err := os.Stat(p); err == nil && fi.Size() > 0 {
			return true
		}
	}
	m.authMu.Lock()
	cached := m.authCache.AuthMethod == "google" && m.authCache.LoggedIn
	m.authMu.Unlock()
	return cached
}

func parseLoginStatusEmail(out string) string {
	m := statusEmailRe.FindStringSubmatch(out)
	if len(m) < 2 {
		return ""
	}
	email := strings.TrimSpace(m[1])
	if !strings.Contains(email, "@") {
		return ""
	}
	return email
}

func (m *Manager) checkAuth(ctx context.Context, bin string) authStatus {
	m.authMu.Lock()
	if !m.authStamp.IsZero() && time.Since(m.authStamp) < 15*time.Second {
		cached := m.authCache
		m.authMu.Unlock()
		return cached
	}
	m.authMu.Unlock()

	email := m.oauthTokenEmail()
	hasKey := m.geminiAPIKey() != ""
	oauthOK := false
	statusCtx, cancel := context.WithTimeout(ctx, 5*time.Second)
	cmd := exec.CommandContext(statusCtx, bin, "login", "--status")
	cmd.Env = m.baseEnv()
	if out, err := cmd.Output(); err == nil {
		oauthOK = true
		if email == "" {
			email = parseLoginStatusEmail(string(out))
		}
	}
	cancel()

	st := authStatus{LoggedIn: oauthOK || hasKey, HasKey: hasKey, Email: email, AuthMethod: "none"}
	switch {
	case oauthOK:
		st.AuthMethod = "google"
	case hasKey:
		st.AuthMethod = "gemini-api-key"
	}
	m.authMu.Lock()
	m.authCache = st
	m.authStamp = time.Now()
	m.authMu.Unlock()
	return st
}

func (m *Manager) loginSnapshot(ls *loginSession) loginSession {
	m.logins.mu.Lock()
	defer m.logins.mu.Unlock()
	return loginSession{
		ID:        ls.ID,
		Method:    ls.Method,
		State:     ls.State,
		Error:     ls.Error,
		ActionURL: ls.ActionURL,
		ManualURL: ls.ManualURL,
	}
}

func (m *Manager) cancelAllLogins() {
	m.logins.mu.Lock()
	list := make([]*loginSession, 0, len(m.logins.sessions))
	for id, ls := range m.logins.sessions {
		if ls.State == "pending" {
			ls.State = "cancelled"
		}
		list = append(list, ls)
		delete(m.logins.sessions, id)
	}
	m.logins.mu.Unlock()
	for _, ls := range list {
		stopLoginSession(ls)
	}
}

func stopLoginSession(ls *loginSession) {
	ls.mu.Lock()
	if ls.stdin != nil && !ls.stdinClosed {
		ls.stdinClosed = true
		_ = ls.stdin.Close()
	}
	ls.mu.Unlock()
	if ls.cmd != nil && ls.cmd.Process != nil {
		procgroup.Terminate(ls.cmd.Process.Pid, true)
	}
}

func sanitizeLoginCode(raw string) string {
	s := strings.ReplaceAll(raw, "\r", "")
	s = strings.ReplaceAll(s, "\n", "")
	s = strings.TrimSpace(s)
	if len(s) >= 2 && ((s[0] == '"' && s[len(s)-1] == '"') || (s[0] == '\'' && s[len(s)-1] == '\'')) {
		s = strings.TrimSpace(s[1 : len(s)-1])
	}
	return s
}

func scrubLoginSecrets(s string) string {
	return loginSecretParamRe.ReplaceAllString(s, "$1=REDACTED")
}

func extractLoginError(lines []string) (string, string) {
	var picked string
	for i := len(lines) - 1; i >= 0; i-- {
		line := strings.TrimSpace(lines[i])
		if line == "" {
			continue
		}
		lower := strings.ToLower(line)
		if strings.HasPrefix(line, "Error:") ||
			strings.Contains(lower, "token exchange failed") ||
			strings.Contains(lower, "state mismatch") ||
			strings.Contains(lower, "oauth2:") ||
			strings.Contains(lower, "failed to save") ||
			strings.Contains(lower, "verification is required") {
			picked = line
			break
		}
	}
	if picked == "" {
		for i := len(lines) - 1; i >= 0; i-- {
			if line := strings.TrimSpace(lines[i]); line != "" {
				picked = line
				break
			}
		}
	}
	if picked == "" {
		return "sign-in failed or was cancelled", ""
	}
	picked = strings.TrimSpace(strings.TrimPrefix(picked, "Error:"))
	actionURL := ""
	if rawURL := actionURLRe.FindString(picked); rawURL != "" {
		actionURL = strings.TrimRight(rawURL, ".,;:]")
		picked = strings.Replace(picked, "("+actionURL+")", "", 1)
		picked = strings.Replace(picked, actionURL, "", 1)
		picked = strings.ReplaceAll(picked, "()", "")
		picked = strings.Join(strings.Fields(picked), " ")
		picked = strings.TrimSpace(strings.TrimRight(picked, "(:"))
	}
	picked = scrubLoginSecrets(picked)
	if len(picked) > 360 {
		picked = picked[:360] + "…"
	}
	if picked == "" {
		picked = "Additional verification is required to finish signing in."
	}
	return picked, actionURL
}

func (m *Manager) startLogin(method string) (*loginSession, error) {
	bin, err := m.ResolveBinary()
	if err != nil {
		return nil, err
	}
	m.cancelAllLogins()
	cmd := exec.Command(bin, "login", "--no-browser")
	cmd.Env = m.baseEnv()
	procgroup.Setup(cmd)
	stdin, err := cmd.StdinPipe()
	if err != nil {
		return nil, err
	}
	stdout, err := cmd.StdoutPipe()
	if err != nil {
		_ = stdin.Close()
		return nil, err
	}
	cmd.Stderr = cmd.Stdout
	if err := cmd.Start(); err != nil {
		_ = stdin.Close()
		return nil, err
	}

	ls := &loginSession{
		ID:     uuid.NewString(),
		Method: method,
		State:  "pending",
		cmd:    cmd,
		stdin:  stdin,
		done:   make(chan struct{}),
	}
	urlCh := make(chan string, 1)
	go func() {
		scanner := bufio.NewScanner(stdout)
		scanner.Buffer(make([]byte, 0, 4096), 64*1024)
		found := false
		var tail []string
		for scanner.Scan() {
			line := scanner.Text()
			if !found {
				if match := googleLoginURLRe.FindString(line); match != "" {
					found = true
					urlCh <- match
				}
				continue
			}
			trimmed := strings.TrimSpace(line)
			if trimmed == "" || strings.HasPrefix(strings.ToLower(trimmed), "paste the authorization code") {
				continue
			}
			tail = append(tail, trimmed)
			if len(tail) > 20 {
				tail = tail[len(tail)-20:]
			}
		}
		if !found {
			close(urlCh)
		}
		err := cmd.Wait()
		var loggedErr string
		m.logins.mu.Lock()
		if ls.State == "pending" {
			if err != nil {
				ls.State = "error"
				msg, actionURL := extractLoginError(tail)
				ls.Error = msg
				ls.ActionURL = actionURL
				loggedErr = msg
			} else {
				ls.State = "success"
			}
		}
		m.logins.mu.Unlock()
		if loggedErr != "" {
			m.addLog("agy login: " + loggedErr)
		}
		close(ls.done)
	}()

	select {
	case url, ok := <-urlCh:
		if !ok || url == "" {
			stopLoginSession(ls)
			return nil, errors.New("agy login did not emit an authorization URL")
		}
		ls.ManualURL = url
	case <-time.After(15 * time.Second):
		stopLoginSession(ls)
		return nil, errors.New("timed out waiting for agy login URL")
	}

	m.logins.mu.Lock()
	if m.logins.sessions == nil {
		m.logins.sessions = map[string]*loginSession{}
	}
	m.logins.sessions[ls.ID] = ls
	m.logins.mu.Unlock()
	return ls, nil
}

func (m *Manager) handleLogin(w http.ResponseWriter, r *http.Request, rest string) {
	if rest == "" {
		if r.Method != http.MethodPost {
			writeJSON(w, http.StatusMethodNotAllowed, map[string]interface{}{"success": false, "error": "POST only"})
			return
		}
		var body struct {
			Method string `json:"method"`
		}
		_ = json.NewDecoder(http.MaxBytesReader(w, r.Body, 4096)).Decode(&body)
		if body.Method == "" {
			body.Method = "google"
		}
		ls, err := m.startLogin(body.Method)
		if err != nil {
			writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": err.Error()})
			return
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "login": m.loginSnapshot(ls)})
		return
	}
	parts := strings.Split(rest, "/")
	m.logins.mu.Lock()
	ls := m.logins.sessions[parts[0]]
	m.logins.mu.Unlock()
	if ls == nil {
		writeJSON(w, http.StatusNotFound, map[string]interface{}{"success": false, "error": "unknown login"})
		return
	}
	action := ""
	if len(parts) > 1 {
		action = parts[1]
	}
	switch {
	case action == "" && r.Method == http.MethodGet:
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "login": m.loginSnapshot(ls)})
	case action == "code" && r.Method == http.MethodPost:
		var body struct {
			Code string `json:"code"`
		}
		_ = json.NewDecoder(http.MaxBytesReader(w, r.Body, 8192)).Decode(&body)
		code := sanitizeLoginCode(body.Code)
		if code == "" {
			writeJSON(w, http.StatusBadRequest, map[string]interface{}{"success": false, "error": "code required"})
			return
		}
		ls.mu.Lock()
		if ls.stdin == nil || ls.stdinClosed {
			ls.mu.Unlock()
			writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": "login session is no longer accepting input"})
			return
		}
		_, writeErr := io.WriteString(ls.stdin, code+"\n")
		ls.stdinClosed = true
		_ = ls.stdin.Close()
		ls.mu.Unlock()
		if writeErr != nil {
			writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": "login session is no longer accepting input"})
			return
		}
		select {
		case <-ls.done:
		case <-time.After(30 * time.Second):
			stopLoginSession(ls)
			writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": "timed out verifying sign-in code"})
			return
		}
		snap := m.loginSnapshot(ls)
		if snap.State != "success" {
			errMsg := snap.Error
			if errMsg == "" {
				errMsg = "authorization code rejected"
			}
			resp := map[string]interface{}{"success": false, "error": errMsg, "login": snap}
			if snap.ActionURL != "" {
				resp["action_url"] = snap.ActionURL
			}
			writeJSON(w, http.StatusOK, resp)
			return
		}
		m.invalidateAuthCache()
		m.Stop()
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "login": snap})
	case action == "" && r.Method == http.MethodDelete:
		m.logins.mu.Lock()
		if ls.State == "pending" {
			ls.State = "cancelled"
		}
		delete(m.logins.sessions, ls.ID)
		m.logins.mu.Unlock()
		stopLoginSession(ls)
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true})
	default:
		writeJSON(w, http.StatusNotFound, map[string]interface{}{"success": false, "error": "unknown login endpoint"})
	}
}

func (m *Manager) handleLogout(w http.ResponseWriter, r *http.Request) {
	if bin, err := m.ResolveBinary(); err == nil {
		ctx, cancel := context.WithTimeout(r.Context(), 10*time.Second)
		cmd := exec.CommandContext(ctx, bin, "logout")
		cmd.Env = m.baseEnv()
		_ = cmd.Run()
		cancel()
	}
	for _, p := range m.tokenPaths() {
		_ = os.Remove(p)
	}
	_ = os.Remove(filepath.Join(m.geminiDir(), "antigravity-unified-session"))
	m.invalidateAuthCache()
	m.Stop()
	writeJSON(w, http.StatusOK, map[string]interface{}{"success": true})
}

func (m *Manager) handleMcp(w http.ResponseWriter, r *http.Request) {
	switch r.Method {
	case http.MethodGet:
		cfg := m.readMcpConfig()
		servers := make([]map[string]interface{}, 0, len(cfg))
		for name, raw := range cfg {
			entry := map[string]interface{}{"name": name}
			if mm, ok := raw.(map[string]interface{}); ok {
				if u, ok := mm["serverUrl"].(string); ok {
					entry["url"] = u
				}
				if d, ok := mm["disabled"].(bool); ok {
					entry["disabled"] = d
				}
			}
			servers = append(servers, entry)
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "servers": servers})
	case http.MethodPost:
		var body struct {
			Name    string            `json:"name"`
			URL     string            `json:"url"`
			Headers map[string]string `json:"headers"`
		}
		if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 1<<20)).Decode(&body); err != nil || body.Name == "" || body.URL == "" {
			writeJSON(w, http.StatusBadRequest, map[string]interface{}{"success": false, "error": "name and url required"})
			return
		}
		added := false
		if bin, err := m.ResolveBinary(); err == nil {
			args := []string{"mcp", "add", "--type", "http"}
			for k, v := range body.Headers {
				args = append(args, "--header", k+": "+v)
			}
			args = append(args, body.Name, body.URL)
			ctx, cancel := context.WithTimeout(r.Context(), 10*time.Second)
			cmd := exec.CommandContext(ctx, bin, args...)
			cmd.Env = m.baseEnv()
			if cmd.Run() == nil {
				added = true
			}
			cancel()
		}
		if !added {
			if err := m.upsertMcpConfig(body.Name, body.URL, body.Headers); err != nil {
				writeJSON(w, http.StatusInternalServerError, map[string]interface{}{"success": false, "error": err.Error()})
				return
			}
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true})
	case http.MethodDelete:
		name := strings.TrimSpace(r.URL.Query().Get("name"))
		if name == "" {
			writeJSON(w, http.StatusBadRequest, map[string]interface{}{"success": false, "error": "name required"})
			return
		}
		if bin, err := m.ResolveBinary(); err == nil {
			ctx, cancel := context.WithTimeout(r.Context(), 10*time.Second)
			cmd := exec.CommandContext(ctx, bin, "mcp", "remove", name)
			cmd.Env = m.baseEnv()
			_ = cmd.Run()
			cancel()
		}
		_ = m.removeMcpConfig(name)
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true})
	default:
		writeJSON(w, http.StatusMethodNotAllowed, map[string]interface{}{"success": false, "error": "method not allowed"})
	}
}

func (m *Manager) readMcpConfig() map[string]interface{} {
	data, err := os.ReadFile(m.mcpConfigPath())
	if err != nil {
		return map[string]interface{}{}
	}
	var root struct {
		MCPServers map[string]interface{} `json:"mcpServers"`
	}
	if json.Unmarshal(data, &root) != nil || root.MCPServers == nil {
		return map[string]interface{}{}
	}
	return root.MCPServers
}

func (m *Manager) upsertMcpConfig(name, serverURL string, headers map[string]string) error {
	servers := m.readMcpConfig()
	entry := map[string]interface{}{
		"serverUrl": serverURL,
		"disabled":  false,
	}
	if len(headers) > 0 {
		entry["headers"] = headers
	}
	servers[name] = entry
	return writeJSONAtomic(m.mcpConfigPath(), map[string]interface{}{"mcpServers": servers}, 0o600)
}

func (m *Manager) removeMcpConfig(name string) error {
	servers := m.readMcpConfig()
	if _, ok := servers[name]; !ok {
		return nil
	}
	delete(servers, name)
	return writeJSONAtomic(m.mcpConfigPath(), map[string]interface{}{"mcpServers": servers}, 0o600)
}

type providerRecord struct {
	ID      string            `json:"id"`
	Name    string            `json:"name"`
	BaseURL string            `json:"base_url"`
	APIKey  string            `json:"api_key,omitempty"`
	Models  []json.RawMessage `json:"models,omitempty"`
}

func (m *Manager) readProviders() []providerRecord {
	data, err := os.ReadFile(m.providersPath())
	if err != nil {
		return nil
	}
	var out []providerRecord
	if json.Unmarshal(data, &out) != nil {
		return nil
	}
	return out
}

func (m *Manager) geminiAPIKey() string {
	for _, p := range m.readProviders() {
		if k := strings.TrimSpace(p.APIKey); k != "" {
			return k
		}
	}
	return ""
}

func (m *Manager) handleProviders(w http.ResponseWriter, r *http.Request, rest string) {
	id := strings.TrimSpace(rest)
	switch {
	case id == "" && r.Method == http.MethodGet:
		list := m.readProviders()
		sanitized := make([]map[string]interface{}, 0, len(list))
		for _, p := range list {
			sanitized = append(sanitized, map[string]interface{}{
				"id":          p.ID,
				"name":        p.Name,
				"base_url":    p.BaseURL,
				"models":      p.Models,
				"has_api_key": strings.TrimSpace(p.APIKey) != "",
			})
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "providers": sanitized})
	case (id == "" && r.Method == http.MethodPost) || (id != "" && r.Method == http.MethodPut):
		var rec providerRecord
		if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 1<<20)).Decode(&rec); err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]interface{}{"success": false, "error": "invalid provider JSON"})
			return
		}
		if id != "" {
			rec.ID = id
		}
		if rec.ID == "" {
			writeJSON(w, http.StatusBadRequest, map[string]interface{}{"success": false, "error": "provider id required"})
			return
		}
		list := m.readProviders()
		updated := false
		for i := range list {
			if list[i].ID == rec.ID {
				if rec.APIKey == "" {
					rec.APIKey = list[i].APIKey
				}
				list[i] = rec
				updated = true
				break
			}
		}
		if !updated {
			list = append(list, rec)
		}
		if err := writeJSONAtomic(m.providersPath(), list, 0o600); err != nil {
			writeJSON(w, http.StatusInternalServerError, map[string]interface{}{"success": false, "error": err.Error()})
			return
		}
		m.invalidateAuthCache()
		m.Stop()
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true})
	case id != "" && r.Method == http.MethodDelete:
		list := m.readProviders()
		kept := make([]providerRecord, 0, len(list))
		for _, p := range list {
			if p.ID != id {
				kept = append(kept, p)
			}
		}
		if err := writeJSONAtomic(m.providersPath(), kept, 0o600); err != nil {
			writeJSON(w, http.StatusInternalServerError, map[string]interface{}{"success": false, "error": err.Error()})
			return
		}
		m.invalidateAuthCache()
		m.Stop()
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true})
	default:
		writeJSON(w, http.StatusMethodNotAllowed, map[string]interface{}{"success": false, "error": "method not allowed"})
	}
}

func (m *Manager) handleUsage(w http.ResponseWriter, r *http.Request) {
	bin, err := m.ResolveBinary()
	if err != nil {
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": err.Error()})
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 10*time.Second)
	defer cancel()
	cmd := exec.CommandContext(ctx, bin, "usage", "--json")
	cmd.Env = m.baseEnv()
	out, err := cmd.Output()
	if err != nil {
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": "sign in to view account usage"})
		return
	}
	var parsed json.RawMessage
	if json.Unmarshal(out, &parsed) != nil {
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": "invalid usage JSON"})
		return
	}
	writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "usage": parsed})
}

func (m *Manager) handleWeb(w http.ResponseWriter, _ *http.Request) {
	bin, err := m.ResolveBinary()
	if err != nil {
		writeJSON(w, http.StatusServiceUnavailable, map[string]interface{}{"success": false, "error": err.Error()})
		return
	}
	m.webMu.Lock()
	defer m.webMu.Unlock()
	if m.webCmd != nil && m.webPort != "" && tcpReady(m.webPort) {
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "url": "http://127.0.0.1:" + m.webPort})
		return
	}
	m.stopWebLocked()

	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		writeJSON(w, http.StatusInternalServerError, map[string]interface{}{"success": false, "error": err.Error()})
		return
	}
	port := strings.TrimPrefix(ln.Addr().String(), "127.0.0.1:")
	_ = ln.Close()

	cmd := exec.Command(bin, "--hub", "--hub-port="+port)
	cmd.Env = m.baseEnv()
	if m.WorkspaceDir != "" {
		if fi, err := os.Stat(m.WorkspaceDir); err == nil && fi.IsDir() {
			cmd.Dir = m.WorkspaceDir
		}
	}
	procgroup.Setup(cmd)
	if err := cmd.Start(); err != nil {
		writeJSON(w, http.StatusInternalServerError, map[string]interface{}{"success": false, "error": err.Error()})
		return
	}
	m.webCmd = cmd
	m.webPort = port
	go func(c *exec.Cmd) { _ = c.Wait() }(cmd)

	for i := 0; i < 50; i++ {
		if tcpReady(port) {
			writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "url": "http://127.0.0.1:" + port})
			return
		}
		time.Sleep(200 * time.Millisecond)
	}
	m.stopWebLocked()
	writeJSON(w, http.StatusGatewayTimeout, map[string]interface{}{"success": false, "error": "timed out starting Antigravity web UI"})
}

func (m *Manager) stopWeb() {
	m.webMu.Lock()
	defer m.webMu.Unlock()
	m.stopWebLocked()
}

func (m *Manager) stopWebLocked() {
	if m.webCmd != nil && m.webCmd.Process != nil {
		procgroup.Terminate(m.webCmd.Process.Pid, true)
	}
	m.webCmd = nil
	m.webPort = ""
}

func tcpReady(port string) bool {
	conn, err := net.DialTimeout("tcp", "127.0.0.1:"+port, 200*time.Millisecond)
	if err != nil {
		return false
	}
	_ = conn.Close()
	return true
}

func writeJSONAtomic(path string, v interface{}, mode os.FileMode) error {
	if err := os.MkdirAll(filepath.Dir(path), 0o700); err != nil {
		return err
	}
	b, err := json.MarshalIndent(v, "", "  ")
	if err != nil {
		return err
	}
	b = append(b, '\n')
	tmp := path + ".tmp"
	if err := os.WriteFile(tmp, b, mode); err != nil {
		return err
	}
	if err := os.Chmod(tmp, mode); err != nil {
		_ = os.Remove(tmp)
		return err
	}
	return os.Rename(tmp, path)
}
