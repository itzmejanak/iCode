package codex

import (
	"bufio"
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"strings"
	"time"
)

const pluginPageSize = 50

// A remote result can carry megabytes of keywords even when only its name
// matched. Keep the app-server search request smaller than a local page.
const pluginSearchSize = 15

type pluginPageRequest struct {
	Remote  bool   `json:"remote"`
	View    string `json:"view"`
	Market  string `json:"market"`
	Query   string `json:"query"`
	Offset  int    `json:"offset"`
	Cursor  string `json:"cursor"`
	Refresh bool   `json:"refresh"`
}

// Codex app-server emits {"id":...,"result":...} on stdout. Use a separate
// string ID namespace so even a late reply can be drained without buffering.
func pluginReplyID(line []byte) string {
	if !bytes.Contains(line[:min(len(line), 256)], []byte(`"antigem-plugins-`)) {
		return ""
	}
	d := json.NewDecoder(bytes.NewReader(line))
	if t, _ := d.Token(); t != json.Delim('{') {
		return ""
	}
	for d.More() {
		key, err := d.Token()
		if err != nil || (key != "id" && key != "jsonrpc") {
			return ""
		}
		var value string
		if d.Decode(&value) != nil {
			return ""
		}
		if key == "id" && strings.HasPrefix(value, "antigem-plugins-") {
			return value
		}
	}
	return ""
}

type pluginIndex struct {
	remote  bool
	file    *os.File
	catalog pluginCatalog
	cursor  string
}

func (idx *pluginIndex) close() {
	idx.file.Close()
	os.Remove(idx.file.Name())
}

func (p *process) clearPlugins() {
	if p.plugins != nil {
		p.plugins.close()
		p.plugins = nil
	}
}

// One compact row per line. The marketplace can appear after its plugins
// in the wire object, so store its ordinal and resolve the metadata later.
type indexedPlugin struct {
	Market int
	Plugin pluginPreview
}

func (m *Manager) fetchPlugins(ctx context.Context, p *process, method string, params any) (*pluginIndex, error) {
	if err := ctx.Err(); err != nil {
		return nil, err
	}
	dir := ""
	if os.Getenv("TMPDIR") == "" && m.termuxPrefix() != "" {
		dir = m.HomeDir
	}
	f, err := os.CreateTemp(dir, "antigem-codex-plugins-*")
	if err != nil {
		return nil, err
	}
	// Keep the file descriptor but remove the directory entry on platforms
	// that support it. A bridge crash then leaves no catalog behind.
	_ = os.Remove(f.Name())
	idx := &pluginIndex{file: f}
	ok := false
	defer func() {
		if !ok {
			idx.close()
		}
	}()
	r, w := io.Pipe()
	defer r.Close()
	stop := context.AfterFunc(ctx, func() { r.CloseWithError(ctx.Err()) })
	defer stop()
	p.mu.Lock()
	p.nextID++
	id := fmt.Sprintf("antigem-plugins-%d", p.nextID)
	if p.pluginPipes == nil {
		p.pluginPipes = make(map[string]*io.PipeWriter)
	}
	p.pluginPipes[id] = w
	p.mu.Unlock()
	defer func() { p.mu.Lock(); delete(p.pluginPipes, id); p.mu.Unlock() }()
	if err := m.write(p, map[string]any{"id": id, "method": method, "params": params}); err != nil {
		return nil, err
	}
	if err := idx.decode(r); err != nil {
		return nil, err
	}
	ok = true
	return idx, nil
}

// Visit one container without asking encoding/json to buffer its whole value.
func pluginContainer(d *json.Decoder, open json.Delim, visit func(string) error) error {
	t, err := d.Token()
	if err != nil {
		return err
	}
	if t != open {
		return errors.New("unexpected Codex plugin response")
	}
	for d.More() {
		var key string
		if open == '{' {
			token, err := d.Token()
			if err != nil {
				return err
			}
			key, _ = token.(string)
		}
		if err := visit(key); err != nil {
			return err
		}
	}
	_, err = d.Token()
	return err
}

func (idx *pluginIndex) decode(r io.Reader) error {
	d := json.NewDecoder(r)
	out := bufio.NewWriter(idx.file)
	enc := json.NewEncoder(out)
	write := func(i int, p pluginPreview) error {
		if p.Name == nil {
			return nil
		}
		p.project()
		idx.catalog.Marketplaces[i].Count++
		return enc.Encode(indexedPlugin{i, p})
	}
	var gotResult bool
	err := pluginContainer(d, '{', func(key string) error {
		switch key {
		case "error":
			var e RPCError
			if err := d.Decode(&e); err != nil {
				return err
			}
			return &e
		case "result":
			gotResult = true
			return pluginContainer(d, '{', func(field string) error {
				switch field {
				case "marketplaceLoadErrors":
					return d.Decode(&idx.catalog.LoadErrors)
				case "nextCursor":
					return d.Decode(&idx.cursor)
				case "data": // plugin/search
					return pluginContainer(d, '[', func(string) error {
						var row struct {
							MarketplaceName string
							MarketplacePath *string
							Plugin          pluginPreview
						}
						if err := d.Decode(&row); err != nil {
							return err
						}
						for i, m := range idx.catalog.Marketplaces {
							if *m.Name == row.MarketplaceName {
								return write(i, row.Plugin)
							}
						}
						idx.catalog.Marketplaces = append(idx.catalog.Marketplaces, marketPreview{Name: &row.MarketplaceName, Path: row.MarketplacePath})
						return write(len(idx.catalog.Marketplaces)-1, row.Plugin)
					})
				case "marketplaces":
					return pluginContainer(d, '[', func(string) error {
						i := len(idx.catalog.Marketplaces)
						idx.catalog.Marketplaces = append(idx.catalog.Marketplaces, marketPreview{})
						market := &idx.catalog.Marketplaces[i]
						return pluginContainer(d, '{', func(k string) error {
							switch k {
							case "name":
								return d.Decode(&market.Name)
							case "path":
								return d.Decode(&market.Path)
							case "interface":
								return d.Decode(&market.Interface)
							case "plugins":
								return pluginContainer(d, '[', func(string) error {
									var plugin pluginPreview
									if err := d.Decode(&plugin); err != nil {
										return err
									}
									return write(i, plugin)
								})
							}
							return d.Decode(new(json.RawMessage))
						})
					})
				}
				return d.Decode(new(json.RawMessage))
			})
		}
		return d.Decode(new(json.RawMessage))
	})
	if err != nil {
		return err
	}
	if !gotResult {
		return errors.New("missing Codex plugin result")
	}
	return out.Flush()
}

func (idx *pluginIndex) page(req pluginPageRequest, nativeSearch bool) (pluginCatalog, error) {
	result := idx.catalog
	result.Marketplaces = append([]marketPreview(nil), idx.catalog.Marketplaces...)
	if req.View == "markets" && req.Market == "" {
		return result, nil
	}
	if _, err := idx.file.Seek(0, io.SeekStart); err != nil {
		return result, err
	}
	d := json.NewDecoder(idx.file)
	q := strings.ToLower(strings.TrimSpace(req.Query))
	skipped, n := 0, 0
	for {
		var row indexedPlugin
		err := d.Decode(&row)
		if err == io.EOF {
			break
		}
		if err != nil {
			return result, err
		}
		market := &result.Marketplaces[row.Market]
		plugin := row.Plugin
		if market.Name == nil || (req.View == "markets" && req.Market != *market.Name) ||
			(req.View == "installed" && !plugin.Installed) || (req.View == "discover" && plugin.Installed) {
			continue
		}
		if !nativeSearch && q != "" && !plugin.matches(q, *market.Name) {
			continue
		}
		if skipped < req.Offset {
			skipped++
			continue
		}
		if n == pluginPageSize {
			result.NextOffset = req.Offset + n
			result.NextCursor = req.Cursor
			return result, nil
		}
		market.Plugins = append(market.Plugins, plugin)
		n++
	}
	if nativeSearch && idx.cursor != req.Cursor {
		result.NextCursor = idx.cursor
	}
	return result, nil
}

func (p pluginPreview) matches(q, market string) bool {
	if strings.Contains(strings.ToLower(market), q) {
		return true
	}
	fields := []*string{p.Name}
	if ui := p.Interface; ui != nil {
		fields = append(fields, ui.DisplayName, ui.ShortDescription, ui.Category)
	}
	for _, s := range fields {
		if s != nil && strings.Contains(strings.ToLower(*s), q) {
			return true
		}
	}
	return false
}

func (m *Manager) pluginPage(ctx context.Context, p *process, req pluginPageRequest) (pluginCatalog, error) {
	var empty pluginCatalog
	search := req.View == "discover" && strings.TrimSpace(req.Query) != ""
	if req.Refresh {
		p.pluginsMu.Lock()
		p.clearPlugins()
		p.pluginsMu.Unlock()
	}
	if req.View == "installed" || search {
		method := "plugin/installed"
		params := map[string]any{}
		if search {
			method = "plugin/search"
			params["searchTerm"] = req.Query
			params["limit"] = pluginSearchSize
			if req.Cursor != "" {
				params["cursor"] = req.Cursor
			}
		}
		idx, err := m.fetchPlugins(ctx, p, method, params)
		if err == nil {
			defer idx.close()
			return idx.page(req, search)
		}
		var rpc *RPCError
		if !errors.As(err, &rpc) || !(rpc.Code == -32601 || strings.Contains(rpc.Message, "unknown variant") || strings.Contains(strings.ToLower(rpc.Message), "method not found")) {
			return empty, err
		}
		req.Remote = true // legacy CLI has no dedicated search or installed method
	}
	// Empty plugin/search returns no rows. plugin/list has no cursor or
	// marketplace-name filter, so spool one projected snapshot per process.
	p.pluginsMu.Lock()
	defer p.pluginsMu.Unlock()
	if err := ctx.Err(); err != nil {
		return empty, err
	}
	if p.plugins != nil && p.plugins.remote != req.Remote {
		p.clearPlugins()
	}
	if p.plugins == nil {
		params := map[string]any{}
		if !req.Remote {
			params["marketplaceKinds"] = []string{"local"}
		}
		idx, err := m.fetchPlugins(ctx, p, "plugin/list", params)
		if err != nil {
			return empty, err
		}
		idx.remote = req.Remote
		p.plugins = idx
		time.AfterFunc(5*time.Minute, func() {
			p.pluginsMu.Lock()
			defer p.pluginsMu.Unlock()
			if p.plugins == idx {
				p.clearPlugins()
			}
		})
	}
	return p.plugins.page(req, false)
}

func (m *Manager) handlePluginPage(w http.ResponseWriter, r *http.Request) {
	var req pluginPageRequest
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 64<<10)).Decode(&req); err != nil || req.Offset < 0 || (req.View != "installed" && req.View != "discover" && req.View != "markets") {
		writeJSON(w, 400, map[string]any{"success": false, "error": "invalid plugin page"})
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 2*time.Minute)
	defer cancel()
	p, err := m.Ensure(ctx)
	var page pluginCatalog
	if err == nil {
		page, err = m.pluginPage(ctx, p, req)
	}
	if err != nil {
		writeJSON(w, 200, map[string]any{"success": false, "error": err.Error()})
		return
	}
	writeJSON(w, 200, map[string]any{"success": true, "result": page})
}
