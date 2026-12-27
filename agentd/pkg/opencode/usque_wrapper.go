package opencode

import (
	"bytes"
	"compress/gzip"
	"context"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strconv"
	"strings"
	"time"

	"icode-agentd/pkg/cliutil"
)

const (
	usqueWrapperMarker = "# Managed by iCode: usque --system-dns wrapper"
	maxBufferedBody    = 64 << 10
	larpCodePostTimout = 185 * time.Second
)

func (m *Manager) usqueWrapperPath() string {
	return filepath.Join(m.dataDir(), "usque")
}

func (m *Manager) usqueDepsDir() string {
	// xdgDir("XDG_DATA_HOME", ".local", "share") already ends in ".../opencode".
	return filepath.Join(m.xdgDir("XDG_DATA_HOME", ".local", "share"), "larpcode", "deps", "usque")
}

func isUsqueWrapperFile(path string) bool {
	f, err := os.Open(path)
	if err != nil {
		return false
	}
	defer f.Close()
	buf := make([]byte, 256)
	n, _ := f.Read(buf)
	return bytes.Contains(buf[:n], []byte(usqueWrapperMarker))
}

func isExecutableRegularFile(path string) bool {
	fi, err := os.Stat(path)
	return err == nil && fi.Mode().IsRegular() && fi.Mode().Perm()&0111 != 0
}

func compareVersionDir(a, b string) int {
	pa := strings.Split(strings.TrimPrefix(a, "v"), ".")
	pb := strings.Split(strings.TrimPrefix(b, "v"), ".")
	n := len(pa)
	if len(pb) > n {
		n = len(pb)
	}
	for i := 0; i < n; i++ {
		sa, sb := "0", "0"
		if i < len(pa) {
			sa = pa[i]
		}
		if i < len(pb) {
			sb = pb[i]
		}
		na, erra := strconv.Atoi(sa)
		nb, errb := strconv.Atoi(sb)
		if erra == nil && errb == nil {
			if na != nb {
				if na < nb {
					return -1
				}
				return 1
			}
			continue
		}
		if cmp := strings.Compare(sa, sb); cmp != 0 {
			return cmp
		}
	}
	return 0
}

func (m *Manager) findRealUsque() string {
	wrapPath := m.usqueWrapperPath()
	depsDir := m.usqueDepsDir()
	var bestVer, bestPath string
	if entries, err := os.ReadDir(depsDir); err == nil {
		for _, entry := range entries {
			if !entry.IsDir() {
				continue
			}
			cand := filepath.Join(depsDir, entry.Name(), "usque")
			if !isExecutableRegularFile(cand) || cliutil.SamePath(cand, wrapPath) || isUsqueWrapperFile(cand) {
				continue
			}
			if bestPath == "" || compareVersionDir(entry.Name(), bestVer) > 0 {
				bestVer, bestPath = entry.Name(), cand
			}
		}
	}
	if bestPath != "" {
		return bestPath
	}
	if p, err := exec.LookPath("usque"); err == nil &&
		isExecutableRegularFile(p) && !cliutil.SamePath(p, wrapPath) && !isUsqueWrapperFile(p) {
		return p
	}
	return ""
}

func shellSingleQuote(s string) string {
	return "'" + strings.ReplaceAll(s, "'", "'\\''") + "'"
}

// ensureUsqueWrapper injects --system-dns into `usque l4-http-proxy` so MASQUE resolves DNS
// via iCode's /etc/resolv.conf (127.0.0.53 Android DNS stub) instead of hardcoded Quad9.
// When usque is not yet installed, returns ("", false) so LarpCode auto-downloads it cleanly.
func (m *Manager) ensureUsqueWrapper() (string, bool) {
	if !m.flavorOrDefault().LarpCodeRoutes || runtime.GOOS == "windows" || strings.TrimSpace(os.Getenv("LARPCODE_USQUE_BIN")) != "" {
		return "", false
	}
	wrapPath := m.usqueWrapperPath()
	realBin := m.findRealUsque()
	if realBin == "" {
		if isUsqueWrapperFile(wrapPath) {
			_ = os.Remove(wrapPath)
		}
		return "", false
	}
	if err := os.MkdirAll(m.dataDir(), 0700); err != nil {
		return "", false
	}
	script := "#!/bin/sh\n" +
		usqueWrapperMarker + "\n" +
		"REAL=" + shellSingleQuote(realBin) + "\n" +
		"if [ \"${1:-}\" = \"l4-http-proxy\" ]; then\n" +
		"  for arg in \"$@\"; do\n" +
		"    case \"$arg\" in\n" +
		"      --system-dns|--system-dns=*|-d|--dns|--dns=*)\n" +
		"        exec \"$REAL\" \"$@\"\n" +
		"        ;;\n" +
		"    esac\n" +
		"  done\n" +
		"  shift\n" +
		"  exec \"$REAL\" l4-http-proxy --system-dns \"$@\"\n" +
		"fi\n" +
		"exec \"$REAL\" \"$@\"\n"

	tmp, err := os.CreateTemp(m.dataDir(), ".usque-*")
	if err != nil {
		return "", false
	}
	tmpPath := tmp.Name()
	cleanup := true
	defer func() {
		if cleanup {
			_ = os.Remove(tmpPath)
		}
	}()
	if _, err := tmp.WriteString(script); err != nil {
		_ = tmp.Close()
		return "", false
	}
	if err := tmp.Chmod(0700); err != nil {
		_ = tmp.Close()
		return "", false
	}
	if err := tmp.Close(); err != nil {
		return "", false
	}
	if err := os.Rename(tmpPath, wrapPath); err != nil {
		return "", false
	}
	cleanup = false
	return wrapPath, true
}

func (m *Manager) isUsqueWrapped() bool {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.usqueWrapped
}

func shouldRetryUsqueWithSystemDNS(body []byte) bool {
	var payload struct {
		Error       string `json:"error"`
		EgressState struct {
			Phase string `json:"phase"`
			Step  string `json:"step"`
			Error string `json:"error"`
		} `json:"egressState"`
		State struct {
			Phase string `json:"phase"`
			Step  string `json:"step"`
			Error string `json:"error"`
		} `json:"state"`
	}
	if json.Unmarshal(body, &payload) != nil {
		return false
	}
	st := payload.EgressState
	if st.Phase == "" {
		st = payload.State
	}
	if st.Phase != "failed" {
		return false
	}
	errLower := strings.ToLower(st.Error + " " + payload.Error)
	return st.Step == "trace" || st.Step == "ready" || st.Step == "start" ||
		strings.Contains(errLower, "trace probe timed out") ||
		strings.Contains(errLower, "dns resolution failed") ||
		strings.Contains(errLower, "i/o timeout")
}

func (m *Manager) postLarpCodeUpstream(ctx context.Context, rest, rawQuery string, inHeader http.Header, body []byte) (int, string, []byte, error) {
	base, password := m.target()
	targetURL := base.String() + "/_larpcode" + rest
	if rawQuery != "" {
		targetURL += "?" + rawQuery
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, targetURL, bytes.NewReader(body))
	if err != nil {
		return 0, "", nil, err
	}
	for name, vals := range inHeader {
		ln := strings.ToLower(name)
		if strings.HasPrefix(ln, "x-ag") || ln == "authorization" || ln == "cookie" ||
			ln == "origin" || ln == "referer" || ln == "host" || ln == "content-length" ||
			ln == "accept-encoding" || ln == "connection" || ln == "keep-alive" ||
			ln == "proxy-authenticate" || ln == "proxy-authorization" || ln == "te" ||
			ln == "trailer" || ln == "transfer-encoding" || ln == "upgrade" {
			continue
		}
		for _, v := range vals {
			req.Header.Add(name, v)
		}
	}
	req.SetBasicAuth("opencode", password)
	resp, err := (&http.Client{Timeout: larpCodePostTimout}).Do(req)
	if err != nil {
		return 0, "", nil, err
	}
	defer resp.Body.Close()
	reader := io.Reader(resp.Body)
	if strings.EqualFold(resp.Header.Get("Content-Encoding"), "gzip") {
		gz, gzErr := gzip.NewReader(resp.Body)
		if gzErr != nil {
			return 0, "", nil, gzErr
		}
		defer gz.Close()
		reader = gz
	}
	data, readErr := io.ReadAll(io.LimitReader(reader, 4<<20))
	if readErr != nil {
		return 0, "", nil, readErr
	}
	return resp.StatusCode, resp.Header.Get("Content-Type"), data, nil
}

func (m *Manager) handleLarpCodeProxy(w http.ResponseWriter, r *http.Request, rest string) {
	// Never expose proxy listener credentials outside agentd.
	if rest == "/egress/client" || strings.HasPrefix(rest, "/egress/client/") {
		writeJSON(w, http.StatusForbidden, map[string]interface{}{"ok": false, "error": "egress client credentials are not exposed"})
		return
	}
	needsFreshInstallRecovery := r.Method == http.MethodPost &&
		(rest == "/settings" || rest == "/egress/setup") &&
		runtime.GOOS != "windows" &&
		strings.TrimSpace(os.Getenv("LARPCODE_USQUE_BIN")) == "" &&
		!m.isUsqueWrapped()
	if !needsFreshInstallRecovery {
		m.proxyTo(w, r, "/_larpcode", rest, false)
		return
	}

	f := m.flavorOrDefault()
	if err := m.Ensure(r.Context()); err != nil {
		writeJSON(w, http.StatusServiceUnavailable, map[string]interface{}{"success": false, "error": err.Error(), "opencode_unavailable": true})
		return
	}
	if !m.isUsqueWrapped() && m.findRealUsque() != "" {
		m.Stop()
		if ensureErr := m.Ensure(r.Context()); ensureErr != nil {
			writeJSON(w, http.StatusServiceUnavailable, map[string]interface{}{"success": false, "error": ensureErr.Error(), "opencode_unavailable": true})
			return
		}
	}
	reqBody, err := io.ReadAll(io.LimitReader(r.Body, maxBufferedBody+1))
	if err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]interface{}{"success": false, "error": "could not read request body"})
		return
	}
	if len(reqBody) > maxBufferedBody {
		writeJSON(w, http.StatusRequestEntityTooLarge, map[string]interface{}{"success": false, "error": "request body too large"})
		return
	}

	status, ct, body, err := m.postLarpCodeUpstream(r.Context(), rest, r.URL.RawQuery, r.Header, reqBody)
	if err != nil {
		if errors.Is(err, context.Canceled) {
			return
		}
		writeJSON(w, http.StatusBadGateway, map[string]interface{}{"success": false, "error": f.DisplayName + " did not answer: " + err.Error(), "opencode_unavailable": true})
		return
	}
	if shouldRetryUsqueWithSystemDNS(body) && !m.isUsqueWrapped() && m.findRealUsque() != "" {
		m.Stop()
		if ensureErr := m.Ensure(r.Context()); ensureErr == nil && m.isUsqueWrapped() {
			if rStatus, rCT, rBody, rErr := m.postLarpCodeUpstream(r.Context(), rest, r.URL.RawQuery, r.Header, reqBody); rErr == nil {
				status, ct, body = rStatus, rCT, rBody
			}
		}
	}
	w.Header().Del("Content-Encoding")
	if ct != "" {
		w.Header().Set("Content-Type", ct)
	}
	w.WriteHeader(status)
	_, _ = w.Write(body)
}
