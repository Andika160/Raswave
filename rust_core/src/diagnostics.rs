use std::collections::VecDeque;

use crate::error::ErrorTelemetry;

/// Bounded diagnostic event categories (zero PII stored).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum DiagnosticCategory {
    Memory,
    Performance,
    Network,
    Security,
    Storage,
    Battery,
    Crash,
    Jni,
}

impl DiagnosticCategory {
    pub fn from_code(code: &str) -> Self {
        match code.trim().to_ascii_uppercase().as_str() {
            "MEMORY" => DiagnosticCategory::Memory,
            "PERFORMANCE" | "PERF" => DiagnosticCategory::Performance,
            "NETWORK" | "DNS" => DiagnosticCategory::Network,
            "SECURITY" => DiagnosticCategory::Security,
            "STORAGE" | "CACHE" => DiagnosticCategory::Storage,
            "BATTERY" => DiagnosticCategory::Battery,
            "CRASH" => DiagnosticCategory::Crash,
            _ => DiagnosticCategory::Jni,
        }
    }

    pub fn code(&self) -> &'static str {
        match self {
            DiagnosticCategory::Memory => "MEMORY",
            DiagnosticCategory::Performance => "PERFORMANCE",
            DiagnosticCategory::Network => "NETWORK",
            DiagnosticCategory::Security => "SECURITY",
            DiagnosticCategory::Storage => "STORAGE",
            DiagnosticCategory::Battery => "BATTERY",
            DiagnosticCategory::Crash => "CRASH",
            DiagnosticCategory::Jni => "JNI",
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum CrashClass {
    OomRisk,
    RendererCrash,
    JniBridgeError,
    TlsFailure,
    DnsTimeout,
    None,
}

impl CrashClass {
    pub fn classify(message: &str) -> Self {
        let lower = message.to_ascii_lowercase();
        if lower.contains("oom") || lower.contains("outofmemory") || lower.contains("lowmemory") {
            CrashClass::OomRisk
        } else if lower.contains("render") || lower.contains("webview") || lower.contains("didcrash") {
            CrashClass::RendererCrash
        } else if lower.contains("jni") || lower.contains("unsatisfiedlink") {
            CrashClass::JniBridgeError
        } else if lower.contains("ssl") || lower.contains("tls") || lower.contains("cert") {
            CrashClass::TlsFailure
        } else if lower.contains("dns") || lower.contains("timeout") || lower.contains("name_not_resolved") {
            CrashClass::DnsTimeout
        } else {
            CrashClass::None
        }
    }

    pub fn code(&self) -> &'static str {
        match self {
            CrashClass::OomRisk => "OOM_RISK",
            CrashClass::RendererCrash => "RENDERER_CRASH",
            CrashClass::JniBridgeError => "JNI_BRIDGE_ERROR",
            CrashClass::TlsFailure => "TLS_FAILURE",
            CrashClass::DnsTimeout => "DNS_TIMEOUT",
            CrashClass::None => "NONE",
        }
    }
}

#[derive(Debug, Clone)]
pub struct DiagnosticEvent {
    pub timestamp_secs: u64,
    pub category: DiagnosticCategory,
    pub crash_class: CrashClass,
    pub summary: String,
}

/// Redacts query parameters, fragments, bearer tokens, and email-like strings before logging.
pub fn redact_sensitive_text(raw: &str) -> String {
    let mut cleaned = String::with_capacity(raw.len().min(140));
    for token in raw.split_whitespace() {
        if !cleaned.is_empty() {
            cleaned.push(' ');
        }
        let lower = token.to_ascii_lowercase();
        if lower.starts_with("http://") || lower.starts_with("https://") {
            // Keep scheme + host only; drop path/query/credentials.
            let after = token.split("://").nth(1).unwrap_or("");
            let host_only = after
                .split('/')
                .next()
                .unwrap_or("")
                .rsplit('@')
                .next()
                .unwrap_or("");
            if lower.starts_with("https://") {
                cleaned.push_str("https://");
            } else {
                cleaned.push_str("http://");
            }
            cleaned.push_str(host_only);
            cleaned.push_str("/[redacted]");
        } else if lower.contains("token=")
            || lower.contains("password=")
            || lower.contains("cookie=")
            || lower.contains("secret=")
            || lower.contains("auth=")
        {
            cleaned.push_str("[secret-redacted]");
        } else if token.contains('@') && token.contains('.') {
            cleaned.push_str("[email-redacted]");
        } else {
            cleaned.push_str(token);
        }
        if cleaned.len() >= 140 {
            break;
        }
    }
    cleaned.chars().take(140).collect()
}

/// Fixed-capacity diagnostic ring buffer & native engine health monitor.
pub struct DiagnosticsMonitor {
    max_events: usize,
    events: VecDeque<DiagnosticEvent>,
    pub error_telemetry: ErrorTelemetry,
    pub total_events_logged: u64,
    pub renderer_crashes: u64,
    pub oom_warnings: u64,
}

impl DiagnosticsMonitor {
    pub fn new(max_events: usize) -> Self {
        let cap = max_events.clamp(16, 256);
        Self {
            max_events: cap,
            events: VecDeque::with_capacity(cap),
            error_telemetry: ErrorTelemetry::default(),
            total_events_logged: 0,
            renderer_crashes: 0,
            oom_warnings: 0,
        }
    }

    pub fn record(&mut self, timestamp_secs: u64, category_code: &str, raw_message: &str) -> CrashClass {
        let category = DiagnosticCategory::from_code(category_code);
        let crash_class = CrashClass::classify(raw_message);
        match crash_class {
            CrashClass::RendererCrash => self.renderer_crashes = self.renderer_crashes.saturating_add(1),
            CrashClass::OomRisk => self.oom_warnings = self.oom_warnings.saturating_add(1),
            _ => {}
        }
        self.total_events_logged = self.total_events_logged.saturating_add(1);
        if self.events.len() >= self.max_events {
            self.events.pop_front();
        }
        self.events.push_back(DiagnosticEvent {
            timestamp_secs,
            category,
            crash_class,
            summary: redact_sensitive_text(raw_message),
        });
        crash_class
    }

    pub fn health_status(&self) -> &'static str {
        if self.error_telemetry.jni_errors > 5 || self.oom_warnings > 3 {
            "DEGRADED"
        } else if self.error_telemetry.total_errors > 0 || self.renderer_crashes > 0 {
            "WARNING"
        } else {
            "HEALTHY"
        }
    }

    pub fn summary_line(&self) -> String {
        format!(
            "{}|{}|{}|{}|{}",
            self.health_status(),
            self.total_events_logged,
            self.error_telemetry.total_errors,
            self.renderer_crashes,
            self.oom_warnings
        )
    }

    pub fn recent_events_count(&self) -> usize {
        self.events.len()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn redacts_urls_secrets_and_emails_in_logs() {
        let raw = "Failed https://user:pw@mail.example.com/inbox?token=xyz user@example.com cookie=abc";
        let safe = redact_sensitive_text(raw);
        assert!(!safe.contains("token=xyz"));
        assert!(!safe.contains("pw"));
        assert!(!safe.contains("user@example.com"));
        assert!(!safe.contains("cookie=abc"));
        assert!(safe.contains("https://mail.example.com/[redacted]"));
    }

    #[test]
    fn classifies_crashes_and_bounds_ring_buffer() {
        let mut monitor = DiagnosticsMonitor::new(16);
        for i in 0..24u64 {
            monitor.record(i, "CRASH", "WebView renderer didCrash=true");
        }
        assert_eq!(monitor.recent_events_count(), 16);
        assert_eq!(monitor.renderer_crashes, 24);
        assert_eq!(monitor.health_status(), "WARNING");
    }
}
