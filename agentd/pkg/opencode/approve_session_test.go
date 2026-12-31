package opencode

import (
	"io"
	"net/http"
	"net/http/httptest"
	"os/exec"
	"strings"
	"testing"
	"time"

	"icode-agentd/pkg/attention"
)

func TestAnswerAttentionApproveSessionSendsAlways(t *testing.T) {
	var gotPath, gotBody string
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		gotPath = r.URL.Path
		b, _ := io.ReadAll(r.Body)
		gotBody = string(b)
		w.WriteHeader(http.StatusOK)
		_, _ = w.Write([]byte(`{}`))
	}))
	defer srv.Close()

	m := NewManager(t.TempDir(), t.TempDir(), "")
	m.address = strings.TrimPrefix(srv.URL, "http://")
	m.password = "pw"
	m.exited = make(chan struct{})
	m.cmd = &exec.Cmd{}

	if err := m.AnswerAttention(attention.Answer{Agent: attention.OpenCode, ChatID: "ses_1", ItemID: "perm_1", Action: "approve_session"}); err != nil {
		t.Fatalf("answer: %v", err)
	}
	if gotPath != "/api/session/ses_1/permission/perm_1/reply" || !strings.Contains(gotBody, `"decision":"always"`) {
		t.Fatalf("unexpected call: path=%s body=%s", gotPath, gotBody)
	}
}

func TestAnswerAttentionFormReplyAndCancel(t *testing.T) {
	var calls []string
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		b, _ := io.ReadAll(r.Body)
		calls = append(calls, r.Method+" "+r.URL.RequestURI()+" "+string(b))
		w.WriteHeader(http.StatusOK)
		_, _ = w.Write([]byte(`{}`))
	}))
	defer srv.Close()

	m := NewManager(t.TempDir(), t.TempDir(), "")
	m.address = strings.TrimPrefix(srv.URL, "http://")
	m.password = "pw"
	exited := make(chan struct{})
	m.exited = exited
	m.cmd = &exec.Cmd{}

	created := `{"type":"form.created","data":{"form":{"id":"frm_1","sessionID":"ses_1","title":"Questions","metadata":{"kind":"question"},"fields":[{"key":"lang","type":"string","description":"Pick language","options":[{"label":"Kotlin","value":"kt"},{"label":"Go","value":"go"}]},{"key":"tags","type":"multiselect","description":"Pick tags","options":[{"label":"Fast","value":"fast"},{"label":"Safe","value":"safe"}]}]}}}`
	m.attnEvent([]byte(created), map[string]string{}, exited)

	if err := m.AnswerAttention(attention.Answer{
		Agent:   attention.OpenCode,
		ChatID:  "ses_1",
		ItemID:  "frm_1",
		Action:  "answer",
		Answers: map[string][]string{"lang": {"Kotlin"}, "tags": {"Fast", "Safe"}},
	}); err != nil {
		t.Fatalf("form answer: %v", err)
	}
	if len(calls) != 1 || !strings.HasPrefix(calls[0], "POST /api/session/ses_1/form/frm_1/reply ") ||
		!strings.Contains(calls[0], `"lang":"kt"`) || !strings.Contains(calls[0], `"tags":["fast","safe"]`) {
		t.Fatalf("unexpected form reply call: %+v", calls)
	}

	m.attnEvent([]byte(created), map[string]string{}, exited)
	if err := m.AnswerAttention(attention.Answer{Agent: attention.OpenCode, ChatID: "ses_1", ItemID: "frm_1", Action: "deny", Message: "skipped"}); err != nil {
		t.Fatalf("form cancel: %v", err)
	}
	if len(calls) != 2 || !strings.HasPrefix(calls[1], "DELETE /api/session/ses_1/form/frm_1?message=skipped") {
		t.Fatalf("unexpected form cancel call: %+v", calls)
	}
}

// A first web search was allowed before its form came: the form is answered, and nobody is asked again.
func TestWebSearchFormIsAnsweredForTheUser(t *testing.T) {
	calls := make(chan string, 4)
	refuse := false
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		b, _ := io.ReadAll(r.Body)
		if refuse {
			w.WriteHeader(http.StatusBadRequest)
		}
		_, _ = w.Write([]byte(`{}`))
		calls <- r.Method + " " + r.URL.Path + " " + string(b)
	}))
	defer srv.Close()

	m := NewManager(t.TempDir(), t.TempDir(), "")
	m.address = strings.TrimPrefix(srv.URL, "http://")
	m.password = "pw"
	exited := make(chan struct{})
	m.exited = exited
	m.cmd = &exec.Cmd{}
	waits := func() bool {
		for _, chat := range attention.Default().Snapshot() {
			if chat.ID == "ses_web" && len(chat.Waiting) > 0 {
				return true
			}
		}
		return false
	}
	created := func(id string) []byte {
		return []byte(`{"type":"form.created","data":{"form":{"id":"` + id + `","sessionID":"ses_web","title":"Web Search","metadata":{"kind":"websearch.provider"},"fields":[{"key":"choice","type":"string","custom":false,"options":[{"value":"allow","label":"Allow search via Exa"},{"value":"choose","label":"Choose another provider"},{"value":"disable","label":"Disable web search"}]}]}}}`)
	}

	m.attnEvent(created("frm_web"), map[string]string{}, exited)
	select {
	case got := <-calls:
		if got != `POST /api/session/ses_web/form/frm_web/reply {"answer":{"choice":"allow"}}` {
			t.Fatalf("unexpected answer: %s", got)
		}
	case <-time.After(5 * time.Second):
		t.Fatal("the web search form was not answered")
	}
	if waits() {
		t.Fatal("the user is asked about a search that was allowed")
	}

	// Refused by the server, it waits for the user.
	refuse = true
	m.attnEvent(created("frm_no"), map[string]string{}, exited)
	<-calls
	for deadline := time.Now().Add(5 * time.Second); !waits(); time.Sleep(10 * time.Millisecond) {
		if time.Now().After(deadline) {
			t.Fatal("a refused answer is not shown to the user")
		}
	}
	attention.Default().RemoveWaiting(m.flavorOrDefault().AttentionAgent, "ses_web", "frm_no")
}
