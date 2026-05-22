# Slash Commands

> **Status:** Experimental. The underlying JSON-RPC surface is marked `@experimental` and may change without a major version bump.

The Copilot CLI exposes a catalog of **slash commands** — short, parameterized verbs that drive built-in capabilities (deep research, conversation compaction, model switching, ...), surface enabled skills, and host commands registered by SDK clients. This page covers how to discover and invoke those commands from your SDK application.

The headline use case is **`/research`**, which drives the CLI's deep-research workflow. Invoking it does *not* itself run an agent turn; it returns a synthesized agent prompt that the SDK forwards to `send()` to execute the research turn.

## Quick start: invoke `/research`

Each SDK exposes a convenience method `session.research(query)` that wraps `commands.invoke("research", query)` and returns the raw invocation result. Forward the returned `prompt` to `send()` (or `sendAndWait()`) to execute the synthesized research turn.

### TypeScript / Node.js

```ts
const result = await session.research("How does WebAssembly garbage collection work?");
if (result.kind === "agent-prompt") {
  await session.send(result.prompt);
}
```

### Python

```python
result = await session.research("How does WebAssembly garbage collection work?")
if result.kind == "agent-prompt":
    await session.send(result.prompt)
```

### Go

```go
result, err := session.Research(ctx, "How does WebAssembly garbage collection work?")
if err != nil { /* ... */ }
if ap, ok := result.AsAgentPrompt(); ok {
    _, _ = session.Send(ctx, copilot.MessageOptions{Prompt: ap.Prompt})
}
```

### .NET

```csharp
var result = await session.ResearchAsync("How does WebAssembly garbage collection work?");
if (result is SlashCommandInvocationResult.AgentPrompt ap)
{
    await session.SendAsync(ap.Prompt);
}
```

### Rust

```rust
let result = session.research("How does WebAssembly garbage collection work?").await?;
if let SlashCommandInvocationResult::AgentPrompt { prompt, .. } = result {
    session.send(MessageOptions::new(prompt)).await?;
}
```

### Java

```java
var result = session.research("How does WebAssembly garbage collection work?").get();
if (result instanceof SlashCommandInvocationResult.AgentPrompt ap) {
    session.send(ap.prompt());
}
```

## The `commands` API

`session.research()` is a thin shorthand. The general surface lives under `session.commands` (`session.getCommands()` in Java) and exposes three operations.

### `list(filters?)` — discover available commands

Returns every slash command available in the session, including built-ins, enabled skills, and commands registered by the SDK client. Filter flags are optional; omit them to accept the CLI's defaults.

```ts
const commands = await session.commands.list({ includeSkills: false });
for (const cmd of commands) {
  console.log(`/${cmd.name} (${cmd.kind}) — ${cmd.description}`);
}
```

Each entry carries:

* `name` — canonical command name without a leading `/`
* `aliases` — alternative names
* `description` — human-readable summary
* `kind` — `"builtin"`, `"skill"`, or `"client"`
* `input` — optional input hint
* `allowDuringAgentExecution` — whether it may run mid-turn
* `experimental` — whether the command itself is experimental

### `invoke(name, input?)` — execute a command

Invokes a command by name (leading `/` is stripped). Returns a discriminated union keyed on `kind`:

| `kind` | Meaning | Typical action |
|---|---|---|
| `text` | Display this text to the user. | Render `text`; honor `markdown`/`preserveAnsi`. |
| `agent-prompt` | Synthesized prompt for the agent. | Forward `prompt` to `send()` / `sendAndWait()`. |
| `completed` | Command finished, nothing further required. | Optionally show `message`. |
| `select-subcommand` | Caller must pick a subcommand. | Prompt the user and re-invoke. |

```ts
const result = await session.commands.invoke("compact");
// result.kind === "completed" — the CLI compacted the conversation in place
```

### `enqueue(command)` — queue a command for later

Queues a slash-prefixed command string behind any in-flight work. The command runs when the session next becomes idle. Returns `{ queued: true }` on success.

```ts
await session.commands.enqueue("/compact");
```

Use `enqueue` when you want fire-and-forget command scheduling; use `invoke` when you need the result.

## When to reach for slash commands

* **`/research`** — when you want the CLI's deep-research expansion instead of writing your own retrieval orchestration.
* **`/compact`** — to summarize a long-running conversation in place without ending the session.
* **`/model`** — to switch the underlying model mid-session.
* **Skills** — any skill the user has enabled is invokable by name.
* **Client commands** — commands you registered via the [command-registration API](./custom-agents.md) are also discoverable here.

## Advanced: raw RPC

`commands.list / invoke / enqueue` covers the common case. The full JSON-RPC surface (`session.commands.execute`, `session.commands.respondToQueuedCommand`, ...) remains available on each SDK's lower-level `rpc.commands` namespace for callers that need it. Those endpoints are not part of the curated session surface and may change without notice.

## See also

* [The Agent Loop](./agent-loop.md) — how `send()` drives a turn after `/research` returns its prompt.
* [Custom Agents](./custom-agents.md) — registering client-side commands that show up in `list()`.
