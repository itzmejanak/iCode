package claude

import (
	"encoding/json"
	"os"
	"os/exec"
	"testing"
)

func TestWriteSessionSettingsFileMergesEnvAndAskTools(t *testing.T) {
	home := t.TempDir()
	m := NewManager(home, home, "")
	id := "123e4567-e89b-12d3-a456-426614174010"

	env := m.providerEnvMap(Provider{ID: "or", Name: "OR", BaseURL: "https://example.com", APIKey: "k", AuthMode: authBearer}, "m1")
	ask := append(append([]string{}, claudePolicyAskTools...), "Bash(git push:*)", "Bash")
	path, err := m.writeSessionSettingsFile(id, env, ask)
	if err != nil {
		t.Fatal(err)
	}
	fi, err := os.Stat(path)
	if err != nil {
		t.Fatal(err)
	}
	if fi.Mode().Perm() != 0o600 {
		t.Fatalf("expected 0600 settings file, got %v", fi.Mode().Perm())
	}
	raw, _ := os.ReadFile(path)
	var doc struct {
		Env         map[string]string `json:"env"`
		Permissions struct {
			Ask []string `json:"ask"`
		} `json:"permissions"`
	}
	if err := json.Unmarshal(raw, &doc); err != nil {
		t.Fatalf("invalid json: %v (%s)", err, raw)
	}
	if doc.Env["ANTHROPIC_MODEL"] != "m1" || doc.Env["ANTHROPIC_BASE_URL"] != "https://example.com" {
		t.Fatalf("missing provider env: %+v", doc.Env)
	}
	if len(doc.Permissions.Ask) != len(claudePolicyAskTools)+1 {
		t.Fatalf("expected deduped ask tools (%d), got %d: %v", len(claudePolicyAskTools)+1, len(doc.Permissions.Ask), doc.Permissions.Ask)
	}

	m.removePolicySettingsFile(id)
	if _, err := os.Stat(path); !os.IsNotExist(err) {
		t.Fatalf("expected settings file removed, got err=%v", err)
	}
}

func TestSessionNeedsPolicyRestart(t *testing.T) {
	home := t.TempDir()
	m := NewManager(home, home, "")
	s := &Session{ID: "123e4567-e89b-12d3-a456-426614174011", mgr: m}
	s.Configure(SpawnOptions{PermissionMode: "default", PolicyEnforced: true, Model: "sonnet"})
	s.cmd = &exec.Cmd{}
	s.policyKey = s.desiredPolicyKeyLocked()

	if s.NeedsPolicyRestart() {
		t.Fatal("should not need restart when policyKey matches")
	}

	s.Configure(SpawnOptions{PermissionMode: "bypassPermissions", PolicyEnforced: false})
	if !s.NeedsPolicyRestart() {
		t.Fatal("expected restart when switching to bypassPermissions")
	}

	s.policyKey = s.desiredPolicyKeyLocked()
	s.Configure(SpawnOptions{PermissionMode: "default", PolicyEnforced: true})
	if !s.NeedsPolicyRestart() {
		t.Fatal("expected restart when enabling policy enforcement")
	}
}

func TestWriteSessionSettingsFileOmitsAskWhenBypass(t *testing.T) {
	home := t.TempDir()
	m := NewManager(home, home, "")
	id := "123e4567-e89b-12d3-a456-426614174012"
	path, err := m.writeSessionSettingsFile(id, map[string]string{"FOO": "bar"}, nil)
	if err != nil {
		t.Fatal(err)
	}
	raw, _ := os.ReadFile(path)
	var doc map[string]interface{}
	if err := json.Unmarshal(raw, &doc); err != nil {
		t.Fatal(err)
	}
	if _, hasPerms := doc["permissions"]; hasPerms {
		t.Fatalf("expected permissions omitted when askTools is empty, got %s", raw)
	}
}
