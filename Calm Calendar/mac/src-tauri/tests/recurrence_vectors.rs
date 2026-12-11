//! Runs the shared, language-neutral recurrence test vectors
//! (`Calm Calendar/shared/test-vectors/recurrence.json`) against our Rust
//! implementation. The server and Android apps will run the same file.

use calm_calendar_lib::event_time;
use calm_calendar_lib::models::{Event, EventOverride};
use calm_calendar_lib::occurrence;
use calm_calendar_lib::recurrence::{self, Range};
use serde::Deserialize;

#[derive(Deserialize)]
struct File { cases: Vec<Case> }

#[derive(Deserialize)]
struct Case {
    name: String,
    event: VEvent,
    #[serde(default)]
    overrides: Vec<VOverride>,
    range: VRange,
    expected: Vec<String>,
    expected_ends: Option<Vec<String>>,
    expected_ids: Option<Vec<Option<String>>>,
    expected_titles: Option<Vec<String>>,
}

#[derive(Deserialize)]
struct VEvent {
    #[serde(default = "default_title")]
    title: String,
    start: String,
    end: String,
    timezone: Option<String>,
    all_day: bool,
    rrule: Option<String>,
    #[serde(default)]
    exdates: Vec<String>,
}

fn default_title() -> String {
    "Event".into()
}

#[derive(Deserialize)]
struct VOverride {
    recurrence_id: String,
    title: Option<String>,
    start: Option<String>,
    end: Option<String>,
    all_day: Option<bool>,
    timezone: Option<String>,
    #[serde(default)]
    cancelled: bool,
    #[serde(default)]
    detached: bool,
}

#[derive(Deserialize)]
struct VRange { from: String, to: String, timezone: Option<String> }

fn event_of(v: &VEvent) -> Event {
    Event {
        id: "e".into(), calendar_id: "c".into(), title: v.title.clone(), description: String::new(),
        location: String::new(), all_day: v.all_day, start: v.start.clone(), end: v.end.clone(),
        timezone: v.timezone.clone(), rrule: v.rrule.clone(), exdates: v.exdates.clone(), label_ids: vec![],
        attendees: vec![], reminders: vec![], created_at: String::new(), updated_at: String::new(), version: 1,
        deleted_at: None,
    }
}

fn override_of(i: usize, v: &VOverride) -> EventOverride {
    EventOverride {
        id: format!("o{i}"), event_id: "e".into(), recurrence_id: v.recurrence_id.clone(), title: v.title.clone(),
        start: v.start.clone(), end: v.end.clone(), all_day: v.all_day, timezone: v.timezone.clone(),
        cancelled: v.cancelled, detached: v.detached, version: 1, ..Default::default()
    }
}

fn check<T: PartialEq + std::fmt::Debug>(failures: &mut Vec<String>, name: &str, what: &str, expected: &T, got: &T) {
    if expected != got {
        failures.push(format!("{name} ({what})\n    expected {expected:?}\n    got      {got:?}"));
    }
}

#[test]
fn shared_recurrence_vectors() {
    let path = concat!(env!("CARGO_MANIFEST_DIR"), "/../../shared/test-vectors/recurrence.json");
    let text = std::fs::read_to_string(path).expect("read recurrence.json");
    let file: File = serde_json::from_str(&text).expect("parse recurrence.json");
    assert!(file.cases.len() >= 26, "expected at least 26 cases");

    let mut failures = Vec::new();
    for c in &file.cases {
        let range_tz = c.range.timezone.clone().or_else(|| c.event.timezone.clone()).unwrap_or_else(|| "UTC".into());
        let tz = event_time::parse_zone(&range_tz).unwrap();
        let range = Range {
            from: event_time::parse_local(&c.range.from).unwrap(),
            to: event_time::parse_local(&c.range.to).unwrap(),
            tz,
        };
        let event = event_of(&c.event);
        let overrides: Vec<EventOverride> = c.overrides.iter().enumerate().map(|(i, o)| override_of(i, o)).collect();
        let inputs: Vec<_> = overrides.iter().map(occurrence::override_input).collect();
        match recurrence::expand(&occurrence::series_input(&event), &inputs, &range) {
            Ok(got) => {
                let starts: Vec<String> = got.iter().map(|i| i.start.vector_string()).collect();
                check(&mut failures, &c.name, "starts", &c.expected, &starts);
                if let Some(ends) = &c.expected_ends {
                    let got_ends: Vec<String> = got.iter().map(|i| i.end.vector_string()).collect();
                    check(&mut failures, &c.name, "ends", ends, &got_ends);
                }
                if let Some(ids) = &c.expected_ids {
                    let got_ids: Vec<Option<String>> = got.iter().map(|i| i.recurrence_id.clone()).collect();
                    check(&mut failures, &c.name, "recurrence ids", ids, &got_ids);
                }
            }
            Err(e) => failures.push(format!("{}: error {e}", c.name)),
        }
        if let Some(titles) = &c.expected_titles {
            match occurrence::materialize(&event, &overrides, &range, tz) {
                Ok(occs) => {
                    let got: Vec<String> = occs.iter().map(|o| o.title.clone()).collect();
                    check(&mut failures, &c.name, "titles", titles, &got);
                }
                Err(e) => failures.push(format!("{}: error {e}", c.name)),
            }
        }
    }
    assert!(failures.is_empty(), "{} vector check(s) failed:\n  {}", failures.len(), failures.join("\n  "));
}
