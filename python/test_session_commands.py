"""Unit tests for the session.commands surface and session.research convenience."""

from __future__ import annotations

from unittest.mock import AsyncMock

import pytest

from copilot.generated.rpc import (
    CommandList,
    CommandsInvokeRequest,
    CommandsListRequest,
    EnqueueCommandParams,
    EnqueueCommandResult,
    SlashCommandInfo,
    SlashCommandInvocationResult,
    SlashCommandInvocationResultKind,
    SlashCommandKind,
)
from copilot.session import CopilotSession


def _make_session() -> CopilotSession:
    return CopilotSession("session-1", client=AsyncMock())


class TestSessionCommandsApi:
    @pytest.mark.asyncio
    async def test_list_forwards_filters_and_unwraps_commands(self):
        session = _make_session()
        info = SlashCommandInfo(
            allow_during_agent_execution=False,
            description="Deep research",
            kind=SlashCommandKind.BUILTIN,
            name="research",
        )
        session.rpc.commands.list = AsyncMock(return_value=CommandList(commands=[info]))

        result = await session.commands.list(include_builtins=True, include_skills=False)

        session.rpc.commands.list.assert_awaited_once()
        sent_params = session.rpc.commands.list.await_args.args[0]
        assert isinstance(sent_params, CommandsListRequest)
        assert sent_params.include_builtins is True
        assert sent_params.include_skills is False
        assert sent_params.include_client_commands is None
        assert result == [info]

    @pytest.mark.asyncio
    async def test_invoke_forwards_name_and_input(self):
        session = _make_session()
        rpc_result = SlashCommandInvocationResult(
            kind=SlashCommandInvocationResultKind.AGENT_PROMPT,
            prompt="Research prompt",
        )
        session.rpc.commands.invoke = AsyncMock(return_value=rpc_result)

        result = await session.commands.invoke("research", "WebAssembly")

        session.rpc.commands.invoke.assert_awaited_once()
        sent_params = session.rpc.commands.invoke.await_args.args[0]
        assert isinstance(sent_params, CommandsInvokeRequest)
        assert sent_params.name == "research"
        assert sent_params.input == "WebAssembly"
        assert result is rpc_result

    @pytest.mark.asyncio
    async def test_invoke_strips_leading_slash(self):
        session = _make_session()
        rpc_result = SlashCommandInvocationResult(
            kind=SlashCommandInvocationResultKind.COMPLETED,
        )
        session.rpc.commands.invoke = AsyncMock(return_value=rpc_result)

        await session.commands.invoke("/compact")

        sent_params = session.rpc.commands.invoke.await_args.args[0]
        assert sent_params.name == "compact"
        assert sent_params.input is None

    @pytest.mark.asyncio
    async def test_enqueue_forwards_slash_prefixed_command(self):
        session = _make_session()
        session.rpc.commands.enqueue = AsyncMock(
            return_value=EnqueueCommandResult(queued=True)
        )

        result = await session.commands.enqueue("/compact")

        sent_params = session.rpc.commands.enqueue.await_args.args[0]
        assert isinstance(sent_params, EnqueueCommandParams)
        assert sent_params.command == "/compact"
        assert result.queued is True

    @pytest.mark.asyncio
    async def test_research_delegates_to_commands_invoke(self):
        session = _make_session()
        rpc_result = SlashCommandInvocationResult(
            kind=SlashCommandInvocationResultKind.AGENT_PROMPT,
            prompt="p",
        )
        session.rpc.commands.invoke = AsyncMock(return_value=rpc_result)

        result = await session.research("Rust async runtimes")

        sent_params = session.rpc.commands.invoke.await_args.args[0]
        assert sent_params.name == "research"
        assert sent_params.input == "Rust async runtimes"
        assert result is rpc_result
