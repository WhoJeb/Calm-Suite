//! One error type for the whole Rust side.
//!
//! Errors cross the Tauri seam as structured JSON, `{ "kind": "...", "message": "..." }`,
//! so the UI can react to the kind (`src/lib/api.ts` turns it into an `ApiError`):
//! - `not_found` — the row does not exist or was deleted
//! - `invalid`   — the input was rejected (stop before start, unknown field …)
//! - `conflict`  — the change can't be made in the current state
//! - `network`   — the sync server could not be reached or said no
//! - `data`      — stored data is malformed; nothing was overwritten
//! - `db`        — SQLite failed
//! - `internal`  — anything else (a bug)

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
    Network(String),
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
            AppError::Network(_) => "network",
            AppError::Internal(_) => "internal",
        }
    }
}

impl From<serde_json::Error> for AppError {
    fn from(e: serde_json::Error) -> Self {
        AppError::Internal(format!("JSON: {e}"))
    }
}

impl From<reqwest::Error> for AppError {
    fn from(e: reqwest::Error) -> Self {
        // Keep the message short and human: the UI shows it in the sync status.
        let what = if e.is_timeout() {
            "the server took too long to answer".to_string()
        } else if e.is_connect() {
            "can't reach the server".to_string()
        } else if let Some(s) = e.status() {
            format!("the server answered {s}")
        } else {
            e.to_string()
        };
        AppError::Network(what)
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
        let e = super::AppError::NotFound("entry x".into());
        assert_eq!(serde_json::to_string(&e).unwrap(), r#"{"kind":"not_found","message":"not found: entry x"}"#);
    }
}
