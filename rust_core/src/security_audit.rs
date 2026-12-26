use std::collections::VecDeque;

use crate::diagnostics::redact_sensitive_text;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum SecurityEventKind {
    TlsBlocked,
    ThreatDomainBlocked,
    DnsSinkholeBlocked,
    RedirectDowngrade,
    InsecureDownload,
    PermissionDenied,
}

impl SecurityEventKind {
    pub fn from_code(raw: &str) -> Self {
        match raw.trim().to_ascii_uppercase().as_str() {
            "TLS" => SecurityEventKind::TlsBlocked,
            "THREAT" => SecurityEventKind::ThreatDomainBlocked,
            "DNS" => SecurityEventKind::DnsSinkholeBlocked,
            "DOWNGRADE" => SecurityEventKind::RedirectDowngrade,
            "DOWNLOAD" => SecurityEventKind::InsecureDownload,
            _ => SecurityEventKind::PermissionDenied,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SecurityAuditRecord {
    pub timestamp_secs: u64,
    pub kind: SecurityEventKind,
    pub detail: String,
}

pub struct SecurityAuditLog {
    max_records: usize,
    records: VecDeque<SecurityAuditRecord>,
    pub total_events: u64,
    pub tls_blocks: u64,
    pub threat_blocks: u64,
    pub dns_blocks: u64,
    pub downgrade_blocks: u64,
}

impl Default for SecurityAuditLog {
    fn default() -> Self {
        Self::new(96)
    }
}

impl SecurityAuditLog {
    pub fn new(max_records: usize) -> Self {
        let cap = max_records.clamp(16, 256);
        Self {
            max_records: cap,
            records: VecDeque::with_capacity(cap),
            total_events: 0,
            tls_blocks: 0,
            threat_blocks: 0,
            dns_blocks: 0,
            downgrade_blocks: 0,
        }
    }

    pub fn record(&mut self, timestamp_secs: u64, kind_code: &str, raw_detail: &str) {
        let kind = SecurityEventKind::from_code(kind_code);
        self.total_events = self.total_events.saturating_add(1);
        match kind {
            SecurityEventKind::TlsBlocked => self.tls_blocks = self.tls_blocks.saturating_add(1),
            SecurityEventKind::ThreatDomainBlocked => {
                self.threat_blocks = self.threat_blocks.saturating_add(1)
            }
            SecurityEventKind::DnsSinkholeBlocked => {
                self.dns_blocks = self.dns_blocks.saturating_add(1)
            }
            SecurityEventKind::RedirectDowngrade => {
                self.downgrade_blocks = self.downgrade_blocks.saturating_add(1)
            }
            SecurityEventKind::InsecureDownload | SecurityEventKind::PermissionDenied => {}
        }

        if self.records.len() >= self.max_records {
            self.records.pop_front();
        }
        self.records.push_back(SecurityAuditRecord {
            timestamp_secs,
            kind,
            detail: redact_sensitive_text(raw_detail),
        });
    }

    pub fn summary_line(&self) -> String {
        let posture = if self.tls_blocks > 0 || self.threat_blocks > 0 {
            "PROTECTED"
        } else {
            "HARDENED"
        };
        format!(
            "{}|{}|{}|{}|{}|{}",
            posture,
            self.total_events,
            self.tls_blocks,
            self.threat_blocks,
            self.dns_blocks,
            self.downgrade_blocks
        )
    }

    pub fn len(&self) -> usize {
        self.records.len()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn records_security_events_with_redaction_and_bounded_size() {
        let mut log = SecurityAuditLog::new(16);
        for i in 0..20 {
            log.record(
                1000 + i,
                "TLS",
                "https://bad.example/cb?token=supersecret123",
            );
        }
        assert_eq!(log.len(), 16);
        assert_eq!(log.tls_blocks, 20);
        let last_detail = &log.records.back().unwrap().detail;
        assert!(last_detail.contains("https://bad.example/[redacted]"));
        assert!(!last_detail.contains("supersecret123"));
    }
}
