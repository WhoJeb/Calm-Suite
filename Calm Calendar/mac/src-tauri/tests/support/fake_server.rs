//! A tiny in-memory stand-in for calm-server (protocol v1), for tests.
//! Rows are stored generically: fields, version, per-field version and the
//! device that last changed each field, tombstones, a change sequence.

#![allow(dead_code)]

use std::collections::HashMap;
use std::sync::{Arc, Mutex};

use axum::extract::{Path, Query, State};
use axum::http::{HeaderMap, StatusCode};
use axum::response::{IntoResponse, Response};
use axum::routing::{get, post};
use axum::{Json, Router};
use serde_json::{Map, Value, json};

#[derive(Debug, Clone)]
pub struct Row {
    pub entity: String,
    pub id: String,
    pub version: i64,
    pub fields: Map<String, Value>,
    pub field_versions: HashMap<String, (i64, String)>,
    pub deleted: bool,
    pub seq: u64,
}

#[derive(Default)]
pub struct Inner {
    pub pairing_code: String,
    pub tokens: HashMap<String, String>, // token -> device id
    pub rows: HashMap<(String, String), Row>,
    pub seq: u64,
    pub seen: HashMap<String, (String, String)>,
    /// Statuses to force for the next mutations (e.g. "rejected").
    pub force_status: Vec<String>,
    /// Fail the next push with this HTTP status.
    pub fail_next_push: Option<u16>,
    pub pushes: Vec<Vec<Value>>,
    /// Device ids revoked through `POST /v1/devices/{id}/revoke`.
    pub revoked: Vec<String>,
}

#[derive(Clone)]
pub struct FakeServer {
    pub url: String,
    pub inner: Arc<Mutex<Inner>>,
}

const ENTITIES: [&str; 4] = ["calendar", "label", "event", "override"];

fn err(status: StatusCode, kind: &str, message: &str) -> Response {
    (status, Json(json!({"error": {"kind": kind, "message": message}}))).into_response()
}

fn full_row(r: &Row) -> Value {
    let mut m = r.fields.clone();
    m.insert("id".into(), json!(r.id));
    m.insert("version".into(), json!(r.version));
    m.insert("created_at".into(), json!("2026-12-01T00:00:00.000000Z"));
    m.insert("updated_at".into(), json!(format!("2026-12-01T00:00:{:02}.000000Z", r.seq % 60)));
    m.insert("deleted_at".into(), if r.deleted { json!("2026-12-02T00:00:00.000000Z") } else { Value::Null });
    Value::Object(m)
}

fn device_of(inner: &Inner, headers: &HeaderMap) -> Option<String> {
    let auth = headers.get("authorization")?.to_str().ok()?;
    inner.tokens.get(auth.strip_prefix("Bearer ")?).cloned()
}

impl Inner {
    /// Apply one mutation as `device`; returns the result object.
    pub fn apply(&mut self, device: &str, m: &Value) -> Value {
        let mid = m["mutation_id"].as_str().unwrap_or_default().to_string();
        let entity = m["entity"].as_str().unwrap_or_default().to_string();
        let id = m["id"].as_str().unwrap_or_default().to_string();
        let key = (entity.clone(), id.clone());
        if let Some(status) = self.force_status.pop() {
            return json!({"mutation_id": mid, "status": status, "row": null, "error": "forced"});
        }
        if self.seen.contains_key(&mid) {
            let row = self.rows.get(&key).map(full_row);
            return json!({"mutation_id": mid, "status": "duplicate", "row": row});
        }
        if !ENTITIES.contains(&entity.as_str()) || id.is_empty() {
            return json!({"mutation_id": mid, "status": "rejected", "error": "unknown entity"});
        }
        let base = m["base_version"].as_i64().unwrap_or(0);
        self.seen.insert(mid.clone(), key.clone());
        self.seq += 1;
        let seq = self.seq;
        let status;
        match m["op"].as_str() {
            Some("delete") => {
                let r = self.rows.entry(key.clone()).or_insert_with(|| Row {
                    entity: entity.clone(), id: id.clone(), version: 0, fields: Map::new(),
                    field_versions: HashMap::new(), deleted: false, seq,
                });
                if r.deleted {
                    status = "ignored_deleted";
                } else {
                    r.deleted = true;
                    r.version += 1;
                    r.seq = seq;
                    status = "applied";
                }
            }
            Some("upsert") => {
                let fields = m["fields"].as_object().cloned().unwrap_or_default();
                match self.rows.get_mut(&key) {
                    Some(r) if r.deleted => status = "ignored_deleted",
                    Some(r) => {
                        let mut merged = false;
                        let mut changed = false;
                        for (k, v) in fields {
                            if r.fields.get(&k) == Some(&v) {
                                continue;
                            }
                            if let Some((fv, dev)) = r.field_versions.get(&k) {
                                if *fv > base && dev != device {
                                    merged = true;
                                }
                            }
                            changed = true;
                            r.fields.insert(k.clone(), v);
                            r.field_versions.insert(k, (r.version + 1, device.to_string()));
                        }
                        if changed {
                            r.version += 1;
                            r.seq = seq;
                        }
                        status = if merged { "merged" } else { "applied" };
                    }
                    None => {
                        let fv = fields.keys().map(|k| (k.clone(), (1, device.to_string()))).collect();
                        self.rows.insert(key.clone(), Row {
                            entity: entity.clone(), id: id.clone(), version: 1, fields, field_versions: fv, deleted: false, seq,
                        });
                        status = "applied";
                    }
                }
            }
            _ => return json!({"mutation_id": mid, "status": "rejected", "error": "bad op"}),
        }
        json!({"mutation_id": mid, "status": status, "row": self.rows.get(&key).map(full_row)})
    }

    pub fn live(&self, entity: &str) -> Vec<&Row> {
        let mut v: Vec<&Row> = self.rows.values().filter(|r| r.entity == entity && !r.deleted).collect();
        v.sort_by_key(|r| r.seq);
        v
    }

    pub fn get(&self, entity: &str, id: &str) -> Option<&Row> {
        self.rows.get(&(entity.to_string(), id.to_string()))
    }
}

async fn health() -> Json<Value> {
    Json(json!({"ok": true, "version": "1"}))
}

async fn devices(State(s): State<Arc<Mutex<Inner>>>, Json(body): Json<Value>) -> Response {
    let mut inner = s.lock().unwrap();
    if body["pairing_code"].as_str() != Some(inner.pairing_code.as_str()) {
        return err(StatusCode::FORBIDDEN, "forbidden", "wrong pairing code");
    }
    let device_id = format!("dev-{}", inner.tokens.len() + 1);
    let token = format!("tok-{}", inner.tokens.len() + 1);
    inner.tokens.insert(token.clone(), device_id.clone());
    Json(json!({"device_id": device_id, "token": token})).into_response()
}

/// `POST /v1/devices/{id}/revoke`: a device revokes itself; its tokens stop
/// working. Any other id (unknown ones included) → 403.
async fn revoke(State(s): State<Arc<Mutex<Inner>>>, headers: HeaderMap, Path(device_id): Path<String>) -> Response {
    let mut inner = s.lock().unwrap();
    let Some(caller) = device_of(&inner, &headers) else {
        return err(StatusCode::UNAUTHORIZED, "unauthorized", "unknown token");
    };
    if caller != device_id {
        return err(StatusCode::FORBIDDEN, "forbidden", "a device can only revoke itself");
    }
    inner.tokens.retain(|_, dev| *dev != device_id);
    inner.revoked.push(device_id.clone());
    Json(json!({"device_id": device_id, "revoked_at": "2026-12-11T10:00:00.000000Z"})).into_response()
}

async fn push(State(s): State<Arc<Mutex<Inner>>>, headers: HeaderMap, Json(body): Json<Value>) -> Response {
    let mut inner = s.lock().unwrap();
    let Some(device) = device_of(&inner, &headers) else { return err(StatusCode::UNAUTHORIZED, "unauthorized", "unknown token") };
    if let Some(code) = inner.fail_next_push.take() {
        return err(StatusCode::from_u16(code).unwrap(), "server", "forced failure");
    }
    let muts = body["mutations"].as_array().cloned().unwrap_or_default();
    inner.pushes.push(muts.clone());
    let results: Vec<Value> = muts.iter().map(|m| inner.apply(&device, m)).collect();
    Json(json!({"results": results})).into_response()
}

async fn pull(State(s): State<Arc<Mutex<Inner>>>, headers: HeaderMap, Query(q): Query<HashMap<String, String>>) -> Response {
    let inner = s.lock().unwrap();
    if device_of(&inner, &headers).is_none() {
        return err(StatusCode::UNAUTHORIZED, "unauthorized", "unknown token");
    }
    let since: u64 = q.get("since").and_then(|s| s.parse().ok()).unwrap_or(0);
    let limit: usize = q.get("limit").and_then(|s| s.parse().ok()).unwrap_or(500);
    let mut rows: Vec<&Row> = inner.rows.values().filter(|r| r.seq > since).collect();
    rows.sort_by_key(|r| r.seq);
    let has_more = rows.len() > limit;
    rows.truncate(limit);
    let cursor = rows.last().map(|r| r.seq).unwrap_or(since);
    let changes: Vec<Value> = rows.iter().map(|r| json!({"entity": r.entity, "row": full_row(r)})).collect();
    Json(json!({"changes": changes, "cursor": cursor.to_string(), "has_more": has_more})).into_response()
}

impl FakeServer {
    pub async fn start(pairing_code: &str) -> FakeServer {
        let inner = Arc::new(Mutex::new(Inner { pairing_code: pairing_code.into(), ..Default::default() }));
        let app = Router::new()
            .route("/v1/health", get(health))
            .route("/v1/devices", post(devices))
            .route("/v1/devices/{device_id}/revoke", post(revoke))
            .route("/v1/sync/push", post(push))
            .route("/v1/sync/pull", get(pull))
            .with_state(inner.clone());
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let url = format!("http://{}", listener.local_addr().unwrap());
        tokio::spawn(async move { axum::serve(listener, app).await.unwrap() });
        FakeServer { url, inner }
    }

    /// Register a device directly; returns its token.
    pub fn register(&self) -> String {
        let mut inner = self.inner.lock().unwrap();
        let token = format!("tok-{}", inner.tokens.len() + 1);
        let dev = format!("dev-{}", inner.tokens.len() + 1);
        inner.tokens.insert(token.clone(), dev);
        token
    }

    /// Another device pushes these mutations.
    pub fn push_as(&self, device: &str, mutations: &[Value]) -> Vec<Value> {
        let mut inner = self.inner.lock().unwrap();
        mutations.iter().map(|m| inner.apply(device, m)).collect()
    }
}
