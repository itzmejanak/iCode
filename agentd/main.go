package main

import (
	"context"
	"crypto/rand"
	"crypto/subtle"
	"encoding/hex"
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"log"
	"net"
	"net/http"
	"os"
	"os/signal"
	"path/filepath"
	"strings"
	"syscall"
	"time"

	"icode-agentd/pkg/agy"
	"icode-agentd/pkg/attention"
	"icode-agentd/pkg/checkpoint"
	"icode-agentd/pkg/claude"
	"icode-agentd/pkg/codex"
	"icode-agentd/pkg/config"
	"icode-agentd/pkg/dsh"
	"icode-agentd/pkg/opencode"
	"icode-agentd/pkg/security"
	"icode-agentd/pkg/ws"
)

const tokenEnvVar = "ICODE_AGENTD_TOKEN"

type options struct {
	bind        string
	port        string
	workspace   string
	home        string
	claudeBin   string
	openCodeBin string
	larpCodeBin string
	codexBin    string
	dshBin      string
	agyBin      string
	allowRemote bool
}

type agentManager interface {
	http.Handler
	AnswerAttention(attention.Answer) error
	StopAll()
}

type registeredAgent struct {
	name      string
	apiPrefix string
	manager   agentManager
}

type daemon struct {
	cfg     *config.Config
	token   string
	agents  []registeredAgent
	wsHub   *ws.Hub
	handler http.Handler
}

func main() {
	opts := parseFlags()
	if !opts.allowRemote && !isLoopbackBind(opts.bind) {
		fmt.Fprintf(os.Stderr, "refusing non-loopback bind %q without --allow-remote\n", opts.bind)
		os.Exit(2)
	}
	token, err := resolveToken(os.Getenv(tokenEnvVar))
	if err != nil {
		fmt.Fprintf(os.Stderr, "token setup failed: %v\n", err)
		os.Exit(1)
	}
	ln, err := net.Listen("tcp", net.JoinHostPort(opts.bind, opts.port))
	if err != nil {
		fmt.Fprintf(os.Stderr, "listen failed: %v\n", err)
		os.Exit(1)
	}
	d := newDaemon(opts, token)
	srv := &http.Server{
		Handler:           d.handler,
		ReadHeaderTimeout: 10 * time.Second,
	}

	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	go func() {
		<-ctx.Done()
		shutCtx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		defer cancel()
		_ = srv.Shutdown(shutCtx)
		d.stopAll()
	}()

	actualPort := ln.Addr().(*net.TCPAddr).Port
	fmt.Printf("READY port=%d\n", actualPort)
	_ = os.Stdout.Sync()

	if err := srv.Serve(ln); err != nil && !errors.Is(err, http.ErrServerClosed) {
		fmt.Fprintf(os.Stderr, "server error: %v\n", err)
		d.stopAll()
		os.Exit(1)
	}
}

func parseFlags() options {
	defaultHome, err := os.UserHomeDir()
	if err != nil || defaultHome == "" {
		defaultHome = "/root"
	}
	var opts options
	flag.StringVar(&opts.bind, "bind", "127.0.0.1", "bind address (loopback unless --allow-remote)")
	flag.StringVar(&opts.port, "port", "0", "listen port (0 for ephemeral)")
	flag.StringVar(&opts.workspace, "workspace", "/workspace", "default workspace directory")
	flag.StringVar(&opts.home, "home", defaultHome, "home directory for agent config and sessions")
	flag.StringVar(&opts.claudeBin, "claude-bin", "", "custom path to claude CLI")
	flag.StringVar(&opts.openCodeBin, "opencode-bin", "", "custom path to opencode CLI")
	flag.StringVar(&opts.larpCodeBin, "larpcode-bin", "", "custom path to larpcode CLI")
	flag.StringVar(&opts.codexBin, "codex-bin", "", "custom path to codex CLI")
	flag.StringVar(&opts.dshBin, "dsh-bin", "", "custom path to dsh CLI")
	flag.StringVar(&opts.agyBin, "agy-bin", "", "custom path to agy CLI")
	flag.BoolVar(&opts.allowRemote, "allow-remote", false, "permit binding to a non-loopback address")
	flag.Parse()
	return opts
}

func isLoopbackBind(bind string) bool {
	if strings.EqualFold(bind, "localhost") {
		return true
	}
	ip := net.ParseIP(bind)
	return ip != nil && ip.IsLoopback()
}

func resolveToken(envValue string) (string, error) {
	if t := strings.TrimSpace(envValue); t != "" {
		return t, nil
	}
	buf := make([]byte, 32)
	if _, err := rand.Read(buf); err != nil {
		return "", err
	}
	return hex.EncodeToString(buf), nil
}

func newDaemon(opts options, token string) *daemon {
	security.TrustProxyHeaders = false

	homeDir := opts.home
	if homeDir == "" {
		homeDir = "/root"
	}
	workspaceDir := filepath.Clean(opts.workspace)
	cfg := &config.Config{
		Bind:            opts.bind,
		Port:            opts.port,
		HomeDir:         homeDir,
		WorkspaceDir:    workspaceDir,
		ProjectsBaseDir: workspaceDir,
	}

	claudeMgr := claude.NewManager(homeDir, workspaceDir, opts.claudeBin)
	openCodeMgr := opencode.NewManager(homeDir, workspaceDir, opts.openCodeBin)
	larpCodeMgr := opencode.NewManagerWithFlavor(homeDir, workspaceDir, opts.larpCodeBin, opencode.LarpCodeFlavor())
	codexMgr := codex.NewManager(homeDir, workspaceDir, opts.codexBin)
	dshMgr := dsh.NewManager(homeDir, workspaceDir, opts.dshBin)
	agyMgr := agy.NewManager(homeDir, workspaceDir, opts.agyBin)

	codexMgr.DescribeModels = func(ctx context.Context, entries []map[string]interface{}) []codex.ModelCaps {
		in := openCodeMgr.DescribeModels(ctx, entries)
		out := make([]codex.ModelCaps, len(in))
		for i, c := range in {
			out[i] = codex.ModelCaps{Images: c.Images, Reasoning: c.Reasoning, Context: c.Context, Output: c.Output, Detected: c.Detected}
		}
		return out
	}
	dshMgr.DescribeModels = func(ctx context.Context, entries []map[string]interface{}) []dsh.ModelCaps {
		in := openCodeMgr.DescribeModels(ctx, entries)
		out := make([]dsh.ModelCaps, len(in))
		for i, c := range in {
			out[i] = dsh.ModelCaps{Images: c.Images, Reasoning: c.Reasoning, Tools: c.Tools, Context: c.Context, Output: c.Output, Detected: c.Detected}
		}
		return out
	}
	dshMgr.OllamaCaps = func(ctx context.Context, base, key string, entries []map[string]interface{}, nativeList bool) map[string]dsh.ModelCaps {
		in := opencode.OllamaModelCaps(ctx, base, key, entries, nativeList)
		if in == nil {
			return nil
		}
		out := make(map[string]dsh.ModelCaps, len(in))
		for id, c := range in {
			out[id] = dsh.ModelCaps{Images: c.Images, Reasoning: c.Reasoning, Tools: c.Tools, Context: c.Context, Output: c.Output, Detected: c.Detected}
		}
		return out
	}

	agents := []registeredAgent{
		{name: attention.Claude, apiPrefix: "/api/claude/", manager: claudeMgr},
		{name: attention.OpenCode, apiPrefix: "/api/opencode/", manager: openCodeMgr},
		{name: attention.LarpCode, apiPrefix: "/api/larpcode/", manager: larpCodeMgr},
		{name: attention.Codex, apiPrefix: "/api/codex/", manager: codexMgr},
		{name: attention.DSH, apiPrefix: "/api/dsh/", manager: dshMgr},
		{name: attention.Agy, apiPrefix: "/api/agy/", manager: agyMgr},
	}

	wsHub := ws.NewHub(cfg)
	attn := attention.Default()
	attn.SetSink(wsHub.Broadcast)

	mux := http.NewServeMux()
	mux.HandleFunc("/health", func(w http.ResponseWriter, r *http.Request) {
		writeJSON(w, http.StatusOK, map[string]bool{"ok": true})
	})
	for _, a := range agents {
		attn.Handle(a.name, a.manager.AnswerAttention)
		mux.Handle(a.apiPrefix, a.manager)
	}
	mux.Handle("/api/attention", attn)
	mux.Handle("/api/attention/", attn)
	mux.Handle("/api/checkpoints/", checkpoint.NewManager(homeDir))
	mux.HandleFunc("/ws", wsHub.ServeWS)

	return &daemon{
		cfg:     cfg,
		token:   token,
		agents:  agents,
		wsHub:   wsHub,
		handler: withRecover(withAuth(token, mux)),
	}
}

func (d *daemon) stopAll() {
	d.wsHub.Close()
	for _, a := range d.agents {
		a.manager.StopAll()
	}
}

func withAuth(token string, next http.Handler) http.Handler {
	expected := []byte(token)
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path == "/health" {
			next.ServeHTTP(w, r)
			return
		}
		if !authorized(expected, r) {
			writeJSON(w, http.StatusUnauthorized, map[string]string{"error": "unauthorized"})
			return
		}
		next.ServeHTTP(w, r)
	})
}

func authorized(expected []byte, r *http.Request) bool {
	if auth := r.Header.Get("Authorization"); strings.HasPrefix(auth, "Bearer ") {
		if constantEqual(expected, strings.TrimSpace(strings.TrimPrefix(auth, "Bearer "))) {
			return true
		}
	}
	if hdr := strings.TrimSpace(r.Header.Get("X-Icode-Token")); hdr != "" {
		if constantEqual(expected, hdr) {
			return true
		}
	}
	if isWebSocketRequest(r) {
		if q := strings.TrimSpace(r.URL.Query().Get("token")); q != "" {
			return constantEqual(expected, q)
		}
	}
	return false
}

func isWebSocketRequest(r *http.Request) bool {
	if r.URL.Path == "/ws" || strings.HasSuffix(r.URL.Path, "/ws") {
		return true
	}
	return strings.EqualFold(r.Header.Get("Upgrade"), "websocket")
}

func constantEqual(expected []byte, candidate string) bool {
	if len(expected) == 0 || len(candidate) != len(expected) {
		return false
	}
	return subtle.ConstantTimeCompare(expected, []byte(candidate)) == 1
}

func withRecover(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		defer func() {
			if rec := recover(); rec != nil {
				log.Printf("[agentd] panic handling %s %s: %v", r.Method, r.URL.Path, rec)
				writeJSON(w, http.StatusInternalServerError, map[string]string{"error": "internal server error"})
			}
		}()
		next.ServeHTTP(w, r)
	})
}

func writeJSON(w http.ResponseWriter, code int, v interface{}) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(code)
	_ = json.NewEncoder(w).Encode(v)
}
