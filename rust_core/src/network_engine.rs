use std::collections::VecDeque;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum NetworkErrorClass {
    Ok,
    DnsFailure,
    TlsHandshakeBlocked,
    Timeout,
    ConnectionRefused,
    HttpClientOrServer,
    Unknown,
}

impl NetworkErrorClass {
    pub fn code(self) -> &'static str {
        match self {
            NetworkErrorClass::Ok => "OK",
            NetworkErrorClass::DnsFailure => "DNS_FAILURE",
            NetworkErrorClass::TlsHandshakeBlocked => "TLS_HANDSHAKE",
            NetworkErrorClass::Timeout => "TIMEOUT",
            NetworkErrorClass::ConnectionRefused => "CONN_REFUSED",
            NetworkErrorClass::HttpClientOrServer => "HTTP_ERROR",
            NetworkErrorClass::Unknown => "UNKNOWN",
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct NetworkAssessment {
    pub error_class: NetworkErrorClass,
    pub avg_latency_ms: u64,
    pub failure_rate_pct: u8,
    pub suggest_doh_tunnel: bool,
}

pub struct NetworkEngine {
    max_samples: usize,
    latencies_ms: VecDeque<u64>,
    outcomes_ok: VecDeque<bool>,
    pub total_requests: u64,
    pub failed_requests: u64,
}

impl Default for NetworkEngine {
    fn default() -> Self {
        Self::new(32)
    }
}

impl NetworkEngine {
    pub fn new(max_samples: usize) -> Self {
        let cap = max_samples.clamp(8, 128);
        Self {
            max_samples: cap,
            latencies_ms: VecDeque::with_capacity(cap),
            outcomes_ok: VecDeque::with_capacity(cap),
            total_requests: 0,
            failed_requests: 0,
        }
    }

    pub fn record_sample(
        &mut self,
        latency_ms: u64,
        success: bool,
        status_code: i32,
        error_desc: &str,
    ) -> NetworkAssessment {
        self.total_requests = self.total_requests.saturating_add(1);
        if !success {
            self.failed_requests = self.failed_requests.saturating_add(1);
        }

        if self.latencies_ms.len() >= self.max_samples {
            self.latencies_ms.pop_front();
        }
        self.latencies_ms.push_back(latency_ms.min(60_000));

        if self.outcomes_ok.len() >= self.max_samples {
            self.outcomes_ok.pop_front();
        }
        self.outcomes_ok.push_back(success);

        let err_class = if success {
            NetworkErrorClass::Ok
        } else {
            classify_network_error(status_code, error_desc)
        };

        let avg_latency_ms = if self.latencies_ms.is_empty() {
            0
        } else {
            self.latencies_ms.iter().sum::<u64>() / self.latencies_ms.len() as u64
        };

        let recent_failures = self.outcomes_ok.iter().filter(|&&ok| !ok).count();
        let failure_rate_pct = if self.outcomes_ok.is_empty() {
            0
        } else {
            ((recent_failures * 100) / self.outcomes_ok.len()).min(100) as u8
        };

        let suggest_doh_tunnel = matches!(
            err_class,
            NetworkErrorClass::DnsFailure
                | NetworkErrorClass::TlsHandshakeBlocked
                | NetworkErrorClass::ConnectionRefused
        );

        NetworkAssessment {
            error_class: err_class,
            avg_latency_ms,
            failure_rate_pct,
            suggest_doh_tunnel,
        }
    }
}

pub fn classify_network_error(status_code: i32, description: &str) -> NetworkErrorClass {
    let upper = description.trim().to_ascii_uppercase();
    if upper.contains("NAME_NOT_RESOLVED")
        || upper.contains("UNKNOWNHOST")
        || upper.contains("DNS")
        || status_code == -2
    {
        NetworkErrorClass::DnsFailure
    } else if upper.contains("ERR_SSL")
        || upper.contains("HANDSHAKE")
        || upper.contains("CIPHER")
        || status_code == -11
    {
        NetworkErrorClass::TlsHandshakeBlocked
    } else if upper.contains("TIMED_OUT")
        || upper.contains("TIMEOUT")
        || status_code == -8
    {
        NetworkErrorClass::Timeout
    } else if upper.contains("CONNECTION_REFUSED")
        || upper.contains("CONNECTION_RESET")
        || upper.contains("CONNECTION_CLOSED")
        || status_code == -6
    {
        NetworkErrorClass::ConnectionRefused
    } else if status_code >= 400 {
        NetworkErrorClass::HttpClientOrServer
    } else {
        NetworkErrorClass::Unknown
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn classifies_dns_and_tls_blocks_and_tracks_avg_latency() {
        let mut net = NetworkEngine::new(8);
        let ok = net.record_sample(120, true, 200, "");
        assert_eq!(ok.error_class, NetworkErrorClass::Ok);
        assert!(!ok.suggest_doh_tunnel);

        let blocked = net.record_sample(240, false, -11, "ERR_SSL_VERSION_OR_CIPHER_MISMATCH");
        assert_eq!(blocked.error_class, NetworkErrorClass::TlsHandshakeBlocked);
        assert!(blocked.suggest_doh_tunnel);
        assert_eq!(blocked.avg_latency_ms, 180);
        assert_eq!(blocked.failure_rate_pct, 50);
    }
}
