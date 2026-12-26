use std::fmt;

/// Unified error taxonomy shared across Raswave Rust Core subsystems.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum EngineError {
    InvalidInput(&'static str),
    MutexPoisoned(&'static str),
    ParseError(&'static str),
    CapacityExceeded(&'static str),
    Internal(&'static str),
}

impl EngineError {
    pub fn code(&self) -> &'static str {
        match self {
            EngineError::InvalidInput(_) => "ERR_INVALID_INPUT",
            EngineError::MutexPoisoned(_) => "ERR_MUTEX_POISONED",
            EngineError::ParseError(_) => "ERR_PARSE",
            EngineError::CapacityExceeded(_) => "ERR_CAPACITY",
            EngineError::Internal(_) => "ERR_INTERNAL",
        }
    }

    pub fn message(&self) -> &'static str {
        match self {
            EngineError::InvalidInput(m)
            | EngineError::MutexPoisoned(m)
            | EngineError::ParseError(m)
            | EngineError::CapacityExceeded(m)
            | EngineError::Internal(m) => m,
        }
    }
}

impl fmt::Display for EngineError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "{}: {}", self.code(), self.message())
    }
}

pub type EngineResult<T> = Result<T, EngineError>;

/// Compact, privacy-safe error counter & last-error tracker for JNI bridge diagnostics.
#[derive(Debug, Default, Clone)]
pub struct ErrorTelemetry {
    pub total_errors: u64,
    pub jni_errors: u64,
    pub mutex_recoveries: u64,
    pub last_error_code: String,
    pub last_error_context: String,
}

impl ErrorTelemetry {
    pub fn record_error(&mut self, err: &EngineError, is_jni: bool) {
        self.total_errors = self.total_errors.saturating_add(1);
        if is_jni {
            self.jni_errors = self.jni_errors.saturating_add(1);
        }
        if matches!(err, EngineError::MutexPoisoned(_)) {
            self.mutex_recoveries = self.mutex_recoveries.saturating_add(1);
        }
        self.last_error_code = err.code().to_string();
        self.last_error_context = err.message().chars().take(96).collect();
    }

    pub fn record_mutex_recovery(&mut self, lock_name: &str) {
        self.mutex_recoveries = self.mutex_recoveries.saturating_add(1);
        self.last_error_code = "WARN_MUTEX_RECOVERED".to_string();
        self.last_error_context = lock_name.chars().take(48).collect();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn formats_and_tracks_engine_errors() {
        let mut telemetry = ErrorTelemetry::default();
        let err = EngineError::ParseError("malformed_tsv");
        telemetry.record_error(&err, true);
        assert_eq!(telemetry.total_errors, 1);
        assert_eq!(telemetry.jni_errors, 1);
        assert_eq!(telemetry.last_error_code, "ERR_PARSE");
        assert_eq!(err.to_string(), "ERR_PARSE: malformed_tsv");
    }
}
