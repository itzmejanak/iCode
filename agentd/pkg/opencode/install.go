package opencode

import (
	"archive/tar"
	"compress/gzip"
	"context"
	"crypto/sha512"
	"encoding/base64"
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
	"icode-agentd/pkg/procgroup"
)

// Installing OpenCode from the app. The official v2 installer (https://opencode.ai/v2/install) downloads the npm
// package @opencode/cli-<target> and puts its binary in ~/.opencode/bin; this does the same in Go, so it also works
// on Termux (no bash script assumptions) and the sha512 of the download is checked against the registry's.

// The package's binary is copied straight to disk. A tar header can declare an arbitrarily large size inside a small
// gzip stream, so the copy is capped: 2 GB leaves ample headroom above the real binary (~255 MB) while turning a
// gzip/tar bomb or corrupted download into an error instead of a full disk.
const maxBinaryBytes = 2 << 30

const latestURL = "https://opencode.ai/update/api/latest/cli/npm"

// installJob is the one install / update that can run at a time; the app polls it.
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
	return map[string]interface{}{"kind": j.Kind, "running": j.Running, "exit_code": j.ExitCode, "log": j.Log.String(), "started": j.Started}
}

// installTarget is OpenCode's platform name (linux-arm64, linux-x64-baseline, linux-x64-musl…). Termux gets the glibc
// build: the bridge starts it through the app's bundled glibc loader.
func installTarget() (string, error) {
	var arch string
	switch runtime.GOARCH {
	case "arm64":
		arch = "arm64"
	case "amd64":
		arch = "x64"
	default:
		return "", fmt.Errorf("OpenCode has no build for %s", runtime.GOARCH)
	}
	switch runtime.GOOS {
	case "linux", "android":
	case "darwin":
		return "darwin-" + arch, nil
	default:
		return "", fmt.Errorf("installing OpenCode from the app is not supported on %s", runtime.GOOS)
	}
	target := "linux-" + arch
	if arch == "x64" {
		// the regular x64 build needs AVX2
		if data, err := os.ReadFile("/proc/cpuinfo"); err == nil && !strings.Contains(string(data), " avx2") {
			target += "-baseline"
		}
	}
	if runtime.GOOS == "linux" {
		if _, err := os.Stat("/etc/alpine-release"); err == nil {
			target += "-musl"
		} else if out, err := exec.Command("ldd", "--version").CombinedOutput(); err == nil || len(out) > 0 {
			if strings.Contains(strings.ToLower(string(out)), "musl") {
				target += "-musl"
			}
		}
	}
	return target, nil
}

func (m *Manager) installDir() string {
	return filepath.Join(m.HomeDir, m.flavorOrDefault().InstallDirRel)
}

func getJSON(ctx context.Context, u string, out interface{}) error {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, u, nil)
	if err != nil {
		return err
	}
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return fmt.Errorf("HTTP %d from %s", resp.StatusCode, u)
	}
	return json.NewDecoder(io.LimitReader(resp.Body, 8<<20)).Decode(out)
}

// install downloads the latest OpenCode into ~/.opencode/bin (an update replaces the binary; a running server is
// restarted on the next request).
func (m *Manager) install(ctx context.Context, j *installJob, update bool) error {
	if m.flavorOrDefault().UseGitHubCLIJSON {
		return m.installLarpCode(ctx, j, update)
	}
	target, err := installTarget()
	if err != nil {
		return err
	}
	j.logf("Platform: %s", target)

	version, meta, err := latestDownload(ctx, target)
	if err != nil {
		return err
	}
	j.logf("Latest version: %s", version)

	if update {
		if bin, err := m.ResolveBinary(); err == nil {
			if cur := strings.TrimPrefix(m.Version(bin), "v"); cur == version {
				j.logf("OpenCode %s is already the latest version.", cur)
				return nil
			} else if cur != "" {
				j.logf("Installed: %s", cur)
			}
		}
	}

	j.logf("Downloading %s", meta.Dist.Tarball)

	req, err := http.NewRequestWithContext(ctx, http.MethodGet, meta.Dist.Tarball, nil)
	if err != nil {
		return err
	}
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return fmt.Errorf("download: HTTP %d", resp.StatusCode)
	}
	if err := os.MkdirAll(m.installDir(), 0700); err != nil {
		return err
	}
	tgz, err := os.CreateTemp(m.installDir(), ".download-*.tgz")
	if err != nil {
		return err
	}
	defer os.Remove(tgz.Name())
	defer tgz.Close()
	h := sha512.New()
	var done int64
	total := resp.ContentLength
	buf := make([]byte, 256<<10)
	lastReport := time.Now()
	for {
		n, rerr := resp.Body.Read(buf)
		if n > 0 {
			if _, werr := tgz.Write(buf[:n]); werr != nil {
				return werr
			}
			h.Write(buf[:n])
			done += int64(n)
			if time.Since(lastReport) > 2*time.Second {
				lastReport = time.Now()
				if total > 0 {
					j.logf("  %d / %d MB", done>>20, total>>20)
				} else {
					j.logf("  %d MB", done>>20)
				}
			}
		}
		if rerr == io.EOF {
			break
		}
		if rerr != nil {
			return fmt.Errorf("download: %w", rerr)
		}
	}
	j.logf("Downloaded %d MB", done>>20)
	if want := meta.Dist.Integrity; strings.HasPrefix(want, "sha512-") {
		if got := "sha512-" + base64.StdEncoding.EncodeToString(h.Sum(nil)); got != want {
			return errors.New("the download does not match the registry's checksum")
		}
		j.logf("Checksum OK")
	}

	if _, err := tgz.Seek(0, io.SeekStart); err != nil {
		return err
	}
	gz, err := gzip.NewReader(tgz)
	if err != nil {
		return err
	}
	tr := tar.NewReader(gz)
	dest := filepath.Join(m.installDir(), "opencode")
	tmp := dest + ".new"
	found := false
	for {
		hdr, err := tr.Next()
		if err == io.EOF {
			break
		}
		if err != nil {
			return err
		}
		if hdr.Name != "package/bin/opencode" {
			continue
		}
		f, err := os.OpenFile(tmp, os.O_CREATE|os.O_TRUNC|os.O_WRONLY, 0755)
		if err != nil {
			return err
		}
		written, err := io.Copy(f, io.LimitReader(tr, maxBinaryBytes+1))
		if err != nil {
			f.Close()
			os.Remove(tmp)
			return err
		}
		if written > maxBinaryBytes {
			f.Close()
			os.Remove(tmp)
			return fmt.Errorf("the opencode binary in the package is larger than %d MB", maxBinaryBytes>>20)
		}
		f.Close()
		found = true
		break
	}
	if !found {
		return errors.New("the package has no opencode binary")
	}
	// a running server keeps its (old, now unlinked) binary until it restarts
	if err := os.Rename(tmp, dest); err != nil {
		os.Remove(tmp)
		return err
	}
	m.verMu.Lock()
	m.version = ""
	m.verMu.Unlock()
	v := m.Version(dest)
	if v == "" {
		return fmt.Errorf("installed %s, but it does not start on this device", dest)
	}
	j.logf("Installed OpenCode %s at %s", v, dest)
	if m.Running() {
		j.logf("Restarting the OpenCode server…")
		m.Stop()
	}
	return nil
}

// handleInstall: GET /api/opencode/cli/job | /uninstall-info; POST /api/opencode/cli/{install|update|uninstall}.
func (m *Manager) handleInstall(w http.ResponseWriter, r *http.Request, action string) {
	if r.Method == http.MethodGet && action == "uninstall-info" {
		info, _, _ := m.uninstallTargets()
		writeJSON(w, http.StatusOK, info)
		return
	}
	if r.Method == http.MethodGet {
		m.jobMu.Lock()
		job := m.job
		m.jobMu.Unlock()
		var snap interface{}
		if job != nil {
			snap = job.snapshot()
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "job": snap})
		return
	}
	if r.Method != http.MethodPost || (action != "install" && action != "update" && action != "uninstall") {
		writeJSON(w, http.StatusNotFound, map[string]interface{}{"success": false, "error": "unknown cli action"})
		return
	}
	var uninstallReq cliutil.UninstallRequest
	if action == "uninstall" {
		var err error
		uninstallReq, err = cliutil.DecodeUninstallRequest(r)
		if err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]interface{}{"success": false, "error": `expected {"delete_data"?}`})
			return
		}
		info, _, _ := m.uninstallTargets()
		if !info.Installed {
			writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": m.flavorOrDefault().DisplayName + " is not installed"})
			return
		}
		if !info.CanUninstall {
			writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": info.Reason})
			return
		}
	}
	nj := &installJob{Kind: action, Running: true, Started: time.Now()}
	m.jobMu.Lock()
	if m.job != nil {
		m.job.mu.Lock()
		running := m.job.Running
		m.job.mu.Unlock()
		if running {
			m.jobMu.Unlock()
			writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": "an install, update or uninstall is already running"})
			return
		}
	}
	m.job = nj
	m.jobMu.Unlock()
	go func() {
		ctx, cancel := context.WithTimeout(context.Background(), 20*time.Minute)
		defer cancel()
		code := 0
		var err error
		if action == "uninstall" {
			err = m.uninstall(nj, uninstallReq.DeleteData)
		} else {
			err = m.install(ctx, nj, action == "update")
		}
		if err != nil {
			nj.logf("Error: %v", err)
			code = 1
		}
		nj.mu.Lock()
		nj.Running = false
		nj.ExitCode = &code
		nj.mu.Unlock()
	}()
	writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "job": nj.snapshot()})
}

const openCodeWrapperMarker = "# OpenCode launcher written by AntiGem"

func (m *Manager) xdgDir(envName string, fallbackParts ...string) string {
	f := m.flavorOrDefault()
	if f.IsolatedXDGRootRel != "" {
		sub := map[string]string{
			"XDG_DATA_HOME":   "data",
			"XDG_CONFIG_HOME": "config",
			"XDG_CACHE_HOME":  "cache",
			"XDG_STATE_HOME":  "state",
		}[envName]
		if sub != "" {
			return filepath.Join(m.HomeDir, f.IsolatedXDGRootRel, sub, "opencode")
		}
	}
	if v := strings.TrimSpace(os.Getenv(envName)); v != "" {
		return filepath.Join(v, "opencode")
	}
	parts := append([]string{m.HomeDir}, fallbackParts...)
	parts = append(parts, "opencode")
	return filepath.Join(parts...)
}

func (m *Manager) uninstallTargets() (info cliutil.UninstallInfo, binPaths []string, dataPaths []string) {
	f := m.flavorOrDefault()
	prefix := m.termuxPrefix()
	installDir := m.installDir()
	agentHome := filepath.Join(m.HomeDir, f.HomeDataDirRel)
	localBin := filepath.Join(m.HomeDir, ".local", "bin", f.BinaryName)

	rawData := []string{
		m.xdgDir("XDG_DATA_HOME", ".local", "share"),
		m.xdgDir("XDG_CONFIG_HOME", ".config"),
		m.xdgDir("XDG_STATE_HOME", ".local", "state"),
		m.xdgDir("XDG_CACHE_HOME", ".cache"),
		m.dataDir(),
	}
	if f.IsolatedXDGRootRel != "" {
		rawData = append(rawData, filepath.Join(m.HomeDir, f.IsolatedXDGRootRel))
	}
	dataPaths = cliutil.DedupExisting(rawData)
	dataBytes := cliutil.TotalSize(dataPaths)
	// Include any extra non-bin files inside the flavor home dir in data_bytes if present.
	if extra := cliutil.PathSizeExcluding(agentHome, installDir); extra > 0 {
		dataBytes += extra
		dataPaths = append(dataPaths, agentHome)
	}

	info = cliutil.UninstallInfo{
		Success:   true,
		Method:    "files",
		DataBytes: dataBytes,
		DataPaths: cliutil.DisplayPaths(m.HomeDir, prefix, dataPaths),
	}

	bin, err := m.ResolveBinary()
	if err != nil {
		info.Installed = false
		info.CanUninstall = false
		info.Reason = f.DisplayName + " is not installed."
		return info, nil, dataPaths
	}

	info.Installed = true
	real, rerr := filepath.EvalSymlinks(bin)
	if rerr != nil {
		real = bin
	}
	wrapper := ""
	if prefix != "" {
		wrapper = filepath.Join(prefix, "bin", f.BinaryName)
	}
	isOurWrapper := wrapper != "" && cliutil.SamePath(bin, wrapper) && cliutil.FileContains(wrapper, f.WrapperMarker, 16<<10)
	managed := cliutil.IsUnder(bin, installDir) ||
		cliutil.IsUnder(real, installDir) ||
		cliutil.SamePath(bin, localBin) ||
		isOurWrapper

	if !managed {
		info.CanUninstall = false
		info.Reason = fmt.Sprintf("%s is installed externally at %s; remove it using the tool that installed it.", f.DisplayName, bin)
		return info, nil, dataPaths
	}

	var rawBins []string
	defaultBin := filepath.Join(installDir, f.BinaryName)
	if cliutil.Exists(defaultBin) {
		rawBins = append(rawBins, defaultBin)
	}
	if cliutil.Exists(bin) {
		rawBins = append(rawBins, bin)
	}
	// Clean up any partial download/temp files in installDir.
	if entries, err := os.ReadDir(installDir); err == nil {
		for _, e := range entries {
			if e.IsDir() {
				continue
			}
			n := e.Name()
			if n == f.BinaryName+".new" || strings.HasPrefix(n, ".download-") {
				rawBins = append(rawBins, filepath.Join(installDir, n))
			}
		}
	}
	if wrapper != "" && cliutil.FileContains(wrapper, f.WrapperMarker, 16<<10) {
		rawBins = append(rawBins, wrapper)
	}

	binPaths = cliutil.DedupExisting(rawBins)
	info.CanUninstall = true
	info.BinaryBytes = cliutil.TotalSize(binPaths)
	info.BinaryPaths = cliutil.DisplayPaths(m.HomeDir, prefix, binPaths)
	return info, binPaths, dataPaths
}

// stopDetachedService stops a detached `serve --service` started from the terminal wrapper if alive.
// Only runs on Linux/Android where /proc/<pid>/cmdline can verify the PID actually belongs to this binary.
func (m *Manager) stopDetachedService(j *installJob) {
	if runtime.GOOS != "linux" && runtime.GOOS != "android" {
		return
	}
	f := m.flavorOrDefault()
	reg := filepath.Join(m.xdgDir("XDG_STATE_HOME", ".local", "state"), "service.json")
	b, err := os.ReadFile(reg)
	if err != nil {
		return
	}
	var svc struct {
		PID int `json:"pid"`
	}
	if json.Unmarshal(b, &svc) != nil || svc.PID <= 1 || svc.PID == os.Getpid() {
		return
	}
	cmdBytes, err := os.ReadFile(fmt.Sprintf("/proc/%d/cmdline", svc.PID))
	if err != nil || !strings.Contains(strings.ToLower(string(cmdBytes)), f.BinaryName) {
		return
	}
	j.logf("Stopping background %s terminal service (PID %d)…", f.DisplayName, svc.PID)
	procgroup.Terminate(svc.PID, false)
	if p, err := os.FindProcess(svc.PID); err == nil {
		_ = p.Signal(os.Interrupt)
	}
	time.Sleep(500 * time.Millisecond)
	if cmdBytes, err := os.ReadFile(fmt.Sprintf("/proc/%d/cmdline", svc.PID)); err == nil &&
		strings.Contains(strings.ToLower(string(cmdBytes)), f.BinaryName) {
		procgroup.Terminate(svc.PID, true)
		if p, err := os.FindProcess(svc.PID); err == nil {
			_ = p.Kill()
		}
	}
}

func (m *Manager) uninstall(j *installJob, deleteData bool) error {
	f := m.flavorOrDefault()
	info, binPaths, dataPaths := m.uninstallTargets()
	if !info.Installed {
		return errors.New(f.DisplayName + " is not installed")
	}
	if !info.CanUninstall {
		return errors.New(info.Reason)
	}
	prefix := m.termuxPrefix()

	j.logf("Stopping %s server…", f.DisplayName)
	m.Stop()
	m.stopDetachedService(j)

	var freed int64
	for _, p := range binPaths {
		sz := cliutil.PathSize(p)
		if err := cliutil.SafeRemoveAll(m.HomeDir, prefix, p); err != nil {
			return fmt.Errorf("could not remove %s: %w", cliutil.DisplayPath(m.HomeDir, prefix, p), err)
		}
		freed += sz
		j.logf("Removed %s (%s)", cliutil.DisplayPath(m.HomeDir, prefix, p), cliutil.FormatBytes(sz))
	}
	// Remove installDir and flavor home dir if now empty.
	agentHome := filepath.Join(m.HomeDir, f.HomeDataDirRel)
	_ = os.Remove(m.installDir())
	_ = os.Remove(agentHome)

	m.verMu.Lock()
	m.verBin, m.verModTime, m.version = "", time.Time{}, ""
	m.verMu.Unlock()
	m.mu.Lock()
	m.startErr = nil
	m.mu.Unlock()

	if deleteData {
		if cliutil.Exists(agentHome) {
			dataPaths = append(dataPaths, agentHome)
		}
		for _, p := range cliutil.DedupExisting(dataPaths) {
			sz := cliutil.PathSize(p)
			if err := cliutil.SafeRemoveAll(m.HomeDir, prefix, p); err != nil {
				return fmt.Errorf("could not remove %s: %w", cliutil.DisplayPath(m.HomeDir, prefix, p), err)
			}
			freed += sz
			j.logf("Removed %s (%s)", cliutil.DisplayPath(m.HomeDir, prefix, p), cliutil.FormatBytes(sz))
		}
		j.logf("Uninstalled %s and deleted its data (~%s freed).", f.DisplayName, cliutil.FormatBytes(freed))
	} else {
		j.logf("Uninstalled %s (~%s freed). Your chats, settings, and logins were kept.", f.DisplayName, cliutil.FormatBytes(freed))
	}
	return nil
}

type downloadMeta struct {
	Dist struct {
		Tarball   string `json:"tarball"`
		Integrity string `json:"integrity"`
	} `json:"dist"`
}

func latestDownload(ctx context.Context, target string) (string, downloadMeta, error) {
	var latest struct {
		Version  string `json:"version"`
		Metadata struct {
			Package string `json:"package"`
		} `json:"metadata"`
		Package string `json:"package"`
	}
	if err := getJSON(ctx, latestURL, &latest); err != nil {
		return "", downloadMeta{}, fmt.Errorf("could not get the latest version: %w", err)
	}
	pkg := latest.Metadata.Package
	if pkg == "" {
		pkg = latest.Package
	}
	if pkg == "" {
		pkg = "@opencode/cli"
	}
	if latest.Version == "" {
		return "", downloadMeta{}, errors.New("the version service gave no version")
	}
	name := strings.TrimSuffix(pkg, "/cli") + "/cli-" + target
	var meta downloadMeta
	metaURL := "https://registry.npmjs.org/" + strings.Replace(url.PathEscape(name), "%40", "@", 1) + "/" + latest.Version
	if err := getJSON(ctx, metaURL, &meta); err != nil {
		return "", downloadMeta{}, fmt.Errorf("no OpenCode %s build for %s: %w", latest.Version, target, err)
	}
	if meta.Dist.Tarball == "" {
		return "", downloadMeta{}, errors.New("the registry gave no download")
	}
	return latest.Version, meta, nil
}

func (m *Manager) CheckRelease(ctx context.Context) cliutil.Release {
	if m.flavorOrDefault().UseGitHubCLIJSON {
		return m.checkLarpCodeRelease(ctx)
	}
	bin, err := m.ResolveBinary()
	if err != nil {
		return cliutil.Release{State: "absent"}
	}
	target, err := installTarget()
	if err != nil || !cliutil.SamePath(bin, filepath.Join(m.installDir(), "opencode")) {
		return cliutil.Release{State: "external"}
	}
	version, _, err := latestDownload(ctx, target)
	if err != nil {
		return cliutil.Release{State: "failed"}
	}
	return cliutil.Versions(m.Version(bin), version)
}
