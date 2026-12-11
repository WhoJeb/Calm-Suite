//! Writing exports to disk (issue #33): a database as CSV, a page tree as a
//! folder of Markdown files, a page as HTML.
//!
//! The UI builds every file's text itself (the CSV and Markdown writers live in
//! TypeScript, next to the views and the editor package that already know how
//! values and blocks read). This side only does what a web view can't: put
//! files in a folder on the Mac and show that folder in Finder. Nothing goes to
//! the server — exports work offline and stay on this Mac.
//!
//! Where: `~/Downloads/<name>` (a file) or `~/Downloads/<name>/…` (a folder).
//! An existing name is never overwritten: "Tasks.csv" becomes "Tasks 2.csv".
//! We chose Downloads over a save dialog to avoid adding a dialog plugin; the
//! export ends by revealing the result in Finder, so it's easy to move.

use std::fs;
use std::path::{Component, Path, PathBuf};

use serde::Deserialize;

use crate::assets::AssetCache;
use crate::error::{AppError, AppResult};

/// One file of an export. `path` is relative ("Notes/Garden.md"); its content
/// is either `text` or a copy of a cached asset (`asset` = its sha256).
#[derive(Debug, Clone, Deserialize)]
pub struct ExportFile {
    pub path: String,
    #[serde(default)]
    pub text: Option<String>,
    #[serde(default)]
    pub asset: Option<String>,
}

/// Characters macOS (and the other systems a file may travel to) dislike in names.
pub fn safe_name(name: &str) -> String {
    let cleaned: String = name
        .chars()
        .map(|c| if matches!(c, '/' | '\\' | ':' | '*' | '?' | '"' | '<' | '>' | '|') || c.is_control() { '-' } else { c })
        .collect();
    let trimmed = cleaned.trim().trim_start_matches('.').trim();
    if trimmed.is_empty() { "Untitled".to_string() } else { trimmed.chars().take(120).collect() }
}

/// `dir/name`, or `dir/name 2`, `dir/name 3`… — the first that doesn't exist yet.
pub fn unused_path(dir: &Path, name: &str) -> PathBuf {
    let first = dir.join(name);
    if !first.exists() {
        return first;
    }
    let (stem, ext) = match name.rfind('.') {
        Some(i) if i > 0 => (&name[..i], &name[i..]),
        _ => (name, ""),
    };
    (2..).map(|n| dir.join(format!("{stem} {n}{ext}"))).find(|p| !p.exists()).expect("some number is free")
}

/// A relative path from the UI, checked so it can't climb out of the export folder.
fn relative(path: &str) -> AppResult<PathBuf> {
    let p = Path::new(path);
    if p.components().any(|c| !matches!(c, Component::Normal(_))) || path.is_empty() {
        return Err(AppError::Invalid(format!("bad export path {path:?}")));
    }
    Ok(p.to_path_buf())
}

/// Write the files under `root` (created). Returns `root`.
pub fn write_files(root: &Path, files: &[ExportFile], cache: &AssetCache) -> AppResult<PathBuf> {
    fs::create_dir_all(root).map_err(|e| AppError::Internal(format!("can't make {}: {e}", root.display())))?;
    for f in files {
        let target = root.join(relative(&f.path)?);
        if let Some(parent) = target.parent() {
            fs::create_dir_all(parent).map_err(|e| AppError::Internal(e.to_string()))?;
        }
        let bytes = match (&f.text, &f.asset) {
            (Some(t), _) => t.clone().into_bytes(),
            (None, Some(sha)) => match cache.read(sha) {
                Some(b) => b,
                None => continue, // not downloaded to this Mac yet: the Markdown still links it
            },
            (None, None) => Vec::new(),
        };
        fs::write(&target, bytes).map_err(|e| AppError::Internal(format!("can't write {}: {e}", target.display())))?;
    }
    Ok(root.to_path_buf())
}

/// Where exports go: the user's Downloads folder.
pub fn downloads_dir() -> AppResult<PathBuf> {
    let home = std::env::var_os("HOME").ok_or_else(|| AppError::Internal("no home folder".into()))?;
    Ok(PathBuf::from(home).join("Downloads"))
}

/// Export: one file (`files` has one entry and `folder` is false) or a folder.
/// Returns the path written, for the UI to show.
pub fn export(name: &str, folder: bool, files: &[ExportFile], cache: &AssetCache, into: &Path) -> AppResult<PathBuf> {
    fs::create_dir_all(into).map_err(|e| AppError::Internal(e.to_string()))?;
    if folder {
        let root = unused_path(into, &safe_name(name));
        write_files(&root, files, cache)
    } else {
        let f = files.first().ok_or_else(|| AppError::Invalid("nothing to export".into()))?;
        let target = unused_path(into, &safe_name(name));
        let single = ExportFile { path: target.file_name().unwrap().to_string_lossy().into_owned(), ..f.clone() };
        write_files(into, &[single], cache)?;
        Ok(target)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn tmp(name: &str) -> PathBuf {
        let d = std::env::temp_dir().join(format!("calm-notes-export-test-{name}-{}", std::process::id()));
        let _ = fs::remove_dir_all(&d);
        d
    }

    #[test]
    fn names_are_made_safe() {
        assert_eq!(safe_name("Plans: 2026/27"), "Plans- 2026-27");
        assert_eq!(safe_name("  .hidden"), "hidden");
        assert_eq!(safe_name(""), "Untitled");
    }

    #[test]
    fn writes_a_folder_without_overwriting_and_refuses_escapes() {
        let into = tmp("folder");
        let cache = AssetCache::new(&into.join("cache"));
        let files = vec![
            ExportFile { path: "Garden.md".into(), text: Some("# Garden\n".into()), asset: None },
            ExportFile { path: "Garden/Roses.md".into(), text: Some("Prune.\n".into()), asset: None },
            ExportFile { path: "assets/missing.png".into(), text: None, asset: Some("0".repeat(64)) },
        ];
        let a = export("Garden", true, &files, &cache, &into).unwrap();
        let b = export("Garden", true, &files, &cache, &into).unwrap();
        assert_eq!(a.file_name().unwrap(), "Garden");
        assert_eq!(b.file_name().unwrap(), "Garden 2");
        assert_eq!(fs::read_to_string(a.join("Garden/Roses.md")).unwrap(), "Prune.\n");
        assert!(!a.join("assets/missing.png").exists(), "an asset not on this Mac is skipped");

        let bad = vec![ExportFile { path: "../evil.txt".into(), text: Some("x".into()), asset: None }];
        assert!(export("X", true, &bad, &cache, &into).is_err());

        let one = vec![ExportFile { path: "ignored".into(), text: Some("a,b\n".into()), asset: None }];
        let f1 = export("Tasks.csv", false, &one, &cache, &into).unwrap();
        let f2 = export("Tasks.csv", false, &one, &cache, &into).unwrap();
        assert_eq!(f2.file_name().unwrap(), "Tasks 2.csv");
        assert_eq!(fs::read_to_string(f1).unwrap(), "a,b\n");
        let _ = fs::remove_dir_all(&into);
    }
}
