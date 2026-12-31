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

	if err := os.MkdirAll(m.installDir(), 0700); err != nil {
		return err
	}
	dest := filepath.Join(m.installDir(), f.BinaryName)
	part, err := m.bringLarpCode(ctx, j, asset.URL, wantSHA)
	if err != nil {
		return err
	}
	j.logf("Checksum OK")

	if err := os.Chmod(part, 0755); err != nil {
		return err
	}
	if err := os.Rename(part, dest); err != nil {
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

// larpCodePart is where a release's download is kept until it is whole. It carries the release's
// checksum, so a download that was cut off goes on where it stopped, and only for the same file.
func (m *Manager) larpCodePart(wantSHA string) string {
	return filepath.Join(m.installDir(), larpCodePartPrefix+wantSHA)
}

const larpCodePartPrefix = ".download-larpcode-"

var errCutOff = errors.New("the download was cut off")

// bringLarpCode downloads the file at url, going on by itself where it was cut off, as often as a request is sent again.
func (m *Manager) bringLarpCode(ctx context.Context, j *installJob, url, wantSHA string) (string, error) {
	path, err := m.downloadLarpCode(ctx, j, url, wantSHA)
	for _, wait := range cliutil.RetryWaits {
		if !errors.Is(err, errCutOff) || !cliutil.Pause(ctx, wait) {
			break
		}
		path, err = m.downloadLarpCode(ctx, j, url, wantSHA)
	}
	return path, err
}

// downloadLarpCode brings the file at url and returns where it is, its checksum verified. Cut off, what
// is there stays for the next try; damaged, it goes.
func (m *Manager) downloadLarpCode(ctx context.Context, j *installJob, url, wantSHA string) (string, error) {
	path := m.larpCodePart(wantSHA)
	// What is left of another release is of no use.
	if old, err := filepath.Glob(filepath.Join(m.installDir(), larpCodePartPrefix+"*")); err == nil {
		for _, p := range old {
			if p != path {
				os.Remove(p)
			}
		}
	}
	file, err := os.OpenFile(path, os.O_RDWR|os.O_CREATE, 0600)
	if err != nil {
		return "", err
	}
	defer file.Close()
	h := sha256.New()
	done, err := io.Copy(h, file)
	if err != nil {
		return "", err
	}

	if hex.EncodeToString(h.Sum(nil)) != wantSHA {
		j.logf("Downloading %s", url)
		req, err := http.NewRequestWithContext(ctx, http.MethodGet, url, nil)
		if err != nil {
			return "", err
		}
		if done > 0 {
			req.Header.Set("Range", fmt.Sprintf("bytes=%d-", done))
		}
		resp, err := cliutil.Client(0).Do(req)
		if err != nil {
			return "", err
		}
		defer resp.Body.Close()
		switch {
		case resp.StatusCode == http.StatusPartialContent && strings.HasPrefix(resp.Header.Get("Content-Range"), fmt.Sprintf("bytes %d-", done)):
			j.logf("Going on at %d MB", done>>20)
		case resp.StatusCode == http.StatusOK:
			// The server sends the whole file: what is there is written anew.
			if err := file.Truncate(0); err != nil {
				return "", err
			}
			if _, err := file.Seek(0, io.SeekStart); err != nil {
				return "", err
			}
			h.Reset()
			done = 0
		default:
			if resp.StatusCode == http.StatusRequestedRangeNotSatisfiable || resp.StatusCode == http.StatusPartialContent {
				os.Remove(path)
			}
			return "", fmt.Errorf("download: HTTP %d", resp.StatusCode)
		}
		total := int64(0)
		if resp.ContentLength > 0 {
			total = done + resp.ContentLength
		}
		buf := make([]byte, 256<<10)
		var lastReport time.Time
		for {
			n, rerr := resp.Body.Read(buf)
			if n > 0 {
				done += int64(n)
				if done > maxBinaryBytes {
					os.Remove(path)
					return "", fmt.Errorf("the %s binary is larger than %d MB", m.flavorOrDefault().BinaryName, maxBinaryBytes>>20)
				}
				if _, werr := file.Write(buf[:n]); werr != nil {
					return "", werr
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
				return "", fmt.Errorf("%w: %w", errCutOff, rerr)
			}
		}
		if hex.EncodeToString(h.Sum(nil)) != wantSHA {
			os.Remove(path)
			return "", errors.New("the download does not match the release SHA-256 checksum")
		}
	}
	if err := file.Close(); err != nil {
		return "", err
	}
	j.logf("Downloaded %d MB", done>>20)
	return path, nil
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
