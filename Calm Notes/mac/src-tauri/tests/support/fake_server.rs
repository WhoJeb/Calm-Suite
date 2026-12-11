//! A tiny in-memory stand-in for calm-server's Notes sync (spec §9), for tests.
//!
//! It keeps rows generically (fields, version, per-field version and device,
//! tombstones, change sequence) and implements just enough of the real rules
//! to exercise the client: field-level `merged`, `duplicate`, edit-beats-delete
//! `restored` (pages/placements/blocks), `ignored_deleted` (other tables), a
//! page delete cascading to its blocks (returned in `extra_rows`), forced
//! statuses, paging, asset PUT/GET, pairing and revoking. The real server's
//! behaviour is checked by the end-to-end test (`tests/e2e_server.rs`).

#![allow(dead_code)]

use std::collections::HashMap;
use std::sync::{Arc, Mutex};

use axum::body::Bytes;
use axum::extract::{Path, Query, State};
use axum::http::{HeaderMap, StatusCode};
use axum::response::{IntoResponse, Response};
use axum::routing::{get, post, put};
use axum::{Json, Router};
use serde_json::{Map, Value, json};

#[derive(Debug, Clone)]
pub struct Row {
    pub table: String,
    pub id: String,
    pub version: i64,
    pub fields: Map<String, Value>,
    pub field_versions: HashMap<String, (i64, String)>,
    pub deleted: Option<String>,
    pub seq: u64,
}

#[derive(Default)]
pub struct Inner {
    pub pairing_code: String,
    pub tokens: HashMap<String, String>, // token -> device id
    pub rows: HashMap<(String, String), Row>,
    pub seq: u64,
    pub seen: HashMap<String, (String, String)>,
    /// Statuses to force for the next mutations (popped from the end).
    pub force_status: Vec<String>,
    pub fail_next_push: Option<u16>,
    pub pushes: Vec<Vec<Value>>,
    pub revoked: Vec<String>,
    pub assets: HashMap<String, Vec<u8>>,
    /// Everything that happened, in order ("put <sha>", "push <n>", "pull").
    pub log: Vec<String>,
    /// Largest pull page (to test paging); 0 = the client's limit.
    pub max_page: usize,
}

#[derive(Clone)]
pub struct FakeServer {
    pub url: String,
    pub inner: Arc<Mutex<Inner>>,
}

const TABLES: [&str; 7] = ["pages", "placements", "blocks", "properties", "views", "favourites", "assets"];
const EDIT_BEATS_DELETE: [&str; 3] = ["pages", "placements", "blocks"];

fn err(status: StatusCode, kind: &str, message: &str) -> Response {
    (status, Json(json!({"error": {"kind": kind, "message": message}}))).into_response()
}

pub fn full_row(r: &Row) -> Value {
    let mut m = r.fields.clone();
    m.insert("id".into(), json!(r.id));
    m.insert("version".into(), json!(r.version));
    m.insert("change_seq".into(), json!(r.seq));
    m.insert("created_at".into(), json!("2026-12-01T00:00:00.000000Z"));
    m.insert("updated_at".into(), json!(format!("2026-12-01T00:00:{:02}.000000Z", r.seq % 60)));
    m.insert("deleted_at".into(), json!(r.deleted));
    Value::Object(m)
}

fn device_of(inner: &Inner, headers: &HeaderMap) -> Option<String> {
    let auth = headers.get("authorization")?.to_str().ok()?;
    inner.tokens.get(auth.strip_prefix("Bearer ")?).cloned()
}

impl Inner {
    fn bump(&mut self) -> u64 {
        self.seq += 1;
        self.seq
    }

    fn tombstone(&mut self, table: &str, id: &str, stamp: &str) -> Option<Value> {
        let seq = self.bump();
        let r = self.rows.get_mut(&(table.to_string(), id.to_string()))?;
        if r.deleted.is_some() {
            return None;
        }
        r.deleted = Some(stamp.to_string());
        r.version += 1;
        r.seq = seq;
        Some(full_row(r))
    }

    /// Apply one mutation as `device`; returns the result object.
    pub fn apply(&mut self, device: &str, m: &Value) -> Value {
        let mid = m["mutation_id"].as_str().unwrap_or_default().to_string();
        let table = m["table"].as_str().unwrap_or_default().to_string();
        let id = m["row_id"].as_str().unwrap_or_default().to_string();
        let key = (table.clone(), id.clone());
        if let Some(status) = self.force_status.pop() {
            return json!({"mutation_id": mid, "status": status, "row": null, "error": "forced", "extra_rows": []});
        }
        if self.seen.contains_key(&mid) {
            let row = self.rows.get(&key).map(full_row);
            return json!({"mutation_id": mid, "status": "duplicate", "row": row, "extra_rows": []});
        }
        if !TABLES.contains(&table.as_str()) || id.len() != 36 {
            return json!({"mutation_id": mid, "status": "rejected", "row": null, "error": "unknown table or bad id", "extra_rows": []});
        }
        let base = m["base_version"].as_i64().unwrap_or(0);
        self.seen.insert(mid.clone(), key.clone());
        let mut extra = Vec::new();
        let mut revive: Option<(String, Option<String>)> = None;
        let status;
        match m["op"].as_str() {
            Some("delete") => {
                status = "applied";
                let stamp = format!("2026-12-02T00:00:{:02}.000000Z", self.seq % 60);
                if self.tombstone(&table, &id, &stamp).is_some() && table == "pages" {
                    // Rule 4: a page takes its blocks with it.
                    let blocks: Vec<String> = self.rows.values()
                        .filter(|r| r.table == "blocks" && r.fields.get("page_id") == Some(&json!(id)) && r.deleted.is_none())
                        .map(|r| r.id.clone()).collect();
                    for b in blocks {
                        if let Some(row) = self.tombstone("blocks", &b, &stamp) {
                            extra.push(json!({"table": "blocks", "row": row}));
                        }
                    }
                }
            }
            Some("upsert") => {
                let fields = m["fields"].as_object().cloned().unwrap_or_default();
                let seq = self.bump();
                match self.rows.get_mut(&key) {
                    Some(r) if r.deleted.is_some() && !EDIT_BEATS_DELETE.contains(&table.as_str()) => status = "ignored_deleted",
                    Some(r) => {
                        let restoring = r.deleted.is_some();
                        let stamp = r.deleted.take();
                        let mut merged = false;
                        for (k, v) in fields {
                            if r.fields.get(&k) == Some(&v) {
                                continue;
                            }
                            if let Some((fv, dev)) = r.field_versions.get(&k) {
                                if *fv > base && dev != device {
                                    merged = true;
                                }
                            }
                            r.fields.insert(k.clone(), v);
                            r.field_versions.insert(k, (r.version + 1, device.to_string()));
                        }
                        r.version += 1;
                        r.seq = seq;
                        status = if restoring { "restored" } else if merged { "merged" } else { "applied" };
                        // Restoring a block also restores its page (done below, once `r` is released).
                        if restoring && table == "blocks" {
                            let page = r.fields.get("page_id").and_then(Value::as_str).unwrap_or_default().to_string();
                            revive = Some((page, stamp));
                        }
                    }
                    None => {
                        let fv = fields.keys().map(|k| (k.clone(), (1, device.to_string()))).collect();
                        self.rows.insert(key.clone(), Row { table: table.clone(), id: id.clone(), version: 1, fields, field_versions: fv, deleted: None, seq });
                        status = "applied";
                    }
                }
            }
            _ => return json!({"mutation_id": mid, "status": "rejected", "row": null, "error": "bad op", "extra_rows": []}),
        }
        if let Some((page, stamp)) = revive {
            let seq = self.bump();
            if let Some(p) = self.rows.get_mut(&("pages".to_string(), page)) {
                if p.deleted.is_some() && p.deleted == stamp {
                    p.deleted = None;
                    p.version += 1;
                    p.seq = seq;
                    extra.push(json!({"table": "pages", "row": full_row(p)}));
                }
            }
        }
        json!({"mutation_id": mid, "status": status, "row": self.rows.get(&key).map(full_row), "error": null, "extra_rows": extra})
    }

    pub fn live(&self, table: &str) -> Vec<&Row> {
        let mut v: Vec<&Row> = self.rows.values().filter(|r| r.table == table && r.deleted.is_none()).collect();
        v.sort_by_key(|r| r.seq);
        v
    }

    pub fn get(&self, table: &str, id: &str) -> Option<&Row> {
        self.rows.get(&(table.to_string(), id.to_string()))
    }
}

async fn devices(State(s): State<Arc<Mutex<Inner>>>, Json(body): Json<Value>) -> Response {
    let mut inner = s.lock().unwrap();
    if body["pairing_code"].as_str() != Some(inner.pairing_code.as_str()) {
        return err(StatusCode::FORBIDDEN, "forbidden", "wrong pairing code");
    }
    let n = inner.tokens.len() + 1;
    let (device_id, token) = (format!("dev-{n}"), format!("tok-{n}"));
    inner.tokens.insert(token.clone(), device_id.clone());
    Json(json!({"device_id": device_id, "token": token})).into_response()
}

async fn revoke(State(s): State<Arc<Mutex<Inner>>>, headers: HeaderMap, Path(device_id): Path<String>) -> Response {
    let mut inner = s.lock().unwrap();
    let Some(caller) = device_of(&inner, &headers) else { return err(StatusCode::UNAUTHORIZED, "unauthorized", "unknown token") };
    if caller != device_id {
        return err(StatusCode::FORBIDDEN, "forbidden", "a device can only revoke itself");
    }
    inner.tokens.retain(|_, dev| *dev != device_id);
    inner.revoked.push(device_id.clone());
    Json(json!({"device_id": device_id})).into_response()
}

async fn push(State(s): State<Arc<Mutex<Inner>>>, headers: HeaderMap, Json(body): Json<Value>) -> Response {
    let mut inner = s.lock().unwrap();
    let Some(device) = device_of(&inner, &headers) else { return err(StatusCode::UNAUTHORIZED, "unauthorized", "unknown token") };
    if let Some(code) = inner.fail_next_push.take() {
        return err(StatusCode::from_u16(code).unwrap(), "server", "forced failure");
    }
    let muts = body["mutations"].as_array().cloned().unwrap_or_default();
    inner.log.push(format!("push {}", muts.len()));
    inner.pushes.push(muts.clone());
    let results: Vec<Value> = muts.iter().map(|m| inner.apply(&device, m)).collect();
    Json(json!({"results": results})).into_response()
}

async fn pull(State(s): State<Arc<Mutex<Inner>>>, headers: HeaderMap, Query(q): Query<HashMap<String, String>>) -> Response {
    let mut inner = s.lock().unwrap();
    if device_of(&inner, &headers).is_none() {
        return err(StatusCode::UNAUTHORIZED, "unauthorized", "unknown token");
    }
    inner.log.push("pull".into());
    let since: u64 = q.get("since").and_then(|s| s.parse().ok()).unwrap_or(0);
    let mut limit: usize = q.get("limit").and_then(|s| s.parse().ok()).unwrap_or(500);
    if inner.max_page > 0 {
        limit = limit.min(inner.max_page);
    }
    let mut rows: Vec<&Row> = inner.rows.values().filter(|r| r.seq > since).collect();
    rows.sort_by_key(|r| r.seq);
    let has_more = rows.len() > limit;
    rows.truncate(limit);
    let cursor = rows.last().map(|r| r.seq).unwrap_or(since);
    let changes: Vec<Value> = rows.iter().map(|r| json!({"table": r.table, "row": full_row(r)})).collect();
    Json(json!({"changes": changes, "cursor": cursor, "has_more": has_more})).into_response()
}

async fn put_asset(State(s): State<Arc<Mutex<Inner>>>, headers: HeaderMap, Path(sha): Path<String>, body: Bytes) -> Response {
    let mut inner = s.lock().unwrap();
    if device_of(&inner, &headers).is_none() {
        return err(StatusCode::UNAUTHORIZED, "unauthorized", "unknown token");
    }
    inner.log.push(format!("put {sha}"));
    inner.assets.insert(sha.clone(), body.to_vec());
    (StatusCode::CREATED, Json(json!({"sha256": sha, "stored": true}))).into_response()
}

async fn get_asset(State(s): State<Arc<Mutex<Inner>>>, headers: HeaderMap, Path(sha): Path<String>) -> Response {
    let inner = s.lock().unwrap();
    if device_of(&inner, &headers).is_none() {
        return err(StatusCode::UNAUTHORIZED, "unauthorized", "unknown token");
    }
    match inner.assets.get(&sha) {
        Some(b) => (StatusCode::OK, b.clone()).into_response(),
        None => err(StatusCode::NOT_FOUND, "not_found", "no such asset"),
    }
}

impl FakeServer {
    pub async fn start(pairing_code: &str) -> FakeServer {
        let inner = Arc::new(Mutex::new(Inner { pairing_code: pairing_code.into(), ..Default::default() }));
        let app = Router::new()
            .route("/v1/devices", post(devices))
            .route("/v1/devices/{device_id}/revoke", post(revoke))
            .route("/v1/notes/sync/push", post(push))
            .route("/v1/notes/sync/pull", get(pull))
            .route("/v1/notes/assets/{sha}", put(put_asset).get(get_asset))
            .with_state(inner.clone());
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let url = format!("http://{}", listener.local_addr().unwrap());
        tokio::spawn(async move { axum::serve(listener, app).await.unwrap() });
        FakeServer { url, inner }
    }

    /// Register a device directly; returns its token.
    pub fn register(&self) -> String {
        let mut inner = self.inner.lock().unwrap();
        let n = inner.tokens.len() + 1;
        let token = format!("tok-{n}");
        inner.tokens.insert(token.clone(), format!("dev-{n}"));
        token
    }

    /// Another device pushes these mutations.
    pub fn push_as(&self, device: &str, mutations: &[Value]) -> Vec<Value> {
        let mut inner = self.inner.lock().unwrap();
        mutations.iter().map(|m| inner.apply(device, m)).collect()
    }
}
