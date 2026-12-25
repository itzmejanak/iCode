package codex

import "encoding/json"

// Decode only the fields used by CodexPluginsPage. In particular, keywords
// alone can exceed 180 MiB. Never fall back to relaying the original on error.
type pluginCatalog struct {
	NextCursor   string          `json:"nextCursor,omitempty"`
	NextOffset   int             `json:"nextOffset,omitempty"`
	Marketplaces []marketPreview `json:"marketplaces"`
	LoadErrors   []struct {
		Message *string `json:"message,omitempty"`
	} `json:"marketplaceLoadErrors,omitempty"`
}

type marketPreview struct {
	Count     int     `json:"count,omitempty"`
	Name      *string `json:"name,omitempty"`
	Path      *string `json:"path,omitempty"`
	Interface *struct {
		DisplayName *string `json:"displayName,omitempty"`
	} `json:"interface,omitempty"`
	Plugins []pluginPreview `json:"plugins"`
}

type pluginPreview struct {
	ID           *string `json:"id,omitempty"`
	Name         *string `json:"name,omitempty"`
	LocalVersion *string `json:"localVersion,omitempty"`
	Version      *string `json:"version,omitempty"`
	Installed    bool    `json:"installed,omitempty"`
	Enabled      *bool   `json:"enabled,omitempty"`
	Interface    *struct {
		DisplayName      *string `json:"displayName,omitempty"`
		ShortDescription *string `json:"shortDescription,omitempty"`
		LongDescription  *string `json:"longDescription,omitempty"`
		Category         *string `json:"category,omitempty"`
	} `json:"interface,omitempty"`
}

func previewPlugins(raw json.RawMessage) (*pluginCatalog, error) {
	var catalog pluginCatalog
	if err := json.Unmarshal(raw, &catalog); err != nil {
		return nil, err
	}
	for _, market := range catalog.Marketplaces {
		for _, plugin := range market.Plugins {
			plugin.project()
		}
	}
	return &catalog, nil
}

// Bound display text only, never install identifiers or paths.
func previewDescription(description *string) *string {
	const limit = 1024
	if description == nil || len(*description) <= limit {
		return description
	}
	n := 0
	for i := range *description {
		if n == limit {
			s := (*description)[:i] + "…"
			return &s
		}
		n++
	}
	return description
}

func (plugin pluginPreview) project() {
	ui := plugin.Interface
	if ui == nil {
		return
	}
	if ui.ShortDescription == nil {
		ui.ShortDescription = ui.LongDescription
	}
	ui.LongDescription = nil
	ui.ShortDescription = previewDescription(ui.ShortDescription)
}
