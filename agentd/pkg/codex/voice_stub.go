package codex

import (
	"encoding/json"
	"net/http"
)

// Stubs replacing upstream voice.go so icode-agentd drops the pion/webrtc dependency tree.
type realtimeEvent struct{}

func (m *Manager) dispatchRealtime(threadID, method string, params json.RawMessage) {}

func (m *Manager) serveVoiceWS(w http.ResponseWriter, r *http.Request) {
	http.Error(w, "codex realtime voice disabled in icode-agentd", http.StatusNotImplemented)
}

func (m *Manager) handleVoiceSettings(w http.ResponseWriter, r *http.Request) {
	http.Error(w, "codex realtime voice disabled in icode-agentd", http.StatusNotImplemented)
}
