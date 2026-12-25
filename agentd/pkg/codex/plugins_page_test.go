package codex

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"os"
	"strings"
	"testing"
	"time"
)

func TestPluginPages(t *testing.T) {
	f, err := os.CreateTemp(t.TempDir(), "index")
	if err != nil {
		t.Fatal(err)
	}
	idx := &pluginIndex{file: f}
	defer idx.close()
	var wire strings.Builder
	wire.WriteString(`{"result":{"marketplaces":[{"plugins":[`)
	for i := 0; i < 102; i++ {
		if i != 0 {
			wire.WriteByte(',')
		}
		fmt.Fprintf(&wire, `{"name":"p%d","installed":%t}`, i, i == 0)
	}
	wire.WriteString(`],"name":"store"},{"name":"other","path":"/dir","plugins":[{"name":"z"}]}]}}`)
	if err := idx.decode(strings.NewReader(wire.String())); err != nil {
		t.Fatal(err)
	}
	page := func(view, market, query string, offset int) pluginCatalog {
		c, e := idx.page(pluginPageRequest{View: view, Market: market, Query: query, Offset: offset}, false)
		if e != nil {
			t.Fatal(e)
		}
		return c
	}
	first := page("discover", "", "", 0)
	second := page("discover", "", "", first.NextOffset)
	last := page("discover", "", "", second.NextOffset)
	if len(first.Marketplaces[0].Plugins) != 50 || *second.Marketplaces[0].Plugins[0].Name != "p51" || last.NextOffset != 0 || *last.Marketplaces[1].Plugins[0].Name != "z" {
		t.Fatal("incorrect page boundary")
	}
	if len(page("installed", "", "", 0).Marketplaces[0].Plugins) != 1 {
		t.Fatal("installed filter")
	}
	summary := page("markets", "", "", 0)
	if summary.Marketplaces[0].Count != 102 || len(summary.Marketplaces[0].Plugins) != 0 {
		t.Fatal("marketplace summary included rows")
	}
	if len(page("markets", "store", "P101", 0).Marketplaces[0].Plugins) != 1 {
		t.Fatal("marketplace search")
	}
}

func TestPluginStream(t *testing.T) {
	m := NewManager(t.TempDir(), "", "")
	in, stdin := io.Pipe()
	stdout, out := io.Pipe()
	defer in.Close()
	defer out.Close()
	p := &process{stdin: stdin, exited: make(chan struct{}), calls: map[int64]chan rpcResult{9: make(chan rpcResult, 1)}}
	go m.readLoop(p, stdout)
	go func() {
		var req struct {
			ID     string
			Method string
			Params struct {
				Cursor string
				Limit  int
			}
		}
		if err := json.NewDecoder(in).Decode(&req); err != nil {
			return
		}
		if req.Method != "plugin/search" || req.Params.Cursor != "start" || req.Params.Limit != pluginSearchSize {
			out.Close()
			return
		}
		fmt.Fprintf(out, `{"id":%q,"result":{"data":[`, req.ID)
		chunk := strings.Repeat("k", 64<<10)
		for i := 0; i < 50; i++ {
			if i > 0 {
				io.WriteString(out, ",")
			}
			fmt.Fprintf(out, `{"marketplaceName":"store","plugin":{"name":"p%d","keywords":["`, i)
			for j := 0; j < 24; j++ {
				io.WriteString(out, chunk)
			}
			io.WriteString(out, `"]}}`)
		}
		fmt.Fprintln(out, `],"nextCursor":"more"}}`)
		fmt.Fprintln(out, `{"id":"antigem-plugins-late","result":{}}`)
		fmt.Fprintln(out, `{"id":9,"result":{"ok":true}}`)
	}()
	ctx, cancel := context.WithTimeout(context.Background(), 60*time.Second)
	defer cancel()
	c, err := m.pluginPage(ctx, p, pluginPageRequest{View: "discover", Query: "p", Cursor: "start"})
	if err != nil {
		t.Fatal(err)
	}
	data, _ := json.Marshal(c)
	t.Logf("75 MiB of keywords -> %d bytes", len(data))
	if c.NextCursor != "more" || len(c.Marketplaces[0].Plugins) != 50 || len(data) > 4096 {
		t.Fatal("incorrect projected search")
	}
	select {
	case <-p.calls[9]:
	case <-ctx.Done():
		t.Fatal("following reply lost")
	}
}

// Explicit opt-in only. Exercises the locally signed-in CLI without changing its plugins.
func TestPluginLive(t *testing.T) {
	if os.Getenv("ANTIGEM_TEST_CODEX_PLUGINS") != "1" {
		t.Skip("live Codex CLI disabled")
	}
	home, _ := os.UserHomeDir()
	m := NewManager(home, t.TempDir(), "")
	defer m.Stop()
	ctx, cancel := context.WithTimeout(context.Background(), 100*time.Second)
	defer cancel()
	p, err := m.Ensure(ctx)
	if err != nil {
		t.Fatal(err)
	}
	var next pluginCatalog
	for _, req := range []pluginPageRequest{{View: "installed"}, {View: "markets"}, {View: "discover"}, {View: "discover"}, {View: "discover", Query: "github"}, {View: "discover", Query: "github"}} {
		if req.View == "discover" {
			req.Cursor = next.NextCursor
			req.Offset = next.NextOffset
		}
		start := time.Now()
		next, err = m.pluginPage(ctx, p, req)
		if err != nil {
			t.Fatal(err)
		}
		n := 0
		for _, market := range next.Marketplaces {
			n += len(market.Plugins)
		}
		b, _ := json.Marshal(next)
		t.Logf("%s search=%t rows=%d markets=%d bytes=%d next=%t offset=%d duration=%s", req.View, req.Query != "", n, len(next.Marketplaces), len(b), next.NextCursor != "", next.NextOffset, time.Since(start))
		if n > pluginPageSize {
			t.Fatal("page overflow")
		}
	}
}

// Exercise the unpaged fallback without keeping the input fixture in memory.
func TestPluginLargeCatalog(t *testing.T) {
	if testing.Short() {
		t.Skip("large catalog")
	}
	m := NewManager(t.TempDir(), "", "")
	in, stdin := io.Pipe()
	stdout, out := io.Pipe()
	defer in.Close()
	defer out.Close()
	p := &process{stdin: stdin, exited: make(chan struct{})}
	defer func() { p.pluginsMu.Lock(); p.clearPlugins(); p.pluginsMu.Unlock() }()
	go m.readLoop(p, stdout)
	go func() {
		var req struct {
			ID     string
			Method string
		}
		if err := json.NewDecoder(in).Decode(&req); err != nil || req.Method != "plugin/list" {
			out.Close()
			return
		}
		fmt.Fprintf(out, `{"id":%q,"result":{"marketplaces":[{"plugins":[`, req.ID)
		chunk := strings.Repeat("k", 64<<10)
		for i := 0; i < 24347; i++ {
			if i > 0 {
				io.WriteString(out, ",")
			}
			fmt.Fprintf(out, `{"name":"p%d","interface":{"shortDescription":"こんにちは"},"keywords":["`, i)
			if i < 111 {
				for j := 0; j < 32; j++ {
					io.WriteString(out, chunk)
				}
			}
			io.WriteString(out, `"]}`)
		}
		fmt.Fprintln(out, `],"name":"remote"}]}}`)
	}()
	ctx, cancel := context.WithTimeout(context.Background(), 90*time.Second)
	defer cancel()
	req := pluginPageRequest{View: "discover", Remote: true}
	first, err := m.pluginPage(ctx, p, req)
	if err != nil {
		t.Fatal(err)
	}
	req.Offset = 24300
	last, err := m.pluginPage(ctx, p, req)
	if err != nil {
		t.Fatal(err)
	}
	if first.NextOffset != 50 || len(first.Marketplaces[0].Plugins) != 50 || len(last.Marketplaces[0].Plugins) != 47 || last.NextOffset != 0 || *last.Marketplaces[0].Plugins[46].Name != "p24346" {
		t.Fatal("wrong page")
	}
	stat, err := p.plugins.file.Stat()
	if err != nil {
		t.Fatal(err)
	}
	b, _ := json.Marshal(first)
	t.Logf("24347 plugins, 222 MiB keywords, %d bytes on disk, first page %d bytes", stat.Size(), len(b))
}

func TestPluginLegacyFallback(t *testing.T) {
	m := NewManager(t.TempDir(), "", "")
	in, stdin := io.Pipe()
	stdout, out := io.Pipe()
	defer in.Close()
	defer out.Close()
	p := &process{stdin: stdin, exited: make(chan struct{})}
	defer func() { p.pluginsMu.Lock(); p.clearPlugins(); p.pluginsMu.Unlock() }()
	go m.readLoop(p, stdout)
	go func() {
		d := json.NewDecoder(in)
		var req struct {
			ID     string
			Method string
		}
		if d.Decode(&req) != nil || req.Method != "plugin/installed" {
			return
		}
		fmt.Fprintf(out, "{\"id\":%q,\"error\":{\"code\":-32601,\"message\":\"unknown method\"}}\n", req.ID)
		if d.Decode(&req) != nil || req.Method != "plugin/list" {
			return
		}
		fmt.Fprintf(out, "{\"id\":%q,\"result\":{\"marketplaces\":[{\"name\":\"m\",\"plugins\":[{\"name\":\"a\"},{\"name\":\"b\",\"installed\":true}]}]}}\n", req.ID)
	}()
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	page, err := m.pluginPage(ctx, p, pluginPageRequest{View: "installed"})
	if err != nil {
		t.Fatal(err)
	}
	if len(page.Marketplaces[0].Plugins) != 1 || *page.Marketplaces[0].Plugins[0].Name != "b" {
		t.Fatal("legacy fallback returned uninstalled plugins")
	}
}

func TestPluginCancellation(t *testing.T) {
	m := NewManager(t.TempDir(), "", "")
	in, stdin := io.Pipe()
	stdout, out := io.Pipe()
	defer in.Close()
	defer out.Close()
	p := &process{stdin: stdin, exited: make(chan struct{}), calls: map[int64]chan rpcResult{9: make(chan rpcResult, 1)}}
	go m.readLoop(p, stdout)
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	go func() {
		var req struct{ ID string }
		if json.NewDecoder(in).Decode(&req) != nil {
			return
		}
		fmt.Fprintf(out, `{"id":%q,"result":{"data":[{"plugin":{"name":"x","keywords":["`, req.ID)
		io.WriteString(out, strings.Repeat("a", 2<<20))
		cancel()
		io.WriteString(out, strings.Repeat("b", 2<<20))
		fmt.Fprintln(out, `"]}}]}}`)
		fmt.Fprintln(out, `{"id":9,"result":{"ok":true}}`)
	}()
	if _, err := m.pluginPage(ctx, p, pluginPageRequest{View: "discover", Query: "x"}); err == nil {
		t.Fatal("canceled request succeeded")
	}
	select {
	case <-p.calls[9]:
	case <-time.After(5 * time.Second):
		t.Fatal("read loop stalled after cancellation")
	}
}
