/*---------------------------------------------------------------------------------------------
 *  Copyright (c) Microsoft Corporation. All rights reserved.
 *--------------------------------------------------------------------------------------------*/

#if NET8_0_OR_GREATER
using System.Diagnostics.CodeAnalysis;
using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Text.Json;
using GitHub.Copilot.Rpc;
using Xunit;

namespace GitHub.Copilot.Test.Unit;

#pragma warning disable GHCP001 // Use of experimental API surface under test.

public sealed class SessionCommandsTests
{
    [Fact]
    public async Task Commands_List_ForwardsFiltersAndUnwrapsCommands()
    {
        await using var server = await FakeCommandsServer.StartAsync();
        await using var client = new CopilotClient(new CopilotClientOptions { Connection = RuntimeConnection.ForUri(server.Url) });
        var session = await client.CreateSessionAsync(new SessionConfig { OnPermissionRequest = PermissionHandler.ApproveAll });

        server.OnCommandsList = _ => @"{""commands"":[{""name"":""research"",""description"":""Deep research"",""kind"":""builtin"",""allowDuringAgentExecution"":false}]}";

        var commands = await session.Commands.ListAsync(new CommandsListRequest
        {
            IncludeBuiltins = true,
            IncludeSkills = false
        });

        Assert.Single(commands);
        Assert.Equal("research", commands[0].Name);

        Assert.NotNull(server.LastCommandsListParams);
        var p = server.LastCommandsListParams!.Value;
        Assert.True(p.TryGetProperty("includeBuiltins", out var ib) && ib.GetBoolean());
        Assert.True(p.TryGetProperty("includeSkills", out var iSk) && !iSk.GetBoolean());
        Assert.False(p.TryGetProperty("includeClientCommands", out _));
        Assert.Equal(session.SessionId, p.GetProperty("sessionId").GetString());
    }

    [Fact]
    public async Task Commands_Invoke_ForwardsNameAndInput()
    {
        await using var server = await FakeCommandsServer.StartAsync();
        await using var client = new CopilotClient(new CopilotClientOptions { Connection = RuntimeConnection.ForUri(server.Url) });
        var session = await client.CreateSessionAsync(new SessionConfig { OnPermissionRequest = PermissionHandler.ApproveAll });

        server.OnCommandsInvoke = _ => @"{""kind"":""agent-prompt"",""prompt"":""Research prompt"",""displayPrompt"":""Research prompt""}";

        var result = await session.Commands.InvokeAsync("research", "WebAssembly");

        var agent = Assert.IsType<SlashCommandInvocationResultAgentPrompt>(result);
        Assert.Equal("Research prompt", agent.Prompt);

        Assert.NotNull(server.LastCommandsInvokeParams);
        var p = server.LastCommandsInvokeParams!.Value;
        Assert.Equal("research", p.GetProperty("name").GetString());
        Assert.Equal("WebAssembly", p.GetProperty("input").GetString());
    }

    [Fact]
    public async Task Commands_Invoke_StripsLeadingSlash()
    {
        await using var server = await FakeCommandsServer.StartAsync();
        await using var client = new CopilotClient(new CopilotClientOptions { Connection = RuntimeConnection.ForUri(server.Url) });
        var session = await client.CreateSessionAsync(new SessionConfig { OnPermissionRequest = PermissionHandler.ApproveAll });

        server.OnCommandsInvoke = _ => @"{""kind"":""completed""}";

        await session.Commands.InvokeAsync("/compact");

        Assert.NotNull(server.LastCommandsInvokeParams);
        var p = server.LastCommandsInvokeParams!.Value;
        Assert.Equal("compact", p.GetProperty("name").GetString());
        Assert.False(p.TryGetProperty("input", out _));
    }

    [Fact]
    public async Task Commands_Enqueue_ForwardsSlashPrefixedCommand()
    {
        await using var server = await FakeCommandsServer.StartAsync();
        await using var client = new CopilotClient(new CopilotClientOptions { Connection = RuntimeConnection.ForUri(server.Url) });
        var session = await client.CreateSessionAsync(new SessionConfig { OnPermissionRequest = PermissionHandler.ApproveAll });

        server.OnCommandsEnqueue = _ => @"{""queued"":true}";

        var result = await session.Commands.EnqueueAsync("/compact");

        Assert.True(result.Queued);
        Assert.NotNull(server.LastCommandsEnqueueParams);
        var p = server.LastCommandsEnqueueParams!.Value;
        Assert.Equal("/compact", p.GetProperty("command").GetString());
    }

    [Fact]
    public async Task ResearchAsync_DelegatesToCommandsInvoke()
    {
        await using var server = await FakeCommandsServer.StartAsync();
        await using var client = new CopilotClient(new CopilotClientOptions { Connection = RuntimeConnection.ForUri(server.Url) });
        var session = await client.CreateSessionAsync(new SessionConfig { OnPermissionRequest = PermissionHandler.ApproveAll });

        server.OnCommandsInvoke = _ => @"{""kind"":""agent-prompt"",""prompt"":""p"",""displayPrompt"":""p""}";

        var result = await session.ResearchAsync("Rust async runtimes");

        Assert.IsType<SlashCommandInvocationResultAgentPrompt>(result);
        Assert.NotNull(server.LastCommandsInvokeParams);
        var p = server.LastCommandsInvokeParams!.Value;
        Assert.Equal("research", p.GetProperty("name").GetString());
        Assert.Equal("Rust async runtimes", p.GetProperty("input").GetString());
    }

    /// <summary>
    /// Minimal in-process JSON-RPC server tailored to the slash-command surface. Exposes
    /// configurable result hooks and captures the last params object seen for each method
    /// so tests can assert what the SDK sent.
    /// </summary>
    private sealed class FakeCommandsServer : IAsyncDisposable
    {
        private readonly TcpListener _listener;
        private readonly CancellationTokenSource _cts = new();
        private readonly SemaphoreSlim _writeLock = new(1, 1);
        private readonly Task _serverTask;
        private string? _lastSessionId;

        public Func<JsonElement, string>? OnCommandsList { get; set; }
        public Func<JsonElement, string>? OnCommandsInvoke { get; set; }
        public Func<JsonElement, string>? OnCommandsEnqueue { get; set; }

        public JsonElement? LastCommandsListParams { get; private set; }
        public JsonElement? LastCommandsInvokeParams { get; private set; }
        public JsonElement? LastCommandsEnqueueParams { get; private set; }

        private FakeCommandsServer(TcpListener listener)
        {
            _listener = listener;
            _serverTask = RunAsync();
        }

        public string Url
        {
            get
            {
                var endpoint = (IPEndPoint)_listener.LocalEndpoint;
                return $"http://127.0.0.1:{endpoint.Port}";
            }
        }

        public static Task<FakeCommandsServer> StartAsync()
        {
            var listener = new TcpListener(IPAddress.Loopback, 0);
            listener.Start();
            return Task.FromResult(new FakeCommandsServer(listener));
        }

        public async ValueTask DisposeAsync()
        {
            _cts.Cancel();
            _listener.Stop();
            try { await _serverTask; }
            catch (Exception ex) when (ex is OperationCanceledException or ObjectDisposedException or IOException or SocketException) { }
            _cts.Dispose();
            _writeLock.Dispose();
        }

        private async Task RunAsync()
        {
            using var tcpClient = await _listener.AcceptTcpClientAsync(_cts.Token);
            using var stream = tcpClient.GetStream();

            while (!_cts.Token.IsCancellationRequested)
            {
                using var request = await ReadMessageAsync(stream, _cts.Token);
                if (request is null) return;
                await HandleRequestAsync(stream, request.RootElement, _cts.Token);
            }
        }

        private async Task HandleRequestAsync(Stream stream, JsonElement request, CancellationToken cancellationToken)
        {
            if (!request.TryGetProperty("id", out var idElement)) return;

            var id = idElement.Clone();
            var method = request.GetProperty("method").GetString();
            var hasParams = request.TryGetProperty("params", out var paramsElement);
            paramsElement = hasParams ? paramsElement.Clone() : default;

            string? rawResult = null;
            object? result = null;

            switch (method)
            {
                case "connect":
                    result = new Dictionary<string, object?>
                    {
                        ["ok"] = true,
                        ["protocolVersion"] = 3,
                        ["version"] = "test"
                    };
                    break;
                case "session.create":
                case "session.resume":
                    _lastSessionId = paramsElement.GetProperty("sessionId").GetString();
                    result = new Dictionary<string, object?>
                    {
                        ["sessionId"] = _lastSessionId,
                        ["workspacePath"] = null,
                        ["capabilities"] = null
                    };
                    break;
                case "session.commands.list":
                    LastCommandsListParams = paramsElement;
                    rawResult = (OnCommandsList ?? (_ => @"{""commands"":[]}"))(paramsElement);
                    break;
                case "session.commands.invoke":
                    LastCommandsInvokeParams = paramsElement;
                    rawResult = (OnCommandsInvoke ?? (_ => @"{""kind"":""completed""}"))(paramsElement);
                    break;
                case "session.commands.enqueue":
                    LastCommandsEnqueueParams = paramsElement;
                    rawResult = (OnCommandsEnqueue ?? (_ => @"{""queued"":true}"))(paramsElement);
                    break;
                case "session.destroy":
                    result = new Dictionary<string, object?>();
                    break;
                default:
                    throw new InvalidOperationException($"Unexpected RPC method '{method}'.");
            }

            await WriteResponseAsync(stream, id, rawResult, result, cancellationToken);
        }

        private async Task WriteResponseAsync(Stream stream, JsonElement id, string? rawResult, object? result, CancellationToken cancellationToken)
        {
            using var bodyStream = new MemoryStream();
            using (var writer = new Utf8JsonWriter(bodyStream))
            {
                writer.WriteStartObject();
                writer.WriteString("jsonrpc", "2.0");
                writer.WritePropertyName("id");
                id.WriteTo(writer);
                writer.WritePropertyName("result");
                if (rawResult is not null)
                {
                    using var resultDoc = JsonDocument.Parse(rawResult);
                    resultDoc.RootElement.WriteTo(writer);
                }
                else
                {
                    WriteJsonValue(writer, result);
                }
                writer.WriteEndObject();
            }
            var body = bodyStream.ToArray();
            var header = Encoding.ASCII.GetBytes($"Content-Length: {body.Length}\r\n\r\n");

            await _writeLock.WaitAsync(cancellationToken);
            try
            {
                await stream.WriteAsync(header, cancellationToken);
                await stream.WriteAsync(body, cancellationToken);
                await stream.FlushAsync(cancellationToken);
            }
            finally
            {
                _writeLock.Release();
            }
        }

        private static void WriteJsonValue(Utf8JsonWriter writer, object? value)
        {
            switch (value)
            {
                case null:
                    writer.WriteNullValue(); break;
                case string s:
                    writer.WriteStringValue(s); break;
                case bool b:
                    writer.WriteBooleanValue(b); break;
                case int i:
                    writer.WriteNumberValue(i); break;
                case long l:
                    writer.WriteNumberValue(l); break;
                case JsonElement je:
                    je.WriteTo(writer); break;
                case Dictionary<string, object?> dict:
                    writer.WriteStartObject();
                    foreach (var (k, v) in dict)
                    {
                        writer.WritePropertyName(k);
                        WriteJsonValue(writer, v);
                    }
                    writer.WriteEndObject(); break;
                default:
                    throw new InvalidOperationException($"Unexpected JSON value type '{value.GetType().Name}'.");
            }
        }

        private static async Task<JsonDocument?> ReadMessageAsync(Stream stream, CancellationToken cancellationToken)
        {
            var headerBytes = new List<byte>();
            while (true)
            {
                var buffer = new byte[1];
                var n = await stream.ReadAsync(buffer, cancellationToken);
                if (n == 0) return null;
                headerBytes.Add(buffer[0]);
                var c = headerBytes.Count;
                if (c >= 4 && headerBytes[c - 4] == '\r' && headerBytes[c - 3] == '\n' && headerBytes[c - 2] == '\r' && headerBytes[c - 1] == '\n') break;
            }

            var header = Encoding.ASCII.GetString([.. headerBytes]);
            var contentLength = header
                .Split(["\r\n"], StringSplitOptions.RemoveEmptyEntries)
                .Select(line => line.Split(':', 2))
                .Where(parts => parts.Length == 2 && parts[0].Equals("Content-Length", StringComparison.OrdinalIgnoreCase))
                .Select(parts => int.Parse(parts[1].Trim(), System.Globalization.CultureInfo.InvariantCulture))
                .Single();

            var body = new byte[contentLength];
            var offset = 0;
            while (offset < body.Length)
            {
                var read = await stream.ReadAsync(body.AsMemory(offset, body.Length - offset), cancellationToken);
                if (read == 0) return null;
                offset += read;
            }
            return JsonDocument.Parse(body);
        }
    }
}

#pragma warning restore GHCP001

#endif
