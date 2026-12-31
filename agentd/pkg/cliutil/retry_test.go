package cliutil

import (
	"context"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

func quickRetries(t *testing.T) {
	prev := RetryWaits
	RetryWaits = []time.Duration{time.Millisecond, time.Millisecond}
	t.Cleanup(func() { RetryWaits = prev })
}

// answering serves each of answers in turn, the last one again and again; "drop" closes the connection unanswered.
func answering(t *testing.T, answers ...int) (*httptest.Server, *int) {
	asked := 0
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		answer := answers[min(asked, len(answers)-1)]
		asked++
		if answer == drop {
			conn, _, err := w.(http.Hijacker).Hijack()
			if err != nil {
				t.Error(err)
				return
			}
			conn.Close()
			return
		}
		w.WriteHeader(answer)
	}))
	t.Cleanup(srv.Close)
	return srv, &asked
}

const drop = 0

func TestClientTriesAgainWhatMayPass(t *testing.T) {
	quickRetries(t)
	for name, c := range map[string]struct {
		answers []int
		status  int
		asked   int
	}{
		"dropped once":        {[]int{drop, 200}, 200, 2},
		"busy, then dropped":  {[]int{503, drop, 200}, 200, 3},
		"busy to the end":     {[]int{503}, 503, 3},
		"dropped to the end":  {[]int{drop}, 0, 3},
		"not there":           {[]int{404}, 404, 1},
		"asked too often":     {[]int{429}, 429, 1},
		"answered right away": {[]int{200}, 200, 1},
	} {
		t.Run(name, func(t *testing.T) {
			srv, asked := answering(t, c.answers...)
			// Without keep-alive: Go itself sends a GET again when a kept connection turns out closed.
			req, _ := http.NewRequest(http.MethodGet, srv.URL, nil)
			req.Close = true
			resp, err := Client(0).Do(req)
			status := 0
			if err == nil {
				status = resp.StatusCode
				resp.Body.Close()
			}
			if status != c.status || *asked != c.asked {
				t.Fatalf("status %d after %d requests, want %d after %d (err %v)", status, *asked, c.status, c.asked, err)
			}
		})
	}
}

func TestClientSendsNothingTwiceThatChangesSomething(t *testing.T) {
	quickRetries(t)
	srv, asked := answering(t, 503)
	resp, err := Client(0).Post(srv.URL, "text/plain", strings.NewReader("x"))
	if err != nil {
		t.Fatal(err)
	}
	resp.Body.Close()
	if *asked != 1 {
		t.Fatalf("a POST was sent %d times", *asked)
	}
}

func TestClientStopsWaitingWhenTheInstallIsCancelled(t *testing.T) {
	prev := RetryWaits
	RetryWaits = []time.Duration{time.Hour}
	t.Cleanup(func() { RetryWaits = prev })
	srv, asked := answering(t, drop)
	ctx, cancel := context.WithTimeout(t.Context(), 50*time.Millisecond)
	defer cancel()
	req, _ := http.NewRequestWithContext(ctx, http.MethodGet, srv.URL, nil)
	req.Close = true
	if _, err := Client(0).Do(req); err == nil || *asked != 1 {
		t.Fatalf("err=%v, requests=%d", err, *asked)
	}
}
