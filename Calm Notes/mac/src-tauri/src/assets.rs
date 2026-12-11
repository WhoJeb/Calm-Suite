//! Images and files on this Mac (spec §9 "assets").
//!
//! An asset is stored once, as a file named by the SHA-256 of its bytes, under
//! `<app data>/assets/ab/abcdef…` (sharded by the first two hex characters,
//! like the server). Blocks and covers refer to it by that hash. Why a hash:
//! the same picture pasted twice is one file, and a damaged download can be
//! told apart from the real thing.
//!
//! - Pasting/dropping an image: [`store`] writes the file and an `assets` row
//!   (filename, size, type) through the mutation path, so it syncs.
//! - Before a push, the sync round uploads every file a waiting change refers
//!   to (`sync::round`), so the server never holds a block whose image it lacks.
//! - Showing an image: the web view asks for `calm-asset://localhost/<sha256>`;
//!   `lib.rs` answers from this cache, fetching it from the server first if
//!   another device added it.

use std::path::{Path, PathBuf};

use rusqlite::Connection;
use serde::Serialize;
use serde_json::json;
use sha2::{Digest, Sha256};

use crate::error::{AppError, AppResult};
use crate::mutation::{self, Mutation, Table, new_id, patch};

/// Files larger than this are refused (the server's limit too).
pub const MAX_BYTES: usize = 50 * 1024 * 1024;

#[derive(Debug, Clone)]
pub struct AssetCache {
    dir: PathBuf,
}

pub fn sha256_hex(bytes: &[u8]) -> String {
    let digest = Sha256::digest(bytes);
    digest.iter().map(|b| format!("{b:02x}")).collect()
}

pub fn is_sha256(s: &str) -> bool {
    s.len() == 64 && s.chars().all(|c| c.is_ascii_digit() || ('a'..='f').contains(&c))
}

/// The file type from its first bytes, else from the name the user gave it.
pub fn sniff_mime(bytes: &[u8], filename: &str, declared: Option<&str>) -> String {
    let head = &bytes[..bytes.len().min(16)];
    let by_magic = if head.starts_with(b"\x89PNG\r\n\x1a\n") {
        Some("image/png")
    } else if head.starts_with(b"\xff\xd8\xff") {
        Some("image/jpeg")
    } else if head.starts_with(b"GIF87a") || head.starts_with(b"GIF89a") {
        Some("image/gif")
    } else if head.len() >= 12 && &head[..4] == b"RIFF" && &head[8..12] == b"WEBP" {
        Some("image/webp")
    } else if head.starts_with(b"%PDF") {
        Some("application/pdf")
    } else {
        None
    };
    if let Some(m) = by_magic {
        return m.into();
    }
    if let Some(d) = declared.filter(|d| !d.trim().is_empty()) {
        return d.trim().to_string();
    }
    let ext = Path::new(filename).extension().and_then(|e| e.to_str()).unwrap_or("").to_ascii_lowercase();
    match ext.as_str() {
        "svg" => "image/svg+xml",
        "txt" | "md" => "text/plain",
        _ => "application/octet-stream",
    }
    .into()
}

impl AssetCache {
    pub fn new(data_dir: &Path) -> AssetCache {
        AssetCache { dir: data_dir.join("assets") }
    }

    pub fn path_for(&self, sha: &str) -> PathBuf {
        self.dir.join(&sha[..2]).join(sha)
    }

    pub fn has(&self, sha: &str) -> bool {
        is_sha256(sha) && self.path_for(sha).is_file()
    }

    pub fn read(&self, sha: &str) -> Option<Vec<u8>> {
        if !is_sha256(sha) {
            return None;
        }
        std::fs::read(self.path_for(sha)).ok()
    }

    /// Write bytes under their hash (atomic: temp file then rename). Returns the hash.
    pub fn write(&self, bytes: &[u8]) -> AppResult<String> {
        let sha = sha256_hex(bytes);
        let path = self.path_for(&sha);
        if path.is_file() {
            return Ok(sha);
        }
        let io = |e: std::io::Error| AppError::Internal(format!("could not save the file: {e}"));
        std::fs::create_dir_all(path.parent().unwrap()).map_err(io)?;
        let tmp = path.with_extension(format!("tmp-{}", &new_id()[..8]));
        std::fs::write(&tmp, bytes).map_err(io)?;
        std::fs::rename(&tmp, &path).map_err(io)?;
        Ok(sha)
    }

    /// Keep bytes downloaded from the server, but only if they match their name.
    pub fn write_checked(&self, sha: &str, bytes: &[u8]) -> AppResult<()> {
        if sha256_hex(bytes) != sha {
            return Err(AppError::Data(format!("asset {sha} arrived damaged")));
        }
        self.write(bytes).map(|_| ())
    }
}

#[derive(Debug, Clone, Serialize, PartialEq)]
pub struct Stored {
    pub sha256: String,
    pub width: Option<i64>,
    pub height: Option<i64>,
    pub mime: String,
}

/// Keep a pasted/dropped file: write it to the cache and, if this hash has no
/// `assets` row yet, add one (it syncs like any row).
pub fn store(conn: &mut Connection, cache: &AssetCache, bytes: &[u8], filename: &str, declared_mime: Option<&str>, width: Option<i64>, height: Option<i64>) -> AppResult<Stored> {
    if bytes.is_empty() {
        return Err(AppError::Invalid("the file is empty".into()));
    }
    if bytes.len() > MAX_BYTES {
        return Err(AppError::Invalid("files can be at most 50 MB".into()));
    }
    let sha = cache.write(bytes)?;
    let mime = sniff_mime(bytes, filename, declared_mime);
    let known = !mutation::ids_where(conn, Table::Assets, "sha256 = ?1 AND deleted_at IS NULL", &[&sha])?.is_empty();
    if !known {
        mutation::apply(conn, &[Mutation::upsert(Table::Assets, &new_id(), patch(json!({
            "sha256": sha, "mime": mime, "bytes": bytes.len(), "filename": filename, "width": width, "height": height,
        })))])?;
    }
    Ok(Stored { sha256: sha, width, height, mime })
}

/// The MIME type to serve a cached file with (from its `assets` row, else sniffed).
pub fn mime_of(conn: &Connection, sha: &str, bytes: &[u8]) -> String {
    conn.query_row("SELECT mime FROM assets WHERE sha256 = ?1 ORDER BY created_at LIMIT 1", [sha], |r| r.get::<_, String>(0))
        .unwrap_or_else(|_| sniff_mime(bytes, "", None))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::db;

    #[test]
    fn stores_once_by_hash_and_adds_one_asset_row() {
        let dir = std::env::temp_dir().join(format!("calm-notes-assets-{}", new_id()));
        let cache = AssetCache::new(&dir);
        let mut conn = db::open_in_memory().unwrap();
        let png = b"\x89PNG\r\n\x1a\nrest-of-file";
        let a = store(&mut conn, &cache, png, "pic.png", None, Some(4), Some(3)).unwrap();
        let b = store(&mut conn, &cache, png, "again.png", None, None, None).unwrap();
        assert_eq!(a.sha256, b.sha256);
        assert_eq!(a.mime, "image/png");
        assert!(cache.has(&a.sha256));
        assert_eq!(cache.read(&a.sha256).unwrap(), png);
        assert!(cache.path_for(&a.sha256).starts_with(dir.join("assets").join(&a.sha256[..2])));
        let rows: i64 = conn.query_row("SELECT COUNT(*) FROM assets", [], |r| r.get(0)).unwrap();
        assert_eq!(rows, 1);
        assert!(cache.write_checked(&a.sha256, b"something else").is_err());
        let _ = std::fs::remove_dir_all(dir);
    }

    #[test]
    fn hashes_are_hex_sha256() {
        assert_eq!(sha256_hex(b"abc"), "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
        assert!(is_sha256(&sha256_hex(b"")));
        assert!(!is_sha256("../etc/passwd"));
    }
}
