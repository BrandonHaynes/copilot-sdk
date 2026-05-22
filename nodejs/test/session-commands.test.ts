/* eslint-disable @typescript-eslint/no-explicit-any */
import { describe, expect, it, vi } from "vitest";
import { CopilotSession } from "../src/session.js";

describe("CopilotSession slash command surface", () => {
    it("session.commands.list forwards options and unwraps commands", async () => {
        const session = new CopilotSession("session-1", {} as any);
        const spy = vi.spyOn(session.rpc.commands, "list").mockResolvedValue({
            commands: [
                {
                    name: "research",
                    description: "Deep research",
                    kind: "builtin",
                    allowDuringAgentExecution: false,
                },
            ],
        } as any);

        const result = await session.commands.list({ includeBuiltins: true });

        expect(spy).toHaveBeenCalledWith({ includeBuiltins: true });
        expect(result).toHaveLength(1);
        expect(result[0].name).toBe("research");
    });

    it("session.commands.list works with no options", async () => {
        const session = new CopilotSession("session-1", {} as any);
        const spy = vi
            .spyOn(session.rpc.commands, "list")
            .mockResolvedValue({ commands: [] } as any);

        await session.commands.list();

        expect(spy).toHaveBeenCalledWith(undefined);
    });

    it("session.commands.invoke forwards name and input", async () => {
        const session = new CopilotSession("session-1", {} as any);
        const spy = vi.spyOn(session.rpc.commands, "invoke").mockResolvedValue({
            kind: "agent-prompt",
            prompt: "Research prompt",
            displayPrompt: "Research display",
        } as any);

        const result = await session.commands.invoke("research", "WebAssembly");

        expect(spy).toHaveBeenCalledWith({ name: "research", input: "WebAssembly" });
        expect(result.kind).toBe("agent-prompt");
    });

    it("session.commands.invoke strips a leading slash from the name", async () => {
        const session = new CopilotSession("session-1", {} as any);
        const spy = vi
            .spyOn(session.rpc.commands, "invoke")
            .mockResolvedValue({ kind: "completed" } as any);

        await session.commands.invoke("/compact");

        expect(spy).toHaveBeenCalledWith({ name: "compact", input: undefined });
    });

    it("session.commands.enqueue forwards the slash-prefixed command string", async () => {
        const session = new CopilotSession("session-1", {} as any);
        const spy = vi
            .spyOn(session.rpc.commands, "enqueue")
            .mockResolvedValue({ queued: true } as any);

        const result = await session.commands.enqueue("/compact");

        expect(spy).toHaveBeenCalledWith({ command: "/compact" });
        expect(result.queued).toBe(true);
    });

    it("session.research delegates to commands.invoke with name 'research'", async () => {
        const session = new CopilotSession("session-1", {} as any);
        const spy = vi.spyOn(session.rpc.commands, "invoke").mockResolvedValue({
            kind: "agent-prompt",
            prompt: "Research prompt",
            displayPrompt: "Research display",
        } as any);

        const result = await session.research("Rust async runtimes");

        expect(spy).toHaveBeenCalledWith({
            name: "research",
            input: "Rust async runtimes",
        });
        expect(result.kind).toBe("agent-prompt");
    });
});
