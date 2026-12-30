package agy

import (
	"archive/tar"
	"bytes"
	"compress/gzip"
	"crypto/sha512"
	"encoding/hex"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"github.com/gorilla/websocket"

	"icode-agentd/pkg/attention"
)

func buildFakeTarGz(t *testing.T, name string, content []byte) ([]byte, string) {
	t.Helper()
	var buf bytes.Buffer
	gz := gzip.NewWriter(&buf)
	tw := tar.NewWriter(gz)
	hdr := &tar.Header{Name: name, Mode: 0o755, Size: int64(len(content))}
	if err := tw.WriteHeader(hdr); err != nil {
		t.Fatalf("write tar header: %v", err)
	}
	if _, err := tw.Write(content); err != nil {
		t.Fatalf("write tar body: %v", err)
	}
	_ = tw.Close()
	_ = gz.Close()
	data := buf.Bytes()
	sum := sha512.Sum512(data)
	return data, hex.EncodeToString(sum[:])
}

func writeFakeAgyScript(t *testing.T, dir string) string {
	t.Helper()
	script := `#!/usr/bin/env python3
import json, os, sys

args = sys.argv[1:]
home = os.environ.get("HOME", "")
tok = os.path.join(home, ".gemini", "jetski-standalone-oauth-token")

if args == ["--version"]:
    print("1.6.4")
    sys.exit(0)

if args[:2] == ["login", "--status"]:
    sys.exit(0 if os.path.exists(tok) else 1)

if args[:2] == ["login", "--no-browser"]:
    print("Open this URL:\n  https://accounts.google.com/o/oauth2/auth?state=test123\nPaste code:", flush=True)
    code = sys.stdin.readline().strip()
    if code == "good-code":
        os.makedirs(os.path.dirname(tok), exist_ok=True)
        with open(tok, "w") as f:
            json.dump({"id_token_email": "dev@example.com"}, f)
        sys.exit(0)
    sys.exit(1)

if args == ["logout"]:
    if os.path.exists(tok):
        os.remove(tok)
    sys.exit(0)

if args[:2] == ["mcp", "add"]:
    cfg_path = os.path.join(home, ".gemini", "config", "mcp_config.json")
    os.makedirs(os.path.dirname(cfg_path), exist_ok=True)
    cfg = {"mcpServers": {}}
    if os.path.exists(cfg_path):
        cfg = json.load(open(cfg_path))
    name, url = args[-2], args[-1]
    headers = {}
    i = 0
    while i < len(args):
        if args[i] == "--header" and i + 1 < len(args):
            k, v = args[i + 1].split(":", 1)
            headers[k.strip()] = v.strip()
            i += 2
        else:
            i += 1
    cfg["mcpServers"][name] = {"serverUrl": url, "headers": headers, "disabled": False}
    json.dump(cfg, open(cfg_path, "w"))
    sys.exit(0)

if args[:2] == ["mcp", "remove"]:
    cfg_path = os.path.join(home, ".gemini", "config", "mcp_config.json")
    if os.path.exists(cfg_path):
        cfg = json.load(open(cfg_path))
        cfg.get("mcpServers", {}).pop(args[2], None)
        json.dump(cfg, open(cfg_path, "w"))
    sys.exit(0)

if args[:1] == ["usage"]:
    print(json.dumps({"remaining": 0.85, "window": "5h"}))
    sys.exit(0)

if args[:1] == ["acp"]:
    pending_prompt_id = None
    for line in sys.stdin:
        msg = json.loads(line)
        mid = msg.get("id")
        method = msg.get("method")
        params = msg.get("params") or {}
        if method == "initialize":
            print(json.dumps({"jsonrpc": "2.0", "id": mid, "result": {"protocolVersion": 1, "agentInfo": {"name": "FakeAgy", "version": "1.6.4"}}}), flush=True)
        elif method == "session/new":
            print(json.dumps({"jsonrpc": "2.0", "id": mid, "result": {"sessionId": "s-1", "models": {"availableModels": [{"modelId": "gemini-4-neon-high", "name": "Gemini 4 Neon"}]}}}), flush=True)
        elif method == "session/prompt":
            pending_prompt_id = mid
            sid = params.get("sessionId", "s-1")
            print(json.dumps({"jsonrpc": "2.0", "id": 99, "method": "session/request_permission", "params": {
                "sessionId": sid,
                "toolCall": {"toolCallId": "tc-1", "title": "Run shell", "kind": "execute", "rawInput": {"command": "ls"}},
                "options": [
                    {"optionId": "opt-once", "name": "Allow once", "kind": "allow_once"},
                    {"optionId": "opt-always", "name": "Allow always", "kind": "allow_always"},
                    {"optionId": "opt-reject", "name": "Reject", "kind": "reject_once"}
                ]
            }}), flush=True)
        elif mid == 99 and pending_prompt_id is not None:
            chosen = (msg.get("result") or {}).get("outcome", {}).get("optionId", "")
            print(json.dumps({"jsonrpc": "2.0", "method": "session/update", "params": {
                "sessionId": "s-1",
                "update": {"sessionUpdate": "agent_message_chunk", "content": {"type": "text", "text": "chosen=" + chosen}}
            }}), flush=True)
            print(json.dumps({"jsonrpc": "2.0", "id": pending_prompt_id, "result": {"stopReason": "end_turn", "chosen": chosen}}), flush=True)
            pending_prompt_id = None
    sys.exit(0)

sys.exit(1)
`
	path := filepath.Join(dir, "agy")
	if err := os.WriteFile(path, []byte(script), 0o755); err != nil {
		t.Fatalf("write fake agy: %v", err)
	}
	return path
}

func doJSON(t *testing.T, h http.Handler, method, target, body string) (int, map[string]interface{}) {
	t.Helper()
	var r *bytes.Reader
	if body == "" {
		r = bytes.NewReader(nil)
	} else {
		r = bytes.NewReader([]byte(body))
	}
	req := httptest.NewRequest(method, target, r)
	req.Header.Set("Content-Type", "application/json")
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	var out map[string]interface{}
	_ = json.Unmarshal(rec.Body.Bytes(), &out)
	return rec.Code, out
}

func TestInstallFromManifestVerifiesSha512(t *testing.T) {
	home := t.TempDir()
	ws := t.TempDir()
	fakeBin := []byte("#!/bin/sh\necho 1.6.4\n")
	tarball, goodSum := buildFakeTarGz(t, "antigravity", fakeBin)
	activeSum := goodSum

	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch {
		case strings.HasSuffix(r.URL.Path, ".json"):
			_ = json.NewEncoder(w).Encode(map[string]string{
				"version": "1.6.4",
				"url":     "http://" + r.Host + "/agy.tar.gz",
				"sha512":  activeSum,
			})
		default:
			_, _ = w.Write(tarball)
		}
	}))
	defer srv.Close()

	oldBase := manifestBaseURL
	manifestBaseURL = srv.URL
	defer func() { manifestBaseURL = oldBase }()

	m := NewManager(home, ws, "")
	defer m.StopAll()

	// Happy path
	code, res := doJSON(t, m, http.MethodPost, "/api/agy/cli/install", "")
	if code != http.StatusOK || res["success"] != true {
		t.Fatalf("install start failed: %d %v", code, res)
	}
	waitJobDone(t, m)
	dest := filepath.Join(home, ".local", "bin", "agy")
	if _, err := os.Stat(dest); err != nil {
		t.Fatalf("expected installed binary at %s: %v", dest, err)
	}

	// Bad checksum leaves existing binary untouched
	activeSum = strings.Repeat("0", 128)
	_, _ = doJSON(t, m, http.MethodPost, "/api/agy/cli/install", "")
	job := waitJob(t, m)
	if ec, _ := job["exit_code"].(float64); ec == 0 {
		t.Fatalf("expected bad checksum to fail, got job=%v", job)
	}
	got, err := os.ReadFile(dest)
	if err != nil || !bytes.Equal(got, fakeBin) {
		t.Fatalf("existing binary was modified after bad checksum: err=%v", err)
	}
}

func waitJob(t *testing.T, m *Manager) map[string]interface{} {
	t.Helper()
	deadline := time.Now().Add(5 * time.Second)
	for time.Now().Before(deadline) {
		_, res := doJSON(t, m, http.MethodGet, "/api/agy/cli/job", "")
		if job, ok := res["job"].(map[string]interface{}); ok {
			if running, _ := job["running"].(bool); !running {
				return job
			}
		}
		time.Sleep(20 * time.Millisecond)
	}
	t.Fatal("timed out waiting for install job")
	return nil
}

func waitJobDone(t *testing.T, m *Manager) {
	t.Helper()
	job := waitJob(t, m)
	if ec, _ := job["exit_code"].(float64); ec != 0 {
		t.Fatalf("install job failed: %v", job)
	}
}

func TestAcpRpcWebSocketAndAttentionApproveSession(t *testing.T) {
	home := t.TempDir()
	wsDir := t.TempDir()
	bin := writeFakeAgyScript(t, t.TempDir())
	m := NewManager(home, wsDir, bin)
	defer m.StopAll()

	srv := httptest.NewServer(m)
	defer srv.Close()

	// Verify session/new RPC
	_, newRes := doJSON(t, m, http.MethodPost, "/api/agy/rpc", `{"method":"session/new","params":{"cwd":"`+wsDir+`","mcpServers":[]}}`)
	if newRes["success"] != true {
		t.Fatalf("session/new failed: %v", newRes)
	}

	// Verify approve_session selects opt-always ("allow_always")
	promptDone := make(chan map[string]interface{}, 1)
	go func() {
		_, res := doJSON(t, m, http.MethodPost, "/api/agy/rpc", `{"method":"session/prompt","params":{"sessionId":"s-1","prompt":[{"type":"text","text":"hi"}]}}`)
		promptDone <- res
	}()

	req := waitPending(t, m)
	if err := m.AnswerAttention(attention.Answer{Agent: attention.Agy, ChatID: "s-1", ItemID: req.Key, Action: "approve_session"}); err != nil {
		t.Fatalf("approve_session failed: %v", err)
	}
	promptRes := <-promptDone
	resultObj, _ := promptRes["result"].(map[string]interface{})
	if resultObj["chosen"] != "opt-always" {
		t.Fatalf("expected opt-always, got %v", promptRes)
	}

	// Verify deny selects opt-reject ("reject_once")
	go func() {
		_, res := doJSON(t, m, http.MethodPost, "/api/agy/rpc", `{"method":"session/prompt","params":{"sessionId":"s-1","prompt":[{"type":"text","text":"hi"}]}}`)
		promptDone <- res
	}()
	req2 := waitPending(t, m)
	if err := m.AnswerAttention(attention.Answer{Agent: attention.Agy, ChatID: "s-1", ItemID: req2.Key, Action: "deny"}); err != nil {
		t.Fatalf("deny failed: %v", err)
	}
	promptRes2 := <-promptDone
	resultObj2, _ := promptRes2["result"].(map[string]interface{})
	if resultObj2["chosen"] != "opt-reject" {
		t.Fatalf("expected opt-reject, got %v", promptRes2)
	}
	// The answer says which update was the last before it: a client gets those on another connection.
	m.evMu.Lock()
	last := m.nextSeq - 1
	m.evMu.Unlock()
	if last < 0 || promptRes2["seq"] != float64(last) {
		t.Fatalf("expected seq %d with the answer, got %v", last, promptRes2)
	}

	// Verify WebSocket replay from seq=0
	wsURL := "ws" + strings.TrimPrefix(srv.URL, "http") + "/api/agy/ws?since=0"
	conn, _, err := websocket.DefaultDialer.Dial(wsURL, nil)
	if err != nil {
		t.Fatalf("ws dial failed: %v", err)
	}
	defer conn.Close()
	_ = conn.SetReadDeadline(time.Now().Add(2 * time.Second))
	_, attached, err := conn.ReadMessage()
	if err != nil || !strings.Contains(string(attached), `"bridge_state"`) {
		t.Fatalf("expected bridge_state attached frame, got %q (err=%v)", string(attached), err)
	}
	_, replayed, err := conn.ReadMessage()
	if err != nil || !strings.Contains(string(replayed), `"bridge_line"`) {
		t.Fatalf("expected replayed bridge_line frame, got %q (err=%v)", string(replayed), err)
	}
}

func waitPending(t *testing.T, m *Manager) *PendingRequest {
	t.Helper()
	deadline := time.Now().Add(5 * time.Second)
	for time.Now().Before(deadline) {
		list := m.PendingRequests()
		if len(list) > 0 {
			return list[0]
		}
		time.Sleep(15 * time.Millisecond)
	}
	t.Fatal("timed out waiting for pending permission request")
	return nil
}

func TestAuthLoginCodePasteCancelAndLogout(t *testing.T) {
	home := t.TempDir()
	bin := writeFakeAgyScript(t, t.TempDir())
	m := NewManager(home, t.TempDir(), bin)
	defer m.StopAll()

	// Start and cancel
	_, start1 := doJSON(t, m, http.MethodPost, "/api/agy/auth/login", `{"method":"google"}`)
	lg1, _ := start1["login"].(map[string]interface{})
	id1, _ := lg1["login_id"].(string)
	if id1 == "" || !strings.Contains(lg1["manual_url"].(string), "accounts.google.com") {
		t.Fatalf("unexpected start login payload: %v", start1)
	}
	code, _ := doJSON(t, m, http.MethodDelete, "/api/agy/auth/login/"+id1, "")
	if code != http.StatusOK {
		t.Fatalf("cancel failed: %d", code)
	}

	// Start, submit valid code, verify status & logout
	_, start2 := doJSON(t, m, http.MethodPost, "/api/agy/auth/login", `{"method":"google"}`)
	id2 := start2["login"].(map[string]interface{})["login_id"].(string)
	_, submit := doJSON(t, m, http.MethodPost, "/api/agy/auth/login/"+id2+"/code", `{"code":"good-code"}`)
	if submit["success"] != true || submit["login"].(map[string]interface{})["state"] != "success" {
		t.Fatalf("code submit failed: %v", submit)
	}
	_, st := doJSON(t, m, http.MethodGet, "/api/agy/status", "")
	authObj, _ := st["auth"].(map[string]interface{})
	if authObj["loggedIn"] != true || authObj["email"] != "dev@example.com" {
		t.Fatalf("expected signed-in status, got %v", st)
	}
	_, _ = doJSON(t, m, http.MethodPost, "/api/agy/auth/logout", "")
	_, st2 := doJSON(t, m, http.MethodGet, "/api/agy/status", "")
	if st2["auth"].(map[string]interface{})["loggedIn"] != false {
		t.Fatalf("expected logged out after logout, got %v", st2)
	}
}

func TestMcpAndProvidersCrudRedactsSecrets(t *testing.T) {
	home := t.TempDir()
	bin := writeFakeAgyScript(t, t.TempDir())
	m := NewManager(home, t.TempDir(), bin)
	defer m.StopAll()

	// MCP add / get / delete
	_, addRes := doJSON(t, m, http.MethodPost, "/api/agy/mcp", `{"name":"icode","url":"http://127.0.0.1:9999/mcp","headers":{"Authorization":"Bearer secret"}}`)
	if addRes["success"] != true {
		t.Fatalf("mcp add failed: %v", addRes)
	}
	_, getMcp := doJSON(t, m, http.MethodGet, "/api/agy/mcp", "")
	servers, _ := getMcp["servers"].([]interface{})
	if len(servers) != 1 {
		t.Fatalf("expected 1 mcp server, got %v", getMcp)
	}
	_, _ = doJSON(t, m, http.MethodDelete, "/api/agy/mcp?name=icode", "")
	_, getMcp2 := doJSON(t, m, http.MethodGet, "/api/agy/mcp", "")
	if s2, _ := getMcp2["servers"].([]interface{}); len(s2) != 0 {
		t.Fatalf("expected 0 mcp servers after delete, got %v", getMcp2)
	}

	// Providers POST / GET (secret redacted) / PUT / DELETE
	const secretKey = "AIza-super-secret-value"
	_, pAdd := doJSON(t, m, http.MethodPost, "/api/agy/providers", `{"id":"icode-gemini","name":"Gemini","base_url":"https://generativelanguage.googleapis.com","api_key":"`+secretKey+`"}`)
	if pAdd["success"] != true {
		t.Fatalf("provider post failed: %v", pAdd)
	}
	fi, err := os.Stat(m.providersPath())
	if err != nil || fi.Mode().Perm() != 0o600 {
		t.Fatalf("expected 0600 providers file, got mode=%v err=%v", fi.Mode().Perm(), err)
	}
	req := httptest.NewRequest(http.MethodGet, "/api/agy/providers", nil)
	rec := httptest.NewRecorder()
	m.ServeHTTP(rec, req)
	if strings.Contains(rec.Body.String(), secretKey) {
		t.Fatalf("GET /api/agy/providers leaked raw api_key!")
	}
	if !strings.Contains(rec.Body.String(), `"has_api_key":true`) {
		t.Fatalf("expected has_api_key:true, got %s", rec.Body.String())
	}
	_, _ = doJSON(t, m, http.MethodPut, "/api/agy/providers/icode-gemini", `{"name":"Gemini Updated"}`)
	if m.geminiAPIKey() != secretKey {
		t.Fatalf("PUT without api_key should preserve existing key")
	}
	_, _ = doJSON(t, m, http.MethodDelete, "/api/agy/providers/icode-gemini", "")
	if m.geminiAPIKey() != "" {
		t.Fatalf("expected key cleared after delete")
	}
}

func TestUninstallRemovesBinaryAndOptionalData(t *testing.T) {
	home := t.TempDir()
	binDir := filepath.Join(home, ".local", "bin")
	_ = os.MkdirAll(binDir, 0o755)
	dest := filepath.Join(binDir, "agy")
	_ = os.WriteFile(dest, []byte("#!/bin/sh\necho 1.6.4\n"), 0o755)
	tok := filepath.Join(home, ".gemini", "jetski-standalone-oauth-token")
	_ = os.MkdirAll(filepath.Dir(tok), 0o700)
	_ = os.WriteFile(tok, []byte(`{"id_token_email":"a@b.com"}`), 0o600)

	m := NewManager(home, t.TempDir(), "")
	defer m.StopAll()

	_, res := doJSON(t, m, http.MethodPost, "/api/agy/cli/uninstall", `{"delete_data":true}`)
	if res["success"] != true {
		t.Fatalf("uninstall failed: %v", res)
	}
	waitJobDone(t, m)
	if _, err := os.Stat(dest); !os.IsNotExist(err) {
		t.Fatalf("expected binary deleted")
	}
	if _, err := os.Stat(tok); !os.IsNotExist(err) {
		t.Fatalf("expected oauth token deleted")
	}
}

func TestBaseEnvForcesFileTokenStorage(t *testing.T) {
	m := NewManager(t.TempDir(), t.TempDir(), "")
	found := false
	for _, entry := range m.baseEnv() {
		if entry == "AGY_CLI_FORCE_FILE_TOKEN_STORAGE=1" {
			found = true
			break
		}
	}
	if !found {
		t.Fatalf("expected AGY_CLI_FORCE_FILE_TOKEN_STORAGE=1 in baseEnv()")
	}
}

func TestStartLoginSplitChunkAndSanitizedErrorAndCode(t *testing.T) {
	home := t.TempDir()
	binDir := t.TempDir()
	receivedPath := filepath.Join(t.TempDir(), "code.txt")
	script := `#!/usr/bin/env python3
import os, sys, time
args = sys.argv[1:]
if args[:2] == ["login", "--no-browser"]:
    sys.stdout.write("Open URL:\n  https://accounts.google.com/o/oauth2/auth?state=part1")
    sys.stdout.flush()
    time.sleep(0.05)
    sys.stdout.write("&code_challenge=FULL_CHALLENGE_END\nPaste code:\n")
    sys.stdout.flush()
    code = sys.stdin.readline().strip()
    with open("RECEIVED_PATH", "w") as f:
        f.write(code)
    print("Error: token exchange failed: https://example.com?code=SECRET123&token=TOK456 invalid_grant", flush=True)
    sys.exit(1)
sys.exit(1)
`
	bin := filepath.Join(binDir, "agy")
	if err := os.WriteFile(bin, []byte(strings.ReplaceAll(script, "RECEIVED_PATH", receivedPath)), 0o755); err != nil {
		t.Fatalf("write script: %v", err)
	}
	m := NewManager(home, t.TempDir(), bin)
	defer m.StopAll()

	_, start := doJSON(t, m, http.MethodPost, "/api/agy/auth/login", `{"method":"google"}`)
	lg, _ := start["login"].(map[string]interface{})
	wantURL := "https://accounts.google.com/o/oauth2/auth?state=part1&code_challenge=FULL_CHALLENGE_END"
	if lg["manual_url"] != wantURL {
		t.Fatalf("expected full URL %q, got %v", wantURL, lg["manual_url"])
	}
	id := lg["login_id"].(string)
	_, submit := doJSON(t, m, http.MethodPost, "/api/agy/auth/login/"+id+"/code", `{"code":"  \"my-code\"\r\n "}`)
	gotCode, err := os.ReadFile(receivedPath)
	if err != nil || string(gotCode) != "my-code" {
		t.Fatalf("expected sanitized code 'my-code', got %q (err=%v)", string(gotCode), err)
	}
	errMsg, _ := submit["error"].(string)
	if !strings.Contains(errMsg, "token exchange failed") || !strings.Contains(errMsg, "invalid_grant") {
		t.Fatalf("expected real agy error surfaced, got %v", submit)
	}
	if strings.Contains(errMsg, "SECRET123") || strings.Contains(errMsg, "TOK456") {
		t.Fatalf("expected secrets scrubbed from error, got %q", errMsg)
	}
	if errMsg == "authorization code rejected" {
		t.Fatalf("must not mask real agy error with hardcoded string")
	}
}

func TestParseLoginStatusEmailAndUnifiedToken(t *testing.T) {
	if got := parseLoginStatusEmail("Signed in as dev@example.com (Google OAuth).\n"); got != "dev@example.com" {
		t.Fatalf("expected dev@example.com, got %q", got)
	}
	if got := parseLoginStatusEmail("not signed in"); got != "" {
		t.Fatalf("expected empty email, got %q", got)
	}
	home := t.TempDir()
	unified := filepath.Join(home, ".gemini", "jetski-standalone-oauth-token-unified")
	if err := os.MkdirAll(filepath.Dir(unified), 0o700); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(unified, []byte(`{"id_token_email":"unified@example.com"}`), 0o600); err != nil {
		t.Fatal(err)
	}
	m := NewManager(home, t.TempDir(), "")
	if got := m.oauthTokenEmail(); got != "unified@example.com" {
		t.Fatalf("expected unified@example.com, got %q", got)
	}
	if !m.hasOAuthToken() {
		t.Fatalf("expected hasOAuthToken() == true")
	}
}

func TestStartLoginExtractsUntruncatedVerificationActionURL(t *testing.T) {
	home := t.TempDir()
	binDir := t.TempDir()
	verifyURL := "https://accounts.google.com/v3/signin/continue?plt=VERYLONG_TOKEN_VALUE_1234567890_ABCDEFGHIJKLMNOPQRSTUVWXYZ_0123456789_" + strings.Repeat("X", 220) + "_END"
	script := `#!/usr/bin/env python3
import sys
args = sys.argv[1:]
if args[:2] == ["login", "--no-browser"]:
    print("Open URL:\n  https://accounts.google.com/o/oauth2/auth?state=s1\nPaste the authorization code and press Enter:", flush=True)
    _ = sys.stdin.readline()
    print("Error: Account verification is required for your personal Antigravity plan. Verify your account to continue. Alternatively, select another available plan, or try signing in with a different personal Google account. (VERIFY_URL)", flush=True)
    sys.exit(1)
sys.exit(1)
`
	bin := filepath.Join(binDir, "agy")
	if err := os.WriteFile(bin, []byte(strings.ReplaceAll(script, "VERIFY_URL", verifyURL)), 0o755); err != nil {
		t.Fatalf("write script: %v", err)
	}
	m := NewManager(home, t.TempDir(), bin)
	defer m.StopAll()

	_, start := doJSON(t, m, http.MethodPost, "/api/agy/auth/login", `{"method":"google"}`)
	id := start["login"].(map[string]interface{})["login_id"].(string)
	_, submit := doJSON(t, m, http.MethodPost, "/api/agy/auth/login/"+id+"/code", `{"code":"valid-looking-code"}`)
	if submit["success"] != false {
		t.Fatalf("expected failure, got %v", submit)
	}
	if submit["action_url"] != verifyURL {
		t.Fatalf("expected exact untruncated action_url, got %v", submit["action_url"])
	}
	loginObj, _ := submit["login"].(map[string]interface{})
	if loginObj["action_url"] != verifyURL {
		t.Fatalf("expected login.action_url == verifyURL, got %v", loginObj["action_url"])
	}
	errMsg, _ := submit["error"].(string)
	if !strings.Contains(errMsg, "Account verification is required") || strings.Contains(errMsg, "https://accounts.google.com/v3/signin/continue") {
		t.Fatalf("expected clean prose without URL, got %q", errMsg)
	}
	for _, line := range m.recentLogs(10) {
		if strings.Contains(line, "VERYLONG_TOKEN_VALUE") {
			t.Fatalf("action_url leaked into recent logs!")
		}
	}
}

func TestAvailableCommandsDiscoveryAndCaching(t *testing.T) {
	home := t.TempDir()
	wsA := filepath.Join(t.TempDir(), "proj-a")
	wsB := filepath.Join(t.TempDir(), "proj-b")
	countFile := filepath.Join(t.TempDir(), "probe_count.txt")
	script := `#!/usr/bin/env python3
import json, os, sys
args = sys.argv[1:]
if args[:1] == ["acp"]:
    sessions = {}
    counter = 0
    for line in sys.stdin:
        msg = json.loads(line)
        mid = msg.get("id")
        method = msg.get("method")
        params = msg.get("params") or {}
        if method == "initialize":
            print(json.dumps({"jsonrpc": "2.0", "id": mid, "result": {"protocolVersion": 1}}), flush=True)
        elif method == "session/new":
            counter += 1
            with open("COUNT_FILE", "w") as f:
                f.write(str(counter))
            sid = "probe-" + str(counter)
            cwd = params.get("cwd", "")
            sessions[sid] = cwd
            base = os.path.basename(cwd)
            print(json.dumps({"jsonrpc": "2.0", "id": mid, "result": {"sessionId": sid}}), flush=True)
            print(json.dumps({"jsonrpc": "2.0", "method": "session/update", "params": {
                "sessionId": sid,
                "update": {
                    "sessionUpdate": "available_commands_update",
                    "availableCommands": [
                        {"name": "plan", "description": "Plan in " + base},
                        {"name": base + "-skill", "description": "Workspace skill " + str(counter)}
                    ]
                }
            }}), flush=True)
        elif method == "session/close":
            print(json.dumps({"jsonrpc": "2.0", "id": mid, "result": {}}), flush=True)
    sys.exit(0)
sys.exit(1)
`
	bin := filepath.Join(t.TempDir(), "agy")
	if err := os.WriteFile(bin, []byte(strings.ReplaceAll(script, "COUNT_FILE", countFile)), 0o755); err != nil {
		t.Fatal(err)
	}
	m := NewManager(home, wsA, bin)
	defer m.StopAll()

	_, resA1 := doJSON(t, m, http.MethodGet, "/api/agy/commands?cwd="+wsA, "")
	if resA1["success"] != true {
		t.Fatalf("commands wsA failed: %v", resA1)
	}
	cmdsA1, _ := resA1["commands"].([]interface{})
	if len(cmdsA1) != 2 || cmdsA1[1].(map[string]interface{})["name"] != "proj-a-skill" {
		t.Fatalf("unexpected wsA commands: %v", cmdsA1)
	}
	// Cached hit must not spawn another session/new
	_, resA2 := doJSON(t, m, http.MethodGet, "/api/agy/commands?cwd="+wsA, "")
	if raw, _ := os.ReadFile(countFile); string(raw) != "1" {
		t.Fatalf("expected cache hit (probe count 1), got %q", string(raw))
	}
	if len(resA2["commands"].([]interface{})) != 2 {
		t.Fatalf("cached wsA commands mismatch: %v", resA2)
	}
	// Distinct cwd triggers its own probe & isolated cache
	_, resB := doJSON(t, m, http.MethodGet, "/api/agy/commands?cwd="+wsB, "")
	cmdsB, _ := resB["commands"].([]interface{})
	if len(cmdsB) != 2 || cmdsB[1].(map[string]interface{})["name"] != "proj-b-skill" {
		t.Fatalf("unexpected wsB commands: %v", cmdsB)
	}
	if raw, _ := os.ReadFile(countFile); string(raw) != "2" {
		t.Fatalf("expected wsB probe count 2, got %q", string(raw))
	}
	// refresh=1 bypasses cache
	_, resA3 := doJSON(t, m, http.MethodGet, "/api/agy/commands?cwd="+wsA+"&refresh=1", "")
	cmdsA3, _ := resA3["commands"].([]interface{})
	if cmdsA3[1].(map[string]interface{})["description"] != "Workspace skill 3" {
		t.Fatalf("expected refreshed wsA commands, got %v", cmdsA3)
	}
}
