package dsh

import (
	"context"

	"icode-agentd/pkg/cliutil"
)

func (m *Manager) CheckRelease(context.Context) cliutil.Release {
	if !m.Installed() {
		return cliutil.Release{State: "absent"}
	}
	if m.BinPath != "" {
		return cliutil.Release{State: "external"}
	}
	return cliutil.Versions(m.Version(), pinnedDshVersion)
}
