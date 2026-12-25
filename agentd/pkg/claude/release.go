package claude

import (
	"context"
	"encoding/json"
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"time"

	"icode-agentd/pkg/cliutil"
)

func (m *Manager) CheckRelease(ctx context.Context) cliutil.Release {
	bin, err := m.ResolveBinary()
	if err != nil {
		return cliutil.Release{State: "absent"}
	}
	channel := "latest"
	expected := filepath.Join(m.HomeDir, ".local", "bin", "claude")
	if runtime.GOOS == "android" {
		if !m.hasNativeVersion() {
			return cliutil.Release{State: "absent"}
		}
		expected = filepath.Join(m.termuxPrefix(), "bin", "claude")
	} else {
		if runtime.GOOS == "windows" {
			expected += ".exe"
		}
		var settings struct{ AutoUpdateChannel string }
		if data, err := os.ReadFile(m.settingsPath()); err == nil && json.Unmarshal(data, &settings) == nil && settings.AutoUpdateChannel == "stable" {
			channel = "stable"
		}
	}
	if !cliutil.SamePath(bin, expected) {
		return cliutil.Release{State: "external"}
	}
	out, err := m.runCLI(15*time.Second, "--version")
	if err != nil || len(strings.Fields(string(out))) == 0 {
		return cliutil.Release{State: "failed"}
	}
	data, err := cliutil.ReleaseData(ctx, nativeReleasesURL+"/"+channel, 1024)
	if err != nil {
		return cliutil.Release{State: "failed"}
	}
	return cliutil.Versions(strings.Fields(string(out))[0], strings.TrimSpace(string(data)))
}
