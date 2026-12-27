package opencode

import (
	"path/filepath"
	"strings"

	"icode-agentd/pkg/attention"
)

// Flavor parameterizes the shared OpenCode v2 Manager so forks speaking the same HTTP/SSE
// protocol (such as LarpCode) reuse one hardened backend without duplicating code or colliding
// on binaries, bridge state, XDG directories, or attention queues.
type Flavor struct {
	ID                 string
	DisplayName        string
	BinaryName         string
	EnvBinVar          string
	APIPrefix          string
	AttentionAgent     string
	BridgeDirName      string
	InstallDirRel      string
	HomeDataDirRel     string
	IsolatedXDGRootRel string
	WrapperMarker      string
	PhoneEnvScope      string
	InstallHint        string
	LarpCodeRoutes     bool
	UseGitHubCLIJSON   bool
}

// OpenCodeFlavor preserves the exact paths, routes, and installer behavior of OpenCode.
func OpenCodeFlavor() Flavor {
	return Flavor{
		ID:             "opencode",
		DisplayName:    "OpenCode",
		BinaryName:     "opencode",
		EnvBinVar:      "OPENCODE_BIN",
		APIPrefix:      "/api/opencode",
		AttentionAgent: attention.OpenCode,
		BridgeDirName:  "opencode",
		InstallDirRel:  filepath.Join(".opencode", "bin"),
		HomeDataDirRel: ".opencode",
		WrapperMarker:  "# OpenCode launcher written by AntiGem",
		PhoneEnvScope:  "OPENCODE",
		InstallHint:    "curl -fsSL https://opencode.ai/v2/install | bash",
	}
}

// LarpCodeFlavor isolates LarpCode's binary, bridge config, and XDG directories under ~/.larpcode
// because upstream LarpCode defaults on Linux to OpenCode's XDG folders.
func LarpCodeFlavor() Flavor {
	return Flavor{
		ID:                 "larpcode",
		DisplayName:        "LarpCode",
		BinaryName:         "larpcode",
		EnvBinVar:          "LARPCODE_BIN",
		APIPrefix:          "/api/larpcode",
		AttentionAgent:     attention.LarpCode,
		BridgeDirName:      "larpcode",
		InstallDirRel:      filepath.Join(".larpcode", "bin"),
		HomeDataDirRel:     ".larpcode",
		IsolatedXDGRootRel: filepath.Join(".larpcode", "xdg"),
		WrapperMarker:      "# LarpCode launcher written by AntiGem",
		PhoneEnvScope:      "LARPCODE",
		InstallHint:        "curl -fsSL https://github.com/Tazmyan/LarpCode/releases/latest/download/install-cli.sh | sh",
		LarpCodeRoutes:     true,
		UseGitHubCLIJSON:   true,
	}
}

func (m *Manager) flavorOrDefault() Flavor {
	if m.flavor.ID == "" {
		return OpenCodeFlavor()
	}
	return m.flavor
}

// NewManagerWithFlavor builds a Manager configured for a specific OpenCode-protocol [Flavor].
func NewManagerWithFlavor(homeDir, workspaceDir, binPath string, flavor Flavor) *Manager {
	binPath = strings.TrimSpace(binPath)
	// the app passes paths like "~/.opencode/bin/opencode" quoted, so the shell does not expand the tilde
	if binPath == "~" || strings.HasPrefix(binPath, "~/") {
		binPath = filepath.Join(homeDir, strings.TrimPrefix(binPath, "~"))
	}
	if flavor.ID == "" {
		flavor = OpenCodeFlavor()
	}
	return &Manager{
		HomeDir:      homeDir,
		WorkspaceDir: workspaceDir,
		BinPath:      binPath,
		flavor:       flavor,
	}
}
