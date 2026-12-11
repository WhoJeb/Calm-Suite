//! Sync settings and progress, kept on this Mac only.
//!
//! - Server URL, the server's id and name for this Mac, the pull cursor and the
//!   last sync time live in `local_settings` (key/value) in the app database.
//! - The device token lives in a separate file, `sync-token`, in the app's data
//!   folder, readable only by you (mode 0600) — the same choice Calm Calendar
//!   made: not the Keychain, because debug builds are re-signed on every build
//!   and macOS would then ask for the login password each time.

use std::path::{Path, PathBuf};

use rusqlite::Connection;

use crate::db;
use crate::error::{AppError, AppResult};

pub const DEFAULT_SERVER_URL: &str = "http://127.0.0.1:8787";

pub const SERVER_URL: &str = "server_url";
/// The server's id for this Mac (from pairing), needed to revoke it.
pub const DEVICE_ID: &str = "server_device_id";
pub const DEVICE_NAME: &str = "device_name";
/// The Notes pull cursor (spec §9: `since`).
pub const CURSOR: &str = "notes_cursor";
/// The server URL the cursor belongs to.
pub const SYNCED_SERVER: &str = "synced_server";
pub const LAST_SYNCED_AT: &str = "last_synced_at";

pub fn get(conn: &Connection, key: &str) -> AppResult<Option<String>> {
    db::get_local(conn, key)
}

pub fn set(conn: &Connection, key: &str, value: &str) -> AppResult<()> {
    db::set_local(conn, key, value)
}

pub fn remove(conn: &Connection, key: &str) -> AppResult<()> {
    db::remove_local(conn, key)
}

pub fn server_url(conn: &Connection) -> AppResult<String> {
    Ok(get(conn, SERVER_URL)?.unwrap_or_else(|| DEFAULT_SERVER_URL.to_string()))
}

/// Tidy a typed server address: trim, add `http://` if no scheme, drop a trailing slash.
pub fn normalize_url(url: &str) -> AppResult<String> {
    let url = url.trim().trim_end_matches('/');
    if url.is_empty() {
        return Err(AppError::Invalid("enter the server address".into()));
    }
    let url = if url.contains("://") { url.to_string() } else { format!("http://{url}") };
    if !(url.starts_with("http://") || url.starts_with("https://")) || url.contains(char::is_whitespace) {
        return Err(AppError::Invalid(format!("'{url}' is not an http(s) address")));
    }
    Ok(url)
}

/// Pairing with `url`: if it is not the server this Mac last synced with,
/// forget the cursor and which files the server has, so everything is sent and
/// fetched again; and queue every local row, since that server has none of them.
pub fn begin_server(conn: &Connection, url: &str) -> AppResult<()> {
    if get(conn, SYNCED_SERVER)?.as_deref() != Some(url) {
        for k in [CURSOR, LAST_SYNCED_AT] {
            remove(conn, k)?;
        }
        conn.execute("DELETE FROM asset_uploads", [])?;
        if get(conn, SYNCED_SERVER)?.is_some() {
            requeue_everything(conn)?;
        }
        set(conn, SYNCED_SERVER, url)?;
    }
    set(conn, SERVER_URL, url)
}

/// A new server knows none of our rows: put every row in the outbox as a
/// create (base_version 0, all fields). Rows already waiting keep their entry.
/// (The first server ever needs nothing: every local change is in the outbox
/// from the moment it is made.)
fn requeue_everything(conn: &Connection) -> AppResult<()> {
    use crate::mutation::{Table, queue, Patch};
    for t in Table::ALL {
        conn.execute(&format!("UPDATE {} SET version = 0", t.name()), [])?;
        let ids = crate::mutation::ids_where(conn, t, "deleted_at IS NULL", &[])?;
        for id in ids {
            queue(conn, t, &id, "upsert", &Patch::new(), 0)?;
        }
    }
    Ok(())
}

/// This Mac's name as the server shows it: "ethans-mac (Calm Notes)".
pub fn device_name() -> String {
    let n = gethostname::gethostname().to_string_lossy().to_string();
    let n = n.trim_end_matches(".local").trim();
    format!("{} (Calm Notes)", if n.is_empty() { "Mac" } else { n })
}

/// The device token file.
#[derive(Debug, Clone)]
pub struct TokenStore {
    path: PathBuf,
}

impl TokenStore {
    pub fn new(dir: &Path) -> TokenStore {
        TokenStore { path: dir.join("sync-token") }
    }

    pub fn read(&self) -> Option<String> {
        std::fs::read_to_string(&self.path).ok().map(|s| s.trim().to_string()).filter(|s| !s.is_empty())
    }

    pub fn write(&self, token: &str) -> AppResult<()> {
        use std::io::Write;
        #[cfg(unix)]
        use std::os::unix::fs::{OpenOptionsExt, PermissionsExt};
        let io = |e: std::io::Error| AppError::Internal(format!("could not save the device token: {e}"));
        if let Some(dir) = self.path.parent() {
            std::fs::create_dir_all(dir).map_err(io)?;
        }
        let mut opts = std::fs::OpenOptions::new();
        opts.write(true).create(true).truncate(true);
        #[cfg(unix)]
        opts.mode(0o600);
        let mut f = opts.open(&self.path).map_err(io)?;
        #[cfg(unix)]
        f.set_permissions(std::fs::Permissions::from_mode(0o600)).map_err(io)?;
        f.write_all(token.as_bytes()).map_err(io)?;
        Ok(())
    }

    pub fn clear(&self) -> AppResult<()> {
        match std::fs::remove_file(&self.path) {
            Ok(()) => Ok(()),
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(()),
            Err(e) => Err(AppError::Internal(format!("could not remove the device token: {e}"))),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::mutation::{self, Mutation, Table, patch};

    #[test]
    fn urls_are_normalized() {
        assert_eq!(normalize_url(" 127.0.0.1:8787/ ").unwrap(), "http://127.0.0.1:8787");
        assert_eq!(normalize_url("https://tower.tail.ts.net").unwrap(), "https://tower.tail.ts.net");
        assert!(normalize_url("ftp://x").is_err());
        assert!(normalize_url("").is_err());
    }

    #[test]
    fn switching_servers_resets_progress_and_requeues_rows() {
        let mut conn = crate::db::open_in_memory().unwrap();
        begin_server(&conn, "http://a").unwrap();
        mutation::apply(&mut conn, &[Mutation::upsert(Table::Pages, "11111111-1111-4111-8111-111111111111", patch(serde_json::json!({"title": "x"})))]).unwrap();
        conn.execute("DELETE FROM outbox", []).unwrap(); // "pushed"
        set(&conn, CURSOR, "42").unwrap();
        begin_server(&conn, "http://a").unwrap();
        assert_eq!(get(&conn, CURSOR).unwrap().as_deref(), Some("42"), "same server keeps the cursor");
        assert_eq!(mutation::outbox_len(&conn).unwrap(), 0);
        begin_server(&conn, "http://b").unwrap();
        assert_eq!(get(&conn, CURSOR).unwrap(), None);
        assert_eq!(mutation::outbox_len(&conn).unwrap(), 1, "the new server gets every row");
        assert_eq!(server_url(&conn).unwrap(), "http://b");
    }

    #[test]
    fn token_file_is_private() {
        let dir = std::env::temp_dir().join(format!("calm-notes-token-{}", crate::mutation::new_id()));
        let store = TokenStore::new(&dir);
        assert_eq!(store.read(), None);
        store.write("secret").unwrap();
        assert_eq!(store.read().as_deref(), Some("secret"));
        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            assert_eq!(std::fs::metadata(dir.join("sync-token")).unwrap().permissions().mode() & 0o777, 0o600);
        }
        store.clear().unwrap();
        store.clear().unwrap();
        let _ = std::fs::remove_dir_all(dir);
    }
}
