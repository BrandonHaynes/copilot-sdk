/*---------------------------------------------------------------------------------------------
 *  Copyright (c) Microsoft Corporation. All rights reserved.
 *--------------------------------------------------------------------------------------------*/

package com.github.copilot.sdk.json;

import com.github.copilot.sdk.generated.rpc.SlashCommandInfo;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Provides discovery and invocation of slash commands available in a session.
 * <p>
 * Covers built-in CLI commands (such as {@code /research}, {@code /compact},
 * {@code /model}), skill-backed commands, and commands registered by SDK
 * clients via {@code CommandDefinition}.
 *
 * <h2>Example Usage</h2>
 *
 * <pre>{@code
 * var commands = session.getCommands().list(CommandsListFilters.defaults()).get();
 * var result = session.getCommands().invoke("research", "WebAssembly").get();
 * if (result instanceof SlashCommandInvocationResult.AgentPrompt ap) {
 * 	session.send(ap.prompt());
 * }
 * }</pre>
 *
 * <p>
 * <b>Experimental.</b> The underlying JSON-RPC surface is marked experimental
 * and may change without a major version bump.
 *
 * @see com.github.copilot.sdk.CopilotSession#getCommands()
 * @since 1.0.0
 */
public interface SessionCommandsApi {

    /**
     * Lists slash commands available in the session.
     *
     * @param filters
     *            optional filters; pass {@link CommandsListFilters#defaults()} to
     *            accept the CLI's defaults
     * @return a future resolving to the list of available commands
     */
    CompletableFuture<List<SlashCommandInfo>> list(CommandsListFilters filters);

    /**
     * Invokes a slash command by name. A leading {@code /} is stripped automatically.
     *
     * @param name
     *            the command name; leading slash is stripped
     * @param input
     *            the raw input string after the command name, or {@code null}
     * @return a future resolving to a {@link SlashCommandInvocationResult}
     */
    CompletableFuture<SlashCommandInvocationResult> invoke(String name, String input);

    /**
     * Enqueues a slash-prefixed command string for FIFO processing. Queued
     * behind any in-flight work; processed immediately when the session is idle.
     *
     * @param command
     *            slash-prefixed command string, e.g. {@code "/compact"} or
     *            {@code "/model gpt-4"}
     * @return a future resolving to a result indicating whether the command was queued
     */
    CompletableFuture<EnqueueCommandResult> enqueue(String command);
}
