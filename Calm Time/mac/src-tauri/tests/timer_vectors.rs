//! Runs every case in `Calm Time/shared/test-vectors/timer.json` (spec §3)
//! against `rules.rs` — the same file the server's pytest runs, so both
//! implementations must agree.
//!
//! R1 is checked twice: once with the pure function, once through the real
//! database path (store/mutation), because that's what the app actually uses.

use std::collections::BTreeMap;

use calm_time_lib::mutation::{self, Mutation, Patch, Table};
use calm_time_lib::rules::{self, ProjectRate, Running, fmt_ts, parse_ts};
use calm_time_lib::{db, store};
use chrono::NaiveDate;
use serde_json::{Value, json};

fn vectors() -> Value {
    // Relative to this crate (src-tauri): ../../shared/test-vectors/timer.json
    let path = concat!(env!("CARGO_MANIFEST_DIR"), "/../../shared/test-vectors/timer.json");
    let text = std::fs::read_to_string(path).unwrap_or_else(|e| panic!("can't read {path}: {e}"));
    serde_json::from_str(&text).expect("timer.json is valid JSON")
}

fn cases(group: &str) -> Vec<Value> {
    let all = vectors()[group].as_array().unwrap_or_else(|| panic!("no '{group}' group")).clone();
    assert!(!all.is_empty(), "'{group}' has no cases");
    all
}

fn s<'a>(v: &'a Value, k: &str) -> Option<&'a str> {
    v.get(k).and_then(Value::as_str)
}

/// Pure R1: entries as a map id → (start, stop, stopped_by, deleted).
#[test]
fn running_conflict_pure() {
    for case in cases("running_conflict") {
        let name = case["name"].as_str().unwrap();
        let mut rows: BTreeMap<String, (String, Option<String>, Option<String>, bool)> = BTreeMap::new();
        let put = |rows: &mut BTreeMap<_, _>, e: &Value| {
            rows.insert(
                s(e, "id").unwrap().to_string(),
                (s(e, "start_at").unwrap().to_string(), s(e, "stop_at").map(str::to_string), None, s(e, "deleted_at").is_some()),
            );
        };
        for e in case["existing"].as_array().unwrap() {
            put(&mut rows, e);
        }
        // R1 runs after EVERY arrival (each could be its own sync): the chain
        // rule must give the expected end state whatever the order.
        for e in case["arrivals"].as_array().unwrap() {
            put(&mut rows, e);
            let chain: Vec<Running> = rows
                .iter()
                .filter(|(_, r)| !r.3 && (r.1.is_none() || r.2.as_deref() == Some("conflict")))
                .map(|(id, r)| Running { id: id.clone(), start_at: parse_ts(&r.0).unwrap(), stop_at: r.1.as_deref().map(|s| parse_ts(s).unwrap()) })
                .collect();
            for (id, at) in rules::resolve_running(&chain) {
                let r = rows.get_mut(&id).unwrap();
                r.1 = Some(fmt_ts(at));
                r.2 = Some("conflict".into());
            }
        }
        for want in case["expect"].as_array().unwrap() {
            let id = s(want, "id").unwrap();
            let got = &rows[id];
            assert_eq!(got.1.as_deref(), s(want, "stop_at"), "{name}: stop_at of {id}");
            assert_eq!(got.2.as_deref(), s(want, "stopped_by"), "{name}: stopped_by of {id}");
        }
    }
}

fn entry_fields(e: &Value) -> Patch {
    let mut p = Patch::new();
    p.insert("start_at".into(), json!(s(e, "start_at").unwrap()));
    p.insert("stop_at".into(), e.get("stop_at").cloned().unwrap_or(Value::Null));
    p.insert("timezone".into(), json!("UTC"));
    p.insert("description".into(), json!(""));
    p.insert("project_id".into(), Value::Null);
    p.insert("task_id".into(), Value::Null);
    p.insert("tag_ids".into(), json!([]));
    p.insert("billable".into(), json!(false));
    p.insert("rate_cents_snapshot".into(), Value::Null);
    p.insert("source".into(), json!("api"));
    p.insert("device_id".into(), json!(s(e, "device_id")));
    p.insert("stopped_by".into(), Value::Null);
    p
}

/// R1 through the database, the way the app applies it to a pulled page.
#[test]
fn running_conflict_through_the_database() {
    for case in cases("running_conflict") {
        let name = case["name"].as_str().unwrap();
        let mut conn = db::open_in_memory().unwrap();
        for e in case["existing"].as_array().unwrap() {
            let id = s(e, "id").unwrap();
            mutation::apply(&mut conn, &[Mutation::upsert(Table::Entries, id, entry_fields(e))]).unwrap();
            if s(e, "deleted_at").is_some() {
                mutation::apply(&mut conn, &[Mutation::delete(Table::Entries, id)]).unwrap();
            }
        }
        // Each arrival saved on its own, R1 after each.
        for e in case["arrivals"].as_array().unwrap() {
            let tx = conn.transaction().unwrap();
            mutation::apply_in(&tx, &Mutation::upsert(Table::Entries, s(e, "id").unwrap(), entry_fields(e))).unwrap();
            store::enforce_one_running(&tx).unwrap();
            tx.commit().unwrap();
        }
        // And the same arrivals as ONE batch (like one pull page), R1 once.
        let mut batch = db::open_in_memory().unwrap();
        for e in case["existing"].as_array().unwrap() {
            let id = s(e, "id").unwrap();
            mutation::apply(&mut batch, &[Mutation::upsert(Table::Entries, id, entry_fields(e))]).unwrap();
            if s(e, "deleted_at").is_some() {
                mutation::apply(&mut batch, &[Mutation::delete(Table::Entries, id)]).unwrap();
            }
        }
        let tx = batch.transaction().unwrap();
        for e in case["arrivals"].as_array().unwrap() {
            mutation::apply_in(&tx, &Mutation::upsert(Table::Entries, s(e, "id").unwrap(), entry_fields(e))).unwrap();
        }
        store::enforce_one_running(&tx).unwrap();
        tx.commit().unwrap();
        for want in case["expect"].as_array().unwrap() {
            let id = s(want, "id").unwrap();
            let row = mutation::read_one(&batch, Table::Entries, id).unwrap().unwrap();
            assert_eq!(row["stop_at"].as_str(), s(want, "stop_at"), "{name} (batch): stop_at of {id}");
        }
        for want in case["expect"].as_array().unwrap() {
            let id = s(want, "id").unwrap();
            let row = mutation::read_one(&conn, Table::Entries, id).unwrap().unwrap();
            assert_eq!(row["stop_at"].as_str(), s(want, "stop_at"), "{name}: stop_at of {id}");
            assert_eq!(row["stopped_by"].as_str(), s(want, "stopped_by"), "{name}: stopped_by of {id}");
        }
    }
}

#[test]
fn rate() {
    for case in cases("rate") {
        let name = case["name"].as_str().unwrap();
        let opt = |v: &Value| v.get("rate_cents").and_then(Value::as_i64);
        let task = case.get("task").filter(|v| !v.is_null()).and_then(opt);
        let client = case.get("client").filter(|v| !v.is_null()).and_then(opt);
        let project = case
            .get("project")
            .filter(|v| !v.is_null())
            .map(|p| ProjectRate { fee_type: p["fee_type"].as_str().unwrap(), rate_cents: opt(p) });
        let got = rules::effective_rate(task, project, client, case["default_rate_cents"].as_i64().unwrap());
        assert_eq!(got, case["expect_rate_cents"].as_i64(), "{name}");
    }
}

#[test]
fn earnings() {
    for case in cases("earnings") {
        let got = rules::earnings_cents(
            case["duration_seconds"].as_i64().unwrap(),
            case["billable"].as_bool().unwrap(),
            case["rate_cents"].as_i64(),
        );
        assert_eq!(got, case["expect_cents"].as_i64().unwrap(), "{}", case["name"]);
    }
}

#[test]
fn day() {
    for case in cases("day") {
        let got = rules::entry_day(s(&case, "start_at").unwrap(), s(&case, "timezone").unwrap()).unwrap();
        assert_eq!(got.format("%Y-%m-%d").to_string(), s(&case, "expect_day").unwrap(), "{}", case["name"]);
    }
}

#[test]
fn week_start() {
    for case in cases("week_start") {
        let date = NaiveDate::parse_from_str(s(&case, "date").unwrap(), "%Y-%m-%d").unwrap();
        let got = rules::week_start(date, case["week_start"].as_u64().unwrap() as u32);
        assert_eq!(got.format("%Y-%m-%d").to_string(), s(&case, "expect").unwrap(), "{}", case["name"]);
    }
}

#[test]
fn rounding() {
    for case in cases("rounding") {
        let minutes = case["rounding_minutes"].as_i64().unwrap();
        let total: i64 = case["durations_seconds"].as_array().unwrap().iter().map(|d| rules::round_seconds(d.as_i64().unwrap(), minutes)).sum();
        assert_eq!(total, case["expect_total_seconds"].as_i64().unwrap(), "{}", case["name"]);
    }
}

/// Every group in the file is exercised above (a new group must get a test).
#[test]
fn no_group_is_left_untested() {
    let known = ["running_conflict", "rate", "earnings", "day", "week_start", "rounding"];
    for key in vectors().as_object().unwrap().keys() {
        if key.starts_with('$') {
            continue;
        }
        assert!(known.contains(&key.as_str()), "timer.json has a group '{key}' with no Rust test");
    }
}
