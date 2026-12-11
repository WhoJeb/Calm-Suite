//! Reading a series: expand it (via `recurrence`) and give every occurrence its
//! effective fields, i.e. the series' fields with the override's changed
//! fields on top. Pure: no SQLite.

use chrono::Duration;
use chrono_tz::Tz;

use crate::error::{AppError, AppResult};
use crate::event_time;
use crate::models::{Event, EventOverride, Occurrence, OccurrenceDetail};
use crate::recurrence::{self, Generator, OverrideInput, Range, SeriesInput};

pub fn series_input(e: &Event) -> SeriesInput {
    SeriesInput {
        start: e.start.clone(), end: e.end.clone(), timezone: e.timezone.clone(),
        all_day: e.all_day, rrule: e.rrule.clone(), exdates: e.exdates.clone(),
    }
}

pub fn override_input(o: &EventOverride) -> OverrideInput {
    OverrideInput {
        recurrence_id: o.recurrence_id.clone(), start: o.start.clone(), end: o.end.clone(),
        all_day: o.all_day, timezone: o.timezone.clone(), cancelled: o.cancelled, detached: o.detached,
    }
}

/// The series' rule generator (None for one-off events).
pub fn generator(e: &Event) -> AppResult<Option<Generator>> {
    match e.rrule.as_deref() {
        Some(r) => Ok(Some(Generator::new(r, &e.start, e.timezone.as_deref(), e.all_day)?)),
        None => Ok(None),
    }
}

/// Wall-clock duration of the series (at least one day for all-day events).
pub fn series_duration(e: &Event) -> AppResult<Duration> {
    let d = event_time::wall_duration(event_time::parse_local(&e.start)?, event_time::parse_local(&e.end)?);
    Ok(if e.all_day { d.max(Duration::days(1)) } else { d })
}

/// Occurrences of one series overlapping `range`, with overrides applied.
pub fn materialize(e: &Event, overrides: &[EventOverride], range: &Range, viewer: Tz) -> AppResult<Vec<Occurrence>> {
    let live: Vec<&EventOverride> = overrides.iter().filter(|o| o.deleted_at.is_none() && o.event_id == e.id).collect();
    let inputs: Vec<OverrideInput> = live.iter().map(|o| override_input(o)).collect();
    let instances = recurrence::expand(&series_input(e), &inputs, range)?;
    Ok(instances
        .into_iter()
        .map(|inst| {
            let ov = inst.recurrence_id.as_ref().and_then(|rid| live.iter().find(|o| &o.recurrence_id == rid)).copied();
            let ov = ov.filter(|_| inst.overridden);
            Occurrence {
                event_id: e.id.clone(),
                calendar_id: ov.and_then(|o| o.calendar_id.clone()).unwrap_or_else(|| e.calendar_id.clone()),
                recurrence_id: inst.recurrence_id.clone(),
                title: ov.and_then(|o| o.title.clone()).unwrap_or_else(|| e.title.clone()),
                description: ov.and_then(|o| o.description.clone()).unwrap_or_else(|| e.description.clone()),
                location: ov.and_then(|o| o.location.clone()).unwrap_or_else(|| e.location.clone()),
                all_day: inst.start.is_date(),
                start: inst.start.in_zone_string(viewer),
                end: inst.end.in_zone_string(viewer),
                event_start: inst.start.local_string(),
                event_end: inst.end.local_string(),
                timezone: if inst.start.is_date() { None } else { ov.and_then(|o| o.timezone.clone()).or_else(|| e.timezone.clone()) },
                is_recurring: e.rrule.is_some(),
                overridden: inst.overridden,
                label_ids: ov.and_then(|o| o.label_ids.clone()).unwrap_or_else(|| e.label_ids.clone()),
            }
        })
        .collect())
}

/// The effective fields of one occurrence (`recurrence_id` None = a one-off
/// event, or the series itself). Does not check that the id belongs to the
/// series; `series_edit` does that.
pub fn detail(e: &Event, ov: Option<&EventOverride>, recurrence_id: Option<&str>) -> AppResult<OccurrenceDetail> {
    let all_day = ov.and_then(|o| o.all_day).unwrap_or(e.all_day);
    let timezone = if all_day { None } else { ov.and_then(|o| o.timezone.clone()).or_else(|| e.timezone.clone()) };
    let (start, end) = match recurrence_id {
        None => (e.start.clone(), e.end.clone()),
        Some(rid) => {
            let dur = series_duration(e)?;
            let s = match ov.and_then(|o| o.start.as_deref()) {
                Some(s) => event_time::parse_local(s)?,
                None => event_time::parse_local(rid)?,
            };
            let mut en = match ov.and_then(|o| o.end.as_deref()) {
                Some(x) => event_time::parse_local(x)?,
                None => s + dur,
            };
            if all_day {
                en = event_time::exclusive_all_day_end(s.date(), en.date()).and_time(chrono::NaiveTime::MIN);
            }
            (event_time::format_naive(s, all_day), event_time::format_naive(en.max(s), all_day))
        }
    };
    let is_first = match (recurrence_id, generator(e)?) {
        (Some(rid), Some(g)) => {
            let x = event_time::parse_local(rid)?;
            g.count_before(x) == 0
        }
        _ => true,
    };
    if recurrence_id.is_some() && e.rrule.is_none() {
        return Err(AppError::Invalid("event does not repeat".into()));
    }
    Ok(OccurrenceDetail {
        event_id: e.id.clone(),
        recurrence_id: recurrence_id.map(str::to_string),
        calendar_id: ov.and_then(|o| o.calendar_id.clone()).unwrap_or_else(|| e.calendar_id.clone()),
        title: ov.and_then(|o| o.title.clone()).unwrap_or_else(|| e.title.clone()),
        description: ov.and_then(|o| o.description.clone()).unwrap_or_else(|| e.description.clone()),
        location: ov.and_then(|o| o.location.clone()).unwrap_or_else(|| e.location.clone()),
        all_day,
        start,
        end,
        timezone,
        rrule: e.rrule.clone(),
        label_ids: ov.and_then(|o| o.label_ids.clone()).unwrap_or_else(|| e.label_ids.clone()),
        attendees: ov.and_then(|o| o.attendees.clone()).unwrap_or_else(|| e.attendees.clone()),
        reminders: ov.and_then(|o| o.reminders.clone()).unwrap_or_else(|| e.reminders.clone()),
        is_recurring: e.rrule.is_some(),
        is_first,
        overridden: ov.is_some(),
    })
}
