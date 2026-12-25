package codex

import (
	"bytes"
	"encoding/json"
	"strings"
	"testing"
)

func TestPreviewPlugins(t *testing.T) {
	raw := json.RawMessage(`{"marketplaces":[{"name":"local","path":"/plugins","interface":{"displayName":"Local"},"plugins":[
		{"name":"a","id":"a@local","installed":true,"enabled":false,"localVersion":"2","keywords":["` + strings.Repeat("x", 2<<20) + `"],
		 "interface":{"shortDescription":"quick","longDescription":"unused","displayName":"Α","category":"tools","defaultPrompts":["unused"]}},
		{"name":"b","version":"1","interface":{"longDescription":"` + strings.Repeat("界", 1025) + `"}}
	]},{"name":"remote","plugins":[{"name":"c"}]}],"marketplaceLoadErrors":[{"message":"offline","details":"unused"}]}`)
	catalog, err := previewPlugins(raw)
	if err != nil {
		t.Fatal(err)
	}
	out, err := json.Marshal(catalog)
	if err != nil || len(out) > 4096 || bytes.Contains(out, []byte("unused")) || bytes.Contains(out, []byte("keywords")) {
		t.Fatalf("unexpected projection: %d bytes, %v", len(out), err)
	}
	m := catalog.Marketplaces[0]
	a, b := m.Plugins[0], m.Plugins[1]
	if *m.Path != "/plugins" || *m.Interface.DisplayName != "Local" || *a.ID != "a@local" ||
		!a.Installed || *a.Enabled || *a.LocalVersion != "2" || *a.Interface.DisplayName != "Α" ||
		*a.Interface.Category != "tools" || *a.Interface.ShortDescription != "quick" {
		t.Fatal("lost plugin details or install target")
	}
	if *b.Interface.ShortDescription != strings.Repeat("界", 1024)+"…" || *b.Version != "1" || b.Enabled != nil {
		t.Fatal("incorrect fallback description, version or enabled default")
	}
	if catalog.Marketplaces[1].Path != nil || *catalog.LoadErrors[0].Message != "offline" {
		t.Fatal("lost remote marketplace or error")
	}
}

func TestPreviewPluginsRejectsMalformedCatalog(t *testing.T) {
	if result, err := previewPlugins(json.RawMessage(`{"marketplaces":"oops"}`)); err == nil || result != nil {
		t.Fatal("invalid catalog must not fall back to the full response")
	}
}
