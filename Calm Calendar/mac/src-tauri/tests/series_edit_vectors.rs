//! Runs the shared series-edit vectors
//! (`Calm Calendar/shared/test-vectors/series-edits.json`) against the real
//! store, on an in-memory database. The server and Android apps will run the
//! same file.

use calm_calendar_lib::db;
use calm_calendar_lib::models::{CalendarInput, EventChanges, EventOverride, Scope};
use calm_calendar_lib::mutation::{self, Mutation, Origin, Table};
use calm_calendar_lib::store;
use rusqlite::Connection;
use serde::Deserialize;
use serde_json::{Map, Value, json};

#[derive(Deserialize)]
struct File { cases: Vec<Case> }

#[derive(Deserialize)]
struct Case {
    name: String,
    series: Map<String, Value>,
    #[serde(default)]
    overrides: Vec<Map<String, Value>>,
    action: Action,
    range: VRange,
    expect: Expect,
}

#[derive(Deserialize)]
struct Action {
    kind: String,
    recurrence_id: Option<String>,
    scope: Scope,
    #[serde(default)]
    changes: EventChanges,
}

#[derive(Deserialize)]
struct VRange { from: String, to: String, timezone: String }

#[derive(Deserialize)]
struct Expect {
    error: Option<String>,
    #[serde(default)]
    series: Vec<Map<String, Value>>,
    #[serde(default)]
    occurrences: Vec<Value>,
}

const SERIES_KEYS: [&str; 7] = ["title", "start", "end", "timezone", "all_day", "rrule", "exdates"];
const OVERRIDE_KEYS: [&str; 5] = ["recurrence_id", "title", "description", "start", "end"];

fn setup(c: &Case) -> (Connection, String) {
    let mut conn = db::open_in_memory().unwrap();
    let cal = store::create_calendar(&mut conn, CalendarInput {
        name: "Test".into(), colour: "#333333".into(), glyph: "●".into(), sort_order: None, default_reminders: vec![], hidden: false,
    }).unwrap();
    let mut fields = json!({
        "calendar_id": cal.id, "description": "", "location": "", "label_ids": [], "attendees": [], "reminders": [],
        "timezone": null, "rrule": null, "exdates": [], "all_day": false,
    });
    for (k, v) in &c.series {
        fields[k] = v.clone();
    }
    let mut ms = vec![Mutation::insert(Table::Events, "s", fields.as_object().unwrap().clone())];
    for (i, o) in c.overrides.iter().enumerate() {
        let mut f = json!({"event_id": "s", "cancelled": false, "detached": false});
        for (k, v) in o {
            f[k] = v.clone();
        }
        ms.push(Mutation::insert(Table::EventOverrides, &format!("o{i}"), f.as_object().unwrap().clone()));
    }
    mutation::apply(&mut conn, &ms, Origin::Remote).unwrap();
    (conn, cal.id)
}

/// The live series (sorted by start) projected to the compared fields.
fn snapshot(conn: &Connection) -> Vec<Value> {
    let mut series = mutation::read_rows(conn, Table::Events, "deleted_at IS NULL ORDER BY start", &[]).unwrap();
    series.iter_mut().map(|s| {
        let id = s["id"].as_str().unwrap().to_string();
        let mut out = Map::new();
        for k in SERIES_KEYS {
            out.insert(k.into(), s[k].clone());
        }
        let ovs: Vec<EventOverride> = mutation::read_typed(conn, Table::EventOverrides, "event_id = ?1 AND deleted_at IS NULL ORDER BY recurrence_id", &[&id]).unwrap();
        let ovs: Vec<Value> = ovs.iter().map(|o| {
            let v = serde_json::to_value(o).unwrap();
            Value::Object(OVERRIDE_KEYS.iter().map(|k| (k.to_string(), v[k].clone())).collect())
        }).collect();
        out.insert("overrides".into(), Value::Array(ovs));
        Value::Object(out)
    }).collect()
}

/// Expected series filled in with the defaults the notes describe.
fn expected_series(e: &Map<String, Value>) -> Value {
    let mut out = Map::new();
    for k in SERIES_KEYS {
        let default = match k {
            "exdates" => json!([]),
            "all_day" => json!(false),
            _ => Value::Null,
        };
        out.insert(k.into(), e.get(k).cloned().unwrap_or(default));
    }
    let ovs: Vec<Value> = e.get("overrides").and_then(Value::as_array).cloned().unwrap_or_default().iter().map(|o| {
        Value::Object(OVERRIDE_KEYS.iter().map(|k| (k.to_string(), o.get(*k).cloned().unwrap_or(Value::Null))).collect())
    }).collect();
    out.insert("overrides".into(), Value::Array(ovs));
    Value::Object(out)
}

#[test]
fn shared_series_edit_vectors() {
    let path = concat!(env!("CARGO_MANIFEST_DIR"), "/../../shared/test-vectors/series-edits.json");
    let text = std::fs::read_to_string(path).expect("read series-edits.json");
    let file: File = serde_json::from_str(&text).expect("parse series-edits.json");
    assert!(file.cases.len() >= 20, "expected at least 20 cases");

    let mut failures = Vec::new();
    for c in &file.cases {
        let (mut conn, _) = setup(c);
        let before = snapshot(&conn);
        let outbox_before: i64 = conn.query_row("SELECT COUNT(*) FROM outbox", [], |r| r.get(0)).unwrap();
        let rid = c.action.recurrence_id.as_deref();
        let result = match c.action.kind.as_str() {
            "edit" => store::edit_occurrence(&mut conn, "s", rid, c.action.scope, c.action.changes.clone()).map(|_| ()),
            "delete" => store::delete_occurrence(&mut conn, "s", rid, c.action.scope),
            k => panic!("unknown action kind {k}"),
        };
        match (&c.expect.error, result) {
            (Some(kind), Err(e)) => {
                if e.kind() != kind {
                    failures.push(format!("{}: expected error {kind}, got {} ({e})", c.name, e.kind()));
                }
                let outbox_after: i64 = conn.query_row("SELECT COUNT(*) FROM outbox", [], |r| r.get(0)).unwrap();
                if snapshot(&conn) != before || outbox_after != outbox_before {
                    failures.push(format!("{}: a failed action changed data", c.name));
                }
                continue;
            }
            (Some(kind), Ok(())) => {
                failures.push(format!("{}: expected error {kind}, but it succeeded", c.name));
                continue;
            }
            (None, Err(e)) => {
                failures.push(format!("{}: unexpected error {e}", c.name));
                continue;
            }
            (None, Ok(())) => {}
        }
        let got = snapshot(&conn);
        let want: Vec<Value> = c.expect.series.iter().map(expected_series).collect();
        if got != want {
            failures.push(format!("{} (series)\n    expected {}\n    got      {}", c.name,
                serde_json::to_string(&want).unwrap(), serde_json::to_string(&got).unwrap()));
        }
        let occs = store::get_occurrences(&conn, &c.range.from, &c.range.to, &c.range.timezone).unwrap();
        let got: Vec<Value> = occs.iter().map(|o| json!({"start": o.start, "title": o.title})).collect();
        if got != c.expect.occurrences {
            failures.push(format!("{} (occurrences)\n    expected {}\n    got      {}", c.name,
                serde_json::to_string(&c.expect.occurrences).unwrap(), serde_json::to_string(&got).unwrap()));
        }
    }
    assert!(failures.is_empty(), "{} vector check(s) failed:\n  {}", failures.len(), failures.join("\n  "));
}
