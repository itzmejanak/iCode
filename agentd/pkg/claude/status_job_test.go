package claude

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"
)

func TestHandleStatusIncludesJob(t *testing.T) {
	home := t.TempDir()
	m := NewManager(home, home, "/nonexistent/claude")
	code := 1
	m.jobMu.Lock()
	m.job = &cliJob{Kind: "install", Running: false, ExitCode: &code, Started: time.Now()}
	_, _ = m.job.Write([]byte("Error: boom\n"))
	m.jobMu.Unlock()

	rec := httptest.NewRecorder()
	m.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/api/claude/status", nil))
	if rec.Code != http.StatusOK {
		t.Fatalf("expected 200, got %d: %s", rec.Code, rec.Body.String())
	}
	var body map[string]interface{}
	if err := json.Unmarshal(rec.Body.Bytes(), &body); err != nil {
		t.Fatalf("invalid json: %v", err)
	}
	job, ok := body["job"].(map[string]interface{})
	if !ok || job["kind"] != "install" || job["log"] != "Error: boom\n" {
		t.Fatalf("expected job snapshot in status response, got %v", body["job"])
	}
}
