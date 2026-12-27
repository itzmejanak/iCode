// Package agy runs Google's Antigravity CLI (`agy`) for iCode using the official
// bidirectional ACP JSON-RPC stdio server (`agy acp --stdio`), with zero binary
// patching or protobuf codegen.
package agy

import (
	"bufio"
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"
	"sync"
	"time"

	"icode-agentd/pkg/attention"
	"icode-agentd/pkg/phoneenv"
	"icode-agentd/pkg/procgroup"
)

const (
	startTimeout      = 45 * time.Second
	maxBufferedEvents = 20000
	maxBufferedBytes  = 48 << 20
	maxRecentLogs     = 80
)

var (
	errNotInstalled = errors.New("agy is not installed")
	versionRe       = regexp.MustCompile(`^v?\d+(\.\d+)+\S*$`)

	appHandledRequests = map[string]bool{
		"session/request_permission": true,
		"session/request_user_input": true,
	}
	bridgeOwnedMethods = map[string]bool{
		"initialize": true,
	}
)

// RPCError is a JSON-RPC error returned by `agy acp`.
type RPCError struct {
	Code    int             `json:"code"`
	Message string          `json:"message"`
	Data    json.RawMessage `json:"data,omitempty"`
}

func (e *RPCError) Error() string { return fmt.Sprintf("agy: %s (code %d)", e.Message, e.Code) }

type rpcResult struct {
	result json.RawMessage
	err    error
}

type wireMessage struct {
	JSONRPC string          `json:"jsonrpc,omitempty"`
	ID      json.RawMessage `json:"id,omitempty"`
	Method  string          `json:"method,omitempty"`
	Params  json.RawMessage `json:"params,omitempty"`
	Result  json.RawMessage `json:"result,omitempty"`
	Error   *RPCError       `json:"error,omitempty"`
}

// PendingRequest is an ACP server→client request waiting for a user decision.
type PendingRequest struct {
	Key       string          `json:"key"`
	Method    string          `json:"method"`
	Params    json.RawMessage `json:"params"`
	SessionID string          `json:"session_id,omitempty"`
	Seq       int64           `json:"seq"`
	Received  time.Time       `json:"received"`
	rawID     json.RawMessage
	gen       int64
}

type event struct {
	seq   int64
	frame []byte
}

type process struct {
	gen     int64
	cmd     *exec.Cmd
	stdin   io.WriteCloser
	writeMu sync.Mutex
	exited  chan struct{}

	mu      sync.Mutex
	nextID  int64
	calls   map[int64]chan rpcResult
	started time.Time
}

func (p *process) alive() bool {
	select {
	case <-p.exited:
		return false
	default:
		return true
	}
}

func (p *process) writeJSON(v interface{}) error {
	b, err := json.Marshal(v)
	if err != nil {
		return err
	}
	b = append(b, '\n')
	p.writeMu.Lock()
	defer p.writeMu.Unlock()
	_, err = p.stdin.Write(b)
	return err
}

// Manager supervises `agy acp --stdio` and serves `/api/agy/`.
type Manager struct {
	HomeDir      string
	WorkspaceDir string
	BinPath      string

	mu       sync.Mutex
	proc     *process
	gen      int64
	starting chan struct{}
	startErr error
	initInfo json.RawMessage

	evMu      sync.Mutex
	events    []event
	evBytes   int
	nextSeq   int64
	subs      map[*subscriber]struct{}
	pending   map[string]*PendingRequest
	attnFinal map[string]string

	jobMu sync.Mutex
	job   *installJob

	verMu    sync.Mutex
	verPath  string
	verStamp time.Time
	verValue string

	logins loginRegistry

	authMu    sync.Mutex
	authCache authStatus
	authStamp time.Time

	webMu   sync.Mutex
	webCmd  *exec.Cmd
	webPort string

	logMu sync.Mutex
	logs  []string

	cmdMu             sync.Mutex
	sessionCwd        map[string]string
	commandsBySession map[string]json.RawMessage
	commandsByCwd     map[string]json.RawMessage
	cmdWaiters        map[string][]chan json.RawMessage
}

// NewManager creates an Antigravity manager scoped to homeDir and workspaceDir.
func NewManager(homeDir, workspaceDir, binPath string) *Manager {
	if homeDir == "" {
		homeDir = "/root"
	}
	return &Manager{
		HomeDir:           homeDir,
		WorkspaceDir:      workspaceDir,
		BinPath:           strings.TrimSpace(binPath),
		subs:              map[*subscriber]struct{}{},
		pending:           map[string]*PendingRequest{},
		attnFinal:         map[string]string{},
		sessionCwd:        map[string]string{},
		commandsBySession: map[string]json.RawMessage{},
		commandsByCwd:     map[string]json.RawMessage{},
		cmdWaiters:        map[string][]chan json.RawMessage{},
	}
}

// ResolveBinary locates the `agy` executable.
func (m *Manager) ResolveBinary() (string, error) {
	if m.BinPath != "" {
		if isExecutableFile(m.BinPath) {
			return m.BinPath, nil
		}
		return "", fmt.Errorf("%w: %s", errNotInstalled, m.BinPath)
	}
	candidates := []string{
		filepath.Join(m.HomeDir, ".local", "bin", "agy"),
		filepath.Join(m.HomeDir, ".gemini", "bin", "agy"),
		filepath.Join(m.HomeDir, ".antigravity", "bin", "agy"),
	}
	for _, c := range candidates {
		if isExecutableFile(c) {
			return c, nil
		}
	}
	if p, err := exec.LookPath("agy"); err == nil && isExecutableFile(p) {
		return p, nil
	}
	return "", errNotInstalled
}

func isExecutableFile(path string) bool {
	fi, err := os.Stat(path)
	if err != nil || fi.IsDir() {
		return false
	}
	return fi.Mode()&0o111 != 0
}

// Version returns the cached `agy --version` string from stdout.
func (m *Manager) Version(bin string) string {
	fi, err := os.Stat(bin)
	if err != nil {
		return ""
	}
	m.verMu.Lock()
	defer m.verMu.Unlock()
	if m.verPath == bin && m.verStamp.Equal(fi.ModTime()) && m.verValue != "" {
		return m.verValue
	}
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	cmd := exec.CommandContext(ctx, bin, "--version")
	procgroup.HideConsole(cmd)
	out, err := cmd.Output()
	if err != nil {
		return ""
	}
	v := parseVersionLine(string(out))
	if v != "" {
		m.verPath, m.verStamp, m.verValue = bin, fi.ModTime(), v
	}
	return v
}

func (m *Manager) invalidateVersion() {
	m.verMu.Lock()
	m.verPath = ""
	m.verValue = ""
	m.verMu.Unlock()
}

func parseVersionLine(s string) string {
	for _, line := range strings.Split(s, "\n") {
		if t := strings.TrimSpace(line); versionRe.MatchString(t) {
			return t
		}
	}
	for _, line := range strings.Split(s, "\n") {
		if t := strings.TrimSpace(line); t != "" {
			return t
		}
	}
	return ""
}

// Ensure returns a live, initialized `agy acp --stdio` process, starting one if needed.
func (m *Manager) Ensure(ctx context.Context) (*process, error) {
	for {
		m.mu.Lock()
		if m.proc != nil && m.proc.alive() && m.starting == nil {
			p := m.proc
			m.mu.Unlock()
			return p, nil
		}
		if wait := m.starting; wait != nil {
			m.mu.Unlock()
			select {
			case <-wait:
				continue
			case <-ctx.Done():
				return nil, ctx.Err()
			}
		}
		wait := make(chan struct{})
		m.starting = wait
		m.startErr = nil
		m.mu.Unlock()

		p, err := m.startProcess(ctx)
		m.mu.Lock()
		m.starting = nil
		if err != nil {
			m.startErr = err
			close(wait)
			m.mu.Unlock()
			m.broadcastState("exited", err.Error())
			return nil, err
		}
		m.proc = p
		close(wait)
		m.mu.Unlock()
		m.broadcastState("started", "")
		return p, nil
	}
}

func (m *Manager) startProcess(ctx context.Context) (*process, error) {
	bin, err := m.ResolveBinary()
	if err != nil {
		return nil, err
	}
	args := []string{"acp", "--stdio", "--disable-telemetry"}
	if m.WorkspaceDir != "" {
		if fi, err := os.Stat(m.WorkspaceDir); err == nil && fi.IsDir() {
			args = append(args, "--add-dir="+m.WorkspaceDir)
		}
	}
	cmd := exec.Command(bin, args...)
	if m.WorkspaceDir != "" {
		if fi, err := os.Stat(m.WorkspaceDir); err == nil && fi.IsDir() {
			cmd.Dir = m.WorkspaceDir
		}
	}
	env := m.baseEnv()
	geminiKey := m.geminiAPIKey()
	hasOAuth := m.hasOAuthToken()
	injectKey := geminiKey != "" && !hasOAuth
	if injectKey {
		env = setEnv(env, "GEMINI_API_KEY", geminiKey)
	}
	cmd.Env = env
	_ = phoneenv.Apply(cmd, "agy")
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
	stderr, err := cmd.StderrPipe()
	if err != nil {
		_ = stdin.Close()
		return nil, err
	}
	if err := cmd.Start(); err != nil {
		_ = stdin.Close()
		return nil, fmt.Errorf("failed to start agy acp: %w", err)
	}

	m.mu.Lock()
	m.gen++
	gen := m.gen
	m.mu.Unlock()

	p := &process{
		gen:     gen,
		cmd:     cmd,
		stdin:   stdin,
		exited:  make(chan struct{}),
		calls:   map[int64]chan rpcResult{},
		started: time.Now(),
	}
	go m.readStderr(stderr)
	go m.readLoop(p, stdout)

	initCtx, cancel := context.WithTimeout(ctx, startTimeout)
	defer cancel()
	initParams, _ := json.Marshal(map[string]interface{}{
		"protocolVersion":    1,
		"clientCapabilities": map[string]interface{}{},
		"clientInfo":         map[string]string{"name": "icode", "version": "1.0.0"},
	})
	res, err := m.callProc(initCtx, p, "initialize", initParams)
	if err != nil {
		m.killProc(p)
		return nil, fmt.Errorf("agy initialize failed: %w", err)
	}
	m.mu.Lock()
	m.initInfo = append(json.RawMessage(nil), res...)
	m.mu.Unlock()

	if injectKey {
		authParams, _ := json.Marshal(map[string]string{"methodId": "gemini-api-key"})
		if _, err := m.callProc(initCtx, p, "authenticate", authParams); err != nil {
			m.addLog("gemini-api-key authenticate: " + err.Error())
		}
	}
	return p, nil
}

func (m *Manager) readStderr(r io.Reader) {
	br := bufio.NewReaderSize(r, 8<<10)
	for {
		line, err := br.ReadBytes('\n')
		if len(line) > 0 {
			m.addLog(strings.TrimSpace(string(line)))
		}
		if err != nil {
			return
		}
	}
}

func (m *Manager) readLoop(p *process, r io.Reader) {
	defer func() {
		_ = p.cmd.Wait()
		_ = p.stdin.Close()
		close(p.exited)
		m.onProcExit(p)
	}()
	br := bufio.NewReaderSize(r, 64<<10)
	for {
		line, err := br.ReadBytes('\n')
		trimmed := bytes.TrimSpace(line)
		if len(trimmed) > 0 {
			m.handleLine(p, trimmed)
		}
		if err != nil {
			return
		}
	}
}

func (m *Manager) handleLine(p *process, raw []byte) {
	var msg wireMessage
	if json.Unmarshal(raw, &msg) != nil {
		m.addLog(string(raw))
		return
	}
	hasID := len(msg.ID) > 0 && string(bytes.TrimSpace(msg.ID)) != "null"
	switch {
	case hasID && msg.Method == "":
		id, ok := parseNumericID(msg.ID)
		if !ok {
			return
		}
		p.mu.Lock()
		ch := p.calls[id]
		delete(p.calls, id)
		p.mu.Unlock()
		if ch != nil {
			if msg.Error != nil {
				ch <- rpcResult{err: msg.Error}
			} else {
				ch <- rpcResult{result: append(json.RawMessage(nil), msg.Result...)}
			}
		}
	case hasID && msg.Method != "":
		if !appHandledRequests[msg.Method] {
			go func(rawID json.RawMessage) {
				_ = p.writeJSON(map[string]interface{}{
					"jsonrpc": "2.0",
					"id":      rawID,
					"error":   RPCError{Code: -32601, Message: "method not handled"},
				})
			}(append(json.RawMessage(nil), msg.ID...))
			return
		}
		sid := extractSessionID(msg.Params)
		key := fmt.Sprintf("%d:%s", p.gen, strings.Trim(string(bytes.TrimSpace(msg.ID)), `"`))
		req := &PendingRequest{
			Key:       key,
			Method:    msg.Method,
			Params:    append(json.RawMessage(nil), msg.Params...),
			SessionID: sid,
			Received:  time.Now(),
			rawID:     append(json.RawMessage(nil), msg.ID...),
			gen:       p.gen,
		}
		m.evMu.Lock()
		req.Seq = m.appendLocked(raw, key)
		m.pending[key] = req
		m.attnRequestLocked(req)
		m.evMu.Unlock()
	case msg.Method != "":
		m.recordAvailableCommands(msg.Method, msg.Params)
		m.evMu.Lock()
		m.appendLocked(raw, "")
		m.attnNotificationLocked(msg.Method, msg.Params)
		m.evMu.Unlock()
	}
}

func (m *Manager) normalizeCwd(cwd string) string {
	cwd = strings.TrimSpace(cwd)
	if cwd == "" {
		if m.WorkspaceDir != "" {
			cwd = m.WorkspaceDir
		} else {
			cwd = m.HomeDir
		}
	}
	if cwd != "" {
		cwd = filepath.Clean(cwd)
	}
	return cwd
}

func (m *Manager) recordAvailableCommands(method string, params json.RawMessage) {
	if method != "session/update" {
		return
	}
	var p struct {
		SessionID string `json:"sessionId"`
		Update    struct {
			SessionUpdate     string          `json:"sessionUpdate"`
			AvailableCommands json.RawMessage `json:"availableCommands"`
		} `json:"update"`
	}
	if json.Unmarshal(params, &p) != nil || p.Update.SessionUpdate != "available_commands_update" {
		return
	}
	cmds := bytes.TrimSpace(p.Update.AvailableCommands)
	if len(cmds) == 0 {
		cmds = json.RawMessage("[]")
	}
	copied := append(json.RawMessage(nil), cmds...)
	m.cmdMu.Lock()
	if p.SessionID != "" {
		m.commandsBySession[p.SessionID] = copied
		if cwd := m.sessionCwd[p.SessionID]; cwd != "" {
			m.commandsByCwd[cwd] = copied
		}
	}
	m.commandsByCwd[""] = copied
	waiters := m.cmdWaiters[p.SessionID]
	delete(m.cmdWaiters, p.SessionID)
	m.cmdMu.Unlock()
	for _, ch := range waiters {
		select {
		case ch <- copied:
		default:
		}
	}
}

func (m *Manager) recordSessionCwd(sid, cwd string) {
	if sid == "" {
		return
	}
	norm := m.normalizeCwd(cwd)
	m.cmdMu.Lock()
	m.sessionCwd[sid] = norm
	if cmds := m.commandsBySession[sid]; len(cmds) > 0 {
		m.commandsByCwd[norm] = cmds
	}
	m.cmdMu.Unlock()
}

// AvailableCommands returns the ACP slash commands announced for cwd, probing a temporary session when needed.
func (m *Manager) AvailableCommands(ctx context.Context, cwd string, refresh bool) (json.RawMessage, error) {
	norm := m.normalizeCwd(cwd)
	if !refresh {
		m.cmdMu.Lock()
		cached := m.commandsByCwd[norm]
		m.cmdMu.Unlock()
		if len(cached) > 0 {
			return append(json.RawMessage(nil), cached...), nil
		}
	}
	params, _ := json.Marshal(map[string]interface{}{
		"cwd":        norm,
		"mcpServers": []interface{}{},
	})
	res, err := m.Call(ctx, "session/new", params)
	if err != nil {
		return nil, err
	}
	var created struct {
		SessionID string `json:"sessionId"`
	}
	_ = json.Unmarshal(res, &created)
	sid := created.SessionID
	if sid == "" {
		return json.RawMessage("[]"), nil
	}
	defer func() {
		closeCtx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		defer cancel()
		closeParams, _ := json.Marshal(map[string]string{"sessionId": sid})
		_, _ = m.Call(closeCtx, "session/close", closeParams)
	}()

	ch := make(chan json.RawMessage, 1)
	m.cmdMu.Lock()
	if fresh := m.commandsBySession[sid]; len(fresh) > 0 {
		m.commandsByCwd[norm] = fresh
		m.cmdMu.Unlock()
		return append(json.RawMessage(nil), fresh...), nil
	}
	m.cmdWaiters[sid] = append(m.cmdWaiters[sid], ch)
	m.cmdMu.Unlock()

	timer := time.NewTimer(2500 * time.Millisecond)
	defer timer.Stop()
	select {
	case cmds := <-ch:
		return append(json.RawMessage(nil), cmds...), nil
	case <-timer.C:
	case <-ctx.Done():
		return nil, ctx.Err()
	}
	m.cmdMu.Lock()
	defer m.cmdMu.Unlock()
	if fresh := m.commandsBySession[sid]; len(fresh) > 0 {
		m.commandsByCwd[norm] = fresh
		return append(json.RawMessage(nil), fresh...), nil
	}
	if cached := m.commandsByCwd[norm]; len(cached) > 0 {
		return append(json.RawMessage(nil), cached...), nil
	}
	return json.RawMessage("[]"), nil
}

func (m *Manager) onProcExit(p *process) {
	p.mu.Lock()
	for id, ch := range p.calls {
		ch <- rpcResult{err: errors.New("agy acp exited")}
		delete(p.calls, id)
	}
	p.mu.Unlock()

	var removed []*PendingRequest
	m.evMu.Lock()
	for k, req := range m.pending {
		if req.gen == p.gen {
			removed = append(removed, req)
			delete(m.pending, k)
		}
	}
	m.evMu.Unlock()
	for _, req := range removed {
		attention.Default().RemoveWaiting(attention.Agy, req.SessionID, req.Key)
	}

	m.mu.Lock()
	isCurrent := m.proc == p
	if isCurrent {
		m.proc = nil
	}
	m.mu.Unlock()
	if isCurrent {
		m.broadcastState("exited", "")
	}
}

// Call executes a JSON-RPC request against `agy acp`.
func (m *Manager) Call(ctx context.Context, method string, params json.RawMessage) (json.RawMessage, error) {
	p, err := m.Ensure(ctx)
	if err != nil {
		return nil, err
	}
	sid := ""
	if method == "session/prompt" {
		sid = extractSessionID(params)
		if sid != "" {
			m.evMu.Lock()
			delete(m.attnFinal, sid)
			m.evMu.Unlock()
			attention.Default().TurnStarted(attention.Agy, sid)
		}
	}
	res, err := m.callProc(ctx, p, method, params)
	if err == nil {
		switch method {
		case "session/new":
			var p struct {
				Cwd string `json:"cwd"`
			}
			var r struct {
				SessionID string `json:"sessionId"`
			}
			_ = json.Unmarshal(params, &p)
			_ = json.Unmarshal(res, &r)
			m.recordSessionCwd(r.SessionID, p.Cwd)
		case "session/resume":
			var p struct {
				SessionID string `json:"sessionId"`
				Cwd       string `json:"cwd"`
			}
			_ = json.Unmarshal(params, &p)
			m.recordSessionCwd(p.SessionID, p.Cwd)
		case "session/close":
			sidClose := extractSessionID(params)
			if sidClose != "" {
				m.cmdMu.Lock()
				delete(m.sessionCwd, sidClose)
				delete(m.commandsBySession, sidClose)
				delete(m.cmdWaiters, sidClose)
				m.cmdMu.Unlock()
			}
		}
	}
	if method == "session/prompt" && sid != "" {
		m.evMu.Lock()
		final := m.attnFinal[sid]
		delete(m.attnFinal, sid)
		m.evMu.Unlock()
		if err != nil {
			state := attention.Failed
			if errors.Is(err, context.Canceled) {
				state = attention.Stopped
			}
			attention.Default().TurnEnded(attention.Agy, sid, state, final, err.Error())
		} else {
			attention.Default().TurnEnded(attention.Agy, sid, attention.Done, final, "")
		}
	}
	return res, err
}

// Notify sends a fire-and-forget JSON-RPC notification (such as `session/cancel`).
func (m *Manager) Notify(ctx context.Context, method string, params json.RawMessage) error {
	p, err := m.Ensure(ctx)
	if err != nil {
		return err
	}
	var payload interface{}
	if len(bytes.TrimSpace(params)) > 0 {
		payload = params
	} else {
		payload = map[string]interface{}{}
	}
	return p.writeJSON(map[string]interface{}{
		"jsonrpc": "2.0",
		"method":  method,
		"params":  payload,
	})
}

func (m *Manager) callProc(ctx context.Context, p *process, method string, params json.RawMessage) (json.RawMessage, error) {
	p.mu.Lock()
	if !p.alive() {
		p.mu.Unlock()
		return nil, errors.New("agy acp is not running")
	}
	p.nextID++
	id := p.nextID
	ch := make(chan rpcResult, 1)
	p.calls[id] = ch
	p.mu.Unlock()

	var payload interface{}
	if len(bytes.TrimSpace(params)) > 0 {
		payload = params
	} else {
		payload = map[string]interface{}{}
	}
	if err := p.writeJSON(map[string]interface{}{
		"jsonrpc": "2.0",
		"id":      id,
		"method":  method,
		"params":  payload,
	}); err != nil {
		p.mu.Lock()
		delete(p.calls, id)
		p.mu.Unlock()
		return nil, err
	}
	select {
	case res := <-ch:
		return res.result, res.err
	case <-ctx.Done():
		p.mu.Lock()
		delete(p.calls, id)
		p.mu.Unlock()
		return nil, ctx.Err()
	}
}

// Reply sends the user's answer to a pending server→client request.
func (m *Manager) Reply(key string, result json.RawMessage, rpcErr *RPCError) error {
	m.evMu.Lock()
	req, ok := m.pending[key]
	if ok {
		delete(m.pending, key)
	}
	m.evMu.Unlock()
	if !ok {
		return errors.New("this request was already answered or has expired")
	}
	m.mu.Lock()
	p := m.proc
	m.mu.Unlock()
	if p == nil || p.gen != req.gen || !p.alive() {
		attention.Default().RemoveWaiting(attention.Agy, req.SessionID, req.Key)
		return errors.New("agy acp is no longer running")
	}
	msg := map[string]interface{}{"jsonrpc": "2.0", "id": req.rawID}
	if rpcErr != nil {
		msg["error"] = rpcErr
	} else if len(bytes.TrimSpace(result)) > 0 {
		msg["result"] = result
	} else {
		msg["result"] = map[string]interface{}{}
	}
	err := p.writeJSON(msg)
	attention.Default().RemoveWaiting(attention.Agy, req.SessionID, req.Key)
	resolved, _ := json.Marshal(map[string]interface{}{
		"jsonrpc": "2.0",
		"method":  "serverRequest/resolved",
		"params":  map[string]string{"sessionId": req.SessionID, "key": req.Key},
	})
	m.evMu.Lock()
	m.appendLocked(resolved, req.Key)
	m.evMu.Unlock()
	return err
}

// PendingRequests returns a snapshot of waiting requests.
func (m *Manager) PendingRequests() []*PendingRequest {
	m.evMu.Lock()
	defer m.evMu.Unlock()
	return m.pendingLocked()
}

func (m *Manager) pendingLocked() []*PendingRequest {
	out := make([]*PendingRequest, 0, len(m.pending))
	for _, r := range m.pending {
		out = append(out, r)
	}
	return out
}

// Stop terminates the running ACP process.
func (m *Manager) Stop() {
	m.mu.Lock()
	p := m.proc
	m.proc = nil
	m.mu.Unlock()
	if p != nil {
		m.killProc(p)
	}
}

// StopAll terminates both the ACP process and any on-demand web hub.
func (m *Manager) StopAll() {
	m.Stop()
	m.stopWeb()
	m.cancelAllLogins()
}

func (m *Manager) killProc(p *process) {
	if p.cmd != nil && p.cmd.Process != nil {
		procgroup.Terminate(p.cmd.Process.Pid, false)
	}
	select {
	case <-p.exited:
		return
	case <-time.After(1500 * time.Millisecond):
	}
	if p.cmd != nil && p.cmd.Process != nil {
		procgroup.Terminate(p.cmd.Process.Pid, true)
	}
	<-p.exited
}

func (m *Manager) addLog(line string) {
	if line == "" {
		return
	}
	m.logMu.Lock()
	m.logs = append(m.logs, line)
	if len(m.logs) > maxRecentLogs {
		m.logs = append([]string(nil), m.logs[len(m.logs)-maxRecentLogs:]...)
	}
	m.logMu.Unlock()
}

func (m *Manager) recentLogs(n int) []string {
	m.logMu.Lock()
	defer m.logMu.Unlock()
	if n <= 0 || len(m.logs) == 0 {
		return nil
	}
	if n > len(m.logs) {
		n = len(m.logs)
	}
	out := make([]string, n)
	copy(out, m.logs[len(m.logs)-n:])
	return out
}

func (m *Manager) baseEnv() []string {
	env := setEnv(os.Environ(), "HOME", m.HomeDir)
	env = setEnv(env, "PATH", m.augmentedPath(os.Getenv("PATH")))
	return setEnv(env, "AGY_CLI_FORCE_FILE_TOKEN_STORAGE", "1")
}

func (m *Manager) augmentedPath(current string) string {
	localBin := filepath.Join(m.HomeDir, ".local", "bin")
	if current == "" {
		return localBin
	}
	if strings.Contains(current, localBin) {
		return current
	}
	return localBin + string(os.PathListSeparator) + current
}

func setEnv(env []string, key, value string) []string {
	prefix := key + "="
	out := make([]string, 0, len(env)+1)
	replaced := false
	for _, entry := range env {
		if strings.HasPrefix(entry, prefix) {
			out = append(out, prefix+value)
			replaced = true
		} else {
			out = append(out, entry)
		}
	}
	if !replaced {
		out = append(out, prefix+value)
	}
	return out
}

func parseNumericID(raw json.RawMessage) (int64, bool) {
	s := strings.TrimSpace(string(raw))
	id, err := strconv.ParseInt(s, 10, 64)
	return id, err == nil
}

func extractSessionID(params json.RawMessage) string {
	var p struct {
		SessionID string `json:"sessionId"`
	}
	_ = json.Unmarshal(params, &p)
	return p.SessionID
}
