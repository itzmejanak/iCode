package opencode

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strings"
	"time"

	"icode-agentd/pkg/cliutil"
)

// Overridden in unit tests.
var larpCodeCLIJSONURL = "https://github.com/Tazmyan/LarpCode/releases/latest/download/cli.json"

type larpCodeManifest struct {
	Version string `json:"version"`
	Assets  map[string]struct {
		URL    string `json:"url"`
		SHA256 string `json:"sha256"`
	} `json:"assets"`
}

func larpCodeTarget() (string, error) {
	if runtime.GOOS != "linux" && runtime.GOOS != "android" {
		return "", fmt.Errorf("installing LarpCode from the app is not supported on %s", runtime.GOOS)
	}
	if runtime.GOOS == "linux" {
		if _, err := os.Stat("/etc/alpine-release"); err == nil {
			return "", errors.New("LarpCode Linux builds require glibc; musl systems are not supported")
		}
		if out, err := exec.Command("ldd", "--version").CombinedOutput(); err == nil || len(out) > 0 {
			if strings.Contains(strings.ToLower(string(out)), "musl") {
				return "", errors.New("LarpCode Linux builds require glibc; musl systems are not supported")
			}
		}
	}
	switch runtime.GOARCH {
	case "arm64":
		return "linux-arm64", nil
	case "amd64":
		return "linux-x64", nil
	default:
		return "", fmt.Errorf("LarpCode has no Linux build for %s", runtime.GOARCH)
	}
}

func (m *Manager) installLarpCode(ctx context.Context, j *installJob, update bool) error {
	f := m.flavorOrDefault()
	target, err := larpCodeTarget()
	if err != nil {
		return err
	}
	j.logf("Platform: %s", target)

	var manifest larpCodeManifest
	if err := getJSON(ctx, larpCodeCLIJSONURL, &manifest); err != nil {
		return fmt.Errorf("could not fetch latest %s release manifest: %w", f.DisplayName, err)
	}
	version := strings.TrimPrefix(strings.TrimSpace(manifest.Version), "v")
	if version == "" {
		return errors.New("release manifest did not include a version")
	}
	asset, ok := manifest.Assets[target]
	if !ok || strings.TrimSpace(asset.URL) == "" {
		return fmt.Errorf("no %s %s build for %s", f.DisplayName, version, target)
	}
	wantSHA := strings.ToLower(strings.TrimSpace(asset.SHA256))
	if len(wantSHA) != 64 {
		return errors.New("release manifest is missing a valid SHA-256 checksum")
	}
	j.logf("Latest version: %s", version)

	if update {
		if bin, err := m.ResolveBinary(); err == nil {
			if cur := strings.TrimPrefix(strings.TrimSpace(m.Version(bin)), "v"); cur == version {
				j.logf("%s %s is already the latest version.", f.DisplayName, cur)
				return nil
			} else if cur != "" {
				j.logf("Installed: %s", cur)
			}
		}
	}

	j.logf("Downloading %s", asset.URL)
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, asset.URL, nil)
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
	dest := filepath.Join(m.installDir(), f.BinaryName)
	tmp, err := os.CreateTemp(m.installDir(), ".download-*")
	if err != nil {
		return err
	}
	tmpPath := tmp.Name()
	defer os.Remove(tmpPath)

	h := sha256.New()
	var done int64
	total := resp.ContentLength
	buf := make([]byte, 256<<10)
	lastReport := time.Now()
	limited := io.LimitReader(resp.Body, maxBinaryBytes+1)
	for {
		n, rerr := limited.Read(buf)
		if n > 0 {
			done += int64(n)
			if done > maxBinaryBytes {
				tmp.Close()
				return fmt.Errorf("the %s binary is larger than %d MB", f.BinaryName, maxBinaryBytes>>20)
			}
			if _, werr := tmp.Write(buf[:n]); werr != nil {
				tmp.Close()
				return werr
			}
			h.Write(buf[:n])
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
			tmp.Close()
			return fmt.Errorf("download: %w", rerr)
		}
	}
	if err := tmp.Close(); err != nil {
		return err
	}
	j.logf("Downloaded %d MB", done>>20)
	gotSHA := hex.EncodeToString(h.Sum(nil))
	if gotSHA != wantSHA {
		return errors.New("the download does not match the release SHA-256 checksum")
	}
	j.logf("Checksum OK")

	if err := os.Chmod(tmpPath, 0755); err != nil {
		return err
	}
	if err := os.Rename(tmpPath, dest); err != nil {
		return err
	}
	m.verMu.Lock()
	m.verBin, m.verModTime, m.version = "", time.Time{}, ""
	m.verMu.Unlock()

	v := m.Version(dest)
	if v == "" {
		return fmt.Errorf("installed %s, but it does not start on this device", dest)
	}
	j.logf("Installed %s %s at %s", f.DisplayName, v, dest)
	if m.Running() {
		j.logf("Restarting the %s server…", f.DisplayName)
		m.Stop()
	}
	return nil
}

func (m *Manager) checkLarpCodeRelease(ctx context.Context) cliutil.Release {
	f := m.flavorOrDefault()
	bin, err := m.ResolveBinary()
	if err != nil {
		return cliutil.Release{State: "absent"}
	}
	if !cliutil.SamePath(bin, filepath.Join(m.installDir(), f.BinaryName)) {
		return cliutil.Release{State: "external"}
	}
	var manifest larpCodeManifest
	if err := getJSON(ctx, larpCodeCLIJSONURL, &manifest); err != nil || strings.TrimSpace(manifest.Version) == "" {
		return cliutil.Release{State: "failed"}
	}
	return cliutil.Versions(m.Version(bin), strings.TrimPrefix(strings.TrimSpace(manifest.Version), "v"))
}
