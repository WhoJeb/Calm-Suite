//! Sync settings and progress, kept on this Mac only.
//!
//! - Server URL, device id/name, pull cursor and first-sync flags live in the
//!   `sync_state` table of the app database (key/value).
//! - The device token lives in a separate file, `sync-token`, in the app's
//!   data folder, readable only by you (mode 0600). Not the Keychain: debug
//!   builds are re-signed on every build, and macOS would then ask for the
//!   login password each time the app reads its own Keychain item.

use std::path::{Path, PathBuf};

use rusqlite::{Connection, OptionalExtension};

use crate::error::{AppError, AppResult};

pub const DEFAULT_SERVER_URL: &str = "http://127.0.0.1:8787";

pub const SERVER_URL: &str = "server_url";
pub const DEVICE_ID: &str = "device_id";
pub const DEVICE_NAME: &str = "device_name";
/// Pull cursor (opaque string from the server).
pub const CURSOR: &str = "cursor";
/// The server URL the cursor and first-sync flags below belong to.
pub const SYNCED_SERVER: &str = "synced_server";
/// The outbox was rebuilt from the rows before the first push (see
/// `mutation::rederive_outbox`).
pub const OUTBOX_REDERIVED: &str = "outbox_rederived";
/// The first-sync seed rule has run.
pub const SEED_RESOLVED: &str = "seed_resolved";
pub const LAST_SYNCED_AT: &str = "last_synced_at";

pub fn get(conn: &Connection, key: &str) -> AppResult<Option<String>> {
    Ok(conn.query_row("SELECT value FROM sync_state WHERE key = ?1", [key], |r| r.get(0)).optional()?)
}

pub fn set(conn: &Connection, key: &str, value: &str) -> AppResult<()> {
    conn.execute(
        "INSERT INTO sync_state (key, value) VALUES (?1, ?2) ON CONFLICT(key) DO UPDATE SET value = excluded.value",
        [key, value],
    )?;
    Ok(())
}

pub fn remove(conn: &Connection, key: &str) -> AppResult<()> {
    conn.execute("DELETE FROM sync_state WHERE key = ?1", [key])?;
    Ok(())
}

pub fn server_url(conn: &Connection) -> AppResult<String> {
    Ok(get(conn, SERVER_URL)?.unwrap_or_else(|| DEFAULT_SERVER_URL.to_string()))
}

/// Tidy a typed server address: trim, add `http://` if no scheme, drop a
/// trailing slash.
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
/// forget the cursor and first-sync flags, so everything is sent and fetched
/// again.
pub fn begin_server(conn: &Connection, url: &str) -> AppResult<()> {
    if get(conn, SYNCED_SERVER)?.as_deref() != Some(url) {
        for k in [CURSOR, OUTBOX_REDERIVED, SEED_RESOLVED, LAST_SYNCED_AT] {
            remove(conn, k)?;
        }
        set(conn, SYNCED_SERVER, url)?;
    }
    set(conn, SERVER_URL, url)
}

/// This Mac's name as shown on the server ("ethans-mac", without ".local").
pub fn device_name() -> String {
    let n = gethostname::gethostname().to_string_lossy().to_string();
    let n = n.trim_end_matches(".local").trim();
    if n.is_empty() { "Mac".into() } else { n.to_string() }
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

    pub fn path(&self) -> &Path {
        &self.path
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

    #[test]
    fn urls_are_normalized() {
        assert_eq!(normalize_url(" 127.0.0.1:8787/ ").unwrap(), "http://127.0.0.1:8787");
        assert_eq!(normalize_url("https://tower.tail.ts.net").unwrap(), "https://tower.tail.ts.net");
        assert!(normalize_url("ftp://x").is_err());
        assert!(normalize_url("").is_err());
    }

    #[test]
    fn a_new_server_resets_progress() {
        let conn = crate::db::open_in_memory().unwrap();
        begin_server(&conn, "http://a").unwrap();
        set(&conn, CURSOR, "42").unwrap();
        begin_server(&conn, "http://a").unwrap();
        assert_eq!(get(&conn, CURSOR).unwrap().as_deref(), Some("42"), "same server keeps the cursor");
        begin_server(&conn, "http://b").unwrap();
        assert_eq!(get(&conn, CURSOR).unwrap(), None);
        assert_eq!(server_url(&conn).unwrap(), "http://b");
    }

    #[test]
    fn token_file_is_private() {
        let dir = std::env::temp_dir().join(format!("calm-token-test-{}", crate::mutation::new_id()));
        let store = TokenStore::new(&dir);
        assert_eq!(store.read(), None);
        store.write("secret").unwrap();
        assert_eq!(store.read().as_deref(), Some("secret"));
        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            assert_eq!(std::fs::metadata(store.path()).unwrap().permissions().mode() & 0o777, 0o600);
        }
        store.clear().unwrap();
        store.clear().unwrap();
        assert_eq!(store.read(), None);
        let _ = std::fs::remove_dir_all(dir);
    }
}
