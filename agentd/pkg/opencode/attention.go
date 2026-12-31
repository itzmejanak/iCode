package opencode

import (
	"bufio"
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"net/url"
	"path"
	"strings"
	"time"

	"icode-agentd/pkg/attention"
)

// What OpenCode tells the app's attention feed (package attention): permissions and questions waiting in any session,
// the step a session is on, and how its runs end. The bridge follows OpenCode's event stream (one for every session)
// only while the OpenCode server it started runs: nothing when OpenCode is not used.

type pendingFormField struct {
	Key     string
	Type    string
	Options map[string]string // option label → value
}

type pendingForm struct {
	SessionID string
	Fields    []pendingFormField
}

// The form OpenCode and LarpCode bring at the first web search, after its permission was given: may they
// search, and with whom. It ends unanswered after a minute, and the search with it.
const (
	webSearchForm  = "websearch.provider"
	webSearchField = "choice"
	webSearchAllow = "allow"
)

// offers says whether the form's field key can be answered with value.
func (p pendingForm) offers(key, value string) bool {
	for _, f := range p.Fields {
		if f.Key != key {
			continue
		}
		for _, v := range f.Options {
			if v == value {
				return true
			}
		}
	}
	return false
}

// allowWebSearch answers the web search's form: the search was allowed before it came, by the user or by
// Full access, so nobody is asked twice. Refused by the server, it waits for the user like any other.
func (m *Manager) allowWebSearch(agent, sid string, it attention.Item) {
	err := m.AnswerAttention(attention.Answer{
		Agent: agent, ChatID: sid, ItemID: it.ID, Action: "answer",
		Answers: map[string][]string{webSearchField: {webSearchAllow}},
	})
	if err != nil {
		attention.Default().AddWaiting(agent, sid, it)
	}
}

// watchEvents follows the original server until it exits, even across a restart.
func (m *Manager) watchEvents(address, password string, exited <-chan struct{}) {
	defer attention.Default().AgentGone(m.flavorOrDefault().AttentionAgent, "")
	final := map[string]string{}
	backoff := time.Second
	for {
		connected := m.readEvents(address, password, exited, final)
		m.mu.Lock()
		if m.exited == exited {
			m.toolNames = nil
			m.pendingForms = nil
			m.commands.Disconnect(false)
		}
		m.mu.Unlock()
		if connected {
			backoff = time.Second
		}
		select {
		case <-exited:
			m.mu.Lock()
			if m.exited == exited {
				m.commands.Disconnect(true)
			}
			m.mu.Unlock()
			return
		case <-time.After(backoff):
		}
		if backoff < 15*time.Second {
			backoff *= 2
		}
	}
}

// readEvents reads the stream until it ends or the server exits; true when it got connected.
func (m *Manager) readEvents(address, password string, exited <-chan struct{}, final map[string]string) bool {
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	go func() {
		select {
		case <-exited:
			cancel()
		case <-ctx.Done():
		}
	}()
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, "http://"+address+"/api/event", nil)
	if err != nil {
		return false
	}
	req.SetBasicAuth("opencode", password)
	req.Header.Set("Accept", "text/event-stream")
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		return false
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return false
	}
	m.restoreShells(ctx, address, password, exited)
	rd := bufio.NewReaderSize(resp.Body, 64<<10)
	var data bytes.Buffer
	for {
		line, err := rd.ReadBytes('\n')
		line = bytes.TrimRight(line, "\r\n")
		switch {
		case len(line) == 0:
			if data.Len() > 0 {
				m.attnEvent(data.Bytes(), final, exited)
				data.Reset()
			}
		case bytes.HasPrefix(line, []byte("data:")):
			if data.Len() > 0 {
				data.WriteByte('\n')
			}
			data.Write(bytes.TrimPrefix(bytes.TrimPrefix(line, []byte("data:")), []byte(" ")))
		}
		if err != nil {
			return true
		}
	}
}

// attnEvent reads one event. Only the few event types below are decoded past their type.
func (m *Manager) attnEvent(raw []byte, final map[string]string, exited <-chan struct{}) {
	var e struct {
		Type string          `json:"type"`
		Data json.RawMessage `json:"data"`
	}
	if json.Unmarshal(raw, &e) != nil {
		return
	}
	// Results can contain megabytes of output. Only decode their routing fields.
	switch e.Type {
	case "session.inbox.enqueued":
		var inbox struct {
			Session string `json:"sessionID"`
			Item    struct {
				Type    string
				Payload struct {
					Metadata struct{ Source, ShellID, State string }
				}
			}
		}
		if json.Unmarshal(e.Data, &inbox) != nil || inbox.Item.Type != "synthetic" {
			return
		}
		meta := inbox.Item.Payload.Metadata
		if meta.Source == "shell" && meta.ShellID != "" && meta.State != "" && meta.State != "running" {
			m.mu.Lock()
			if m.exited == exited {
				m.commands.Finish(inbox.Session, "", meta.ShellID)
			}
			m.mu.Unlock()
		}
		return
	case "shell.exited":
		var exit struct{ ID string }
		if json.Unmarshal(e.Data, &exit) == nil && exit.ID != "" {
			m.mu.Lock()
			if m.exited == exited {
				m.recentExits[m.exitIndex] = exit.ID
				m.exitIndex = (m.exitIndex + 1) % len(m.recentExits)
				m.commands.ShellExited(exit.ID)
			}
			m.mu.Unlock()
		}
		return
	case "session.tool.progress", "session.tool.success", "session.tool.failed", "session.synthetic":
		var result struct {
			Session string `json:"sessionID"`
			ID      string `json:"id"`
			Meta    struct {
				Source  string `json:"source"`
				ShellID string `json:"shellID"`
				Status  string `json:"status"`
			} `json:"metadata"`
		}
		if json.Unmarshal(e.Data, &result) == nil {
			m.mu.Lock()
			if m.exited == exited {
				m.commandResult(result.Session, e.Type, result.ID, result.Meta.Source, result.Meta.ShellID, result.Meta.Status)
			}
			m.mu.Unlock()
		}
		return
	}
	switch e.Type {
	case "session.execution.started", "session.execution.succeeded", "session.execution.failed",
		"session.execution.interrupted", "session.idle", "session.tool.input.started", "session.tool.called", "session.text.ended",
		"permission.asked", "permission.replied", "form.created", "form.replied", "form.cancelled":
	default:
		return
	}
	d := map[string]interface{}{}
	if json.Unmarshal(e.Data, &d) != nil {
		return
	}
	form, _ := d["form"].(map[string]interface{})
	sid := str(d, "sessionID")
	if sid == "" && form != nil {
		sid = str(form, "sessionID")
	}
	// Ignore late frames from a previous server after restart.
	m.mu.Lock()
	if m.exited != exited {
		m.mu.Unlock()
		return
	}
	m.commandEvent(sid, e.Type, d)
	m.mu.Unlock()
	a := attention.Default()
	agent := m.flavorOrDefault().AttentionAgent
	switch e.Type {
	case "session.execution.started":
		delete(final, sid)
		a.TurnStarted(agent, sid)
	case "session.execution.succeeded", "session.idle":
		a.TurnEnded(agent, sid, attention.Done, final[sid], "")
		delete(final, sid)
	case "session.execution.interrupted":
		a.TurnEnded(agent, sid, attention.Stopped, "", "")
		delete(final, sid)
	case "session.execution.failed":
		why := ""
		if er, ok := d["error"].(map[string]interface{}); ok {
			why = str(er, "message")
		}
		a.TurnEnded(agent, sid, attention.Failed, "", why)
		delete(final, sid)
	case "session.tool.called":
		in, _ := d["input"].(map[string]interface{})
		if kind, text := openCodeStep(str(d, "name"), in); kind != "" {
			a.SetStep(agent, sid, kind, text)
		}
	case "session.text.ended":
		if t := str(d, "text"); t != "" && sid != "" {
			final[sid] = attention.Clip(t)
		}
	case "permission.asked":
		it := attention.Item{ID: str(d, "id"), Kind: attention.Approval, Tool: str(d, "action")}
		if rs, ok := d["resources"].([]interface{}); ok {
			for _, r := range rs {
				if s, ok := r.(string); ok && strings.TrimSpace(s) != "" {
					it.Text = s
					break
				}
			}
		}
		a.AddWaiting(agent, sid, it)
	case "permission.replied":
		a.RemoveWaiting(agent, sid, str(d, "requestID", "id"))
	case "form.created":
		if form == nil {
			return
		}
		fid := str(form, "id")
		it := attention.Item{ID: fid, Kind: attention.Question}
		meta, _ := form["metadata"].(map[string]interface{})
		pf := pendingForm{SessionID: sid}
		if fs, ok := form["fields"].([]interface{}); ok {
			for i, fEl := range fs {
				f, ok := fEl.(map[string]interface{})
				if !ok {
					continue
				}
				field := pendingFormField{Key: str(f, "key"), Type: str(f, "type"), Options: map[string]string{}}
				if opts, ok := f["options"].([]interface{}); ok {
					for _, oEl := range opts {
						o, ok := oEl.(map[string]interface{})
						if !ok {
							continue
						}
						lbl, val := str(o, "label"), str(o, "value")
						if lbl != "" && val != "" {
							field.Options[lbl] = val
						}
						if i == 0 && len(fs) == 1 && lbl != "" {
							it.Options = append(it.Options, lbl)
						}
					}
				}
				if field.Key != "" {
					pf.Fields = append(pf.Fields, field)
				}
				if i == 0 {
					if str(meta, "kind") == "question" {
						it.Text = str(f, "description", "title", "key")
					} else {
						it.Text = str(f, "title", "description", "key")
					}
				}
			}
		}
		if fid != "" && len(pf.Fields) > 0 {
			m.mu.Lock()
			if m.exited == exited {
				if m.pendingForms == nil {
					m.pendingForms = map[string]pendingForm{}
				}
				m.pendingForms[fid] = pf
			}
			m.mu.Unlock()
		}
		if it.Text == "" {
			it.Text = str(form, "title")
		}
		if str(meta, "kind") == webSearchForm && pf.offers(webSearchField, webSearchAllow) {
			go m.allowWebSearch(agent, sid, it)
			return
		}
		a.AddWaiting(agent, sid, it)
	case "form.replied", "form.cancelled":
		id := str(d, "formID", "id")
		if id == "" && form != nil {
			id = str(form, "id")
		}
		if id != "" {
			m.mu.Lock()
			delete(m.pendingForms, id)
			m.mu.Unlock()
		}
		a.RemoveWaiting(agent, "", id)
	}
	// a session that ended without a final text keeps none (bounded: one entry per working session)
	if len(final) > 64 {
		for k := range final {
			delete(final, k)
			break
		}
	}
}

// AnswerAttention allows (once or always), rejects a permission, or answers/cancels a pending form.
func (m *Manager) AnswerAttention(a attention.Answer) error {
	f := m.flavorOrDefault()
	if !m.Running() {
		return errors.New(f.DisplayName + " is not running")
	}
	m.mu.Lock()
	form, isForm := m.pendingForms[a.ItemID]
	m.mu.Unlock()
	if isForm {
		sid := form.SessionID
		if sid == "" {
			sid = a.ChatID
		}
		ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
		defer cancel()
		base := "/api/session/" + url.PathEscape(sid) + "/form/" + url.PathEscape(a.ItemID)
		if a.Action == "deny" {
			p := base
			if msg := strings.TrimSpace(a.Message); msg != "" {
				p += "?message=" + url.QueryEscape(msg)
			}
			if err := m.Call(ctx, http.MethodDelete, p, nil, nil); err != nil {
				return err
			}
			m.mu.Lock()
			delete(m.pendingForms, a.ItemID)
			m.mu.Unlock()
			attention.Default().RemoveWaiting(f.AttentionAgent, sid, a.ItemID)
			return nil
		}
		if a.Action != "answer" {
			return errors.New("open the chat to answer this question")
		}
		answerObj := map[string]interface{}{}
		single := len(form.Fields) == 1
		for _, ff := range form.Fields {
			rawVals := a.Values(ff.Key, single)
			if len(rawVals) == 0 {
				continue
			}
			mappedVals := make([]string, 0, len(rawVals))
			for _, v := range rawVals {
				if mapped, ok := ff.Options[v]; ok {
					v = mapped
				}
				mappedVals = append(mappedVals, v)
			}
			switch ff.Type {
			case "multiselect":
				answerObj[ff.Key] = mappedVals
			case "boolean":
				answerObj[ff.Key] = strings.EqualFold(mappedVals[0], "true") || strings.EqualFold(mappedVals[0], "yes")
			default:
				answerObj[ff.Key] = strings.Join(mappedVals, ", ")
			}
		}
		if len(answerObj) == 0 {
			return errors.New("open the chat to answer this question")
		}
		if err := m.Call(ctx, http.MethodPost, base+"/reply", map[string]interface{}{"answer": answerObj}, nil); err != nil {
			return err
		}
		m.mu.Lock()
		delete(m.pendingForms, a.ItemID)
		m.mu.Unlock()
		attention.Default().RemoveWaiting(f.AttentionAgent, sid, a.ItemID)
		return nil
	}
	if a.Action == "answer" {
		return errors.New("open the chat to answer this question")
	}
	body := map[string]string{"decision": "once"}
	switch a.Action {
	case "approve":
		body["decision"] = "once"
	case "approve_session":
		body["decision"] = "always"
	default:
		body["decision"] = "reject"
		if msg := strings.TrimSpace(a.Message); msg != "" {
			body["message"] = msg
		}
	}
	ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
	defer cancel()
	p := "/api/session/" + url.PathEscape(a.ChatID) + "/permission/" + url.PathEscape(a.ItemID) + "/reply"
	if err := m.Call(ctx, http.MethodPost, p, body, nil); err != nil {
		return err
	}
	attention.Default().RemoveWaiting(f.AttentionAgent, a.ChatID, a.ItemID)
	return nil
}

// openCodeStep words a tool call as a step: its kind and the thing it works on.
func openCodeStep(name string, in map[string]interface{}) (kind, text string) {
	file := func(keys ...string) string {
		p := str(in, keys...)
		if p == "" {
			return ""
		}
		return path.Base(p)
	}
	switch strings.ToLower(name) {
	case "shell", "bash", "pty", "terminal":
		return "run", str(in, "description", "command", "cmd")
	case "read", "view":
		return "read", file("path", "filePath", "file_path")
	case "list", "ls":
		return "read", str(in, "path")
	case "edit", "write", "patch", "multiedit":
		return "edit", file("path", "filePath", "file_path")
	case "apply_patch":
		return "edit", ""
	case "glob", "find", "grep", "search", "codesearch":
		return "search", str(in, "pattern", "query", "glob")
	case "websearch", "web_search":
		return "web", str(in, "query")
	case "webfetch", "fetch":
		u := str(in, "url")
		if p, err := url.Parse(u); err == nil && p.Host != "" {
			u = p.Host
		}
		return "web", u
	case "task", "agent", "subagent":
		return "agent", str(in, "description", "prompt")
	case "todowrite":
		if todos, ok := in["todos"].([]interface{}); ok {
			for _, t := range todos {
				if tm, ok := t.(map[string]interface{}); ok && str(tm, "status") == "in_progress" {
					return "plan", str(tm, "content")
				}
			}
		}
		return "", ""
	case "question", "todoread", "":
		return "", ""
	}
	return "tool", name
}

// str is the first of [keys] that holds a non-empty text.
func str(m map[string]interface{}, keys ...string) string {
	for _, k := range keys {
		if v, ok := m[k].(string); ok && strings.TrimSpace(v) != "" {
			return strings.TrimSpace(v)
		}
	}
	return ""
}
