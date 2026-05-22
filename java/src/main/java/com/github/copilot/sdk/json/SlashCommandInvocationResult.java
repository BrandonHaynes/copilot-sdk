/*---------------------------------------------------------------------------------------------
 *  Copyright (c) Microsoft Corporation. All rights reserved.
 *--------------------------------------------------------------------------------------------*/

package com.github.copilot.sdk.json;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import java.util.List;

/**
 * Result of invoking a slash command via {@link SessionCommandsApi#invoke(String, String)}.
 * <p>
 * This is a discriminated union keyed on {@code kind}. Use {@code instanceof}
 * pattern matching to handle each variant:
 *
 * <pre>{@code
 * SlashCommandInvocationResult result = session.getCommands().invoke("research", "WebAssembly").get();
 * switch (result) {
 *     case SlashCommandInvocationResult.AgentPrompt ap -> session.send(ap.prompt());
 *     case SlashCommandInvocationResult.Text t        -> System.out.println(t.text());
 *     case SlashCommandInvocationResult.Completed c   -> {}
 *     case SlashCommandInvocationResult.SelectSubcommand s -> handlePick(s);
 * }
 * }</pre>
 *
 * @since 1.0.0
 */
@JsonTypeInfo(
        use = JsonTypeInfo.Id.NAME,
        include = JsonTypeInfo.As.PROPERTY,
        property = "kind",
        visible = true)
@JsonSubTypes({
        @JsonSubTypes.Type(value = SlashCommandInvocationResult.Text.class, name = "text"),
        @JsonSubTypes.Type(value = SlashCommandInvocationResult.AgentPrompt.class, name = "agent-prompt"),
        @JsonSubTypes.Type(value = SlashCommandInvocationResult.Completed.class, name = "completed"),
        @JsonSubTypes.Type(value = SlashCommandInvocationResult.SelectSubcommand.class, name = "select-subcommand"),
})
@JsonIgnoreProperties(ignoreUnknown = true)
public sealed interface SlashCommandInvocationResult
        permits SlashCommandInvocationResult.Text,
                SlashCommandInvocationResult.AgentPrompt,
                SlashCommandInvocationResult.Completed,
                SlashCommandInvocationResult.SelectSubcommand {

    /** Text output for the client to render. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Text(
            @JsonProperty("text") String text,
            @JsonProperty("markdown") Boolean markdown,
            @JsonProperty("preserveAnsi") Boolean preserveAnsi,
            @JsonProperty("runtimeSettingsChanged") Boolean runtimeSettingsChanged) implements SlashCommandInvocationResult {
    }

    /**
     * Synthesized prompt for the agent. Forward {@link #prompt()} to
     * {@link com.github.copilot.sdk.CopilotSession#send(String)} (or
     * {@link com.github.copilot.sdk.CopilotSession#sendAndWait(String)}) to
     * execute the synthesized turn — this is how {@code /research} returns its
     * expanded research-mode prompt.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    record AgentPrompt(
            @JsonProperty("prompt") String prompt,
            @JsonProperty("displayPrompt") String displayPrompt,
            @JsonProperty("mode") String mode) implements SlashCommandInvocationResult {
    }

    /** The command finished with no further action required. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Completed(
            @JsonProperty("message") String message) implements SlashCommandInvocationResult {
    }

    /**
     * The command requires the caller to pick a subcommand from {@link #options()}
     * and invoke it.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    record SelectSubcommand(
            @JsonProperty("command") String command,
            @JsonProperty("title") String title,
            @JsonProperty("options") List<Option> options) implements SlashCommandInvocationResult {

        /** A single subcommand option. */
        @JsonIgnoreProperties(ignoreUnknown = true)
        public record Option(
                @JsonProperty("name") String name,
                @JsonProperty("description") String description) {
        }
    }
}
