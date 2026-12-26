package dsh

import (
	"bytes"
	"encoding/json"
	"io"
	"strings"
	"testing"

	"icode-agentd/pkg/attention"
)

type nopWriteCloser struct{ bytes.Buffer }

func (n *nopWriteCloser) Close() error { return nil }

func TestAnswerAttentionApproveSessionPersistsAllowTool(t *testing.T) {
	home := t.TempDir()
	m := NewManager(home, t.TempDir(), "")
	var out nopWriteCloser
	p := &process{gen: 1, stdin: &out, exited: make(chan struct{})}
	m.proc = p
	m.pending = map[string]*PendingRequest{
		"r1": {
			Key:       "r1",
			Method:    "approval/request",
			SessionID: "s1",
			Params:    json.RawMessage(`{"toolName":"mcp__icode__phone_screen","reason":"Ask first"}`),
			rawID:     json.RawMessage(`7`),
			gen:       1,
		},
	}
	m.pendingIDs = map[string]string{"1:7": "r1"}
	if err := m.AnswerAttention(attention.Answer{Agent: attention.DSH, ChatID: "s1", ItemID: "r1", Action: "approve_session"}); err != nil {
		t.Fatalf("answer: %v", err)
	}
	got, _ := io.ReadAll(&out)
	if !strings.Contains(string(got), `"outcome":"allowed-once"`) {
		t.Fatalf("expected allowed-once reply, got: %s", string(got))
	}
	approvals := m.loadApprovals()
	allow := approvals.Allow["s1"]
	if len(allow) != 1 || allow[0] != "mcp__icode__phone_screen" {
		t.Fatalf("expected persisted tool allowlist, got: %+v", approvals)
	}
}

func TestAnswerAttentionMultiQuestionCustomAndDeny(t *testing.T) {
	m := NewManager(t.TempDir(), t.TempDir(), "")
	var out nopWriteCloser
	p := &process{gen: 1, stdin: &out, exited: make(chan struct{})}
	m.proc = p
	params := json.RawMessage(`{"questions":[{"id":"q1","question":"Pick","multiSelect":true,"options":[{"label":"A"},{"label":"B"}]},{"id":"q2","question":"Name","options":[{"label":"X"}]}]}`)
	m.pending = map[string]*PendingRequest{
		"dq-1": {Key: "dq-1", Method: "user-question/ask", SessionID: "s1", Params: params, rawID: json.RawMessage(`8`), gen: 1},
		"dq-2": {Key: "dq-2", Method: "user-question/ask", SessionID: "s1", Params: params, rawID: json.RawMessage(`9`), gen: 1},
	}
	m.pendingIDs = map[string]string{"1:8": "dq-1", "1:9": "dq-2"}
	if err := m.AnswerAttention(attention.Answer{
		Agent:   attention.DSH,
		ChatID:  "s1",
		ItemID:  "dq-1",
		Action:  "answer",
		Answers: map[string][]string{"q1": {"A", "B"}},
		Custom:  map[string]string{"q2": "CustomName"},
	}); err != nil {
		t.Fatalf("multi answer: %v", err)
	}
	if err := m.AnswerAttention(attention.Answer{Agent: attention.DSH, ChatID: "s1", ItemID: "dq-2", Action: "deny"}); err != nil {
		t.Fatalf("deny answer: %v", err)
	}
	text := out.String()
	for _, want := range []string{`"id":"q1","selected":["A","B"]`, `"custom":"CustomName"`, `"id":"q2","selected":[]`, `"answers":[]`} {
		if !strings.Contains(text, want) {
			t.Fatalf("missing %s in: %s", want, text)
		}
	}
}
