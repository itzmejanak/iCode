package cliutil

import (
	"context"
	"crypto/tls"
	"errors"
	"net/http"
	"time"
)

// RetryWaits is how long an installer waits before each further try; their number is the number of further tries.
var RetryWaits = []time.Duration{time.Second, 3 * time.Second}

// Client is the client every installer goes to the network with; a timeout of 0 is none. A phone's connection often
// drops for a moment, so a request that got no answer, or a server's "not now", is sent again after RetryWaits. Only
// GET and HEAD are: they may be sent twice. What was cut off while it came is the caller's, who knows how much is there.
func Client(timeout time.Duration) *http.Client {
	return &http.Client{Timeout: timeout, Transport: retrying{http.DefaultTransport}}
}

type retrying struct{ next http.RoundTripper }

func (t retrying) RoundTrip(req *http.Request) (*http.Response, error) {
	resp, err := t.next.RoundTrip(req)
	if req.Method != http.MethodGet && req.Method != http.MethodHead {
		return resp, err
	}
	for _, wait := range RetryWaits {
		if !passing(resp, err) || !Pause(req.Context(), wait) {
			break
		}
		if resp != nil {
			resp.Body.Close()
		}
		resp, err = t.next.RoundTrip(req)
	}
	return resp, err
}

// passing tells whether a failure may be gone in a moment. A certificate that is not trusted stays so.
func passing(resp *http.Response, err error) bool {
	if err != nil {
		var untrusted *tls.CertificateVerificationError
		return !errors.As(err, &untrusted)
	}
	switch resp.StatusCode {
	case http.StatusRequestTimeout, http.StatusBadGateway, http.StatusServiceUnavailable, http.StatusGatewayTimeout:
		return true
	}
	return false
}

// Pause waits, or returns false at once when ctx ends.
func Pause(ctx context.Context, wait time.Duration) bool {
	timer := time.NewTimer(wait)
	defer timer.Stop()
	select {
	case <-ctx.Done():
		return false
	case <-timer.C:
		return true
	}
}
