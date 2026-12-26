package cliutil

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"strings"
	"time"
)

// Release contains metadata only. A missing agent is distinct from a failed lookup.
type Release struct {
	State   string `json:"state"`
	Current string `json:"current,omitempty"`
	Latest  string `json:"latest,omitempty"`
}

func Versions(current, latest string) Release {
	if current == "" || latest == "" {
		return Release{State: "failed"}
	}
	return Release{State: "versions", Current: current, Latest: latest}
}

type ReleaseCheck func(context.Context) Release

func ReleaseHandler(checks map[string]ReleaseCheck) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		check := checks[strings.TrimPrefix(r.URL.Path, "/api/agent-updates/")]
		result := Release{State: "absent"}
		if check != nil {
			ctx, cancel := context.WithTimeout(r.Context(), 30*time.Second)
			defer cancel()
			result = check(ctx)
		}
		w.Header().Set("Content-Type", "application/json")
		w.Header().Set("Cache-Control", "no-store")
		json.NewEncoder(w).Encode(result)
	}
}

// URLs are chosen by the bridge, never provided by a client.
func ReleaseData(ctx context.Context, url string, limit int64) ([]byte, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, url, nil)
	if err != nil {
		return nil, err
	}
	req.Header.Set("User-Agent", "icode-agentd")
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return nil, errors.New("release metadata unavailable")
	}
	data, err := io.ReadAll(io.LimitReader(resp.Body, limit+1))
	if int64(len(data)) > limit {
		return nil, errors.New("oversized release metadata")
	}
	return data, err
}
