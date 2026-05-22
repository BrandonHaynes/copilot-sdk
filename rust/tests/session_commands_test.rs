#![allow(clippy::unwrap_used)]
//! Unit tests for `Session::commands()` and `Session::research()`.

use std::sync::Arc;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::time::Duration;

use async_trait::async_trait;
use github_copilot_sdk::Client;
use github_copilot_sdk::handler::{HandlerEvent, HandlerResponse, SessionHandler};
use github_copilot_sdk::types::SessionConfig;
use serde_json::Value;
use tokio::io::{AsyncWrite, AsyncWriteExt, duplex};
use tokio::time::timeout;

const TIMEOUT: Duration = Duration::from_secs(2);

struct NoopHandler;
#[async_trait]
impl SessionHandler for NoopHandler {
    async fn on_event(&self, _event: HandlerEvent) -> HandlerResponse {
        HandlerResponse::Ok
    }
}

async fn write_framed(writer: &mut (impl AsyncWrite + Unpin), body: &[u8]) {
    let header = format!("Content-Length: {}\r\n\r\n", body.len());
    writer.write_all(header.as_bytes()).await.unwrap();
    writer.write_all(body).await.unwrap();
    writer.flush().await.unwrap();
}

async fn read_framed(reader: &mut (impl tokio::io::AsyncRead + Unpin)) -> Value {
    let mut header = String::new();
    loop {
        let mut byte = [0u8; 1];
        tokio::io::AsyncReadExt::read_exact(reader, &mut byte)
            .await
            .unwrap();
        header.push(byte[0] as char);
        if header.ends_with("\r\n\r\n") {
            break;
        }
    }
    let length: usize = header
        .trim()
        .strip_prefix("Content-Length: ")
        .unwrap()
        .parse()
        .unwrap();
    let mut buf = vec![0u8; length];
    tokio::io::AsyncReadExt::read_exact(reader, &mut buf)
        .await
        .unwrap();
    serde_json::from_slice(&buf).unwrap()
}

fn make_client() -> (Client, tokio::io::DuplexStream, tokio::io::DuplexStream) {
    let (client_write, server_read) = duplex(8192);
    let (server_write, client_read) = duplex(8192);
    let client = Client::from_streams(client_read, client_write, std::env::temp_dir()).unwrap();
    (client, server_read, server_write)
}

struct FakeServer {
    read: tokio::io::DuplexStream,
    write: tokio::io::DuplexStream,
}

impl FakeServer {
    async fn read_request(&mut self) -> Value {
        read_framed(&mut self.read).await
    }

    async fn respond(&mut self, request: &Value, result: Value) {
        let id = request["id"].as_u64().unwrap();
        let response = serde_json::json!({ "jsonrpc": "2.0", "id": id, "result": result });
        write_framed(&mut self.write, &serde_json::to_vec(&response).unwrap()).await;
    }
}

fn rand_id() -> u64 {
    static COUNTER: AtomicUsize = AtomicUsize::new(0);
    COUNTER.fetch_add(1, Ordering::Relaxed) as u64
}

async fn create_session_pair() -> (github_copilot_sdk::session::Session, FakeServer) {
    let (client, server_read, server_write) = make_client();
    let mut server = FakeServer {
        read: server_read,
        write: server_write,
    };

    let create_handle = tokio::spawn({
        let client = client.clone();
        async move {
            client
                .create_session(
                    SessionConfig::default().with_handler(Arc::new(NoopHandler) as Arc<dyn SessionHandler>),
                )
                .await
                .unwrap()
        }
    });

    let create_req = server.read_request().await;
    assert_eq!(create_req["method"], "session.create");
    let sid = create_req["params"]["sessionId"].as_str().unwrap().to_string();
    server
        .respond(
            &create_req,
            serde_json::json!({
                "sessionId": sid,
                "workspacePath": "/tmp/workspace",
            }),
        )
        .await;

    let session = timeout(TIMEOUT, create_handle).await.unwrap().unwrap();
    (session, server)
}

#[tokio::test]
async fn commands_list_with_filters_forwards_params_and_unwraps() {
    let (session, mut server) = create_session_pair().await;

    let server_task = tokio::spawn(async move {
        let req = timeout(TIMEOUT, server.read_request()).await.unwrap();
        assert_eq!(req["method"], "session.commands.list");
        assert_eq!(req["params"]["includeBuiltins"], Value::Bool(true));
        assert_eq!(req["params"]["includeSkills"], Value::Bool(false));
        assert!(req["params"].get("includeClientCommands").is_none());
        server
            .respond(
                &req,
                serde_json::json!({
                    "commands": [{
                        "name": "research",
                        "description": "Deep research",
                        "kind": "builtin",
                        "allowDuringAgentExecution": false,
                    }]
                }),
            )
            .await;
        server
    });

    let cmds = session
        .commands()
        .list(Some(
            github_copilot_sdk::generated::api_types::CommandsListRequest {
                include_builtins: Some(true),
                include_skills: Some(false),
                include_client_commands: None,
            },
        ))
        .await
        .unwrap();
    assert_eq!(cmds.len(), 1);
    assert_eq!(cmds[0].name, "research");

    let _ = server_task.await;
    // make rand_id() referenced
    let _ = rand_id();
}

#[tokio::test]
async fn commands_invoke_forwards_name_and_input() {
    let (session, mut server) = create_session_pair().await;

    let server_task = tokio::spawn(async move {
        let req = timeout(TIMEOUT, server.read_request()).await.unwrap();
        assert_eq!(req["method"], "session.commands.invoke");
        assert_eq!(req["params"]["name"], Value::String("research".into()));
        assert_eq!(req["params"]["input"], Value::String("WebAssembly".into()));
        server
            .respond(
                &req,
                serde_json::json!({
                    "kind": "agent-prompt",
                    "prompt": "Research prompt",
                    "displayPrompt": "Research prompt",
                }),
            )
            .await;
    });

    let result = session
        .commands()
        .invoke("research", Some("WebAssembly"))
        .await
        .unwrap();
    matches!(
        result,
        github_copilot_sdk::generated::api_types::SlashCommandInvocationResult::AgentPrompt(_),
    )
    .then_some(())
    .expect("expected AgentPrompt variant");

    let _ = server_task.await;
}

#[tokio::test]
async fn commands_invoke_strips_leading_slash() {
    let (session, mut server) = create_session_pair().await;

    let server_task = tokio::spawn(async move {
        let req = timeout(TIMEOUT, server.read_request()).await.unwrap();
        assert_eq!(req["params"]["name"], Value::String("compact".into()));
        assert!(req["params"].get("input").is_none());
        server
            .respond(&req, serde_json::json!({ "kind": "completed" }))
            .await;
    });

    session
        .commands()
        .invoke("/compact", None)
        .await
        .unwrap();

    let _ = server_task.await;
}

#[tokio::test]
async fn commands_enqueue_forwards_slash_prefixed_command() {
    let (session, mut server) = create_session_pair().await;

    let server_task = tokio::spawn(async move {
        let req = timeout(TIMEOUT, server.read_request()).await.unwrap();
        assert_eq!(req["method"], "session.commands.enqueue");
        assert_eq!(req["params"]["command"], Value::String("/compact".into()));
        server
            .respond(&req, serde_json::json!({ "queued": true }))
            .await;
    });

    let result = session.commands().enqueue("/compact").await.unwrap();
    assert!(result.queued);

    let _ = server_task.await;
}

#[tokio::test]
async fn research_delegates_to_commands_invoke() {
    let (session, mut server) = create_session_pair().await;

    let server_task = tokio::spawn(async move {
        let req = timeout(TIMEOUT, server.read_request()).await.unwrap();
        assert_eq!(req["method"], "session.commands.invoke");
        assert_eq!(req["params"]["name"], Value::String("research".into()));
        assert_eq!(
            req["params"]["input"],
            Value::String("Rust async runtimes".into())
        );
        server
            .respond(
                &req,
                serde_json::json!({
                    "kind": "agent-prompt",
                    "prompt": "p",
                    "displayPrompt": "p",
                }),
            )
            .await;
    });

    let _ = session.research("Rust async runtimes").await.unwrap();

    let _ = server_task.await;
}
