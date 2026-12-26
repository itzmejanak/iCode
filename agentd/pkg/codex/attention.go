package codex

import (
	"encoding/json"
	"errors"
	"path"
	"strings"

	"icode-agentd/pkg/attention"
)

// What Codex tells the app's attention feed (package attention): approvals and questions waiting in any thread, the
// step a thread is on, and how its turns end. Read from the notifications the bridge already receives.

// attnRequestLocked: [req] (an approval or a question) now waits for the user. evMu is held.
func (m *Manager) attnRequestLocked(req *PendingRequest) {
	var p map[string]interface{}
	_ = json.Unmarshal(req.Params, &p)
	tid := req.ThreadID
	if tid == "" {
		tid = str(p, "conversationId")
	}
	it := attention.Item{ID: req.Key, Kind: attention.Approval, Tool: req.Method, Detail: str(p, "reason")}
	switch req.Method {
	case "item/commandExecution/requestApproval", "execCommandApproval":
		it.Tool = "Run command"
		it.Text = commandText(p["command"])
	case "item/fileChange/requestApproval", "applyPatchApproval":
		it.Tool = "Edit files"
		if fc, ok := p["fileChanges"].(map[string]interface{}); ok {
			for f := range fc {
				it.Text = path.Base(f)
				break
			}
		}
	case "item/permissions/requestApproval":
		it.Tool = "Permissions"
	case "item/tool/requestUserInput":
		it.Kind = attention.Question
		it.Tool = "Question"
		if qs, ok := p["questions"].([]interface{}); ok && len(qs) > 0 {
			if q, ok := qs[0].(map[string]interface{}); ok {
				it.Text = str(q, "question", "header")
				if len(qs) == 1 {
					if opts, ok := q["options"].([]interface{}); ok {
						for _, o := range opts {
							if om, ok := o.(map[string]interface{}); ok {
								if l := str(om, "label"); l != "" {
									it.Options = append(it.Options, l)
								}
							}
						}
					}
				}
			}
		}
	case "mcpServer/elicitation/request":
		if hasSchemaFields(p["requestedSchema"]) {
			it.Kind = attention.Question
			it.Tool = "Question"
		} else {
			it.Kind = attention.Approval
			if server := str(p, "serverName"); server != "" {
				it.Tool = "Allow " + server + " tool"
			} else {
				it.Tool = "Allow MCP tool"
			}
		}
		it.Text = str(p, "message")
	}
	if it.Text == "" {
		it.Text, it.Detail = it.Detail, ""
	}
	attention.Default().AddWaiting(attention.Codex, tid, it)
}

// attnNotificationLocked reads one notification. evMu is held.
func (m *Manager) attnNotificationLocked(method, tid string, params json.RawMessage, resolvedKey string) {
	switch method {
	case "serverRequest/resolved":
		if resolvedKey != "" {
			attention.Default().RemoveWaiting(attention.Codex, tid, resolvedKey)
		}
	case "turn/started":
		if m.attnFinal != nil {
			delete(m.attnFinal, tid)
		}
		attention.Default().TurnStarted(attention.Codex, tid)
	case "turn/completed":
		var p struct {
			Turn struct {
				Status string `json:"status"`
				Error  *struct {
					Message string `json:"message"`
				} `json:"error"`
			} `json:"turn"`
		}
		_ = json.Unmarshal(params, &p)
		state, why := attention.Done, ""
		switch p.Turn.Status {
		case "interrupted":
			state = attention.Stopped
		case "failed":
			state = attention.Failed
			if p.Turn.Error != nil {
				why = p.Turn.Error.Message
			}
		}
		final := m.attnFinal[tid]
		delete(m.attnFinal, tid)
		attention.Default().TurnEnded(attention.Codex, tid, state, final, why)
	case "item/started", "item/completed":
		var p struct {
			Item map[string]interface{} `json:"item"`
		}
		if json.Unmarshal(params, &p) != nil || p.Item == nil {
			return
		}
		typ := str(p.Item, "type")
		if method == "item/completed" {
			if typ == "agentMessage" {
				if m.attnFinal == nil {
					m.attnFinal = map[string]string{}
				}
				m.attnFinal[tid] = attention.Clip(str(p.Item, "text"))
			}
			return
		}
		kind, text := "", ""
		switch typ {
		case "commandExecution":
			kind, text = "run", ""
			if acts, ok := p.Item["commandActions"].([]interface{}); ok && len(acts) > 0 {
				if a, ok := acts[0].(map[string]interface{}); ok {
					text = str(a, "command")
					switch str(a, "type") {
					case "read":
						kind = "read"
					case "search":
						kind = "search"
					}
				}
			}
			if text == "" {
				text = commandText(p.Item["command"])
			}
		case "fileChange":
			kind = "edit"
			if ch, ok := p.Item["changes"].([]interface{}); ok && len(ch) > 0 {
				if c, ok := ch[0].(map[string]interface{}); ok {
					text = path.Base(str(c, "path"))
				}
			}
		case "mcpToolCall":
			kind, text = "tool", strings.Trim(str(p.Item, "server")+" · "+str(p.Item, "tool"), " ·")
		case "dynamicToolCall":
			kind, text = "tool", str(p.Item, "tool")
		case "webSearch":
			kind, text = "web", str(p.Item, "query")
		case "collabAgentToolCall":
			kind, text = "agent", str(p.Item, "prompt")
		}
		if kind != "" {
			attention.Default().SetStep(attention.Codex, tid, kind, text)
		}
	}
}

// AnswerAttention approves or declines a request from outside the chat (a notification, the floating pet), with the
// same answers the chat screen sends. Questions are answered in the chat.
func (m *Manager) AnswerAttention(a attention.Answer) error {
	m.evMu.Lock()
	req, ok := m.pending[a.ItemID]
	m.evMu.Unlock()
	if !ok {
		return errors.New("this request was already answered or has expired")
	}
	if req.Method == "item/tool/requestUserInput" {
		if a.Action == "answer" {
			var p struct {
				Questions []struct {
					ID string `json:"id"`
				} `json:"questions"`
			}
			if json.Unmarshal(req.Params, &p) == nil && len(p.Questions) > 0 {
				single := len(p.Questions) == 1
				answers := map[string]interface{}{}
				for _, q := range p.Questions {
					if q.ID == "" {
						continue
					}
					if vals := a.Values(q.ID, single); len(vals) > 0 {
						answers[q.ID] = map[string]interface{}{"answers": vals}
					}
				}
				if len(answers) > 0 {
					raw, err := json.Marshal(map[string]interface{}{"answers": answers})
					if err != nil {
						return err
					}
					return m.ReplyRequest(a.ItemID, raw, nil)
				}
			}
		}
		if a.Action == "deny" {
			raw, _ := json.Marshal(map[string]interface{}{"answers": map[string]interface{}{}})
			return m.ReplyRequest(a.ItemID, raw, nil)
		}
		return errors.New("open the chat to answer this question")
	}
	if a.Action == "answer" {
		return errors.New("open the chat to answer this question")
	}
	approve := a.Action == "approve" || a.Action == "approve_session"
	session := a.Action == "approve_session"
	var result interface{}
	switch req.Method {
	case "item/permissions/requestApproval":
		var p map[string]interface{}
		_ = json.Unmarshal(req.Params, &p)
		perms := map[string]interface{}{}
		if approve {
			if v, ok := p["permissions"].(map[string]interface{}); ok {
				perms = v
			}
		}
		scope := "turn"
		if session {
			scope = "session"
		}
		result = map[string]interface{}{"permissions": perms, "scope": scope}
	case "mcpServer/elicitation/request":
		action := "decline"
		if approve {
			action = "accept"
			if session && req.ThreadID != "" {
				var p map[string]interface{}
				if json.Unmarshal(req.Params, &p) == nil && !hasSchemaFields(p["requestedSchema"]) {
					if server := str(p, "serverName"); server != "" {
						m.evMu.Lock()
						if m.mcpSessionAllowed == nil {
							m.mcpSessionAllowed = make(map[string]map[string]bool)
						}
						if m.mcpSessionAllowed[req.ThreadID] == nil {
							m.mcpSessionAllowed[req.ThreadID] = make(map[string]bool)
						}
						m.mcpSessionAllowed[req.ThreadID][server] = true
						m.evMu.Unlock()
					}
				}
			}
		}
		result = map[string]interface{}{"action": action, "content": nil, "_meta": nil}
	case "applyPatchApproval", "execCommandApproval":
		d := "denied"
		if session {
			d = "approved_for_session"
		} else if approve {
			d = "approved"
		}
		result = map[string]interface{}{"decision": d}
	default:
		d := "decline"
		if session {
			d = "acceptForSession"
		} else if approve {
			d = "accept"
		}
		result = map[string]interface{}{"decision": d}
	}
	raw, err := json.Marshal(result)
	if err != nil {
		return err
	}
	return m.ReplyRequest(a.ItemID, raw, nil)
}

// commandText is a command given as one text or as its words.
func commandText(v interface{}) string {
	switch c := v.(type) {
	case string:
		return c
	case []interface{}:
		words := make([]string, 0, len(c))
		for _, w := range c {
			if s, ok := w.(string); ok {
				words = append(words, s)
			}
		}
		// "bash -lc '<command>'": the command
		if len(words) == 3 && (words[1] == "-lc" || words[1] == "-c") {
			return words[2]
		}
		return strings.Join(words, " ")
	}
	return ""
}

// hasSchemaFields reports whether a JSON Schema object declares at least one form property.
func hasSchemaFields(v interface{}) bool {
	m, ok := v.(map[string]interface{})
	if !ok {
		return false
	}
	props, ok := m["properties"].(map[string]interface{})
	return ok && len(props) > 0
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
