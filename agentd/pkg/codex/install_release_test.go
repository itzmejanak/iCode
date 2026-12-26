package codex

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync/atomic"
	"testing"
)

func TestFetchLatestReleasePrefersOpenAICDN(t *testing.T) {
	const target = "aarch64-unknown-linux-musl"
	var githubCalls atomic.Int32
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/openai/channels/latest":
			if got := r.Header.Get("User-Agent"); got == "" {
				t.Errorf("expected User-Agent header on OpenAI feed request")
			}
			_ = json.NewEncoder(w).Encode(releaseInfo{
				TagName: "rust-v0.180.0",
				Assets: []releaseAsset{
					{Name: "codex-" + target + ".tar.gz", URL: "https://releases.openai.com/codex/releases/0.180.0/codex-" + target + ".tar.gz", Digest: "sha256:abc"},
					{Name: "codex-code-mode-host-" + target + ".tar.gz", URL: "https://releases.openai.com/codex/releases/0.180.0/codex-code-mode-host-" + target + ".tar.gz", Digest: "sha256:def"},
				},
			})
		default:
			githubCalls.Add(1)
			http.Error(w, "unexpected call", http.StatusInternalServerError)
		}
	}))
	defer srv.Close()

	oldOpenAI, oldGH, oldWeb := openAIReleaseURL, latestReleaseURL, githubWebLatestURL
	openAIReleaseURL = srv.URL + "/openai/channels/latest"
	latestReleaseURL = srv.URL + "/api/latest"
	githubWebLatestURL = srv.URL + "/openai/codex/releases/latest"
	defer func() { openAIReleaseURL, latestReleaseURL, githubWebLatestURL = oldOpenAI, oldGH, oldWeb }()

	j := &installJob{}
	rel, err := fetchLatestRelease(context.Background(), j, target)
	if err != nil {
		t.Fatalf("fetchLatestRelease failed: %v", err)
	}
	if rel.TagName != "rust-v0.180.0" {
		t.Fatalf("expected rust-v0.180.0, got %s", rel.TagName)
	}
	if githubCalls.Load() != 0 {
		t.Fatalf("expected 0 GitHub fallback calls, got %d", githubCalls.Load())
	}
	if a := rel.findAsset("codex-" + target + ".tar.gz"); a == nil || !strings.Contains(a.URL, "releases.openai.com") {
		t.Fatalf("expected OpenAI asset URL, got %+v", a)
	}
}

func TestFetchLatestReleaseFallsBackToWebRedirectOnGitHub403(t *testing.T) {
	const target = "aarch64-unknown-linux-musl"
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/openai/channels/latest":
			http.Error(w, "upstream down", http.StatusServiceUnavailable)
		case "/api/latest":
			http.Error(w, "rate limit exceeded", http.StatusForbidden)
		case "/openai/codex/releases/latest":
			w.Header().Set("Location", "/openai/codex/releases/tag/rust-v0.180.0")
			w.WriteHeader(http.StatusFound)
		default:
			http.NotFound(w, r)
		}
	}))
	defer srv.Close()

	oldOpenAI, oldGH, oldWeb := openAIReleaseURL, latestReleaseURL, githubWebLatestURL
	openAIReleaseURL = srv.URL + "/openai/channels/latest"
	latestReleaseURL = srv.URL + "/api/latest"
	githubWebLatestURL = srv.URL + "/openai/codex/releases/latest"
	defer func() { openAIReleaseURL, latestReleaseURL, githubWebLatestURL = oldOpenAI, oldGH, oldWeb }()

	j := &installJob{}
	rel, err := fetchLatestRelease(context.Background(), j, target)
	if err != nil {
		t.Fatalf("expected redirect fallback to succeed, got %v", err)
	}
	if rel.TagName != "rust-v0.180.0" {
		t.Fatalf("expected rust-v0.180.0, got %s", rel.TagName)
	}
	wantCodex := srv.URL + "/openai/codex/releases/download/rust-v0.180.0/codex-" + target + ".tar.gz"
	wantHost := srv.URL + "/openai/codex/releases/download/rust-v0.180.0/codex-code-mode-host-" + target + ".tar.gz"
	if a := rel.findAsset("codex-" + target + ".tar.gz"); a == nil || a.URL != wantCodex {
		t.Fatalf("expected codex asset URL %q, got %+v", wantCodex, a)
	}
	if a := rel.findAsset("codex-code-mode-host-" + target + ".tar.gz"); a == nil || a.URL != wantHost {
		t.Fatalf("expected host asset URL %q, got %+v", wantHost, a)
	}
}
