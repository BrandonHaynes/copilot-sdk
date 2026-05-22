package copilot

import (
	"encoding/json"
	"io"
	"testing"

	"github.com/github/copilot-sdk/go/internal/jsonrpc2"
	"github.com/github/copilot-sdk/go/rpc"
)

// newSessionForCommandsTest wires a Session against a pair of in-memory jsonrpc2
// peers. The handler is the synchronous server-side function used to answer
// each RPC; the returned cleanup tears down both peers.
func newSessionForCommandsTest(
	t *testing.T,
	handler func(method string, params json.RawMessage) (json.RawMessage, *jsonrpc2.Error),
) (*Session, func()) {
	t.Helper()

	clientToServerReader, clientToServerWriter := io.Pipe()
	serverToClientReader, serverToClientWriter := io.Pipe()

	client := jsonrpc2.NewClient(clientToServerWriter, serverToClientReader)
	server := jsonrpc2.NewClient(serverToClientWriter, clientToServerReader)

	for _, method := range []string{
		"session.commands.list",
		"session.commands.invoke",
		"session.commands.enqueue",
	} {
		m := method
		server.SetRequestHandler(m, func(params json.RawMessage) (json.RawMessage, *jsonrpc2.Error) {
			return handler(m, params)
		})
	}

	client.Start()
	server.Start()

	session := &Session{
		SessionID: "session-1",
		client:    client,
		eventCh:   make(chan SessionEvent, 8),
		RPC:       rpc.NewSessionRpc(client, "session-1"),
	}

	cleanup := func() {
		client.Stop()
		server.Stop()
		_ = clientToServerWriter.Close()
		_ = clientToServerReader.Close()
		_ = serverToClientWriter.Close()
		_ = serverToClientReader.Close()
	}
	return session, cleanup
}

func TestSession_Commands_List_ForwardsFiltersAndUnwraps(t *testing.T) {
	var captured json.RawMessage
	session, cleanup := newSessionForCommandsTest(t, func(method string, params json.RawMessage) (json.RawMessage, *jsonrpc2.Error) {
		if method != "session.commands.list" {
			return nil, &jsonrpc2.Error{Code: -32601, Message: "unexpected method " + method}
		}
		captured = params
		return json.RawMessage(`{"commands":[{"name":"research","description":"Deep research","kind":"builtin","allowDuringAgentExecution":false}]}`), nil
	})
	defer cleanup()

	yes := true
	no := false
	cmds, err := session.Commands().List(t.Context(), &CommandsListOptions{
		IncludeBuiltins: &yes,
		IncludeSkills:   &no,
	})
	if err != nil {
		t.Fatalf("List: %v", err)
	}
	if len(cmds) != 1 || cmds[0].Name != "research" {
		t.Fatalf("List returned unexpected commands: %+v", cmds)
	}

	var sent struct {
		IncludeBuiltins       *bool  `json:"includeBuiltins,omitempty"`
		IncludeSkills         *bool  `json:"includeSkills,omitempty"`
		IncludeClientCommands *bool  `json:"includeClientCommands,omitempty"`
		SessionID             string `json:"sessionId"`
	}
	if err := json.Unmarshal(captured, &sent); err != nil {
		t.Fatalf("decode payload: %v", err)
	}
	if sent.SessionID != "session-1" {
		t.Fatalf("expected sessionId session-1, got %q", sent.SessionID)
	}
	if sent.IncludeBuiltins == nil || *sent.IncludeBuiltins != true {
		t.Fatalf("expected includeBuiltins=true, got %v", sent.IncludeBuiltins)
	}
	if sent.IncludeSkills == nil || *sent.IncludeSkills != false {
		t.Fatalf("expected includeSkills=false, got %v", sent.IncludeSkills)
	}
	if sent.IncludeClientCommands != nil {
		t.Fatalf("expected includeClientCommands omitted, got %v", sent.IncludeClientCommands)
	}
}

func TestSession_Commands_Invoke_ForwardsNameAndInput(t *testing.T) {
	var captured json.RawMessage
	session, cleanup := newSessionForCommandsTest(t, func(method string, params json.RawMessage) (json.RawMessage, *jsonrpc2.Error) {
		captured = params
		return json.RawMessage(`{"kind":"agent-prompt","prompt":"Research prompt","displayPrompt":"Research prompt"}`), nil
	})
	defer cleanup()

	input := "WebAssembly"
	result, err := session.Commands().Invoke(t.Context(), "research", &input)
	if err != nil {
		t.Fatalf("Invoke: %v", err)
	}
	agent, ok := result.(*rpc.SlashCommandAgentPromptResult)
	if !ok {
		t.Fatalf("expected agent-prompt result, got %T", result)
	}
	if agent.Prompt != "Research prompt" {
		t.Fatalf("unexpected prompt %q", agent.Prompt)
	}

	var sent struct {
		Name  string  `json:"name"`
		Input *string `json:"input,omitempty"`
	}
	if err := json.Unmarshal(captured, &sent); err != nil {
		t.Fatalf("decode payload: %v", err)
	}
	if sent.Name != "research" {
		t.Fatalf("expected name=research, got %q", sent.Name)
	}
	if sent.Input == nil || *sent.Input != "WebAssembly" {
		t.Fatalf("expected input=WebAssembly, got %v", sent.Input)
	}
}

func TestSession_Commands_Invoke_StripsLeadingSlash(t *testing.T) {
	var captured json.RawMessage
	session, cleanup := newSessionForCommandsTest(t, func(method string, params json.RawMessage) (json.RawMessage, *jsonrpc2.Error) {
		captured = params
		return json.RawMessage(`{"kind":"completed"}`), nil
	})
	defer cleanup()

	if _, err := session.Commands().Invoke(t.Context(), "/compact", nil); err != nil {
		t.Fatalf("Invoke: %v", err)
	}

	var sent struct {
		Name  string  `json:"name"`
		Input *string `json:"input,omitempty"`
	}
	if err := json.Unmarshal(captured, &sent); err != nil {
		t.Fatalf("decode payload: %v", err)
	}
	if sent.Name != "compact" {
		t.Fatalf("expected name=compact after stripping leading slash, got %q", sent.Name)
	}
	if sent.Input != nil {
		t.Fatalf("expected input omitted, got %v", sent.Input)
	}
}

func TestSession_Commands_Enqueue_ForwardsSlashPrefixedCommand(t *testing.T) {
	var captured json.RawMessage
	session, cleanup := newSessionForCommandsTest(t, func(method string, params json.RawMessage) (json.RawMessage, *jsonrpc2.Error) {
		captured = params
		return json.RawMessage(`{"queued":true}`), nil
	})
	defer cleanup()

	result, err := session.Commands().Enqueue(t.Context(), "/compact")
	if err != nil {
		t.Fatalf("Enqueue: %v", err)
	}
	if !result.Queued {
		t.Fatalf("expected queued=true, got %+v", result)
	}

	var sent struct {
		Command string `json:"command"`
	}
	if err := json.Unmarshal(captured, &sent); err != nil {
		t.Fatalf("decode payload: %v", err)
	}
	if sent.Command != "/compact" {
		t.Fatalf("expected command=/compact, got %q", sent.Command)
	}
}

func TestSession_Research_DelegatesToCommandsInvoke(t *testing.T) {
	var capturedMethod string
	var captured json.RawMessage
	session, cleanup := newSessionForCommandsTest(t, func(method string, params json.RawMessage) (json.RawMessage, *jsonrpc2.Error) {
		capturedMethod = method
		captured = params
		return json.RawMessage(`{"kind":"agent-prompt","prompt":"p","displayPrompt":"p"}`), nil
	})
	defer cleanup()

	result, err := session.Research(t.Context(), "Rust async runtimes")
	if err != nil {
		t.Fatalf("Research: %v", err)
	}
	if _, ok := result.(*rpc.SlashCommandAgentPromptResult); !ok {
		t.Fatalf("expected agent-prompt result, got %T", result)
	}
	if capturedMethod != "session.commands.invoke" {
		t.Fatalf("expected method session.commands.invoke, got %q", capturedMethod)
	}

	var sent struct {
		Name  string  `json:"name"`
		Input *string `json:"input,omitempty"`
	}
	if err := json.Unmarshal(captured, &sent); err != nil {
		t.Fatalf("decode payload: %v", err)
	}
	if sent.Name != "research" {
		t.Fatalf("expected name=research, got %q", sent.Name)
	}
	if sent.Input == nil || *sent.Input != "Rust async runtimes" {
		t.Fatalf("expected input=Rust async runtimes, got %v", sent.Input)
	}
}
