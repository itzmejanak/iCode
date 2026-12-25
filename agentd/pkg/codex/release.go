package codex

import (
	"context"
	"encoding/json"
	"path/filepath"
	"strings"

	"icode-agentd/pkg/cliutil"
)

func (m *Manager) CheckRelease(ctx context.Context) cliutil.Release {
	bin, err := m.ResolveBinary()
	if err != nil {
		return cliutil.Release{State: "absent"}
	}
	if m.termuxNative() {
		if !cliutil.SamePath(bin, filepath.Join(m.termuxPrefix(), "bin", "codex")) || !m.termuxPackageInstalled() {
			return cliutil.Release{State: "external"}
		}
		return m.packageCandidate(ctx)
	}
	if !cliutil.SamePath(bin, filepath.Join(m.HomeDir, ".local", "bin", "codex")) {
		return cliutil.Release{State: "external"}
	}
	target, err := releaseTarget()
	if err != nil {
		return cliutil.Release{State: "external"}
	}
	sources := []string{latestReleaseURL}
	if officialInstallerOS() {
		sources = append([]string{"https://releases.openai.com/codex/channels/latest"}, sources...)
	}
	for _, source := range sources {
		var rel struct {
			Tag    string         `json:"tag_name"`
			Assets []releaseAsset `json:"assets"`
		}
		data, err := cliutil.ReleaseData(ctx, source, 8<<20)
		if err != nil || json.Unmarshal(data, &rel) != nil {
			continue
		}
		for _, asset := range rel.Assets {
			if asset.Name == "codex-"+target+".tar.gz" {
				return cliutil.Versions(m.Version(bin), strings.TrimPrefix(rel.Tag, "rust-v"))
			}
		}
	}
	return cliutil.Release{State: "failed"}
}

// Consult the user's configured package sources and pins. Do not refresh system
// package lists, run pkg or install OpenSSL during a metadata check.
func (m *Manager) packageCandidate(ctx context.Context) cliutil.Release {
	dir := filepath.Join(m.termuxPrefix(), "bin")
	cmd := m.command(ctx, filepath.Join(dir, "apt-cache"),
		"-o", "Dir::Cache::pkgcache=", "-o", "Dir::Cache::srcpkgcache=", "policy", "codex")
	cmd.Env = append(cmd.Env, "LC_ALL=C")
	out, err := cmd.Output()
	if err != nil {
		return cliutil.Release{State: "failed"}
	}
	var current, candidate string
	for _, line := range strings.Split(string(out), "\n") {
		key, value, _ := strings.Cut(strings.TrimSpace(line), ":")
		switch key {
		case "Installed":
			current = strings.TrimSpace(value)
		case "Candidate":
			candidate = strings.TrimSpace(value)
		}
	}
	if current == "" || candidate == "" || current == "(none)" || candidate == "(none)" {
		return cliutil.Release{State: "failed"}
	}
	result := cliutil.Release{State: "cached", Current: current, Latest: candidate}
	if current != candidate {
		if err := m.command(ctx, filepath.Join(dir, "dpkg"), "--compare-versions", current, "lt", candidate).Run(); err != nil {
			return cliutil.Release{State: "failed"}
		}
		result.State = "package_update"
	}
	return result
}
