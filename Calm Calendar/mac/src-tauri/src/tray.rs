//! The menu-bar item: a monochrome calendar glyph (a template image, so macOS
//! tints it for light/dark menu bars) with a menu:
//!
//! ```text
//! 09:00 ■ Standup          ← today's next events (up to 5); click opens that event
//! All day ● Holiday
//! ─────────────
//! Open Calm Calendar
//! Sync now
//! ─────────────
//! Quit Calm Calendar
//! ```
//!
//! The menu is rebuilt whenever the reminder schedule is rebuilt (after every
//! local write, sync pull, zone change, and at least every 5 minutes), so
//! finished events drop off during the day.
//!
//! Opening an occurrence (a tray line, or a clicked reminder notification)
//! shows and focuses the window, then emits [`OPEN_OCCURRENCE`] with an
//! [`OpenTarget`]; the UI jumps to that date and opens the editor.

use chrono::{Duration, NaiveDateTime};
use serde::Serialize;
use chrono_tz::Tz;
use rusqlite::Connection;
use tauri::image::Image;
use tauri::menu::{Menu, MenuItem, PredefinedMenuItem};
use tauri::tray::TrayIconBuilder;
use tauri::{AppHandle, Emitter, Manager, Runtime};

use crate::error::AppResult;
use crate::event_time;
use crate::store;

pub const TRAY_ID: &str = "calm-tray";
pub const MAX_ITEMS: usize = 5;
/// App event asking the UI to show one occurrence in the editor.
pub const OPEN_OCCURRENCE: &str = "open-occurrence";

/// Which occurrence to open: the `open-occurrence` event's payload.
#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct OpenTarget {
    pub event_id: String,
    /// None for one-off events.
    pub recurrence_id: Option<String>,
    /// The day to show ("YYYY-MM-DD", in this Mac's zone).
    pub date: String,
}

/// One "today" line of the menu.
#[derive(Debug, Clone, PartialEq)]
pub struct TrayLine {
    pub label: String,
    pub target: OpenTarget,
}

/// The menu item id of a tray line, `event:<i>|<event_id>|<recurrence_id>|<date>`
/// (`i` keeps ids unique; `|` appears in none of the parts). Reminder
/// notifications use the same form as their identifier, with the reminder's
/// minutes as `i`.
pub fn item_id(i: impl std::fmt::Display, t: &OpenTarget) -> String {
    format!("event:{i}|{}|{}|{}", t.event_id, t.recurrence_id.as_deref().unwrap_or(""), t.date)
}

/// The occurrence behind a tray line's menu item id.
pub fn parse_item_id(id: &str) -> Option<OpenTarget> {
    let rest = id.strip_prefix("event:")?;
    let mut parts = rest.split('|');
    let (_index, event_id, rid, date) = (parts.next()?, parts.next()?, parts.next()?, parts.next()?);
    if event_id.is_empty() || parts.next().is_some() {
        return None;
    }
    Some(OpenTarget {
        event_id: event_id.to_string(),
        recurrence_id: (!rid.is_empty()).then(|| rid.to_string()),
        date: date.to_string(),
    })
}

/// Today's events that have not ended yet at `now` (wall-clock in `tz`), at
/// most `limit`: all-day ones first, then by start. Hidden calendars are left
/// out, as in the app.
pub fn today_lines(conn: &Connection, now: NaiveDateTime, tz: Tz, limit: usize) -> AppResult<Vec<TrayLine>> {
    let day = now.date();
    let from = event_time::format_date(day);
    let to = event_time::format_date(day + Duration::days(1));
    let glyphs: std::collections::HashMap<String, String> =
        store::list_calendars(conn)?.into_iter().map(|c| (c.id, c.glyph)).collect();
    let now_s = event_time::format_wall(now);
    let mut out = Vec::new();
    for o in store::get_occurrences(conn, &from, &to, tz.name())? {
        if !o.all_day && o.end.as_str() <= now_s.as_str() && o.start.as_str() < now_s.as_str() {
            continue; // already over
        }
        let glyph = glyphs.get(&o.calendar_id).cloned().unwrap_or_default();
        let when = if o.all_day {
            "All day".to_string()
        } else if o.start.as_str() < from.as_str() {
            "Ongoing".to_string() // started yesterday
        } else {
            o.start.get(11..16).unwrap_or("").to_string()
        };
        let mut title: String = o.title.chars().take(40).collect();
        if o.title.chars().count() > 40 {
            title.push('…');
        }
        // An event that started yesterday opens on today, where it is listed.
        let date = if o.start.as_str() < from.as_str() { from.clone() } else { o.start.get(..10).unwrap_or(&from).to_string() };
        let target = OpenTarget { event_id: o.event_id, recurrence_id: o.recurrence_id, date };
        out.push(TrayLine { label: format!("{when} {glyph} {title}"), target });
        if out.len() == limit {
            break;
        }
    }
    Ok(out)
}

/// A 36×36 monochrome calendar glyph (alpha only: a template image).
pub fn icon() -> Image<'static> {
    const N: usize = 36;
    let mut px = vec![0u8; N * N * 4];
    let mut set = |x: usize, y: usize| {
        let i = (y * N + x) * 4;
        px[i + 3] = 255;
    };
    let (l, r, t, b) = (5, 30, 8, 31); // outline box, inclusive
    for x in l..=r {
        for y in t..=b {
            let edge = x <= l + 2 || x >= r - 2 || y >= b - 2;
            let band = y <= t + 5;
            if edge || band {
                set(x, y);
            }
        }
    }
    // Binder rings above the band.
    for x in [11usize, 12, 13, 22, 23, 24] {
        for y in 4..=10 {
            set(x, y);
        }
    }
    // A 3×2 grid of day dots.
    for (cx, cy) in [(11, 19), (17, 19), (23, 19), (11, 25), (17, 25)] {
        for dx in 0..3 {
            for dy in 0..3 {
                set(cx + dx - 1, cy + dy - 1);
            }
        }
    }
    Image::new_owned(px, N as u32, N as u32)
}

/// Build the menu for the current day.
pub fn menu<R: Runtime>(app: &AppHandle<R>, lines: &[TrayLine]) -> tauri::Result<Menu<R>> {
    let menu = Menu::new(app)?;
    if lines.is_empty() {
        menu.append(&MenuItem::with_id(app, "none", "Nothing else today", false, None::<&str>)?)?;
    }
    for (i, l) in lines.iter().enumerate() {
        menu.append(&MenuItem::with_id(app, item_id(i, &l.target), &l.label, true, None::<&str>)?)?;
    }
    menu.append(&PredefinedMenuItem::separator(app)?)?;
    menu.append(&MenuItem::with_id(app, "open", "Open Calm Calendar", true, None::<&str>)?)?;
    menu.append(&MenuItem::with_id(app, "sync", "Sync now", true, None::<&str>)?)?;
    menu.append(&PredefinedMenuItem::separator(app)?)?;
    menu.append(&MenuItem::with_id(app, "quit", "Quit Calm Calendar", true, Some("CmdOrCtrl+Q"))?)?;
    Ok(menu)
}

/// Show and focus the main window.
pub fn open_main<R: Runtime>(app: &AppHandle<R>) {
    if let Some(w) = app.get_webview_window("main") {
        let _ = w.unminimize();
        let _ = w.show();
        let _ = w.set_focus();
    }
}

/// Show the window, then ask the UI to open `target` in the editor.
pub fn open_occurrence<R: Runtime>(app: &AppHandle<R>, target: &OpenTarget) {
    open_main(app);
    if let Err(e) = app.emit_to("main", OPEN_OCCURRENCE, target) {
        eprintln!("tray: could not open the event: {e}");
    }
}

/// Create the tray icon. `on_sync` runs for "Sync now".
pub fn create<R: Runtime>(app: &AppHandle<R>, on_sync: impl Fn() + Send + Sync + 'static) -> tauri::Result<()> {
    let initial = menu(app, &[])?;
    TrayIconBuilder::with_id(TRAY_ID)
        .icon_templated(icon())
        .tooltip("Calm Calendar")
        .menu(&initial)
        .show_menu_on_left_click(true)
        .on_menu_event(move |app, ev| match ev.id().as_ref() {
            "open" => open_main(app),
            "sync" => on_sync(),
            "quit" => app.exit(0),
            id if id.starts_with("event:") => match parse_item_id(id) {
                Some(t) => open_occurrence(app, &t),
                None => open_main(app),
            },
            _ => {}
        })
        .build(app)?;
    Ok(())
}

/// Rebuild the tray menu from the database.
pub fn refresh<R: Runtime>(app: &AppHandle<R>, conn: &Connection) {
    let tz = store::local_zone();
    let now = chrono::Utc::now().with_timezone(&tz).naive_local();
    let lines = match today_lines(conn, now, tz, MAX_ITEMS) {
        Ok(l) => l,
        Err(e) => {
            eprintln!("tray: {e}");
            return;
        }
    };
    let Some(tray) = app.tray_by_id(TRAY_ID) else { return };
    match menu(app, &lines) {
        Ok(m) => {
            let _ = tray.set_menu(Some(m));
        }
        Err(e) => eprintln!("tray: {e}"),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::db;
    use crate::models::*;

    #[test]
    fn today_lines_lists_whats_left_of_today() {
        let mut conn = db::open_in_memory().unwrap();
        let c = store::create_calendar(&mut conn, CalendarInput {
            name: "Work".into(), colour: "#333333".into(), glyph: "■".into(), sort_order: None, default_reminders: vec![], hidden: false,
        }).unwrap();
        let mk = |conn: &mut Connection, title: &str, s: &str, e: &str, all_day: bool| {
            store::create_event(conn, EventInput {
                calendar_id: c.id.clone(), title: title.into(), description: String::new(), location: String::new(), all_day,
                start: s.into(), end: e.into(), timezone: (!all_day).then(|| "Europe/London".into()), rrule: None,
                exdates: vec![], label_ids: vec![], attendees: vec![], reminders: vec![],
            }).unwrap();
        };
        mk(&mut conn, "Done already", "2027-01-04T08:00", "2027-01-04T08:30", false);
        mk(&mut conn, "Standup", "2027-01-04T09:00", "2027-01-04T09:15", false);
        mk(&mut conn, "Lunch", "2027-01-04T12:30", "2027-01-04T13:30", false);
        mk(&mut conn, "Holiday", "2027-01-04", "2027-01-05", true);
        mk(&mut conn, "Tomorrow", "2027-01-05T09:00", "2027-01-05T10:00", false);
        let now = event_time::parse_local("2027-01-04T09:05:00").unwrap();
        let lines = today_lines(&conn, now, Tz::Europe__London, 5).unwrap();
        let labels: Vec<&str> = lines.iter().map(|l| l.label.as_str()).collect();
        assert_eq!(labels, vec!["All day ■ Holiday", "09:00 ■ Standup", "12:30 ■ Lunch"]);
        assert_eq!(today_lines(&conn, now, Tz::Europe__London, 2).unwrap().len(), 2);
        assert_eq!(lines[1].target.date, "2027-01-04");
        assert_eq!(lines[1].target.recurrence_id, None);
    }

    #[test]
    fn item_ids_carry_the_occurrence() {
        let t = OpenTarget { event_id: "e-1".into(), recurrence_id: Some("2027-01-04T09:00:00".into()), date: "2027-01-04".into() };
        assert_eq!(parse_item_id(&item_id(3, &t)), Some(t.clone()));
        let one_off = OpenTarget { recurrence_id: None, ..t };
        assert_eq!(parse_item_id(&item_id(0, &one_off)), Some(one_off));
        assert_eq!(parse_item_id("open"), None);
        assert_eq!(parse_item_id("event:0||x|2027-01-04"), None);
    }

    #[test]
    fn icon_is_a_template_sized_image() {
        let i = icon();
        assert_eq!((i.width(), i.height()), (36, 36));
        assert!(i.rgba().chunks(4).any(|p| p[3] == 255));
        assert!(i.rgba().chunks(4).all(|p| p[0] == 0 && p[1] == 0 && p[2] == 0));
    }
}
