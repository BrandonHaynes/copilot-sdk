/*---------------------------------------------------------------------------------------------
 *  Copyright (c) Microsoft Corporation. All rights reserved.
 *--------------------------------------------------------------------------------------------*/

package com.github.copilot.sdk;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;

import com.github.copilot.sdk.generated.rpc.SessionCommandsListResult;
import com.github.copilot.sdk.generated.rpc.SlashCommandInfo;
import com.github.copilot.sdk.generated.rpc.SlashCommandKind;
import com.github.copilot.sdk.json.CommandsListFilters;
import com.github.copilot.sdk.json.EnqueueCommandResult;
import com.github.copilot.sdk.json.SlashCommandInvocationResult;

/**
 * Unit tests for the slash-command surface exposed on
 * {@link CopilotSession#getCommands()} and {@link CopilotSession#research(String)}.
 */
public class SessionCommandsTest {

    @SuppressWarnings("unchecked")
    private CopilotSession newSession(JsonRpcClient rpc) throws Exception {
        var ctor = CopilotSession.class.getDeclaredConstructor(String.class, JsonRpcClient.class, String.class);
        ctor.setAccessible(true);
        when(rpc.invoke(eq("session.destroy"), any(), any()))
                .thenReturn(CompletableFuture.completedFuture(null));
        return ctor.newInstance("sess-1", rpc, null);
    }

    @Test
    void listForwardsSessionIdAndFilters() throws Exception {
        var rpc = mock(JsonRpcClient.class);
        var info = new SlashCommandInfo("research", null, "Run deep research",
                SlashCommandKind.BUILTIN, null, null, null);
        when(rpc.invoke(eq("session.commands.list"), any(), eq(SessionCommandsListResult.class)))
                .thenReturn(CompletableFuture.completedFuture(new SessionCommandsListResult(List.of(info))));

        try (var session = newSession(rpc)) {
            var result = session.getCommands()
                    .list(new CommandsListFilters(true, false, null))
                    .get();

            assertEquals(1, result.size());
            assertEquals("research", result.get(0).name());

            var captor = org.mockito.ArgumentCaptor.forClass(Object.class);
            verify(rpc).invoke(eq("session.commands.list"), captor.capture(), eq(SessionCommandsListResult.class));
            @SuppressWarnings("unchecked")
            Map<String, Object> params = (Map<String, Object>) captor.getValue();
            assertEquals("sess-1", params.get("sessionId"));
            assertEquals(Boolean.TRUE, params.get("includeBuiltins"));
            assertEquals(Boolean.FALSE, params.get("includeSkills"));
            assertFalse(params.containsKey("includeClientCommands"),
                    "null filter flags must be omitted");
        }
    }

    @Test
    void listWithNullFiltersSendsOnlySessionId() throws Exception {
        var rpc = mock(JsonRpcClient.class);
        when(rpc.invoke(eq("session.commands.list"), any(), eq(SessionCommandsListResult.class)))
                .thenReturn(CompletableFuture.completedFuture(new SessionCommandsListResult(List.of())));

        try (var session = newSession(rpc)) {
            session.getCommands().list(null).get();

            var captor = org.mockito.ArgumentCaptor.forClass(Object.class);
            verify(rpc).invoke(eq("session.commands.list"), captor.capture(), eq(SessionCommandsListResult.class));
            @SuppressWarnings("unchecked")
            Map<String, Object> params = (Map<String, Object>) captor.getValue();
            assertEquals(new LinkedHashMap<>(Map.of("sessionId", "sess-1")), params);
        }
    }

    @Test
    void invokeStripsLeadingSlashAndForwardsInput() throws Exception {
        var rpc = mock(JsonRpcClient.class);
        var agentPrompt = new SlashCommandInvocationResult.AgentPrompt(
                "Research: WebAssembly GC", "/research WebAssembly GC", "research");
        when(rpc.invoke(eq("session.commands.invoke"), any(), eq(SlashCommandInvocationResult.class)))
                .thenReturn(CompletableFuture.completedFuture(agentPrompt));

        try (var session = newSession(rpc)) {
            var result = session.getCommands().invoke("/research", "WebAssembly GC").get();

            assertInstanceOf(SlashCommandInvocationResult.AgentPrompt.class, result);
            assertEquals("Research: WebAssembly GC",
                    ((SlashCommandInvocationResult.AgentPrompt) result).prompt());

            var captor = org.mockito.ArgumentCaptor.forClass(Object.class);
            verify(rpc).invoke(eq("session.commands.invoke"), captor.capture(),
                    eq(SlashCommandInvocationResult.class));
            @SuppressWarnings("unchecked")
            Map<String, Object> params = (Map<String, Object>) captor.getValue();
            assertEquals("sess-1", params.get("sessionId"));
            assertEquals("research", params.get("name"));
            assertEquals("WebAssembly GC", params.get("input"));
        }
    }

    @Test
    void invokeOmitsInputWhenNull() throws Exception {
        var rpc = mock(JsonRpcClient.class);
        when(rpc.invoke(eq("session.commands.invoke"), any(), eq(SlashCommandInvocationResult.class)))
                .thenReturn(CompletableFuture.completedFuture(
                        new SlashCommandInvocationResult.Completed("ok")));

        try (var session = newSession(rpc)) {
            session.getCommands().invoke("compact", null).get();

            var captor = org.mockito.ArgumentCaptor.forClass(Object.class);
            verify(rpc).invoke(eq("session.commands.invoke"), captor.capture(),
                    eq(SlashCommandInvocationResult.class));
            @SuppressWarnings("unchecked")
            Map<String, Object> params = (Map<String, Object>) captor.getValue();
            assertEquals("compact", params.get("name"));
            assertFalse(params.containsKey("input"));
        }
    }

    @Test
    void enqueueSendsCommandVerbatim() throws Exception {
        var rpc = mock(JsonRpcClient.class);
        when(rpc.invoke(eq("session.commands.enqueue"), any(), eq(EnqueueCommandResult.class)))
                .thenReturn(CompletableFuture.completedFuture(new EnqueueCommandResult(true)));

        try (var session = newSession(rpc)) {
            var result = session.getCommands().enqueue("/compact").get();
            assertTrue(result.queued());

            var captor = org.mockito.ArgumentCaptor.forClass(Object.class);
            verify(rpc).invoke(eq("session.commands.enqueue"), captor.capture(),
                    eq(EnqueueCommandResult.class));
            @SuppressWarnings("unchecked")
            Map<String, Object> params = (Map<String, Object>) captor.getValue();
            assertEquals("sess-1", params.get("sessionId"));
            assertEquals("/compact", params.get("command"));
        }
    }

    @Test
    void researchDelegatesToInvoke() throws Exception {
        var rpc = mock(JsonRpcClient.class);
        var agentPrompt = new SlashCommandInvocationResult.AgentPrompt("expanded prompt", null, "research");
        when(rpc.invoke(eq("session.commands.invoke"), any(), eq(SlashCommandInvocationResult.class)))
                .thenReturn(CompletableFuture.completedFuture(agentPrompt));

        try (var session = newSession(rpc)) {
            var result = session.research("How does WebAssembly GC work?").get();
            assertEquals("expanded prompt",
                    ((SlashCommandInvocationResult.AgentPrompt) result).prompt());

            var captor = org.mockito.ArgumentCaptor.forClass(Object.class);
            verify(rpc).invoke(eq("session.commands.invoke"), captor.capture(),
                    eq(SlashCommandInvocationResult.class));
            @SuppressWarnings("unchecked")
            Map<String, Object> params = (Map<String, Object>) captor.getValue();
            assertEquals("research", params.get("name"));
            assertEquals("How does WebAssembly GC work?", params.get("input"));
        }
    }
}
