package agy

import (
	"encoding/json"
	"errors"
	"strings"

	"icode-agentd/pkg/attention"
)

type permissionOption struct {
	OptionID string `json:"optionId"`
	Name     string `json:"name"`
	Kind     string `json:"kind"`
}

// attnRequestLocked publishes a pending ACP permission or question request to package attention.
// Caller holds m.evMu.
func (m *Manager) attnRequestLocked(req *PendingRequest) {
	var p struct {
		SessionID string `json:"sessionId"`
		ToolCall  struct {
			Title    string          `json:"title"`
			Kind     string          `json:"kind"`
			RawInput json.RawMessage `json:"rawInput"`
		} `json:"toolCall"`
		Options []permissionOption `json:"options"`
	}
	_ = json.Unmarshal(req.Params, &p)
	sid := req.SessionID
	if sid == "" {
		sid = p.SessionID
	}
	item := attention.Item{
		ID:   req.Key,
		Kind: attention.Approval,
		Tool: p.ToolCall.Title,
	}
	if item.Tool == "" {
		item.Tool = p.ToolCall.Kind
	}
	if item.Tool == "" {
		item.Tool = "Approval needed"
	}
	if req.Method == "session/request_user_input" {
		item.Kind = attention.Question
	}
	if raw := strings.TrimSpace(string(p.ToolCall.RawInput)); raw != "" && raw != "null" && raw != "{}" {
		item.Text = attention.Clip(raw)
		if len(raw) > len(item.Text) {
			item.Full = raw
		}
	} else {
		item.Text = item.Tool
	}
	for _, opt := range p.Options {
		if opt.Name != "" {
			item.Options = append(item.Options, opt.Name)
		}
	}
	attention.Default().AddWaiting(attention.Agy, sid, item)
}

// attnNotificationLocked tracks live step progress and latest reply text from `session/update`.
// Caller holds m.evMu.
func (m *Manager) attnNotificationLocked(method string, params json.RawMessage) {
	if method != "session/update" {
		return
	}
	var p struct {
		SessionID string `json:"sessionId"`
		Update    struct {
			SessionUpdate string `json:"sessionUpdate"`
			Title         string `json:"title"`
			Kind          string `json:"kind"`
			Content       struct {
				Type string `json:"type"`
				Text string `json:"text"`
			} `json:"content"`
		} `json:"update"`
	}
	if json.Unmarshal(params, &p) != nil || p.SessionID == "" {
		return
	}
	switch p.Update.SessionUpdate {
	case "tool_call", "tool_call_update":
		if p.Update.Title != "" || p.Update.Kind != "" {
			attention.Default().SetStep(attention.Agy, p.SessionID, mapStepKind(p.Update.Kind), p.Update.Title)
		}
	case "agent_message_chunk":
		if p.Update.Content.Text != "" {
			if m.attnFinal == nil {
				m.attnFinal = map[string]string{}
			}
			m.attnFinal[p.SessionID] = attention.Clip(m.attnFinal[p.SessionID] + p.Update.Content.Text)
		}
	case "plan":
		attention.Default().SetStep(attention.Agy, p.SessionID, "plan", p.Update.Title)
	}
}

func mapStepKind(raw string) string {
	switch strings.ToLower(raw) {
	case "execute", "shell", "command":
		return "run"
	case "read", "view":
		return "read"
	case "edit", "write", "delete", "move":
		return "edit"
	case "search", "grep", "glob":
		return "search"
	case "fetch", "web":
		return "web"
	default:
		return "tool"
	}
}

// AnswerAttention resolves a waiting ACP permission request from notifications or the chat card.
func (m *Manager) AnswerAttention(a attention.Answer) error {
	m.evMu.Lock()
	req, ok := m.pending[a.ItemID]
	m.evMu.Unlock()
	if !ok {
		return errors.New("this request was already answered or has expired")
	}
	var p struct {
		Options []permissionOption `json:"options"`
	}
	_ = json.Unmarshal(req.Params, &p)

	outcome := selectPermissionOutcome(a.Action, p.Options)
	raw, err := json.Marshal(map[string]interface{}{"outcome": outcome})
	if err != nil {
		return err
	}
	return m.Reply(a.ItemID, raw, nil)
}

func selectPermissionOutcome(action string, options []permissionOption) map[string]interface{} {
	pick := func(kinds ...string) (string, bool) {
		for _, want := range kinds {
			for _, opt := range options {
				if opt.Kind == want && opt.OptionID != "" {
					return opt.OptionID, true
				}
			}
		}
		return "", false
	}
	pickPrefix := func(prefix string) (string, bool) {
		for _, opt := range options {
			if strings.HasPrefix(opt.Kind, prefix) && opt.OptionID != "" {
				return opt.OptionID, true
			}
		}
		return "", false
	}

	switch strings.ToLower(strings.TrimSpace(action)) {
	case "approve_session":
		if id, ok := pick("allow_always", "allow_once"); ok {
			return map[string]interface{}{"outcome": "selected", "optionId": id}
		}
		if id, ok := pickPrefix("allow_"); ok {
			return map[string]interface{}{"outcome": "selected", "optionId": id}
		}
		return map[string]interface{}{"outcome": "cancelled"}
	case "approve":
		if id, ok := pick("allow_once", "allow_always"); ok {
			return map[string]interface{}{"outcome": "selected", "optionId": id}
		}
		if id, ok := pickPrefix("allow_"); ok {
			return map[string]interface{}{"outcome": "selected", "optionId": id}
		}
		return map[string]interface{}{"outcome": "cancelled"}
	default:
		if id, ok := pick("reject_once", "reject_always"); ok {
			return map[string]interface{}{"outcome": "selected", "optionId": id}
		}
		if id, ok := pickPrefix("reject_"); ok {
			return map[string]interface{}{"outcome": "selected", "optionId": id}
		}
		return map[string]interface{}{"outcome": "cancelled"}
	}
}
