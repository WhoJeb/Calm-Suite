//! Local schema <-> sync protocol v1 (`docs/sync-protocol.md`).
//!
//! Differences the mapping takes care of:
//! - Entity names: `calendar`, `label`, `event`, `override` on the wire;
//!   `calendars`, `labels`, `events`, `event_overrides` locally.
//! - Local-only columns are never sent and never taken from the server:
//!   `calendars.hidden` (show/hide is per device), `event_overrides.detached`.
//! - Reminders: locally a list of "minutes before start". On the wire a
//!   reminder is `{"minutes_before": n}` for timed events (and calendar
//!   defaults), or `{"days_before": d, "at": "HH:MM"}` for all-day events.
//!   For an all-day event, starting at midnight, "d days before at HH:MM"
//!   is `d * 1440 - (HH * 60 + MM)` minutes before, so both ways are exact.
//! - Metadata (`version`, `created_at`, `updated_at`, `deleted_at`) comes from
//!   the server and is stored as given.

use serde_json::{Map, Value, json};

use crate::mutation::{Patch, RemoteRow, Table};

pub fn entity_of(table: Table) -> &'static str {
    match table {
        Table::Calendars => "calendar",
        Table::Labels => "label",
        Table::Events => "event",
        Table::EventOverrides => "override",
    }
}

pub fn table_of(entity: &str) -> Option<Table> {
    Table::ALL.into_iter().find(|t| entity_of(*t) == entity)
}

fn is_reminder_column(table: Table, col: &str) -> bool {
    matches!((table, col), (Table::Calendars, "default_reminders") | (Table::Events, "reminders") | (Table::EventOverrides, "reminders"))
}

/// One local reminder (minutes before start) as a wire reminder.
pub fn reminder_to_wire(minutes: i64, all_day: bool) -> Value {
    if !all_day {
        return json!({ "minutes_before": minutes });
    }
    let days = if minutes <= 0 { 0 } else { (minutes + 1439) / 1440 };
    let at = days * 1440 - minutes; // minutes after midnight, 0..1440
    json!({ "days_before": days, "at": format!("{:02}:{:02}", at / 60, at % 60) })
}

/// One wire reminder as minutes before start (None if it makes no sense).
pub fn reminder_from_wire(v: &Value) -> Option<i64> {
    if let Some(n) = v.as_i64() {
        return Some(n); // tolerate a bare number
    }
    if let Some(n) = v.get("minutes_before").and_then(Value::as_i64) {
        return Some(n);
    }
    let days = v.get("days_before").and_then(Value::as_i64)?;
    let at = match v.get("at").and_then(Value::as_str) {
        None => 0,
        Some(s) => {
            let (h, m) = s.split_once(':')?;
            let (h, m): (i64, i64) = (h.trim().parse().ok()?, m.trim().get(..2).unwrap_or(m).parse().ok()?);
            if !(0..24).contains(&h) || !(0..60).contains(&m) {
                return None;
            }
            h * 60 + m
        }
    };
    Some(days * 1440 - at)
}

fn reminders_to_wire(v: &Value, all_day: bool) -> Value {
    match v {
        Value::Array(items) => Value::Array(items.iter().filter_map(Value::as_i64).map(|m| reminder_to_wire(m, all_day)).collect()),
        other => other.clone(), // null (override: inherit)
    }
}

fn reminders_from_wire(v: &Value) -> Value {
    match v {
        Value::Array(items) => Value::Array(items.iter().filter_map(reminder_from_wire).map(Value::from).collect()),
        other => other.clone(),
    }
}

/// Local changed fields -> wire `fields`. Drops local-only and unknown
/// columns. `all_day` says how to write reminders (the row's effective value).
pub fn fields_to_wire(table: Table, local: &Patch, all_day: bool) -> Map<String, Value> {
    let local_only = table.local_only_columns();
    local
        .iter()
        .filter(|(k, _)| table.has_column(k) && !local_only.contains(&k.as_str()))
        .map(|(k, v)| {
            let v = if is_reminder_column(table, k) { reminders_to_wire(v, all_day && table != Table::Calendars) } else { v.clone() };
            (k.clone(), v)
        })
        .collect()
}

/// A server row (`{"entity", "row"}` of a pull) -> a local row. Fields the
/// local schema does not know are ignored; a field with a value of the wrong
/// type is left out (and logged), so one bad field never blocks a pull.
pub fn row_from_wire(entity: &str, row: &Value) -> Result<RemoteRow, String> {
    let table = table_of(entity).ok_or_else(|| format!("unknown entity '{entity}'"))?;
    let obj = row.as_object().ok_or("row is not an object")?;
    let id = obj.get("id").and_then(Value::as_str).filter(|s| !s.is_empty()).ok_or("row has no id")?.to_string();
    let version = obj.get("version").and_then(Value::as_i64).ok_or_else(|| format!("{entity} {id} has no version"))?;
    let text = |k: &str| obj.get(k).and_then(Value::as_str).map(str::to_string);
    let local_only = table.local_only_columns();
    let mut fields = Patch::new();
    for col in table.columns().filter(|c| !local_only.contains(c)) {
        let Some(v) = obj.get(col) else { continue };
        let v = if is_reminder_column(table, col) { reminders_from_wire(v) } else { v.clone() };
        if table.accepts(col, &v) {
            fields.insert(col.to_string(), v);
        } else if !v.is_null() {
            eprintln!("sync: ignoring {entity} {id}.{col} = {v} (wrong type)");
        }
    }
    let ts = crate::mutation::now();
    Ok(RemoteRow {
        table,
        id,
        version,
        created_at: text("created_at").unwrap_or_else(|| ts.clone()),
        updated_at: text("updated_at").unwrap_or(ts),
        deleted_at: text("deleted_at"),
        fields,
    })
}

/// Splits a Server-Sent Events byte stream into events. Feed it chunks as
/// they arrive; it returns the `(event, data)` pairs completed so far.
#[derive(Debug, Default)]
pub struct SseParser {
    buf: String,
    event: String,
    data: String,
}

impl SseParser {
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
                continue; // comment (": ping")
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

#[cfg(test)]
mod tests {
    use super::*;

    fn obj(v: Value) -> Patch {
        v.as_object().unwrap().clone()
    }

    #[test]
    fn entity_names_round_trip() {
        for t in Table::ALL {
            assert_eq!(table_of(entity_of(t)), Some(t));
        }
        assert_eq!(table_of("event_overrides"), None);
    }

    #[test]
    fn reminders_map_both_ways() {
        assert_eq!(reminder_to_wire(10, false), json!({"minutes_before": 10}));
        assert_eq!(reminder_to_wire(900, true), json!({"days_before": 1, "at": "09:00"}));
        assert_eq!(reminder_to_wire(0, true), json!({"days_before": 0, "at": "00:00"}));
        assert_eq!(reminder_to_wire(10, true), json!({"days_before": 1, "at": "23:50"}));
        for m in [0, 10, 60, 900, 1440, 2000, 10080] {
            assert_eq!(reminder_from_wire(&reminder_to_wire(m, true)), Some(m));
            assert_eq!(reminder_from_wire(&reminder_to_wire(m, false)), Some(m));
        }
        assert_eq!(reminder_from_wire(&json!({"days_before": 2})), Some(2880));
        assert_eq!(reminder_from_wire(&json!({"days_before": 1, "at": "25:00"})), None);
        assert_eq!(reminder_from_wire(&json!({"weird": 1})), None);
    }

    #[test]
    fn fields_to_wire_drops_local_only_columns_and_maps_reminders() {
        let cal = fields_to_wire(Table::Calendars, &obj(json!({"name": "W", "hidden": true, "default_reminders": [10], "id": "x"})), true);
        assert_eq!(Value::Object(cal), json!({"name": "W", "default_reminders": [{"minutes_before": 10}]}));
        let ev = fields_to_wire(Table::Events, &obj(json!({"title": "T", "reminders": [900], "all_day": true})), true);
        assert_eq!(ev["reminders"], json!([{"days_before": 1, "at": "09:00"}]));
        let ov = fields_to_wire(Table::EventOverrides, &obj(json!({"detached": false, "title": null, "reminders": null, "cancelled": true})), false);
        assert_eq!(Value::Object(ov), json!({"title": null, "reminders": null, "cancelled": true}));
    }

    #[test]
    fn row_from_wire_maps_names_metadata_and_bad_fields() {
        let r = row_from_wire("event", &json!({
            "id": "e1", "version": 3, "created_at": "2026-12-01T10:00:00.000000Z", "updated_at": "2026-12-02T10:00:00.000000Z",
            "deleted_at": null, "calendar_id": "c", "title": "T", "all_day": false, "start": "2026-12-14T09:00:00",
            "end": "2026-12-14T10:00:00", "timezone": "Europe/London", "rrule": null, "exdates": [],
            "label_ids": ["l"], "attendees": [{"name": "A", "email": "a@x"}], "reminders": [{"minutes_before": 5}],
            "location": 42, "future_field": "ignored"
        })).unwrap();
        assert_eq!((r.table, r.id.as_str(), r.version, r.deleted_at.clone()), (Table::Events, "e1", 3, None));
        assert_eq!(r.updated_at, "2026-12-02T10:00:00.000000Z");
        assert_eq!(r.fields["reminders"], json!([5]));
        assert!(!r.fields.contains_key("location"), "wrong type is dropped");
        assert!(!r.fields.contains_key("future_field"));
        let c = row_from_wire("calendar", &json!({"id": "c", "version": 1, "name": "C", "hidden": true, "deleted_at": "2026-12-03T00:00:00.000000Z"})).unwrap();
        assert!(!c.fields.contains_key("hidden"), "show/hide is never taken from the server");
        assert_eq!(c.deleted_at.as_deref(), Some("2026-12-03T00:00:00.000000Z"));
        let o = row_from_wire("override", &json!({"id": "o", "version": 2, "event_id": "e1", "recurrence_id": "2026-12-14T09:00:00", "title": null, "cancelled": false})).unwrap();
        assert_eq!((o.table, o.fields["title"].clone()), (Table::EventOverrides, Value::Null));
        assert!(row_from_wire("note", &json!({"id": "n", "version": 1})).is_err());
        assert!(row_from_wire("label", &json!({"version": 1})).is_err());
    }

    #[test]
    fn sse_parser_handles_split_chunks_comments_and_crlf() {
        let mut p = SseParser::default();
        assert!(p.feed(": ping\n\nevent: chan").is_empty());
        let got = p.feed("ged\r\ndata: {\"cursor\": \"7\"}\r\n\r\n");
        assert_eq!(got, vec![("changed".to_string(), "{\"cursor\": \"7\"}".to_string())]);
        let got = p.feed("data: a\ndata: b\n\n");
        assert_eq!(got, vec![("message".to_string(), "a\nb".to_string())]);
    }
}
