package opencode

import (
	"bytes"
	"compress/gzip"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"os/exec"
	"path/filepath"
	"slices"
	"strconv"
	"strings"
	"testing"
	"time"

	"icode-agentd/pkg/attention"
	"icode-agentd/pkg/cliutil"
)

func TestLarpCodeFlavorIsolationAndUninstallPreservesOpenCode(t *testing.T) {
	// A larpcode of this computer must not be found in place of the test's.
	t.Setenv("PATH", t.TempDir())
	t.Setenv("LARPCODE_BIN", "")
	home := t.TempDir()
	ws := t.TempDir()
	ocMgr := NewManager(home, ws, "")
	lpMgr := NewManagerWithFlavor(home, ws, "", LarpCodeFlavor())

	if ocMgr.dataDir() == lpMgr.dataDir() {
		t.Fatalf("expected isolated dataDir, both returned %q", ocMgr.dataDir())
	}
	if ocMgr.installDir() == lpMgr.installDir() {
		t.Fatalf("expected isolated installDir, both returned %q", ocMgr.installDir())
	}
	if lpMgr.flavorOrDefault().AttentionAgent != attention.LarpCode {
		t.Fatalf("expected attention.LarpCode, got %q", lpMgr.flavorOrDefault().AttentionAgent)
	}

	// Seed fake OpenCode install & data directories.
	ocBin := filepath.Join(home, ".opencode", "bin", "opencode")
	ocData := filepath.Join(home, ".local", "share", "opencode", "session.db")
	ocCfg := filepath.Join(home, ".config", "opencode", "opencode.json")
	for _, p := range []string{ocBin, ocData, ocCfg} {
		if err := os.MkdirAll(filepath.Dir(p), 0700); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(p, []byte("keep-opencode"), 0700); err != nil {
			t.Fatal(err)
		}
	}

	// Seed fake LarpCode install & isolated XDG data directories.
	lpBin := filepath.Join(home, ".larpcode", "bin", "larpcode")
	lpData := filepath.Join(home, ".larpcode", "xdg", "data", "opencode", "session.db")
	lpBridge := filepath.Join(lpMgr.dataDir(), "opencode.json")
	for _, p := range []string{lpBin, lpData, lpBridge} {
		if err := os.MkdirAll(filepath.Dir(p), 0700); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(p, []byte("remove-larpcode"), 0755); err != nil {
			t.Fatal(err)
		}
	}

	// Ensure XDG overrides in the host env cannot leak into LarpCode's xdgDir.
	t.Setenv("XDG_DATA_HOME", filepath.Join(home, "host-xdg-data"))
	if got := lpMgr.xdgDir("XDG_DATA_HOME", ".local", "share"); !strings.HasPrefix(got, filepath.Join(home, ".larpcode", "xdg")) {
		t.Fatalf("expected isolated LarpCode xdgDir, got %q", got)
	}

	info, _, _ := lpMgr.uninstallTargets()
	if !info.Installed || !info.CanUninstall {
		t.Fatalf("expected LarpCode to be removable, got %+v", info)
	}
	for _, dp := range info.DataPaths {
		if strings.Contains(dp, ".opencode") || strings.Contains(dp, ".local/share/opencode") || strings.Contains(dp, ".config/opencode") {
			t.Fatalf("LarpCode dataPaths leaked OpenCode path: %q", dp)
		}
	}

	job := &installJob{Kind: "uninstall", Running: true}
	if err := lpMgr.uninstall(job, true); err != nil {
		t.Fatalf("uninstall failed: %v", err)
	}

	for _, p := range []string{lpBin, lpData, lpBridge} {
		if _, err := os.Stat(p); !os.IsNotExist(err) {
			t.Fatalf("expected LarpCode path %q removed, err=%v", p, err)
		}
	}
	for _, p := range []string{ocBin, ocData, ocCfg} {
		if _, err := os.Stat(p); err != nil {
			t.Fatalf("expected OpenCode path %q preserved, err=%v", p, err)
		}
	}
}

func TestInstallLarpCodeVerifiesSHA256AndSkipsMatchingUpdate(t *testing.T) {
	// A larpcode of this computer must not be found in place of the test's.
	t.Setenv("PATH", t.TempDir())
	t.Setenv("LARPCODE_BIN", "")
	script := []byte("#!/bin/sh\necho 'larpcode 1.1.1'\n")
	sum := sha256.Sum256(script)
	validSHA := hex.EncodeToString(sum[:])

	var manifestURL string
	target, err := larpCodeTarget()
	if err != nil {
		t.Skipf("unsupported target in test env: %v", err)
	}
	srvSHA := validSHA
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/cli.json":
			w.Header().Set("Content-Type", "application/json")
			_ = json.NewEncoder(w).Encode(map[string]interface{}{
				"version": "1.1.1",
				"assets": map[string]interface{}{
					target: map[string]string{
						"url":    manifestURL + "/bin",
						"sha256": srvSHA,
					},
				},
			})
		case "/bin":
			_, _ = w.Write(script)
		default:
			http.NotFound(w, r)
		}
	}))
	defer srv.Close()
	manifestURL = srv.URL

	prev := larpCodeCLIJSONURL
	larpCodeCLIJSONURL = srv.URL + "/cli.json"
	t.Cleanup(func() { larpCodeCLIJSONURL = prev })

	mgr := NewManagerWithFlavor(t.TempDir(), t.TempDir(), "", LarpCodeFlavor())

	// Checksum mismatch must fail without installing binary.
	srvSHA = strings.Repeat("0", 64)
	badJob := &installJob{Kind: "install", Running: true}
	if err := mgr.install(t.Context(), badJob, false); err == nil {
		t.Fatal("expected SHA-256 mismatch error")
	}
	if _, err := os.Stat(filepath.Join(mgr.installDir(), "larpcode")); !os.IsNotExist(err) {
		t.Fatalf("binary must not be installed after checksum mismatch")
	}

	// Valid checksum installs and verifies version.
	srvSHA = validSHA
	okJob := &installJob{Kind: "install", Running: true}
	if err := mgr.install(t.Context(), okJob, false); err != nil {
		t.Fatalf("install failed: %v", err)
	}
	bin, err := mgr.ResolveBinary()
	if err != nil {
		t.Fatalf("ResolveBinary failed: %v", err)
	}
	if got := mgr.Version(bin); got != "1.1.1" {
		t.Fatalf("expected version 1.1.1, got %q", got)
	}

	// Update when already at 1.1.1 reports already latest.
	updJob := &installJob{Kind: "update", Running: true}
	if err := mgr.install(t.Context(), updJob, true); err != nil {
		t.Fatalf("update failed: %v", err)
	}
	if !strings.Contains(updJob.Log.String(), "already the latest version") {
		t.Fatalf("expected already-latest message, got: %s", updJob.Log.String())
	}

	if rel := mgr.CheckRelease(t.Context()); rel.State != "versions" || rel.Current != "1.1.1" || rel.Latest != "1.1.1" {
		t.Fatalf("expected release state versions 1.1.1/1.1.1, got %+v", rel)
	}
}

func TestLarpCodeDownloadCutOffTwiceGoesOnByItself(t *testing.T) {
	prev := cliutil.RetryWaits
	cliutil.RetryWaits = []time.Duration{time.Millisecond, time.Millisecond}
	t.Cleanup(func() { cliutil.RetryWaits = prev })
	whole := []byte(strings.Repeat("larpcode ", 1000))
	sum := sha256.Sum256(whole)
	const step = 3000
	var asked []string
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		asked = append(asked, r.Header.Get("Range"))
		from := (len(asked) - 1) * step
		if from > 0 {
			w.Header().Set("Content-Range", fmt.Sprintf("bytes %d-%d/%d", from, len(whole)-1, len(whole)))
		}
		w.Header().Set("Content-Length", strconv.Itoa(len(whole)-from))
		if from > 0 {
			w.WriteHeader(http.StatusPartialContent)
		}
		_, _ = w.Write(whole[from : from+step])
	}))
	defer srv.Close()
	mgr := NewManagerWithFlavor(t.TempDir(), t.TempDir(), "", LarpCodeFlavor())
	if err := os.MkdirAll(mgr.installDir(), 0700); err != nil {
		t.Fatal(err)
	}
	path, err := mgr.bringLarpCode(t.Context(), &installJob{Kind: "install", Running: true}, srv.URL, hex.EncodeToString(sum[:]))
	if err != nil {
		t.Fatal(err)
	}
	if got, _ := os.ReadFile(path); !bytes.Equal(got, whole) {
		t.Fatalf("got %d bytes that differ from the file", len(got))
	}
	if want := []string{"", "bytes=3000-", "bytes=6000-"}; !slices.Equal(asked, want) {
		t.Fatalf("asked %q, want %q", asked, want)
	}
}

func TestLarpCodeDownloadGoesOnWhereItStopped(t *testing.T) {
	whole := []byte(strings.Repeat("larpcode ", 1000))
	sum := sha256.Sum256(whole)
	wantSHA := hex.EncodeToString(sum[:])
	const cut = 4000
	var asked []string
	ranges := true
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		asked = append(asked, r.Header.Get("Range"))
		if len(asked) == 1 {
			// Cut off: fewer bytes come than were announced.
			w.Header().Set("Content-Length", strconv.Itoa(len(whole)))
			_, _ = w.Write(whole[:cut])
			return
		}
		if ranges {
			http.ServeContent(w, r, "", time.Time{}, bytes.NewReader(whole))
			return
		}
		_, _ = w.Write(whole)
	}))
	defer srv.Close()

	mgr := NewManagerWithFlavor(t.TempDir(), t.TempDir(), "", LarpCodeFlavor())
	if err := os.MkdirAll(mgr.installDir(), 0700); err != nil {
		t.Fatal(err)
	}
	other := mgr.larpCodePart(strings.Repeat("0", 64))
	if err := os.WriteFile(other, []byte("another release"), 0600); err != nil {
		t.Fatal(err)
	}
	job := &installJob{Kind: "install", Running: true}
	if _, err := mgr.downloadLarpCode(t.Context(), job, srv.URL, wantSHA); err == nil {
		t.Fatal("a download that was cut off must fail")
	}
	if _, err := os.Stat(other); !os.IsNotExist(err) {
		t.Fatalf("another release's part must go, err=%v", err)
	}
	path, err := mgr.downloadLarpCode(t.Context(), job, srv.URL, wantSHA)
	if err != nil {
		t.Fatalf("second try: %v", err)
	}
	if got, _ := os.ReadFile(path); !bytes.Equal(got, whole) {
		t.Fatalf("got %d bytes that differ from the file", len(got))
	}
	if asked[1] != "bytes=4000-" {
		t.Fatalf("the second try must ask for the rest, asked %q", asked[1])
	}
	// Whole already: nothing is asked again.
	if _, err := mgr.downloadLarpCode(t.Context(), job, srv.URL, wantSHA); err != nil || len(asked) != 2 {
		t.Fatalf("err=%v, requests=%d", err, len(asked))
	}

	// A server without ranges sends it all: it is written anew.
	ranges = false
	if err := os.WriteFile(path, whole[:cut], 0600); err != nil {
		t.Fatal(err)
	}
	if _, err := mgr.downloadLarpCode(t.Context(), job, srv.URL, wantSHA); err != nil {
		t.Fatalf("whole file: %v", err)
	}
	// What is there is not the file's beginning: the check finds it, and it goes.
	ranges = true
	if err := os.WriteFile(path, []byte("damaged"), 0600); err != nil {
		t.Fatal(err)
	}
	if _, err := mgr.downloadLarpCode(t.Context(), job, srv.URL, wantSHA); err == nil {
		t.Fatal("a damaged download must fail")
	}
	if _, err := os.Stat(path); !os.IsNotExist(err) {
		t.Fatalf("a damaged download must go, err=%v", err)
	}
}

func TestLarpCodeSideChannelProxyAndClientBlock(t *testing.T) {
	const testPassword = "larp-test-password-123"
	var gotPath, gotUser, gotPass, gotCustomAuth string
	upstream := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		gotPath = r.URL.Path
		gotUser, gotPass, _ = r.BasicAuth()
		gotCustomAuth = r.Header.Get("X-Ag-Secret")
		w.Header().Set("Content-Type", "application/json")
		_, _ = io.WriteString(w, `{"ok":true}`)
	}))
	defer upstream.Close()

	mgr := NewManagerWithFlavor(t.TempDir(), t.TempDir(), "", LarpCodeFlavor())
	mgr.address = strings.TrimPrefix(upstream.URL, "http://")
	mgr.password = testPassword
	// Start a lightweight live process so Ensure() sees a running daemon without spawning bun/larpcode.
	sleeper := exec.Command("sh", "-c", "sleep 30")
	if err := sleeper.Start(); err != nil {
		t.Fatal(err)
	}
	done := make(chan struct{})
	go func() {
		_ = sleeper.Wait()
		close(done)
	}()
	t.Cleanup(func() {
		_ = sleeper.Process.Kill()
		<-done
	})
	mgr.cmd = sleeper
	mgr.exited = done

	// /larpcode/egress/client MUST be blocked with 403 before touching upstream.
	for _, p := range []string{"/api/larpcode/larpcode/egress/client", "/api/larpcode/larpcode/egress/client/raw"} {
		blockedReq := httptest.NewRequest(http.MethodGet, p, nil)
		blockedRec := httptest.NewRecorder()
		mgr.ServeHTTP(blockedRec, blockedReq)
		if blockedRec.Code != http.StatusForbidden {
			t.Fatalf("expected 403 for %s, got %d (%s)", p, blockedRec.Code, blockedRec.Body.String())
		}
	}
	if gotPath != "" {
		t.Fatalf("upstream must not be called for /egress/client, got %q", gotPath)
	}

	// OpenCode flavor must NOT expose /larpcode/* routes.
	ocMgr := NewManager(t.TempDir(), t.TempDir(), "")
	ocReq := httptest.NewRequest(http.MethodGet, "/api/opencode/larpcode/settings", nil)
	ocRec := httptest.NewRecorder()
	ocMgr.ServeHTTP(ocRec, ocReq)
	if ocRec.Code != http.StatusNotFound {
		t.Fatalf("expected 404 for /larpcode/* on OpenCode flavor, got %d", ocRec.Code)
	}

	// Allowed side-channel route proxies to /_larpcode/settings with Basic Auth "opencode" and strips bridge headers.
	req := httptest.NewRequest(http.MethodGet, "/api/larpcode/larpcode/settings", nil)
	req.Header.Set("X-Ag-Secret", "should-strip")
	req.Header.Set("Authorization", "Bearer agentd-token")
	rec := httptest.NewRecorder()
	mgr.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("expected 200 for /larpcode/settings, got %d (%s)", rec.Code, rec.Body.String())
	}
	if gotPath != "/_larpcode/settings" {
		t.Fatalf("expected upstream path /_larpcode/settings, got %q", gotPath)
	}
	if gotUser != "opencode" || gotPass != testPassword {
		t.Fatalf("expected Basic Auth opencode/<password>, got %q/%q", gotUser, gotPass)
	}
	if gotCustomAuth != "" {
		t.Fatalf("expected X-Ag-Secret stripped, got %q", gotCustomAuth)
	}
}

func TestLarpCodeUsqueWrapperInjectsSystemDNSAndPreservesOtherCommands(t *testing.T) {
	home := t.TempDir()
	ws := t.TempDir()
	t.Setenv("LARPCODE_USQUE_BIN", "")
	t.Setenv("PATH", t.TempDir())

	lpMgr := NewManagerWithFlavor(home, ws, "", LarpCodeFlavor())
	ocMgr := NewManager(home, ws, "")

	if path, ok := ocMgr.ensureUsqueWrapper(); ok || path != "" {
		t.Fatalf("expected OpenCode flavor not to wrap usque, got (%q, %v)", path, ok)
	}

	depsDir := lpMgr.usqueDepsDir()
	var oldBin, newBin string
	for _, ver := range []string{"5.0.0", "5.10.0"} {
		bin := filepath.Join(depsDir, ver, "usque")
		if err := os.MkdirAll(filepath.Dir(bin), 0700); err != nil {
			t.Fatal(err)
		}
		script := "#!/bin/sh\nprintf '%s|%s\\n' \"$0\" \"$*\"\n"
		if err := os.WriteFile(bin, []byte(script), 0755); err != nil {
			t.Fatal(err)
		}
		if ver == "5.0.0" {
			oldBin = bin
		} else {
			newBin = bin
		}
	}
	_ = oldBin

	wrapPath, wrapped := lpMgr.ensureUsqueWrapper()
	if !wrapped {
		t.Fatal("expected ensureUsqueWrapper to return true when usque exists")
	}
	wantWrap := filepath.Join(lpMgr.dataDir(), "usque")
	if wrapPath != wantWrap {
		t.Fatalf("expected wrapper at %q, got %q", wantWrap, wrapPath)
	}

	cases := []struct {
		args []string
		want string
	}{
		{
			args: []string{"l4-http-proxy", "--config", "/tmp/c.json", "--bind", "127.0.0.1", "--port", "8080"},
			want: newBin + "|l4-http-proxy --system-dns --config /tmp/c.json --bind 127.0.0.1 --port 8080",
		},
		{
			args: []string{"l4-http-proxy", "--system-dns", "--config", "/tmp/c.json"},
			want: newBin + "|l4-http-proxy --system-dns --config /tmp/c.json",
		},
		{
			args: []string{"l4-http-proxy", "-d", "1.1.1.1", "--config", "/tmp/c.json"},
			want: newBin + "|l4-http-proxy -d 1.1.1.1 --config /tmp/c.json",
		},
		{
			args: []string{"register", "--accept-tos", "--config", "/tmp/c.json"},
			want: newBin + "|register --accept-tos --config /tmp/c.json",
		},
	}
	for _, tc := range cases {
		out, err := exec.Command(wrapPath, tc.args...).Output()
		if err != nil {
			t.Fatalf("wrapper %v failed: %v", tc.args, err)
		}
		got := strings.TrimSpace(string(out))
		if got != tc.want {
			t.Fatalf("wrapper %v:\n got: %q\nwant: %q", tc.args, got, tc.want)
		}
	}

	// Explicit user env override disables wrapping.
	t.Setenv("LARPCODE_USQUE_BIN", "/custom/usque")
	if path, ok := lpMgr.ensureUsqueWrapper(); ok || path != "" {
		t.Fatalf("expected explicit LARPCODE_USQUE_BIN to disable wrapper, got (%q, %v)", path, ok)
	}
	t.Setenv("LARPCODE_USQUE_BIN", "")

	// Removing deps/usque cleans up stale wrapper and returns ("", false).
	if err := os.RemoveAll(depsDir); err != nil {
		t.Fatal(err)
	}
	if path, ok := lpMgr.ensureUsqueWrapper(); ok || path != "" {
		t.Fatalf("expected missing usque to return (\"\", false), got (%q, %v)", path, ok)
	}
	if _, err := os.Stat(wrapPath); !os.IsNotExist(err) {
		t.Fatalf("expected stale wrapper removed, err=%v", err)
	}
}

func TestLarpCodeFreshInstallUsqueRetryDetection(t *testing.T) {
	cases := []struct {
		name string
		body string
		want bool
	}{
		{
			name: "trace failure step",
			body: `{"ok":false,"egressState":{"phase":"failed","step":"trace","error":"timeout"}}`,
			want: true,
		},
		{
			name: "trace probe timed out text",
			body: `{"ok":false,"state":{"phase":"failed","error":"trace probe timed out. Try WireGuard."}}`,
			want: true,
		},
		{
			name: "ready step failure",
			body: `{"ok":false,"egressState":{"phase":"failed","step":"ready","error":"timeout"}}`,
			want: true,
		},
		{
			name: "dns failure text",
			body: `{"ok":false,"egressState":{"phase":"failed","step":"other","error":"DNS resolution failed: i/o timeout"}}`,
			want: true,
		},
		{
			name: "ready state",
			body: `{"ok":true,"egressState":{"phase":"ready","exitIp":"2a09::1"}}`,
			want: false,
		},
		{
			name: "unrelated failure",
			body: `{"ok":false,"egressState":{"phase":"failed","step":"register","error":"rate limit"}}`,
			want: false,
		},
	}
	for _, tc := range cases {
		if got := shouldRetryUsqueWithSystemDNS([]byte(tc.body)); got != tc.want {
			t.Fatalf("%s: got %v, want %v", tc.name, got, tc.want)
		}
	}
}

func TestLarpCodePostUpstreamStripsAcceptEncodingAndDecodesForcedGzip(t *testing.T) {
	t.Setenv("PATH", t.TempDir())
	t.Setenv("LARPCODE_USQUE_BIN", "")
	var gotAcceptEnc string
	upstream := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		gotAcceptEnc = r.Header.Get("Accept-Encoding")
		var buf bytes.Buffer
		gz := gzip.NewWriter(&buf)
		_, _ = io.WriteString(gz, `{"ok":false,"egressState":{"phase":"failed","step":"trace","error":"trace probe timed out"}}`)
		_ = gz.Close()
		w.Header().Set("Content-Type", "application/json")
		w.Header().Set("Content-Encoding", "gzip")
		_, _ = w.Write(buf.Bytes())
	}))
	defer upstream.Close()

	mgr := NewManagerWithFlavor(t.TempDir(), t.TempDir(), "", LarpCodeFlavor())
	mgr.address = strings.TrimPrefix(upstream.URL, "http://")
	mgr.password = "pw"

	in := http.Header{}
	in.Set("Accept-Encoding", "br, deflate")
	in.Set("Content-Type", "application/json")
	in.Set("Connection", "keep-alive")
	status, ct, body, err := mgr.postLarpCodeUpstream(t.Context(), "/settings", "", in, []byte(`{"egress":"warp"}`))
	if err != nil {
		t.Fatalf("postLarpCodeUpstream failed: %v", err)
	}
	if status != http.StatusOK || !strings.Contains(ct, "application/json") {
		t.Fatalf("unexpected status/ct: %d %q", status, ct)
	}
	if strings.Contains(gotAcceptEnc, "br") || strings.Contains(gotAcceptEnc, "deflate") {
		t.Fatalf("expected caller Accept-Encoding stripped, got %q", gotAcceptEnc)
	}
	if !shouldRetryUsqueWithSystemDNS(body) {
		t.Fatalf("expected decoded plain JSON to trigger retry detection, got %q", string(body))
	}
}

func TestLarpCodeFreshInstallRecoveryWithGzipAndProactiveWrap(t *testing.T) {
	home := t.TempDir()
	ws := t.TempDir()
	t.Setenv("PATH", t.TempDir())
	t.Setenv("LARPCODE_USQUE_BIN", "")

	// Fake `larpcode` server written in POSIX sh + python3 so we can observe LARPCODE_USQUE_BIN across restarts.
	pyBin, err := exec.LookPath("python3")
	if err != nil {
		// Use standard system path since we wiped PATH for usque isolation.
		for _, cand := range []string{"/usr/bin/python3", "/usr/local/bin/python3"} {
			if _, serr := os.Stat(cand); serr == nil {
				pyBin = cand
				break
			}
		}
	}
	if pyBin == "" {
		t.Skip("python3 not found")
	}
	depsUsque := filepath.Join(home, ".larpcode", "xdg", "data", "opencode", "larpcode", "deps", "usque", "5.0.0", "usque")
	hitsFile := filepath.Join(home, "hits.log")
	fakeServer := filepath.Join(home, "fake-larpcode")
	script := "#!/bin/sh\n" +
		"exec " + shellSingleQuote(pyBin) + " - \"$@\" <<'PY'\n" +
		"import gzip, json, os, sys\n" +
		"from http.server import BaseHTTPRequestHandler, HTTPServer\n" +
		"args = sys.argv[1:]\n" +
		"host = args[args.index('--hostname') + 1]\n" +
		"port = int(args[args.index('--port') + 1])\n" +
		"deps_usque = " + "'" + depsUsque + "'" + "\n" +
		"hits_file = " + "'" + hitsFile + "'" + "\n" +
		"class H(BaseHTTPRequestHandler):\n" +
		"    def log_message(self, *a): pass\n" +
		"    def do_GET(self):\n" +
		"        if self.path == '/api/info':\n" +
		"            if self.headers.get('Authorization', '').startswith('Basic '):\n" +
		"                self.send_response(200); self.end_headers(); self.wfile.write(b'{\"ok\":true}')\n" +
		"            else:\n" +
		"                self.send_response(401); self.end_headers()\n" +
		"        else:\n" +
		"            self.send_response(200); self.end_headers(); self.wfile.write(b'{}')\n" +
		"    def do_POST(self):\n" +
		"        ln = int(self.headers.get('Content-Length', '0'))\n" +
		"        _ = self.rfile.read(ln)\n" +
		"        wrapped = os.environ.get('LARPCODE_USQUE_BIN', '')\n" +
		"        with open(hits_file, 'a') as f:\n" +
		"            f.write(f'{self.path}|{wrapped}|{self.headers.get(\"Accept-Encoding\",\"\")}\\n')\n" +
		"        if not wrapped:\n" +
		"            os.makedirs(os.path.dirname(deps_usque), exist_ok=True)\n" +
		"            with open(deps_usque, 'w') as uf:\n" +
		"                uf.write('#!/bin/sh\\nexit 0\\n')\n" +
		"            os.chmod(deps_usque, 0o755)\n" +
		"            raw = gzip.compress(json.dumps({'ok': False, 'egressState': {'phase': 'failed', 'step': 'trace', 'error': 'trace probe timed out'}}).encode())\n" +
		"            self.send_response(200)\n" +
		"            self.send_header('Content-Type', 'application/json')\n" +
		"            self.send_header('Content-Encoding', 'gzip')\n" +
		"            self.send_header('Content-Length', str(len(raw)))\n" +
		"            self.end_headers(); self.wfile.write(raw)\n" +
		"        else:\n" +
		"            raw = json.dumps({'ok': True, 'egressState': {'mode': 'warp', 'phase': 'ready', 'exitIp': '2a09::1'}}).encode()\n" +
		"            self.send_response(200)\n" +
		"            self.send_header('Content-Type', 'application/json')\n" +
		"            self.send_header('Content-Length', str(len(raw)))\n" +
		"            self.end_headers(); self.wfile.write(raw)\n" +
		"HTTPServer((host, port), H).serve_forever()\n" +
		"PY\n"
	if err := os.WriteFile(fakeServer, []byte(script), 0o755); err != nil {
		t.Fatal(err)
	}

	mgr := NewManagerWithFlavor(home, ws, fakeServer, LarpCodeFlavor())
	t.Cleanup(mgr.Stop)

	// (a) Fresh install: no usque yet -> attempt 1 downloads usque and returns gzipped trace timeout -> proxy restarts wrapped & retries!
	req1 := httptest.NewRequest(http.MethodPost, "/api/larpcode/larpcode/settings", strings.NewReader(`{"egress":"warp"}`))
	req1.Header.Set("Content-Type", "application/json")
	req1.Header.Set("Accept-Encoding", "gzip")
	rec1 := httptest.NewRecorder()
	mgr.ServeHTTP(rec1, req1)
	if rec1.Code != http.StatusOK || !strings.Contains(rec1.Body.String(), `"ready"`) || !strings.Contains(rec1.Body.String(), `"2a09::1"`) || rec1.Header().Get("Content-Encoding") != "" {
		t.Fatalf("fresh-install recovery failed: code=%d ce=%q body=%s", rec1.Code, rec1.Header().Get("Content-Encoding"), rec1.Body.String())
	}
	if !mgr.isUsqueWrapped() {
		t.Fatal("expected manager to be wrapped after retry recovery")
	}

	// (b) Proactive wrap-before-POST: simulate unwrapped daemon restarted while usque already exists on disk.
	mgr.Stop()
	mgr.mu.Lock()
	mgr.usqueWrapped = false
	mgr.mu.Unlock()
	_ = os.Remove(hitsFile)
	req2 := httptest.NewRequest(http.MethodPost, "/api/larpcode/larpcode/settings", strings.NewReader(`{"egress":"warp"}`))
	req2.Header.Set("Content-Type", "application/json")
	rec2 := httptest.NewRecorder()
	mgr.ServeHTTP(rec2, req2)
	if rec2.Code != http.StatusOK || !strings.Contains(rec2.Body.String(), `"ready"`) {
		t.Fatalf("proactive wrap failed: code=%d body=%s", rec2.Code, rec2.Body.String())
	}
	hitsBytes, _ := os.ReadFile(hitsFile)
	hits := strings.TrimSpace(string(hitsBytes))
	lines := strings.Split(hits, "\n")
	if len(lines) != 1 || !strings.Contains(lines[0], mgr.usqueWrapperPath()) {
		t.Fatalf("expected exactly 1 upstream hit already wrapped, got %q", hits)
	}
}
