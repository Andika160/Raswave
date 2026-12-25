use crate::tracker::{extract_host, is_private_or_local_host, UrlSanitizer};

/// Builds privacy and data-saver request headers as tab-separated `Key\tValue` lines.
pub fn build_privacy_headers(
    dnt: bool,
    gpc: bool,
    save_data: bool,
    accept_language: &str,
) -> Vec<(String, String)> {
    let mut headers = Vec::with_capacity(4);
    if dnt {
        headers.push(("DNT".to_string(), "1".to_string()));
    }
    if gpc {
        headers.push(("Sec-GPC".to_string(), "1".to_string()));
    }
    if save_data {
        headers.push(("Save-Data".to_string(), "on".to_string()));
    }
    let lang = accept_language.trim();
    if !lang.is_empty() {
        headers.push(("Accept-Language".to_string(), lang.to_string()));
    }
    headers
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum UrlRisk {
    Safe,
    CleartextHttp,
    SuspiciousPunycode,
    BlockedScheme,
    LocalNetwork,
}

impl UrlRisk {
    pub fn as_str(&self) -> &'static str {
        match self {
            UrlRisk::Safe => "SAFE",
            UrlRisk::CleartextHttp => "HTTP_CLEARTEXT",
            UrlRisk::SuspiciousPunycode => "SUSPICIOUS_PUNYCODE",
            UrlRisk::BlockedScheme => "BLOCKED_SCHEME",
            UrlRisk::LocalNetwork => "LOCAL_NETWORK",
        }
    }
}

/// Classifies a URL for basic transport and scheme safety checks.
pub fn classify_url_risk(url: &str) -> UrlRisk {
    let trimmed = url.trim();
    let lower = trimmed.to_ascii_lowercase();

    if lower.starts_with("javascript:")
        || lower.starts_with("vbscript:")
        || lower.starts_with("file:")
        || lower.starts_with("content:")
    {
        return UrlRisk::BlockedScheme;
    }

    if !lower.starts_with("http://") && !lower.starts_with("https://") {
        return if UrlSanitizer::is_safe_external_scheme(&lower) {
            UrlRisk::Safe
        } else {
            UrlRisk::BlockedScheme
        };
    }

    let host = extract_host(&lower);
    if host.is_empty() {
        return UrlRisk::BlockedScheme;
    }

    if host.contains("xn--") {
        return UrlRisk::SuspiciousPunycode;
    }

    if is_private_or_local_host(&host) {
        return UrlRisk::LocalNetwork;
    }

    if lower.starts_with("http://") {
        return UrlRisk::CleartextHttp;
    }

    UrlRisk::Safe
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn builds_expected_privacy_headers() {
        let h = build_privacy_headers(true, true, false, "id-ID,id;q=0.9,en;q=0.8");
        assert!(h.iter().any(|(k, v)| k == "DNT" && v == "1"));
        assert!(h.iter().any(|(k, v)| k == "Sec-GPC" && v == "1"));
        assert!(!h.iter().any(|(k, _)| k == "Save-Data"));
        assert!(h.iter().any(|(k, _)| k == "Accept-Language"));
    }

    #[test]
    fn classifies_url_risks() {
        assert_eq!(classify_url_risk("https://example.com"), UrlRisk::Safe);
        assert_eq!(classify_url_risk("http://example.com"), UrlRisk::CleartextHttp);
        assert_eq!(classify_url_risk("https://xn--pple-43d.com"), UrlRisk::SuspiciousPunycode);
        assert_eq!(classify_url_risk("javascript:alert(1)"), UrlRisk::BlockedScheme);
        assert_eq!(classify_url_risk("http://192.168.1.1/admin"), UrlRisk::LocalNetwork);
    }
}
