package codex

import (
	"bytes"
	"encoding/json"
	"strings"
	"testing"

	"icode-agentd/pkg/attention"
)

type bufWriteCloser struct{ bytes.Buffer }

func (b *bufWriteCloser) Close() error { return nil }

func TestAnswerAttentionApproveSessionAndQuestion(t *testing.T) {
	m := NewManager(t.TempDir(), t.TempDir(), "")
	var out bufWriteCloser
	p := &process{gen: 1, stdin: &out, exited: make(chan struct{})}
	m.proc = p
	m.pending = map[string]*PendingRequest{
		"r1": {Key: "r1", Method: "item/commandExecution/requestApproval", ThreadID: "t1", Params: json.RawMessage(`{}`), rawID: json.RawMessage(`1`), gen: 1},
		"r2": {Key: "r2", Method: "applyPatchApproval", ThreadID: "t1", Params: json.RawMessage(`{}`), rawID: json.RawMessage(`2`), gen: 1},
		"r3": {Key: "r3", Method: "item/permissions/requestApproval", ThreadID: "t1", Params: json.RawMessage(`{"permissions":{"fs":"all"}}`), rawID: json.RawMessage(`3`), gen: 1},
		"r4": {Key: "r4", Method: "item/tool/requestUserInput", ThreadID: "t1", Params: json.RawMessage(`{"questions":[{"id":"q1","question":"Pick","options":[{"label":"A"},{"label":"B"}]}]}`), rawID: json.RawMessage(`4`), gen: 1},
	}
	m.pendingIDs = map[string]string{"1:1": "r1", "1:2": "r2", "1:3": "r3", "1:4": "r4"}

	for _, a := range []attention.Answer{
		{Agent: attention.Codex, ChatID: "t1", ItemID: "r1", Action: "approve_session"},
		{Agent: attention.Codex, ChatID: "t1", ItemID: "r2", Action: "approve_session"},
		{Agent: attention.Codex, ChatID: "t1", ItemID: "r3", Action: "approve_session"},
		{Agent: attention.Codex, ChatID: "t1", ItemID: "r4", Action: "answer", Answer: "B"},
	} {
		if err := m.AnswerAttention(a); err != nil {
			t.Fatalf("%s: %v", a.ItemID, err)
		}
	}
	text := out.String()
	for _, want := range []string{`"decision":"acceptForSession"`, `"decision":"approved_for_session"`, `"scope":"session"`, `"answers":["B"]`} {
		if !strings.Contains(text, want) {
			t.Fatalf("missing %s in: %s", want, text)
		}
	}
}

func TestAttnRequestClassifiesMcpElicitationAsApproval(t *testing.T) {
	m := NewManager(t.TempDir(), t.TempDir(), "")
	m.evMu.Lock()
	m.attnRequestLocked(&PendingRequest{
		Key:      "el-1",
		Method:   "mcpServer/elicitation/request",
		ThreadID: "thr-el",
		Params:   json.RawMessage(`{"serverName":"icode","mode":"form","requestedSchema":{"type":"object","properties":{}},"message":"Allow the icode MCP server to run tool \"phone_screen\"?"}`),
	})
	m.evMu.Unlock()
	for _, c := range attention.Default().Snapshot() {
		if c.Agent == attention.Codex && c.ID == "thr-el" {
			if len(c.Waiting) != 1 || c.Waiting[0].Kind != attention.Approval || c.Waiting[0].Tool != "Allow icode tool" {
				t.Fatalf("unexpected elicitation item: %+v", c.Waiting)
			}
			return
		}
	}
	t.Fatalf("thr-el missing from attention snapshot")
}

func TestMcpElicitationApproveSessionAutoAcceptsSubsequentTool(t *testing.T) {
	m := NewManager(t.TempDir(), t.TempDir(), "")
	var out bufWriteCloser
	p := &process{gen: 1, stdin: &out, exited: make(chan struct{})}
	m.proc = p
	paramsEmpty := json.RawMessage(`{"threadId":"thr-1","serverName":"icode","mode":"form","requestedSchema":{"type":"object","properties":{}},"message":"Allow phone_screen?"}`)
	m.pending = map[string]*PendingRequest{
		"el-s1": {Key: "el-s1", Method: "mcpServer/elicitation/request", ThreadID: "thr-1", Params: paramsEmpty, rawID: json.RawMessage(`10`), gen: 1},
	}
	m.pendingIDs = map[string]string{"1:10": "el-s1"}

	if err := m.AnswerAttention(attention.Answer{Agent: attention.Codex, ChatID: "thr-1", ItemID: "el-s1", Action: "approve_session"}); err != nil {
		t.Fatalf("approve_session failed: %v", err)
	}
	if !strings.Contains(out.String(), `"action":"accept"`) {
		t.Fatalf("expected accept response, got: %s", out.String())
	}

	out.Reset()
	m.onServerRequest(p, wireMessage{ID: json.RawMessage(`11`), Method: "mcpServer/elicitation/request", Params: paramsEmpty}, []byte(`{}`))
	if !strings.Contains(out.String(), `"id":11`) || !strings.Contains(out.String(), `"action":"accept"`) {
		t.Fatalf("expected auto-accept for subsequent tool on same thread/server, got: %s", out.String())
	}
	if len(m.PendingRequests()) != 0 {
		t.Fatalf("expected no pending request after auto-accept, got %d", len(m.PendingRequests()))
	}

	// Requests with form fields, different server, or different thread must still prompt.
	cases := []struct {
		name   string
		id     string
		params string
	}{
		{"form-fields", `12`, `{"threadId":"thr-1","serverName":"icode","mode":"form","requestedSchema":{"type":"object","properties":{"q":{"type":"string"}}},"message":"Fill form"}`},
		{"other-server", `13`, `{"threadId":"thr-1","serverName":"other","mode":"form","requestedSchema":{"type":"object","properties":{}},"message":"Allow other?"}`},
		{"other-thread", `14`, `{"threadId":"thr-2","serverName":"icode","mode":"form","requestedSchema":{"type":"object","properties":{}},"message":"Allow thr-2?"}`},
	}
	for _, tc := range cases {
		out.Reset()
		m.onServerRequest(p, wireMessage{ID: json.RawMessage(tc.id), Method: "mcpServer/elicitation/request", Params: json.RawMessage(tc.params)}, []byte(`{}`))
		if out.Len() != 0 {
			t.Fatalf("%s should not auto-accept, got: %s", tc.name, out.String())
		}
	}
	if got := len(m.PendingRequests()); got != 3 {
		t.Fatalf("expected 3 pending requests for non-matching cases, got %d", got)
	}
}

func TestAnswerAttentionMultiQuestionWithCustomText(t *testing.T) {
	m := NewManager(t.TempDir(), t.TempDir(), "")
	var out bufWriteCloser
	p := &process{gen: 1, stdin: &out, exited: make(chan struct{})}
	m.proc = p
	m.pending = map[string]*PendingRequest{
		"mq-1": {
			Key:      "mq-1",
			Method:   "item/tool/requestUserInput",
			ThreadID: "thr-mq",
			Params:   json.RawMessage(`{"questions":[{"id":"q1","question":"Language?"},{"id":"q2","question":"Style?"}]}`),
			rawID:    json.RawMessage(`21`),
			gen:      1,
		},
	}
	m.pendingIDs = map[string]string{"1:21": "mq-1"}
	if err := m.AnswerAttention(attention.Answer{
		Agent:   attention.Codex,
		ChatID:  "thr-mq",
		ItemID:  "mq-1",
		Action:  "answer",
		Answers: map[string][]string{"q1": {"Kotlin", "Go"}},
		Custom:  map[string]string{"q2": "Minimal"},
	}); err != nil {
		t.Fatalf("multi-question answer: %v", err)
	}
	text := out.String()
	for _, want := range []string{`"q1":{"answers":["Kotlin","Go"]}`, `"q2":{"answers":["Minimal"]}`} {
		if !strings.Contains(text, want) {
			t.Fatalf("missing %s in: %s", want, text)
		}
	}
}
