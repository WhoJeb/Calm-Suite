//! HTTP calls to calm-server (protocol v1). No database access here.

use std::time::Duration;

use serde::Deserialize;
use serde_json::{Value, json};

use crate::error::AppError;

/// Why a sync step failed. Decides what the engine does next.
#[derive(Debug, thiserror::Error)]
pub enum SyncError {
    /// Could not reach the server (or it timed out): try again later.
    #[error("{0}")]
    Network(String),
    /// The token is unknown or revoked: this Mac must be paired again.
    #[error("{0}")]
    Unauthorized(String),
    /// Wrong pairing code.
    #[error("{0}")]
    Forbidden(String),
    /// The server answered with an error (`{"error": {"kind", "message"}}`).
    #[error("server error ({status}, {kind}): {message}")]
    Server { status: u16, kind: String, message: String },
    /// The server's answer did not follow the protocol.
    #[error("unexpected answer from the server: {0}")]
    Protocol(String),
    /// Reading or writing the local database failed.
    #[error("{0}")]
    Local(#[from] AppError),
}

impl SyncError {
    pub fn is_network(&self) -> bool {
        matches!(self, SyncError::Network(_))
    }
}

#[derive(Debug, Clone, Deserialize)]
pub struct Registered {
    pub device_id: String,
    pub token: String,
}

#[derive(Debug, Clone, Deserialize)]
pub struct PushResult {
    pub mutation_id: String,
    pub status: String,
    #[serde(default)]
    pub row: Option<Value>,
    #[serde(default)]
    pub error: Option<Value>,
}

#[derive(Debug, Clone, Deserialize)]
pub struct Change {
    pub entity: String,
    pub row: Value,
}

#[derive(Debug, Clone, Deserialize)]
pub struct PullPage {
    pub changes: Vec<Change>,
    pub cursor: Value,
    #[serde(default)]
    pub has_more: bool,
}

impl PullPage {
    /// The cursor as a string (servers may send a number).
    pub fn cursor_string(&self) -> String {
        match &self.cursor {
            Value::String(s) => s.clone(),
            Value::Null => "0".into(),
            other => other.to_string(),
        }
    }
}

#[derive(Debug, Clone)]
pub struct Client {
    http: reqwest::Client,
    base: String,
    token: Option<String>,
}

const REQUEST_TIMEOUT: Duration = Duration::from_secs(30);

impl Client {
    pub fn new(base: &str, token: Option<String>) -> Client {
        let http = reqwest::Client::builder()
            .connect_timeout(Duration::from_secs(5))
            .user_agent(concat!("CalmCalendar-Mac/", env!("CARGO_PKG_VERSION")))
            .build()
            .unwrap_or_default();
        Client { http, base: base.trim_end_matches('/').to_string(), token }
    }

    pub fn base(&self) -> &str {
        &self.base
    }

    fn url(&self, path: &str) -> String {
        format!("{}{path}", self.base)
    }

    fn authed(&self, rb: reqwest::RequestBuilder) -> reqwest::RequestBuilder {
        match &self.token {
            Some(t) => rb.bearer_auth(t),
            None => rb,
        }
    }

    fn network(&self, e: reqwest::Error) -> SyncError {
        let why = if e.is_timeout() { "timed out".to_string() } else if e.is_connect() { "could not connect".to_string() } else { e.to_string() };
        SyncError::Network(format!("Can't reach {} ({why})", self.base))
    }

    /// Turn a non-2xx response into an error.
    async fn check(&self, resp: reqwest::Response) -> Result<reqwest::Response, SyncError> {
        let status = resp.status();
        if status.is_success() {
            return Ok(resp);
        }
        let body: Value = resp.json().await.unwrap_or(Value::Null);
        let kind = body.pointer("/error/kind").and_then(Value::as_str).unwrap_or("server").to_string();
        let message = body.pointer("/error/message").and_then(Value::as_str).unwrap_or("").to_string();
        Err(match status.as_u16() {
            401 => SyncError::Unauthorized(if message.is_empty() { "This Mac is no longer paired with the server.".into() } else { message }),
            403 => SyncError::Forbidden(if message.is_empty() { "The server refused the pairing code.".into() } else { message }),
            502..=504 => SyncError::Network(format!("{} is not answering (HTTP {})", self.base, status.as_u16())),
            s => SyncError::Server { status: s, kind, message },
        })
    }

    async fn json<T: serde::de::DeserializeOwned>(&self, resp: reqwest::Response) -> Result<T, SyncError> {
        let resp = self.check(resp).await?;
        let bytes = resp.bytes().await.map_err(|e| self.network(e))?;
        serde_json::from_slice(&bytes).map_err(|e| SyncError::Protocol(e.to_string()))
    }

    pub async fn health(&self) -> Result<Value, SyncError> {
        let resp = self.http.get(self.url("/v1/health")).timeout(REQUEST_TIMEOUT).send().await.map_err(|e| self.network(e))?;
        self.json(resp).await
    }

    /// `POST /v1/devices`: register this Mac with the server's pairing code.
    pub async fn register(&self, name: &str, platform: &str, pairing_code: &str) -> Result<Registered, SyncError> {
        let body = json!({ "name": name, "platform": platform, "pairing_code": pairing_code });
        let resp = self.http.post(self.url("/v1/devices")).json(&body).timeout(REQUEST_TIMEOUT).send().await.map_err(|e| self.network(e))?;
        self.json(resp).await
    }

    /// `POST /v1/devices/{device_id}/revoke`: tell the server to stop
    /// accepting this device's token (a device may revoke itself). Gives up
    /// after `timeout`, so unpairing never hangs on an unreachable server.
    pub async fn revoke(&self, device_id: &str, timeout: Duration) -> Result<(), SyncError> {
        let path = format!("/v1/devices/{device_id}/revoke");
        let resp = self.authed(self.http.post(self.url(&path)))
            .timeout(timeout)
            .send()
            .await
            .map_err(|e| self.network(e))?;
        self.check(resp).await.map(|_| ())
    }

    /// `POST /v1/sync/push`.
    pub async fn push(&self, mutations: &[Value]) -> Result<Vec<PushResult>, SyncError> {
        #[derive(Deserialize)]
        struct Resp {
            results: Vec<PushResult>,
        }
        let resp = self.authed(self.http.post(self.url("/v1/sync/push")))
            .json(&json!({ "mutations": mutations }))
            .timeout(REQUEST_TIMEOUT)
            .send()
            .await
            .map_err(|e| self.network(e))?;
        Ok(self.json::<Resp>(resp).await?.results)
    }

    /// `GET /v1/sync/pull`.
    pub async fn pull(&self, since: &str, limit: usize) -> Result<PullPage, SyncError> {
        let resp = self.authed(self.http.get(self.url("/v1/sync/pull")))
            .query(&[("since", since), ("limit", &limit.to_string())])
            .timeout(REQUEST_TIMEOUT)
            .send()
            .await
            .map_err(|e| self.network(e))?;
        self.json(resp).await
    }

    /// `GET /v1/sync/stream` (Server-Sent Events). The response body streams
    /// for as long as the connection lives.
    pub async fn stream(&self) -> Result<reqwest::Response, SyncError> {
        let resp = self.authed(self.http.get(self.url("/v1/sync/stream")))
            .header("Accept", "text/event-stream")
            .send()
            .await
            .map_err(|e| self.network(e))?;
        self.check(resp).await
    }
}
