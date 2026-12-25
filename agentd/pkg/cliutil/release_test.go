package cliutil

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"testing"
)

func TestReleaseHandlerRoutesOnlyRequestedCheck(t *testing.T) {
	calls := 0
	mux := http.NewServeMux()
	mux.HandleFunc("GET /api/agent-updates/", ReleaseHandler(map[string]ReleaseCheck{
		"claude": func(ctx context.Context) Release {
			calls++
			if _, ok := ctx.Deadline(); !ok {
				t.Error("unbounded check")
			}
			return Versions("1.0.0", "1.0.1")
		},
	}))
	for _, tc := range []struct{ path, state string }{
		{"disabled", "absent"}, {"claude", "versions"}, {"claude/update", "absent"},
	} {
		rec := httptest.NewRecorder()
		mux.ServeHTTP(rec, httptest.NewRequest("GET", "/api/agent-updates/"+tc.path, nil))
		var result Release
		if err := json.Unmarshal(rec.Body.Bytes(), &result); err != nil || result.State != tc.state {
			t.Fatalf("%s: %s", tc.path, rec.Body)
		}
	}
	rec := httptest.NewRecorder()
	mux.ServeHTTP(rec, httptest.NewRequest("POST", "/api/agent-updates/claude", nil))
	if calls != 1 || rec.Code != http.StatusMethodNotAllowed {
		t.Fatalf("calls=%d POST status=%d", calls, rec.Code)
	}
}

func TestReleaseDataRequiresSuccessfulBoundedResponse(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path == "/missing" {
			http.NotFound(w, r)
			return
		}
		w.Write([]byte("1.2.3"))
	}))
	defer server.Close()
	if data, err := ReleaseData(context.Background(), server.URL, 5); err != nil || string(data) != "1.2.3" {
		t.Fatalf("got %q, %v", data, err)
	}
	if _, err := ReleaseData(context.Background(), server.URL, 4); err == nil {
		t.Fatal("accepted oversized response")
	}
	if _, err := ReleaseData(context.Background(), server.URL+"/missing", 128); err == nil {
		t.Fatal("accepted unavailable release")
	}
}
