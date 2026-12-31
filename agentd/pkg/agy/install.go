package agy

import (
	"archive/tar"
	"compress/gzip"
	"context"
	"crypto/sha512"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strings"
	"sync"
	"time"

	"icode-agentd/pkg/cliutil"
)

var (
	manifestBaseURL = "https://antigravity-cli-auto-updater-974169037036.us-central1.run.app/manifests"
	httpClient      = cliutil.Client(10 * time.Minute)
)

const maxBinaryBytes = 512 << 20

type installJob struct {
	mu       sync.Mutex
	Kind     string
	Running  bool
	ExitCode *int
	Log      strings.Builder
	Started  time.Time
}

func (j *installJob) logf(format string, a ...interface{}) {
	j.mu.Lock()
	defer j.mu.Unlock()
	fmt.Fprintf(&j.Log, format+"\n", a...)
}

func (j *installJob) snapshot() map[string]interface{} {
	j.mu.Lock()
	defer j.mu.Unlock()
	out := map[string]interface{}{
		"kind":    j.Kind,
		"running": j.Running,
		"log":     j.Log.String(),
		"started": j.Started,
	}
	if j.ExitCode != nil {
		out["exit_code"] = *j.ExitCode
	}
	return out
}

func (m *Manager) jobSnapshot() interface{} {
	m.jobMu.Lock()
	j := m.job
	m.jobMu.Unlock()
	if j == nil {
		return nil
	}
	return j.snapshot()
}

func (m *Manager) handleInstall(w http.ResponseWriter, r *http.Request, action string) {
	if action == "job" && r.Method == http.MethodGet {
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "job": m.jobSnapshot()})
		return
	}
	if r.Method != http.MethodPost {
		writeJSON(w, http.StatusMethodNotAllowed, map[string]interface{}{"success": false, "error": "POST only"})
		return
	}
	switch action {
	case "install", "update":
		m.launchJob(w, action, func(ctx context.Context, j *installJob) error {
			return m.install(ctx, j, action == "update")
		})
	case "uninstall":
		var body struct {
			DeleteData     bool `json:"delete_data"`
			DeleteSettings bool `json:"delete_settings"`
		}
		_ = json.NewDecoder(http.MaxBytesReader(w, r.Body, 4096)).Decode(&body)
		m.launchJob(w, "uninstall", func(ctx context.Context, j *installJob) error {
			return m.uninstall(ctx, j, body.DeleteData || body.DeleteSettings)
		})
	default:
		writeJSON(w, http.StatusNotFound, map[string]interface{}{"success": false, "error": "unknown cli endpoint"})
	}
}

func (m *Manager) launchJob(w http.ResponseWriter, kind string, run func(context.Context, *installJob) error) {
	m.jobMu.Lock()
	if m.job != nil {
		m.job.mu.Lock()
		running := m.job.Running
		m.job.mu.Unlock()
		if running {
			snap := m.job.snapshot()
			m.jobMu.Unlock()
			writeJSON(w, http.StatusConflict, map[string]interface{}{"success": false, "error": "another operation is already running", "job": snap})
			return
		}
	}
	j := &installJob{Kind: kind, Running: true, Started: time.Now()}
	m.job = j
	m.jobMu.Unlock()

	go func() {
		ctx, cancel := context.WithTimeout(context.Background(), 10*time.Minute)
		defer cancel()
		err := run(ctx, j)
		code := 0
		if err != nil {
			code = 1
			j.logf("ERROR: %v", err)
		}
		j.mu.Lock()
		j.Running = false
		j.ExitCode = &code
		j.mu.Unlock()
	}()
	writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "job": j.snapshot()})
}

func (m *Manager) targetBinPath() string {
	if m.BinPath != "" {
		return m.BinPath
	}
	return filepath.Join(m.HomeDir, ".local", "bin", "agy")
}

func (m *Manager) install(ctx context.Context, j *installJob, update bool) error {
	m.mu.Lock()
	wasRunning := m.proc != nil && m.proc.alive()
	m.mu.Unlock()

	if update {
		if bin, err := m.ResolveBinary(); err == nil {
			j.logf("Running agy update...")
			cmd := exec.CommandContext(ctx, bin, "update")
			cmd.Env = m.baseEnv()
			out, err := cmd.CombinedOutput()
			for _, line := range strings.Split(strings.TrimSpace(string(out)), "\n") {
				if line != "" {
					j.logf("%s", line)
				}
			}
			if err == nil {
				m.invalidateVersion()
				m.invalidateAuthCache()
				if wasRunning {
					m.Stop()
				}
				j.logf("Updated agy (%s).", m.Version(bin))
				return nil
			}
			j.logf("agy update failed (%v); downloading latest release manifest...", err)
		}
	}

	manifestURL := fmt.Sprintf("%s/%s_%s.json", strings.TrimRight(manifestBaseURL, "/"), runtime.GOOS, runtime.GOARCH)
	j.logf("Fetching release manifest...")
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, manifestURL, nil)
	if err != nil {
		return err
	}
	resp, err := httpClient.Do(req)
	if err != nil {
		return fmt.Errorf("failed to fetch manifest: %w", err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return fmt.Errorf("manifest request returned HTTP %d", resp.StatusCode)
	}
	var manifest struct {
		Version string `json:"version"`
		URL     string `json:"url"`
		SHA512  string `json:"sha512"`
	}
	if err := json.NewDecoder(io.LimitReader(resp.Body, 1<<20)).Decode(&manifest); err != nil {
		return fmt.Errorf("invalid release manifest: %w", err)
	}
	if !allowedDownloadURL(manifest.URL) {
		return errors.New("release manifest URL is not allowed")
	}
	expectedSum := strings.ToLower(strings.TrimSpace(manifest.SHA512))
	if expectedSum == "" {
		return errors.New("release manifest missing sha512 checksum")
	}

	j.logf("Downloading agy %s...", manifest.Version)
	tmpFile, err := os.CreateTemp("", "agy-download-*.tar.gz")
	if err != nil {
		return err
	}
	tmpPath := tmpFile.Name()
	defer os.Remove(tmpPath)

	gotSum, err := downloadAndHashSHA512(ctx, manifest.URL, tmpFile, j)
	_ = tmpFile.Close()
	if err != nil {
		return err
	}
	if gotSum != expectedSum {
		return fmt.Errorf("sha512 mismatch: expected %s, got %s", expectedSum, gotSum)
	}
	j.logf("Checksum verified. Extracting...")

	dest := m.targetBinPath()
	if err := os.MkdirAll(filepath.Dir(dest), 0o755); err != nil {
		return err
	}
	if err := extractAgyBinary(tmpPath, dest); err != nil {
		return err
	}
	m.invalidateVersion()
	m.invalidateAuthCache()
	if wasRunning {
		m.Stop()
	}
	v := m.Version(dest)
	if v == "" {
		v = manifest.Version
	}
	j.logf("Installed agy %s.", v)
	return nil
}

func allowedDownloadURL(raw string) bool {
	u, err := url.Parse(raw)
	if err != nil || u.Host == "" {
		return false
	}
	if u.Scheme == "https" {
		return true
	}
	if u.Scheme == "http" && isLoopbackURL(manifestBaseURL) && isLoopbackURL(raw) {
		return true
	}
	return false
}

func isLoopbackURL(raw string) bool {
	u, err := url.Parse(raw)
	if err != nil {
		return false
	}
	h := u.Hostname()
	return h == "127.0.0.1" || h == "localhost" || h == "::1"
}

func downloadAndHashSHA512(ctx context.Context, rawURL string, out *os.File, j *installJob) (string, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, rawURL, nil)
	if err != nil {
		return "", err
	}
	resp, err := httpClient.Do(req)
	if err != nil {
		return "", fmt.Errorf("download failed: %w", err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return "", fmt.Errorf("download returned HTTP %d", resp.StatusCode)
	}

	h := sha512.New()
	total := resp.ContentLength
	var written int64
	lastMilestone := 0
	buf := make([]byte, 32<<10)
	for {
		n, rerr := resp.Body.Read(buf)
		if n > 0 {
			if _, err := out.Write(buf[:n]); err != nil {
				return "", err
			}
			_, _ = h.Write(buf[:n])
			written += int64(n)
			if total > 0 {
				pct := int(written * 100 / total)
				if pct >= lastMilestone+15 || pct == 100 {
					lastMilestone = pct
					j.logf("Downloading %d%%", pct)
				}
			}
		}
		if rerr == io.EOF {
			break
		}
		if rerr != nil {
			return "", rerr
		}
	}
	return hex.EncodeToString(h.Sum(nil)), nil
}

func extractAgyBinary(tarGzPath, dest string) error {
	f, err := os.Open(tarGzPath)
	if err != nil {
		return err
	}
	defer f.Close()
	gz, err := gzip.NewReader(f)
	if err != nil {
		return fmt.Errorf("invalid gzip archive: %w", err)
	}
	defer gz.Close()

	tr := tar.NewReader(gz)
	tmpDest := dest + ".tmp"
	for {
		hdr, err := tr.Next()
		if err == io.EOF {
			break
		}
		if err != nil {
			return fmt.Errorf("invalid tar archive: %w", err)
		}
		if hdr.Typeflag != tar.TypeReg {
			continue
		}
		base := filepath.Base(hdr.Name)
		if base != "antigravity" && base != "agy" {
			continue
		}
		out, err := os.OpenFile(tmpDest, os.O_CREATE|os.O_TRUNC|os.O_WRONLY, 0o755)
		if err != nil {
			return err
		}
		n, err := io.Copy(out, io.LimitReader(tr, maxBinaryBytes+1))
		closeErr := out.Close()
		if err != nil || closeErr != nil || n > maxBinaryBytes {
			_ = os.Remove(tmpDest)
			if n > maxBinaryBytes {
				return errors.New("extracted binary exceeds size limit")
			}
			if err != nil {
				return err
			}
			return closeErr
		}
		if err := os.Rename(tmpDest, dest); err != nil {
			_ = os.Remove(tmpDest)
			return err
		}
		return nil
	}
	return errors.New("archive did not contain agy or antigravity binary")
}

func (m *Manager) uninstall(_ context.Context, j *installJob, deleteData bool) error {
	j.logf("Stopping Antigravity...")
	m.StopAll()
	dest := m.targetBinPath()
	for _, p := range []string{dest, dest + ".old", dest + ".tmp"} {
		if err := os.Remove(p); err == nil {
			j.logf("Removed %s", p)
		}
	}
	if deleteData {
		geminiDir := filepath.Join(m.HomeDir, ".gemini")
		for _, p := range []string{
			filepath.Join(geminiDir, "antigravity-cli"),
			filepath.Join(geminiDir, "jetski-standalone-oauth-token"),
			m.providersPath(),
		} {
			if err := os.RemoveAll(p); err == nil {
				j.logf("Removed %s", p)
			}
		}
	}
	m.invalidateVersion()
	m.invalidateAuthCache()
	j.logf("Uninstall complete.")
	return nil
}
