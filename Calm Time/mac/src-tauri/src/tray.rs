//! The menu-bar item ("tray icon" in Tauri's words).
//!
//! It shows text only, no icon:
//!   `● 1:42 Calm Time API`  while a timer runs (hours:minutes, no seconds)
//!   `○ Calm Time`           when nothing runs
//!
//! Its menu: Stop (or Start last), the last 5 things tracked (click = start
//! that again), Open Calm Time, Quit.
//!
//! What to show is worked out by [`snapshot`] from the database (plain data,
//! testable); [`refresh`] pushes it to macOS, and only touches the menu when
//! it actually changed (rebuilding a menu while it's open would close it).

use std::collections::HashMap;

use rusqlite::Connection;
use tauri::menu::{IsMenuItem, Menu, MenuItem, PredefinedMenuItem};
use tauri::tray::TrayIconBuilder;
use tauri::{AppHandle, Manager, Runtime};

use crate::error::AppResult;
use crate::models::EntryView;
use crate::store;

pub const TRAY_ID: &str = "main";

/// One clickable line of the menu (in [`Snapshot::menu`], `None` = a separator).
#[derive(Debug, Clone, PartialEq)]
pub struct Line {
    pub id: String,
    pub label: String,
}

#[derive(Debug, Clone, PartialEq, Default)]
pub struct Snapshot {
    pub title: String,
    pub menu: Vec<Option<Line>>,
}

/// `h:mm` from seconds (minutes only, rounded down).
pub fn hmm(seconds: i64) -> String {
    let m = seconds.max(0) / 60;
    format!("{}:{:02}", m / 60, m % 60)
}

fn shorten(s: &str, max: usize) -> String {
    if s.chars().count() <= max {
        return s.to_string();
    }
    let cut: String = s.chars().take(max - 1).collect();
    format!("{}…", cut.trim_end())
}

/// The menu-bar title for the running entry (or none).
pub fn title_for(running: Option<&EntryView>, project_name: Option<&str>) -> String {
    match running {
        None => "○ Calm Time".into(),
        Some(e) => {
            let what = if !e.entry.description.trim().is_empty() {
                e.entry.description.trim()
            } else {
                project_name.unwrap_or("Running")
            };
            format!("● {} {}", hmm(e.duration_seconds), shorten(what, 28))
        }
    }
}

/// Everything the menu-bar item should show right now.
pub fn snapshot(conn: &Connection) -> AppResult<Snapshot> {
    let running = store::running(conn)?;
    let projects: HashMap<String, (String, String)> =
        store::list_projects(conn)?.into_iter().map(|p| (p.project.id.clone(), (p.project.glyph, p.project.name))).collect();
    let pname = |id: &Option<String>| id.as_ref().and_then(|i| projects.get(i)).map(|(_, n)| n.as_str());
    let title = title_for(running.as_ref(), running.as_ref().and_then(|e| pname(&e.entry.project_id)));

    let recent = store::recent(conn)?;
    let label = |desc: &str, project: &Option<String>| -> String {
        let p = project.as_ref().and_then(|i| projects.get(i)).map(|(g, n)| format!("{g} {n}"));
        match (desc.trim().is_empty(), p) {
            (false, Some(p)) => format!("{}  ·  {p}", shorten(desc.trim(), 36)),
            (false, None) => shorten(desc.trim(), 36),
            (true, Some(p)) => p,
            (true, None) => "(no description)".into(),
        }
    };
    let mut menu = Vec::new();
    match (&running, recent.first()) {
        (Some(e), _) => menu.push(Some(Line { id: "stop".into(), label: format!("Stop  ({})", hmm(e.duration_seconds)) })),
        (None, Some(r)) => menu.push(Some(Line { id: "start_last".into(), label: format!("Start last: {}", label(&r.description, &r.project_id)) })),
        (None, None) => {}
    }
    if !recent.is_empty() {
        menu.push(None);
        for (i, r) in recent.iter().take(5).enumerate() {
            menu.push(Some(Line { id: format!("recent:{i}"), label: label(&r.description, &r.project_id) }));
        }
    }
    menu.push(None);
    menu.push(Some(Line { id: "open".into(), label: "Open Calm Time".into() }));
    menu.push(Some(Line { id: "quit".into(), label: "Quit Calm Time".into() }));
    Ok(Snapshot { title, menu })
}

fn build_menu<R: Runtime>(app: &AppHandle<R>, lines: &[Option<Line>]) -> tauri::Result<Menu<R>> {
    let menu = Menu::new(app)?;
    for line in lines {
        match line {
            None => menu.append(&PredefinedMenuItem::separator(app)?)?,
            Some(l) => {
                let item = MenuItem::with_id(app, &l.id, &l.label, true, None::<&str>)?;
                menu.append(&item as &dyn IsMenuItem<R>)?;
            }
        }
    }
    Ok(menu)
}

/// Create the menu-bar item. Clicks go to `on_menu` (in `background.rs`).
pub fn create<R: Runtime>(app: &AppHandle<R>, on_menu: fn(&AppHandle<R>, &str)) -> tauri::Result<()> {
    let menu = build_menu(app, &[Some(Line { id: "open".into(), label: "Open Calm Time".into() })])?;
    TrayIconBuilder::with_id(TRAY_ID)
        .title("○ Calm Time")
        .tooltip("Calm Time")
        .menu(&menu)
        .show_menu_on_left_click(true)
        .on_menu_event(move |app, event| on_menu(app, event.id().as_ref()))
        .build(app)?;
    Ok(())
}

/// The last thing we showed, so we only touch macOS when something changed.
#[derive(Default)]
pub struct TrayCache {
    pub shown: Snapshot,
}

/// Bring the menu-bar item up to date.
pub fn refresh<R: Runtime>(app: &AppHandle<R>) {
    let state = app.state::<crate::commands::AppState>();
    let snap = match state.db.lock().map_err(|_| ()).and_then(|c| snapshot(&c).map_err(|e| eprintln!("tray: {e}"))) {
        Ok(s) => s,
        Err(()) => return,
    };
    let Some(tray) = app.tray_by_id(TRAY_ID) else { return };
    let Ok(mut cache) = state.tray.lock() else { return };
    if cache.shown.title != snap.title {
        let _ = tray.set_title(Some(&snap.title));
    }
    if cache.shown.menu != snap.menu {
        match build_menu(app, &snap.menu) {
            Ok(menu) => {
                let _ = tray.set_menu(Some(menu));
            }
            Err(e) => eprintln!("tray menu: {e}"),
        }
    }
    cache.shown = snap;
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::db;
    use crate::models::TimerInput;

    #[test]
    fn idle_title_and_menu() {
        let mut c = db::open_in_memory().unwrap();
        store::seed_if_empty(&mut c).unwrap();
        let s = snapshot(&c).unwrap();
        assert_eq!(s.title, "○ Calm Time");
        assert_eq!(s.menu.last().unwrap().as_ref().unwrap().id, "quit");

        let pid = store::list_projects(&c).unwrap()[0].project.id.clone();
        store::start_timer(&mut c, TimerInput { description: "Calm Time API".into(), project_id: Some(pid), ..Default::default() }, "mac_timer").unwrap();
        let s = snapshot(&c).unwrap();
        assert_eq!(s.title, "● 0:00 Calm Time API");
        assert_eq!(s.menu[0].as_ref().unwrap().id, "stop");
        assert_eq!(s.menu[2].as_ref().unwrap().label, "Calm Time API  ·  ■ Calm Time");
    }

    #[test]
    fn long_descriptions_are_shortened() {
        assert_eq!(shorten("abcdefghij", 6), "abcde…");
        assert_eq!(hmm(3600 + 42 * 60 + 59), "1:42");
    }
}
