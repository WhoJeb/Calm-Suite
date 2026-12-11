//! Sync with calm-server's Notes endpoints (spec §9).
//!
//! - `settings`  server URL, device id, cursor (in SQLite); token (0600 file)
//! - `client`    the HTTP calls
//! - `round`     one push + pull round, asset uploads
//! - this file   the [`SyncEngine`]: pairing, status, and *when* to sync
//!
//! When: at start, 1.5 s after the last local change (spec: "push after 1.5 s
//! idle"), when the window loses focus (the UI asks), every 5 minutes, on
//! "Sync now", and whenever the server's event stream says `changed`. Rounds
//! run one at a time on a background task; a failed round backs off (2 s …
//! 5 min). Errors never crash the app: they show in the status.
//!
//! The engine reports through two app events (see [`Emitter`]): `sync-status`
//! (a [`SyncStatus`]) and `data-changed` (`{pages, tables}`: what a sync changed,
//! so the UI reloads only what it shows).
//!
//! Pairing uses the same `POST /v1/devices` call and pairing code as Calm
//! Calendar and Calm Time; this Mac registers as "<name> (Calm Notes)".

pub mod client;
pub mod round;
pub mod settings;

use std::path::Path;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Duration;

use serde::Serialize;
use serde_json::{Value, json};
use tokio::sync::{Notify, watch};
use tokio::time::Instant;

pub use client::{Client, SyncError};
pub use round::{Db, RoundReport, run_round};
use settings::TokenStore;

use crate::assets::AssetCache;
use crate::error::{AppError, AppResult};

pub const PERIODIC: Duration = Duration::from_secs(5 * 60);
pub const DEBOUNCE: Duration = Duration::from_millis(1500);
const BACKOFF_MIN: Duration = Duration::from_secs(2);
const BACKOFF_MAX: Duration = Duration::from_secs(5 * 60);
const STREAM_BACKOFF_MAX: Duration = Duration::from_secs(60);
pub const REVOKE_TIMEOUT: Duration = Duration::from_secs(5);

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "lowercase")]
pub enum SyncState {
    Idle,
    Syncing,
    Offline,
    Error,
    Unpaired,
}

/// What the UI shows about sync (the `sync-status` event's payload).
#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct SyncStatus {
    pub state: SyncState,
    pub last_synced_at: Option<String>,
    pub pending_count: i64,
    pub message: Option<String>,
    pub server_url: String,
    pub device_name: Option<String>,
    pub paired: bool,
}

/// Sends an app event (`name`, JSON payload). In the app this is Tauri's
/// `emit`; tests collect the events.
pub type Emitter = Arc<dyn Fn(&str, Value) + Send + Sync>;

pub struct SyncEngine {
    db: Db,
    tokens: TokenStore,
    pub cache: AssetCache,
    emit: Emitter,
    status: Mutex<SyncStatus>,
    wake: Notify,
    due: Mutex<Option<Instant>>,
    forced: AtomicBool,
    config: watch::Sender<u64>,
    generation: AtomicU64,
    started: AtomicBool,
}

fn backoff_after(failures: u32, max: Duration) -> Duration {
    let secs = BACKOFF_MIN.as_secs().saturating_mul(1u64 << failures.min(16).saturating_sub(1));
    Duration::from_secs(secs).min(max)
}

/// Reads Server-Sent Events from a byte stream that arrives in arbitrary chunks.
#[derive(Debug, Default)]
pub struct SseParser {
    buf: String,
    event: String,
    data: String,
}

impl SseParser {
    /// Feed a chunk; returns the complete events `(name, data)` it finished.
    pub fn feed(&mut self, chunk: &str) -> Vec<(String, String)> {
        self.buf.push_str(chunk);
        let mut out = Vec::new();
        while let Some(pos) = self.buf.find('\n') {
            let line: String = self.buf.drain(..=pos).collect();
            let line = line.trim_end_matches(['\n', '\r']);
            if line.is_empty() {
                if !self.event.is_empty() || !self.data.is_empty() {
                    let ev = if self.event.is_empty() { "message".to_string() } else { std::mem::take(&mut self.event) };
                    out.push((ev, std::mem::take(&mut self.data)));
                }
                self.event.clear();
                continue;
            }
            if line.starts_with(':') {
                continue; // a comment, e.g. ": ping"
            }
            let (field, value) = line.split_once(':').map(|(f, v)| (f, v.strip_prefix(' ').unwrap_or(v))).unwrap_or((line, ""));
            match field {
                "event" => self.event = value.to_string(),
                "data" => {
                    if !self.data.is_empty() {
                        self.data.push('\n');
                    }
                    self.data.push_str(value);
                }
                _ => {}
            }
        }
        out
    }
}

impl SyncEngine {
    pub fn new(db: Db, data_dir: &Path, emit: Emitter) -> Arc<SyncEngine> {
        let (config, _) = watch::channel(0);
        let engine = Arc::new(SyncEngine {
            db,
            tokens: TokenStore::new(data_dir),
            cache: AssetCache::new(data_dir),
            emit,
            status: Mutex::new(SyncStatus {
                state: SyncState::Unpaired, last_synced_at: None, pending_count: 0, message: None,
                server_url: settings::DEFAULT_SERVER_URL.into(), device_name: None, paired: false,
            }),
            wake: Notify::new(),
            due: Mutex::new(None),
            forced: AtomicBool::new(false),
            config,
            generation: AtomicU64::new(0),
            started: AtomicBool::new(false),
        });
        let _ = engine.refresh_status(None, None);
        engine
    }

    pub fn is_paired(&self) -> bool {
        self.tokens.read().is_some()
    }

    /// An HTTP client for the paired server, or None when not paired.
    pub fn client(&self) -> AppResult<Option<Client>> {
        let Some(token) = self.tokens.read() else { return Ok(None) };
        let url = round::with_db(&self.db, |c| settings::server_url(c)).map_err(|e| AppError::Internal(e.to_string()))?;
        Ok(Some(Client::new(&url, Some(token))))
    }

    pub fn status(&self) -> SyncStatus {
        self.status.lock().map(|s| s.clone()).unwrap_or_else(|p| p.into_inner().clone())
    }

    /// Re-read the stored parts of the status; optionally set state/message.
    /// Emits `sync-status` when anything changed.
    pub fn refresh_status(&self, state: Option<SyncState>, message: Option<Option<String>>) -> AppResult<SyncStatus> {
        let paired = self.is_paired();
        let (url, name, last, pending) = round::with_db(&self.db, |c| {
            Ok((settings::server_url(c)?, settings::get(c, settings::DEVICE_NAME)?, settings::get(c, settings::LAST_SYNCED_AT)?, crate::mutation::outbox_len(c)?))
        })
        .map_err(|e| AppError::Internal(e.to_string()))?;
        let (changed, now) = {
            let mut s = self.status.lock().unwrap_or_else(|p| p.into_inner());
            let before = s.clone();
            s.server_url = url;
            s.device_name = if paired { name } else { None };
            s.last_synced_at = last;
            s.pending_count = pending;
            s.paired = paired;
            if let Some(st) = state {
                s.state = st;
            }
            if !paired {
                s.state = SyncState::Unpaired;
            } else if s.state == SyncState::Unpaired {
                s.state = SyncState::Idle;
            }
            if let Some(m) = message {
                s.message = m;
            }
            (*s != before, s.clone())
        };
        if changed {
            (self.emit)("sync-status", serde_json::to_value(&now).unwrap_or(Value::Null));
        }
        Ok(now)
    }

    // -- triggers -----------------------------------------------------------

    /// Sync as soon as possible, ignoring any backoff.
    pub fn request_now(&self) {
        self.forced.store(true, Ordering::SeqCst);
        *self.due.lock().unwrap_or_else(|p| p.into_inner()) = Some(Instant::now());
        self.wake.notify_one();
    }

    /// A local write happened: sync 1.5 s after the last one.
    pub fn local_write(&self) {
        {
            let mut due = self.due.lock().unwrap_or_else(|p| p.into_inner());
            let later = Instant::now() + DEBOUNCE;
            let forced_soon = self.forced.load(Ordering::SeqCst) && due.is_some_and(|d| d <= later);
            if !forced_soon {
                *due = Some(later);
            }
        }
        let _ = self.refresh_status(None, None);
        self.wake.notify_one();
    }

    fn config_changed(&self) {
        let g = self.generation.fetch_add(1, Ordering::SeqCst) + 1;
        let _ = self.config.send(g);
        self.wake.notify_one();
    }

    /// Start the scheduler and the event-stream listener (once).
    pub fn start(self: &Arc<Self>) {
        if self.started.swap(true, Ordering::SeqCst) {
            return;
        }
        let me = self.clone();
        tauri::async_runtime::spawn(async move { me.scheduler().await });
        let me = self.clone();
        tauri::async_runtime::spawn(async move { me.listen().await });
        self.request_now();
    }

    async fn scheduler(self: Arc<Self>) {
        let mut last_round = Instant::now();
        let mut failures: u32 = 0;
        let mut retry_at: Option<Instant> = None;
        loop {
            let target = {
                let due = *self.due.lock().unwrap_or_else(|p| p.into_inner());
                let periodic = last_round + PERIODIC;
                let mut t = due.map_or(periodic, |d| d.min(periodic));
                if !self.forced.load(Ordering::SeqCst) {
                    if let Some(r) = retry_at {
                        t = t.max(r);
                    }
                }
                t
            };
            tokio::select! {
                _ = self.wake.notified() => continue,
                _ = tokio::time::sleep_until(target) => {}
            }
            *self.due.lock().unwrap_or_else(|p| p.into_inner()) = None;
            self.forced.store(false, Ordering::SeqCst);
            last_round = Instant::now();
            match self.sync_once().await {
                Ok(_) | Err(SyncError::Unauthorized(_)) => {
                    failures = 0;
                    retry_at = None;
                }
                Err(_) => {
                    failures += 1;
                    let wait = backoff_after(failures, BACKOFF_MAX);
                    retry_at = Some(Instant::now() + wait);
                    *self.due.lock().unwrap_or_else(|p| p.into_inner()) = retry_at;
                }
            }
        }
    }

    /// Run one round now and report it in the status. An unpaired Mac does nothing.
    pub async fn sync_once(&self) -> Result<RoundReport, SyncError> {
        let client = match self.client() {
            Ok(Some(c)) => c,
            Ok(None) => {
                let _ = self.refresh_status(Some(SyncState::Unpaired), Some(None));
                return Ok(RoundReport::default());
            }
            Err(e) => return Err(SyncError::Local(e)),
        };
        let _ = self.refresh_status(Some(SyncState::Syncing), None);
        let result = run_round(&self.db, &client, &self.cache).await;
        match &result {
            Ok(report) => {
                if report.data_changed() {
                    (self.emit)("data-changed", json!({ "pages": report.changed_pages, "tables": report.changed_tables }));
                }
                let msg = (report.rejected > 0).then(|| format!("The server refused {} change(s); see the log.", report.rejected));
                let _ = self.refresh_status(Some(SyncState::Idle), Some(msg));
            }
            Err(SyncError::Unauthorized(m)) => {
                eprintln!("sync: unauthorized: {m}");
                let _ = self.tokens.clear();
                self.config_changed();
                let _ = self.refresh_status(Some(SyncState::Unpaired), Some(Some(format!("{m} Pair this Mac again."))));
            }
            Err(e) if e.is_network() => {
                let _ = self.refresh_status(Some(SyncState::Offline), Some(Some(e.to_string())));
            }
            Err(e) => {
                eprintln!("sync: round failed: {e}");
                let _ = self.refresh_status(Some(SyncState::Error), Some(Some(e.to_string())));
            }
        }
        result
    }

    /// Hold the server's event stream open while paired and sync on every
    /// `changed` nudge. Reconnects with backoff (1 s … 60 s).
    async fn listen(self: Arc<Self>) {
        use futures_util::StreamExt;
        let mut config = self.config.subscribe();
        let mut failures: u32 = 0;
        loop {
            config.borrow_and_update();
            let client = match self.client() {
                Ok(Some(c)) => c,
                _ => {
                    let _ = config.changed().await;
                    continue;
                }
            };
            let connected = tokio::select! {
                r = client.stream() => r,
                _ = config.changed() => continue,
            };
            match connected {
                Ok(resp) => {
                    failures = 0;
                    self.request_now(); // catch up on anything missed while disconnected
                    let mut body = resp.bytes_stream();
                    let mut parser = SseParser::default();
                    loop {
                        tokio::select! {
                            chunk = body.next() => match chunk {
                                Some(Ok(bytes)) => {
                                    for (event, _data) in parser.feed(&String::from_utf8_lossy(&bytes)) {
                                        if event == "changed" {
                                            self.request_now();
                                        }
                                    }
                                }
                                _ => break, // closed or failed: reconnect
                            },
                            _ = config.changed() => break,
                        }
                    }
                }
                Err(SyncError::Unauthorized(_)) => {
                    self.request_now();
                    let _ = config.changed().await;
                    continue;
                }
                Err(_) => failures += 1,
            }
            let wait = backoff_after(failures.max(1), STREAM_BACKOFF_MAX) / 2;
            tokio::select! {
                _ = tokio::time::sleep(wait) => {}
                _ = config.changed() => {}
            }
        }
    }

    // -- pairing ------------------------------------------------------------

    /// Register this Mac with the server using its pairing code, store the
    /// token, and start syncing.
    pub async fn pair(&self, server_url: &str, pairing_code: &str) -> AppResult<SyncStatus> {
        let url = settings::normalize_url(server_url)?;
        let code = pairing_code.trim();
        if code.is_empty() {
            return Err(AppError::Invalid("enter the pairing code from the server".into()));
        }
        if self.is_paired() {
            return Err(AppError::Invalid("unpair this Mac before pairing again".into()));
        }
        let name = settings::device_name();
        let reg = Client::new(&url, None).register(&name, "mac", code).await.map_err(|e| match e {
            SyncError::Forbidden(_) => AppError::Invalid("The server did not accept that pairing code.".into()),
            SyncError::Network(m) => AppError::Invalid(m),
            other => AppError::Internal(other.to_string()),
        })?;
        self.tokens.write(&reg.token)?;
        round::with_db(&self.db, |c| {
            settings::begin_server(c, &url)?;
            settings::set(c, settings::DEVICE_ID, &reg.device_id)?;
            settings::set(c, settings::DEVICE_NAME, &name)
        })
        .map_err(|e| AppError::Internal(e.to_string()))?;
        self.config_changed();
        let status = self.refresh_status(Some(SyncState::Idle), Some(None))?;
        self.request_now();
        Ok(status)
    }

    /// Revoke this Mac on the server (best effort), then forget the token
    /// whatever the answer. Local data, the outbox and the cursor stay.
    pub async fn unpair(&self) -> AppResult<SyncStatus> {
        let message = match self.revoke_on_server().await {
            Ok(()) | Err(SyncError::Unauthorized(_)) => None,
            Err(e) => Some(format!("Unpaired on this Mac; the server couldn't be told ({e}), so revoke it there later (calm-admin revoke-device).")),
        };
        self.tokens.clear()?;
        round::with_db(&self.db, |c| {
            settings::remove(c, settings::DEVICE_ID)?;
            settings::remove(c, settings::DEVICE_NAME)
        })
        .map_err(|e| AppError::Internal(e.to_string()))?;
        self.config_changed();
        self.refresh_status(Some(SyncState::Unpaired), Some(message))
    }

    async fn revoke_on_server(&self) -> Result<(), SyncError> {
        let Some(client) = self.client()? else { return Ok(()) };
        let device_id = round::with_db(&self.db, |c| settings::get(c, settings::DEVICE_ID))?;
        let Some(device_id) = device_id else { return Ok(()) };
        client.revoke(&device_id, REVOKE_TIMEOUT).await
    }

    /// The bytes of an asset: from the cache, else from the server (then cached).
    pub async fn asset_bytes(&self, sha: &str) -> AppResult<Option<Vec<u8>>> {
        if let Some(b) = self.cache.read(sha) {
            return Ok(Some(b));
        }
        let Some(client) = self.client()? else { return Ok(None) };
        match round::fetch_asset(&client, &self.cache, sha).await {
            Ok(b) => Ok(Some(b)),
            Err(e) => {
                eprintln!("assets: couldn't fetch {sha}: {e}");
                Ok(None)
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn backoff_doubles_and_caps() {
        assert_eq!(backoff_after(1, BACKOFF_MAX), Duration::from_secs(2));
        assert_eq!(backoff_after(5, BACKOFF_MAX), Duration::from_secs(32));
        assert_eq!(backoff_after(30, BACKOFF_MAX), BACKOFF_MAX);
    }

    #[test]
    fn sse_events_split_across_chunks() {
        let mut p = SseParser::default();
        assert!(p.feed(": ping\n\nevent: chan").is_empty());
        let got = p.feed("ged\r\ndata: {\"cursor\": 7}\r\n\r\n");
        assert_eq!(got, vec![("changed".to_string(), "{\"cursor\": 7}".to_string())]);
    }
}
