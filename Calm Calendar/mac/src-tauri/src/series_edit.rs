//! Series edit: what "edit / delete this occurrence with scope this, following
//! or all" means. The editor only sends intent (which occurrence, which scope,
//! which fields changed); this module turns it into row mutations, which
//! `mutation::apply` then writes in one transaction.
//!
//! Pure: it reads nothing and writes nothing. Input is the series, its live
//! overrides and the request; output is a [`Plan`].
//!
//! Semantics:
//! - **this** — an override for the occurrence that stores only the fields
//!   that differ from the series; everything else is inherited, so later
//!   "all events" edits still reach it. A field changed back to the series'
//!   value is inherited again; an override left with no changes is removed.
//!   The repeat rule cannot change for one occurrence.
//! - **all** — the series changes. If the occurrence's start moved, the series
//!   start moves by the same wall-clock amount, and so do exdates and override
//!   recurrence ids. Day-based rule parts (BYDAY, BYMONTHDAY, BYMONTH) and
//!   UNTIL follow the move. A new rule (written relative to the occurrence's
//!   date, as the repeat picker does) is anchored at the first matching date on
//!   or after the (moved) series start. Overrides and exdates the new rule no
//!   longer generates are dropped (tombstoned), so no orphans remain. Explicit
//!   override times are kept as they are (they were placed on purpose), except
//!   when all-day changes for the series, which resets them.
//!   "Does not repeat" turns the series into a one-off at the edited
//!   occurrence's (new) time and drops its overrides.
//! - **following** — the series is split at the occurrence: the old series
//!   ends just before it (UNTIL, or a smaller COUNT), and a new series starts
//!   at it carrying the changes; overrides and exdates from it on move to the
//!   new series. On the first occurrence this is the same as **all**.
//! - The edited occurrence's own override gets the changed values too (the
//!   user saw and changed its effective values), then is normalised.
//! - Deletes: **this** adds an exdate (and removes its override), **following**
//!   ends the series before it, **all** tombstones the series (cascading).

use chrono::{Duration, NaiveDateTime};
use serde_json::json;

use crate::error::{AppError, AppResult};
use crate::event_time;
use crate::models::{Event, EventChanges, EventInput, EventOverride, OccurrenceDetail, Scope};
use crate::mutation::{self, Mutation, Patch, Table};
use crate::occurrence::{self, generator, series_duration};
use crate::recurrence::{self, Generator};

/// The mutations to apply, and which series now holds the edited occurrence.
#[derive(Debug, Clone)]
pub struct Plan {
    pub mutations: Vec<Mutation>,
    pub event_id: String,
}

/// The occurrence an edit or delete is aimed at.
#[derive(Debug, Clone)]
struct Target {
    rid: String,
    x: NaiveDateTime,
    ov: Option<EventOverride>,
}

fn p(s: &str) -> AppResult<NaiveDateTime> {
    Ok(event_time::parse_local(s)?)
}

fn fmt(n: NaiveDateTime, all_day: bool) -> String {
    event_time::format_naive(n, all_day)
}

fn live_overrides<'a>(series: &Event, overrides: &'a [EventOverride]) -> Vec<&'a EventOverride> {
    overrides.iter().filter(|o| o.deleted_at.is_none() && o.event_id == series.id).collect()
}

fn find_target(series: &Event, overrides: &[EventOverride], rid: Option<&str>, scope: Scope) -> AppResult<Option<Target>> {
    let Some(rid) = rid else {
        if scope != Scope::All {
            return Err(AppError::Invalid(format!(
                "scope '{}' needs the occurrence's recurrence id", scope_name(scope))));
        }
        return Ok(None);
    };
    if series.rrule.is_none() {
        return Err(AppError::Invalid("event does not repeat, so it has no occurrences to pick from".into()));
    }
    let rid = event_time::canonical(rid, series.all_day)
        .map_err(|_| AppError::Invalid(format!("'{rid}' is not a recurrence id")))?;
    let x = p(&rid)?;
    let ov = live_overrides(series, overrides).into_iter().find(|o| o.recurrence_id == rid).cloned();
    let generated = generator(series)?.is_some_and(|g| g.generates(x));
    let exdated = series.exdates.iter().any(|e| event_time::canonical(e, series.all_day).ok().as_deref() == Some(&rid));
    if (!generated && !ov.as_ref().is_some_and(|o| o.detached)) || exdated {
        return Err(AppError::NotFound(format!("event {} has no occurrence at {rid}", series.id)));
    }
    Ok(Some(Target { rid, x, ov }))
}

fn scope_name(s: Scope) -> &'static str {
    match s {
        Scope::This => "this",
        Scope::Following => "following",
        Scope::All => "all",
    }
}

// ---------------------------------------------------------------------------
// Validation and normalisation
// ---------------------------------------------------------------------------

/// Check a series row before it is written.
pub fn validate_series(e: &Event) -> AppResult<()> {
    if e.calendar_id.trim().is_empty() {
        return Err(AppError::Invalid("calendar is missing".into()));
    }
    let (s, en) = (p(&e.start)?, p(&e.end)?);
    if e.all_day {
        if e.timezone.is_some() || e.start.len() != 10 || e.end.len() != 10 {
            return Err(AppError::Invalid("all-day events store dates only and no time zone".into()));
        }
        if en <= s {
            return Err(AppError::Invalid("an all-day event's end date is exclusive and must be after its start".into()));
        }
    } else {
        event_time::parse_zone(e.timezone.as_deref().unwrap_or(""))?;
        if en < s {
            return Err(AppError::Invalid("event ends before it starts".into()));
        }
    }
    if let Some(r) = &e.rrule {
        recurrence::validate_rrule(r, &e.start, e.timezone.as_deref(), e.all_day)?;
    }
    Ok(())
}

fn clean_rule(r: Option<String>) -> Option<String> {
    r.map(|r| r.trim().trim_start_matches("RRULE:").to_string()).filter(|r| !r.is_empty())
}

/// Tidy a new event's input into a series row (canonical times, sorted reminders).
pub fn prepare_new(id: &str, input: EventInput) -> AppResult<Event> {
    let start = p(&input.start)?;
    let mut end = p(&input.end)?;
    let timezone = if input.all_day {
        end = event_time::exclusive_all_day_end(start.date(), end.date()).and_time(chrono::NaiveTime::MIN);
        None
    } else {
        Some(input.timezone.clone().unwrap_or_else(|| "UTC".into()))
    };
    let mut reminders = input.reminders;
    reminders.sort_unstable();
    reminders.dedup();
    let title = input.title.trim();
    let e = Event {
        id: id.into(), calendar_id: input.calendar_id,
        title: if title.is_empty() { "Untitled".into() } else { title.into() },
        description: input.description, location: input.location, all_day: input.all_day,
        start: fmt(start, input.all_day), end: fmt(end, input.all_day), timezone,
        rrule: clean_rule(input.rrule), exdates: vec![], label_ids: input.label_ids,
        attendees: input.attendees.into_iter().filter(|a| !a.name.trim().is_empty() || !a.email.trim().is_empty()).collect(),
        reminders, created_at: String::new(), updated_at: String::new(), version: 0, deleted_at: None,
    };
    validate_series(&e)?;
    Ok(e)
}

/// The changes for "the whole series" taken from a full input (update_event).
pub fn changes_from_input(input: EventInput) -> EventChanges {
    EventChanges {
        title: Some(input.title), description: Some(input.description), location: Some(input.location),
        calendar_id: Some(input.calendar_id), all_day: Some(input.all_day), start: Some(input.start),
        end: Some(input.end), timezone: input.timezone, rrule: Some(input.rrule),
        label_ids: Some(input.label_ids), attendees: Some(input.attendees), reminders: Some(input.reminders),
    }
}

/// Canonicalise the changes and drop every field equal to the occurrence's
/// current effective value. Returns the cleaned changes and the "after" state.
fn normalize(changes: &EventChanges, eff: &OccurrenceDetail) -> AppResult<(EventChanges, OccurrenceDetail)> {
    let mut c = changes.clone();
    let all_day = c.all_day.unwrap_or(eff.all_day);
    if let Some(t) = &c.title {
        let t = t.trim();
        c.title = Some(if t.is_empty() { "Untitled".into() } else { t.into() });
    }
    if let Some(cal) = &c.calendar_id {
        if cal.trim().is_empty() {
            return Err(AppError::Invalid("calendar is missing".into()));
        }
    }
    let start = event_time::canonical(c.start.as_deref().unwrap_or(&eff.start), all_day)?;
    let mut end = event_time::canonical(c.end.as_deref().unwrap_or(&eff.end), all_day)?;
    if all_day {
        let (s, e) = (event_time::parse_date(&start)?, event_time::parse_date(&end)?);
        end = event_time::format_date(event_time::exclusive_all_day_end(s, e));
    } else if p(&end)? < p(&start)? {
        return Err(AppError::Invalid("event ends before it starts".into()));
    }
    c.start = Some(start);
    c.end = Some(end);
    if let Some(z) = &c.timezone {
        event_time::parse_zone(z)?;
    }
    c.timezone = if all_day {
        None
    } else {
        match c.timezone.clone().or_else(|| eff.timezone.clone()) {
            Some(z) => Some(z),
            None => Some("UTC".into()), // all-day → timed without a zone given
        }
    };
    if let Some(r) = c.rrule.take() {
        c.rrule = Some(clean_rule(r));
    }
    if let Some(r) = &mut c.reminders {
        r.sort_unstable();
        r.dedup();
    }
    if let Some(a) = &mut c.attendees {
        a.retain(|a| !a.name.trim().is_empty() || !a.email.trim().is_empty());
    }

    // Drop what does not change.
    fn keep<T: PartialEq>(v: &mut Option<T>, cur: &T) {
        if v.as_ref() == Some(cur) {
            *v = None;
        }
    }
    keep(&mut c.title, &eff.title);
    keep(&mut c.description, &eff.description);
    keep(&mut c.location, &eff.location);
    keep(&mut c.calendar_id, &eff.calendar_id);
    keep(&mut c.all_day, &eff.all_day);
    keep(&mut c.start, &eff.start);
    keep(&mut c.end, &eff.end);
    if c.timezone == eff.timezone {
        c.timezone = None;
    }
    keep(&mut c.rrule, &eff.rrule);
    keep(&mut c.label_ids, &eff.label_ids);
    keep(&mut c.attendees, &eff.attendees);
    keep(&mut c.reminders, &eff.reminders);

    let mut after = eff.clone();
    if let Some(v) = &c.title { after.title = v.clone(); }
    if let Some(v) = &c.description { after.description = v.clone(); }
    if let Some(v) = &c.location { after.location = v.clone(); }
    if let Some(v) = &c.calendar_id { after.calendar_id = v.clone(); }
    if let Some(v) = c.all_day { after.all_day = v; }
    if let Some(v) = &c.start { after.start = v.clone(); }
    if let Some(v) = &c.end { after.end = v.clone(); }
    if c.timezone.is_some() || all_day { after.timezone = c.timezone.clone().filter(|_| !all_day); }
    if let Some(v) = &c.rrule { after.rrule = v.clone(); }
    if let Some(v) = &c.label_ids { after.label_ids = v.clone(); }
    if let Some(v) = &c.attendees { after.attendees = v.clone(); }
    if let Some(v) = &c.reminders { after.reminders = v.clone(); }
    if !all_day && after.timezone.is_none() {
        after.timezone = Some("UTC".into());
    }
    Ok((c, after))
}

/// Put changed values on an override (used for the edited occurrence itself).
fn put_changes(o: &mut EventOverride, c: &EventChanges, after: &OccurrenceDetail) {
    if let Some(v) = &c.title { o.title = Some(v.clone()); }
    if let Some(v) = &c.description { o.description = Some(v.clone()); }
    if let Some(v) = &c.location { o.location = Some(v.clone()); }
    if let Some(v) = &c.calendar_id { o.calendar_id = Some(v.clone()); }
    if let Some(v) = &c.label_ids { o.label_ids = Some(v.clone()); }
    if let Some(v) = &c.attendees { o.attendees = Some(v.clone()); }
    if let Some(v) = &c.reminders { o.reminders = Some(v.clone()); }
    if c.all_day.is_some() || c.start.is_some() || c.end.is_some() || c.timezone.is_some() {
        o.all_day = Some(after.all_day);
        o.timezone = after.timezone.clone();
        o.start = Some(after.start.clone());
        o.end = Some(after.end.clone());
    }
}

/// Clear every override field equal to what it would inherit from `series`.
fn normalize_override(o: &mut EventOverride, series: &Event) -> AppResult<()> {
    fn clear<T: PartialEq>(v: &mut Option<T>, inherited: &T) {
        if v.as_ref() == Some(inherited) {
            *v = None;
        }
    }
    clear(&mut o.title, &series.title);
    clear(&mut o.description, &series.description);
    clear(&mut o.location, &series.location);
    clear(&mut o.calendar_id, &series.calendar_id);
    clear(&mut o.label_ids, &series.label_ids);
    clear(&mut o.attendees, &series.attendees);
    clear(&mut o.reminders, &series.reminders);
    clear(&mut o.all_day, &series.all_day);
    let all_day = o.all_day.unwrap_or(series.all_day);
    if all_day || o.timezone == series.timezone {
        o.timezone = None;
    }
    if o.all_day.is_none() {
        // Same kind of time as the series: times equal to the pattern are inherited.
        let start = match &o.start { Some(s) => p(s)?, None => p(&o.recurrence_id)? };
        let inherited_end = fmt(start + series_duration(series)?, all_day);
        if o.start.as_deref() == Some(o.recurrence_id.as_str()) {
            o.start = None;
        }
        if o.end.as_deref() == Some(inherited_end.as_str()) {
            o.end = None;
        }
    }
    Ok(())
}

// ---------------------------------------------------------------------------
// Edits
// ---------------------------------------------------------------------------

/// Plan an edit. `rid` None means the series itself (or a one-off event).
pub fn plan_edit(series: &Event, overrides: &[EventOverride], rid: Option<&str>, scope: Scope, changes: &EventChanges) -> AppResult<Plan> {
    let target = find_target(series, overrides, rid, scope)?;
    let eff = occurrence::detail(series, target.as_ref().and_then(|t| t.ov.as_ref()), target.as_ref().map(|t| t.rid.as_str()))?;
    let (c, after) = normalize(changes, &eff)?;
    let unchanged = Plan { mutations: vec![], event_id: series.id.clone() };
    if c.is_empty() {
        return Ok(unchanged);
    }
    let ovs: Vec<EventOverride> = live_overrides(series, overrides).into_iter().cloned().collect();
    match (scope, target) {
        (Scope::This, Some(t)) => plan_this(series, &t, &c, &after),
        (Scope::Following, Some(t)) => {
            let k = generator(series)?.map(|g| g.count_before(t.x)).unwrap_or(0);
            if k == 0 {
                plan_all(series, &ovs, Some(&t), &c, &eff, &after)
            } else {
                plan_following(series, &ovs, &t, k, &c, &eff, &after)
            }
        }
        (_, t) => plan_all(series, &ovs, t.as_ref(), &c, &eff, &after),
    }
}

fn plan_this(series: &Event, t: &Target, c: &EventChanges, after: &OccurrenceDetail) -> AppResult<Plan> {
    if c.rrule.is_some() {
        return Err(AppError::Invalid("the repeat rule can only change for this and following events, or all events".into()));
    }
    let mut o = t.ov.clone().unwrap_or_else(|| EventOverride {
        id: mutation::new_id(), event_id: series.id.clone(), recurrence_id: t.rid.clone(),
        ..Default::default()
    });
    put_changes(&mut o, c, after);
    normalize_override(&mut o, series)?;
    let mutations = match (&t.ov, o.is_empty()) {
        (Some(old), true) => vec![Mutation::delete(Table::EventOverrides, &old.id, old.version)],
        (None, true) => vec![],
        (Some(old), false) => vec![Mutation::update(Table::EventOverrides, &old.id, old.version, mutation::fields_of(Table::EventOverrides, &o)?)],
        (None, false) => vec![Mutation::insert(Table::EventOverrides, &o.id, mutation::fields_of(Table::EventOverrides, &o)?)],
    };
    Ok(Plan { mutations, event_id: series.id.clone() })
}

/// The new state of a series and its overrides after an "all" edit.
struct Rewritten {
    series: Event,
    /// (original, new state or None = tombstone)
    overrides: Vec<(EventOverride, Option<EventOverride>)>,
}

fn rewrite_series(series: &Event, ovs: &[EventOverride], t: Option<&Target>, c: &EventChanges, eff: &OccurrenceDetail, after: &OccurrenceDetail) -> AppResult<Rewritten> {
    let mut s = series.clone();
    if let Some(v) = &c.title { s.title = v.clone(); }
    if let Some(v) = &c.description { s.description = v.clone(); }
    if let Some(v) = &c.location { s.location = v.clone(); }
    if let Some(v) = &c.calendar_id { s.calendar_id = v.clone(); }
    if let Some(v) = &c.label_ids { s.label_ids = v.clone(); }
    if let Some(v) = &c.attendees { s.attendees = v.clone(); }
    if let Some(v) = &c.reminders { s.reminders = v.clone(); }
    let all_day = c.all_day.unwrap_or(series.all_day);
    s.all_day = all_day;
    s.timezone = if all_day { None } else { c.timezone.clone().or_else(|| series.timezone.clone()).or_else(|| after.timezone.clone()) };

    // "Does not repeat": a one-off at the edited occurrence's new time.
    if c.rrule == Some(None) {
        s.rrule = None;
        s.exdates = vec![];
        s.start = after.start.clone();
        s.end = after.end.clone();
        validate_series(&s)?;
        return Ok(Rewritten { series: s, overrides: ovs.iter().map(|o| (o.clone(), None)).collect() });
    }

    let old_start = p(&series.start)?;
    let delta = match &c.start { Some(st) => p(st)? - p(&eff.start)?, None => Duration::zero() };
    let mut start = old_start + delta;
    if all_day {
        start = start.date().and_time(chrono::NaiveTime::MIN);
    }
    let duration = if c.start.is_some() || c.end.is_some() || c.all_day.is_some() {
        p(&after.end)? - p(&after.start)?
    } else {
        series_duration(series)?
    };
    let duration = if all_day { duration.max(Duration::days(1)) } else { duration.max(Duration::zero()) };

    s.rrule = match (&c.rrule, &series.rrule) {
        (Some(Some(r)), _) => {
            let explicit = recurrence::explicit_rule(r, p(&after.start)?.date());
            let g = Generator::new(&explicit, &fmt(start, all_day), s.timezone.as_deref(), all_day)?;
            start = g.first_on_or_after(start)
                .ok_or_else(|| AppError::Invalid("the new repeat rule has no occurrences".into()))?;
            Some(r.clone())
        }
        (_, Some(r)) => Some(recurrence::shift_rule(r, old_start, start, s.timezone.as_deref(), all_day)?),
        (_, None) => None,
    };
    s.start = fmt(start, all_day);
    s.end = fmt(start + duration, all_day);
    validate_series(&s)?;
    let shift = start - old_start;
    let g = generator(&s)?;
    let generates = |n: NaiveDateTime| g.as_ref().is_some_and(|g| g.generates(n));

    let mut exdates: Vec<String> = Vec::new();
    for ex in &series.exdates {
        let n = p(ex)? + shift;
        let n = p(&fmt(n, all_day))?;
        let f = fmt(n, all_day);
        if generates(n) && !exdates.contains(&f) {
            exdates.push(f);
        }
    }
    s.exdates = exdates;

    let mut out = Vec::new();
    for o in ovs {
        let n_rid = p(&fmt(p(&o.recurrence_id)? + shift, all_day))?;
        let mut n = o.clone();
        n.event_id = s.id.clone();
        n.recurrence_id = fmt(n_rid, all_day);
        if all_day != series.all_day {
            n.start = None;
            n.end = None;
            n.all_day = None;
            n.timezone = None;
        }
        if t.is_some_and(|t| t.rid == o.recurrence_id) {
            put_changes(&mut n, c, after);
        }
        normalize_override(&mut n, &s)?;
        let keep = (generates(n_rid) || o.detached) && !n.is_empty();
        out.push((o.clone(), keep.then_some(n)));
    }
    Ok(Rewritten { series: s, overrides: out })
}

fn override_mutations(rewritten: &Rewritten) -> AppResult<Vec<Mutation>> {
    let mut m = Vec::new();
    for (old, new) in &rewritten.overrides {
        match new {
            None => m.push(Mutation::delete(Table::EventOverrides, &old.id, old.version)),
            Some(n) => m.push(Mutation::update(Table::EventOverrides, &old.id, old.version, mutation::fields_of(Table::EventOverrides, n)?)),
        }
    }
    Ok(m)
}

fn plan_all(series: &Event, ovs: &[EventOverride], t: Option<&Target>, c: &EventChanges, eff: &OccurrenceDetail, after: &OccurrenceDetail) -> AppResult<Plan> {
    let r = rewrite_series(series, ovs, t, c, eff, after)?;
    let mut mutations = vec![Mutation::update(Table::Events, &series.id, series.version, mutation::fields_of(Table::Events, &r.series)?)];
    mutations.extend(override_mutations(&r)?);
    Ok(Plan { mutations, event_id: series.id.clone() })
}

/// The old series cut short before `t`, and the parts of it from `t` on.
fn split(series: &Event, ovs: &[EventOverride], t: &Target, k: usize) -> AppResult<(Event, Event, Vec<EventOverride>)> {
    let rule = series.rrule.clone().unwrap_or_default();
    let all_day = series.all_day;
    let before = |s: &str| p(s).map(|n| n < t.x);
    let mut old = series.clone();
    old.rrule = Some(recurrence::end_before(&rule, t.x, k, all_day));
    old.exdates = series.exdates.iter().filter(|e| before(e).unwrap_or(true)).cloned().collect();
    validate_series(&old)?;

    let mut rest = series.clone();
    rest.id = mutation::new_id();
    rest.start = t.rid.clone();
    rest.end = fmt(t.x + series_duration(series)?, all_day);
    rest.rrule = Some(recurrence::rest_from(&rule, k));
    rest.exdates = series.exdates.iter().filter(|e| !before(e).unwrap_or(true)).cloned().collect();
    let rest_ovs = ovs.iter().filter(|o| !before(&o.recurrence_id).unwrap_or(true)).cloned().collect();
    Ok((old, rest, rest_ovs))
}

fn plan_following(series: &Event, ovs: &[EventOverride], t: &Target, k: usize, c: &EventChanges, eff: &OccurrenceDetail, after: &OccurrenceDetail) -> AppResult<Plan> {
    let (old, rest, rest_ovs) = split(series, ovs, t, k)?;
    let r = rewrite_series(&rest, &rest_ovs, Some(t), c, eff, after)?;
    let mut mutations = vec![
        Mutation::update(Table::Events, &series.id, series.version, mutation::fields_of(Table::Events, &old)?),
        Mutation::insert(Table::Events, &r.series.id, mutation::fields_of(Table::Events, &r.series)?),
    ];
    mutations.extend(override_mutations(&r)?);
    Ok(Plan { mutations, event_id: r.series.id.clone() })
}

// ---------------------------------------------------------------------------
// Deletes
// ---------------------------------------------------------------------------

pub fn plan_delete(series: &Event, overrides: &[EventOverride], rid: Option<&str>, scope: Scope) -> AppResult<Plan> {
    let target = find_target(series, overrides, rid, scope)?;
    let delete_all = || Plan { mutations: vec![Mutation::delete(Table::Events, &series.id, series.version)], event_id: series.id.clone() };
    let Some(t) = target else { return Ok(delete_all()) };
    match scope {
        Scope::All => Ok(delete_all()),
        Scope::This => {
            let mut exdates = series.exdates.clone();
            exdates.push(t.rid.clone());
            let mut patch = Patch::new();
            patch.insert("exdates".into(), json!(exdates));
            let mut mutations = vec![Mutation::update(Table::Events, &series.id, series.version, patch)];
            if let Some(o) = &t.ov {
                mutations.push(Mutation::delete(Table::EventOverrides, &o.id, o.version));
            }
            Ok(Plan { mutations, event_id: series.id.clone() })
        }
        Scope::Following => {
            let k = generator(series)?.map(|g| g.count_before(t.x)).unwrap_or(0);
            if k == 0 {
                return Ok(delete_all());
            }
            let ovs: Vec<EventOverride> = live_overrides(series, overrides).into_iter().cloned().collect();
            let (old, _, rest_ovs) = split(series, &ovs, &t, k)?;
            let mut mutations = vec![Mutation::update(Table::Events, &series.id, series.version, mutation::fields_of(Table::Events, &old)?)];
            mutations.extend(rest_ovs.iter().map(|o| Mutation::delete(Table::EventOverrides, &o.id, o.version)));
            Ok(Plan { mutations, event_id: series.id.clone() })
        }
    }
}
