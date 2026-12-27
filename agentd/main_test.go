package main

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

func newTestDaemon(t *testing.T, token string) *daemon {
	t.Helper()
	home := t.TempDir()
	ws := t.TempDir()
	d := newDaemon(options{
		bind:      "127.0.0.1",
		port:      "0",
		home:      home,
		workspace: ws,
	}, token)
	t.Cleanup(d.stopAll)
	return d
}

func TestHealthSkipsAuth(t *testing.T) {
	d := newTestDaemon(t, "secret-token")
	req := httptest.NewRequest(http.MethodGet, "/health", nil)
	rec := httptest.NewRecorder()
	d.handler.ServeHTTP(rec, req)

	if rec.Code != http.StatusOK {
		t.Fatalf("expected 200, got %d (%s)", rec.Code, rec.Body.String())
	}
	var body map[string]bool
	if err := json.Unmarshal(rec.Body.Bytes(), &body); err != nil || !body["ok"] {
		t.Fatalf("unexpected health body: %q (err=%v)", rec.Body.String(), err)
	}
}

func TestProtectedEndpointsRequireBearerToken(t *testing.T) {
	const token = "test-bearer-token-0123456789"
	d := newTestDaemon(t, token)

	routes := []string{
		"/api/opencode/status",
		"/api/larpcode/status",
		"/api/codex/status",
		"/api/claude/status",
		"/api/dsh/status",
		"/api/agy/status",
		"/api/attention",
	}

	for _, path := range routes {
		t.Run("no-auth "+path, func(t *testing.T) {
			req := httptest.NewRequest(http.MethodGet, path, nil)
			rec := httptest.NewRecorder()
			d.handler.ServeHTTP(rec, req)
			if rec.Code != http.StatusUnauthorized {
				t.Fatalf("%s without auth: expected 401, got %d", path, rec.Code)
			}
		})

		t.Run("wrong-auth "+path, func(t *testing.T) {
			req := httptest.NewRequest(http.MethodGet, path, nil)
			req.Header.Set("Authorization", "Bearer wrong-token")
			rec := httptest.NewRecorder()
			d.handler.ServeHTTP(rec, req)
			if rec.Code != http.StatusUnauthorized {
				t.Fatalf("%s with wrong token: expected 401, got %d", path, rec.Code)
			}
		})

		t.Run("bearer-auth "+path, func(t *testing.T) {
			req := httptest.NewRequest(http.MethodGet, path, nil)
			req.Header.Set("Authorization", "Bearer "+token)
			rec := httptest.NewRecorder()
			d.handler.ServeHTTP(rec, req)
			if rec.Code != http.StatusOK {
				t.Fatalf("%s with bearer auth: expected 200, got %d (%s)", path, rec.Code, strings.TrimSpace(rec.Body.String()))
			}
		})
	}
}

func TestXHeaderAndWebSocketQueryAuth(t *testing.T) {
	const token = "ws-token-abcdef"
	d := newTestDaemon(t, token)

	req := httptest.NewRequest(http.MethodGet, "/api/attention", nil)
	req.Header.Set("X-Icode-Token", token)
	rec := httptest.NewRecorder()
	d.handler.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("X-Icode-Token expected 200, got %d", rec.Code)
	}

	// Query token is rejected on ordinary REST endpoints...
	restQuery := httptest.NewRequest(http.MethodGet, "/api/attention?token="+token, nil)
	recRest := httptest.NewRecorder()
	d.handler.ServeHTTP(recRest, restQuery)
	if recRest.Code != http.StatusUnauthorized {
		t.Fatalf("REST query token expected 401, got %d", recRest.Code)
	}

	// ...and accepted on WebSocket endpoints (fails upgrade with 400, not 401).
	wsQuery := httptest.NewRequest(http.MethodGet, "/ws?token="+token, nil)
	recWS := httptest.NewRecorder()
	d.handler.ServeHTTP(recWS, wsQuery)
	if recWS.Code == http.StatusUnauthorized {
		t.Fatalf("WS query token should pass auth, got 401")
	}
}

func TestLoopbackValidation(t *testing.T) {
	for _, addr := range []string{"127.0.0.1", "::1", "localhost"} {
		if !isLoopbackBind(addr) {
			t.Errorf("expected %q to be loopback", addr)
		}
	}
	for _, addr := range []string{"0.0.0.0", "192.168.1.10", "::"} {
		if isLoopbackBind(addr) {
			t.Errorf("expected %q NOT to be loopback", addr)
		}
	}
}

func TestRegisteredAgentsTableCoversAllRoutes(t *testing.T) {
	const token = "registered-agents-token"
	d := newTestDaemon(t, token)
	if len(d.agents) != 6 {
		t.Fatalf("expected 6 registered agents, got %d", len(d.agents))
	}
	for _, a := range d.agents {
		t.Run(a.name, func(t *testing.T) {
			req := httptest.NewRequest(http.MethodGet, a.apiPrefix+"status", nil)
			req.Header.Set("Authorization", "Bearer "+token)
			rec := httptest.NewRecorder()
			d.handler.ServeHTTP(rec, req)
			if rec.Code != http.StatusOK {
				t.Fatalf("%sstatus expected 200, got %d (%s)", a.apiPrefix, rec.Code, strings.TrimSpace(rec.Body.String()))
			}
		})
	}
}
