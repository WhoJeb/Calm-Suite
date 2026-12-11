//! One error type for the whole Rust side.
//!
//! Errors cross the Tauri seam as structured JSON, `{ "kind": "...", "message": "..." }`,
//! so the UI can react to the kind (`src/lib/api.ts` turns it into an `ApiError`):
//! - `not_found` — the row (or occurrence) does not exist or was deleted
//! - `invalid`   — the input was rejected (bad time, zone, rule, scope …)
//! - `conflict`  — the row changed since it was read (version mismatch)
//! - `data`      — stored data is malformed; nothing was overwritten
//! - `db`        — SQLite failed
//! - `internal`  — anything else (a bug)

use crate::event_time::TimeError;
use crate::recurrence::RecurrenceError;

#[derive(Debug, thiserror::Error)]
pub enum AppError {
    #[error("database error: {0}")]
    Db(#[from] rusqlite::Error),
    #[error("stored data is malformed: {0}")]
    Data(String),
    #[error("not found: {0}")]
    NotFound(String),
    #[error("invalid input: {0}")]
    Invalid(String),
    #[error("conflict: {0}")]
    Conflict(String),
    #[error("{0}")]
    Internal(String),
}

impl AppError {
    pub fn kind(&self) -> &'static str {
        match self {
            AppError::Db(_) => "db",
            AppError::Data(_) => "data",
            AppError::NotFound(_) => "not_found",
            AppError::Invalid(_) => "invalid",
            AppError::Conflict(_) => "conflict",
            AppError::Internal(_) => "internal",
        }
    }
}

impl From<TimeError> for AppError {
    fn from(e: TimeError) -> Self {
        AppError::Invalid(e.to_string())
    }
}

impl From<RecurrenceError> for AppError {
    fn from(e: RecurrenceError) -> Self {
        AppError::Invalid(e.to_string())
    }
}

impl From<serde_json::Error> for AppError {
    fn from(e: serde_json::Error) -> Self {
        AppError::Internal(format!("JSON: {e}"))
    }
}

impl serde::Serialize for AppError {
    fn serialize<S: serde::Serializer>(&self, s: S) -> Result<S::Ok, S::Error> {
        use serde::ser::SerializeStruct;
        let mut st = s.serialize_struct("AppError", 2)?;
        st.serialize_field("kind", self.kind())?;
        st.serialize_field("message", &self.to_string())?;
        st.end()
    }
}

pub type AppResult<T> = Result<T, AppError>;

#[cfg(test)]
mod tests {
    #[test]
    fn serializes_kind_and_message() {
        let e = super::AppError::NotFound("event x".into());
        assert_eq!(serde_json::to_string(&e).unwrap(), r#"{"kind":"not_found","message":"not found: event x"}"#);
    }
}
